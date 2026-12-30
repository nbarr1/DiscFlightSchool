package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.LoadingState
import com.discflightschool.app.ui.components.VideoWithControls
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.app.video.PlaybackErrorOverlay
import com.discflightschool.app.video.VideoSurface
import com.discflightschool.app.video.rememberPlaybackState
import com.discflightschool.app.video.rememberVideoPlayer
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Picks the part of a clip worth analysing.
 *
 * A phone recording is mostly walk-up and celebration; the throw itself is
 * about a second. Analysing the whole file costs one inference per frame for
 * footage with no throw in it, so the range is chosen first and every frame
 * index downstream is relative to its start.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoTrimScreen(
    videoPath: String,
    title: String = "Trim video",
    confirmLabel: String = "Analyze selected range",
    confirmIcon: ImageVector = Icons.Default.Flag,
    initialStartMs: Long? = null,
    initialEndMs: Long? = null,
    /** What comes after the trim, under the slider; given the frame count. */
    nextStepHint: (frameCount: Int) -> String = {
        "$it frames · phases will auto-detect after analysis"
    },
    onBack: () -> Unit,
    onConfirm: (startMs: Long, endMs: Long, frameCount: Int) -> Unit,
) {
    val container = LocalAppContainer.current
    val player = rememberVideoPlayer(videoPath)
    val playback = rememberPlaybackState(player)

    var durationMs by remember { mutableFloatStateOf(0f) }
    var range by remember { mutableStateOf(0f..0f) }
    var previewEndMs by remember { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(videoPath, initialStartMs, initialEndMs) {
        val duration = container.frameExtractor.durationMs(videoPath)
        if (duration == null || duration <= 0) {
            error = "Could not read this video. Check that it is a supported format."
            return@LaunchedEffect
        }
        durationMs = duration.toFloat()
        if (initialStartMs != null && initialEndMs != null && initialEndMs > initialStartMs) {
            val s = initialStartMs.coerceIn(0L, duration).toFloat()
            val e = initialEndMs.coerceIn(s.toLong(), duration).toFloat()
            range = clampTrimRange(0f..durationMs, s..e, durationMs)
            player.seekTo(range.start.toLong())
        } else {
            // Default to the first six seconds, or the whole clip when it is shorter.
            range = 0f..minOf(duration.toFloat(), DEFAULT_RANGE_MS)
        }
    }

    // Preview plays only the selection, then stops at its end.
    LaunchedEffect(playback.positionMs, playback.isPlaying, previewEndMs) {
        val end = previewEndMs ?: return@LaunchedEffect
        if (playback.isPlaying && playback.positionMs >= end) {
            player.pause()
            previewEndMs = null
        }
    }

    Scaffold(topBar = { AppTopBar(title = title, onBack = onBack) }) { padding ->
        val message = error
        if (message != null) {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(message, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Button(onClick = onBack) { Text("Go back") }
            }
            return@Scaffold
        }

        if (durationMs <= 0f) {
            LoadingState("Loading video...", Modifier.padding(padding))
            return@Scaffold
        }

        val startMs = range.start.toLong()
        val endMs = range.endInclusive.toLong().coerceAtMost(startMs + MAX_RANGE_MS)
        val frameCount = frameCountFor(startMs, endMs)
        // A zero-length range is reachable by dragging the thumbs together, and
        // nothing downstream can analyse or track it.
        val tooShort = endMs - startMs < MIN_RANGE_MS
        val atMaxCap = durationMs > MAX_RANGE_MS && (endMs - startMs) >= MAX_RANGE_MS

        fun nudgeStart(deltaMs: Long) {
            val nextStart = (range.start + deltaMs).coerceIn(0f, range.endInclusive)
            range = clampTrimRange(range, nextStart..range.endInclusive, durationMs)
            player.seekTo(range.start.toLong())
        }

        fun nudgeEnd(deltaMs: Long) {
            val nextEnd = (range.endInclusive + deltaMs).coerceIn(range.start, durationMs)
            range = clampTrimRange(range, range.start..nextEnd, durationMs)
            player.seekTo(range.endInclusive.toLong())
        }

        VideoWithControls(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            video = { videoModifier ->
                Box(
                    modifier = videoModifier.background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    VideoSurface(player, Modifier.fillMaxSize())
                    playback.errorMessage?.let { PlaybackErrorOverlay(it) }
                }
            },
            controls = {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(
                        "Select the analysis range",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { player.seekTo(startMs) },
                            colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Good),
                        ) {
                            Text("Start ${seconds(startMs)}", fontWeight = FontWeight.Bold)
                        }
                        Text(
                            seconds(endMs - startMs),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics {
                                contentDescription = "Selection length ${seconds(endMs - startMs)}"
                            },
                        )
                        TextButton(
                            onClick = { player.seekTo(endMs) },
                            colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Bad),
                        ) {
                            Text("End ${seconds(endMs)}", fontWeight = FontWeight.Bold)
                        }
                    }

                    val rangeSliderState = remember(durationMs) {
                        RangeSliderState(range.start, range.endInclusive, 0, 0f..durationMs)
                    }
                    LaunchedEffect(range, rangeSliderState) {
                        if (rangeSliderState.startValue != range.start) {
                            rangeSliderState.startValue = range.start
                        }
                        if (rangeSliderState.endValue != range.endInclusive) {
                            rangeSliderState.endValue = range.endInclusive
                        }
                    }

                    RangeSlider(
                        state = rangeSliderState,
                        onValueChange = { candidate ->
                            val clamped = clampTrimRange(range, candidate, durationMs)
                            range = clamped
                            rangeSliderState.startValue = clamped.start
                            rangeSliderState.endValue = clamped.endInclusive
                        },
                        onValueChangeFinished = { player.seekTo(range.start.toLong()) },
                        modifier = Modifier.semantics {
                            contentDescription = "Trim range from ${seconds(startMs)} to " +
                                "${seconds(endMs)}, length ${seconds(endMs - startMs)}"
                        },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row {
                            TextButton(
                                onClick = { nudgeStart(-NUDGE_STEP_MS) },
                                modifier = Modifier.semantics {
                                    contentDescription = "Move start back 0.5 seconds"
                                },
                            ) {
                                Text("-0.5s")
                            }
                            TextButton(
                                onClick = { nudgeStart(NUDGE_STEP_MS) },
                                modifier = Modifier.semantics {
                                    contentDescription = "Move start forward 0.5 seconds"
                                },
                            ) {
                                Text("+0.5s")
                            }
                        }
                        Row {
                            TextButton(
                                onClick = { nudgeEnd(-NUDGE_STEP_MS) },
                                modifier = Modifier.semantics {
                                    contentDescription = "Move end back 0.5 seconds"
                                },
                            ) {
                                Text("-0.5s")
                            }
                            TextButton(
                                onClick = { nudgeEnd(NUDGE_STEP_MS) },
                                modifier = Modifier.semantics {
                                    contentDescription = "Move end forward 0.5 seconds"
                                },
                            ) {
                                Text("+0.5s")
                            }
                        }
                    }

                    Text(
                        when {
                            tooShort -> "Drag the handles apart to select at least half a second."
                            atMaxCap -> "${nextStepHint(frameCount)} (15s max)"
                            else -> nextStepHint(frameCount)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (tooShort) AppColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )

                    Spacer(Modifier.height(16.dp))

                    Row(Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                player.seekTo(startMs)
                                previewEndMs = endMs
                                player.play()
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Preview")
                        }
                        Spacer(Modifier.width(12.dp))
                        Button(
                            onClick = { onConfirm(startMs, endMs, frameCount) },
                            enabled = !tooShort,
                            modifier = Modifier.weight(2f),
                        ) {
                            Icon(confirmIcon, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(confirmLabel)
                        }
                    }
                }
            },
        )
    }
}

