package com.discflightschool.app.video

import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.io.File
import kotlinx.coroutines.delay

/**
 * An [ExoPlayer] bound to the composition, paused on [Lifecycle.Event.ON_STOP],
 * and released when it leaves.
 *
 * Frame-accurate seeking is on: every screen that uses this scrubs to a
 * specific frame, and the default nearest-keyframe seek would show an image
 * from up to a second away from the position the overlay is drawn for.
 */
@OptIn(UnstableApi::class)
@Composable
fun rememberVideoPlayer(videoPath: String, playWhenReady: Boolean = false): ExoPlayer {
    val context = LocalContext.current
    val player = remember(videoPath) {
        ExoPlayer.Builder(context)
            .setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(File(videoPath).toURI().toString()))
                prepare()
                this.playWhenReady = playWhenReady
            }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(player, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    return player
}

/** The player's live position, duration, play state, and playback error. */
data class PlaybackState(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val isPlaying: Boolean = false,
    val isReady: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Observes [player] via [Player.Listener] and polls position only while playing.
 *
 * ExoPlayer has no continuous position callback while playing, so a play-only
 * loop samples position for smooth scrubbing without waking the main thread
 * while paused; paused seeks update immediately via [Player.Listener.onPositionDiscontinuity].
 */
@Composable
fun rememberPlaybackState(player: ExoPlayer, pollMs: Long = 33): PlaybackState {
    var knownDuration by remember(player) {
        mutableLongStateOf(player.duration.coerceAtLeast(0L))
    }
    var errorMessage by remember(player) {
        mutableStateOf(if (player.playerError != null) PLAYBACK_ERROR_MESSAGE else null)
    }
    var state by remember(player) {
        mutableStateOf(snapshotPlaybackState(player, knownDuration, errorMessage))
    }

    DisposableEffect(player) {
        fun refresh() {
            val duration = player.duration.takeIf { it > 0 } ?: knownDuration
            if (duration > 0) knownDuration = duration
            state = snapshotPlaybackState(player, knownDuration, errorMessage)
        }

        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    errorMessage = null
                    val duration = player.duration.coerceAtLeast(0L)
                    if (duration > 0) knownDuration = duration
                }
                refresh()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                refresh()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                refresh()
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Video playback failed", error)
                errorMessage = PLAYBACK_ERROR_MESSAGE
                refresh()
            }
        }
        player.addListener(listener)
        refresh()
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, state.isPlaying) {
        while (state.isPlaying) {
            delay(pollMs)
            val duration = player.duration.takeIf { it > 0 } ?: knownDuration
            if (duration > 0) knownDuration = duration
            state = snapshotPlaybackState(player, knownDuration, errorMessage)
        }
    }

    return state
}

private fun snapshotPlaybackState(
    player: ExoPlayer,
    knownDuration: Long,
    errorMessage: String?,
): PlaybackState {
    val duration = player.duration.takeIf { it > 0 } ?: knownDuration
    return PlaybackState(
        positionMs = player.currentPosition.coerceAtLeast(0L),
        durationMs = duration.coerceAtLeast(0L),
        isPlaying = player.isPlaying,
        isReady = player.playbackState == Player.STATE_READY,
        errorMessage = errorMessage,
    )
}

/**
 * The clip's display aspect ratio, or null until the first frame is decoded.
 *
 * Read from the player rather than from the file's stored dimensions so that
 * the pixel aspect ratio of anamorphic footage is included — the same number
 * [PlayerView] fits the image with.
 */
@Composable
fun rememberVideoAspectRatio(player: ExoPlayer): Float? {
    var ratio by remember(player) {
        val current = player.videoSize
        mutableFloatStateOf(
            videoSizeAspectRatio(
                width = current.width,
                height = current.height,
                pixelWidthHeightRatio = current.pixelWidthHeightRatio,
            ) ?: 0f,
        )
    }

    DisposableEffect(player) {
        fun updateFrom(videoSize: VideoSize) {
            ratio = videoSizeAspectRatio(
                width = videoSize.width,
                height = videoSize.height,
                pixelWidthHeightRatio = videoSize.pixelWidthHeightRatio,
            ) ?: 0f
        }

        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                updateFrom(videoSize)
            }
        }
        player.addListener(listener)
        updateFrom(player.videoSize)
        onDispose { player.removeListener(listener) }
    }

    return ratio.takeIf { it > 0f }
}

/** Pure aspect-ratio computation from [VideoSize] fields, returning null when unknown. */
internal fun videoSizeAspectRatio(
    width: Int,
    height: Int,
    pixelWidthHeightRatio: Float,
): Float? {
    if (width <= 0 || height <= 0 || !pixelWidthHeightRatio.isFinite() || pixelWidthHeightRatio <= 0f) {
        return null
    }
    val scaledWidth = width * pixelWidthHeightRatio
    val scaledHeight = height.toFloat()
    return if (scaledWidth.isFinite() && scaledWidth > 0f && scaledHeight > 0f) {
        scaledWidth / scaledHeight
    } else {
        null
    }
}

@Composable
private fun rememberPlayerError(player: ExoPlayer): String? {
    var errorMessage by remember(player) {
        mutableStateOf(if (player.playerError != null) PLAYBACK_ERROR_MESSAGE else null)
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    errorMessage = null
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w(TAG, "Video playback failed", error)
                errorMessage = PLAYBACK_ERROR_MESSAGE
            }
        }
        player.addListener(listener)
        if (player.playerError != null) {
            errorMessage = PLAYBACK_ERROR_MESSAGE
        }
        onDispose { player.removeListener(listener) }
    }
    return errorMessage
}

/**
 * The video, letterboxed inside [modifier], with [content] drawn over exactly
 * the image and nothing else.
 *
 * Overlays and taps have to share the video's coordinate space: a skeleton is
 * stored in normalized 0-1 image coordinates, and a tap is read back the same
 * way. Drawing them over the full parent instead would stretch
 * every position into the letterbox bars whenever the clip's aspect ratio
 * differs from the space on screen, and would map taps to the wrong pixel.
 */
@Composable
fun VideoStage(
    player: ExoPlayer,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val aspectRatio = rememberVideoAspectRatio(player)
    val observedError = rememberPlayerError(player)
    val displayError = errorMessage ?: observedError

    Box(
        modifier = modifier.background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            // Before the first frame the ratio is unknown; filling the parent
            // keeps the surface attached so decoding can start.
            modifier = if (aspectRatio != null) {
                Modifier.aspectRatio(aspectRatio)
            } else {
                Modifier.fillMaxSize()
            },
        ) {
            VideoSurface(player, Modifier.fillMaxSize())
            content()
        }

        if (displayError != null) {
            PlaybackErrorOverlay(displayError)
        }
    }
}

/** Accessible overlay shown over a video surface when ExoPlayer reports a playback error. */
@Composable
fun PlaybackErrorOverlay(
    message: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.8f))
            .padding(24.dp)
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Default.ErrorOutline,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(36.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = message,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}

/** The video surface itself, with no built-in controls. */
@OptIn(UnstableApi::class)
@Composable
fun VideoSurface(player: ExoPlayer, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            PlayerView(context).apply {
                this.player = player
                useController = false
                // FIT, never FILL: filling would stretch a clip whose aspect
                // ratio differs from the space it is given. Overlays keep the
                // video's coordinates by living inside [VideoStage], which
                // sizes the surface to the image instead.
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
        },
        update = { view -> view.player = player },
    )
}

private const val TAG = "VideoPlayback"
internal const val PLAYBACK_ERROR_MESSAGE =
    "This video could not be played. Try a different clip."
