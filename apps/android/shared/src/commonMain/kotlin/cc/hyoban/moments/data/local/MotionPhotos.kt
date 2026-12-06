package cc.hyoban.moments.data.local

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * Motion photos, as Pixel, OPPO, Xiaomi and others take them: a JPEG with its clip, an MP4,
 * appended after it, and the clip's length in the photo's XMP, in Google's Motion Photo
 * container (`Item:Semantic="MotionPhoto"` with its `Item:Length`) or the older
 * `GCamera:MicroVideoOffset`. Split in two they make a live photo's still and video.
 *
 * A still keeps none of that XMP ([forgetClip]): Telegram and others trust it without looking
 * for the MP4, cut the still where it says and fail to send it.
 */
object MotionPhotos {
    /** Where the clip starts in [file], or null when it is a plain photo. */
    fun videoStart(file: File): Long? = RandomAccessFile(file, "r").use { videoStart(it.channel) }

    /** Where the clip starts in what [channel] reads, or null when it is a plain photo. */
    fun videoStart(channel: FileChannel): Long? {
        val size = channel.size()
        val start = clipStart(read(channel, 0, minOf(size, XMP_READ).toInt()), size) ?: return null
        // The clip is an MP4 only if its first box is `ftyp`; anything else, the XMP is wrong.
        return start.takeIf { String(read(channel, start + 4, 4), Charsets.ISO_8859_1) == "ftyp" }
    }

    private fun read(channel: FileChannel, at: Long, count: Int): ByteArray {
        val buffer = ByteBuffer.allocate(count)
        while (buffer.hasRemaining() && channel.read(buffer, at + buffer.position()) >= 0) {}
        return buffer.array()
    }

    /**
     * Where the clip starts in a file of [size] bytes whose first bytes are [head], as its XMP says,
     * without reading the clip itself; null for a plain photo. What reads the file whole
     * ([videoStart]) also checks that an MP4 starts there.
     */
    fun clipStart(head: ByteArray, size: Long): Long? =
        videoLength(String(head, Charsets.ISO_8859_1))?.let { size - it }?.takeIf { it > 0 }

    /** The clip's length in bytes as the XMP in [head] gives it. */
    fun videoLength(head: String): Long? {
        val xmp = head.substringAfter("<x:xmpmeta", "").substringBefore("</x:xmpmeta>").ifEmpty { return null }
        ITEM.findAll(xmp).map { it.value }.firstOrNull { "Semantic=\"MotionPhoto\"" in it }?.let { item ->
            return LENGTH.find(item)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
        }
        return MICRO_VIDEO_OFFSET.find(xmp)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
    }

    /**
     * Splits the motion photo [file] in place: its clip goes to [video], and [file] is left
     * the still alone. Whether it was one.
     */
    fun split(file: File, video: File): Boolean {
        val start = videoStart(file) ?: return false
        RandomAccessFile(file, "rw").use { photo ->
            video.outputStream().use { out ->
                var at = start
                while (at < photo.length()) at += photo.channel.transferTo(at, photo.length() - at, out.channel)
            }
            photo.setLength(start)
        }
        forgetClip(file)
        return true
    }

    /**
     * Takes back, in place, what [file]'s XMP says of a clip it no longer carries, as stills
     * split and published before [split] did this still say. Each claim becomes
     * spaces of its length, so the file keeps its size and its XMP stays well formed; a motion
     * photo whose clip is there is left as it is. Whether it took any back.
     */
    fun forgetClip(file: File): Boolean = RandomAccessFile(file, "rw").use { photo ->
        if (videoStart(photo.channel) != null) return false
        val head = read(photo.channel, 0, minOf(photo.length(), XMP_READ).toInt())
        val claims = clipClaims(String(head, Charsets.ISO_8859_1))
        for (claim in claims) {
            photo.seek(claim.first.toLong())
            photo.write(ByteArray(claim.last - claim.first + 1) { SPACE })
        }
        claims.isNotEmpty()
    }

    /**
     * Where the XMP in [head] says the file is a motion photo: the camera's `MotionPhoto` and
     * `MicroVideo` properties, and the container item whose semantic is `MotionPhoto`.
     */
    fun clipClaims(head: String): List<IntRange> {
        val start = head.indexOf("<x:xmpmeta").takeIf { it >= 0 } ?: return emptyList()
        val end = head.indexOf("</x:xmpmeta>", start).takeIf { it >= 0 } ?: return emptyList()
        val xmp = head.substring(start, end)
        return CLAIMS.flatMap { pattern -> pattern.findAll(xmp).map { it.range.first + start..it.range.last + start } }
    }

    /** How much of a photo is read for its XMP: it sits in the first segments, an Ultra HDR one's too. */
    private const val XMP_READ = 256L * 1024
    private val ITEM = Regex("""<Container:Item\b[^>]*>""")
    private val LENGTH = Regex("""Item:Length="(\d+)"""")
    private val CLAIMS = listOf(
        Regex("""\bG?Camera:(?:MotionPhoto|MicroVideo)\w*\s*=\s*"[^"]*""""),
        Regex("""\bG?Camera:(?:MotionPhoto|MicroVideo)\w*\s*=\s*'[^']*'"""),
        Regex("""<(G?Camera:(?:MotionPhoto|MicroVideo)\w*)\b[^>]*>[^<]*</\1>"""),
        Regex("""\bItem:Semantic\s*=\s*(?:"MotionPhoto"|'MotionPhoto')"""),
    )
    private const val SPACE: Byte = 0x20
    private val MICRO_VIDEO_OFFSET = Regex("""GCamera:MicroVideoOffset="(\d+)"""")
}
