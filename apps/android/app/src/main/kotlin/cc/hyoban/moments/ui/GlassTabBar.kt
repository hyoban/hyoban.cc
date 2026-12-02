package cc.hyoban.moments.ui

import android.graphics.BlurMaskFilter
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selectableGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.LocalReducedMotion
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Haptics
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.rememberHaptics
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.theme.LocalDarkTheme
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.ui.theme.Springs
import cc.hyoban.moments.ui.theme.SpringToken
import cc.hyoban.moments.ui.theme.GlassShadows
import cc.hyoban.moments.ui.theme.Blur
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.math.E
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sqrt
import android.util.Log
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import cc.hyoban.moments.ui.components.PredictiveBack
import cc.hyoban.moments.ui.components.rememberPredictiveBack
import cc.hyoban.moments.ui.design.LocalContentColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// The tab bar as a pane of glass, after the iOS tab bar as Comma and FlClash (prism_ui) measured
// it: the page blurred under a capsule, the chosen tab on a platter, and a press swelling the bar
// and lifting the platter into a clear lens that bends the bar under its rim and shows the icons
// under it magnified in ink. Dragged, the lens follows the finger, stretching as it speeds
// and squashing as it brakes, and past either end the bar pulls after it; let go, it is carried
// on by the flick at most one tab further, rises all the way if it has not, flies there and lands.
// Its last slot stands for a menu of further pages, showing the one last chosen with a chevron;
// pressed, or reached by the lens and held, the glass grows out of the bar into the menu, the
// lens turning into its indicator, the icons blurring out as its rows blur in.

/** A place on the bar, or a row of its menu. [dot], when given, is what the dot on it says to a screen reader. */
internal data class BarSlot(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val dot: String? = null,
)

/** The bar's measures, in dp, and its motion's, after the iOS tab bar. */
internal object GlassBar {
    const val THICKNESS = 62f
    const val INSET = 4f
    /** A slot along the bar, and the spacing of slots, which overlap as the system bar's do. */
    const val ITEM = 76f
    const val STRIDE = 68f
    /** Down a rail, where the slots stand on their ends. */
    const val RAIL_ITEM = 60f
    const val RAIL_STRIDE = 56f
    const val GLYPH = 24f
    /** How far the bar stands above the screen's foot, the system's navigation included, unless that is taller. */
    const val FOOT = 21f
    /** How far a touch that misses the bar still reaches it, on every side. */
    const val HIT_SLOP = 8f
    /** How far the lens grows past the platter on each side as it lifts. */
    const val LENS_GROWTH = 8f
    /** How much larger the icons under a lifted lens are drawn. */
    const val LENS_MAGNIFY = 0.16f
    /** A press swells the bar by this share of its length, at most [MAX_PRESS_GROWTH] dp. */
    const val PRESS_GROWTH = 0.25f
    const val MAX_PRESS_GROWTH = 16f
    /** The lens may be dragged this far past either end, in slots, against a rubber band. */
    const val OVERDRAG = 0.35f
    /** The bar pulls after a finger past its ends at most this share of its thickness, and stretches half that. */
    const val PULL_LIMIT = 7f / 32f
    const val PULL_STRETCH = 0.5f
    /** A flick is carried on as far as it would go in this long, at most one tab past the finger's. */
    const val FLING_PROJECTION = 0.1f
    /** The lens stretches up to this share as it speeds (in slots a second) and squashes as it brakes. */
    const val JELLY_SPEED = 3f
    const val JELLY_STRETCH = 0.2f
    const val JELLY_BRAKE = 25f
    const val JELLY_SQUASH = 0.15f
    const val JELLY_ASPECT = 1.4f
    /** Let go, the lens comes down once it has risen this far and is this near its tab, in slots. */
    const val LIFT_SNAP = 0.975f
    const val LIFT_RELEASE = 0.04f
    /** The light a press sheds from the finger: its reach, how much it spreads as it fades, its strength and the share washed over the whole bar. */
    const val GLOW_REACH = 28f
    const val GLOW_GROWTH = 3f
    const val GLOW_PEAK = 0.06f
    const val GLOW_WASH = 0.7f
    const val MENU_ROW = 48f
    /** The part of a menu row that is its label's line, which grows with the font scale. */
    const val MENU_ROW_TEXT = 24f
    const val MENU_PADDING = 8f
    const val MENU_CORNER = 28f
    const val MENU_MIN_WIDTH = 220f
    const val ROW_ICON_X = 14f
    const val ROW_LABEL_X = 50f
    const val MORPH_BLUR = 12f
    const val MENU_REACH = 20f
    const val MENU_DWELL_MS = 300L
    const val DWELL_SLOP = 8f
    const val ROW_SLACK = 24f
    /** The last slot's double chevron, after Comma's 14 × 20 drawn at 0.58 and 42 % beside its glyph. */
    const val CHEVRON = 9f
    const val CHEVRON_GAP = 2f
    const val CHEVRON_SCALE = 0.58f
    const val CHEVRON_ALPHA = 0.42f
    const val DOT = 7f
    const val DOT_REACH = 11f
    const val RESELECT_TAP_MS = 180L
    /** How near a slot, in slots, a stopped finger lets the lens rest on it. */
    const val SNAP_REACH = 0.15f
    /** Room around a layer a render effect draws in, for the lens that stands out of the bar. */
    const val EFFECT_ROOM = 24f
}

/**
 * Where the slots lie along a bar of [count] slots, in px from its leading end; [vertical] down a
 * rail. Given less room than its full length, [maxLength], the slots overlap more, and past a
 * fifth of their width they narrow too.
 */
internal class BarGeometry(val count: Int, val vertical: Boolean, density: Float, maxLength: Float = Float.MAX_VALUE) {
    val thickness = GlassBar.THICKNESS * density
    val inset = GlassBar.INSET * density
    private val fullItem = (if (vertical) GlassBar.RAIL_ITEM else GlassBar.ITEM) * density
    private val fullStride = (if (vertical) GlassBar.RAIL_STRIDE else GlassBar.STRIDE) * density
    private val gaps = max(count - 1, 0)
    val length = min(inset * 2 + fullStride * gaps + fullItem, max(maxLength, inset * 2 + GlassBar.GLYPH * 2 * density * count))
    val item: Float
    val stride: Float

    init {
        val room = length - inset * 2
        val stretched = if (gaps > 0) (room - fullItem) / gaps else 0f
        if (gaps == 0 || stretched >= fullItem * 0.8f) {
            item = min(fullItem, room)
            stride = if (gaps > 0) min(fullStride, stretched) else 0f
        } else {
            item = room / (1f + 0.8f * gaps)
            stride = item * 0.8f
        }
    }
    val restMain = item
    val restCross = thickness - inset * 2
    val lensGrowth = GlassBar.LENS_GROWTH * 2 * density
    /** How much a full press swells the bar. */
    val swellShare = min(GlassBar.PRESS_GROWTH, GlassBar.MAX_PRESS_GROWTH * density / length)

    fun center(index: Int): Float = inset + stride * index + item / 2f

    /** A place along the bar in slots: whole at their middles. */
    fun positionOf(main: Float): Float = if (stride > 0f) (main - center(0)) / stride else 0f

    fun slotAt(main: Float): Int {
        var best = 0
        for (index in 1 until count) if (abs(center(index) - main) < abs(center(best) - main)) best = index
        return best
    }

    /** Whether [main] is on the last slot, or past the bar's end. */
    fun onLast(main: Float): Boolean = count > 0 && main >= center(count - 1) - stride / 2f
}

/**
 * [value], or the one given before while it is equal: a list built afresh each time the app is
 * composed then lets what takes it skip.
 */
@Composable
internal fun <T> rememberStable(value: T): T {
    val held = remember { arrayOfNulls<Any?>(1).also { it[0] = value } }
    if (held[0] != value) held[0] = value
    @Suppress("UNCHECKED_CAST")
    return held[0] as T
}

