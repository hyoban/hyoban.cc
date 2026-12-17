package cc.hyoban.moments.ui.viewer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.system.Os
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.ui.design.AppTheme
import coil3.disk.DiskCache
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Path.Companion.toOkioPath

// What the viewer's live photos and videos share: a 300 MB LRU disk cache, so a clip or a video
// seen before starts at once; a platform MediaPlayer made for a page while it's the one shown and
// let go after; and an HDR-capable SurfaceView that stays out of sight until its first frame draws.

/** The clips and videos on disk, 300 MB of them; the least lately seen go first. */
internal object MotionCache {
    @Volatile private var cache: DiskCache? = null

    /** Empties it: through the open cache, else its folder. */
    fun clear(context: Context) {
        val app = context.applicationContext
        val open = cache
        if (open != null) runCatching { open.clear() }
        else File(app.cacheDir, FOLDER).deleteRecursively()
        File(app.cacheDir, ACTIVE_FOLDER).deleteRecursively()
    }

    fun of(context: Context): DiskCache = cache ?: synchronized(this) {
        cache ?: run {
            val dir = File(context.applicationContext.cacheDir, FOLDER)
            // Clean up legacy Media3 SimpleCache shards once if upgrading from an earlier build.
            if (File(dir, "cached_content_index.exi").exists()) {
                dir.deleteRecursively()
            }
            DiskCache.Builder()
                .directory(dir.toOkioPath())
                .maxSizeBytes(300L * 1024 * 1024)
                .build()
                .also { cache = it }
        }
    }

    fun keyOf(rawKey: String, start: Long): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$rawKey@$start".toByteArray(Charsets.UTF_8))
        return buildString(64) {
            for (b in digest) append(((b.toInt() and 0xff) + 0x100).toString(16).substring(1))
        }
    }

    const val FOLDER = "motion"
    internal const val ACTIVE_FOLDER = "motion-active"
}

/**
 * Random-access HTTP [MediaDataSource] backed by [OkHttpClient] and [DiskCache].
 *
 * Streams from [startOffset] onward into a sparse temporary file so `NuPlayer` can jump to a
 * trailing `moov` atom and back without re-downloading ranges, and commits the completed asset to
 * [cache] once all byte spans merge to `[0, totalSize)`.
 */
