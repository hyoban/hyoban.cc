package cc.hyoban.moments.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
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
internal fun Modifier.elasticPress(): Modifier = this then ElasticPressElement()

private class ElasticPressElement : ModifierNodeElement<ElasticPressNode>() {
    override fun create() = ElasticPressNode()

    override fun update(node: ElasticPressNode) = Unit

    override fun InspectorInfo.inspectableProperties() {
        name = "elasticPress"
    }

    override fun equals(other: Any?): Boolean = other is ElasticPressElement

    override fun hashCode(): Int = ElasticPressElement::class.hashCode()
}

/**
 * Watches the press as a pointer input outside its layer, and paints the swell and pull in a
 * layer over what it wraps, as `pointerInput` then `graphicsLayer` would.
 */
private class ElasticPressNode : DelegatingNode(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    private val swell = Animatable(0f)
    private val pullX = Animatable(0f)
    private val pullY = Animatable(0f)

    init {
        delegate(
            SuspendingPointerInputModifierNode {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (currentValueOf(LocalReducedMotion)) return@awaitEachGesture
                    val scope = coroutineScope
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
            },
        )
    }

    private val layer: GraphicsLayerScope.() -> Unit = {
        val longest = max(size.width, size.height)
        val grow = if (longest > 0f) min(GlassBar.PRESS_GROWTH, GlassBar.MAX_PRESS_GROWTH * requireDensity().density / longest) else 0f
        val swollen = 1f + swell.value * grow
        scaleX = swollen * (1f + abs(pullX.value) / max(size.width, 1f) * GlassBar.PULL_STRETCH)
        scaleY = swollen * (1f + abs(pullY.value) / max(size.height, 1f) * GlassBar.PULL_STRETCH)
        translationX = pullX.value
        translationY = pullY.value
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) { placeable.placeWithLayer(0, 0, layerBlock = layer) }
    }
}