internal fun smoothstep(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** How far a pull of [overshoot] goes against a rubber band that never passes [limit]. */
internal fun rubberBand(overshoot: Float, limit: Float): Float {
    if (limit <= 0f) return 0f
    val pull = 1f - 1f / (abs(overshoot) * 0.55f / limit + 1f)
    return limit * pull * sign(overshoot)
}

/** The lens at [position] in slots, past either end of [last] held back by a rubber band. */
internal fun overdragged(position: Float, last: Int): Float = when {
    position < 0f -> rubberBand(position, GlassBar.OVERDRAG)
    position > last -> last + rubberBand(position - last, GlassBar.OVERDRAG)
    else -> position
}

/** Where a flick let go at [position] moving [velocity] slots a second lands: carried on, but at most one tab past [under]. */
internal fun flungTo(position: Float, velocity: Float, under: Int, last: Int): Int =
    round(position + velocity * GlassBar.FLING_PROJECTION).toInt().coerceIn(under - 1, under + 1).coerceIn(0, last)

private fun saturate(value: Float): Float = 1f - 2f / (exp(2f * value) + 1f)

/** The lens's stretch for its [velocity] and [acceleration], in slots: drawn out as it speeds, squashed as it brakes. */
internal fun jellyTarget(velocity: Float, acceleration: Float): Float {
    val braking = max(0f, -acceleration * sign(velocity))
    return GlassBar.JELLY_STRETCH * saturate(abs(velocity) / GlassBar.JELLY_SPEED) - GlassBar.JELLY_SQUASH * saturate(braking / GlassBar.JELLY_BRAKE)
}

/** The menu's two contents crossing as the glass grows: the icons leave over its first 60 %, the rows arrive from 20 %. */
internal fun tabsOpacity(progress: Float): Float = 1f - smoothstep(0f, 0.6f, progress)
internal fun rowsOpacity(progress: Float): Float = smoothstep(0.2f, 0.9f, progress)

/** A design spring as Compose's. */
private fun SpringToken.spec(): AnimationSpec<Float> = spring(dampingRatio, stiffness)

// The glass's springs, the design's (motion.json): after iOS 27's tab bar, some bounce.
private val PRESS = Springs.glassPress.spec()
private val LIFT = Springs.glassLift.spec()
private val TRAVEL = Springs.glassTravel.spec()
/** Under a finger, and the bar pulled after it, stepped each frame. */
private val FOLLOW_STIFFNESS = Springs.glassFollow.stiffness
private val FOLLOW_DAMPING = Springs.glassFollow.dampingRatio
private val TRACK_STIFFNESS = Springs.glassTrack.stiffness
private val JELLY_STIFFNESS = Springs.glassJelly.stiffness
private val JELLY_DAMPING = Springs.glassJelly.dampingRatio
private val GLOW_IN = Springs.glassGlowIn.spec()
private val GLOW_OUT = Springs.glassGlowOut.spec()
/** A finger that has not moved for this long has stopped. */
private const val STOPPED_NS = 80_000_000L
private val MENU_OPEN = Springs.glassMenuOpen.spec()
private val MENU_CLOSE = Springs.glassMenuClose.spec()
/** A menu row rising into place. */
private val ROW = Springs.glassMenuRow.spec()
/** The rows rise one after another from the one nearest the bar, each fading in as it does. */
private const val ROW_RISE = 14f
private const val ROW_RISE_START_MS = 45L
private const val ROW_RISE_STAGGER_MS = 32L
private const val ROW_FADE_MS = 160
private val ROW_FADE_EASING = CubicBezierEasing(0f, 0f, 0.58f, 1f)
/** How fast the indicator follows the finger from row to row, and fades, as time constants in seconds: no bounce. */
private const val INDICATOR_FOLLOW = 0.05f
private const val INDICATOR_FADE = 0.08f
/** The lens it began as turns into the grey indicator by this much of the glass's growth. */
private const val LENS_TO_GREY = 0.35f
/** How long after the bar first shows its shader is made, off the main thread. */
private const val SHADER_WARM_DELAY_MS = 1_500L
/** How far a back gesture folds the menu toward the bar before it is let go. */
private const val BACK_FOLD = 0.35f
private const val PINCH_OPEN = 0.20f
private const val PINCH_CLOSE = 0.18f
private val PINCH_OPEN_STIFFNESS = Springs.glassMenuPinchOpen.stiffness
private val PINCH_CLOSE_STIFFNESS = Springs.glassMenuPinchClose.stiffness

/**
 * What the bar and its menu share: where the selection or lens is, how far it is lifted and
 * stretched, how far the bar is swollen and pulled, the light a press sheds, and how far the
 * glass has grown into the menu.
 */
@Stable
internal class GlassTabBarState(private val scope: CoroutineScope, private val density: Density) {
    var geometry by mutableStateOf<BarGeometry?>(null)
    /** The bar's bounds in the window, as laid out, before a press swells it. */
    var bar by mutableStateOf(Rect.Zero)
    /** Where the bar's touches are measured from in the window: the bar less its hit slop. */
    var touchOrigin = Offset.Zero
    /** Whether the menu, down a rail, grows towards the left. */
    var menuLeft by mutableStateOf(false)
    var rows by mutableIntStateOf(0)
    /** A menu row's height in dp, taller as the text is made larger. */
    var rowHeight by mutableFloatStateOf(GlassBar.MENU_ROW)
    var reduced = false

    /**
     * Where the selection or lens is, in slots from the first: whole on a slot, between them while
     * it moves. Kept in slots rather than px so the bar can change its length under it.
     */
    val slot = Animatable(0f)
    /** Its middle along the bar, in px. */
    val center: Float
        get() {
            val g = geometry ?: return 0f
            return g.center(0) + g.stride * slot.value
        }
    val lift = Animatable(0f)
    /** How far a press swells the bar, 0 to 1, and how far the bar is pulled past an end, in px along it. */
    val swell = Animatable(0f)
    val pull = Animatable(0f)
    var stretch by mutableFloatStateOf(0f)
        private set
    private var stretchVelocity = 0f
    private var lastVelocity = 0f
    /** The light a press sheds: how strong, how far it has spread as it fades, and where, in the bar's px. */
    val glow = Animatable(0f)
    val glowSpread = Animatable(0f)
    var glowAt by mutableStateOf(Offset.Zero)
    /** Whether a finger holds the lens, or it is on its way to land: the selection is not moved under it. */
    var engaged by mutableStateOf(false)
        private set
    private var placed = false
    private var follow: Job? = null
    private var settling: Job? = null

    val open = Animatable(0f)
    val pinch = Animatable(0f)
    var menuOpen by mutableStateOf(false)
        private set
    /** The row a finger is on, or -1. */
    var highlighted by mutableIntStateOf(-1)
    /** Pulses as the chosen tab is tapped again. */
    val pulse = Animatable(0f)
    /** What picking a row does, which the menu sets. */
    var pick: ((Int) -> Unit)? = null

    private fun px(dp: Float) = dp * density.density

    /** Rests the selection on [index], travelling to it unless it is held or has not been placed yet. */
    fun rest(index: Int) {
        if (geometry == null || engaged) return
        val target = index.toFloat()
        if (!placed || reduced) {
            placed = true
            scope.launch { slot.snapTo(target) }
        } else if (slot.targetValue != target || !slot.isRunning) {
            scope.launch { slot.animateTo(target, TRAVEL) }
        }
    }

    /** A finger comes down at [at], in the bar's px: the bar swells, and the light comes on under it. */
    fun press(at: Offset) {
        settling?.cancel()
        glowAt = at
        scope.launch { if (reduced) swell.snapTo(1f) else swell.animateTo(1f, PRESS) }
        scope.launch {
            glowSpread.snapTo(0f)
            if (reduced) glow.snapTo(1f) else glow.animateTo(1f, GLOW_IN)
        }
    }

    /**
     * Lifts the lens, which travels to [index]. A finger that came down on the lens, at [main],
     * keeps where on it it took hold once it drags; one that came down elsewhere has the lens fly
     * under it.
     */
    fun liftAt(index: Int, main: Float, onLens: Boolean) {
        grab = if (onLens) slot.value - (geometry?.positionOf(main) ?: 0f) else 0f
        engaged = true
        dragging = false
        follow?.cancel()
        scope.launch { if (reduced) lift.snapTo(1f) else lift.animateTo(1f, LIFT) }
        if (!onLens) follow = scope.launch { if (reduced) slot.snapTo(index.toFloat()) else slot.animateTo(index.toFloat(), TRAVEL) }
    }

    /** Where the finger is, in slots, how far the bar pulls, and how fast the lens follows it, in slots a second. */
    private var dragTarget = 0f
    private var pullTarget = 0f
    private var dragVelocity = 0f
    private var pullVelocity = 0f
    private var dragging = false
    /** How far the lens stays from the finger, in slots: where it was taken hold of. */
    private var grab = 0f
    private var movedAt = 0L

    /**
     * Where the lens heads for a finger at [x], in slots: held back past either end, and onto a
     * slot the finger has stopped close to.
     */
    private fun lensTarget(x: Float, stopped: Boolean): Float {
        val g = geometry ?: return x
        val last = g.count - 1
        if (x < 0f || x > last) return overdragged(x, last)
        if (!stopped) return x
        val nearest = round(x)
        return if (abs(nearest - x) < GlassBar.SNAP_REACH) nearest else x
    }

    /**
     * Follows a finger at [at], in the bar's px. One loop runs for the whole drag, stepping a
     * spring toward wherever the finger is each frame: an animation started on every touch event
     * would be replaced before it drew a frame, and the lens would only move once the finger let go.
     */
    fun follow(at: Offset) {
        val g = geometry ?: return
        val main = if (g.vertical) at.y else at.x
        glowAt = at
        dragTarget = g.positionOf(main) + grab
        // Past either end the bar pulls after the finger.
        val overshoot = main - main.coerceIn(0f, g.length)
        pullTarget = rubberBand(overshoot, g.thickness * GlassBar.PULL_LIMIT)
        movedAt = System.nanoTime()
        if (dragging) return
        dragging = true
        dragVelocity = slot.velocity
        pullVelocity = 0f
        follow?.cancel()
        follow = scope.launch {
            var position = slot.value
            var pulled = pull.value
            var last = withFrameNanos { it }
            while (dragging) {
                val now = withFrameNanos { it }
                val target = lensTarget(dragTarget, stopped = System.nanoTime() - movedAt > STOPPED_NS)
                if (reduced) {
                    position = target
                    pulled = pullTarget
                    dragVelocity = 0f
                } else {
                    var remaining = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                    val omega = sqrt(FOLLOW_STIFFNESS)
                    val pullOmega = sqrt(TRACK_STIFFNESS)
                    while (remaining > 0f) {
                        val dt = min(remaining, 1f / 480f)
                        dragVelocity += (-FOLLOW_STIFFNESS * (position - target) - 2f * FOLLOW_DAMPING * omega * dragVelocity) * dt
                        position += dragVelocity * dt
                        pullVelocity += (-TRACK_STIFFNESS * (pulled - pullTarget) - 2f * pullOmega * pullVelocity) * dt
                        pulled += pullVelocity * dt
                        remaining -= dt
                    }
                }
                last = now
                slot.snapTo(position)
                pull.snapTo(pulled)
            }
        }
    }

    /** The tab the lens is over: what letting go chooses. */
    fun aimedSlot(): Int {
        val g = geometry ?: return 0
        return round(lensTarget(dragTarget, stopped = false)).toInt().coerceIn(0, g.count - 1)
    }

    /** Where a flick let go moving [velocity] px a second carries the lens. */
    fun flungSlot(velocity: Float): Int {
        val g = geometry ?: return 0
        val slots = if (g.stride > 0f) velocity / g.stride else 0f
        return flungTo(slot.value, slots, aimedSlot(), g.count - 1)
    }

    /** How fast the lens is moving now, in slots a second. */
    private val slotVelocity: Float get() = if (dragging) dragVelocity else slot.velocity

    /** The finger lets go: the bar lets its pull go and the light spreads as it fades. */
    private fun letGo() {
        scope.launch { if (reduced) pull.snapTo(0f) else pull.animateTo(0f, PRESS) }
        scope.launch { if (reduced) glow.snapTo(0f) else glow.animateTo(0f, GLOW_OUT) }
        scope.launch { if (reduced) glowSpread.snapTo(1f) else glowSpread.animateTo(1f, GLOW_OUT) }
        // A tap lets go before the swell has risen: it rises all the way first.
        settling?.cancel()
        settling = scope.launch {
            withTimeoutOrNull(600) { snapshotFlow { swell.value >= GlassBar.LIFT_SNAP }.first { it } }
            if (reduced) swell.snapTo(0f) else swell.animateTo(0f, PRESS)
        }
    }

    /**
     * Flies on to [index] and lands there, [onLanding] as it comes down: it stays lifted until it
     * has risen all the way and arrived, as the iOS lens does, even after a tap.
     */
    fun drop(index: Int, onLanding: (() -> Unit)? = null) {
        val target = index.toFloat()
        val velocity = slotVelocity
        dragging = false
        letGo()
        follow?.cancel()
        follow = scope.launch {
            val flight = launch { if (reduced) slot.snapTo(target) else slot.animateTo(target, TRAVEL, initialVelocity = velocity) }
            withTimeoutOrNull(900) {
                snapshotFlow { lift.value >= GlassBar.LIFT_SNAP && abs(slot.value - target) <= GlassBar.LIFT_RELEASE }.first { it }
            }
            onLanding?.invoke()
            if (reduced) lift.snapTo(0f) else lift.animateTo(0f, LIFT)
            flight.join()
            engaged = false
        }
    }

    /** Takes the lens away at once, the selection where [index] is. */
    fun dismiss(index: Int) {
        dragging = false
        letGo()
        follow?.cancel()
        scope.launch {
            lift.snapTo(0f)
            slot.snapTo(index.toFloat())
            engaged = false
        }
    }

    fun pulseSelection() {
        letGo()
        if (reduced) return
        scope.launch {
            pulse.snapTo(1f)
            pulse.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = 500f))
        }
    }

    /** Steps the lens's stretch by [seconds] toward what its speed and braking ask. */
    fun stepStretch(seconds: Float) {
        val dt0 = seconds.coerceIn(1e-4f, 0.05f)
        val velocity = slotVelocity
        val acceleration = (velocity - lastVelocity) / dt0
        lastVelocity = velocity
        val target = if (reduced) 0f else jellyTarget(velocity, acceleration)
        val omega = sqrt(JELLY_STIFFNESS)
        var remaining = dt0
        while (remaining > 0f) {
            val dt = min(remaining, 1f / 480f)
            stretchVelocity += (-JELLY_STIFFNESS * (stretch - target) - 2f * JELLY_DAMPING * omega * stretchVelocity) * dt
            stretch += stretchVelocity * dt
            remaining -= dt
        }
        if (abs(target) < 1e-4f && abs(stretch) < 3e-3f && abs(stretchVelocity) < 0.01f) {
            stretch = 0f
            stretchVelocity = 0f
        }
    }

    val stretching: Boolean get() = slot.isRunning || dragging || stretch != 0f

    /** The bar's transform under a press and a pull: its scale along and across it, and how far it moves along. */
    fun barScale(g: BarGeometry): Pair<Float, Float> {
        val swollen = 1f + swell.value * g.swellShare
        val pulled = 1f + abs(pull.value) / g.length * GlassBar.PULL_STRETCH
        return swollen * pulled to swollen
    }

    /**
     * The menu's indicator: the row it points at, eased toward [indicatorTarget] each frame
     * (between rows while it moves), and how much of it shows. It may begin as the lens, at
     * [carriedFrom] in the window, and after a pick it flies back into the bar's selection, at
     * [closingInto]; both follow the glass's own growth rather than a clock of their own.
     */
    var indicatorRow by mutableFloatStateOf(0f)
        private set
    var indicatorShow by mutableFloatStateOf(0f)
        private set
    private var indicatorTarget = 0f
    private var indicatorShowTarget = 0f
    var carriedFrom by mutableStateOf<Rect?>(null)
        private set
    var closingInto by mutableStateOf<Rect?>(null)
        private set
    /** The row of the page shown, or -1 when the page shown is not the menu's. */
    var chosenRow = -1

    /** Each row's rise as the menu opens: how far it still lies below its place (1 to 0), and how much of it shows. */
    var rowDrops: List<Animatable<Float, AnimationVector1D>> = emptyList()
        private set
    var rowShows: List<Animatable<Float, AnimationVector1D>> = emptyList()
        private set
    private var rising: Job? = null

    /** Whether the menu's layer is in sight: open, or folding back. */
    val menuShown: Boolean get() = menuOpen || open.value > 0.001f

    /** The system's back gesture while the menu is open, which folds it part way under the finger. */
    var back: PredictiveBack? = null
    /** How much of the gesture's fold the menu keeps as it closes: let go, it folds on from there. */
    private var foldKept by mutableFloatStateOf(1f)

    /** How far the glass has grown into the menu, the back gesture's fold taken off. */
    val grown: Float
        get() {
            val fold = if (menuOpen) 1f - BACK_FOLD * (back?.progress ?: 0f) else foldKept
            return open.value * fold
        }

    /** Steps the indicator by [seconds] toward its row and its showing, without bouncing. */
    fun stepIndicator(seconds: Float) {
        if (reduced) {
            indicatorRow = indicatorTarget
            indicatorShow = indicatorShowTarget
            return
        }
        val dt = seconds.coerceIn(0f, 0.05f)
        indicatorRow += (indicatorTarget - indicatorRow) * (1f - exp(-dt / INDICATOR_FOLLOW))
        indicatorShow += (indicatorShowTarget - indicatorShow) * (1f - exp(-dt / INDICATOR_FADE))
    }

    /** The lens in the window as it is drawn now, with the bar's swell and pull. */
    fun lensInWindow(): Rect {
        val g = geometry ?: return Rect.Zero
        val local = lensRect(this, g, bar.width, bar.height)
        val (along, across) = barScale(g)
        val sx = if (g.vertical) across else along
        val sy = if (g.vertical) along else across
        val tx = if (g.vertical) 0f else pull.value
        val ty = if (g.vertical) pull.value else 0f
        val cx = bar.width / 2f
        val cy = bar.height / 2f
        return Rect(
            bar.left + cx + (local.left - cx) * sx + tx, bar.top + cy + (local.top - cy) * sy + ty,
            bar.left + cx + (local.right - cx) * sx + tx, bar.top + cy + (local.bottom - cy) * sy + ty,
        )
    }

    /** The selection resting on slot [index], in the window. */
    fun restInWindow(index: Int): Rect {
        val g = geometry ?: return Rect.Zero
        val c = g.center(index)
        val local = if (g.vertical) Rect(bar.width / 2f - g.restCross / 2f, c - g.restMain / 2f, bar.width / 2f + g.restCross / 2f, c + g.restMain / 2f)
        else Rect(c - g.restMain / 2f, bar.height / 2f - g.restCross / 2f, c + g.restMain / 2f, bar.height / 2f + g.restCross / 2f)
        return local.translate(bar.topLeft)
    }

    /** Row [index], fractional while the indicator moves, in the window. */
    fun rowInWindow(index: Float): Rect {
        val m = menuRect()
        val pad = px(GlassBar.MENU_PADDING)
        val row = px(rowHeight)
        return Rect(m.left + pad, m.top + pad + index * row, m.right - pad, m.top + pad + (index + 1) * row)
    }

    /** Makes a drop and a showing for each of [count] rows, at rest in their places. */
    fun ensureRows(count: Int) {
        if (rowDrops.size == count) return
        rowDrops = List(count) { Animatable(0f) }
        rowShows = List(count) { Animatable(1f) }
    }

    /** The rows rise into place one after another, from the one nearest the bar up. */
    private fun riseRows() {
        rising?.cancel()
        val drops = rowDrops
        val shows = rowShows
        rising = scope.launch {
            drops.forEach { it.snapTo(if (reduced) 0f else 1f) }
            shows.forEach { it.snapTo(if (reduced) 1f else 0f) }
            if (reduced) return@launch
            drops.indices.forEach { index ->
                val order = drops.size - 1 - index
                launch {
                    delay(ROW_RISE_START_MS + ROW_RISE_STAGGER_MS * order)
                    launch { drops[index].animateTo(0f, ROW) }
                    shows[index].animateTo(1f, tween(ROW_FADE_MS, easing = ROW_FADE_EASING))
                }
            }
        }
    }

    /**
     * Opens the menu: from a tap, its indicator on the page shown; from the lens dragged there
     * ([lens], in the window), the lens turns into the indicator on the row nearest the bar.
     */
    fun openMenu(lens: Rect? = null) {
        if (menuOpen || rows == 0) return
        foldKept = 1f
        menuOpen = true
        closingInto = null
        letGo()
        scope.launch {
            if (reduced) open.snapTo(1f) else open.animateTo(1f, MENU_OPEN)
        }
        strike(PINCH_OPEN, PINCH_OPEN_STIFFNESS)
        riseRows()
        val row = if (lens != null) rows - 1 else chosenRow
        highlighted = if (lens != null) row else -1
        carriedFrom = lens
        indicatorTarget = row.coerceAtLeast(0).toFloat()
        indicatorRow = indicatorTarget
        indicatorShowTarget = if (row >= 0) 1f else 0f
        indicatorShow = indicatorShowTarget
    }

    /**
     * Points the indicator at [row] under a finger, or, with -1, at nothing; [lifted] the finger
     * let go without picking, the indicator goes back to the page shown.
     */
    fun point(row: Int, lifted: Boolean = false) {
        highlighted = if (lifted) -1 else row
        val to = if (lifted) chosenRow else row
        if (to >= 0) indicatorTarget = to.toFloat()
        indicatorShowTarget = if (to >= 0) 1f else 0f
    }

    /**
     * Folds the menu back into the bar. With [into], the row picked, its indicator flies back
     * into the bar's last slot, whose page that row is, and becomes the selection there.
     */
    fun closeMenu(into: Int = -1) {
        if (!menuOpen) return
        foldKept = 1f - BACK_FOLD * (back?.progress ?: 0f)
        menuOpen = false
        highlighted = -1
        carriedFrom = null
        val g = geometry
        if (into >= 0 && g != null) {
            indicatorTarget = into.toFloat()
            indicatorRow = indicatorTarget
            indicatorShowTarget = 1f
            indicatorShow = 1f
            closingInto = restInWindow(g.count - 1)
            // The bar comes back with its selection already where the indicator lands.
            scope.launch { slot.snapTo((g.count - 1).toFloat()) }
        }
        scope.launch { if (reduced) open.snapTo(0f) else open.animateTo(0f, MENU_CLOSE) }
        strike(PINCH_CLOSE * max(0f, 1f - pinch.value / PINCH_CLOSE), PINCH_CLOSE_STIFFNESS)
    }

    /** Takes the menu away at once: the bar it folds into is going, or a press wants it now. */
    fun dismissMenu() {
        menuOpen = false
        highlighted = -1
        carriedFrom = null
        closingInto = null
        indicatorShowTarget = 0f
        indicatorShow = 0f
        rising?.cancel()
        scope.launch {
            open.snapTo(0f)
            pinch.snapTo(0f)
        }
    }

    /** Draws the glass in along the bar at once and lets it out smoothly: a struck critically damped spring peaks at its velocity over (omega e). */
    private fun strike(peakShare: Float, stiffness: Float) {
        if (reduced || peakShare <= 0f) return
        val omega = sqrt(stiffness)
        scope.launch {
            pinch.animateTo(0f, spring(dampingRatio = 1f, stiffness = stiffness), initialVelocity = max(pinch.velocity, peakShare * omega * E.toFloat()))
        }
    }

    /** The menu, grown out of the bar, in the window. */
    fun menuRect(): Rect {
        val b = bar
        val height = rows * px(rowHeight) + px(GlassBar.MENU_PADDING) * 2
        val g = geometry
        return if (g?.vertical == true) {
            val width = px(GlassBar.MENU_MIN_WIDTH)
            if (menuLeft) Rect(b.right - width, b.bottom - height, b.right, b.bottom) else Rect(b.left, b.bottom - height, b.left + width, b.bottom)
        } else {
            val width = max(b.width, px(GlassBar.MENU_MIN_WIDTH))
            Rect(b.center.x - width / 2f, b.bottom - height, b.center.x + width / 2f, b.bottom)
        }
    }

    /** The row at [p] in the window, or -1: a finger a little to either side still picks. */
    fun rowAt(p: Offset): Int {
        if (rows <= 0) return -1
        val menu = menuRect()
        val slack = px(GlassBar.ROW_SLACK)
        if (p.x < menu.left - slack || p.x > menu.right + slack || p.y < menu.top || p.y > menu.bottom) return -1
        val along = p.y - menu.top - px(GlassBar.MENU_PADDING)
        return floor(along / px(rowHeight)).toInt().coerceIn(0, rows - 1)
    }
}