internal class ChunkedHttpMediaDataSource(
    private val client: OkHttpClient,
    private val url: String,
    private val headers: Map<String, String>,
    private val startOffset: Long,
    private val tempDir: File,
    private val cache: DiskCache?,
    private val hashedCacheKey: String?,
) : MediaDataSource() {
    @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
    private val lock = Object()
    private val tempFile: File
    private val raf: RandomAccessFile
    private val spans = ArrayList<LongArray>()
    private var totalSize: Long = SIZE_UNKNOWN
    private var closed = false
    private var committed = false
    private var committing = false
    private var terminalError: IOException? = null
    private var activeStreamId = 0L
    private var activeCursor = -1L
    private var activeCall: Call? = null

    init {
        tempDir.mkdirs()
        tempFile = File(tempDir, "${UUID.randomUUID()}.part")
        raf = RandomAccessFile(tempFile, "rw")
    }

    override fun getSize(): Long {
        synchronized(lock) {
            var retries = 0
            while (!closed && totalSize == SIZE_UNKNOWN) {
                val err = terminalError
                if (err != null) {
                    if (retries >= MAX_RETRIES) throw err
                    terminalError = null
                    retries++
                }
                ensureStreamLocked(0L)
                lock.wait(2_000L)
            }
            if (closed) return -1L
            return if (totalSize >= 0L) totalSize else -1L
        }
    }

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0L) return -1
        if (size == 0) return 0
        var toRead: Int
        synchronized(lock) {
            var retries = 0
            while (true) {
                if (closed) return -1
                if (totalSize >= 0L && position >= totalSize) return -1
                val avail = availableFromLocked(position)
                if (avail > 0L) {
                    toRead = minOf(size.toLong(), avail).toInt()
                    // Keep filling any remaining uncached tail in the background while decoding.
                    if (activeCall == null && totalSize > 0L && !isCompleteLocked()) {
                        val nextGap = nextMissingFromLocked(position + avail)
                        if (nextGap >= 0L) startStreamLocked(nextGap)
                    }
                    break
                }
                val err = terminalError
                if (err != null) {
                    if (retries >= MAX_RETRIES) throw err
                    terminalError = null
                    retries++
                }
                ensureStreamLocked(position)
                lock.wait(2_000L)
            }
        }
        val channel = raf.channel
        val dst = ByteBuffer.wrap(buffer, offset, toRead)
        while (dst.hasRemaining()) {
            val n = channel.read(dst, position + dst.position() - offset)
            if (n <= 0) break
        }
        val done = dst.position() - offset
        return if (done == 0) -1 else done
    }

    override fun close() {
        val callToCancel: Call?
        val deferCleanup: Boolean
        synchronized(lock) {
            if (closed) return
            closed = true
            activeStreamId++
            callToCancel = activeCall
            activeCall = null
            deferCleanup = committing
            lock.notifyAll()
        }
        callToCancel?.cancel()
        if (!deferCleanup) {
            runCatching { raf.close() }
            runCatching { tempFile.delete() }
        }
    }

    internal fun awaitCacheCommit(timeoutMs: Long = 3_000L) {
        synchronized(lock) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (committing) {
                val rem = deadline - System.currentTimeMillis()
                if (rem <= 0L) break
                lock.wait(rem)
            }
        }
    }

    private fun availableFromLocked(pos: Long): Long {
        for (span in spans) {
            if (pos < span[0]) return 0L
            if (pos < span[1]) return span[1] - pos
        }
        return 0L
    }

    private fun nextMissingFromLocked(fromPos: Long): Long {
        val limit = totalSize
        var cursor = fromPos.coerceAtLeast(0L)
        for (span in spans) {
            if (span[1] <= cursor) continue
            if (span[0] > cursor) return cursor
            cursor = span[1]
        }
        if (limit < 0L || cursor < limit) return cursor
        // Wrap around to fill any skipped prefix before `fromPos`.
        if (fromPos > 0L) {
            if (spans.isEmpty() || spans[0][0] > 0L) return 0L
            if (spans[0][1] < limit) return spans[0][1]
        }
        return -1L
    }

    private fun nextSpanStartAfterLocked(pos: Long): Long {
        for (span in spans) {
            if (span[0] > pos) return span[0]
        }
        return -1L
    }

    private fun addSpanLocked(start: Long, end: Long) {
        if (end <= start) return
        var newStart = start
        var newEnd = end
        var idx = 0
        while (idx < spans.size && spans[idx][1] < newStart) idx++
        while (idx < spans.size && spans[idx][0] <= newEnd) {
            newStart = minOf(newStart, spans[idx][0])
            newEnd = maxOf(newEnd, spans[idx][1])
            spans.removeAt(idx)
        }
        spans.add(idx, longArrayOf(newStart, newEnd))
    }

    private fun isCompleteLocked(): Boolean =
        totalSize > 0L && spans.size == 1 && spans[0][0] == 0L && spans[0][1] >= totalSize

    private fun ensureStreamLocked(targetPos: Long) {
        if (activeCall != null && activeCursor in 0L..targetPos && targetPos - activeCursor <= COALESCE_WINDOW) {
            return
        }
        startStreamLocked(targetPos)
    }

    private fun startStreamLocked(startPos: Long) {
        activeStreamId++
        val streamId = activeStreamId
        val prev = activeCall
        activeCall = null
        activeCursor = startPos
        prev?.cancel()
        IO_POOL.execute { runStream(streamId, startPos) }
    }

    private fun runStream(streamId: Long, initialPos: Long) {
        var gapStart = initialPos
        while (true) {
            val gapEndExclusive: Long
            val call: Call
            synchronized(lock) {
                if (closed || activeStreamId != streamId) return
                val nextStart = nextSpanStartAfterLocked(gapStart)
                gapEndExclusive = nextStart
                val reqBuilder = Request.Builder().url(url)
                for ((k, v) in headers) reqBuilder.header(k, v)
                val absStart = startOffset + gapStart
                val rangeValue = if (gapEndExclusive > gapStart) {
                    "bytes=$absStart-${startOffset + gapEndExclusive - 1L}"
                } else {
                    "bytes=$absStart-"
                }
                reqBuilder.header("Range", rangeValue)
                call = client.newCall(reqBuilder.build())
                activeCall = call
                activeCursor = gapStart
            }

            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IOException("Empty body")
                    var writePos = gapStart
                    var skipBytes = 0L
                    synchronized(lock) {
                        if (closed || activeStreamId != streamId) return
                        if (response.code == 206) {
                            val parsed = parseContentRange(response.header("Content-Range"))
                            if (parsed != null) {
                                val (rangeStart, _, fullTotal) = parsed
                                if (fullTotal > startOffset) totalSize = fullTotal - startOffset
                                writePos = (rangeStart - startOffset).coerceAtLeast(0L)
                            } else if (totalSize == SIZE_UNKNOWN) {
                                val len = body.contentLength()
                                totalSize = if (len >= 0L && gapStart == 0L && gapEndExclusive < 0L) len else -1L
                            }
                        } else {
                            // 200 OK: server ignored Range and sent from byte 0.
                            val len = body.contentLength()
                            if (len > startOffset) totalSize = len - startOffset
                            else if (totalSize == SIZE_UNKNOWN) totalSize = -1L
                            skipBytes = startOffset
                            writePos = 0L
                        }
                        activeCursor = writePos
                        lock.notifyAll()
                    }

                    val source = body.source()
                    if (skipBytes > 0L) source.skip(skipBytes)
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        synchronized(lock) {
                            if (closed || activeStreamId != streamId) return
                        }
                        val n = source.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        val src = ByteBuffer.wrap(buf, 0, n)
                        val channel = raf.channel
                        while (src.hasRemaining()) {
                            val w = channel.write(src, writePos + src.position())
                            if (w <= 0) throw IOException("channel write returned $w")
                        }
                        var shouldCommit = false
                        var nextGap = -1L
                        synchronized(lock) {
                            if (closed || activeStreamId != streamId) return
                            addSpanLocked(writePos, writePos + n)
                            writePos += n
                            activeCursor = writePos
                            if (totalSize == -1L && source.exhausted() && spans.size == 1 && spans[0][0] == 0L) {
                                totalSize = spans[0][1]
                            }
                            if (!committed && isCompleteLocked()) {
                                committed = true
                                committing = true
                                shouldCommit = true
                            }
                            // Stop early if we ran into an already-downloaded span (e.g. from a 200 OK fallback).
                            if (gapEndExclusive > 0L && writePos >= gapEndExclusive) {
                                nextGap = nextMissingFromLocked(writePos)
                            }
                            lock.notifyAll()
                        }
                        if (shouldCommit) commitToDiskCache()
                        if (nextGap >= 0L || shouldCommit) break
                    }

                    var shouldCommitAtEof = false
                    var nextToFill = -1L
                    synchronized(lock) {
                        if (closed || activeStreamId != streamId) return
                        if (totalSize == -1L && spans.size == 1 && spans[0][0] == 0L) {
                            totalSize = spans[0][1]
                        }
                        if (!committed && isCompleteLocked()) {
                            committed = true
                            committing = true
                            shouldCommitAtEof = true
                        } else {
                            nextToFill = nextMissingFromLocked(writePos)
                        }
                        if (nextToFill < 0L) activeCall = null
                        lock.notifyAll()
                    }
                    if (shouldCommitAtEof) commitToDiskCache()
                    if (nextToFill >= 0L) {
                        gapStart = nextToFill
                        continue
                    }
                    return
                }
            } catch (e: IOException) {
                synchronized(lock) {
                    if (closed || activeStreamId != streamId) return
                    activeCall = null
                    terminalError = e
                    lock.notifyAll()
                    return
                }
            } catch (t: Throwable) {
                synchronized(lock) {
                    if (closed || activeStreamId != streamId) return
                    activeCall = null
                    terminalError = IOException(t)
                    lock.notifyAll()
                    return
                }
            }
        }
    }

    private fun commitToDiskCache() {
        val length = synchronized(lock) { totalSize }
        try {
            val disk = cache
            val key = hashedCacheKey
            if (disk != null && key != null && length > 0L) {
                val editor = disk.openEditor(key)
                if (editor != null) {
                    try {
                        editor.data.toFile().outputStream().buffered(256 * 1024).use { out ->
                            val buf = ByteArray(64 * 1024)
                            val channel = raf.channel
                            var pos = 0L
                            while (pos < length) {
                                val chunk = minOf(buf.size.toLong(), length - pos).toInt()
                                val dst = ByteBuffer.wrap(buf, 0, chunk)
                                while (dst.hasRemaining()) {
                                    val n = channel.read(dst, pos + dst.position())
                                    if (n <= 0) throw IOException("Unexpected EOF committing cache")
                                }
                                out.write(buf, 0, chunk)
                                pos += chunk
                            }
                        }
                        editor.commit()
                    } catch (_: Throwable) {
                        runCatching { editor.abort() }
                    }
                }
            }
        } finally {
            val cleanupNow: Boolean
            synchronized(lock) {
                committing = false
                cleanupNow = closed
                lock.notifyAll()
            }
            if (cleanupNow) {
                runCatching { raf.close() }
                runCatching { tempFile.delete() }
            }
        }
    }

    companion object {
        private const val SIZE_UNKNOWN = -2L
        private const val COALESCE_WINDOW = 256L * 1024L
        private const val MAX_RETRIES = 2
        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""")
        private val IO_POOL = Executors.newCachedThreadPool { r ->
            Thread(r, "MotionHttpSource").apply { isDaemon = true }
        }

        internal fun parseContentRange(header: String?): Triple<Long, Long, Long>? {
            if (header == null) return null
            val match = CONTENT_RANGE_REGEX.find(header) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val end = match.groupValues[2].toLongOrNull() ?: return null
            val total = match.groupValues[3].let { if (it == "*") -1L else it.toLongOrNull() ?: return null }
            return Triple(start, end, total)
        }
    }
}

/**
 * Lightweight wrapper over platform [MediaPlayer] exposing the state model used by [LiveMotion]
 * and [VideoPlayback], with audio-focus and headphone-unplug handling.
 */
class ClipPlayer internal constructor(
    context: Context,
    private val mediaPlayer: MediaPlayer,
    private val ownedResource: Closeable?,
) {
    interface Listener {
        fun onEvents() {}
        fun onRenderedFirstFrame() {}
        fun onVideoSizeChanged(width: Int, height: Int) {}
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = appContext.getSystemService(AudioManager::class.java)
    private val listeners = CopyOnWriteArraySet<Listener>()
    private var prepared = false
    private var released = false
    private var attachedView: SurfaceView? = null
    private var surfaceCallback: SurfaceHolder.Callback? = null
    private var hasAudioFocus = false
    private var noisyRegistered = false

    var playbackState: Int = STATE_BUFFERING
        private set

    var firstFrameRendered: Boolean = false
        private set

    var videoWidth: Int = 0
        private set

    var videoHeight: Int = 0
        private set

    /** Whether audible playback requests exclusive media audio focus from other apps. */
    var takeAudioFocusWhenAudible: Boolean = false
        set(value) {
            field = value
            syncAudioFocusAndNoisy()
        }

    var volume: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (field == clamped) return
            field = clamped
            if (!released) runCatching { mediaPlayer.setVolume(clamped, clamped) }
            syncAudioFocusAndNoisy()
            notifyEvents()
        }

    var playWhenReady: Boolean = false
        set(value) {
            if (field == value || released) return
            field = value
            applyPlayState()
            notifyEvents()
        }

    val isPlaying: Boolean
        get() = !released && prepared && playWhenReady && playbackState == STATE_READY

    val duration: Long
        get() = if (!released && prepared) runCatching { mediaPlayer.duration.toLong().coerceAtLeast(0L) }.getOrDefault(0L) else 0L

    val currentPosition: Long
        get() = if (!released && prepared) runCatching { mediaPlayer.currentPosition.toLong().coerceAtLeast(0L) }.getOrDefault(0L) else 0L

    val isPlayPauseAvailable: Boolean
        get() = !released && prepared

    private val focusRequest: AudioFocusRequest by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(MEDIA_AUDIO_ATTRIBUTES)
            .setOnAudioFocusChangeListener({ change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    pause()
                }
            }, mainHandler)
            .build()
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && volume > 0f) {
                pause()
            }
        }
    }

    init {
        mediaPlayer.setAudioAttributes(MEDIA_AUDIO_ATTRIBUTES)
        mediaPlayer.setOnPreparedListener { mp ->
            if (released) return@setOnPreparedListener
            prepared = true
            mp.setVolume(volume, volume)
            val w = mp.videoWidth
            val h = mp.videoHeight
            if (w > 0 && h > 0) {
                videoWidth = w
                videoHeight = h
                listeners.forEach { it.onVideoSizeChanged(w, h) }
            }
            playbackState = STATE_READY
            applyPlayState()
            notifyEvents()
        }
        mediaPlayer.setOnVideoSizeChangedListener { _, w, h ->
            if (released || w <= 0 || h <= 0) return@setOnVideoSizeChangedListener
            if (videoWidth != w || videoHeight != h) {
                videoWidth = w
                videoHeight = h
                listeners.forEach { it.onVideoSizeChanged(w, h) }
            }
        }
        mediaPlayer.setOnInfoListener { _, what, _ ->
            if (!released) {
                when (what) {
                    MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> markFirstFrame()
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                        if (prepared && playbackState != STATE_ENDED) {
                            playbackState = STATE_BUFFERING
                            notifyEvents()
                        }
                    }
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                        if (prepared && playbackState == STATE_BUFFERING) {
                            playbackState = STATE_READY
                            notifyEvents()
                        }
                    }
                }
            }
            false
        }
        mediaPlayer.setOnCompletionListener {
            if (released) return@setOnCompletionListener
            playWhenReady = false
            playbackState = STATE_ENDED
            syncAudioFocusAndNoisy()
            notifyEvents()
        }
        mediaPlayer.setOnErrorListener { _, _, _ ->
            if (!released) {
                playWhenReady = false
                playbackState = STATE_IDLE
                syncAudioFocusAndNoisy()
                notifyEvents()
            }
            true
        }
    }

    internal fun markFirstFrame() {
        if (!firstFrameRendered) {
            firstFrameRendered = true
            listeners.forEach { it.onRenderedFirstFrame() }
        }
    }

    fun play() {
        if (released) return
        if (playbackState == STATE_ENDED && prepared) {
            playbackState = STATE_READY
        }
        playWhenReady = true
    }

    fun pause() {
        if (released) return
        playWhenReady = false
    }

    fun seekTo(positionMs: Long) {
        if (released || !prepared) return
        val target = positionMs.coerceAtLeast(0L)
        if (playbackState == STATE_ENDED) playbackState = STATE_READY
        runCatching { mediaPlayer.seekTo(target, MediaPlayer.SEEK_CLOSEST) }
        if (playWhenReady) applyPlayState()
        notifyEvents()
    }

    fun seekToDefaultPosition() = seekTo(0L)

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    internal fun setVideoSurfaceView(view: SurfaceView) {
        if (attachedView === view) return
        clearVideoSurfaceView(attachedView)
        attachedView = view
        val callback = object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (!released) runCatching { mediaPlayer.setDisplay(holder) }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if (!released) runCatching { mediaPlayer.setDisplay(null) }
            }
        }
        surfaceCallback = callback
        view.holder.addCallback(callback)
        if (view.holder.surface?.isValid == true && !released) {
            runCatching { mediaPlayer.setDisplay(view.holder) }
        }
    }

    internal fun clearVideoSurfaceView(view: SurfaceView?) {
        if (view == null || attachedView !== view) return
        surfaceCallback?.let { view.holder.removeCallback(it) }
        surfaceCallback = null
        attachedView = null
        if (!released) runCatching { mediaPlayer.setDisplay(null) }
    }

    internal fun prepareAsync() {
        if (released) return
        runCatching { mediaPlayer.prepareAsync() }.onFailure {
            playbackState = STATE_IDLE
            notifyEvents()
        }
    }

    internal fun release() {
        if (released) return
        released = true
        listeners.clear()
        clearVideoSurfaceView(attachedView)
        abandonFocusAndNoisy()
        mediaPlayer.setOnPreparedListener(null)
        mediaPlayer.setOnVideoSizeChangedListener(null)
        mediaPlayer.setOnInfoListener(null)
        mediaPlayer.setOnCompletionListener(null)
        mediaPlayer.setOnErrorListener(null)
        RELEASE_POOL.execute {
            runCatching { mediaPlayer.reset() }
            runCatching { mediaPlayer.release() }
            runCatching { ownedResource?.close() }
        }
    }

    private fun applyPlayState() {
        if (released || !prepared) return
        if (playWhenReady && playbackState != STATE_ENDED) {
            syncAudioFocusAndNoisy()
            runCatching {
                if (!mediaPlayer.isPlaying) mediaPlayer.start()
            }
        } else {
            runCatching {
                if (mediaPlayer.isPlaying) mediaPlayer.pause()
            }
            syncAudioFocusAndNoisy()
        }
    }

    private fun syncAudioFocusAndNoisy() {
        val wantNoisy = !released && playWhenReady && volume > 0f && playbackState != STATE_ENDED
        if (wantNoisy && !noisyRegistered) {
            runCatching {
                appContext.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                noisyRegistered = true
            }
        } else if (!wantNoisy && noisyRegistered) {
            runCatching { appContext.unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }

        val wantFocus = wantNoisy && takeAudioFocusWhenAudible
        if (wantFocus && !hasAudioFocus) {
            audioManager?.requestAudioFocus(focusRequest)
            hasAudioFocus = true
        } else if (!wantFocus && hasAudioFocus) {
            audioManager?.abandonAudioFocusRequest(focusRequest)
            hasAudioFocus = false
        }
    }

    private fun abandonFocusAndNoisy() {
        if (noisyRegistered) {
            runCatching { appContext.unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
        if (hasAudioFocus) {
            audioManager?.abandonAudioFocusRequest(focusRequest)
            hasAudioFocus = false
        }
    }

    private fun notifyEvents() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            listeners.forEach { it.onEvents() }
        } else {
            mainHandler.post { if (!released) listeners.forEach { it.onEvents() } }
        }
    }

    companion object {
        const val STATE_IDLE = 1
        const val STATE_BUFFERING = 2
        const val STATE_READY = 3
        const val STATE_ENDED = 4

        private val MEDIA_AUDIO_ATTRIBUTES = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
            .build()

        private val RELEASE_POOL = Executors.newSingleThreadExecutor { r ->
            Thread(r, "MotionPlayerRelease").apply { isDaemon = true }
        }
    }
}

/**
 * A player of [url] through the disk cache, or of its file on the phone, while [active], set up by
 * [configure] and prepared, or null while not; it is released when the page goes or stops being
 * shown. A file or a gallery's item is read from [start] on; a url asked with [headers], a
 * sign-in's, is kept on disk only by a [cacheKey] of its own.
 */
@Composable
fun rememberCachedPlayer(
    url: String,
    active: Boolean,
    start: Long = 0,
    headers: Map<String, String> = emptyMap(),
    cacheKey: String? = null,
    configure: ClipPlayer.() -> Unit = {},
): ClipPlayer? {
    val context = LocalContext.current
    val setUp by rememberUpdatedState(configure)
    var player by remember { mutableStateOf<ClipPlayer?>(null) }

    DisposableEffect(url, active, start, headers, cacheKey) {
        if (!active) return@DisposableEffect onDispose { }
        val app = context.applicationContext
        val mp = MediaPlayer()
        var owned: Closeable? = null
        val configured = runCatching {
            when {
                url.startsWith("file:") -> {
                    val file = File(requireNotNull(url.toUri().path))
                    val fis = FileInputStream(file)
                    owned = fis
                    mp.setDataSource(fis.fd, start, (file.length() - start).coerceAtLeast(0L))
                }
                url.startsWith("content:") -> {
                    val pfd = requireNotNull(app.contentResolver.openFileDescriptor(url.toUri(), "r"))
                    owned = pfd
                    val stat = pfd.statSize
                    if (stat > start) {
                        mp.setDataSource(pfd.fileDescriptor, start, stat - start)
                    } else if (start == 0L) {
                        mp.setDataSource(pfd.fileDescriptor)
                    } else {
                        val pfdSource = object : MediaDataSource() {
                            override fun getSize(): Long = -1L
                            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                                if (position < 0L) return -1
                                if (size == 0) return 0
                                val n = Os.pread(pfd.fileDescriptor, buffer, offset, size, position + start)
                                return if (n <= 0) -1 else n
                            }
                            override fun close() = pfd.close()
                        }
                        owned = pfdSource
                        mp.setDataSource(pfdSource)
                    }
                }
                else -> {
                    val canCache = headers.isEmpty() || cacheKey != null
                    val disk = if (canCache) MotionCache.of(app) else null
                    val hashedKey = if (canCache) MotionCache.keyOf(cacheKey ?: url, start) else null
                    val snapshot = if (disk != null && hashedKey != null) disk.openSnapshot(hashedKey) else null
                    if (snapshot != null) {
                        val cachedFile = snapshot.data.toFile()
                        val fis = FileInputStream(cachedFile)
                        owned = Closeable {
                            runCatching { fis.close() }
                            runCatching { snapshot.close() }
                        }
                        mp.setDataSource(fis.fd, 0L, cachedFile.length())
                    } else {
                        val httpSource = ChunkedHttpMediaDataSource(
                            client = Http.client,
                            url = url,
                            headers = headers,
                            startOffset = start,
                            tempDir = File(app.cacheDir, MotionCache.ACTIVE_FOLDER),
                            cache = disk,
                            hashedCacheKey = hashedKey,
                        )
                        owned = httpSource
                        mp.setDataSource(httpSource)
                    }
                }
            }
        }.isSuccess

        if (!configured) {
            runCatching { mp.release() }
            runCatching { owned?.close() }
            return@DisposableEffect onDispose { }
        }

        val made = ClipPlayer(app, mp, owned).apply {
            setUp()
            prepareAsync()
        }
        player = made
        onDispose {
            player = null
            made.release()
        }
    }

    return player
}

/**
 * Where [player] draws, over whatever is under it: hidden until its first frame, and while [shown]
 * is false, fading in and out so neither cuts to the other.
 *
 * A surface view, not a texture: a texture turns an HDR clip into SDR on the way, dimmer than the
 * photo it plays over, while a surface view hands the frames to the display as they are.
 */
@Composable
fun MediaSurface(player: ClipPlayer?, modifier: Modifier = Modifier, shown: Boolean = true) {
    var firstFrameRendered by remember(player) { mutableStateOf(player?.firstFrameRendered == true) }
    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose {}
        firstFrameRendered = player.firstFrameRendered
        val listener = object : ClipPlayer.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val visible = shown && firstFrameRendered
    val alpha by animateFloatAsState(
        if (visible) 1f else 0f,
        if (visible) AppTheme.motionScheme.fastEffectsSpec() else AppTheme.motionScheme.defaultEffectsSpec(),
        label = "surface",
    )
    val context = LocalContext.current
    val surface = remember(context) { SurfaceView(context) }
    DisposableEffect(player, surface) {
        player?.setVideoSurfaceView(surface)
        onDispose { player?.clearVideoSurfaceView(surface) }
    }
    AndroidView({ surface }, modifier) { it.alpha = alpha }
}