private fun seconds(millis: Long) = "${Formatting.decimal(millis / 1000.0)}s"

/** One frame every [FrameExtractor.POSE_INTERVAL_MS], capped at 300. */
internal fun frameCountFor(startMs: Long, endMs: Long): Int =
    ceil((endMs - startMs).toDouble() / FrameExtractor.POSE_INTERVAL_MS)
        .toInt()
        .coerceIn(1, 300)

/**
 * Clamp a trim selection into `0f..durationMs` while enforcing at most
 * [maxSpanMs] (15 seconds / 300 pose frames) by sliding the opposite handle
 * when the user drags either thumb past the cap.
 */
internal fun clampTrimRange(
    previous: ClosedFloatingPointRange<Float>,
    candidate: ClosedFloatingPointRange<Float>,
    durationMs: Float,
    maxSpanMs: Float = MAX_RANGE_MS.toFloat(),
): ClosedFloatingPointRange<Float> {
    val safeDuration = durationMs.coerceAtLeast(0f)
    var start = candidate.start.coerceIn(0f, safeDuration)
    var end = candidate.endInclusive.coerceIn(start, safeDuration)
    if (end - start <= maxSpanMs) return start..end

    val startMovedMore = abs(start - previous.start) > abs(end - previous.endInclusive)
    if (startMovedMore) {
        end = (start + maxSpanMs).coerceAtMost(safeDuration)
    } else {
        start = (end - maxSpanMs).coerceAtLeast(0f)
    }
    return start..end
}

private const val DEFAULT_RANGE_MS = 6000f

private const val MIN_RANGE_MS = 500L

/** Maximum trim selection supported by the 300-frame pose cap (`300 * 50ms`). */
internal const val MAX_RANGE_MS = 15_000L

internal const val NUDGE_STEP_MS = 500L
