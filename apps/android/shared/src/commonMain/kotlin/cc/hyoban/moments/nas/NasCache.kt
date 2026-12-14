package cc.hyoban.moments.nas

import androidx.compose.ui.graphics.ImageBitmap
import cc.hyoban.moments.data.media.MediaCache
import kotlinx.coroutines.sync.Mutex
import java.io.File

/**
 * What the [Nas] keeps of what it read, under the cache directory: thumbnails in memory and on
 * disk, originals and live clips brought down, and the rest worth keeping ([keptData]).
 */
internal class NasCache(cacheDir: File) {
    /** The thumbnails read lately, byte-bounded to [MAX_THUMB_BYTES] so large 1440px stills can't bloat RAM. */
    private val thumbs = LinkedHashMap<String, ImageBitmap>(64, 0.75f, true)
    private var thumbBytes = 0L

    /** Thumbnails kept on disk, from one visit to the next. */
    val keptThumbs = MediaCache.nas(cacheDir, originals = false)

    /** The rest read off it that is worth keeping ([MediaCache.nasData]). */
    val keptData = MediaCache.nasData(cacheDir)

    /** The thumbnail kept in memory under [key], or null. */
    fun thumb(key: String): ImageBitmap? = synchronized(thumbs) { thumbs[key] }

    fun keepThumb(key: String, bitmap: ImageBitmap) {
        val added = bitmap.width.toLong() * bitmap.height * 4L
        synchronized(thumbs) {
            thumbs.put(key, bitmap)?.let { old -> thumbBytes -= old.width.toLong() * old.height * 4L }
            thumbBytes += added
            val iter = thumbs.entries.iterator()
            while (thumbBytes > MAX_THUMB_BYTES && iter.hasNext()) {
                val eldest = iter.next().value
                thumbBytes -= eldest.width.toLong() * eldest.height * 4L
                iter.remove()
            }
        }
    }

    fun clearThumbs() {
        synchronized(thumbs) {
            thumbs.clear()
            thumbBytes = 0L
        }
    }

    /** Originals fetched to be zoomed into, kept for adding and for the next visit. */
    val originals = MediaCache.nas(cacheDir, originals = true)
    private val fetching = mutableMapOf<String, Mutex>()

    /** [photo] on another visit too: changed on the NAS, it is uploaded again. */
    fun kept(photo: NasPhoto) = "${photo.id}-${photo.uploaded}"

    /**
     * Where a live photo's clip played from the NAS is kept on disk, the same from one sign-in to the
     * next: in its original ([Nas.original]) or apart ([Nas.liveStream]).
     */
    fun motionKey(photo: NasPhoto, apart: Boolean) = "nas/${if (apart) "live" else "original"}/${kept(photo)}"

    /** An iPhone live photo's clip if it is already down in the cache ([Nas.liveClip]). */
    fun cachedClip(photo: NasPhoto): File? = originals.file("live:${kept(photo)}")

    /** [photo]'s original if it is already down in the cache, whole. */
    fun cached(photo: NasPhoto): File? =
        originals.file(kept(photo))?.takeIf { photo.size <= 0 || it.length() == photo.size }

    /** The lock a fetch of [key] holds, made the first time. */
    fun fetchLock(key: String): Mutex = synchronized(fetching) { fetching.getOrPut(key) { Mutex() } }

    /** The lock of [key]'s fetch, if one was ever begun. */
    fun fetchLockOf(key: String): Mutex? = synchronized(fetching) { fetching[key] }

    companion object {
        private const val MAX_THUMB_BYTES = 24L * 1024 * 1024
    }
}
