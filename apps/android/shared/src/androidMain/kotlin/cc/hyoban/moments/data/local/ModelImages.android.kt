package cc.hyoban.moments.data.local

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import cc.hyoban.moments.data.ai.ModelImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

// Each piece decoded on its own from the file (a long screenshot whole would be tens of megabytes),
// at a power of two at least as wide as wanted, then scaled to it.
actual suspend fun modelImages(ref: PhotoRef, maxWidth: Int): List<ModelImage> = withContext(Dispatchers.IO) {
    val decoder = runCatching { Photos.open(ref)?.use { BitmapRegionDecoder.newInstance(it) } }.getOrNull()
        ?: return@withContext emptyList()
    try {
        val width = decoder.width
        var sample = 1
        while (width / (sample * 2) >= maxWidth) sample *= 2
        modelSlices(width, decoder.height, maxWidth).mapNotNull { (top, bottom) ->
            val piece = decoder.decodeRegion(Rect(0, top, width, bottom), BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return@mapNotNull null
            val scaled = if (piece.width > maxWidth) {
                Bitmap.createScaledBitmap(piece, maxWidth, (piece.height.toLong() * maxWidth / piece.width).toInt().coerceAtLeast(1), true)
                    .also { piece.recycle() }
            } else piece
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
            scaled.recycle()
            ModelImage(out.toByteArray(), "image/jpeg")
        }
    } finally {
        decoder.recycle()
    }
}
