package cc.hyoban.moments.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A tapped tab's page coming in as Telegram's `MainTabsActivity` pager brings it: the page going
 * and the one coming side by side, the screen's width apart, the one coming from the side its tab
 * is on, in 320ms on ease-out quint. Navigation goes to the tab at once ([go]), so its page is
 * there to come in.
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
    private var running: Job? = null

    /** How far [route]'s page is from its place, in px, while it moves; 0 otherwise. */
    fun offset(route: Any?, width: Float): Float {
        if (route == null || from == null) return 0f
        val side = if (forward) 1f else -1f
        return when (route) {
            from -> -side * width * progress.value
            to -> side * width * (1f - progress.value)
            else -> 0f
        }
    }

    /** A tab tapped: [route]'s page slides in over [current]'s, from the right when [isForward]. */
    fun tap(current: Any, route: Any, isForward: Boolean) {
        running?.cancel()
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

    companion object {
        const val TAP_MS = 320
        private const val SETTLE_WAIT_MS = 200
        private const val STEADY_FRAME_NANOS = 20_000_000L
        val EASE_OUT_QUINT: Easing = Easing { t -> 1f - (1f - t).let { it * it * it * it * it } }
    }
}
