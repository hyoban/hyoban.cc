package cc.hyoban.moments.ui.picker

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import cc.hyoban.moments.ui.CameraShot
import cc.hyoban.moments.ui.components.hasPermission
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import cc.hyoban.moments.Settings
import cc.hyoban.moments.core.logWarning

/** A photo or a video in the phone's gallery, as the media store lists it. */
data class LocalItem(
    val id: Long,
    val uri: Uri,
    /** When it was taken, else added, in milliseconds. */
    val taken: Long,
    val mime: String?,
    val video: Boolean,
    /** A video's length, in milliseconds. */
    val duration: Long?,
    val album: String?,
    val albumId: Long?,
    val name: String?,
    val bytes: Long?,
    val width: Int?,
    val height: Int?,
    val day: LocalDate = Instant.ofEpochMilli(taken).atZone(ZoneId.systemDefault()).toLocalDate(),
) {
    val key get() = "local/$id"
}

/** An album of the gallery: its photos' folder, as the gallery groups them. */
data class LocalAlbum(val id: Long, val name: String, val count: Int) {
    /** Whether the app writes it itself: its Here album, or one of 准备图文's Here Share albums. */
    val own get() = ownAlbum(name)
}

/** Whether the album named [name] is the app's own, the Here album or a Here Share one. */
fun ownAlbum(name: String?): Boolean = name == "Here" || name?.startsWith("Here Share-") == true

/** Whether [item] is in an album hidden in 相簿, which [settings] keeps. */
fun hiddenAlbum(settings: Settings, item: LocalItem): Boolean =
    item.albumId != null && settings.isAlbumHidden(item.albumId.toString(), ownAlbum(item.album))

/** How much of the gallery the app may see. */
enum class GalleryAccess { ALL, CHOSEN, NONE }

object LocalMedia {
    /** What is asked for: photos and videos, and on Android 14 and later what the system offers to choose a few. */
    val permissions: Array<String> = buildList {
        add(Manifest.permission.READ_MEDIA_IMAGES)
        add(Manifest.permission.READ_MEDIA_VIDEO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    }.toTypedArray()

    fun access(context: Context): GalleryAccess = when {
        context.hasPermission(Manifest.permission.READ_MEDIA_IMAGES) -> GalleryAccess.ALL
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            context.hasPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> GalleryAccess.CHOSEN
        else -> GalleryAccess.NONE
    }

    private val collection: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val images: Uri = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    private val videos: Uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)

    /**
     * Every photo and video the app may see, newest first, again whenever the gallery changes. A
     * read that fails (the permission withdrawn while it ran, no cursor) sends nothing, so the
     * photos already read and what was chosen of them stay until a read succeeds.
     */
    fun items(context: Context): Flow<List<LocalItem>> = changes(context).mapNotNull {
        try {
            val stills = query(context, images, video = false) ?: return@mapNotNull null
            val clips = query(context, videos, video = true) ?: return@mapNotNull null
            (stills + clips).sortedByDescending { it.taken }
        } catch (_: SecurityException) {
            null
        }
    }.flowOn(Dispatchers.IO)

    /** Once at first and again whenever the gallery changes, conflated. */
    private fun changes(context: Context): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        context.contentResolver.registerContentObserver(collection, true, observer)
        trySend(Unit)
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.conflate()

