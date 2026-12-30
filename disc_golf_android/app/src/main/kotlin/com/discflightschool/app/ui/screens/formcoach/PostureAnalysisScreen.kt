package com.discflightschool.app.ui.screens.formcoach

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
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
import com.discflightschool.core.posture.FormSuggestion
import kotlinx.coroutines.launch

/**
 * The result of a form analysis: the throw with its skeleton drawn on, how it
 * scored against a pro, and what to work on.
 *
 * Phase verification runs first when the user marked phases. The score depends
 * on the landmarks being right, so the frames that matter most get checked — and
 * corrected — before any number is presented as a measurement.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostureAnalysisScreen(
    onBack: () -> Unit,
    onOpenPhaseComparison: () -> Unit,
    onOpenPoseCorrection: (initialFrame: Int) -> Unit,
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
    var currentFrame by remember { mutableIntStateOf(0) }
    var proMenuExpanded by remember { mutableStateOf(false) }
    var discMenuExpanded by remember { mutableStateOf(false) }

    val player = rememberVideoPlayer(videoPath)
    val playback = rememberPlaybackState(player)
    val analysis = workbench.analysis

    val startMs = workbench.analysisStartMs
    val sortedPhases = remember(workbench.phaseFrameIndices) {
        workbench.phaseFrameIndices.entries.sortedBy { it.value }
    }
    val verificationIndex = workbench.verificationIndex

    LaunchedEffect(Unit) {
        container.knowledgeBaseRepository.load()

        if (workbench.analysis == null) {
            isAnalyzing = true
            val result = container.postureAnalyzer.analyzeForm(
                videoPath = videoPath,
                // The cache, not the files directory: frames orphaned by a
                // process killed mid-analysis are then the system's to reclaim.
                cacheDir = context.cacheDir,
                startMs = startMs,
                endMs = workbench.analysisEndMs.takeIf { it > startMs },
                frameCount = workbench.analysisFrameCount.takeIf { it > 0 } ?: 30,
                isLeftHanded = workbench.isLeftHanded,
                onProgress = { analysisProgress = it },
            )
            workbench.analysis = result
            isAnalyzing = false

            controller.refreshDerived(persistHistory = true)
            controller.startVerificationIfNeeded()
        } else {
            controller.refreshDerived(persistHistory = true)
        }
    }

    // Keep the skeleton in step with playback.
    LaunchedEffect(playback.positionMs, analysis) {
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

    // A clip is usually trimmed to start after the throw begins, so the file
    // opens on footage the analysis never measured. Land on the first analysed
    // frame instead — or on the phase waiting to be verified, so the card and
    // the image agree.
    LaunchedEffect(analysis, verificationIndex) {
        if (analysis == null) return@LaunchedEffect
        val phaseFrame = sortedPhases.getOrNull(verificationIndex)?.value
        seekToFrame(phaseFrame ?: 0)
    }

    val windowHeightDp = LocalWindowInfo.current.containerDpSize.height
    val maxVideoHeight = (windowHeightDp * 0.55f).coerceIn(220.dp, 460.dp)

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
                                "Hide pro markers"
                            } else {
                                "Show pro markers"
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
                    .fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                CircularProgressIndicator(progress = { analysisProgress })
                Spacer(Modifier.height(16.dp))
                Text("Analyzing your form...")
                Spacer(Modifier.height(8.dp))
                Text(
                    "Detecting pose and calculating joint angles",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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

        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .readableWidth(),
        ) {
            // Cap video height so landscape phones and tablets keep controls visible.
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

            if (verificationIndex in sortedPhases.indices) {
                PhaseVerificationCard(
                    phaseName = sortedPhases[verificationIndex].key,
                    index = verificationIndex,
                    total = sortedPhases.size,
                    onFix = { onOpenPoseCorrection(sortedPhases[verificationIndex].value) },
                    onApprove = {
                        val allVerified = controller.approveCurrentPhase(sortedPhases.size)
                        if (allVerified) {
                            scope.launch { snackbarHostState.showSnackbar("All phases verified") }
                        } else {
                            sortedPhases.getOrNull(workbench.verificationIndex)?.let { next ->
                                seekToFrame(next.value)
                            }
                        }
                    },
                )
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

            SectionCard(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                title = "Compare with a pro",
                accent = AppColors.FormCoach,
            ) {
                Column {
                    ExposedDropdownMenuBox(
                        expanded = proMenuExpanded,
                        onExpandedChange = { proMenuExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = workbench.proPlayer ?: "None",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Pro player") },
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
                                text = { Text("None") },
                                onClick = {
                                    proMenuExpanded = false
                                    scope.launch { controller.selectPro(null) }
                                },
                            )
                            uiState.players.forEach { pro ->
                                DropdownMenuItem(
                                    text = { Text(pro) },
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

            val phases = ProBaselineDatabase.phaseNames(workbench.throwType)
            val hasAllPhases = phases.all { it in workbench.phaseFrameIndices }
            if (workbench.proPlayer != null && hasAllPhases) {
                Button(
                    onClick = onOpenPhaseComparison,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.CompareArrows, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Compare phases vs pro")
                }
            }

            OutlinedButton(
                onClick = { onOpenPoseCorrection(currentFrame) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Icon(Icons.Default.Edit, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Correct the pose by hand")
            }

            AngleCharts(
                analysis = analysis,
                angleKeys = angleKeys,
                currentFrame = currentFrame,
                phaseMarkers = if (showThresholds) {
                    PostureAnalysisController.phaseMarkersFor(
                        angleKeys = angleKeys.toSet(),
                        proPhaseAngles = workbench.proPhaseAngles,
                        phaseFrameIndices = workbench.phaseFrameIndices,
                        phases = phases,
                        frameCount = analysis.frames.size,
                    )
                } else {
                    emptyMap()
                },
                onSeekToFrame = { seekToFrame(it) },
            )

            val savedSessions by container.formHistoryRepository.sessions.collectAsStateWithLifecycle()
            val unifiedDistance = unifiedSessions
                .firstOrNull { it.id == analysis.id }?.distanceFeet
            ThrowDistanceCard(
                sessionId = analysis.id,
                initialFeet = unifiedDistance
                    ?: savedSessions.firstOrNull { it.id == analysis.id }?.distanceFeet,
                onSave = { feet -> controller.saveDistance(analysis.id, feet) },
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

            Spacer(Modifier.height(24.dp))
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
                    "• Trim the clip so it starts just before your throw rather than during " +
                        "a long walk-up.",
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
private fun PhaseVerificationCard(
    phaseName: String,
    index: Int,
    total: Int,
    onFix: () -> Unit,
    onApprove: () -> Unit,
) {
    SectionCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        accent = AppColors.Info,
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Check,
                    contentDescription = null,
                    tint = AppColors.Info,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "Verify phase: ${Formatting.phaseLabel(phaseName)}",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Row {
                    repeat(total) { i ->
                        Box(
                            modifier = Modifier
                                .padding(start = 4.dp)
                                .size(8.dp)
                                .background(
                                    when {
                                        i < index -> AppColors.Good
                                        i == index -> Color.White
                                        else -> AppColors.Muted
                                    },
                                    CircleShape,
                                ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Is the pose overlay correct for this frame?",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Row {
                OutlinedButton(onClick = onFix, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = null,
                        tint = AppColors.Warning,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Fix it", color = AppColors.Warning)
                }
                Spacer(Modifier.width(12.dp))
                Button(onClick = onApprove, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Looks good")
                }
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
                modifier = Modifier.weight(1f),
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
                "Pro deviation score",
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
                    "vs ${proName ?: "pro"} · ${PostureAnalysisController.throwTypeLabel(throwType)}",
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
                    "Select a pro to score your form",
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
    currentFrame: Int,
    phaseMarkers: Map<String, List<PhaseMarker>>,
    onSeekToFrame: (Int) -> Unit,
) {
    if (angleKeys.isEmpty()) {
        Text(
            "No frame data available",
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }

    angleKeys.forEach { angleKey ->
        val data = remember(analysis, angleKey) {
            PostureAnalysisController.angleSeries(analysis.frames, angleKey)
        }
        val currentVal = data[currentFrame.coerceIn(0, data.lastIndex)]
        SectionCard(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Column {
                Text(
                    Formatting.angleLabel(angleKey),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                AngleWaveform(
                    angleData = data,
                    currentFrame = currentFrame,
                    label = Formatting.angleLabel(angleKey),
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
        modifier = Modifier.padding(16.dp),
        title = "Suggestions",
        accent = AppColors.Info,
    ) {
        Column {
            if (suggestions.isEmpty()) {
                // "Analyzing" only while the cues are being worked out; an
                // empty list afterwards is an answer, not a pending state.
                Text(
                    if (ready) {
                        "No specific cues for this throw. Pick a pro above for a phase-by-phase comparison."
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
                        Text("Learn more", style = MaterialTheme.typography.labelLarge)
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
