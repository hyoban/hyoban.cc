package cc.hyoban.moments.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import android.view.RoundedCorner

/**
 * Back as Telegram's `ActionBarLayout` does it, both ways:
 *
 * - The system's back gesture: past 1.5% of it, the page shrinks under the finger to 90% toward
 *   a point [PIVOT] in from the far side at the finger's height, as its slide grows to [SHIFT] on
 *   a decelerating curve; let go, it slides off to past the side in [LEAVE_MS] at least, called
 *   off, back in [SETTLE_MS] at least, both on ease-out quint.
 * - A swipe across the page from anywhere ([swipeBack]): the page follows the finger one for one;
 *   let go, it goes the rest of the way in 200ms a screen (50ms at least) or back in 320ms a
 *   screen (120ms at least), accelerating then decelerating.
 *
 * Either way the page takes the screen's corners while it moves, and the page under it stays put,
 * dimmed by 120/255 of how much of it is still covered, at most 80%. Leaving after the system's
 * gesture, the page slides 56dp further than the dimming and shrinking go, as Telegram plays its
 * view and its `innerTranslationX` to different ends on one curve.
 *
 * Navigation's back comes only through here, by [input] on a dispatcher of its own: the system's
 * gesture, and a swipe across the page by [swipeInput], come to [handler] at the app's, where a
 * page's own back (a draft to confirm), registered after it, takes them first. The pages a
 * gesture moves are known as it starts ([pages]); navigation holds both while it is under way
 * ([HOLD_IN], [HOLD_OUT]) and the pages draw themselves. Back is taken only once the page has
 * gone, as navigation drops a page the moment it is popped.
 */
