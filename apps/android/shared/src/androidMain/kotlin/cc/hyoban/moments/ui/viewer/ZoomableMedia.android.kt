package cc.hyoban.moments.ui.viewer

import androidx.compose.animation.core.snap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize
import cc.hyoban.moments.ui.design.Spinner
import cc.hyoban.moments.ui.theme.MediaOverlay
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState

/**
 * On the phone telephoto reads [ViewedStill.model] in tiles as it zooms, so the detail holds up as
 * far as it goes rather than a screen-sized picture being stretched; the thumbnail stands in until
 * it is drawn, and is zoomed itself while there is nothing more.
 */
@Composable
actual fun ZoomableMedia(
    still: ViewedStill,
    contentDescription: String?,
    onZoom: (Boolean) -> Unit,
    onTap: () -> Unit,
    onHold: ((Boolean) -> Unit)?,
    overlay: @Composable () -> Unit,
) {
    val shape = still.shape
    val thumb = still.thumb
    // Coil reads a Bitmap but not Compose's ImageBitmap: until the original comes, the
    // thumbnail stands in as one, so it zooms and the zoom can fetch the original.
    val model = (still.model ?: thumb)?.let { if (it is ImageBitmap) it.asAndroidBitmap() else it }
    // A new model (a camera's original replacing its thumbnail) gets a zoom of its own: the last
    // one's would place the original by the thumbnail's size for its first frames, too large and
    // off centre, then nowhere, before fitting it. Where the last one was zoomed to is carried over.
    val carry = remember { ZoomCarry() }
    key(model) { ZoomableModel(still, model, carry, contentDescription, onZoom, onTap, onHold, overlay) }
}

/** Where the photo is drawn while zoomed in, so the model that replaces it opens zoomed to the same spot. */
private class ZoomCarry {
    var bounds: Rect? = null
}

@Composable
private fun ZoomableModel(
    still: ViewedStill,
    model: Any?,
    carry: ZoomCarry,
    contentDescription: String?,
    onZoom: (Boolean) -> Unit,
    onTap: () -> Unit,
    onHold: ((Boolean) -> Unit)?,
    overlay: @Composable () -> Unit,
) {
    val shape = still.shape
    val thumb = still.thumb
    val zoom = rememberZoomableState(ZoomSpec(maxZoomFactor = MAX_ZOOM))
    val image = rememberZoomableImageState(zoom)
    val zoomed = (zoom.zoomFraction ?: 0f) > 0.01f
    LaunchedEffect(zoomed) { onZoom(zoomed) }
    // Where the one before was zoomed to, read as this one comes; it is shown only once there too.
    val from = remember { carry.bounds }
    var restored by remember { mutableStateOf(from == null) }
    var held by remember { mutableStateOf(false) }
    var touched by remember { mutableStateOf(false) }
    val hold by rememberUpdatedState(onHold)
    Box(
        Modifier.fillMaxSize()
            // Held down, the finger's lifting ends what the hold started.
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    touched = true
                    waitForUpOrCancellation()
                    if (held) {
                        held = false
                        hold?.invoke(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // The thumbnail stays under it until the model has been drawn where it belongs.
        var covered by remember { mutableStateOf(false) }
        val placed = image.isImageDisplayed && zoom.contentTransformation.isSpecified
        LaunchedEffect(placed) {
            if (placed) {
                if (from != null) {
                    // Its bounds are the model's own only once they have its shape; before, they can
                    // still be the thumbnail's or the whole viewport.
                    snapshotFlow { zoom.transformedContentBounds }
                        .first { it.width > 0f && it.height > 0f && abs(it.width / it.height - from.width / from.height) < 0.02f }
                    // Going from its first decode to its tiles moves it again, so it is put back until
                    // it is drawn whole there, or the finger takes over.
                    withTimeoutOrNull(SETTLE_MS) {
                        snapshotFlow { Triple(zoom.transformedContentBounds, image.isImageDisplayedInFullQuality, touched) }.first { (now, whole, _) ->
                            if (touched) return@first true
                            val off = !now.isNear(from)
                            if (off) zoom.moveOnto(from)
                            whole && !off
                        }
                    }
                }
                restored = true
                withFrameNanos {}
                withFrameNanos {}
                covered = true
            }
        }
        if (!covered) {
            thumb?.let {
                Box(Modifier.fillMaxSize().graphicsLayer { from?.let { drawnAt(it, shape) } }, contentAlignment = Alignment.Center) {
                    Image(it, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.aspectRatio(shape))
                }
            }
        }
        if (model == null && still.failed == null) Spinner(color = MediaOverlay.content)
        if (model != null) ZoomableAsyncImage(
            model,
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (restored) 1f else 0f },
            state = image,
            onClick = { onTap() },
            onLongClick = if (onHold != null) {
                {
                    if (!zoomed) {
                        held = true
                        onHold(true)
                    }
                }
            } else {
                null
            },
            onDoubleClick = DoubleClickToZoomListener.cycle(DOUBLE_TAP_ZOOM),
        )
        // Over the photo, not in it, so laid onto where the photo is drawn now: a live clip playing
        // while it is pinched stays on it. That is read from the photo's bounds on the screen, not
        // the zoom's transformation, which also fits and centres the original once it is read in
        // tiles but not the thumbnail before it. Its player is a view of its own, which would take
        // every touch from the photo under it, so they go on to the photo too.
        // Read here, as it is composed: a layer's own block isn't told when the zoom moves.
        val drawn = zoom.transformedContentBounds
        if (restored) SideEffect { carry.bounds = drawn.takeIf { zoomed && it.width > 0f } }
        Box(
            Modifier.touchesThrough().fillMaxSize().graphicsLayer { drawnAt(drawn, shape) },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.aspectRatio(shape)) {
                overlay()
                OriginalProgress(still.loading, Modifier.align(Alignment.BottomCenter))
            }
        }
        // Not read, and nothing else of it to show.
        if (thumb == null) still.failed?.let { StillFailed(it) }
    }
}