@Composable
internal fun rememberGlassTabBarState(): GlassTabBarState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val state = remember(scope, density) { GlassTabBarState(scope, density) }
    state.reduced = LocalReducedMotion.current
    // The glass's shader made in the background once the app has settled, rather than as the
    // first press lifts the lens.
    LaunchedEffect(Unit) {
        delay(SHADER_WARM_DELAY_MS)
        withContext(Dispatchers.Default) { refractionShaders }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.menuShown }.collect { shown ->
            if (!shown) return@collect
            var last = withFrameNanos { it }
            while (state.menuShown) {
                val now = withFrameNanos { it }
                state.stepIndicator((now - last) / 1e9f)
                last = now
            }
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.stretching }.collect { moving ->
            if (!moving) return@collect
            var last = withFrameNanos { it }
            while (state.stretching) {
                val now = withFrameNanos { it }
                state.stepStretch((now - last) / 1e9f)
                last = now
            }
        }
    }
    return state
}

/** A colour matrix that saturates by [saturation] and scales brightness by [brightness]. */
private fun glassMatrix(saturation: Float, brightness: Float): ColorFilter {
    val matrix = ColorMatrix().apply { setToSaturation(saturation) }
    if (brightness != 1f) {
        matrix.timesAssign(ColorMatrix(floatArrayOf(brightness, 0f, 0f, 0f, 0f, 0f, brightness, 0f, 0f, 0f, 0f, 0f, brightness, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    }
    return ColorFilter.colorMatrix(matrix)
}

/**
 * The bar's glass, after prism_ui's pill as iOS 27 draws its tab bar: the page blurred and
 * saturated under a thin tint, light or, in dark mode, the surface's.
 */
@Composable
private fun barGlassStyle(): HazeBlurStyle {
    val dark = LocalDarkTheme.current
    val tint = tokens.glass
    val page = tokens.bg
    return remember(tint, page, dark) {
        HazeBlurStyle {
            blurRadius(Blur.glass)
            noiseFactor(0f)
            backgroundColor(page)
            colorEffects(listOf(HazeColorEffect.colorFilter(glassMatrix(if (dark) 1.925f else 2.1f, 1f)), HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = 0.94f)))
        }
    }
}

/** The menu's glass, thicker than the bar's so its rows read over anything, as prism_ui's menu. */
@Composable
private fun menuGlassStyle(): HazeBlurStyle {
    val dark = LocalDarkTheme.current
    val tint = tokens.glassMenu
    val page = tokens.bg
    return remember(tint, page, dark) {
        HazeBlurStyle {
            blurRadius(Blur.glassMenu)
            noiseFactor(0f)
            backgroundColor(page)
            colorEffects(listOf(HazeColorEffect.colorFilter(glassMatrix(if (dark) 1.75f else 2f, if (dark) 1.8f else 1.1f)), HazeColorEffect.tint(tint)))
            fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = 0.94f)))
        }
    }
}