@Stable
internal class BackGesture(
    private val scope: CoroutineScope,
    /** Navigation's own way back. */
    private val input: DirectNavigationEventInput,
    /** A swipe across the page, at the app's dispatcher, where a page's own back can take it. */
    private val swipeInput: DirectNavigationEventInput,
    /** The ids of the pages a back now moves, the one leaving and the one coming back; null when navigation plays it, as a Moment closing into its card. */
    private val pages: () -> Pair<String, String>?,
    /** The screen's width, in px. */
    private val width: () -> Float,
    private val density: Float,
) {
    enum class Phase { Idle, Under, Leaving, Settling }

    var phase by mutableStateOf(Phase.Idle)
        private set

    /** Whether this gesture is a swipe across the page, which the page follows one for one. */
    var onPage = false
        private set
    var fromLeft = true
        private set

    /** Where the finger went down, which the page shrinks toward. */
    var touchY = Float.NaN
        private set

    /** Telegram's `innerTranslationX`: how far the gesture has taken the page, in px. */
    private var translation by mutableFloatStateOf(0f)
    private val after = Animatable(0f)
    /** Where the page let go from and is going, and where Telegram's `innerTranslationX` goes. */
    private var afterFrom = 0f
    private var afterTo = 0f
    private var innerTo = 0f
    private var running: Job? = null
    private var startX = 0f

    /** The ids of the pages the running back moves: the one leaving and the one coming back. */
    var leaving by mutableStateOf<String?>(null)
        private set
    var arriving by mutableStateOf<String?>(null)
        private set

    /** Whether the gesture coming to [handler] is a swipe across the page. */
    private var swiping = false

    /** Whether a back gesture is under way, or its page still on its way. */
    val active: Boolean get() = phase == Phase.Under || running?.isActive == true

    private val shift get() = SHIFT * density

    /**
     * Back at the app's dispatcher, enabled while a page is pushed: the system's gesture, or a
     * swipe across the page, which is let go from [swipeEnd].
     */
    val handler: NavigationEventHandler<PagesInfo> = object : NavigationEventHandler<PagesInfo>(PagesInfo, false) {
        override fun onBackStarted(event: NavigationEvent) = start(page = swiping, event)
        override fun onBackProgressed(event: NavigationEvent) = move(event)
        override fun onBackCompleted() {
            when {
                phase == Phase.Under && !onPage -> release(back = true)
                // A back key, with no gesture before it: navigation goes back at once.
                phase == Phase.Idle -> input.backCompleted()
            }
        }
        override fun onBackCancelled() {
            if (phase == Phase.Under && !onPage) release(back = false)
        }
    }

    /** A swipe across the page starting, to back or to a page's own. */
    fun swipeStart(event: NavigationEvent) {
        swiping = true
        swipeInput.backStarted(event)
        swiping = false
    }

    fun swipeMove(event: NavigationEvent) = swipeInput.backProgressed(event)

    /** The swipe let go, [back]: the page on or back here, or a page's own back told. */
    fun swipeEnd(back: Boolean) {
        val ours = phase == Phase.Under && onPage
        if (back) swipeInput.backCompleted() else swipeInput.backCancelled()
        if (ours) release(back)
    }

    private fun start(page: Boolean, event: NavigationEvent) {
        if (active) running?.cancel()
        onPage = page
        fromLeft = page || event.swipeEdge != NavigationEvent.EDGE_RIGHT
        touchY = event.touchY
        startX = event.touchX
        translation = 0f
        phase = Phase.Under
        val moved = pages()
        leaving = moved?.first
        arriving = moved?.second
        input.backStarted(event)
    }

    private fun move(event: NavigationEvent) {
        if (phase != Phase.Under) return
        translation = if (onPage) {
            max(0f, event.touchX - startX)
        } else {
            // Telegram starts only past 1.5% of the system's gesture, and from rest again.
            val progress = max(0f, event.progress - LAZY_START) / (1f - LAZY_START)
            shift * STANDARD_DECELERATE.transform(progress.coerceIn(0f, 1f))
        }
        input.backProgressed(event)
    }

    /**
     * Let go: the page on to past the side, [back], or back to rest. Back is taken only once the
     * page has gone, so navigation drops it with nothing left to play; called off, navigation is
     * told at once and only the page settles. A page's own back takes it at once.
     */
    private fun release(back: Boolean) {
        if (phase != Phase.Under) return
        if (leaving == null) {
            // Not pages this moves: navigation plays it, as a Moment closing into its card.
            if (back) input.backCompleted() else input.backCancelled()
            phase = Phase.Idle
            return
        }
        // Started at once, so the page is drawn from where the finger left it in this very frame,
        // not where the last one ended.
        running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!back) {
                input.backProgressed(NavigationEvent(progress = 0f))
                input.backCancelled()
            }
            val from = translation
            val w = width()
            val predictive = !onPage
            val to = if (back) w + if (predictive) shift else 0f else 0f
            val ms = if (back) {
                max(200f / w * abs(w - from), if (predictive) LEAVE_MS else 50f)
            } else {
                max(320f / w * from, if (predictive) SETTLE_MS else 120f)
            }
            val easing = if (predictive) EASE_OUT_QUINT else ACCELERATE_DECELERATE
            afterFrom = from
            afterTo = to
            innerTo = if (back) w else 0f
            phase = if (back) Phase.Leaving else Phase.Settling
            try {
                after.snapTo(from)
                after.animateTo(to, tween(ms.toInt(), easing = easing))
            } finally {
                translation = after.value
                if (back) {
                    // Gone: navigation takes back with nothing left to play.
                    input.backProgressed(NavigationEvent(progress = 1f))
                    input.backCompleted()
                } else {
                    phase = Phase.Idle
                }
            }
        }
    }

    /** Back is no longer previewed: a page pushed, or popped by a tap or key, once the last has gone. */
    fun clear() {
        if (active) return
        leaving = null
        arriving = null
        phase = Phase.Idle
    }

    /** Telegram's translation now, under the finger or playing out. */
    fun translation(): Float = when (phase) {
        Phase.Idle -> 0f
        Phase.Under -> translation
        Phase.Leaving, Phase.Settling -> after.value
    }

    /**
     * Telegram's `innerTranslationX`, which the dimming and shrinking follow: the translation
     * under the finger, and playing out, the same curve to its own end (the screen's width when
     * leaving), so the dimming lasts as long as the page's slide.
     */
    fun inner(): Float = when (phase) {
        Phase.Idle, Phase.Under -> translation()
        Phase.Leaving, Phase.Settling ->
            if (afterTo == afterFrom) {
                innerTo
            } else {
                afterFrom + (after.value - afterFrom) * (innerTo - afterFrom) / (afterTo - afterFrom)
            }
    }

    /** How the leaving page is drawn at [t], [inner] being [inner]'s: its scale, and how far it is moved, in px. */
    fun drawn(t: Float, inner: Float): Pair<Float, Float> =
        if (onPage) {
            1f to t
        } else {
            // Under the gesture the page shrinks in place; only past the slide does it move.
            (1f - (1f - SCALE) * (inner / shift).coerceIn(0f, 1f)) to max(0f, t - inner.coerceIn(0f, shift))
        }

    object PagesInfo : NavigationEventInfo()

    companion object {
        const val SHIFT = 56f
        const val PIVOT = 82f
        const val SCALE = 0.9f
        const val LAZY_START = 0.015f
        const val LEAVE_MS = 380f
        const val SETTLE_MS = 320f
        val STANDARD_DECELERATE: Easing = CubicBezierEasing(0f, 0f, 0f, 1f)
        val EASE_OUT_QUINT: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

        /** Android's default animator curve, which Telegram's swipe plays out on. */
        val ACCELERATE_DECELERATE: Easing = Easing { (cos((it + 1) * PI) / 2.0 + 0.5).toFloat() }

        /** How long navigation holds both pages: longer than any back, which is let go by then. */
        const val HOLD_MS = 1500
        val HOLD_IN: EnterTransition = fadeIn(tween(HOLD_MS, easing = LinearEasing), initialAlpha = 1f)
        val HOLD_OUT: ExitTransition = fadeOut(tween(HOLD_MS, easing = LinearEasing), targetAlpha = 1f)
    }
}