/**
 * Moves a full-size layer holding a fitted, centred picture of aspect [shape] so the picture lies on
 * [drawn]: where the photo is drawn now, or where the last model was zoomed to.
 */
private fun GraphicsLayerScope.drawnAt(drawn: Rect, shape: Float) {
    if (drawn.width <= 0f || drawn.height <= 0f || size.width <= 0f || size.height <= 0f) return
    // Where it sits unmoved: fitted and centred, as the photo first is.
    val width = if (size.width / size.height > shape) size.height * shape else size.width
    val height = width / shape
    scaleX = drawn.width / width
    scaleY = drawn.height / height
    transformOrigin = TransformOrigin(0f, 0f)
    translationX = drawn.left - (size.width - width) / 2 * scaleX
    translationY = drawn.top - (size.height - height) / 2 * scaleY
}

/** How long a carried zoom keeps being put back while the original settles. */
private const val SETTLE_MS = 1500L

private fun Rect.isNear(other: Rect) =
    abs(left - other.left) < 1f && abs(top - other.top) < 1f && abs(width - other.width) < 1f

/** Zooms and pans at once so the content lies on [target], in the viewport's space. */
private suspend fun ZoomableState.moveOnto(target: Rect) {
    val now = transformedContentBounds
    if (now.width <= 0f) return
    val k = target.width / now.width
    // Scaled about the one point that takes its bounds onto the target's.
    if (abs(k - 1f) > 0.001f) zoomBy(k, Offset((target.left - k * now.left) / (1 - k), (target.top - k * now.top) / (1 - k)), snap())
    // Whatever the zoom made of that point, moved the rest of the way.
    val moved = transformedContentBounds
    panBy(Offset(target.left - moved.left, target.top - moved.top), snap())
}

/** Lets what lies under this take its touches too, as a sibling over it otherwise keeps them all. */
private fun Modifier.touchesThrough(): Modifier = this then TouchesThrough

private data object TouchesThrough : ModifierNodeElement<TouchesThroughNode>() {
    override fun create() = TouchesThroughNode()
    override fun update(node: TouchesThroughNode) {}
}

private class TouchesThroughNode : Modifier.Node(), PointerInputModifierNode {
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {}
    override fun onCancelPointerInput() {}
    override fun sharePointerInputWithSiblings() = true
}