/** The bar's rim: light just inside its top and bottom alike, none down its ends. */
@Composable
private fun rimBrush(): Brush {
    val light = tokens.glassRim
    return Brush.verticalGradient(0f to light, 0.3f to Color.Transparent, 0.7f to Color.Transparent, 1f to light)
}

/**
 * The platter the chosen tab rests on: a light one in light mode, and in dark mode one darker
 * than the bar, sunk into it, as the iOS tab bar marks its selection.
 */
@Composable
private fun platterColor(): Color = tokens.glassPlatter

/** The bar's transform under a press and a pull, about its middle. */
private fun GraphicsLayerScope.barTransform(state: GlassTabBarState, g: BarGeometry) {
    val (along, across) = state.barScale(g)
    if (g.vertical) {
        scaleX = across
        scaleY = along
        translationY = state.pull.value
    } else {
        scaleX = along
        scaleY = across
        translationX = state.pull.value
    }
}

/**
 * The bar: [slots] along it, the last the menu's when [menu] has rows, [selected] the slot on
 * the selection. [onSelect] takes a tab chosen, [onReselect] the chosen one tapped again. It
 * takes [GlassBar.HIT_SLOP] more on every side than it shows, for touches that just miss it.
 */
@Composable
internal fun GlassTabBar(
    state: GlassTabBarState,
    slots: List<BarSlot>,
    selected: Int,
    menu: List<BarSlot>,
    vertical: Boolean,
    haze: HazeState,
    onSelect: (Int) -> Unit,
    onReselect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** The most the bar may take along its length; it overlaps its slots more to fit. */
    maxLength: Dp = Dp.Infinity,
) {
    val density = LocalDensity.current
    val slop = GlassBar.HIT_SLOP.dp
    val maxPx = if (maxLength == Dp.Infinity) Float.MAX_VALUE else with(density) { (maxLength - slop * 2).toPx() }
    val geometry = remember(slots.size, vertical, density, maxPx) { BarGeometry(slots.size, vertical, density.density, maxPx) }
    val haptics = rememberHaptics()
    val hasMenu = menu.isNotEmpty()
    state.geometry = geometry
    state.rows = menu.size
    LaunchedEffect(selected, geometry) { state.rest(selected) }
    val currentSelected by rememberUpdatedState(selected)
    val currentHasMenu by rememberUpdatedState(hasMenu)
    val select by rememberUpdatedState(onSelect)
    val reselect by rememberUpdatedState(onReselect)

    val lengthDp = with(density) { geometry.length.toDp() }
    val thickDp = GlassBar.THICKNESS.dp
    val barWidth = if (vertical) thickDp else lengthDp
    val barHeight = if (vertical) lengthDp else thickDp
    val capsule = RoundedCornerShape(50)
    val style = barGlassStyle()
    val rim = rimBrush()
    val platter = platterColor()
    val dark = LocalDarkTheme.current
    val accent = tokens.accent
    // Under the lens the icons are magnified in ink, as Here marks a choice, not tinted as iOS does.
    val ink = tokens.tx
    val page = tokens.bg
    val menuLabel = stringResource(Res.string.tab_menu_open)
    val lensOptics = remember(dark) { LensOptics.lens(dark) }
    val contentOptics = remember(dark) { LensOptics.content(dark) }
    val room = GlassBar.EFFECT_ROOM.dp
    val slopPx = with(density) { slop.toPx() }

    Box(
        modifier
            .size(barWidth + slop * 2, barHeight + slop * 2)
            // Grown into the menu, the bar is the menu's glass, which the menu's layer draws.
            .graphicsLayer { alpha = if (state.open.value > 0.001f || state.menuOpen) 0f else 1f }
            // One gesture handler for the bar's life: the bar's length may change under a finger.
            .pointerInput(state) {
                barGestures(state, { state.geometry ?: geometry }, slopPx, { currentHasMenu }, { currentSelected }, haptics, { select(it) }, { reselect(it) })
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(barWidth, barHeight)
                .onGloballyPositioned {
                    state.bar = it.boundsInRoot()
                    state.touchOrigin = state.bar.topLeft - Offset(slopPx, slopPx)
                }
                // One group of tabs, read out as which of how many.
                .semantics {
                    selectableGroup()
                    collectionInfo = if (vertical) CollectionInfo(slots.size, 1) else CollectionInfo(1, slots.size)
                },
        ) {
            // No shadow under the glass, as iOS's tab bar has none: in light mode, a faint dark line
            // round it, outside it, in a layer of its own that the bending glass can't cut off.
            val glassLine = tokens.glassLine
            if (glassLine.alpha > 0f) {
                Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) {
                    val line = 0.67.dp.toPx()
                    drawRoundRect(
                        glassLine, Offset(-line / 2f, -line / 2f), Size(size.width + line, size.height + line),
                        CornerRadius(min(size.width, size.height) / 2f + line / 2f), style = Stroke(line),
                    )
                }
            }
            // The glass, its platter and the press's light, bent under the lens's rim.
            EffectLayer(state, geometry, room, effect = { roomPx -> lensRenderEffect(state, geometry, lensOptics, page, roomPx) }) {
                // The blur in a node of its own: what moves on the glass is drawn over it, so the
                // page under the bar is blurred again only when the page changes.
                Box(
                    Modifier.fillMaxSize()
                        .clip(capsule)
                        .hazeBlur(HazeInput.Sources(haze), style)
                        .border(1.3.dp, rim, capsule),
                )
                Box(
                    Modifier.fillMaxSize()
                        .clip(capsule)
                        .drawBehind {
                            drawPlatter(state, geometry, platter)
                            drawGlow(state, geometry)
                        },
                )
            }
            // The lens's soft shadow round it, which nothing clips.
            Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) { drawLensShadow(state, geometry, dark) }
            if (refractionShaders == null) {
                // Without a shader for the glass, a pane stands for the lens.
                Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) { drawLensPane(state, geometry, dark, rim) }
            }
            // The icons: as they are outside the lens, and inside it in ink, magnified and bent.
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { barTransform(state, geometry) }
                    .drawWithContent {
                        val scope = this
                        drawOutsideLens(state, geometry) { scope.drawContent() }
                    },
            ) { Glyphs(geometry, slots, selected, hasMenu, tint = null) }
            EffectLayer(state, geometry, room, effect = { roomPx -> lensRenderEffect(state, geometry, contentOptics, null, roomPx) }) {
                Box(
                    Modifier.fillMaxSize().drawWithContent {
                        val scope = this
                        drawInsideLens(state, geometry) { scope.drawContent() }
                    },
                ) {
                    Glyphs(geometry, slots, selected, hasMenu, tint = ink)
                }
            }
            // The dots over everything: no glass bends or covers an owner's mark.
            Canvas(Modifier.fillMaxSize().graphicsLayer { barTransform(state, geometry) }) {
                slots.forEachIndexed { index, slot ->
                    if (slot.dot == null) return@forEachIndexed
                    val c = geometry.center(index)
                    val reach = GlassBar.DOT_REACH.dp.toPx() * 0.85f
                    val at = if (geometry.vertical) Offset(size.width / 2f + reach, c - reach) else Offset(c + reach, size.height / 2f - reach)
                    drawCircle(accent, GlassBar.DOT.dp.toPx() / 2f, at)
                }
            }
            // What a screen reader finds: each slot, the last opening the menu.
            slots.forEachIndexed { index, slot ->
                val isMenu = hasMenu && index == slots.lastIndex
                val c = with(density) { geometry.center(index).toDp() }
                val half = with(density) { (geometry.item / 2f).toDp() }
                Box(
                    Modifier
                        .offset(if (vertical) 0.dp else c - half, if (vertical) c - half else 0.dp)
                        .size(if (vertical) thickDp else half * 2, if (vertical) half * 2 else thickDp)
                        .testTag(if (isMenu) "tab_menu" else "tab_${slot.key}")
                        .semantics {
                            contentDescription = slot.label
                            slot.dot?.let { stateDescription = it }
                            collectionItemInfo = if (vertical) CollectionItemInfo(index, 1, 0, 1) else CollectionItemInfo(0, 1, index, 1)
                            role = Role.Tab
                            this.selected = index == selected
                            if (isMenu) {
                                // Its page, or the menu once that page is shown; the menu also as an action of its own.
                                onClick(if (index == currentSelected) menuLabel else null) {
                                    if (index == currentSelected) state.openMenu() else select(index)
                                    true
                                }
                                customActions = listOf(CustomAccessibilityAction(menuLabel) { state.openMenu(); true })
                            } else {
                                onClick { if (index == currentSelected) reselect(index) else select(index); true }
                            }
                        },
                )
            }
        }
    }
}

