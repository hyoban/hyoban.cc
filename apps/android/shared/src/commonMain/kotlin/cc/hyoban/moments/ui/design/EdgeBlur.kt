package cc.hyoban.moments.ui.design

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import cc.hyoban.moments.ui.theme.tokens
import dev.chrisbanes.haze.HazeState

// The page passing under what stays over it at the screen's top and bottom, the status bar and
// the top bar's circles, the tab bar, softened as the system softens a scroll edge: blurred as
// much as `Blur.edge` at the screen's edge and less and less to none where the edge ends, under
// a veil of the page's own colour that keeps what is over it clear: at the top it holds across the
// status bar, whose clock and icons a black photo passing under would otherwise take to 2.3:1,
// and thins below it; at the bottom it thins as the blur does. Where blur can't be drawn, the veil alone.

/**
 * Draws behind this the page under it, which [source] marks with `hazeSource`, softened most at
 * its top edge if [top], else at its bottom, and not at all at the other; [veil] is how much of
 * the page's colour lies over it at that edge. What has words of its own over the page, the top
 * bar's title, gives how far down they reach, in pixels, as [solid]: the page's colour is whole
 * that far, so nothing shows through them, and thins only below.
 */
@Composable
fun Modifier.edgeBlur(source: HazeState, top: Boolean, veil: Float = EDGE_VEIL, solid: (() -> Float)? = null): Modifier {
    val page = tokens.bg
    // Smooth multi-stop scroll-edge veil: keeps status-bar/bottom-bar legibility identical while
    // avoiding 2 per-frame progressive RuntimeShader blur passes and preventing HazeInputSharing.Auto
    // from forcing the whole window into a full-screen CompositingStrategy.Offscreen FBO.
    val edgeAlpha = (veil * 1.5f).coerceIn(0f, 0.94f)
    val edge = page.copy(alpha = edgeAlpha)
    val mid = page.copy(alpha = edgeAlpha * 0.58f)
    val clear = page.copy(alpha = 0f)
    val status = if (top) WindowInsets.statusBars.getTop(LocalDensity.current).toFloat() else 0f
    return drawWithCache {
        val brush = if (solid != null) {
            val hold = if (size.height > 0f) (solid() / size.height).coerceIn(0f, 1f) else 0f
            Brush.verticalGradient(0f to page, hold to page, 1f to clear)
        } else if (top) {
            val hold = if (size.height > 0f) (status / size.height).coerceIn(0f, 0.85f) else 0f
            val midStop = (hold + (1f - hold) * 0.45f).coerceIn(hold, 0.99f)
            Brush.verticalGradient(0f to edge, hold to edge, midStop to mid, 1f to clear)
        } else {
            Brush.verticalGradient(0f to clear, 0.55f to mid, 1f to edge)
        }
        onDrawBehind { drawRect(brush) }
    }
}

/** How much of the page's colour veils the softened edge where it is strongest. */
private const val EDGE_VEIL = 0.6f
