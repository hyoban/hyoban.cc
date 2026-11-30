package cc.hyoban.moments.ui.design

import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import cc.hyoban.moments.ui.theme.Blur
import cc.hyoban.moments.ui.theme.tokens
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.hazeBlur

// The page passing under what stays over it at the screen's top and bottom, the status bar and
// the top bar's circles, the tab bar, softened as the system softens a scroll edge: blurred as
// much as `Blur.edge` at the screen's edge and less and less to none where the edge ends, under
// a veil of the page's own colour that keeps what is over it clear: at the top it holds across the
// status bar, whose clock and icons a black photo passing under would otherwise take to 2.3:1,
// and thins below it; at the bottom it thins as the blur does. Where blur can't be drawn, the veil alone.

/**
 * Draws behind this the page under it, which [source] marks with `hazeSource`, softened most at
 * its top edge if [top], else at its bottom, and not at all at the other; [veil] is how much of
 * the page's colour lies over it at that edge.
 */
@Composable
fun Modifier.edgeBlur(source: HazeState, top: Boolean, veil: Float = EDGE_VEIL): Modifier {
    val style = remember(top) {
        HazeBlurStyle {
            blurRadius(Blur.edge)
            // No grain: the veil over it is the page's own flat colour.
            noiseFactor(0f)
            // Easing to none where the edge ends, so what crosses it isn't cut there: one blur faded
            // by a mask along the easing, not a progressive blur, which redraws the blur in layers
            // every frame and alone takes most of a 120 Hz frame's GPU time under a scrolling page.
            mask(easedMask(top))
        }
    }
    val page = tokens.bg
    val edge = page.copy(alpha = veil)
    val clear = page.copy(alpha = 0f)
    val status = WindowInsets.statusBars.getTop(LocalDensity.current).toFloat()
    return hazeBlur(HazeInput.Sources(source), style)
        .drawWithCache {
            val brush = if (top) {
                // Whole across the status bar, then thinning to none where the edge ends.
                val hold = if (size.height > 0f) (status / size.height).coerceIn(0f, 0.9f) else 0f
                Brush.verticalGradient(0f to edge, hold to edge, 1f to clear)
            } else {
                Brush.verticalGradient(listOf(clear, edge))
            }
            onDrawBehind { drawRect(brush) }
        }
}

/** Opaque where the blur is whole, eased out to clear, as the progressive blur eased. */
private fun easedMask(top: Boolean): Brush {
    val steps = 8
    val stops = (0..steps).map { i ->
        val at = i / steps.toFloat()
        val strength = if (top) 1f - EaseOut.transform(at) else EaseIn.transform(at)
        at to Color.Black.copy(alpha = strength)
    }
    return Brush.verticalGradient(*stops.toTypedArray())
}

/** How much of the page's colour veils the softened edge where it is strongest. */
private const val EDGE_VEIL = 0.6f
