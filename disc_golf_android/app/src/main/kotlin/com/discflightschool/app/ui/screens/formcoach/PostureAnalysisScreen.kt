package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PersonSearch
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Straighten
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.components.AngleWaveform
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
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
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.AutoPhaseDetector
import com.discflightschool.core.posture.FormSuggestion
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

    val videoPath = workbench.formVideoPath
    if (videoPath == null) {
        Scaffold(topBar = { AppTopBar(title = "Form analysis", onBack = onBack) }) { padding ->
            EmptyState(
                icon = Icons.AutoMirrored.Filled.CompareArrows,
                title = "No video selected",
                message = "Pick or record a form video to start an analysis.",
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

    var isAnalyzing by remember { mutableStateOf(workbench.analysis == null) }
    var analysisProgress by remember { mutableFloatStateOf(0f) }
    var showSkeleton by remember { mutableStateOf(true) }
    var showThresholds by remember { mutableStateOf(true) }
    var showDetailedAngles by remember { mutableStateOf(false) }
    var showFineTune by remember { mutableStateOf(false) }
    var currentFrame by remember { mutableIntStateOf(0) }
    var proMenuExpanded by remember { mutableStateOf(false) }
    var discMenuExpanded by remember { mutableStateOf(false) }

    val player = rememberVideoPlayer(videoPath)
    val playback = rememberPlaybackState(player)
    val analysis = workbench.analysis

    val startMs = workbench.analysisStartMs
    val orderedPhases = remember(workbench.throwType, workbench.phaseFrameIndices) {
        val order = ProBaselineDatabase.markedPhaseNames(workbench.throwType)
        order.mapNotNull { phase -> workbench.phaseFrameIndices[phase]?.let { phase to it } }
    }

    LaunchedEffect(videoPath, workbench.analysis == null) {
        container.knowledgeBaseRepository.load()

        if (workbench.analysis == null) {
            isAnalyzing = true
            analysisProgress = 0f
            val hasManualTrim = workbench.analysisEndMs > workbench.analysisStartMs
            if (hasManualTrim) {
                val result = container.postureAnalyzer.analyzeForm(
                    videoPath = videoPath,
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
                val durationMs = container.frameExtractor.durationMs(videoPath)
                val autoResult = container.postureAnalyzer.analyzeFormAuto(
                    videoPath = videoPath,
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
            controller.refreshDerived(persistHistory = true)
        }
    }

    // Keep the skeleton in step with playback.
    LaunchedEffect(playback.positionMs, analysis, startMs) {
        val frames = analysis?.frames ?: return@LaunchedEffect
        if (frames.isEmpty()) return@LaunchedEffect
        if (playback.positionMs < startMs) return@LaunchedEffect
        val frame = ((playback.positionMs - startMs) / FrameExtractor.POSE_INTERVAL_MS)
            .toInt()
            .coerceIn(0, frames.size - 1)
        if (frame != currentFrame) currentFrame = frame
    }

    fun seekToFrame(frame: Int) {
        val frames = analysis?.frames ?: return
        val clamped = frame.coerceIn(0, (frames.size - 1).coerceAtLeast(0))
        currentFrame = clamped
        player.seekTo(startMs + clamped * FrameExtractor.POSE_INTERVAL_MS)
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
            AppTopBar(title = "Form analysis", onBack = onBack) {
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
                CircularProgressIndicator(progress = { analysisProgress })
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
                message = "Analyze a form video to inspect your joint angles and coaching cues.",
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

        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .readableWidth(),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stageHeight = min(maxWidth * (16f / 9f), maxVideoHeight)
                VideoStage(
                    player = player,
                    errorMessage = playback.errorMessage,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(stageHeight),
                ) {
                    val frame = analysis.frames.getOrNull(currentFrame)
                    val withinAnalysis = analysis.frames.isNotEmpty() &&
                        playback.positionMs in startMs..endBoundMs
                    if (showSkeleton && withinAnalysis && frame != null && frame.keyPoints.isNotEmpty()) {
                        SkeletonCanvas(
                            frame = frame,
                            isLeftHanded = workbench.isLeftHanded,
                            throwType = workbench.throwType,
                            targetAngles = targetAngles,
                            modifier = Modifier.fillMaxSize(),
                        )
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
                                player.pause()
                                seekToFrame(frameIdx)
                            },
                            label = { Text(Formatting.phaseLabel(phaseName)) },
                        )
                    }
                }
            }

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

            ScoreCard(
                score = uiState.deviationScore,
                proName = workbench.proPlayer,
                throwType = workbench.throwType,
            )

            val kbContent by container.knowledgeBaseRepository.content.collectAsStateWithLifecycle()
            val knownArticleIds = remember(kbContent) {
                kbContent.articles.map { it.id }.toSet()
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

                    val currentUnified = remember(unifiedSessions, analysis.id) {
                        unifiedSessions.firstOrNull { it.id == analysis.id }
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