    private fun query(context: Context, uri: Uri, video: Boolean): List<LocalItem>? {
        val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.BUCKET_ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.MediaColumns.ORIENTATION,
        )
        return context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
            fun long(i: Int) = if (c.isNull(i)) null else c.getLong(i)
            fun int(i: Int) = if (c.isNull(i)) null else c.getInt(i).takeIf { it > 0 }
            val zone = ZoneId.systemDefault()
            buildList(c.count) {
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val turned = c.getInt(11).let { it == 90 || it == 270 }
                    val w = int(9)
                    val h = int(10)
                    val taken = long(1)?.takeIf { it > 0 } ?: ((long(2) ?: 0L) * 1000)
                    add(LocalItem(
                        id = id,
                        uri = ContentUris.withAppendedId(uri, id),
                        taken = taken,
                        mime = c.getString(3),
                        video = video,
                        duration = long(4),
                        album = c.getString(5),
                        albumId = long(6),
                        name = c.getString(7),
                        bytes = long(8),
                        width = if (turned) h else w,
                        height = if (turned) w else h,
                        day = Instant.ofEpochMilli(taken).atZone(zone).toLocalDate(),
                    ))
                }
            }
        }
    }

    @Volatile private var cachedAlbumSummaries: Pair<Long, List<LocalAlbum>>? = null

    /**
     * Lightweight album summary reading only BUCKET_ID + BUCKET_DISPLAY_NAME with a 30s TTL cache,
     * so visiting 我 never allocates tens of thousands of LocalItem rows just to count hidden albums.
     */
    fun albumSummaries(context: Context): List<LocalAlbum> {
        if (access(context) == GalleryAccess.NONE) return emptyList()
        val now = System.currentTimeMillis()
        cachedAlbumSummaries?.let { (at, list) -> if (now - at < 30_000L) return list }
        val cols = arrayOf(MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
        val counts = LinkedHashMap<Long, Pair<String, Int>>()
        fun scan(uri: Uri) {
            runCatching {
                context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        if (c.isNull(0)) continue
                        val id = c.getLong(0)
                        val name = c.getString(1).orEmpty().ifEmpty { id.toString() }
                        val prev = counts[id]
                        counts[id] = if (prev == null) name to 1 else prev.first to (prev.second + 1)
                    }
                }
            }
        }
        scan(images)
        scan(videos)
        return counts.entries.map { (id, v) -> LocalAlbum(id, v.first, v.second) }
            .sortedByDescending { it.count }
            .also { cachedAlbumSummaries = now to it }
    }

    /**
     * The photos and videos added to the gallery since [since] (in milliseconds), oldest first, each
     * with its size, again whenever the gallery changes: what the camera app saved while a Moment
     * waited for it. A camera may list a live photo's still first and write it again with its clip
     * a few seconds later, so the same one comes again with its new size. The app's own albums are
     * left out, and nothing is seen without the whole gallery to look in.
     */
    fun addedSince(context: Context, since: Long): Flow<List<CameraShot>> = changes(context).map {
        if (access(context) == GalleryAccess.ALL) shotsSince(context, since) else emptyList()
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun shotsSince(context: Context, since: Long): List<CameraShot> {
        val columns = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})" +
            " AND ${MediaStore.MediaColumns.DATE_ADDED} >= ?"
        val order = "${MediaStore.MediaColumns.DATE_ADDED} ASC, ${MediaStore.Files.FileColumns._ID} ASC"
        return context.contentResolver.query(collection, columns, selection, arrayOf((since / 1000).toString()), order)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val bytes = if (c.isNull(3)) 0L else c.getLong(3)
                    if (bytes <= 0 || ownAlbum(c.getString(2))) continue
                    val video = c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    add(CameraShot(forMoment(context, ContentUris.withAppendedId(if (video) videos else images, c.getLong(0))), bytes))
                }
            }
        }.orEmpty()
    }

    /** The albums in [items], the largest first. */
    fun albums(items: List<LocalItem>): List<LocalAlbum> =
        items.filter { it.albumId != null }.groupBy { it.albumId!! }
            .map { (id, them) -> LocalAlbum(id, them.first().album ?: "", them.size) }
            .sortedByDescending { it.count }

    /**
     * The gallery's motion photos, by id, as their XMP in the media store says, in one
     * query rather than one for each photo, for 相册's badges and filter.
     */
    fun motionIds(context: Context): Set<Long> = runCatching {
        val xmp = "CAST(${MediaStore.MediaColumns.XMP} AS TEXT)"
        val where = MOTION_MARKS.joinToString(" OR ") { "$xmp LIKE ?" }
        context.contentResolver.query(images, arrayOf(MediaStore.MediaColumns._ID), where, MOTION_MARKS.map { "%$it%" }.toTypedArray(), null)?.use { c ->
            buildSet { while (c.moveToNext()) add(c.getLong(0)) }
        }.orEmpty()
    }.onFailure { logWarning("Moments", "gallery: motion photos not listed", it) }.getOrDefault(emptySet())

    /** What a motion photo's XMP says of it, Google's and Samsung's and the older Camera's. */
    private val MOTION_MARKS = listOf("MotionPhoto=\"1\"", "MicroVideo=\"1\"", "<GCamera:MotionPhoto>1")

    /**
     * [uri] for a Moment: the original, where the app may see where it was taken, so its EXIF keeps
     * its place; the media store's redacted copy otherwise.
     */
    fun forMoment(context: Context, uri: Uri): Uri =
        if (context.hasPermission(Manifest.permission.ACCESS_MEDIA_LOCATION)) MediaStore.setRequireOriginal(uri) else uri
}
