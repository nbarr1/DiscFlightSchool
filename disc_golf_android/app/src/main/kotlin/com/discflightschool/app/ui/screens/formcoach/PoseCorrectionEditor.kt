package com.discflightschool.app.ui.screens.formcoach

import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.math.AngleCalculator
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.FormFrame
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One step of the guided re-placement, in the order the joints are asked for. */
internal data class PlacementStep(
    val key: String,
    val label: String,
    val sideLabel: String,
)

internal val PLACEMENT_SEQUENCE: List<PlacementStep> = listOf(
    PlacementStep("PoseLandmarkType.rightShoulder", "Right shoulder", "right"),
    PlacementStep("PoseLandmarkType.leftShoulder", "Left shoulder", "left"),
    PlacementStep("PoseLandmarkType.rightElbow", "Right elbow", "right"),
    PlacementStep("PoseLandmarkType.leftElbow", "Left elbow", "left"),
    PlacementStep("PoseLandmarkType.rightWrist", "Right wrist", "right"),
    PlacementStep("PoseLandmarkType.leftWrist", "Left wrist", "left"),
    PlacementStep("PoseLandmarkType.rightHip", "Right hip", "right"),
    PlacementStep("PoseLandmarkType.leftHip", "Left hip", "left"),
    PlacementStep("PoseLandmarkType.rightKnee", "Right knee", "right"),
    PlacementStep("PoseLandmarkType.leftKnee", "Left knee", "left"),
    PlacementStep("PoseLandmarkType.rightAnkle", "Right ankle", "right"),
    PlacementStep("PoseLandmarkType.leftAnkle", "Left ankle", "left"),
)

enum class BackAction {
    DISMISSED_SEQUENTIAL,
    CONFIRM_DISCARD,
    NAVIGATE_BACK,
}

/** Immutable snapshot of pose correction editing state. */
data class PoseCorrectionState(
    val frames: List<FormFrame>,
    val currentFrame: Int = 0,
    val selectedLandmark: String? = null,
    val moveAllMode: Boolean = false,
    val sequentialMode: Boolean = false,
    val sequentialStep: Int = 0,
    val sequentialReview: Boolean = false,
    val sequentialPlacements: Map<String, Vec2> = emptyMap(),
    val corrections: Map<String, Map<Int, Vec2>> = emptyMap(),
    val correctedFrames: List<Int> = emptyList(),
    internal val nonRigidAnchors: Map<String, Set<Int>> = emptyMap(),
) {
    val hasCorrections: Boolean get() = corrections.isNotEmpty()
    val currentFormFrame: FormFrame get() = frames[currentFrame]

    /**
     * Frame displayed on the overlay. During sequential review, previews
     * [sequentialPlacements] without mutating [frames] or [corrections] until
     * the user explicitly commits.
     */
    val displayedFrame: FormFrame
        get() = if (sequentialMode && sequentialReview && sequentialPlacements.isNotEmpty()) {
            currentFormFrame.withKeyPoints(sequentialPlacements)
        } else {
            currentFormFrame
        }
}

/**
 * Pure-Kotlin state holder for hand-correcting detected pose landmarks.
 *
 * All transitions produce immutable [PoseCorrectionState] snapshots on [state]
 * without touching the original [FormAnalysis] until [applyCorrections] returns
 * the interpolated result.
 */
