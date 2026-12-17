package cc.hyoban.moments.ui.viewer

import android.content.Context
import android.view.SurfaceView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import cc.hyoban.moments.ui.design.AppTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import cc.hyoban.moments.data.Http
import java.io.File

// What the viewer's live photos and videos share: a disk cache, so a clip or a video seen
// before starts at once; a player made for a page while it's the one shown and let go
// after; and a surface that stays out of sight until the player has a frame to show.

/** The clips and videos on disk, 300 MB of them; the least lately seen go first. */
@OptIn(UnstableApi::class)
internal object MotionCache {
    @Volatile private var cache: SimpleCache? = null

    /** Empties it: through the open cache, which can't have its files taken from under it, else its folder. */
    fun clear(context: Context) {
        val open = cache
        if (open != null) open.keys.toList().forEach { runCatching { open.removeResource(it) } }
        else File(context.applicationContext.cacheDir, FOLDER).deleteRecursively()
    }

    fun of(context: Context): SimpleCache = cache ?: synchronized(this) {
        cache ?: SimpleCache(
            File(context.applicationContext.cacheDir, FOLDER),
            LeastRecentlyUsedCacheEvictor(300L * 1024 * 1024),
            StandaloneDatabaseProvider(context.applicationContext),
        ).also { cache = it }
    }

    const val FOLDER = "motion"
}

/**
 * Every video and live photo clip the site publishes is an MP4, so the players read only
 * that and decode only its picture and sound: the readers for other containers and the
 * subtitle and metadata decoders stay out of the APK.
 */
@OptIn(UnstableApi::class)
private fun mp4Only() = ExtractorsFactory { arrayOf(Mp4Extractor(SubtitleParser.Factory.UNSUPPORTED)) }

@OptIn(UnstableApi::class)
private fun mp4Renderers(context: Context) = RenderersFactory { handler, video, audio, _, _ ->
    arrayOf(
        MediaCodecVideoRenderer(context, MediaCodecSelector.DEFAULT, 5_000, handler, video, 50),
        MediaCodecAudioRenderer(context, MediaCodecSelector.DEFAULT, handler, audio),
    )
}

/** [upstream] read from [start] on: a motion photo's clip, which sits after its still in the one file. */
@OptIn(UnstableApi::class)
private class OffsetDataSource(private val upstream: DataSource, private val start: Long) : DataSource by upstream {
    override fun open(dataSpec: DataSpec): Long = upstream.open(dataSpec.buildUpon().setPosition(dataSpec.position + start).build())
}

/**
 * A player of [url] through the disk cache, or of its file on the phone, while [active], set up by [configure] and
 * prepared, or null while not; it is released when the page goes or stops being shown. A file or a
 * gallery's item is read from [start] on; a url asked with [headers], a sign-in's, is kept on disk only
 * by a [cacheKey] of its own, the address changing with each sign-in.
 */
@OptIn(UnstableApi::class)
@Composable
fun rememberCachedPlayer(
    url: String,
    active: Boolean,
    start: Long = 0,
    headers: Map<String, String> = emptyMap(),
    cacheKey: String? = null,
    configure: ExoPlayer.() -> Unit = {},
): ExoPlayer? {
    val context = LocalContext.current
    val setUp by rememberUpdatedState(configure)
    var player by remember { mutableStateOf<ExoPlayer?>(null) }

    DisposableEffect(url, active, start, headers, cacheKey) {
        if (!active) return@DisposableEffect onDispose { }
        // A clip still only on the phone, a live photo not yet published, is read from its file,
        // and a gallery's video or motion photo from the media store.
        val local: DataSource.Factory? = when {
            url.startsWith("file:") -> FileDataSource.Factory()
            url.startsWith("content:") -> DataSource.Factory { ContentDataSource(context.applicationContext) }
            else -> null
        }
        val http = OkHttpDataSource.Factory(Http.client).apply { if (headers.isNotEmpty()) setDefaultRequestProperties(headers) }
        val read: DataSource.Factory = when {
            local != null -> local
            headers.isNotEmpty() && cacheKey == null -> http
            else -> CacheDataSource.Factory()
                .setCache(MotionCache.of(context))
                .setUpstreamDataSourceFactory(http)
        }
        // A motion photo's clip, [start] bytes into the file it shares with its still: on the phone, or the NAS's read by range.
        val source: DataSource.Factory = if (start > 0) DataSource.Factory { OffsetDataSource(read.createDataSource(), start) } else read
        val made = ExoPlayer.Builder(context, mp4Renderers(context), ProgressiveMediaSource.Factory(source, mp4Only()))
            // Headphones pulled out stop it, rather than letting it go on aloud.
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                setMediaItem(MediaItem.Builder().setUri(url).setCustomCacheKey(cacheKey).build())
                setUp()
                prepare()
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
 * Where [player] draws, over whatever is under it: hidden until its first frame, and
 * while [shown] is false, fading in and out so neither cuts to the other.
 *
 * A surface view, not a texture: a texture turns an HDR clip into SDR on the way, dimmer than
 * the photo it plays over, while a surface view hands the frames to the display as they are.
 * It fades by its own alpha, which the hole it cuts in the window takes too, so at none the still
 * shows; it stays visible all the same, as a hidden one has no surface and never gets a first frame.
 */
@Composable
fun MediaSurface(player: Player?, modifier: Modifier = Modifier, shown: Boolean = true) {
    var firstFrameRendered by remember(player) { mutableStateOf(false) }
    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    val visible = shown && firstFrameRendered
    val alpha by animateFloatAsState(if (visible) 1f else 0f, if (visible) AppTheme.motionScheme.fastEffectsSpec() else AppTheme.motionScheme.defaultEffectsSpec(), label = "surface")
    val context = LocalContext.current
    val surface = remember(context) { SurfaceView(context) }
    DisposableEffect(player, surface) {
        player?.setVideoSurfaceView(surface)
        onDispose { player?.clearVideoSurfaceView(surface) }
    }
    AndroidView({ surface }, modifier) { it.alpha = alpha }
}
