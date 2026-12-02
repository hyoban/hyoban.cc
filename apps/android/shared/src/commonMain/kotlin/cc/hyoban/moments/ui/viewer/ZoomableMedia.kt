package cc.hyoban.moments.ui.viewer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import cc.hyoban.moments.ui.theme.MediaOverlay
import cc.hyoban.moments.ui.theme.Space
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

/**
 * The viewer's one zoomable photo: [still] fitted to the screen, zoomed with two fingers or a double
 * tap up to [MAX_ZOOM] and panned once zoomed, stopping at the photo's edges, with telephoto's flings.
 * One finger at full size is left to the pager and the swipes, so they still turn and close. [onZoom]
 * says whether it is zoomed in, for the pager to stop turning and the source to read it sharper;
 * [onHold] whether it is held down at full size, until the finger lifts; [onTap] a tap, for the
 * viewer to hide its bars. [overlay] lies on the photo at its size and zooms and pans with it: a live
 * clip, a video, the patches being drawn. Its touches go on to the photo under it.
 */
@Composable
expect fun ZoomableMedia(
    still: ViewedStill,
    contentDescription: String?,
    onZoom: (Boolean) -> Unit,
    onTap: () -> Unit,
    onHold: ((Boolean) -> Unit)? = null,
    overlay: @Composable () -> Unit = {},
)

/**
 * How a still's [thumb] fills the place its photo takes at [shape]: stretched onto it when they differ
 * only by a thumbnail's rounding or its own few pixels, so the original replaces it without its
 * edges moving; fitted inside when they really differ.
 */
internal fun thumbScale(thumb: ImageBitmap, shape: Float): ContentScale =
    if (thumb.height > 0 && abs(thumb.width.toFloat() / thumb.height - shape) / shape < SAME_SHAPE) ContentScale.FillBounds else ContentScale.Fit

/** How far a thumbnail's shape may be from its photo's and still be taken for the same, stretched onto it. */
private const val SAME_SHAPE = 0.03f

/** As far as a photo zooms, and how far a double tap takes it. */
const val MAX_ZOOM = 6f
const val DOUBLE_TAP_ZOOM = 2.5f

/** A still that couldn't be read: said in the middle, on the black, with the way to try again. */
@Composable
internal fun StillFailed(retry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Text(stringResource(Res.string.media_not_loaded), style = AppTheme.typography.body, color = MediaOverlay.content)
        TextButton(onClick = retry, modifier = Modifier.testTag("media_retry")) {
            Text(stringResource(Res.string.action_retry), color = MediaOverlay.content)
        }
    }
}

/**
 * A photo held down at full size, every device's alike: a long press while not zoomed starts what
 * [onHold] does, and the finger's lifting ends it.
 */
@Stable
internal class PhotoHold(onHold: State<((Boolean) -> Unit)?>) {
    private val hold by onHold
    private var held = false

    /** The long press, starting the hold unless [zoomed]; null where nothing is held. */
    fun onLongClick(zoomed: Boolean): ((Offset) -> Unit)? = hold?.let { start ->
        {
            if (!zoomed) {
                held = true
                start(true)
            }
        }
    }

    /** Ends the hold as the finger lifts, telling [onTouch] each touch as it comes down. */
    fun Modifier.endsHold(onTouch: () -> Unit = {}): Modifier = pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            onTouch()
            waitForUpOrCancellation()
            if (held) {
                held = false
                hold?.invoke(false)
            }
        }
    }
}

@Composable
internal fun rememberPhotoHold(onHold: ((Boolean) -> Unit)?): PhotoHold {
    val latest = rememberUpdatedState(onHold)
    return remember { PhotoHold(latest) }
}
