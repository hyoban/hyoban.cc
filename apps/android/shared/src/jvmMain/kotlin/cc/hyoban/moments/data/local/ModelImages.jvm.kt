package cc.hyoban.moments.data.local

import cc.hyoban.moments.data.ai.ModelImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

actual suspend fun modelImages(ref: PhotoRef, maxWidth: Int): List<ModelImage> = withContext(Dispatchers.IO) {
    val read = Photos.open(ref)?.use { runCatching { ImageIO.read(it) }.getOrNull() } ?: return@withContext emptyList()
    val width = minOf(read.width, maxWidth)
    modelSlices(read.width, read.height, maxWidth).mapNotNull { (top, bottom) ->
        val height = ((bottom - top).toLong() * width / read.width).toInt().coerceAtLeast(1)
        // Drawn onto an opaque RGB picture, which JPEG needs, scaled where it is wider than wanted.
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(read, 0, 0, width, height, 0, top, read.width, bottom, Color.WHITE, null)
            dispose()
        }
        val out = ByteArrayOutputStream()
        if (!ImageIO.write(image, "jpg", out)) null else ModelImage(out.toByteArray(), "image/jpeg")
    }
}
