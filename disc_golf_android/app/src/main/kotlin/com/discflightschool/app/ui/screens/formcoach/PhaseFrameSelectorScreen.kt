package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SportsHandball
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.VideoWithControls
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.app.video.PlaybackErrorOverlay
import com.discflightschool.app.video.VideoSurface
import com.discflightschool.app.video.rememberPlaybackState
import com.discflightschool.app.video.rememberVideoPlayer
import com.discflightschool.core.baseline.ProBaselineDatabase

/**
 * Marks which frame each throw phase happens on, before analysis runs.
 *
 * Scoring against pro data snaps every frame to its nearest phase. Without
 * these marks the phases are assumed to fall at fixed fractions of the clip,
 * which is close enough to look reasonable and wrong enough to compare a
 * reach-back against a release.
 */
@Composable
fun PhaseFrameSelectorScreen(onBack: () -> Unit, onAnalyze: () -> Unit) {
    val container = LocalAppContainer.current
    val workbench = container.workbench
    val videoPath = workbench.formVideoPath

    if (videoPath == null) {
        Scaffold(topBar = { AppTopBar(title = "Select phase frames", onBack = onBack) }) { padding ->
            EmptyState(
                icon = Icons.Default.Flag,
                title = "No video selected",
                message = "Pick or record a form video before marking throw phases.",
                modifier = Modifier.padding(padding),
            ) {
                Button(onClick = onBack) { Text("Go back") }
            }
        }
        return
    }

    val startMs = workbench.analysisStartMs
    val endMs = workbench.analysisEndMs
    val phases = ProBaselineDatabase.markedPhaseNames(workbench.throwType)

    val player = rememberVideoPlayer(videoPath)
    val playback = rememberPlaybackState(player)
    val marks = remember(videoPath, startMs, endMs) {
        mutableStateMapOf<String, Long>().apply {
            workbench.phaseFrameIndices.forEach { (phase, frameIdx) ->
                if (phase in phases) {
                    val ts = (startMs + frameIdx * com.discflightschool.app.video.FrameExtractor.POSE_INTERVAL_MS)
                        .coerceIn(startMs, endMs.coerceAtLeast(startMs))
                    put(phase, ts)
                }
            }
        }
    }

    LaunchedEffect(videoPath) { player.seekTo(startMs) }

    // Playback stops at the end of the trimmed range: everything outside it is
    // walk-up and celebration, and scrubbing past it only loses the throw.
    LaunchedEffect(playback.positionMs, playback.isPlaying) {
        if (playback.isPlaying && playback.positionMs >= endMs) {
            player.pause()
            player.seekTo(endMs)
        }
    }

    fun step(deltaMs: Long) {
        player.pause()
        val current = player.currentPosition.coerceIn(startMs, endMs)
        player.seekTo((current + deltaMs).coerceIn(startMs, endMs))
    }

    fun persistMarks() {
        val lastFrame = (workbench.analysisFrameCount - 1).coerceAtLeast(0)
        workbench.phaseFrameIndices = marks.mapValues { (_, timestampMs) ->
            frameIndexFor(timestampMs, startMs).coerceIn(0, lastFrame)
        }
    }

    val allMarked = marks.isNotEmpty()

    fun analyze() {
        // A phase marked on the last frame converts to an index one past the
        // end, because extraction treats the trim end as exclusive. Out of
        // range, it would be dropped by phase comparison, so clamp into the
        // frames that actually exist.
        persistMarks()
        onAnalyze()
    }

    Scaffold(
        topBar = {
            AppTopBar(title = "Adjust phase frames", onBack = onBack) {
                val existingAnalysis = workbench.analysis
                if (existingAnalysis != null && !existingAnalysis.isFailed && existingAnalysis.frames.isNotEmpty()) {
                    androidx.compose.material3.TextButton(
                        onClick = {
                            val detected = com.discflightschool.core.posture.AutoPhaseDetector.detectPhases(
                                frames = existingAnalysis.frames,
                                throwType = workbench.throwType,
                                isLeftHanded = workbench.isLeftHanded,
                            )
                            marks.clear()
                            detected.phaseFrameIndices.forEach { (phase, idx) ->
                                if (phase in phases) {
                                    val ts = (startMs + idx * com.discflightschool.app.video.FrameExtractor.POSE_INTERVAL_MS)
                                        .coerceIn(startMs, endMs.coerceAtLeast(startMs))
                                    marks[phase] = ts
                                }
                            }
                            persistMarks()
                        },
                    ) {
                        Text("Auto-detect")
                    }
                }
            }
        },
    ) { padding ->
        // On a short, wide window (a phone in landscape) the controls move to a
        // scrolling side column. Stacked under the video, they would leave the
        // video and the phase cards a few dozen dp between them.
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
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.85f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { step(-COARSE_SKIP_MS) }) {
                        Icon(
                            Icons.Default.FastRewind,
                            contentDescription = "Back half a second",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { step(-FRAME_STEP_MS) }) {
                        Icon(
                            Icons.Default.SkipPrevious,
                            contentDescription = "Back one frame",
                            tint = Color.White,
                        )
                    }
                    IconButton(
                        onClick = {
                            if (playback.isPlaying) {
                                player.pause()
                            } else {
                                if (player.currentPosition >= endMs) {
                                    player.seekTo(startMs)
                                }
                                player.play()
                            }
                        },
                    ) {
                        Icon(
                            if (playback.isPlaying) {
                                Icons.Default.PauseCircle
                            } else {
                                Icons.Default.PlayCircle
                            },
                            contentDescription = if (playback.isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    IconButton(onClick = { step(FRAME_STEP_MS) }) {
                        Icon(
                            Icons.Default.SkipNext,
                            contentDescription = "Forward one frame",
                            tint = Color.White,
                        )
                    }
                    IconButton(onClick = { step(COARSE_SKIP_MS) }) {
                        Icon(
                            Icons.Default.FastForward,
                            contentDescription = "Forward half a second",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        seconds(playback.positionMs.coerceIn(startMs, endMs)),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }

                val span = (endMs - startMs).coerceAtLeast(1)
                val sliderValue = (playback.positionMs - startMs).coerceIn(0, span).toFloat()
                val sliderState = remember(span) { SliderState(sliderValue, 0, 0f..span.toFloat()) }
                LaunchedEffect(sliderValue, sliderState) {
                    if (sliderState.value != sliderValue) {
                        sliderState.value = sliderValue
                    }
                }
                Slider(
                    state = sliderState,
                    onValueChange = { value ->
                        sliderState.value = value
                        player.seekTo(startMs + value.toLong())
                    },
                )
            }

            Text(
                "Step frame by frame, then tap a phase card to mark it.",
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            // A plain grid rather than a lazy one: there are four or five
            // phases, and the side column scrolls, which a lazy grid can't sit in.
            Column(
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                phases.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { phase ->
                            Box(Modifier.weight(1f)) {
                                PhaseCard(
                                    phase = phase,
                                    markedAtMs = marks[phase],
                                    onMark = {
                                        marks[phase] = player.currentPosition.coerceIn(startMs, endMs)
                                        persistMarks()
                                    },
                                )
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            // The screen's one forward action sits under the thumb, and says how
            // far there is to go, instead of a disabled word in the app bar.
            Button(
                onClick = { analyze() },
                enabled = allMarked,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(if (allMarked) "Save phase frames" else "Tap any phase card to mark it")
            }
        }
    }
}

@Composable
private fun PhaseCard(phase: String, markedAtMs: Long?, onMark: () -> Unit) {
    val isSet = markedAtMs != null
    val accent = if (isSet) AppColors.Good else AppColors.Muted

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (isSet) AppColors.Good.copy(alpha = 0.16f) else AppColors.Surface,
            )
            .border(
                width = if (isSet) 1.5.dp else 1.dp,
                color = accent,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(
                onClickLabel = if (isSet) "Mark again at this frame" else "Mark at this frame",
                role = Role.Button,
                onClick = onMark,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            phaseIcon(phase),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                Formatting.phaseLabel(phase),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                color = if (isSet) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (markedAtMs != null) "Marked at ${seconds(markedAtMs)}" else phaseHint(phase),
                style = MaterialTheme.typography.labelSmall,
                color = accent,
            )
        }
        if (isSet) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = AppColors.Good,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Beginner-friendly cue describing what each phase looks like on video. */
private fun phaseHint(phase: String): String = when (phase) {
    "reach_back" -> "Disc reaches farthest back away from target"
    "wind_up" -> "Disc coiled back before forward forehand snap"
    ProBaselineDatabase.PLANT -> "First frame the front foot touches the ground"
    "power_pocket" -> "Disc tucked at chest with ~90° elbow"
    "release" -> "Frame the disc leaves your hand"
    "follow_through" -> "Arm swings across after release"
    else -> "Tap to mark this frame"
}

internal fun phaseIcon(phase: String): ImageVector = when (phase) {
    "reach_back" -> Icons.AutoMirrored.Filled.ArrowBack
    "power_pocket" -> Icons.Default.SportsHandball
    "release" -> Icons.Default.RocketLaunch
    "follow_through" -> Icons.AutoMirrored.Filled.Redo
    "wind_up" -> Icons.AutoMirrored.Filled.RotateRight
    ProBaselineDatabase.PLANT -> Icons.AutoMirrored.Filled.DirectionsWalk
    else -> Icons.Default.Flag
}

/**
 * The analysis frame a timestamp falls on.
 *
 * Analysis samples one frame every [com.discflightschool.app.video.FrameExtractor.POSE_INTERVAL_MS]
 * from the trim start, so this is the index into that sampled sequence — not a
 * frame number in the source file.
 */
internal fun frameIndexFor(timestampMs: Long, analysisStartMs: Long): Int =
    ((timestampMs - analysisStartMs) /
        com.discflightschool.app.video.FrameExtractor.POSE_INTERVAL_MS).toInt()
        .coerceAtLeast(0)

private fun seconds(millis: Long) = "${Formatting.decimal(millis / 1000.0)}s"

/** One frame at 30fps — the smallest useful step for picking a phase. */
private const val FRAME_STEP_MS = 33L

/** A coarse skip, for getting to the right part of the clip quickly. */
private const val COARSE_SKIP_MS = 500L