/**
 * A page drawn as [gesture] moves it, when it is one of the two its back moves: the leaving one
 * shrunk or moved, with the screen's corners, the one coming back dimmed under it.
 */
@Composable
internal fun Modifier.backPreview(gesture: BackGesture, id: String): Modifier {
    // The screen's own corners, which the page takes as it moves, so it reads as the screen lifted off.
    val corner = LocalView.current.rootWindowInsets
        ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat()
    val density = LocalDensity.current
    val cornerShape = remember(corner, density) { RoundedCornerShape(corner ?: with(density) { 28.dp.toPx() }) }
    return drawWithContent {
        drawContent()
        if (gesture.phase == BackGesture.Phase.Idle || id != gesture.arriving) return@drawWithContent
        val t = gesture.inner()
        val dim = 120f / 255f * ((size.width - t) / size.width).coerceIn(0f, 0.8f)
        if (dim > 0f) drawRect(Color.Black.copy(alpha = dim))
    }.graphicsLayer {
        if (gesture.phase == BackGesture.Phase.Idle || id != gesture.leaving) return@graphicsLayer
        val t = gesture.translation()
        if (t <= 0f) return@graphicsLayer
        val (scale, x) = gesture.drawn(t, gesture.inner())
        val pivot = BackGesture.PIVOT.dp.toPx() / size.width
        val y = gesture.touchY.takeIf { !it.isNaN() }?.let { it / size.height } ?: 0.5f
        transformOrigin = TransformOrigin(if (gesture.fromLeft) 1f - pivot else pivot, y.coerceIn(0f, 1f))
        scaleX = scale
        scaleY = scale
        translationX = x
        shape = cornerShape
        clip = true
    }
}

/** Where a page is on the screen, to follow a finger on the screen rather than on the page moving under it. */
@Stable
private class OnScreen {
    var coordinates: LayoutCoordinates? = null
    fun x(local: Offset): Float = coordinates?.takeIf { it.isAttached }?.localToRoot(local)?.x ?: local.x
}

/**
 * Back by a swipe across the page from anywhere, as Telegram's: past 0.4 cm and three times as
 * far sideways as up or down, rightward and not taken by what is under the finger (a row of
 * photos, a map, a slider), the page follows the finger one for one; let go past a third of the
 * screen, or flung faster than 3500 px/s, it goes back, a fling even before it was under way.
 * The screen's edges, [edges], are left to the system's gesture.
 */
