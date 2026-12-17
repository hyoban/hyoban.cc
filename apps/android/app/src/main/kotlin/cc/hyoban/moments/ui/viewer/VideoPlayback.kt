package cc.hyoban.moments.ui.viewer

import android.content.Context
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.Tooltip
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.Scrubber
import cc.hyoban.moments.ui.design.Spinner
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.format.formatClock
import cc.hyoban.moments.ui.theme.MediaOverlay
import cc.hyoban.moments.ui.theme.Space
import kotlinx.coroutines.isActive
import org.jetbrains.compose.resources.stringResource

// A video in the viewer, played as a phone's gallery plays it: its poster shows at once
// while the video loads behind it, then it plays over the poster, silent until asked
// for sound, with a ring while it waits for more. Videos are kept on disk with the live
// photos' clips; the sound, once turned on, stays on for the next. With its sound on it
// takes the audio from other apps, and stops when the headphones come out; silent, it
// leaves their music alone. The screen stays on while it plays; it pauses when the app
// is left, unless it goes on in a window of its own.

/** Whether videos play with their sound; on for the rest of the viewer's videos once turned on. */
private object VideoSound {
    var on by mutableStateOf(false)
}

/** The video's player while its page is shown, and whether it waits for more of itself. */
@Stable
class VideoState {
    var player by mutableStateOf<Player?>(null)
        internal set

    var waiting by mutableStateOf(true)
        internal set

    var playing by mutableStateOf(false)
        internal set

    /** The video's size in pixels once known, for the shape of its picture-in-picture window. */
    var size by mutableStateOf(IntSize.Zero)
        internal set
}

/**
 * The video at [url] over its poster while its page is [active]: it loads on arriving
 * at the page and plays when it can; leaving the page lets it go. With [headers] it is asked for
 * as a sign-in wants; without [window] it never goes on in a window of its own.
 */
@Composable
fun VideoPlayback(
    url: String,
    active: Boolean,
    state: VideoState,
    modifier: Modifier = Modifier,
    headers: Map<String, String> = emptyMap(),
    window: Boolean = true,
) {
    val context = LocalContext.current
    val player = rememberCachedPlayer(url, active, headers = headers) {
        volume = if (VideoSound.on) 1f else 0f
        setAudioAttributes(VIDEO_AUDIO, VideoSound.on)
        playWhenReady = true
    }

    DisposableEffect(player) {
        state.player = player
        state.waiting = true
        state.playing = player?.isPlaying == true
        // The system's play and pause, in the picture-in-picture window, come from its session.
        val session = player?.let { createPlatformMediaSession(context, it) }
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                state.waiting = playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_IDLE
                if (player != null && session != null) updatePlatformSession(session, player)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                state.playing = isPlaying
                if (player != null && session != null) updatePlatformSession(session, player)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0) state.size = IntSize(videoSize.width, videoSize.height)
            }

            // Only a video with its sound takes the audio from other apps.
            override fun onVolumeChanged(volume: Float) {
                player?.setAudioAttributes(VIDEO_AUDIO, volume > 0f)
            }
        }
        player?.addListener(listener)
        if (player != null && session != null) updatePlatformSession(session, player)
        onDispose {
            session?.isActive = false
            session?.release()
            player?.removeListener(listener)
            state.player = null
            state.playing = false
        }
    }

    // Left for another app, it pauses; in a window of its own the app is only paused, not stopped.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player?.pause() }
    if (window) PictureInPicture.Offer(state.playing, state.size.width, state.size.height)

    if (player != null) MediaSurface(player, if (state.playing) modifier.keepScreenOn() else modifier)
}

private fun createPlatformMediaSession(context: Context, player: Player): MediaSession =
    MediaSession(context, "video").apply {
        setCallback(
            object : MediaSession.Callback() {
                override fun onPlay() {
                    if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
                    player.play()
                }

                override fun onPause() {
                    player.pause()
                }

                override fun onSeekTo(pos: Long) {
                    player.seekTo(pos)
                }
            },
        )
        isActive = true
    }

private fun updatePlatformSession(session: MediaSession, player: Player) {
    val code = when {
        player.isPlaying -> PlaybackState.STATE_PLAYING
        player.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING
        player.playbackState == Player.STATE_ENDED -> PlaybackState.STATE_PAUSED
        else -> PlaybackState.STATE_PAUSED
    }
    val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
        PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SEEK_TO
    session.setPlaybackState(
        PlaybackState.Builder()
            .setActions(actions)
            .setState(code, player.currentPosition.coerceAtLeast(0L), if (player.isPlaying) 1f else 0f)
            .build(),
    )
}

/** A video's sound, as a film's. */
private val VIDEO_AUDIO = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

/** A loading indicator in the middle while the video waits for more of itself. */
@Composable
fun VideoWaiting(state: VideoState, modifier: Modifier = Modifier) {
    val motion = AppTheme.motionScheme
    AnimatedVisibility(state.waiting && state.player != null, modifier = modifier, enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.defaultEffectsSpec())) {
        Box(Modifier.size(56.dp).background(MediaOverlay.control, CircleShape), contentAlignment = Alignment.Center) {
            Spinner(Modifier.size(44.dp), color = MediaOverlay.content)
        }
    }
}