class PoseCorrectionEditor(
    private val source: FormAnalysis,
    initialFrame: Int = 0,
    private val isLeftHanded: Boolean = false,
    private val recalculateAngles: (
        frame: FormFrame,
        isLeftHanded: Boolean,
        editedLandmarks: Set<String>,
        rigidTranslation: Boolean,
    ) -> FormFrame,
) {
    private val _state = MutableStateFlow(
        PoseCorrectionState(
            frames = source.deepCopy().frames,
            currentFrame = initialFrame.coerceIn(0, (source.frames.size - 1).coerceAtLeast(0)),
        ),
    )
    val state: StateFlow<PoseCorrectionState> = _state.asStateFlow()

    fun seekToFrame(index: Int) {
        _state.update { current ->
            if (current.frames.isEmpty()) return@update current
            val clamped = index.coerceIn(0, current.frames.lastIndex)
            if (clamped == current.currentFrame) current else current.copy(currentFrame = clamped)
        }
    }

    fun selectLandmark(key: String?) {
        _state.update { it.copy(selectedLandmark = key) }
    }

    fun selectNextLandmark(adjustableOrder: List<String>) {
        _state.update { current ->
            val frame = current.frames.getOrNull(current.currentFrame) ?: return@update current
            val present = adjustableOrder.filter { it in frame.keyPoints }
            if (present.isEmpty()) return@update current
            val nextIndex = (present.indexOf(current.selectedLandmark) + 1) % present.size
            current.copy(selectedLandmark = present[nextIndex])
        }
    }

    fun toggleMoveAllMode() {
        _state.update { it.copy(moveAllMode = !it.moveAllMode) }
    }

    fun moveSelectedToImagePoint(imagePosition: Vec2) {
        _state.update { current ->
            val key = current.selectedLandmark ?: return@update current
            val frameIndex = current.currentFrame
            val frame = current.frames.getOrNull(frameIndex) ?: return@update current

            val updatedFrame = recalculateAngles(
                frame.withKeyPoint(key, imagePosition),
                isLeftHanded,
                setOf(key),
                false,
            )
            val updatedFrames = current.frames.toMutableList().apply { set(frameIndex, updatedFrame) }
            val updatedCorrections = current.corrections.withAnchor(key, frameIndex, imagePosition)
            val updatedNonRigid = current.nonRigidAnchors.withNonRigidFrame(key, frameIndex)
            val updatedCorrectedFrames = if (frameIndex in current.correctedFrames) {
                current.correctedFrames
            } else {
                current.correctedFrames + frameIndex
            }
            current.copy(
                frames = updatedFrames,
                corrections = updatedCorrections,
                correctedFrames = updatedCorrectedFrames,
                nonRigidAnchors = updatedNonRigid,
            )
        }
    }

    fun moveAllByImageDelta(delta: Vec2) {
        _state.update { current ->
            val frameIndex = current.currentFrame
            val frame = current.frames.getOrNull(frameIndex) ?: return@update current
            if (frame.keyPoints.isEmpty()) return@update current

            val movedPoints = frame.keyPoints.mapValues { (_, point) -> point + delta }
            var updatedCorrections = current.corrections
            for ((key, moved) in movedPoints) {
                updatedCorrections = updatedCorrections.withAnchor(key, frameIndex, moved)
            }
            val updatedFrame = recalculateAngles(
                frame.withKeyPoints(movedPoints),
                isLeftHanded,
                emptySet(),
                true,
            )
            val updatedFrames = current.frames.toMutableList().apply { set(frameIndex, updatedFrame) }
            val updatedCorrectedFrames = if (frameIndex in current.correctedFrames) {
                current.correctedFrames
            } else {
                current.correctedFrames + frameIndex
            }
            current.copy(
                frames = updatedFrames,
                corrections = updatedCorrections,
                correctedFrames = updatedCorrectedFrames,
            )
        }
    }

    fun startSequential() {
        _state.update {
            it.copy(
                sequentialMode = true,
                sequentialStep = 0,
                sequentialReview = false,
                sequentialPlacements = emptyMap(),
                moveAllMode = false,
                selectedLandmark = null,
            )
        }
    }

    fun onSequentialTap(imagePosition: Vec2) {
        _state.update { current ->
            if (!current.sequentialMode || current.sequentialReview) return@update current
            if (current.sequentialStep !in PLACEMENT_SEQUENCE.indices) return@update current
            val step = PLACEMENT_SEQUENCE[current.sequentialStep]
            val updatedPlacements = current.sequentialPlacements + (step.key to imagePosition)
            if (current.sequentialStep < PLACEMENT_SEQUENCE.lastIndex) {
                current.copy(
                    sequentialStep = current.sequentialStep + 1,
                    sequentialPlacements = updatedPlacements,
                )
            } else {
                // Enter review without mutating frames/corrections so Discard or Redo
                // leaves the underlying frame untouched.
                current.copy(
                    sequentialReview = true,
                    sequentialPlacements = updatedPlacements,
                )
            }
        }
    }

    fun redoSequentialStep(index: Int) {
        _state.update { current ->
            val clamped = index.coerceIn(0, PLACEMENT_SEQUENCE.lastIndex)
            val keysToRemove = PLACEMENT_SEQUENCE.subList(clamped, PLACEMENT_SEQUENCE.size)
                .map { it.key }
                .toSet()
            current.copy(
                sequentialStep = clamped,
                sequentialReview = false,
                sequentialPlacements = current.sequentialPlacements - keysToRemove,
            )
        }
    }

    fun commitSequential() {
        _state.update { current ->
            if (current.sequentialPlacements.isEmpty()) {
                return@update current.copy(
                    sequentialMode = false,
                    sequentialStep = 0,
                    sequentialReview = false,
                    sequentialPlacements = emptyMap(),
                )
            }
            val frameIndex = current.currentFrame
            val frame = current.frames.getOrNull(frameIndex) ?: return@update current
            var updatedCorrections = current.corrections
            var updatedNonRigid = current.nonRigidAnchors
            for ((key, position) in current.sequentialPlacements) {
                updatedCorrections = updatedCorrections.withAnchor(key, frameIndex, position)
                updatedNonRigid = updatedNonRigid.withNonRigidFrame(key, frameIndex)
            }
            val updatedFrame = recalculateAngles(
                frame.withKeyPoints(current.sequentialPlacements),
                isLeftHanded,
                current.sequentialPlacements.keys,
                false,
            )
            val updatedFrames = current.frames.toMutableList().apply { set(frameIndex, updatedFrame) }
            val updatedCorrectedFrames = if (frameIndex in current.correctedFrames) {
                current.correctedFrames
            } else {
                current.correctedFrames + frameIndex
            }
            current.copy(
                frames = updatedFrames,
                corrections = updatedCorrections,
                correctedFrames = updatedCorrectedFrames,
                nonRigidAnchors = updatedNonRigid,
                sequentialMode = false,
                sequentialStep = 0,
                sequentialReview = false,
                sequentialPlacements = emptyMap(),
            )
        }
    }

    fun discardSequential() {
        _state.update {
            it.copy(
                sequentialMode = false,
                sequentialStep = 0,
                sequentialReview = false,
                sequentialPlacements = emptyMap(),
            )
        }
    }

    fun handleBack(): BackAction {
        val current = _state.value
        return when {
            current.sequentialMode -> {
                discardSequential()
                BackAction.DISMISSED_SEQUENTIAL
            }
            current.hasCorrections -> BackAction.CONFIRM_DISCARD
            else -> BackAction.NAVIGATE_BACK
        }
    }

    /**
     * Interpolate every correction across the frames it spans, then recompute
     * the angles of the frames whose landmarks moved. Returns `null` when no
     * corrections have been recorded.
     */
    fun applyCorrections(): FormAnalysis? {
        val current = _state.value
        if (current.corrections.isEmpty()) return null

        val updatedFrames = current.frames.toMutableList()
        val changedFrames = sortedSetOf<Int>()
        val nonRigidByFrame = HashMap<Int, MutableSet<String>>()

        for ((landmark, anchors) in current.corrections) {
            if (anchors.isEmpty()) continue
            val interpolated = AngleCalculator.interpolateAnchors(anchors)
            val first = anchors.keys.min()
            val last = anchors.keys.max()
            val isNonRigidLandmark = !current.nonRigidAnchors[landmark].isNullOrEmpty()
            for (index in first..last) {
                val position = interpolated[index] ?: continue
                val frame = updatedFrames.getOrNull(index) ?: continue
                updatedFrames[index] = frame.withKeyPoint(landmark, position)
                changedFrames += index
                if (isNonRigidLandmark) {
                    nonRigidByFrame.getOrPut(index) { mutableSetOf() } += landmark
                }
            }
        }

        for (index in changedFrames) {
            val editedLandmarks = nonRigidByFrame[index].orEmpty()
            val rigidOnly = editedLandmarks.isEmpty()
            updatedFrames[index] = recalculateAngles(
                updatedFrames[index],
                isLeftHanded,
                editedLandmarks,
                rigidOnly,
            )
        }

        val finalFrames = updatedFrames.toList()
        _state.update { it.copy(frames = finalFrames) }
        return source.copy(frames = finalFrames)
    }
}

