package cc.hyoban.moments.data.media

import cc.hyoban.moments.core.logWarning
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.spec.MediaType
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.spec.PublishedMedia
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI

/**
 * A photo or video as it leaves the device, whichever way it goes (the phone's share sheet, a
 * folder on the Mac): the device's own copy while it is there, else the published original, kept
 * from its upload ([keepPublished]) or downloaded once, as objects never change; and never where it was taken, which
 * is blanked on everything written ([Location.stripped]), as publishing blanks it.
 */
object Outgoing {
    /** One file of an item: where the device keeps it, if it does, and what was published of it. */
    data class Part(val local: String?, val published: PublishedMedia?, val video: Boolean)

    /** How the device reads its own files: opens one by its address, and names its type and an extension for a type. */
    interface Files {
        fun open(address: String): InputStream?
        fun type(address: String): String?
        fun extension(type: String): String
    }

    /**
     * The files [media] goes out as: a photo, a video whole, a live photo's still, and with
     * [withClip] its clip after it.
     */
    fun parts(media: MomentMedia, withClip: Boolean): List<Part> {
        val local = media.local
        val published = media.published
        return when (media.type) {
            MediaType.IMAGE -> listOf(Part(local?.uri, published, video = false))
            MediaType.VIDEO -> listOf(Part(local?.let { it.videoUri ?: it.uri }, published, video = true))
            MediaType.LIVE_PHOTO -> listOfNotNull(
                Part(local?.uri, published, video = false),
                Part(local?.videoUri, published?.video, video = true)
                    .takeIf { withClip && (it.local != null || it.published != null) },
            )
        }
    }

    /**
     * [part] written to [directory] as `<name>.<its extension>`, and its type. The device's copy
     * is read when it is still there; a published one is downloaded into [originals] only when
     * the device's copy is gone or isn't the one published, and kept there for the next time.
     * [progress] is told how much of a download has come, 0 to 1; it may throw to stop it.
     */
    fun fetch(part: Part, urls: MediaUrls, files: Files, directory: File, originals: File, name: String, progress: (Float) -> Unit = {}): Pair<File, String> {
        val published = part.published
        part.local?.let { local ->
            val own = if (published == null) {
                own(local, part.video, files, directory, name)
            } else {
                runCatching { own(local, part.video, files, directory, name) }.getOrNull()
            }
            // Publishing blanks a location in place, so the published original keeps the size of the device's copy without it.
            if (own != null && (published == null || own.first.length() == published.bytes)) return own
            own?.first?.delete()
        }
        if (published == null) throw IOException("$name is neither published nor on the device")
        val type = published.contentType
        val cached = kept(originals, published)
        if (!cached.isFile || cached.length() != published.bytes) {
            originals.mkdirs()
            val partial = File.createTempFile("download-", null, originals)
            try {
                Http.client.newCall(Request.Builder().url(urls.asset(published.key)).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("GET ${published.key} answered ${response.code}")
                    val total = published.bytes.takeIf { it > 0 } ?: response.body!!.contentLength()
                    partial.outputStream().use { out ->
                        val from = response.body!!.byteStream()
                        val buffer = ByteArray(64 * 1024)
                        var read = 0L
                        while (true) {
                            val n = from.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            read += n
                            if (total > 0) progress((read.toFloat() / total).coerceAtMost(1f))
                        }
                    }
                }
                if (!partial.renameTo(cached)) throw IOException("Can't keep ${published.key}")
            } finally {
                partial.delete()
            }
        } else {
            cached.setLastModified(System.currentTimeMillis())
        }
        progress(1f)
        val file = File(directory, "$name.${files.extension(type)}")
        cached.copyTo(file, overwrite = true)
        blank(file, part.video || type.startsWith("video/"), directory)
        return file to type
    }

    /** Where [published] is kept in [originals]: by its key and ETag, as an object never changes. */
    private fun kept(originals: File, published: PublishedMedia) =
        File(originals, "${published.key}-${published.etag}".replace(Regex("[^A-Za-z0-9._-]"), "_"))

    /**
     * Moves the device's own copies of [local], just published as [published], into [originals], so
     * [fetch] finds them there rather than downloading what the device sent a moment ago. They may
     * still say where they were taken, as the device's do: [fetch] blanks what it writes. One that
     * can't be moved is only downloaded when it is next asked for.
     */
    fun keepPublished(local: MomentMedia, published: MomentMedia, originals: File) {
        val sent = parts(local, withClip = true)
        val now = parts(published, withClip = true)
        for (part in sent) {
            val address = part.local ?: continue
            val original = now.firstOrNull { it.video == part.video }?.published ?: continue
            runCatching {
                val file = File(URI(address))
                if (!file.isFile || file.length() != original.bytes) return@runCatching
                originals.mkdirs()
                val to = kept(originals, original)
                if (!file.renameTo(to)) throw IOException("Can't move it to the cache")
                to.setLastModified(System.currentTimeMillis())
            }.onFailure { logWarning("Moments", "not kept for sharing: ${original.key}", it) }
        }
    }

    /** Deletes the [originals] not shared, nor published, for a week. */
    fun dropOld(originals: File) {
        val cutoff = System.currentTimeMillis() - KEPT_MS
        originals.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    /** How long an original, or a handoff, is kept. */
    const val KEPT_MS = 7 * 24 * 60 * 60 * 1000L

    /** The device's file at [address], copied to [directory] as `<name>.<its extension>` without where it was taken. */
    private fun own(address: String, video: Boolean, files: Files, directory: File, name: String): Pair<File, String> {
        val type = files.type(address) ?: if (video) "video/mp4" else "image/jpeg"
        val file = File(directory, "$name.${files.extension(type)}")
        val input = files.open(address) ?: throw IOException("Can't read $address")
        try {
            input.use { from -> file.outputStream().use { from.copyTo(it) } }
            blank(file, video || type.startsWith("video/"), directory)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return file to type
    }

    /** Blanks where [file] was taken, in place since [file] is already our temporary copy. */
    private fun blank(file: File, video: Boolean, directory: File) {
        Location.stripInPlace(file, video)
    }

    /** The pictures a computer's files are, by their names' endings: what its file dialog offers and a drop takes. */
    val PICTURES = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif")
}