/** Play or pause, where it is in the video, and its sound, a row of the viewer's bar along the bottom. */
@Composable
fun VideoControls(state: VideoState, modifier: Modifier = Modifier) {
    val player = state.player
    var showPlay by remember(player) { mutableStateOf(player?.let { !it.playWhenReady || it.playbackState == Player.STATE_ENDED } ?: true) }
    var playEnabled by remember(player) { mutableStateOf(player != null) }
    var showMuted by remember(player) { mutableStateOf((player?.volume ?: 0f) == 0f) }
    var durationMs by remember(player) { mutableLongStateOf((player?.duration ?: 0L).coerceAtLeast(0L)) }
    var clockPositionMs by remember(player) { mutableLongStateOf((player?.currentPosition ?: 0L).coerceAtLeast(0L)) }
    var barProgress by remember(player) { mutableFloatStateOf(0f) }
    var barTicks by remember { mutableIntStateOf(1) }

    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose {}
        fun sync() {
            showPlay = !player.playWhenReady || player.playbackState == Player.STATE_ENDED
            playEnabled = player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)
            showMuted = player.volume == 0f
            val dur = player.duration
            if (dur > 0L && dur != C.TIME_UNSET) durationMs = dur
            val pos = player.currentPosition.coerceAtLeast(0L)
            clockPositionMs = pos
            barProgress = if (durationMs > 0L) (pos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
        }
        sync()
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) = sync()
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    // The bar moves a pixel at a time, as often as the video covers one, while the clock updates every quarter-second.
    LaunchedEffect(player, showPlay, barTicks) {
        if (player == null || showPlay) return@LaunchedEffect
        var lastClockUpdate = 0L
        var lastBucket = -1
        while (isActive) {
            val now = withFrameMillis { it }
            val dur = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: durationMs
            if (dur > 0L) durationMs = dur
            val pos = player.currentPosition.coerceAtLeast(0L)
            if (now - lastClockUpdate >= 250L) {
                clockPositionMs = pos
                lastClockUpdate = now
            }
            if (dur > 0L) {
                val progress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val bucket = (progress * barTicks.coerceAtLeast(1)).toInt()
                if (bucket != lastBucket) {
                    lastBucket = bucket
                    barProgress = progress
                }
            }
        }
    }

    // Sound turned on for one video stays on for the next.
    LaunchedEffect(player, showMuted) { if (player != null) VideoSound.on = !showMuted }
    // The bar follows a drag on its own rather than the video, until let go.
    var dragging by remember { mutableStateOf(false) }
    var dragged by remember { mutableFloatStateOf(0f) }
    val duration = durationMs.coerceAtLeast(1L)
    val ended = showPlay && durationMs > 0 && clockPositionMs >= durationMs - 100

    val motion = AppTheme.motionScheme
    AnimatedVisibility(player != null, modifier = modifier, enter = fadeIn(motion.fastEffectsSpec()), exit = fadeOut(motion.fastEffectsSpec())) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Tooltip(stringResource(if (showPlay) Res.string.action_play else Res.string.action_pause)) {
                IconButton(
                    onClick = {
                        val p = player ?: return@IconButton
                        if (showPlay) {
                            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
                            p.play()
                        } else {
                            p.pause()
                        }
                    },
                    enabled = playEnabled,
                ) {
                    Icon(
                        when {
                            ended -> AppIcons.Replay
                            showPlay -> AppIcons.Play
                            else -> AppIcons.Pause
                        },
                        contentDescription = stringResource(if (showPlay) Res.string.action_play else Res.string.action_pause),
                        // Faded while the player can't take it yet, as a disabled button is.
                        tint = if (playEnabled) MediaOverlay.content else MediaOverlay.contentDisabled,
                    )
                }
            }
            Text(
                formatClock(if (dragging) (dragged * duration).toLong() else clockPositionMs),
                style = AppTheme.typography.caption,
                color = MediaOverlay.content,
            )
            Scrubber(
                value = if (dragging) dragged else barProgress.coerceIn(0f, 1f),
                onValueChange = {
                    dragging = true
                    dragged = it
                },
                onValueChangeFinished = {
                    val target = (dragged * duration).toLong()
                    player?.seekTo(target)
                    clockPositionMs = target
                    barProgress = dragged.coerceIn(0f, 1f)
                    dragging = false
                },
                color = MediaOverlay.content,
                trackColor = MediaOverlay.contentDisabled,
                modifier = Modifier.weight(1f).onSizeChanged { if (it.width > 0) barTicks = it.width },
            )
            Text(formatClock(durationMs.coerceAtLeast(0L)), style = AppTheme.typography.caption, color = MediaOverlay.contentVariant)
            Tooltip(stringResource(if (showMuted) Res.string.action_unmute else Res.string.action_mute)) {
                IconButton(
                    onClick = {
                        val p = player ?: return@IconButton
                        p.volume = if (p.volume == 0f) 1f else 0f
                    },
                    enabled = player != null,
                ) {
                    Icon(
                        if (showMuted) AppIcons.VolumeOff else AppIcons.Volume,
                        contentDescription = stringResource(if (showMuted) Res.string.action_unmute else Res.string.action_mute),
                        tint = if (player != null) MediaOverlay.content else MediaOverlay.contentDisabled,
                    )
                }
            }
        }
    }
}