/**
 * A layer with the bar's transform and a render effect, with [room] around the bar to draw in:
 * a render effect draws nothing outside its layer, and the lens stands out of the bar.
 */
@Composable
private fun EffectLayer(
    state: GlassTabBarState,
    geometry: BarGeometry,
    room: Dp,
    effect: GraphicsLayerScope.(roomPx: Float) -> RenderEffect?,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val roomPx = with(density) { room.toPx() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val extra = (roomPx * 2).toInt()
                    val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth + extra, constraints.maxHeight + extra))
                    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(-extra / 2, -extra / 2) }
                }
                .graphicsLayer {
                    barTransform(state, geometry)
                    renderEffect = effect(roomPx)
                }
                .padding(room),
        ) { content() }
    }
}

/** The bar's icons, each centred on its slot, in [tint] or their own colours. */
@Composable
private fun Glyphs(geometry: BarGeometry, slots: List<BarSlot>, selected: Int, hasMenu: Boolean, tint: Color?) {
    slots.forEachIndexed { index, slot ->
        BarGlyph(geometry, index, slot, index == selected, chevron = hasMenu && index == slots.lastIndex, tint = tint)
    }
}

/** One icon on the bar, the last slot's with its chevron. */
@Composable
private fun BarGlyph(geometry: BarGeometry, index: Int, slot: BarSlot, chosen: Boolean, chevron: Boolean, tint: Color?) {
    val reduced = LocalReducedMotion.current
    val own by animateColorAsState(if (chosen) tokens.tx else tokens.tx3, if (reduced) snap() else AppTheme.motionScheme.fastEffectsSpec(), label = "tab")
    val color = tint ?: own
    val glyph = GlassBar.GLYPH.dp
    val extra = if (chevron) GlassBar.CHEVRON + GlassBar.CHEVRON_GAP else 0f
    val center = geometry.center(index)
    Box(
        Modifier
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    val x = if (geometry.vertical) (constraints.maxWidth - placeable.width) / 2 else (center - placeable.width / 2f).toInt()
                    val y = if (geometry.vertical) (center - placeable.height / 2f).toInt() else (constraints.maxHeight - placeable.height) / 2
                    placeable.place(x, y)
                }
            }
            .size(glyph + extra.dp, glyph),
    ) {
        Icon(if (chosen) slot.selectedIcon else slot.icon, contentDescription = null, Modifier.size(glyph).align(Alignment.CenterStart), tint = color)
        if (chevron) {
            // Up and down, muted beside the glyph: the slot opens a menu of pages.
            Canvas(Modifier.size(GlassBar.CHEVRON.dp, glyph).align(Alignment.CenterEnd)) {
                val scale = GlassBar.CHEVRON_SCALE
                val reach = 4.6.dp.toPx() * scale
                val leg = 4.2.dp.toPx() * scale
                val gap = 2.6.dp.toPx() * scale
                val cx = size.width / 2f
                val cy = size.height / 2f
                val stroke = Stroke(1.9.dp.toPx() * scale, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val ink = color.copy(alpha = color.alpha * GlassBar.CHEVRON_ALPHA)
                drawPath(Path().apply { moveTo(cx - reach, cy - gap); lineTo(cx, cy - gap - leg); lineTo(cx + reach, cy - gap) }, ink, style = stroke)
                drawPath(Path().apply { moveTo(cx - reach, cy + gap); lineTo(cx, cy + gap + leg); lineTo(cx + reach, cy + gap) }, ink, style = stroke)
            }
        }
    }
}

/** The lens's length along the bar now: from the platter's to the lifted lens's, drawn out by its stretch. */
private fun lensMain(state: GlassTabBarState, g: BarGeometry): Float =
    (g.restMain + g.lensGrowth * state.lift.value) * (1f + state.stretch)

private fun lensCross(state: GlassTabBarState, g: BarGeometry): Float =
    (g.restCross + g.lensGrowth * state.lift.value) * (1f - state.stretch * GlassBar.JELLY_ASPECT)

private fun lensRect(state: GlassTabBarState, g: BarGeometry, width: Float, height: Float): Rect {
    val pulse = 1f + 0.06f * state.pulse.value
    val main = lensMain(state, g) * pulse
    val cross = lensCross(state, g) * pulse
    val c = state.center
    return if (g.vertical) Rect(width / 2f - cross / 2f, c - main / 2f, width / 2f + cross / 2f, c + main / 2f)
    else Rect(c - main / 2f, height / 2f - cross / 2f, c + main / 2f, height / 2f + cross / 2f)
}

/** The lens's outline, into one path kept for it: drawn every frame the lens is up. */
private val lensOutline = Path()

private fun lensPath(r: Rect): Path = lensOutline.apply {
    rewind()
    val radius = min(r.width, r.height) / 2f
    addRoundRect(RoundRect(r, CornerRadius(radius)))
}

