package cc.hyoban.moments.data.local

import cc.hyoban.moments.data.ai.ModelImage
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The picture at [ref] as a model is sent it: JPEGs at most [maxWidth] wide, its height kept in
 * proportion, a tall one (a long screenshot) cut into the overlapping pieces [modelSlices] gives so
 * each piece's words stay legible; none where it can't be read.
 */
expect suspend fun modelImages(ref: PhotoRef, maxWidth: Int = MODEL_IMAGE_WIDTH): List<ModelImage>

/** How wide a picture a model is sent: a phone's screenshot, about as its screen shows it. */
const val MODEL_IMAGE_WIDTH = 1080

/** How tall a piece may be, in widths: a phone's whole screen fits in one. */
private const val SLICE_HEIGHT = 2.5

/**
 * How much of the piece before each piece shows again, in widths: more than a card of a travel app's
 * list is tall, so a card cut at the foot of one piece is whole in the next.
 */
private const val SLICE_OVERLAP = 0.5

/**
 * The rows of a picture [width] × [height] each piece sent covers, top to bottom, as the picture's
 * own rows (the end not included): itself whole when it is at most [SLICE_HEIGHT] widths tall once
 * scaled to [maxWidth], else pieces that tall, each showing [SLICE_OVERLAP] of the one before, the
 * last ending at its foot.
 */
fun modelSlices(width: Int, height: Int, maxWidth: Int = MODEL_IMAGE_WIDTH): List<Pair<Int, Int>> {
    if (width <= 0 || height <= 0) return emptyList()
    val scale = minOf(1.0, maxWidth.toDouble() / width)
    val slice = (maxWidth * SLICE_HEIGHT / scale).roundToInt().coerceAtLeast(1)
    if (height <= slice) return listOf(0 to height)
    val step = slice - (maxWidth * SLICE_OVERLAP / scale).roundToInt()
    val count = ceil((height - slice).toDouble() / step).toInt() + 1
    return (0 until count).map { index -> val top = minOf(index * step, height - slice); top to top + slice }
}
