package com.discflightschool.app.ui.screens.formcoach

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.discflightschool.app.LocalAppContainer
import com.discflightschool.app.ui.components.AppTopBar
import com.discflightschool.app.ui.components.EmptyState
import com.discflightschool.app.ui.components.SkeletonOverlay
import com.discflightschool.app.ui.components.VideoWithControls
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.app.video.VideoStage
import com.discflightschool.app.video.rememberPlaybackState
import com.discflightschool.app.video.rememberVideoPlayer
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * Hand-correction of the detected pose.
 *
 * Three ways in, because detection fails in three different ways: one joint
 * landed wrong (drag it), the whole skeleton latched onto something beside the
 * thrower (move it all), or the frame is a mess (re-place all twelve in order).
 *
 * Corrections propagate: each corrected landmark is treated as a spline anchor
 * and interpolated across the frames between corrections, so fixing the four
 * phase frames repairs the whole track rather than four isolated frames.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PoseCorrectionScreen(
    initialFrame: Int,
    onBack: () -> Unit,
    onApplied: () -> Unit,
) {
    val container = LocalAppContainer.current
    val workbench = container.workbench
    val density = LocalDensity.current

    val videoPath = workbench.formVideoPath
    val source = workbench.analysis

    if (videoPath == null || source == null || source.isFailed || source.frames.isEmpty()) {
        Scaffold(topBar = { AppTopBar(title = "Correct pose", onBack = onBack) }) { padding ->
            EmptyState(
                icon = Icons.Default.Edit,
                title = "No analysis to correct",
                message = source?.failureReason ?: "Analyze a form video before correcting its pose.",
                modifier = Modifier.padding(padding),
            ) {
                Button(onClick = onBack) { Text("Go back") }
            }
        }
        return
    }

    val editor = remember(source, workbench.isLeftHanded) {
        PoseCorrectionEditor(
            source = source,
            initialFrame = initialFrame,
            isLeftHanded = workbench.isLeftHanded,
            recalculateAngles = container.postureAnalyzer::recalculateFrameAngles,
        )
    }
    val uiState by editor.state.collectAsStateWithLifecycle()

    val player = rememberVideoPlayer(videoPath)
    val playback = rememberPlaybackState(player)
    val startMs = workbench.analysisStartMs

    var videoSize by remember { mutableStateOf(Size.Zero) }
    var magnifierAt by remember { mutableStateOf<Offset?>(null) }
    var loadedBitmap by remember { mutableStateOf<Pair<Int, Bitmap>?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val labelPaint = remember { SkeletonOverlay.newAngleLabelPaint() }

    LaunchedEffect(Unit) {
        player.seekTo(startMs + uiState.currentFrame * FrameExtractor.POSE_INTERVAL_MS)
    }

    // Follow playback, except while a correction gesture owns the frame.
    LaunchedEffect(playback.positionMs) {
        if (magnifierAt != null || uiState.sequentialMode) return@LaunchedEffect
        val frame = ((playback.positionMs - startMs) / FrameExtractor.POSE_INTERVAL_MS)
            .toInt()
            .coerceIn(0, uiState.frames.lastIndex)
        if (frame != uiState.currentFrame) editor.seekToFrame(frame)
    }

    // The magnifier needs real pixels, which the video surface will not hand
    // back, so the frame is decoded separately while a long press is active.
    // We never synchronously recycle a bitmap that Compose may still draw; only
    // an unobserved bitmap decoded on a cancelled effect is recycled directly.
    LaunchedEffect(magnifierAt != null, uiState.currentFrame) {
        if (magnifierAt == null) {
            loadedBitmap = null
            return@LaunchedEffect
        }
        val frameIndex = uiState.currentFrame
        if (loadedBitmap?.first != frameIndex) {
            val decoded = try {
                container.frameExtractor.frameBitmapAt(
                    videoPath,
                    startMs + frameIndex * FrameExtractor.POSE_INTERVAL_MS,
                )
            } catch (e: CancellationException) {
                throw e
            }
            if (decoded != null) {
                if (currentCoroutineContext().isActive) {
                    loadedBitmap = frameIndex to decoded
                } else {
                    decoded.recycle()
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { loadedBitmap = null }
    }

    fun moveSelectedTo(canvasPosition: Offset, stateSnapshot: PoseCorrectionState, sizeSnapshot: Size) {
        if (sizeSnapshot.width <= 0f || sizeSnapshot.height <= 0f) return
        val frame = stateSnapshot.currentFormFrame
        val imagePosition = SkeletonOverlay.canvasToImage(canvasPosition, sizeSnapshot, frame)
        editor.moveSelectedToImagePoint(imagePosition)
    }

    fun moveAllBy(canvasDelta: Offset, stateSnapshot: PoseCorrectionState, sizeSnapshot: Size) {
        if (sizeSnapshot.width <= 0f || sizeSnapshot.height <= 0f) return
        val frame = stateSnapshot.currentFormFrame
        if (frame.keyPoints.isEmpty()) return
        val origin = SkeletonOverlay.canvasToImage(Offset.Zero, sizeSnapshot, frame)
        val target = SkeletonOverlay.canvasToImage(canvasDelta, sizeSnapshot, frame)
        editor.moveAllByImageDelta(target - origin)
    }

    // A non-drag route to the same correction: step the selected joint by a
    // few dp per press, so a joint can be fixed without a precise drag.
    fun nudgeSelected(dx: Float, dy: Float) {
        val key = uiState.selectedLandmark ?: return
        val frame = uiState.currentFormFrame
        val point = frame.keyPoints[key] ?: return
        if (videoSize == Size.Zero) return
        val step = with(density) { NUDGE_STEP.toPx() }
        val current = SkeletonOverlay.scalePoint(point, videoSize, frame)
        moveSelectedTo(current + Offset(dx * step, dy * step), uiState, videoSize)
    }

    fun seekToFrame(frame: Int) {
        val clamped = frame.coerceIn(0, uiState.frames.lastIndex)
        editor.seekToFrame(clamped)
        player.seekTo(startMs + clamped * FrameExtractor.POSE_INTERVAL_MS)
    }

    fun applyAndExit() {
        val result = editor.applyCorrections()
        if (result == null) {
            onBack()
        } else {
            workbench.analysis = result
            onApplied()
        }
    }

    fun leave() {
        when (editor.handleBack()) {
            BackAction.DISMISSED_SEQUENTIAL -> Unit
            BackAction.CONFIRM_DISCARD -> confirmDiscard = true
            BackAction.NAVIGATE_BACK -> onBack()
        }
    }

    BackHandler(enabled = uiState.sequentialMode || uiState.hasCorrections) { leave() }

    val latestState by rememberUpdatedState(uiState)
    val latestVideoSize by rememberUpdatedState(videoSize)
    val latestDensity by rememberUpdatedState(density)
    val latestPlayer by rememberUpdatedState(player)

    val targetAngles = remember(
        uiState.currentFrame,
        uiState.frames.size,
        workbench.throwType,
        workbench.phaseFrameIndices,
        workbench.proPhaseAngles,
    ) {
        SkeletonOverlay.resolvePhaseTargets(
            frameIndex = uiState.currentFrame,
            frameCount = uiState.frames.size,
            throwType = workbench.throwType,
            phaseFrameIndices = workbench.phaseFrameIndices,
            proPhaseAngles = workbench.proPhaseAngles,
        )
    }

    Scaffold(
        topBar = {
            AppTopBar(title = "Correct pose", onBack = { leave() }) {
                if (!uiState.sequentialMode) {
                    TextButton(onClick = { applyAndExit() }) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = AppColors.Good,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (!uiState.hasCorrections) {
                                "Done"
                            } else {
                                "Apply (${uiState.correctedFrames.size})"
                            },
                            color = AppColors.Good,
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            VideoWithControls(
                modifier = Modifier.weight(1f),
                video = { videoModifier ->
                    // Inside the stage, so a tap lands on the pixel the user aimed at
                    // even when the clip does not fill the pane.
                    VideoStage(
                        player = player,
                        modifier = videoModifier,
                        errorMessage = playback.errorMessage,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .onSizeChanged {
                                    videoSize = Size(it.width.toFloat(), it.height.toFloat())
                                }
                                .semantics {
                                    contentDescription = "Video frame with the detected pose. " +
                                        "Tap a joint, then drag it, or use Next joint and the arrow buttons."
                                }
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val pointerId = down.id
                                        try {
                                            val startState = latestState
                                            val startSize = latestVideoSize
                                            if (startSize.width <= 0f || startSize.height <= 0f) {
                                                waitForUpOrCancellation()
                                                return@awaitEachGesture
                                            }

                                            when {
                                                startState.sequentialMode -> {
                                                    val up = waitForUpOrCancellation()
                                                    if (up != null && !latestState.sequentialReview) {
                                                        val frame = latestState.currentFormFrame
                                                        val imgPos = SkeletonOverlay.canvasToImage(
                                                            down.position,
                                                            latestVideoSize,
                                                            frame,
                                                        )
                                                        editor.onSequentialTap(imgPos)
                                                    }
                                                }

                                                startState.moveAllMode -> {
                                                    var prev = down.position
                                                    while (true) {
                                                        val event = awaitPointerEvent()
                                                        val change = event.changes.firstOrNull { it.id == pointerId }
                                                            ?: break
                                                        if (!change.pressed) break
                                                        val delta = change.position - prev
                                                        prev = change.position
                                                        if (delta != Offset.Zero) {
                                                            change.consume()
                                                            moveAllBy(delta, latestState, latestVideoSize)
                                                        }
                                                    }
                                                }

                                                else -> {
                                                    var pointerUp = false
                                                    var dragStarted = false
                                                    var currentPos = down.position
                                                    val slop = viewConfiguration.touchSlop

                                                    val completedBeforeTimeout = withTimeoutOrNull(
                                                        viewConfiguration.longPressTimeoutMillis,
                                                    ) {
                                                        while (true) {
                                                            val event = awaitPointerEvent()
                                                            val change = event.changes.firstOrNull {
                                                                it.id == pointerId
                                                            }
                                                            if (change == null || !change.pressed) {
                                                                pointerUp = true
                                                                break
                                                            }
                                                            currentPos = change.position
                                                            if ((currentPos - down.position).getDistance() > slop) {
                                                                dragStarted = true
                                                                change.consume()
                                                                break
                                                            }
                                                        }
                                                        true
                                                    }

                                                    when {
                                                        pointerUp -> {
                                                            val nearest = SkeletonOverlay.nearestLandmark(
                                                                tapPoint = down.position,
                                                                canvasSize = latestVideoSize,
                                                                frame = latestState.currentFormFrame,
                                                                density = latestDensity,
                                                                threshold = JOINT_HIT_RADIUS,
                                                            )
                                                            editor.selectLandmark(nearest)
                                                        }

                                                        dragStarted -> {
                                                            if (latestState.selectedLandmark == null) {
                                                                val nearest = SkeletonOverlay.nearestLandmark(
                                                                    tapPoint = down.position,
                                                                    canvasSize = latestVideoSize,
                                                                    frame = latestState.currentFormFrame,
                                                                    density = latestDensity,
                                                                    threshold = JOINT_HIT_RADIUS,
                                                                )
                                                                editor.selectLandmark(nearest)
                                                            }
                                                            moveSelectedTo(currentPos, editor.state.value, latestVideoSize)
                                                            while (true) {
                                                                val event = awaitPointerEvent()
                                                                val change = event.changes.firstOrNull {
                                                                    it.id == pointerId
                                                                } ?: break
                                                                if (!change.pressed) break
                                                                change.consume()
                                                                moveSelectedTo(
                                                                    change.position,
                                                                    editor.state.value,
                                                                    latestVideoSize,
                                                                )
                                                            }
                                                        }

                                                        completedBeforeTimeout == null -> {
                                                            latestPlayer.pause()
                                                            val nearest = SkeletonOverlay.nearestLandmark(
                                                                tapPoint = down.position,
                                                                canvasSize = latestVideoSize,
                                                                frame = latestState.currentFormFrame,
                                                                density = latestDensity,
                                                                threshold = JOINT_HIT_RADIUS,
                                                            )
                                                            editor.selectLandmark(nearest)
                                                            magnifierAt = currentPos
                                                            while (true) {
                                                                val event = awaitPointerEvent()
                                                                val change = event.changes.firstOrNull {
                                                                    it.id == pointerId
                                                                } ?: break
                                                                if (!change.pressed) break
                                                                change.consume()
                                                                magnifierAt = change.position
                                                                moveSelectedTo(
                                                                    change.position,
                                                                    editor.state.value,
                                                                    latestVideoSize,
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        } finally {
                                            magnifierAt = null
                                        }
                                    }
                                },
                        ) {
                            val frame = uiState.displayedFrame
                            Canvas(Modifier.fillMaxSize()) {
                                with(SkeletonOverlay) {
                                    if (!uiState.sequentialMode || uiState.sequentialReview) {
                                        drawSkeleton(
                                            frame = frame,
                                            interactive = true,
                                            selectedLandmark = uiState.selectedLandmark,
                                            isLeftHanded = workbench.isLeftHanded,
                                            throwType = workbench.throwType,
                                            targetAngles = targetAngles,
                                            labelPaint = labelPaint,
                                        )
                                    }
                                }

                                if (uiState.sequentialMode) {
                                    for ((_, position) in uiState.sequentialPlacements) {
                                        val center = SkeletonOverlay.scalePoint(position, size, frame)
                                        drawCircle(AppColors.Good, radius = 7.dp.toPx(), center = center)
                                        drawCircle(
                                            Color.White,
                                            radius = 7.dp.toPx(),
                                            center = center,
                                            style = Stroke(width = 2.dp.toPx()),
                                        )
                                    }
                                }
                            }

                            val magnifier = magnifierAt
                            val bitmap = loadedBitmap
                                ?.takeIf { it.first == uiState.currentFrame }
                                ?.second
                            if (magnifier != null && bitmap != null && !bitmap.isRecycled) {
                                val loupeSizePx = with(density) { MAGNIFIER_SIZE.toPx() }
                                val maxX = (videoSize.width - loupeSizePx).coerceAtLeast(0f)
                                val maxY = (videoSize.height - loupeSizePx).coerceAtLeast(0f)
                                val desiredX = (magnifier.x - loupeSizePx / 2f).coerceIn(0f, maxX)
                                val desiredY = (magnifier.y - with(density) { 180.dp.toPx() })
                                    .coerceIn(0f, maxY)
                                Magnifier(
                                    bitmap = bitmap,
                                    focus = magnifier,
                                    canvasSize = videoSize,
                                    offsetPx = IntOffset(desiredX.roundToInt(), desiredY.roundToInt()),
                                )
                            }
                        }
                    }
                },
                controls = {
                    if (uiState.sequentialMode) {
                        SequentialBanner(
                            step = uiState.sequentialStep,
                            isReview = uiState.sequentialReview,
                            placements = uiState.sequentialPlacements.keys,
                            onRedoStep = { editor.redoSequentialStep(it) },
                            onCommit = { editor.commitSequential() },
                            onCancel = { editor.discardSequential() },
                        )
                    } else {
                        FrameScrubber(
                            currentFrame = uiState.currentFrame,
                            frameCount = uiState.frames.size,
                            correctedFrames = uiState.correctedFrames,
                            onSeek = { seekToFrame(it) },
                        )

                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { seekToFrame(uiState.currentFrame - 1) }) {
                                Icon(Icons.Default.SkipPrevious, contentDescription = "Previous frame")
                            }
                            IconButton(onClick = { seekToFrame(uiState.currentFrame + 1) }) {
                                Icon(Icons.Default.SkipNext, contentDescription = "Next frame")
                            }
                            FilterChip(
                                selected = uiState.moveAllMode,
                                onClick = { editor.toggleMoveAllMode() },
                                label = { Text("Move all") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.OpenWith,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                            )
                            OutlinedButton(
                                onClick = {
                                    player.pause()
                                    editor.startSequential()
                                },
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Re-place all")
                            }
                        }

                        if (!uiState.moveAllMode) {
                            JointNudgeRow(
                                selectedLabel = uiState.selectedLandmark?.let(::landmarkLabel),
                                onSelectNext = {
                                    editor.selectNextLandmark(SkeletonOverlay.ADJUSTABLE_LANDMARKS)
                                },
                                onNudge = { dx, dy -> nudgeSelected(dx, dy) },
                            )
                        }

                        val selectedKey = uiState.selectedLandmark
                        Text(
                            text = when {
                                uiState.moveAllMode ->
                                    "Drag anywhere to move the whole skeleton onto the thrower."
                                selectedKey != null ->
                                    "Drag ${landmarkLabel(selectedKey)} or use the arrows. " +
                                        "Long-press for a magnified view."
                                else ->
                                    "Tap a joint or choose Next joint, then drag or use the arrows. " +
                                        "Long-press to zoom."
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                },
            )
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard corrections?") },
            text = {
                Text(
                    "You corrected ${uiState.correctedFrames.size} " +
                        (if (uiState.correctedFrames.size == 1) "frame" else "frames") +
                        ". Leaving now keeps the original pose.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = false
                        onBack()
                    },
                ) {
                    Text("Discard", color = AppColors.Bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") }
            },
        )
    }
}

@Composable
private fun Magnifier(
    bitmap: Bitmap,
    focus: Offset,
    canvasSize: Size,
    offsetPx: IntOffset,
) {
    if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

    Box(
        modifier = Modifier
            .offset { offsetPx }
            .size(MAGNIFIER_SIZE)
            .background(Color.Black, CircleShape)
            .border(2.dp, AppColors.Accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val crop = computeMagnifierCrop(
                focusX = focus.x,
                focusY = focus.y,
                canvasWidth = canvasSize.width,
                canvasHeight = canvasSize.height,
                bitmapWidth = bitmap.width,
                bitmapHeight = bitmap.height,
                dstWidth = size.width,
                dstHeight = size.height,
                zoom = 2.5f,
            ) ?: return@Canvas

            drawImage(
                image = imageBitmap,
                srcOffset = IntOffset(crop.srcX, crop.srcY),
                srcSize = IntSize(crop.srcWidth, crop.srcHeight),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            )

            // Crosshair at the exact point being placed, even near edges.
            drawLine(
                AppColors.Accent,
                start = Offset(crop.crosshairX - 12f, crop.crosshairY),
                end = Offset(crop.crosshairX + 12f, crop.crosshairY),
                strokeWidth = 2f,
            )
            drawLine(
                AppColors.Accent,
                start = Offset(crop.crosshairX, crop.crosshairY - 12f),
                end = Offset(crop.crosshairX, crop.crosshairY + 12f),
                strokeWidth = 2f,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SequentialBanner(
    step: Int,
    isReview: Boolean,
    placements: Set<String>,
    onRedoStep: (Int) -> Unit,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.Surface)
            .padding(16.dp),
    ) {
        if (!isReview) {
            val current = PLACEMENT_SEQUENCE[step.coerceIn(0, PLACEMENT_SEQUENCE.lastIndex)]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.TouchApp,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Tap the thrower's ${current.label.lowercase()}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Step ${step + 1} of ${PLACEMENT_SEQUENCE.size} · " +
                            "anatomical ${current.sideLabel} side",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        } else {
            Text(
                "Review the placements",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Tap a joint below to place it again, or keep these positions.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PLACEMENT_SEQUENCE.forEachIndexed { index, placement ->
                    AssistChip(
                        onClick = { onRedoStep(index) },
                        label = {
                            Text(placement.label, style = MaterialTheme.typography.labelSmall)
                        },
                        leadingIcon = if (placement.key in placements) {
                            {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = AppColors.Good,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row {
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                    Text("Discard")
                }
                Spacer(Modifier.width(12.dp))
                Button(onClick = onCommit, modifier = Modifier.weight(1f)) {
                    Text("Keep placements")
                }
            }
        }
    }
}

/** The frame strip, with a tick on every frame the user has corrected. */
@Composable
private fun FrameScrubber(
    currentFrame: Int,
    frameCount: Int,
    correctedFrames: List<Int>,
    onSeek: (Int) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(12.dp),
        ) {
            if (frameCount <= 1) return@Canvas
            for (frame in correctedFrames) {
                val x = (frame.toFloat() / (frameCount - 1)) * size.width
                drawLine(
                    color = AppColors.Good,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 2f,
                )
            }
        }
        val maxFrame = (frameCount - 1).coerceAtLeast(1).toFloat()
        val targetValue = currentFrame.toFloat().coerceIn(0f, maxFrame)
        val sliderState = remember(maxFrame) { SliderState(targetValue, 0, 0f..maxFrame) }
        LaunchedEffect(targetValue, sliderState) {
            if (sliderState.value != targetValue) {
                sliderState.value = targetValue
            }
        }
        Slider(
            state = sliderState,
            onValueChange = { value ->
                sliderState.value = value
                onSeek(value.roundToInt())
            },
        )
        Text(
            "Frame ${currentFrame + 1} / $frameCount · ${correctedFrames.size} corrected",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
}

private fun landmarkLabel(key: String): String = key
    .removePrefix("PoseLandmarkType.")
    .replace(Regex("([A-Z])"), " $1")
    .trim()
    .lowercase()

/**
 * Selects a joint and steps it in four directions: the single-press route to
 * a correction that otherwise needs a drag.
 */
@Composable
private fun JointNudgeRow(
    selectedLabel: String?,
    onSelectNext: () -> Unit,
    onNudge: (dx: Float, dy: Float) -> Unit,
) {
    val enabled = selectedLabel != null
    val joint = selectedLabel ?: "joint"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onSelectNext) {
            Text(if (enabled) "Next joint" else "Select a joint")
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { onNudge(-1f, 0f) }, enabled = enabled) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Move $joint left")
        }
        IconButton(onClick = { onNudge(0f, -1f) }, enabled = enabled) {
            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Move $joint up")
        }
        IconButton(onClick = { onNudge(0f, 1f) }, enabled = enabled) {
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Move $joint down")
        }
        IconButton(onClick = { onNudge(1f, 0f) }, enabled = enabled) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Move $joint right")
        }
    }
}

/** How far a tap may land from a joint and still select it: a 56dp target. */
private val JOINT_HIT_RADIUS = SkeletonOverlay.DEFAULT_HIT_RADIUS

/** How far one arrow press moves the selected joint. */
private val NUDGE_STEP = 2.dp

private val MAGNIFIER_SIZE = 140.dp