/** The platter under the chosen tab, clearing as it lifts into the lens. */
private fun DrawScope.drawPlatter(state: GlassTabBarState, g: BarGeometry, platter: Color) {
    val shown = 1f - state.lift.value.coerceIn(0f, 1f)
    if (shown <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    drawRoundRect(platter.copy(alpha = platter.alpha * shown), r.topLeft, r.size, CornerRadius(min(r.width, r.height) / 2f))
}

/** The light a press sheds from the finger, washed over the bar and spreading as it fades. */
private fun DrawScope.drawGlow(state: GlassTabBarState, g: BarGeometry) {
    val glow = state.glow.value
    if (glow <= 0.001f) return
    val strength = GlassBar.GLOW_PEAK * glow * glow
    val reach = GlassBar.GLOW_REACH.dp.toPx() * (1f + GlassBar.GLOW_GROWTH * state.glowSpread.value)
    drawRect(Color.White.copy(alpha = strength * GlassBar.GLOW_WASH))
    // A Gaussian's fall as a radial gradient reaching twice its spread.
    val centre = Color.White.copy(alpha = strength * (1f - GlassBar.GLOW_WASH))
    drawCircle(
        Brush.radialGradient(
            0f to centre, 0.35f to centre.copy(alpha = centre.alpha * 0.6f), 0.7f to centre.copy(alpha = centre.alpha * 0.14f), 1f to Color.Transparent,
            center = state.glowAt, radius = reach * 2f,
        ),
        radius = reach * 2f,
        center = state.glowAt,
    )
}

/** The lens's soft drop, outside it only. */
private fun DrawScope.drawLensShadow(state: GlassTabBarState, g: BarGeometry, dark: Boolean) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    val radius = min(r.width, r.height) / 2f
    val shadow = GlassShadows.lens
    val alpha = (if (dark) shadow.dark else shadow.light) * up
    clipPath(lensPath(r), ClipOp.Difference) {
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.Black.copy(alpha = alpha).toArgb()
                maskFilter = BlurMaskFilter(shadow.blur.toPx(), BlurMaskFilter.Blur.NORMAL)
            }
            val dy = shadow.y.toPx()
            canvas.nativeCanvas.drawRoundRect(r.left, r.top + dy, r.right, r.bottom + dy, radius, radius, paint)
        }
    }
}

/** Where the glass can't be drawn: a light pane with a rim for the lens. */
private fun DrawScope.drawLensPane(state: GlassTabBarState, g: BarGeometry, dark: Boolean, rim: Brush) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    val radius = CornerRadius(min(r.width, r.height) / 2f)
    drawRoundRect(Color.White.copy(alpha = (if (dark) 0.1f else 0.55f) * up), r.topLeft, r.size, radius)
    drawRoundRect(rim, r.topLeft, r.size, radius, alpha = up, style = Stroke(1.2.dp.toPx()))
}

/** Draws [content] outside the lens, and inside it fading out as the lens lifts. */
private fun DrawScope.drawOutsideLens(state: GlassTabBarState, g: BarGeometry, content: DrawScope.() -> Unit) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) {
        content()
        return
    }
    val path = lensPath(lensRect(state, g, size.width, size.height))
    clipPath(path, ClipOp.Difference) { content() }
    // Fading needs a layer of its own; once the lens is up there is nothing left to fade.
    if (up < 0.999f) {
        drawIntoCanvas { canvas ->
            val bounds = Rect(Offset.Zero, size)
            canvas.saveLayer(bounds, Paint().apply { alpha = 1f - up })
            clipPath(path) { content() }
            canvas.restore()
        }
    }
}

/** Draws [content] inside the lens, magnified about its middle as it lifts, coming in as it does. */
private fun DrawScope.drawInsideLens(state: GlassTabBarState, g: BarGeometry, content: DrawScope.() -> Unit) {
    val up = state.lift.value.coerceIn(0f, 1f)
    if (up <= 0.001f) return
    val r = lensRect(state, g, size.width, size.height)
    val inside: DrawScope.() -> Unit = {
        clipPath(lensPath(r)) {
            scale(1f + GlassBar.LENS_MAGNIFY * up, r.center) { content() }
        }
    }
    // Fading needs a layer of its own, but not once the lens is all the way up.
    if (up >= 0.999f) {
        inside()
        return
    }
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = up })
        inside()
        canvas.restore()
    }
}

/** The glass's optics, after prism_ui's lens styles measured on iOS 27, lengths in dp. */
internal class LensOptics(
    val refraction: Float,
    val bevel: Float,
    val dispersion: Float,
    val rim: Float,
    val rimWidth: Float,
    val hairline: Float,
    val endShade: Float,
    val brightness: Float,
) {
    companion object {
        /** The lens over the bar: raised, bending outward round its rim, lit and outlined. */
        fun lens(dark: Boolean) = LensOptics(
            refraction = -4.3f, bevel = 5.5f, dispersion = 6.5f, rim = if (dark) 0.3f else 0.6f, rimWidth = 1.1f,
            hairline = 0.42f, endShade = 0.045f, brightness = if (dark) 1.33f else 1f,
        )

        /** What the lens shows of the icons under it: bent in at its rim, unlit. */
        fun content(dark: Boolean) = LensOptics(
            refraction = 14f, bevel = 11.2f, dispersion = 3.6f, rim = 0f, rimWidth = 1f,
            hairline = 0f, endShade = 0f, brightness = if (dark) 1.33f else 1f,
        )
    }
}

// The lens's glass, after prism_ui's liquid_glass.frag (a Liquid Glass pane fitted to iOS 27) for
// a rounded rectangle: a raised lens reads outward along its normal by nothing at the rim and its
// full depth a bevel in, easing off toward the middle, a flat one reads from inside along a bevel
// of circular profile; red and blue part along the rim; the top and bottom are lit just inside a
// dark line that takes the outermost pixel; the rounded ends darken a little. What it reads beyond
// what the layer holds is [backdrop], the page, unless that is clear.
private const val LENS_GLASS = """
uniform shader content;
uniform float4 lens;
uniform float dp;
uniform float strength;
uniform float refraction;
uniform float bevel;
uniform float dispersion;
uniform float rim;
uniform float rimWidth;
uniform float hairline;
uniform float endShade;
uniform float brightness;
uniform half4 backdrop;

half4 sampleAt(float2 p) {
    half4 c = content.eval(p);
    return c + backdrop * (1.0 - c.a);
}

half4 main(float2 p) {
    float2 c = (lens.xy + lens.zw) * 0.5;
    float2 h = (lens.zw - lens.xy) * 0.5;
    float r = min(h.x, h.y);
    float2 cp = p - c;
    float2 q = abs(cp) - h + r;
    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    // Half a pixel past the rim the pane still covers part of the pixel: its edge is smooth.
    if (d > 0.5 || strength <= 0.0) return content.eval(p);
    float inset = max(-d, 0.0);
    float2 n = (q.x > 0.0 && q.y > 0.0) ? normalize(q) : (q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0));
    n *= float2(cp.x < 0.0 ? -1.0 : 1.0, cp.y < 0.0 ? -1.0 : 1.0);
    float bev = max(min(bevel * dp, r * 0.5), 0.001);
    float2 shift;
    if (refraction < 0.0) {
        shift = n * (-refraction * dp) * smoothstep(0.0, bev, inset) * (1.0 - smoothstep(bev, r, inset));
    } else {
        float rise = 1.0 - clamp(inset / bev, 0.0, 1.0);
        float depth = min(refraction * dp, r) * (1.0 - sqrt(1.0 - rise * rise));
        shift = -n * depth;
    }
    shift *= strength;
    half4 base = sampleAt(p + shift);
    float partReach = 10.0 * dp;
    float partHold = 7.0 * dp;
    if (dispersion > 0.0 && inset < partReach) {
        float2 part = n.yx * 0.5 * dispersion * dp
            * (0.6 + 0.4 * abs(n.y) * max(1.0 - inset / partHold, 0.0))
            * (1.0 - smoothstep(partHold, partReach, inset)) * strength;
        half4 red = sampleAt(p + shift + part);
        half4 blue = sampleAt(p + shift - part);
        base = half4(red.r, base.g, blue.b, max(base.a, max(red.a, blue.a)));
    }
    half a = base.a;
    half3 color = base.rgb * mix(1.0, brightness, strength);
    color *= 1.0 - endShade * strength * abs(n.x) * exp(-inset / (3.0 * dp));
    float line = 0.67 * dp;
    float facing = smoothstep(0.65, 0.95, abs(n.y));
    float band = clamp(1.0 - max(inset - line, 0.0) / (rimWidth * dp), 0.0, 1.0);
    float shine = min(rim * facing * band, 1.0) * strength;
    color += (half3(a) - color) * shine;
    // The dark line takes the outermost pixel: what lies under it, unbent, darkened.
    float lineCover = clamp(line - inset + 0.5, 0.0, 1.0) * strength;
    if (hairline > 0.0 && lineCover > 0.0) {
        half4 under = sampleAt(p);
        half3 darker = max(under.rgb - 0.298 * under.a, 0.22 * under.rgb);
        color = mix(color, mix(under.rgb, darker, hairline), lineCover);
        a = mix(a, under.a, lineCover);
    }
    half4 glass = half4(min(color, half3(a)), a);
    return mix(content.eval(p), glass, clamp(0.5 - d, 0.0, 1.0));
}
"""

/** One shader each for the lens over the bar and for what it shows of the icons: their uniforms differ. Android 13 on. */
private val refractionShaders: Pair<RuntimeShader, RuntimeShader>? by lazy {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        null
    } else {
        // A shader the device can't compile leaves the lens to the pane drawn without one.
        runCatching { RuntimeShader(LENS_GLASS) to RuntimeShader(LENS_GLASS) }
            .onFailure { Log.w("Moments", "The tab bar's glass shader didn't compile", it) }
            .getOrNull()
    }
}

/** The lens's glass over this layer, which holds the bar [room] in from its edges; [backdrop] what lies beyond the bar, or null to leave it clear. */
private fun GraphicsLayerScope.lensRenderEffect(state: GlassTabBarState, g: BarGeometry, optics: LensOptics, backdrop: Color?, room: Float): RenderEffect? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    val up = state.lift.value
    if (up <= 0.001f) return null
    val shaders = refractionShaders ?: return null
    val shader = if (backdrop != null) shaders.first else shaders.second
    val barWidth = size.width - room * 2
    val barHeight = size.height - room * 2
    val r = lensRect(state, g, barWidth, barHeight).translate(room, room)
    shader.setFloatUniform("lens", r.left, r.top, r.right, r.bottom)
    shader.setFloatUniform("dp", density)
    shader.setFloatUniform("strength", up.coerceIn(0f, 1f))
    shader.setFloatUniform("refraction", optics.refraction)
    shader.setFloatUniform("bevel", optics.bevel)
    shader.setFloatUniform("dispersion", optics.dispersion)
    shader.setFloatUniform("rim", optics.rim)
    shader.setFloatUniform("rimWidth", optics.rimWidth)
    shader.setFloatUniform("hairline", optics.hairline)
    shader.setFloatUniform("endShade", optics.endShade)
    shader.setFloatUniform("brightness", optics.brightness)
    val b = backdrop ?: Color.Transparent
    shader.setFloatUniform("backdrop", b.red * b.alpha, b.green * b.alpha, b.blue * b.alpha, b.alpha)
    return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
}