internal fun Modifier.swipeBack(
    gesture: BackGesture,
    edges: () -> Pair<Float, Float>,
    canGoBack: () -> Boolean,
): Modifier = this then SwipeBackElement(gesture, edges, canGoBack)

private class SwipeBackElement(
    val gesture: BackGesture,
    val edges: () -> Pair<Float, Float>,
    val canGoBack: () -> Boolean,
) : ModifierNodeElement<SwipeBackNode>() {
    override fun create() = SwipeBackNode(gesture, edges, canGoBack)

    override fun update(node: SwipeBackNode) = node.update(gesture, edges, canGoBack)

    override fun InspectorInfo.inspectableProperties() {
        name = "swipeBack"
        properties["gesture"] = gesture
        properties["edges"] = edges
        properties["canGoBack"] = canGoBack
    }

    override fun equals(other: Any?): Boolean =
        other is SwipeBackElement && gesture == other.gesture && edges === other.edges && canGoBack === other.canGoBack

    override fun hashCode(): Int {
        var result = gesture.hashCode()
        result = 31 * result + edges.hashCode()
        result = 31 * result + canGoBack.hashCode()
        return result
    }
}

/**
 * Follows the swipe as a pointer input that knows where its page is placed, as `onPlaced` then
 * `pointerInput(gesture)` would: a new [BackGesture] starts its handler again.
 */
private class SwipeBackNode(
    private var gesture: BackGesture,
    private var edges: () -> Pair<Float, Float>,
    private var canGoBack: () -> Boolean,
) : DelegatingNode(), LayoutAwareModifierNode {
    private val screen = OnScreen()
    private val pointer = delegate(SuspendingPointerInputModifierNode { swipe() })

    fun update(gesture: BackGesture, edges: () -> Pair<Float, Float>, canGoBack: () -> Boolean) {
        this.edges = edges
        this.canGoBack = canGoBack
        if (this.gesture != gesture) {
            this.gesture = gesture
            pointer.resetPointerInputHandler()
        }
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        screen.coordinates = coordinates
    }

    private suspend fun PointerInputScope.swipe() {
        val gesture = gesture
        val start = 0.4f / 2.54f * density * 160f
        val fling = 3500f
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!canGoBack() || gesture.active) return@awaitEachGesture
            val downX = screen.x(down.position)
            // A swipe from the screen's edges is the system's back gesture, never also this one's.
            val (left, right) = edges()
            if (downX < left || downX > size.width - right) return@awaitEachGesture
            val velocity = VelocityTracker()
            velocity.addPosition(down.uptimeMillis, Offset(downX, down.position.y))
            var tracking = false
            var finished = false
            var from = downX
            fun event(x: Float, y: Float) =
                NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = ((x - from) / size.width).coerceIn(0f, 1f), touchX = x, touchY = y)
            fun begin(x: Float, y: Float) {
                tracking = true
                from = x
                gesture.swipeStart(event(x, y))
            }
            try {
                while (true) {
                    val pointer = awaitPointerEvent()
                    val change = pointer.changes.firstOrNull { it.id == down.id } ?: break
                    val x = screen.x(change.position)
                    velocity.addPosition(change.uptimeMillis, Offset(x, change.position.y))
                    if (!change.pressed) {
                        val v = velocity.calculateVelocity()
                        // A fling that never got under way still goes back, as Telegram's does.
                        if (!tracking && v.x >= fling && v.x > abs(v.y) && !change.isConsumed && !gesture.active) begin(x, change.position.y)
                        if (tracking) {
                            finished = true
                            gesture.swipeEnd(back = !((x - from) < size.width / 3f && (v.x < fling || abs(v.x) < abs(v.y))))
                        }
                        break
                    }
                    if (!tracking) {
                        // Something under the finger took it: it is that one's, not back's.
                        if (change.isConsumed || gesture.active) break
                        val dx = x - downX
                        val dy = change.position.y - down.position.y
                        if (dx >= start && dx / 3f > abs(dy)) begin(x, change.position.y) else continue
                    }
                    change.consume()
                    gesture.swipeMove(event(x, change.position.y))
                }
            } finally {
                if (tracking && !finished) gesture.swipeEnd(back = false)
            }
        }
    }
}