private fun Map<String, Map<Int, Vec2>>.withAnchor(
    landmark: String,
    frameIndex: Int,
    position: Vec2,
): Map<String, Map<Int, Vec2>> {
    val existing = this[landmark].orEmpty()
    return this + (landmark to (existing + (frameIndex to position)))
}

private fun Map<String, Set<Int>>.withNonRigidFrame(
    landmark: String,
    frameIndex: Int,
): Map<String, Set<Int>> {
    val existing = this[landmark].orEmpty()
    return this + (landmark to (existing + frameIndex))
}

/** Clamped bitmap crop and exact crosshair coordinates inside the magnifier loupe. */
internal data class MagnifierCrop(
    val srcX: Int,
    val srcY: Int,
    val srcWidth: Int,
    val srcHeight: Int,
    val crosshairX: Float,
    val crosshairY: Float,
)

/**
 * Compute a strictly in-bounds source crop and matching crosshair position for
 * the magnifier loupe, ensuring `srcX + srcWidth <= bitmapWidth` and
 * `srcY + srcHeight <= bitmapHeight` even when focused on the frame edges.
 */
internal fun computeMagnifierCrop(
    focusX: Float,
    focusY: Float,
    canvasWidth: Float,
    canvasHeight: Float,
    bitmapWidth: Int,
    bitmapHeight: Int,
    dstWidth: Float,
    dstHeight: Float,
    zoom: Float = 2.5f,
): MagnifierCrop? {
    if (canvasWidth <= 0f || canvasHeight <= 0f ||
        bitmapWidth <= 0 || bitmapHeight <= 0 ||
        dstWidth <= 0f || dstHeight <= 0f ||
        !zoom.isFinite() || zoom <= 0f
    ) {
        return null
    }

    val sourceX = (focusX / canvasWidth).coerceIn(0f, 1f) * bitmapWidth
    val sourceY = (focusY / canvasHeight).coerceIn(0f, 1f) * bitmapHeight

    val srcWidth = (dstWidth / zoom).roundToInt().coerceIn(1, bitmapWidth)
    val srcHeight = (dstHeight / zoom).roundToInt().coerceIn(1, bitmapHeight)

    val maxSrcX = (bitmapWidth - srcWidth).coerceAtLeast(0)
    val maxSrcY = (bitmapHeight - srcHeight).coerceAtLeast(0)
    val srcX = (sourceX - srcWidth / 2f).roundToInt().coerceIn(0, maxSrcX)
    val srcY = (sourceY - srcHeight / 2f).roundToInt().coerceIn(0, maxSrcY)

    val crosshairX = (((sourceX - srcX) / srcWidth) * dstWidth).coerceIn(0f, dstWidth)
    val crosshairY = (((sourceY - srcY) / srcHeight) * dstHeight).coerceIn(0f, dstHeight)

    return MagnifierCrop(
        srcX = srcX,
        srcY = srcY,
        srcWidth = srcWidth,
        srcHeight = srcHeight,
        crosshairX = crosshairX,
        crosshairY = crosshairY,
    )
}