/**
 * A press on the bar, measured from [slop] outside it: a tap, a drag of the lens, or the menu
 * opened from the last slot.
 */
private suspend fun PointerInputScope.barGestures(
    state: GlassTabBarState,
    geometry: () -> BarGeometry,
    slop: Float,
    hasMenu: () -> Boolean,
    selected: () -> Int,
    haptics: Haptics,
    onSelect: (Int) -> Unit,
    onReselect: (Int) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    // A press while the menu is still folding ends the fold: the bar under the finger is the bar.
    if (!state.menuOpen && state.open.value > 0f) state.dismissMenu()
    fun local(p: Offset) = p - Offset(slop, slop)
    val vertical = geometry().vertical
    fun main(p: Offset) = if (vertical) p.y else p.x
    val menu = hasMenu()
    val last = geometry().count - 1
    val at0 = local(down.position)
    val start = geometry().slotAt(main(at0))
    state.press(at0)
    val chosen = selected()
    // The last slot already shown, a press on it opens the menu at once; otherwise it is a tab
    // like the others, and holding on it, or sliding up off it, opens the menu.
    if (menu && start == last && chosen == last) {
        down.consume()
        haptics.tick()
        state.openMenu()
        trackMenu(state, down.id, haptics)
        return@awaitEachGesture
    }
    if (start == chosen) {
        // A quick tap on the chosen tab only pulses it; a hold lifts the lens.
        val up = withTimeoutOrNull(GlassBar.RESELECT_TAP_MS) { waitForUpOrCancellation() }
        if (up != null) {
            up.consume()
            state.pulseSelection()
            onReselect(chosen)
            return@awaitEachGesture
        }
    }
    down.consume()
    val tracker = VelocityTracker()
    tracker.addPointerInputChange(down)
    var at = at0
    state.liftAt(start, main(at), onLens = start == chosen)
    var moved = false
    var dwellAt = main(at)
    var dwellSince = System.currentTimeMillis()
    var settled = false
    try {
        while (true) {
            val g = geometry()
            val onLast = menu && g.onLast(main(at))
            val event = if (onLast) {
                withTimeoutOrNull((GlassBar.MENU_DWELL_MS - (System.currentTimeMillis() - dwellSince)).coerceAtLeast(1L)) { awaitPointerEvent() }
            } else {
                awaitPointerEvent()
            }
            if (event == null) {
                // Held on the last slot: the lens becomes the menu's indicator.
                settled = true
                val lens = state.lensInWindow()
                state.dismiss(chosen)
                haptics.tick()
                state.openMenu(lens)
                trackMenu(state, down.id, haptics)
                return@awaitEachGesture
            }
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) break
            tracker.addPointerInputChange(change)
            if (!change.pressed) {
                change.consume()
                settled = true
                val target = if (moved) {
                    val v = tracker.calculateVelocity()
                    state.flungSlot(if (vertical) v.y else v.x)
                } else {
                    start
                }
                // Choosing ticks once, as the lens lands on its tab; the last slot's is the page it shows.
                state.drop(target, onLanding = if (target != chosen) haptics::tick else null)
                if (target != chosen) onSelect(target)
                return@awaitEachGesture
            }
            change.consume()
            at = local(change.position)
            // Slid up off the last slot: the lens becomes the menu's indicator, and the same finger picks a row.
            val across = if (vertical) at0.x - at.x else at0.y - at.y
            if (menu && g.onLast(main(at)) && across > GlassBar.MENU_REACH * density) {
                settled = true
                val lens = state.lensInWindow()
                state.dismiss(chosen)
                haptics.tick()
                state.openMenu(lens)
                trackMenu(state, down.id, haptics, reachedRows = true)
                return@awaitEachGesture
            }
            // Until the finger has moved past the touch slop, the lens stays on the tab pressed.
            if (!moved && abs(main(at) - main(at0)) < viewConfiguration.touchSlop) continue
            moved = true
            state.follow(at)
            if (abs(main(at) - dwellAt) > GlassBar.DWELL_SLOP * density) {
                dwellAt = main(at)
                dwellSince = System.currentTimeMillis()
            }
        }
    } finally {
        // Taken away from the finger, the lens lands back where it lifted.
        if (!settled) state.drop(chosen)
    }
}

/**
 * Swells under a press and pulls after the finger against a rubber band, springing back on
 * release, as the bar does; a tap swells all the way first. It only watches the press, so what it
 * wraps still takes the tap. The press only paints: layout and hit testing see it at rest.
 */
internal fun Modifier.elasticPress(): Modifier = composed {
    val scope = rememberCoroutineScope()
    val reducedNow by rememberUpdatedState(LocalReducedMotion.current)
    val swell = remember { Animatable(0f) }
    val pullX = remember { Animatable(0f) }
    val pullY = remember { Animatable(0f) }
    val density = LocalDensity.current
    this
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (reducedNow) return@awaitEachGesture
                val origin = down.position
                scope.launch { swell.animateTo(1f, PRESS) }
                val limit = min(size.width, size.height) * GlassBar.PULL_LIMIT
                var target = Offset.Zero
                var pressed = true
                // The pull follows the finger on a spring stepped each frame, as the bar's does.
                val following = scope.launch {
                    var at = Offset(pullX.value, pullY.value)
                    var velocity = Offset.Zero
                    val omega = sqrt(TRACK_STIFFNESS)
                    var last = withFrameNanos { it }
                    while (pressed) {
                        val now = withFrameNanos { it }
                        var remaining = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                        while (remaining > 0f) {
                            val dt = min(remaining, 1f / 480f)
                            velocity += (-(at - target) * TRACK_STIFFNESS - velocity * (2f * omega)) * dt
                            at += velocity * dt
                            remaining -= dt
                        }
                        last = now
                        pullX.snapTo(at.x)
                        pullY.snapTo(at.y)
                    }
                }
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val pull = change.position - origin
                    target = Offset(rubberBand(pull.x, limit), rubberBand(pull.y, limit))
                }
                pressed = false
                following.cancel()
                scope.launch { pullX.animateTo(0f, PRESS) }
                scope.launch { pullY.animateTo(0f, PRESS) }
                scope.launch {
                    kotlinx.coroutines.withTimeoutOrNull(600) { snapshotFlow { swell.value >= GlassBar.LIFT_SNAP }.first { it } }
                    swell.animateTo(0f, PRESS)
                }
            }
        }
        .graphicsLayer {
            val longest = max(size.width, size.height)
            val grow = if (longest > 0f) min(GlassBar.PRESS_GROWTH, GlassBar.MAX_PRESS_GROWTH * density.density / longest) else 0f
            val swollen = 1f + swell.value * grow
            scaleX = swollen * (1f + abs(pullX.value) / max(size.width, 1f) * GlassBar.PULL_STRETCH)
            scaleY = swollen * (1f + abs(pullY.value) / max(size.height, 1f) * GlassBar.PULL_STRETCH)
            translationX = pullX.value
            translationY = pullY.value
        }
}

/**
 * The finger that opened the menu, sliding up onto its rows: let go on one, it is picked.
 * [reachedRows]: the finger is already up off the bar, and picks rows as it moves.
 */
private suspend fun AwaitPointerEventScope.trackMenu(state: GlassTabBarState, id: PointerId, haptics: Haptics, reachedRows: Boolean = false) {
    val origin = state.touchOrigin
    var reached = reachedRows
    var from = Float.NaN
    while (true) {
        val event = awaitPointerEvent()
        val change = event.changes.firstOrNull { it.id == id } ?: return
        val p = origin + change.position
        if (from.isNaN()) from = p.y
        // Rows are picked only once the finger has moved up off the bar.
        if (!reached && from - p.y > GlassBar.MENU_REACH * density) reached = true
        val row = if (reached) state.rowAt(p) else -1
        if (!change.pressed) {
            change.consume()
            when {
                row >= 0 -> state.pick?.invoke(row)
                // Let go on the bar, the menu stays open to be tapped, its indicator on the page
                // shown; anywhere else, it closes.
                !state.bar.contains(p) && state.rowAt(p) < 0 -> state.closeMenu()
                else -> state.point(-1, lifted = true)
            }
            return
        }
        change.consume()
        // Until the finger moves up off the bar it picks nothing, and the indicator stays put; each
        // row it comes onto ticks.
        if (reached && row != state.highlighted) {
            if (row >= 0) haptics.tick()
            state.point(row)
        }
    }
}

/** Blurs this layer by [radius] px, and not at all under a pixel, where a blur costs and shows nothing. */
private fun GraphicsLayerScope.blurBy(radius: Float) {
    renderEffect = if (radius < 1f) null else BlurEffect(radius, radius, TileMode.Decal)
}

private fun lerp(a: Rect, b: Rect, t: Float): Rect = Rect(
    a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t,
    a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t,
)

/**
 * The menu, over the whole window: the bar's glass grown into a panel of [rows], [chosen] the one
 * on the selection. The bar's row of [slots] blurs out drawn in with the glass as the rows rise
 * in one after another, riding the glass's top edge. Anywhere outside it, or back, closes it.
 */
