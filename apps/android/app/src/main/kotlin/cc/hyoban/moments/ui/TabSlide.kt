package cc.hyoban.moments.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import androidx.navigationevent.NavigationEventInfo
import kotlinx.coroutines.launch

/**
 * A tapped tab's page coming in as Telegram's `MainTabsActivity` pager brings it: the page going
 * and the one coming side by side, the screen's width apart, the one coming from the side its tab
 * is on, in 320ms on ease-out quint. Navigation goes to the tab at once ([go]), so its page is
 * there to come in.
 *
 * Back on a tab other than the first slides the same way to the first, and under the system's
 * gesture the two follow it ([backStart], [backMove], [backEnd]): the first comes in from the left
 * by as much as the gesture's slide (up to 56dp), and let go, goes on, or called off, back, in
 * the same 320ms. Navigation goes to the first tab only once let go.
 */
@Stable
internal class TabSlide(
    private val scope: CoroutineScope,
    /** Goes to a tab's page at once. */
    private val go: (Any) -> Unit,
) {
    /** The page going and the one coming, while they move. */
    var from by mutableStateOf<Any?>(null)
        private set
    var to by mutableStateOf<Any?>(null)
        private set

    /** Whether the one coming is to the right, its tab after the other's. */
    private var forward = true

    /** How far the one coming has come, 0 to 1. */
    private val progress = Animatable(0f)

    /** Whether the two follow the system's gesture, by [dragged] rather than [progress]. */
    private var dragging by mutableStateOf(false)
    private var dragged by mutableFloatStateOf(0f)
    private var running: Job? = null

    /** How far [route]'s page is from its place, in px, while it moves; 0 otherwise. */
    fun offset(route: Any?, width: Float): Float {
        if (route == null || from == null) return 0f
        val side = if (forward) 1f else -1f
        val p = if (dragging) dragged else progress.value
        return when (route) {
            from -> -side * width * p
            to -> side * width * (1f - p)
            else -> 0f
        }
    }

    /** A tab tapped: [route]'s page slides in over [current]'s, from the right when [isForward]. */
    fun tap(current: Any, route: Any, isForward: Boolean) {
        running?.cancel()
        dragging = false
        go(route)
        from = current
        to = route
        forward = isForward
        running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                progress.snapTo(0f)
                // The page coming is laid out and drawn again in the frames after it is shown, which
                // can take longer than the slide: wait until frames come at their pace again (at
                // most [SETTLE_WAIT_MS]), so every frame of the slide is drawn.
                val start = withFrameNanos { it }
                var last = start
                while (true) {
                    val now = withFrameNanos { it }
                    if (now - last < STEADY_FRAME_NANOS || now - start > SETTLE_WAIT_MS * 1_000_000L) break
                    last = now
                }
                progress.animateTo(1f, tween(TAP_MS, easing = EASE_OUT_QUINT))
            } finally {
                from = null
                to = null
            }
        }
    }

    /** The system's back gesture starting on [current]: [route]'s page, the first tab's, ready to come in from the left. */
    fun backStart(current: Any, route: Any) {
        running?.cancel()
        from = current
        to = route
        forward = false
        dragged = 0f
        dragging = true
    }

    /** The gesture now: [fraction] of the screen's width the first tab's page has come in. */
    fun backMove(fraction: Float) {
        if (dragging) dragged = fraction.coerceIn(0f, 1f)
    }

    /** Let go, [back]: on to the first tab, navigation going there now; or called off, back where it was. */
    fun backEnd(back: Boolean) {
        if (!dragging) return
        val route = to ?: return
        val start = dragged
        if (back) go(route)
        running = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                progress.snapTo(start)
                dragging = false
                progress.animateTo(if (back) 1f else 0f, tween(TAP_MS, easing = EASE_OUT_QUINT))
            } finally {
                dragging = false
                from = null
                to = null
            }
        }
    }

    object Info : NavigationEventInfo()

    companion object {
        const val TAP_MS = 320
        private const val SETTLE_WAIT_MS = 200
        private const val STEADY_FRAME_NANOS = 20_000_000L
        val EASE_OUT_QUINT: Easing = Easing { t -> 1f - (1f - t).let { it * it * it * it * it } }
    }
}
