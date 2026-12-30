package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.detection.FlightTrackerEngine
import com.discflightschool.app.pose.PersonMaskLookup
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AngleWaveform
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.FlightTrackOverlay
import com.discflightschool.app.ui.components.PhaseMarker
import com.discflightschool.app.ui.components.SectionCard
import com.discflightschool.app.ui.components.SkeletonCanvas
import com.discflightschool.app.ui.components.SkeletonOverlay
import com.discflightschool.app.ui.components.frameForFraction
import com.discflightschool.app.ui.components.readableWidth
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.app.video.VideoStage
import com.discflightschool.app.video.rememberPlaybackState
import com.discflightschool.app.video.rememberVideoPlayer
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.detection.DetectionCancelledException
import com.discflightschool.core.detection.DetectionQualityFlag
import com.discflightschool.core.detection.DetectionQualityReport
import com.discflightschool.core.detection.FlightCurveEditor
import com.discflightschool.core.detection.FlightDatasetExporter
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.AutoPhaseDetector
import com.discflightschool.core.posture.FormSuggestion
import com.discflightschool.core.tracking.FrameIndexing
import com.discflightschool.core.tracking.TrackerSeedPoint
import java.io.File
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Beginner-first form analysis screen: automatically locates the throw window
 * and five throw phases, scores immediately against composite 3-D target ranges
 * (with optional pro comparison), surfaces the top 1–3 actionable fixes linked
 * to step-by-step drills, and keeps raw angle waveforms and manual trim/phase/
 * pose overrides neatly tucked into expandable sections.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostureAnalysisScreen(
    onBack: () -> Unit,
    onOpenPhaseComparison: () -> Unit,
    onOpenPoseCorrection: (initialFrame: Int) -> Unit,
    onOpenTrim: () -> Unit = {},
    onOpenPhaseSelector: () -> Unit = {},
    onOpenArticle: (String) -> Unit,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val workbench = container.workbench
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val rawVideoPath = workbench.formVideoPath
    val playableVideoPath = remember(rawVideoPath) {
        rawVideoPath?.takeIf { it.isNotBlank() && File(it).isFile }
    }
    if (playableVideoPath == null && workbench.analysis == null) {
        Scaffold(topBar = { AppTopBar(title = "Throw review", onBack = onBack) }) { padding ->
            EmptyState(
                icon = Icons.AutoMirrored.Filled.CompareArrows,
                title = "No video selected",
                message = "Pick or record a throw video to start an analysis.",
                modifier = Modifier.padding(padding),
            ) {
                Button(onClick = onBack) { Text("Go back") }
            }
        }
        return
    }

    val controller = remember(
        workbench,
        container.formHistoryRepository,
        container.throwSessionRepository,
        container.bagRepository,
        container.proBaselineRepository,
    ) {
        PostureAnalysisController(
            workbench = workbench,
            formHistoryRepository = container.formHistoryRepository,
            throwSessionRepository = container.throwSessionRepository,
            bagRepository = container.bagRepository,
            loadDatabase = { container.proBaselineRepository.database() },
        )
    }
    val uiState by controller.state.collectAsStateWithLifecycle()
    val allBagDiscs by container.bagRepository.discs.collectAsStateWithLifecycle()
    val activeBagDiscs = remember(allBagDiscs) { allBagDiscs.filter { it.inBag } }
    val unifiedSessions by container.throwSessionRepository.sessions.collectAsStateWithLifecycle()

    var isAnalyzing by remember { mutableStateOf(workbench.analysis == null && playableVideoPath != null) }
    var analysisProgress by remember { mutableFloatStateOf(0f) }
    var showSkeleton by remember { mutableStateOf(true) }
    var showThresholds by remember { mutableStateOf(true) }
    var showDetailedAngles by remember { mutableStateOf(false) }
    var showFineTune by remember { mutableStateOf(false) }
    var currentFrame by remember { mutableIntStateOf(0) }
    var proMenuExpanded by remember { mutableStateOf(false) }
    var discMenuExpanded by remember { mutableStateOf(false) }

    var overlayMode by remember {
        mutableStateOf(
            if (workbench.flightPoints.isNotEmpty()) OverlayMode.BOTH else OverlayMode.FORM,
        )
    }
    var showFullFlightTrail by remember { mutableStateOf(false) }
    var behindThrowerEnabled by remember { mutableStateOf(true) }
    var isTrackingFlight by remember { mutableStateOf(false) }
    var flightProgress by remember { mutableFloatStateOf(0f) }
    var flightTrackingJob by remember { mutableStateOf<Job?>(null) }
    var touchUpActive by remember { mutableStateOf(false) }
    var curveNudgeActive by remember { mutableStateOf(false) }
    var activeHandleId by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose { flightTrackingJob?.cancel() }
    }

    val player = if (playableVideoPath != null) rememberVideoPlayer(playableVideoPath) else null
    val playback = if (player != null) rememberPlaybackState(player) else null
    val analysis = workbench.analysis

    val startMs = workbench.analysisStartMs
    val orderedPhases = remember(workbench.throwType, workbench.phaseFrameIndices) {
        val order = ProBaselineDatabase.markedPhaseNames(workbench.throwType)
        order.mapNotNull { phase -> workbench.phaseFrameIndices[phase]?.let { phase to it } }
    }

    LaunchedEffect(playableVideoPath, workbench.analysis == null) {
        container.knowledgeBaseRepository.load()

        if (workbench.analysis == null && playableVideoPath != null) {
            isAnalyzing = true
            analysisProgress = 0f
            val hasManualTrim = workbench.analysisEndMs > workbench.analysisStartMs
            if (hasManualTrim) {
                val result = container.postureAnalyzer.analyzeForm(
                    videoPath = playableVideoPath,
                    cacheDir = context.cacheDir,
                    startMs = workbench.analysisStartMs,
                    endMs = workbench.analysisEndMs,
                    frameCount = workbench.analysisFrameCount.takeIf { it > 0 } ?: 60,
                    isLeftHanded = workbench.isLeftHanded,
                    onProgress = { analysisProgress = it },
                )
                workbench.analysis = result
                if (!result.isFailed && result.frames.isNotEmpty() && workbench.phaseFrameIndices.isEmpty()) {
                    workbench.phaseFrameIndices = AutoPhaseDetector.detectPhases(
                        frames = result.frames,
                        throwType = workbench.throwType,
                        isLeftHanded = workbench.isLeftHanded,
                    ).phaseFrameIndices
                }
            } else {
                val durationMs = container.frameExtractor.durationMs(playableVideoPath)
                val autoResult = container.postureAnalyzer.analyzeFormAuto(
                    videoPath = playableVideoPath,
                    cacheDir = context.cacheDir,
                    throwType = workbench.throwType,
                    isLeftHanded = workbench.isLeftHanded,
                    videoDurationMs = durationMs,
                    onProgress = { analysisProgress = it },
                )
                workbench.analysisStartMs = autoResult.startMs
                workbench.analysisEndMs = autoResult.endMs
                workbench.analysisFrameCount = autoResult.analysis.frames.size
                workbench.analysis = autoResult.analysis
                autoResult.autoPhases?.let { workbench.phaseFrameIndices = it.phaseFrameIndices }
            }
            isAnalyzing = false
            controller.refreshDerived(persistHistory = true)
        } else {
            controller.refreshDerived(persistHistory = playableVideoPath != null)
        }
    }

    // Keep the skeleton in step with playback when a video is loaded.
    val livePositionMs = playback?.positionMs ?: (startMs + currentFrame * FrameExtractor.POSE_INTERVAL_MS)
    LaunchedEffect(playback?.positionMs, analysis, startMs) {
        val pos = playback?.positionMs ?: return@LaunchedEffect
        val frames = analysis?.frames ?: return@LaunchedEffect
        if (frames.isEmpty()) return@LaunchedEffect
        if (pos < startMs) return@LaunchedEffect
        val frame = ((pos - startMs) / FrameExtractor.POSE_INTERVAL_MS)
            .toInt()
            .coerceIn(0, frames.size - 1)
        if (frame != currentFrame) currentFrame = frame
    }

    fun seekToFrame(frame: Int) {
        val frames = analysis?.frames ?: return
        val clamped = frame.coerceIn(0, (frames.size - 1).coerceAtLeast(0))
        currentFrame = clamped
        player?.seekTo(startMs + clamped * FrameExtractor.POSE_INTERVAL_MS)
    }

    // Land directly on the power pocket (or first analyzed frame) so the user
    // immediately sees the throw with its skeleton overlay instead of walk-up footage.
    LaunchedEffect(analysis) {
        if (analysis == null || analysis.isFailed || analysis.frames.isEmpty()) return@LaunchedEffect
        val initialFrame = workbench.phaseFrameIndices["power_pocket"]
            ?: workbench.phaseFrameIndices["release"]
            ?: 0
        seekToFrame(initialFrame)
    }

    val windowHeightDp = LocalWindowInfo.current.containerDpSize.height
    val maxVideoHeight = (windowHeightDp * 0.50f).coerceIn(220.dp, 440.dp)

    val hasValidAnalysis = analysis != null && !analysis.isFailed && analysis.frames.isNotEmpty()

    Scaffold(
        topBar = {
            AppTopBar(title = "Throw review", onBack = onBack) {
                if (hasValidAnalysis) {
                    IconButton(onClick = { showSkeleton = !showSkeleton }) {
                        Icon(
                            if (showSkeleton) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = if (showSkeleton) {
                                "Hide skeleton"
                            } else {
                                "Show skeleton"
                            },
                        )
                    }
                    IconButton(onClick = { showThresholds = !showThresholds }) {
                        Icon(
                            Icons.Default.Straighten,
                            contentDescription = if (showThresholds) {
                                "Hide target markers"
                            } else {
                                "Show target markers"
                            },
                            tint = if (showThresholds) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        if (isAnalyzing) {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(
                    progress = { analysisProgress },
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Analyzing your throw...",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Finding the throw window, detecting phases, and measuring 3-D joint angles",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            return@Scaffold
        }

        if (analysis == null) {
            EmptyState(
                icon = Icons.AutoMirrored.Filled.CompareArrows,
                title = "No analysis available",
                message = "Analyze a throw video to inspect your joint angles, flight curve, and coaching cues.",
                modifier = Modifier.padding(padding),
            ) {
                Button(onClick = onBack) { Text("Go back") }
            }
            return@Scaffold
        }

        if (analysis.isFailed || analysis.frames.isEmpty()) {
            AnalysisFailedState(
                reason = analysis.failureReason,
                onBack = onBack,
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }

        val endBoundMs = PostureAnalysisController.endBoundMs(startMs, analysis.frames.size)
        val targetAngles = remember(
            currentFrame,
            analysis.frames.size,
            workbench.throwType,
            workbench.phaseFrameIndices,
            workbench.proPhaseAngles,
        ) {
            SkeletonOverlay.resolvePhaseTargets(
                frameIndex = currentFrame,
                frameCount = analysis.frames.size,
                throwType = workbench.throwType,
                phaseFrameIndices = workbench.phaseFrameIndices,
                proPhaseAngles = workbench.proPhaseAngles,
            )
        }
        val angleKeys = remember(analysis) {
            PostureAnalysisController.unionAngleKeys(analysis.frames)
        }
        val markerPhases = if (workbench.proPlayer == null) {
            ProBaselineDatabase.markedPhaseNames(workbench.throwType)
        } else {
            ProBaselineDatabase.phaseNames(workbench.throwType)
        }
        val currentUnified = remember(unifiedSessions, analysis.id) {
            unifiedSessions.firstOrNull { it.id == analysis.id }
        }
        val currentDiscSnapshot = remember(currentUnified, workbench.selectedBagDiscId, allBagDiscs) {
            currentUnified?.disc
                ?: workbench.selectedBagDiscId?.let { id ->
                    allBagDiscs.firstOrNull { it.id == id }?.toSnapshot()
                }
        }
        val hasFlightTrack = workbench.flightPoints.size >= 2

        fun launchAutomaticFlightTracking() {
            val activeVideo = playableVideoPath ?: return
            flightTrackingJob?.cancel()
            touchUpActive = false
            curveNudgeActive = false
            isTrackingFlight = true
            flightProgress = 0f
            flightTrackingJob = scope.launch {
                try {
                    val releaseSeed = FlightTrackerEngine.extractReleaseSeed(
                        frames = analysis.frames,
                        phaseFrameIndices = workbench.phaseFrameIndices,
                        isLeftHanded = workbench.isLeftHanded,
                        analysisStartMs = startMs,
                    )
                    val endMs = playback?.durationMs?.takeIf { it > 0L }
                    val output = container.flightTrackerEngine.trackFlight(
                        videoPath = activeVideo,
                        throwType = workbench.throwType,
                        isLeftHanded = workbench.isLeftHanded,
                        releaseSeed = releaseSeed,
                        startMs = releaseSeed?.timestampMs ?: startMs,
                        endMs = endMs,
                        disc = currentDiscSnapshot,
                        onProgress = { flightProgress = it },
                    )
                    controller.applyFlightTracking(
                        points = output.points,
                        summary = output.summary,
                        cues = output.cues,
                        quality = output.quality,
                        isManualTouchUp = false,
                        backendName = output.backendName,
                        cameraMotions = output.cameraMotions,
                        throwerMasks = output.throwerMasks,
                    )
                    if (output.points.size >= 2) {
                        overlayMode = OverlayMode.BOTH
                        val releaseIdx = workbench.phaseFrameIndices["release"]
                        if (releaseIdx != null) seekToFrame(releaseIdx)
                        snackbarHostState.showSnackbar(
                            "Disc flight tracked (${output.points.size} pts · ${output.backendName})",
                        )
                    } else {
                        snackbarHostState.showSnackbar(
                            "Could not lock onto the disc automatically — use 1-tap keyframe touch-up.",
                        )
                    }
                } catch (_: DetectionCancelledException) {
                    // User cancelled; stay quiet.
                } catch (_: Exception) {
                    snackbarHostState.showSnackbar(
                        "Flight tracking stopped early — try 1-tap keyframe touch-up.",
                    )
                } finally {
                    isTrackingFlight = false
                }
            }
        }

        fun exportTrainingLabel() {
            val activeVideo = playableVideoPath ?: return
            if (workbench.flightPoints.size < 2) return
            scope.launch {
                try {
                    val releaseIdx = workbench.phaseFrameIndices["release"]
                    val releaseMs = releaseIdx?.takeIf { it in analysis.frames.indices }
                        ?.let { startMs + analysis.frames[it].timestampMs }
                    val videoFile = File(activeVideo)
                    val exportPayload = FlightDatasetExporter.buildExport(
                        videoFileName = videoFile.name,
                        throwType = workbench.throwType,
                        isLeftHanded = workbench.isLeftHanded,
                        fps = FlightTrackerEngine.DEFAULT_TRACK_FPS,
                        videoWidth = analysis.frames.firstOrNull()?.imageWidth?.toInt() ?: 1280,
                        videoHeight = analysis.frames.firstOrNull()?.imageHeight?.toInt() ?: 720,
                        isManualOrNudged = workbench.flightIsManualTouchUp,
                        releaseTimestampMs = releaseMs,
                        points = workbench.flightPoints,
                    )
                    val exportDir = File(
                        context.getExternalFilesDir("training_exports")
                            ?: File(context.filesDir, "training_exports"),
                        "",
                    ).apply { mkdirs() }
                    val outFile = File(exportDir, "${videoFile.nameWithoutExtension}.json")
                    outFile.writeText(FlightDatasetExporter.toJson(exportPayload))
                    snackbarHostState.showSnackbar("Saved training label: ${outFile.name}")
                } catch (_: Exception) {
                    snackbarHostState.showSnackbar("Could not save training label JSON.")
                }
            }
        }

        val liveDisplayFlightPoints = remember(
            curveNudgeActive,
            workbench.flightCurveHandles,
            workbench.flightPoints,
        ) {
            if (curveNudgeActive && workbench.flightCurveHandles.size >= 2) {
                FlightCurveEditor.evaluateSpline(
                    handles = workbench.flightCurveHandles,
                    fps = FlightTrackerEngine.DEFAULT_TRACK_FPS,
                )
            } else {
                workbench.flightPoints
            }
        }

        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .readableWidth(),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stageHeight = min(maxWidth * (16f / 9f), maxVideoHeight)
                val frame = analysis.frames.getOrNull(currentFrame)
                val withinAnalysis = analysis.frames.isNotEmpty() &&
                    livePositionMs in startMs..endBoundMs

                if (player != null && playback != null && playableVideoPath != null) {
                    VideoStage(
                        player = player,
                        errorMessage = playback.errorMessage,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(stageHeight),
                    ) {
                        if (
                            overlayMode != OverlayMode.FLIGHT &&
                            showSkeleton &&
                            withinAnalysis &&
                            frame != null &&
                            frame.keyPoints.isNotEmpty()
                        ) {
                            SkeletonCanvas(
                                frame = frame,
                                isLeftHanded = workbench.isLeftHanded,
                                throwType = workbench.throwType,
                                targetAngles = targetAngles,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        if (
                            (overlayMode != OverlayMode.FORM && liveDisplayFlightPoints.isNotEmpty()) ||
                            touchUpActive ||
                            curveNudgeActive
                        ) {
                            val markers = if (touchUpActive) {
                                workbench.flightTouchUpSeeds.map { Vec2(it.x, it.y) }
                            } else {
                                emptyList()
                            }
                            val activePersonMask = if (
                                behindThrowerEnabled &&
                                !touchUpActive &&
                                !curveNudgeActive &&
                                workbench.flightThrowerMasks.isNotEmpty()
                            ) {
                                PersonMaskLookup.nearestMask(
                                    masks = workbench.flightThrowerMasks,
                                    positionMs = playback.positionMs,
                                )
                            } else {
                                null
                            }
                            FlightTrackOverlay(
                                points = liveDisplayFlightPoints,
                                currentPositionMs = playback.positionMs,
                                showTrail = liveDisplayFlightPoints.size >= 2 && overlayMode != OverlayMode.FORM,
                                showCurrentDisc = liveDisplayFlightPoints.isNotEmpty() &&
                                    overlayMode != OverlayMode.FORM &&
                                    !curveNudgeActive,
                                showFullTrail = showFullFlightTrail || touchUpActive || curveNudgeActive,
                                cameraMotions = if (curveNudgeActive) emptyList() else workbench.flightCameraMotions,
                                personMask = activePersonMask,
                                keyframeMarkers = markers,
                                curveHandles = if (curveNudgeActive) workbench.flightCurveHandles else emptyList(),
                                activeHandleId = activeHandleId,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }

                        if (curveNudgeActive) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(Unit) {
                                        detectDragGestures(
                                            onDragStart = { startOffset ->
                                                if (size.width <= 0 || size.height <= 0) return@detectDragGestures
                                                val nx = (startOffset.x / size.width.toFloat()).toDouble()
                                                val ny = (startOffset.y / size.height.toFloat()).toDouble()
                                                val nearest = workbench.flightCurveHandles.minByOrNull { h ->
                                                    hypot(h.x - nx, h.y - ny)
                                                }
                                                if (nearest != null && hypot(nearest.x - nx, nearest.y - ny) <= 0.14) {
                                                    activeHandleId = nearest.id
                                                } else {
                                                    activeHandleId = null
                                                }
                                            },
                                            onDrag = { change, _ ->
                                                val targetId = activeHandleId ?: return@detectDragGestures
                                                if (size.width <= 0 || size.height <= 0) return@detectDragGestures
                                                change.consume()
                                                val nx = (change.position.x / size.width.toFloat())
                                                    .toDouble()
                                                    .coerceIn(0.0, 1.0)
                                                val ny = (change.position.y / size.height.toFloat())
                                                    .toDouble()
                                                    .coerceIn(0.0, 1.0)
                                                workbench.flightCurveHandles = workbench.flightCurveHandles.map { h ->
                                                    if (h.id == targetId) h.copy(x = nx, y = ny) else h
                                                }
                                            },
                                            onDragEnd = { activeHandleId = null },
                                            onDragCancel = { activeHandleId = null },
                                        )
                                    },
                            )
                        } else if (touchUpActive) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(startMs) {
                                        detectTapGestures { offset ->
                                            if (size.width <= 0 || size.height <= 0) return@detectTapGestures
                                            val nx = (offset.x / size.width.toFloat()).toDouble().coerceIn(0.0, 1.0)
                                            val ny = (offset.y / size.height.toFloat()).toDouble().coerceIn(0.0, 1.0)
                                            val fIdx = FrameIndexing.frameIndexAt(
                                                positionMs = playback.positionMs,
                                                trimStartMs = startMs,
                                                fps = FlightTrackerEngine.DEFAULT_TRACK_FPS,
                                            ).coerceAtLeast(0)
                                            val updated = workbench.flightTouchUpSeeds
                                                .filterNot { it.frameIndex == fIdx } +
                                                TrackerSeedPoint(frameIndex = fIdx, x = nx, y = ny)
                                            workbench.flightTouchUpSeeds = updated.sortedBy { it.frameIndex }
                                        }
                                    },
                            )
                        }
                    }
                } else {
                    // Video-less Saved Replay Stage: preserves skeleton + flight tracer
                    // cleanly even after the user deletes the underlying .mp4 to free space.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(stageHeight)
                            .background(Color.Black),
                    ) {
                        if (
                            overlayMode != OverlayMode.FLIGHT &&
                            showSkeleton &&
                            frame != null &&
                            frame.keyPoints.isNotEmpty()
                        ) {
                            SkeletonCanvas(
                                frame = frame,
                                isLeftHanded = workbench.isLeftHanded,
                                throwType = workbench.throwType,
                                targetAngles = targetAngles,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (overlayMode != OverlayMode.FORM && workbench.flightPoints.isNotEmpty()) {
                            FlightTrackOverlay(
                                points = workbench.flightPoints,
                                currentPositionMs = livePositionMs,
                                showTrail = workbench.flightPoints.size >= 2,
                                showCurrentDisc = true,
                                showFullTrail = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Surface(
                            color = Color.Black.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp),
                        ) {
                            Text(
                                "Original video removed · showing saved analytics",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            if (curveNudgeActive && playableVideoPath != null) {
                CurveNudgeControlBar(
                    onReset = {
                        workbench.flightCurveHandles = FlightCurveEditor.extractHandles(workbench.flightPoints)
                    },
                    onApply = {
                        scope.launch {
                            val releaseIdx = workbench.phaseFrameIndices["release"]
                            val releaseMs = releaseIdx?.takeIf { it in analysis.frames.indices }
                                ?.let { startMs + analysis.frames[it].timestampMs }
                            val output = container.flightTrackerEngine.buildFromCurveHandles(
                                handles = workbench.flightCurveHandles,
                                throwType = workbench.throwType,
                                isLeftHanded = workbench.isLeftHanded,
                                releaseTimestampMs = releaseMs,
                                disc = currentDiscSnapshot,
                                existingCameraMotions = workbench.flightCameraMotions,
                                existingThrowerMasks = workbench.flightThrowerMasks,
                            )
                            controller.applyFlightTracking(
                                points = output.points,
                                summary = output.summary,
                                cues = output.cues,
                                quality = output.quality,
                                isManualTouchUp = true,
                                backendName = output.backendName,
                                cameraMotions = output.cameraMotions,
                                throwerMasks = output.throwerMasks,
                            )
                            curveNudgeActive = false
                            activeHandleId = null
                            overlayMode = OverlayMode.BOTH
                            snackbarHostState.showSnackbar("Flight curve updated")
                        }
                    },
                    onCancel = {
                        curveNudgeActive = false
                        activeHandleId = null
                    },
                )
            }

            if (touchUpActive && playableVideoPath != null) {
                TouchUpControlBar(
                    seedCount = workbench.flightTouchUpSeeds.size,
                    onUndo = {
                        if (workbench.flightTouchUpSeeds.isNotEmpty()) {
                            workbench.flightTouchUpSeeds = workbench.flightTouchUpSeeds.dropLast(1)
                        }
                    },
                    onBuild = {
                        scope.launch {
                            val releaseIdx = workbench.phaseFrameIndices["release"]
                            val releaseMs = releaseIdx?.takeIf { it in analysis.frames.indices }
                                ?.let { startMs + analysis.frames[it].timestampMs }
                            val output = container.flightTrackerEngine.buildFromKeyframes(
                                videoPath = playableVideoPath,
                                keyframes = workbench.flightTouchUpSeeds,
                                trimStartMs = startMs,
                                throwType = workbench.throwType,
                                isLeftHanded = workbench.isLeftHanded,
                                releaseTimestampMs = releaseMs,
                                disc = currentDiscSnapshot,
                            )
                            controller.applyFlightTracking(
                                points = output.points,
                                summary = output.summary,
                                cues = output.cues,
                                quality = output.quality,
                                isManualTouchUp = true,
                                backendName = output.backendName,
                            )
                            touchUpActive = false
                            overlayMode = OverlayMode.BOTH
                            snackbarHostState.showSnackbar("Flight path updated from ${workbench.flightTouchUpSeeds.size} keyframes")
                        }
                    },
                    onCancel = { touchUpActive = false },
                )
            }

            if (hasFlightTrack && !touchUpActive && !curveNudgeActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.9f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                        OverlayMode.entries.forEachIndexed { idx, mode ->
                            SegmentedButton(
                                selected = overlayMode == mode,
                                onClick = { overlayMode = mode },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = idx,
                                    count = OverlayMode.entries.size,
                                ),
                            ) {
                                Text(mode.label, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                    if (playableVideoPath != null) {
                        FilterChip(
                            selected = showFullFlightTrail,
                            onClick = { showFullFlightTrail = !showFullFlightTrail },
                            label = { Text("Full arc", style = MaterialTheme.typography.labelSmall) },
                        )
                        if (workbench.flightThrowerMasks.isNotEmpty()) {
                            FilterChip(
                                selected = behindThrowerEnabled,
                                onClick = { behindThrowerEnabled = !behindThrowerEnabled },
                                label = { Text("Mask", style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
            }

            if (orderedPhases.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.85f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(orderedPhases, key = { it.first }) { (phaseName, frameIdx) ->
                        FilterChip(
                            selected = currentFrame == frameIdx,
                            onClick = {
                                player?.pause()
                                seekToFrame(frameIdx)
                            },
                            label = { Text(Formatting.phaseLabel(phaseName)) },
                        )
                    }
                }
            }

            if (player != null && playback != null) {
                PlaybackControls(
                    positionMs = playback.positionMs,
                    durationMs = playback.durationMs,
                    isPlaying = playback.isPlaying,
                    frameLabel = "Frame ${currentFrame + 1} / ${analysis.frames.size}",
                    onStepBack = { seekToFrame(currentFrame - 1) },
                    onStepForward = { seekToFrame(currentFrame + 1) },
                    onPlayPause = { if (playback.isPlaying) player.pause() else player.play() },
                    onSeek = { player.seekTo(it) },
                )
            } else {
                SavedReplayScrubber(
                    currentFrame = currentFrame,
                    totalFrames = analysis.frames.size,
                    onStepBack = { seekToFrame(currentFrame - 1) },
                    onStepForward = { seekToFrame(currentFrame + 1) },
                    onSelectFrame = { seekToFrame(it) },
                )
            }

            if (currentDiscSnapshot != null) {
                DiscThrownStrip(disc = currentDiscSnapshot)
            }

            ScoreCard(
                score = uiState.deviationScore,
                proName = workbench.proPlayer,
                throwType = workbench.throwType,
            )

            val kbContent by container.knowledgeBaseRepository.content.collectAsStateWithLifecycle()
            val knownArticleIds = remember(kbContent) {
                kbContent.articles.map { it.id }.toSet()
            }

            if (uiState.formFlightInsights.isNotEmpty()) {
                FormFlightInsightsCard(
                    insights = uiState.formFlightInsights,
                    knownArticleIds = knownArticleIds,
                    onOpenArticle = onOpenArticle,
                )
            }

            Suggestions(
                suggestions = uiState.suggestions,
                ready = uiState.suggestionsReady,
                onOpenArticle = onOpenArticle,
                knownArticleIds = knownArticleIds,
            )

            Button(
                onClick = onOpenPhaseComparison,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (workbench.proPlayer != null) {
                        "Compare phases vs ${workbench.proPlayer}"
                    } else {
                        "View phase-by-phase breakdown"
                    },
                )
            }

            FlightTrackingCard(
                summary = workbench.flightSummary,
                cues = workbench.flightCues,
                quality = workbench.flightQuality,
                isManualTouchUp = workbench.flightIsManualTouchUp,
                backendName = workbench.flightBackendName,
                isTracking = isTrackingFlight,
                progress = flightProgress,
                canTrackVideo = playableVideoPath != null,
                knownArticleIds = knownArticleIds,
                onTrackFlight = { launchAutomaticFlightTracking() },
                onCancelTracking = {
                    flightTrackingJob?.cancel()
                    isTrackingFlight = false
                },
                onStartCurveNudge = {
                    player?.pause()
                    touchUpActive = false
                    workbench.flightCurveHandles = FlightCurveEditor.extractHandles(workbench.flightPoints)
                    activeHandleId = null
                    curveNudgeActive = workbench.flightCurveHandles.size >= 2
                    overlayMode = OverlayMode.BOTH
                },
                onStartTouchUp = {
                    player?.pause()
                    curveNudgeActive = false
                    val releaseIdx = workbench.phaseFrameIndices["release"]
                    if (releaseIdx != null) seekToFrame(releaseIdx)
                    touchUpActive = true
                    overlayMode = OverlayMode.BOTH
                },
                onExportTrainingLabel = { exportTrainingLabel() },
                onClearFlight = {
                    curveNudgeActive = false
                    touchUpActive = false
                    controller.clearFlightTracking()
                    overlayMode = OverlayMode.FORM
                },
                onOpenArticle = onOpenArticle,
            )

            SectionCard(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                title = "Throw setup & reference",
                accent = AppColors.FormCoach,
            ) {
                Column {
                    ExposedDropdownMenuBox(
                        expanded = proMenuExpanded,
                        onExpandedChange = { proMenuExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = workbench.proPlayer?.let { "Compare vs $it" }
                                ?: "Target form range (recommended)",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Reference target") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(proMenuExpanded)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                        )
                        ExposedDropdownMenu(
                            expanded = proMenuExpanded,
                            onDismissRequest = { proMenuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Target form range (recommended)") },
                                onClick = {
                                    proMenuExpanded = false
                                    scope.launch { controller.selectPro(null) }
                                },
                            )
                            uiState.players.forEach { pro ->
                                DropdownMenuItem(
                                    text = { Text("Compare vs $pro") },
                                    onClick = {
                                        proMenuExpanded = false
                                        scope.launch { controller.selectPro(pro) }
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = workbench.throwType == ThrowTypes.BACKHAND,
                            onClick = {
                                scope.launch { controller.selectThrowType(ThrowTypes.BACKHAND) }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) {
                            Text("Backhand")
                        }
                        SegmentedButton(
                            selected = workbench.throwType == ThrowTypes.FOREHAND,
                            onClick = {
                                scope.launch { controller.selectThrowType(ThrowTypes.FOREHAND) }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) {
                            Text("Forehand")
                        }
                    }

                    if (activeBagDiscs.isNotEmpty() || currentUnified?.disc != null) {
                        Spacer(Modifier.height(12.dp))
                        val selectedDiscLabel = currentUnified?.disc?.labelWithPlastic
                            ?: workbench.selectedBagDiscId?.let { id ->
                                allBagDiscs.firstOrNull { it.id == id }?.labelWithPlastic
                            }
                            ?: "None"
                        ExposedDropdownMenuBox(
                            expanded = discMenuExpanded,
                            onExpandedChange = { discMenuExpanded = it },
                        ) {
                            OutlinedTextField(
                                value = selectedDiscLabel,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Disc thrown (optional)") },
                                trailingIcon = {
                                    ExposedDropdownMenuDefaults.TrailingIcon(discMenuExpanded)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                            )
                            ExposedDropdownMenu(
                                expanded = discMenuExpanded,
                                onDismissRequest = { discMenuExpanded = false },
                            ) {
                                DropdownMenuItem(
                                    text = { Text("None") },
                                    onClick = {
                                        discMenuExpanded = false
                                        controller.selectDisc(null)
                                    },
                                )
                                activeBagDiscs.forEach { disc ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(disc.labelWithPlastic)
                                                Text(
                                                    "${disc.category} · ${disc.flightNumbersLabel}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        onClick = {
                                            discMenuExpanded = false
                                            controller.selectDisc(disc.id)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (workbench.proDataWarnings.isNotEmpty()) {
                QualityWarnings(workbench.proDataWarnings)
            }

            val savedSessions by container.formHistoryRepository.sessions.collectAsStateWithLifecycle()
            val unifiedDistance = unifiedSessions
                .firstOrNull { it.id == analysis.id }?.distanceFeet
            ThrowDistanceCard(
                sessionId = analysis.id,
                initialFeet = unifiedDistance
                    ?: savedSessions.firstOrNull { it.id == analysis.id }?.distanceFeet,
                onSave = { feet -> controller.saveDistance(analysis.id, feet) },
            )

            // Expandable raw waveforms — tucked away so beginners aren't hit
            // with 7 charts immediately, one tap away for deeper inspection.
            ExpandableSectionCard(
                title = "Detailed joint angles (${angleKeys.size})",
                subtitle = "Tap any waveform to jump to that moment",
                expanded = showDetailedAngles,
                onToggle = { showDetailedAngles = !showDetailedAngles },
            ) {
                AngleCharts(
                    analysis = analysis,
                    angleKeys = angleKeys,
                    isLeftHanded = workbench.isLeftHanded,
                    currentFrame = currentFrame,
                    phaseMarkers = if (showThresholds) {
                        PostureAnalysisController.phaseMarkersFor(
                            angleKeys = angleKeys.toSet(),
                            proPhaseAngles = workbench.proPhaseAngles,
                            phaseFrameIndices = workbench.phaseFrameIndices,
                            phases = markerPhases,
                            frameCount = analysis.frames.size,
                        )
                    } else {
                        emptyMap()
                    },
                    onSeekToFrame = { seekToFrame(it) },
                )
            }

            // Optional power-user overrides — never forced on every throw.
            ExpandableSectionCard(
                title = "Fine-tune trim, phases, or pose",
                subtitle = "Optional adjustments if the auto-detected window or landmarks look off",
                expanded = showFineTune,
                onToggle = { showFineTune = !showFineTune },
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (playableVideoPath != null) {
                        OutlinedButton(
                            onClick = onOpenTrim,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.ContentCut, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Adjust throw window (trim)")
                        }
                        OutlinedButton(
                            onClick = onOpenPhaseSelector,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Flag, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Adjust phase frames")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                controller.autoDetectPhases()
                                snackbarHostState.showSnackbar("Phases re-detected automatically")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.AutoFixHigh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Re-run auto phase detection")
                    }
                    if (playableVideoPath != null) {
                        OutlinedButton(
                            onClick = { onOpenPoseCorrection(currentFrame) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Correct pose landmarks by hand")
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ExpandableSectionCard(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    SectionCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .semantics {
                        stateDescription = if (expanded) "Expanded" else "Collapsed"
                    }
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (expanded) "Collapse" else "Expand",
                        onClick = onToggle,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.padding(top = 12.dp)) {
                    content()
                }
            }
        }
    }
}

/**
 * An optional field for how far the throw went, so the history can later show
 * whether changes in form go with longer throws. Leaving it empty is fine.
 */
@Composable
private fun ThrowDistanceCard(
    sessionId: String,
    initialFeet: Double?,
    onSave: (Double?) -> Boolean,
) {
    var text by remember(sessionId) {
        mutableStateOf(PostureAnalysisController.formatDistanceInput(initialFeet))
    }
    var saved by remember(sessionId) { mutableStateOf(initialFeet) }

    LaunchedEffect(sessionId, initialFeet) {
        if (saved == null && initialFeet != null && text.isBlank()) {
            text = PostureAnalysisController.formatDistanceInput(initialFeet)
            saved = initialFeet
        } else if (initialFeet != saved &&
            PostureAnalysisController.parseDistanceInput(text) == saved
        ) {
            text = PostureAnalysisController.formatDistanceInput(initialFeet)
            saved = initialFeet
        }
    }

    val isValid = PostureAnalysisController.isValidDistanceInput(text)
    val pending: Double? = PostureAnalysisController.parseDistanceInput(text)

    SectionCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        title = "Throw distance (optional)",
    ) {
        Column {
            Text(
                "If you know how far this throw went, add it here. Your history " +
                    "can then show whether changes in your form go with longer throws.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        text = input.filter { it.isDigit() || it == '.' }.take(7)
                    },
                    label = { Text("Feet") },
                    singleLine = true,
                    isError = !isValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = { if (onSave(pending)) saved = pending },
                    enabled = isValid && pending != saved,
                ) {
                    Text(if (pending == null && saved != null) "Clear" else "Save")
                }
            }
            if (!isValid) {
                Text(
                    "Enter a distance from 1 to 1,500 feet, or leave it empty.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.Bad,
                )
            } else if (saved != null && pending == saved) {
                Text(
                    "Saved with this session.",
                    style = MaterialTheme.typography.labelSmall,
                    color = AppColors.Good,
                )
            }
        }
    }
}

@Composable
private fun AnalysisFailedState(
    reason: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .readableWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(AppColors.Bad.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                .border(1.5.dp, AppColors.Bad, RoundedCornerShape(12.dp))
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = AppColors.Warning,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        "Pose analysis couldn't measure this clip",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        reason ?: "No body pose was detected in this video.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        SectionCard(title = "How to film a clear throw", accent = AppColors.Info) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "• Place your phone on a tripod behind the tee and 25–35° to your open " +
                        "(chest) side — the 3/4 rear angle.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "• Keep your entire body (head to feet) visible from reach-back through " +
                        "follow-through.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "• Film in even daylight and avoid pointing the camera straight into the sun.",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "• Stand still for a moment before throwing if filming a longer solo walk-up.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        Button(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Choose another video")
        }
    }
}

@Composable
private fun QualityWarnings(warnings: List<String>) {
    var expanded by remember(warnings) { mutableStateOf(false) }
    val visible = if (expanded) warnings else warnings.take(3)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(AppColors.Warning.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .border(1.dp, AppColors.Warning, RoundedCornerShape(8.dp))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = AppColors.Warning,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "Reference data notes",
                color = AppColors.Warning,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Spacer(Modifier.height(6.dp))
        visible.forEach { warning ->
            Text(
                "• $warning",
                style = MaterialTheme.typography.labelSmall,
                color = AppColors.Warning,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        if (warnings.size > 3) {
            TextButton(onClick = { expanded = !expanded }) {
                Text(
                    if (expanded) "Show fewer notes" else "Show all ${warnings.size} notes",
                    color = AppColors.Warning,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun PlaybackControls(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    frameLabel: String,
    onStepBack: () -> Unit,
    onStepForward: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.85f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onStepBack) {
                Icon(
                    Icons.Default.SkipPrevious,
                    contentDescription = "Previous frame",
                    tint = Color.White,
                )
            }
            IconButton(onClick = onPlayPause) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = Color.White,
                )
            }
            IconButton(onClick = onStepForward) {
                Icon(
                    Icons.Default.SkipNext,
                    contentDescription = "Next frame",
                    tint = Color.White,
                )
            }
            val maxPos = durationMs.toFloat().coerceAtLeast(1f)
            val sliderValue = positionMs.toFloat().coerceIn(0f, maxPos)
            val sliderState = remember(maxPos) { SliderState(sliderValue, 0, 0f..maxPos) }
            LaunchedEffect(sliderValue, sliderState) {
                if (sliderState.value != sliderValue) {
                    sliderState.value = sliderValue
                }
            }
            Slider(
                state = sliderState,
                onValueChange = { value ->
                    sliderState.value = value
                    onSeek(value.toLong())
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Video playback position ${Formatting.clock(positionMs)} of ${Formatting.clock(durationMs)}"
                    },
            )
            Text(
                "${Formatting.clock(positionMs)} / ${Formatting.clock(durationMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
        }
        Text(
            frameLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ScoreCard(score: Double?, proName: String?, throwType: String) {
    SectionCard(modifier = Modifier.padding(16.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                if (proName != null) "Pro match score" else "Form score",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))

            if (score != null) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { (score / 100).toFloat() },
                        strokeWidth = 10.dp,
                        color = Formatting.scoreColor(score),
                        trackColor = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.size(120.dp),
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            Formatting.decimal(score),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = Formatting.scoreColor(score),
                        )
                        Text(
                            scoreLabel(score),
                            style = MaterialTheme.typography.labelSmall,
                            color = Formatting.scoreColor(score),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (proName != null) {
                        "vs $proName · ${PostureAnalysisController.throwTypeLabel(throwType)}"
                    } else {
                        "vs target form range · ${PostureAnalysisController.throwTypeLabel(throwType)}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Icon(
                    Icons.Default.PersonSearch,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(48.dp),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Not enough visible joints to score this clip yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun AngleCharts(
    analysis: FormAnalysis,
    angleKeys: List<String>,
    isLeftHanded: Boolean,
    currentFrame: Int,
    phaseMarkers: Map<String, List<PhaseMarker>>,
    onSeekToFrame: (Int) -> Unit,
) {
    if (angleKeys.isEmpty()) {
        Text(
            "No frame data available",
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        angleKeys.forEach { angleKey ->
            val data = remember(analysis, angleKey) {
                PostureAnalysisController.angleSeries(analysis.frames, angleKey)
            }
            val currentVal = data[currentFrame.coerceIn(0, data.lastIndex)]
            val label = Formatting.angleLabel(angleKey, isLeftHanded)
            Column(Modifier.fillMaxWidth()) {
                Text(
                    label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                AngleWaveform(
                    angleData = data,
                    currentFrame = currentFrame,
                    label = label,
                    phaseMarkers = phaseMarkers[angleKey].orEmpty(),
                    onSeekToFraction = { fraction ->
                        onSeekToFrame(frameForFraction(fraction, data.size))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (currentVal.isFinite()) {
                        "Current: ${Formatting.degrees(currentVal)}"
                    } else {
                        "Current: —"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Suggestions(
    suggestions: List<FormSuggestion>,
    ready: Boolean,
    knownArticleIds: Set<String>,
    onOpenArticle: (String) -> Unit,
) {
    SectionCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        title = "Top fixes for this throw",
        accent = AppColors.Info,
    ) {
        Column {
            if (suggestions.isEmpty()) {
                Text(
                    if (ready) {
                        "No specific cues for this throw."
                    } else {
                        "Working out your cues..."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                return@Column
            }
            suggestions.forEach { suggestion ->
                Row(
                    modifier = Modifier.padding(bottom = 4.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        Icons.Default.Lightbulb,
                        contentDescription = null,
                        tint = AppColors.Warning,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(suggestion.text, style = MaterialTheme.typography.bodySmall)
                }
                val articleId = suggestion.kbArticleId
                if (articleId != null && articleId in knownArticleIds) {
                    TextButton(
                        onClick = { onOpenArticle(articleId) },
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Text(
                            if (articleId.startsWith("drill_")) "Practice drill" else "Learn more",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

private fun scoreLabel(score: Double): String = when {
    score >= 90 -> "Excellent"
    score >= 80 -> "Good"
    score >= 70 -> "Fair"
    score >= 60 -> "Needs work"
    else -> "Poor"
}

private enum class OverlayMode(val label: String) {
    FORM("Form"),
    FLIGHT("Flight"),
    BOTH("Both"),
}

@Composable
private fun CurveNudgeControlBar(
    onReset: () -> Unit,
    onApply: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Default.Gesture,
                    contentDescription = null,
                    tint = AppColors.Accent,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    "Drag any of the 5 handles to shape the curve",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onReset,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Reset")
                }
                Button(
                    onClick = onApply,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Apply curve")
                }
            }
        }
    }
}

@Composable
private fun TouchUpControlBar(
    seedCount: Int,
    onUndo: () -> Unit,
    onBuild: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    Icons.Default.TouchApp,
                    contentDescription = null,
                    tint = AppColors.Accent,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    "Tap the disc across 2–6 frames ($seedCount marked)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onUndo,
                    enabled = seedCount > 0,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Undo")
                }
                Button(
                    onClick = onBuild,
                    enabled = seedCount >= 2,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Build path")
                }
            }
        }
    }
}

@Composable
private fun FlightTrackingCard(
    summary: FlightSummary?,
    cues: List<FormSuggestion>,
    quality: DetectionQualityReport?,
    isManualTouchUp: Boolean,
    backendName: String?,
    isTracking: Boolean,
    progress: Float,
    canTrackVideo: Boolean,
    knownArticleIds: Set<String>,
    onTrackFlight: () -> Unit,
    onCancelTracking: () -> Unit,
    onStartCurveNudge: () -> Unit,
    onStartTouchUp: () -> Unit,
    onExportTrainingLabel: () -> Unit,
    onClearFlight: () -> Unit,
    onOpenArticle: (String) -> Unit,
) {
    if (!canTrackVideo && (summary == null || summary.pointCount < 2)) {
        return
    }
    SectionCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        title = "Disc flight tracking",
        accent = AppColors.Good,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (isTracking) {
                Text(
                    "Tracking disc flight on-device...",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${(progress * 100f).toInt().coerceIn(0, 100)}% decoded",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onCancelTracking) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Cancel")
                    }
                }
                return@Column
            }

            if (summary == null || summary.pointCount < 2) {
                Text(
                    "Trace the disc from your release hand to measure hang time, 2-D flight curve, and frame-relative launch trajectory — 100% offline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onTrackFlight,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Timeline, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Track disc flight")
                }
                OutlinedButton(
                    onClick = onStartTouchUp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.TouchApp, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Tap keyframes manually")
                }
                return@Column
            }

            // Honest 3-tile metrics strip.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FlightMetricTile(
                    label = "Flight curve",
                    value = summary.flightCurve ?: "Too short",
                    caption = if (isManualTouchUp) "Refined spline" else "Observed 2-D",
                    modifier = Modifier.weight(1f),
                )
                val hangValue = summary.hangTimeSeconds?.let { sec ->
                    val prefix = if (summary.hangTimeTruncated) "≥ " else ""
                    "$prefix${Formatting.decimal(sec)}s"
                } ?: "—"
                FlightMetricTile(
                    label = "Hang time",
                    value = hangValue,
                    caption = if (summary.hangTimeTruncated) "Left frame" else "${summary.pointCount} pts",
                    modifier = Modifier.weight(1f),
                )
                val launchCaption = summary.apparentLaunchDeg?.let {
                    "~${Formatting.decimal(it)}° frame-rel."
                } ?: "Frame-relative"
                FlightMetricTile(
                    label = "Launch band",
                    value = summary.apparentLaunchBand ?: "—",
                    caption = launchCaption,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!backendName.isNullOrBlank()) {
                Text(
                    "Tracker: $backendName · 100% offline",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (quality != null && quality.isLow && !isManualTouchUp && canTrackVideo) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            AppColors.Warning.copy(alpha = 0.14f),
                            RoundedCornerShape(8.dp),
                        )
                        .border(
                            1.dp,
                            AppColors.Warning.copy(alpha = 0.4f),
                            RoundedCornerShape(8.dp),
                        )
                        .padding(10.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = AppColors.Warning,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            qualityMessageFor(quality),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(
                                onClick = onStartCurveNudge,
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                            ) {
                                Text("Nudge 5 handles")
                            }
                            TextButton(
                                onClick = onStartTouchUp,
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 4.dp),
                            ) {
                                Text("Tap keyframes")
                            }
                        }
                    }
                }
            }

            if (cues.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    cues.forEach { cue ->
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                Icons.Default.Lightbulb,
                                contentDescription = null,
                                tint = AppColors.Good,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(cue.text, style = MaterialTheme.typography.bodySmall)
                        }
                        val articleId = cue.kbArticleId
                        if (articleId != null && articleId in knownArticleIds) {
                            TextButton(
                                onClick = { onOpenArticle(articleId) },
                                modifier = Modifier.padding(start = 12.dp),
                            ) {
                                Text(
                                    if (articleId.startsWith("drill_")) "Practice drill" else "Learn more",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (canTrackVideo) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OutlinedButton(
                        onClick = onStartCurveNudge,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            Icons.Default.Gesture,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Nudge", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onStartTouchUp,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            Icons.Default.TouchApp,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Keyframes", style = MaterialTheme.typography.labelMedium)
                    }
                    IconButton(onClick = onTrackFlight) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Re-track flight",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onClearFlight) {
                        Icon(
                            Icons.Default.DeleteOutline,
                            contentDescription = "Clear flight track",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = onExportTrainingLabel,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Icon(
                        Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Export WASB training label (.json)",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}

@Composable
private fun SavedReplayScrubber(
    currentFrame: Int,
    totalFrames: Int,
    onStepBack: () -> Unit,
    onStepForward: () -> Unit,
    onSelectFrame: (Int) -> Unit,
) {
    val maxIdx = (totalFrames - 1).coerceAtLeast(1).toFloat()
    val clamped = currentFrame.toFloat().coerceIn(0f, maxIdx)
    val sliderState = remember(maxIdx) { SliderState(clamped, 0, 0f..maxIdx) }
    LaunchedEffect(clamped, sliderState) {
        if (sliderState.value != clamped) sliderState.value = clamped
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black.copy(alpha = 0.85f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onStepBack) {
                Icon(
                    Icons.Default.SkipPrevious,
                    contentDescription = "Previous saved frame",
                    tint = Color.White,
                )
            }
            Slider(
                state = sliderState,
                onValueChange = { value ->
                    sliderState.value = value
                    onSelectFrame(value.toInt())
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        contentDescription = "Saved frame ${currentFrame + 1} of $totalFrames"
                    },
            )
            IconButton(onClick = onStepForward) {
                Icon(
                    Icons.Default.SkipNext,
                    contentDescription = "Next saved frame",
                    tint = Color.White,
                )
            }
        }
        Text(
            "Saved frame ${currentFrame + 1} / $totalFrames",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DiscThrownStrip(disc: DiscSnapshot) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                Icons.Default.Album,
                contentDescription = null,
                tint = AppColors.Info,
                modifier = Modifier.size(22.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    disc.labelWithPlastic,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${disc.category} · ${disc.flightNumbersLabel} · ${disc.stabilityLabel}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FormFlightInsightsCard(
    insights: List<FormSuggestion>,
    knownArticleIds: Set<String>,
    onOpenArticle: (String) -> Unit,
) {
    SectionCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        title = "How your form shaped this flight",
        accent = AppColors.Accent,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            insights.forEach { insight ->
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = AppColors.Accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(insight.text, style = MaterialTheme.typography.bodySmall)
                }
                val articleId = insight.kbArticleId
                if (articleId != null && articleId in knownArticleIds) {
                    TextButton(
                        onClick = { onOpenArticle(articleId) },
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Text(
                            if (articleId.startsWith("drill_")) "Practice drill" else "Learn more",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FlightMetricTile(
    label: String,
    value: String,
    caption: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun qualityMessageFor(report: DetectionQualityReport): String = when (report.primaryFlag) {
    DetectionQualityFlag.TOO_FEW_DETECTIONS ->
        "Only ${report.realDetections} clear disc sightings were found — bright sky or trees may have hidden the disc."
    DetectionQualityFlag.LOW_COVERAGE ->
        "The disc was only tracked across part of the clip (it may have left frame or blended into the background)."
    DetectionQualityFlag.MOSTLY_INTERPOLATED ->
        "More than half of the flight arc had to be bridged across occluded frames."
    DetectionQualityFlag.WEAK_MATCHES ->
        "Automatic lock confidence was low — double-check the arc against your video."
    null ->
        "Double-check the arc against your video."
}