@Composable
internal fun GlassTabMenu(
    state: GlassTabBarState,
    slots: List<BarSlot>,
    selected: Int,
    rows: List<BarSlot>,
    chosen: Int,
    haze: HazeState,
    onPick: (Int) -> Unit,
) {
    val picked by rememberUpdatedState(onPick)
    val haptics = rememberHaptics()
    LaunchedEffect(state) {
        state.pick = { row ->
            haptics.tick()
            state.closeMenu(into = row)
            picked(row)
        }
    }
    // Back folds the menu under the finger as the system's back gesture is made, and closes it.
    state.back = rememberPredictiveBack(state.menuOpen) { state.closeMenu() }
    state.chosenRow = chosen
    state.ensureRows(rows.size)
    // Larger text, taller rows: the label's line grows with it, the padding round it doesn't.
    state.rowHeight = GlassBar.MENU_ROW + (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * GlassBar.MENU_ROW_TEXT
    // Composed only as the menu comes and goes, not on every frame of its growth.
    val shown by remember(state) { derivedStateOf { state.menuShown } }
    if (!shown) return
    val g = state.geometry ?: return
    val density = LocalDensity.current
    val dark = LocalDarkTheme.current
    val style = menuGlassStyle()
    val platter = platterColor()
    val menuLine = tokens.glassMenuLine
    val menuShine = tokens.glassMenuShine
    val lensBody = if (dark) tokens.surface.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.9f)
    val accent = tokens.accent
    val closeLabel = stringResource(Res.string.action_close)
    val menuName = stringResource(Res.string.tab_menu)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val corner = with(density) { GlassBar.MENU_CORNER.dp.toPx() }
    // The glass, from the bar's shape to the menu's, drawn in along the bar as it changes.
    val glass: () -> Pair<Rect, Float> = {
        val t = state.grown
        val from = state.bar
        val to = state.menuRect()
        var r = lerp(from, to, t)
        val pinch = state.pinch.value.coerceAtLeast(0f)
        r = if (g.vertical) {
            val h = r.height * (1f - pinch)
            Rect(r.left, r.bottom - h, r.right, r.bottom)
        } else {
            val w = r.width * (1f - pinch)
            Rect(r.center.x - w / 2f, r.top, r.center.x + w / 2f, r.bottom)
        }
        val radius = min(from.width, from.height) / 2f + (corner - min(from.width, from.height) / 2f) * t
        r.translate(-origin) to radius
    }
    // How far the glass's top still lies below the open menu's: the rows ride it.
    val rise: () -> Float = { glass().first.top + origin.y - state.menuRect().top }
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .then(if (state.menuOpen) Modifier.pointerInput(state) { detectTapGestures { state.closeMenu() } } else Modifier),
    ) {
        // One soft drop under the glass.
        Canvas(Modifier.fillMaxSize()) {
            val (r, radius) = glass()
            val shadow = GlassShadows.menu
            val strength = (if (dark) shadow.dark else shadow.light) * state.grown.coerceIn(0f, 1f)
            if (strength <= 0.001f) return@Canvas
            drawIntoCanvas { canvas ->
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.Black.copy(alpha = strength).toArgb()
                    maskFilter = BlurMaskFilter(shadow.blur.toPx(), BlurMaskFilter.Blur.NORMAL)
                }
                val dy = shadow.y.toPx()
                canvas.nativeCanvas.drawRoundRect(r.left, r.top + dy, r.right, r.bottom + dy, radius, radius, paint)
            }
        }
        Box(
            Modifier
                .layout { measurable, _ ->
                    val (r, _) = glass()
                    val placeable = measurable.measure(Constraints.fixed(r.width.toInt().coerceAtLeast(1), r.height.toInt().coerceAtLeast(1)))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .offset { glass().first.topLeft.round() }
                .graphicsLayer {
                    shape = RoundedCornerShape(glass().second)
                    clip = true
                }
                .hazeBlur(HazeInput.Sources(haze), style)
                .drawWithContent {
                    drawContent()
                    drawMenuRim(glass().second, menuLine, menuShine)
                }
                // Taps on the glass stay on it.
                .pointerInput(Unit) { detectTapGestures { } },
        )
        // The bar's row as it was, going: its selection, icons and dots, drawn in with the glass.
        val barSize = with(density) { DpSize(state.bar.width.toDp(), state.bar.height.toDp()) }
        Box(
            Modifier
                .offset { (state.bar.topLeft - origin).round() }
                .size(barSize)
                .graphicsLayer {
                    val t = state.grown.coerceIn(0f, 1f)
                    val showing = tabsOpacity(t)
                    alpha = showing
                    val drawnIn = 1f - state.pinch.value.coerceAtLeast(0f)
                    if (g.vertical) scaleY = drawnIn else scaleX = drawnIn
                    blurBy(GlassBar.MORPH_BLUR.dp.toPx() * (1f - showing))
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                // The selection belongs to the row; one the indicator is flying back into is drawn by it.
                if (state.closingInto != null || selected !in slots.indices) return@Canvas
                val r = state.restInWindow(selected).translate(-state.bar.topLeft)
                drawRoundRect(platter, r.topLeft, r.size, CornerRadius(min(r.width, r.height) / 2f))
            }
            Glyphs(g, slots, selected, hasMenu = rows.isNotEmpty(), tint = null)
            Canvas(Modifier.fillMaxSize()) {
                slots.forEachIndexed { index, slot ->
                    if (slot.dot == null) return@forEachIndexed
                    val c = g.center(index)
                    val reach = GlassBar.DOT_REACH.dp.toPx() * 0.85f
                    val at = if (g.vertical) Offset(size.width / 2f + reach, c - reach) else Offset(c + reach, size.height / 2f - reach)
                    drawCircle(accent, GlassBar.DOT.dp.toPx() / 2f, at)
                }
            }
        }
        // The indicator under the rows: the lens it began as, turning grey as the glass grows; easing
        // from row to row under the finger; after a pick, flying back into the bar's selection.
        Canvas(Modifier.fillMaxSize()) {
            val t = state.grown.coerceIn(0f, 1f)
            val row = state.rowInWindow(state.indicatorRow).translate(0f, rise())
            val from = state.carriedFrom
            val into = state.closingInto
            var shownNow = state.indicatorShow
            var color = platter
            val r = when {
                !state.menuOpen && into != null -> {
                    val leg = 1f - t
                    shownNow = max(shownNow, smoothstep(0f, 0.45f, leg))
                    lerp(row, into, leg)
                }
                state.menuOpen && from != null -> {
                    color = lerp(lensBody, platter, smoothstep(0f, LENS_TO_GREY, t))
                    lerp(from, row, t)
                }
                else -> {
                    // Folding without a pick, it fades on its row.
                    if (!state.menuOpen) shownNow *= min(1f, t * 1.5f)
                    row
                }
            }.translate(-origin)
            if (shownNow <= 0.001f) return@Canvas
            drawRoundRect(color.copy(alpha = color.alpha * shownNow), r.topLeft, r.size, CornerRadius(min(r.width, r.height) / 2f))
        }
        // The rows, rising in one after another.
        val rowHeight = state.rowHeight.dp
        val pad = GlassBar.MENU_PADDING.dp
        Box(
            Modifier
                .layout { measurable, _ ->
                    val m = state.menuRect()
                    val placeable = measurable.measure(Constraints.fixed(m.width.toInt(), m.height.toInt()))
                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                }
                .offset { state.menuRect().translate(-origin).topLeft.round() }
                // A pane of its own as it opens, read out by its name, its rows a group of tabs.
                .semantics {
                    paneTitle = menuName
                    selectableGroup()
                    collectionInfo = CollectionInfo(rows.size, 1)
                    customActions = listOf(CustomAccessibilityAction(closeLabel) { state.closeMenu(); true })
                },
        ) {
            rows.forEachIndexed { index, row ->
                val on = index == chosen
                Box(
                    Modifier
                        .offset(pad, pad + rowHeight * index)
                        .layout { measurable, constraints ->
                            val w = constraints.maxWidth - (pad * 2).roundToPx()
                            val placeable = measurable.measure(Constraints.fixed(w.coerceAtLeast(0), rowHeight.roundToPx()))
                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                        }
                        .graphicsLayer {
                            val drop = state.rowDrops.getOrNull(index)?.value ?: 0f
                            val showing = state.rowShows.getOrNull(index)?.value ?: 1f
                            // Closing, or folded by a back gesture, the rows leave together as the glass folds.
                            val leaving = rowsOpacity(state.grown.coerceIn(0f, 1f))
                            translationY = drop * ROW_RISE.dp.toPx() + rise()
                            alpha = showing * leaving
                            blurBy(GlassBar.MORPH_BLUR.dp.toPx() * (1f - min(showing, leaving)))
                        }
                        .testTag("tab_menu_${row.key}")
                        .semantics {
                            role = Role.Tab
                            this.selected = on
                            collectionItemInfo = CollectionItemInfo(index, 1, 0, 1)
                            contentDescription = row.label
                            row.dot?.let { stateDescription = it }
                            onClick { state.pick?.invoke(index); true }
                        }
                        .pointerInput(row.key) { detectTapGestures { state.pick?.invoke(index) } },
                ) {
                    CompositionLocalProvider(LocalContentColor provides if (on) tokens.tx else tokens.tx2) {
                        Box(Modifier.offset(GlassBar.ROW_ICON_X.dp).align(Alignment.CenterStart).size(GlassBar.GLYPH.dp)) {
                            Icon(if (on) row.selectedIcon else row.icon, contentDescription = null, Modifier.fillMaxSize())
                            if (row.dot != null) {
                                Canvas(Modifier.fillMaxSize()) {
                                    drawCircle(accent, GlassBar.DOT.dp.toPx() / 2f, Offset(size.width, 0f))
                                }
                            }
                        }
                        Text(
                            row.label,
                            Modifier.offset(GlassBar.ROW_LABEL_X.dp).align(Alignment.CenterStart),
                            style = if (on) AppTheme.typography.body.strong else AppTheme.typography.body,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** The menu's edge: a faint dark line just inside it, and a band of light along its top. */
private fun DrawScope.drawMenuRim(radius: Float, edge: Color, shineColor: Color) {
    val line = 0.67.dp.toPx()
    drawRoundRect(
        edge, Offset(line / 2f, line / 2f), Size(size.width - line, size.height - line),
        CornerRadius(radius - line / 2f), style = Stroke(line),
    )
    val shine = Brush.verticalGradient(
        0f to shineColor, 0.3f to Color.Transparent, 1f to Color.Transparent,
    )
    drawRoundRect(shine, Offset(line, line), Size(size.width - line * 2, size.height - line * 2), CornerRadius(radius - line), style = Stroke(1.dp.toPx()))
}

private fun Offset.round(): IntOffset = IntOffset(x.toInt(), y.toInt())
