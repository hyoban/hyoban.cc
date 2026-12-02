package cc.hyoban.moments.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import cc.hyoban.moments.ui.components.LocalReducedMotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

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
