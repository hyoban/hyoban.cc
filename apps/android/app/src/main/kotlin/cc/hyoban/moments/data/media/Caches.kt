package cc.hyoban.moments.data.media

import android.content.Context
import coil3.SingletonImageLoader
import cc.hyoban.moments.ui.viewer.MotionCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * What 清理缓存 on 我 counts and empties: everything the app keeps in its cache that it can fetch
 * or make again (photos and originals from the NAS and the camera, Coil's pictures, live photos'
 * clips, handoffs to other apps and copies made to leave the phone). Left alone: what others keep
 * open there and clear for themselves (WebView, MapLibre's tiles), a downloaded update waiting to
 * be installed, and anything written in the last few minutes, which may still be on its way.
 */
object Caches {
    /** Kept by others, or by the update waiting to be installed; neither counted nor touched. */
    private val others = setOf("WebView", "updates")

    private fun left(file: File) = file.name in others || file.name.startsWith("maplibre")

    /** How much it holds, in bytes. */
    suspend fun size(context: Context): Long = withContext(Dispatchers.IO) {
        context.cacheDir.listFiles().orEmpty().filterNot(::left).sumOf { top ->
            top.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
    }

    /** Empties it, then says how much it still holds. */
    suspend fun clear(context: Context): Long = withContext(Dispatchers.IO) {
        val cacheDir = context.cacheDir
        MediaCache.clearAll(cacheDir)
        MotionCache.clear(context)
        SingletonImageLoader.get(context).run {
            memoryCache?.clear()
            diskCache?.clear()
        }
        val cleared = MediaCache.names.toSet() + MotionCache.FOLDER + COIL
        val recent = System.currentTimeMillis() - RECENT_MS
        cacheDir.listFiles().orEmpty().filterNot { left(it) || it.name in cleared }.forEach { top ->
            // Deepest first, so a folder emptied of its old files goes too.
            top.walkBottomUp().forEach { file ->
                if (file.isFile && file.lastModified() < recent) file.delete()
                else if (file.isDirectory && file.list().isNullOrEmpty() && file != cacheDir) file.delete()
            }
        }
        size(context)
    }

    /** Coil's own folder, emptied through its loader. */
    private const val COIL = "coil3_disk_cache"

    /** What was written this lately may still be in use (a share, a publish). */
    private const val RECENT_MS = 10 * 60 * 1000L
}
