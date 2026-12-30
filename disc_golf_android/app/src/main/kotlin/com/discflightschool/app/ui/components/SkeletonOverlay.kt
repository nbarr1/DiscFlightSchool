package com.discflightschool.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The pose skeleton drawn over a video frame.
 *
 * Limbs are coloured by how far their joint angle is from the target for the
 * current throw phase (or the disc golf ideal when no pro is selected), so a
 * glance says which part of the throw is off. In correction mode the adjustable
 * joints are ringed by how much the detector trusted them — a landmark it was
 * unsure of is exactly the one worth dragging.
 */
object SkeletonOverlay {

    /** Default touch hit radius around an adjustable joint (56dp diameter target). */
    val DEFAULT_HIT_RADIUS: Dp = 28.dp

    /** The 12 landmarks that can be adjusted by hand. */
    val ADJUSTABLE_LANDMARKS = listOf(
        "PoseLandmarkType.rightShoulder",
        "PoseLandmarkType.leftShoulder",
        "PoseLandmarkType.rightElbow",
        "PoseLandmarkType.leftElbow",
        "PoseLandmarkType.rightWrist",
        "PoseLandmarkType.leftWrist",
        "PoseLandmarkType.rightHip",
        "PoseLandmarkType.leftHip",
        "PoseLandmarkType.rightKnee",
        "PoseLandmarkType.leftKnee",
        "PoseLandmarkType.rightAnkle",
        "PoseLandmarkType.leftAnkle",
    )

    /** Fallback target angles for a sound disc golf throw, in degrees. */
    internal val IDEAL_ANGLES = mapOf(
        "rightElbowAngle" to 120.0,
        "leftElbowAngle" to 140.0,
        "rightShoulderAngle" to 100.0,
        "leftShoulderAngle" to 100.0,
        "rightKneeAngle" to 160.0,
        "leftKneeAngle" to 160.0,
        "spineAngle" to 85.0,
    )

    private data class LimbGroup(val bones: List<Pair<String, String>>, val angleKey: String)

    private val LIMB_GROUPS = listOf(
        LimbGroup(
            bones = listOf(
                "PoseLandmarkType.rightShoulder" to "PoseLandmarkType.rightElbow",
                "PoseLandmarkType.rightElbow" to "PoseLandmarkType.rightWrist",
            ),
            angleKey = "rightElbowAngle",
        ),
        LimbGroup(
            bones = listOf(
                "PoseLandmarkType.leftShoulder" to "PoseLandmarkType.leftElbow",
                "PoseLandmarkType.leftElbow" to "PoseLandmarkType.leftWrist",
            ),
            angleKey = "leftElbowAngle",
        ),
        LimbGroup(
            bones = listOf(
                "PoseLandmarkType.rightHip" to "PoseLandmarkType.rightKnee",
                "PoseLandmarkType.rightKnee" to "PoseLandmarkType.rightAnkle",
            ),
            angleKey = "rightKneeAngle",
        ),
        LimbGroup(
            bones = listOf(
                "PoseLandmarkType.leftHip" to "PoseLandmarkType.leftKnee",
                "PoseLandmarkType.leftKnee" to "PoseLandmarkType.leftAnkle",
            ),
            angleKey = "leftKneeAngle",
        ),
        LimbGroup(
            bones = listOf(
                "PoseLandmarkType.leftShoulder" to "PoseLandmarkType.rightShoulder",
                "PoseLandmarkType.leftShoulder" to "PoseLandmarkType.leftHip",
                "PoseLandmarkType.rightShoulder" to "PoseLandmarkType.rightHip",
                "PoseLandmarkType.leftHip" to "PoseLandmarkType.rightHip",
            ),
            angleKey = "spineAngle",
        ),
    )

    internal data class AngleLabel(val vertexKey: String, val angleKey: String)

    /**
     * Map a physical body-side angle key from [LIMB_GROUPS] into the mirrored
     * right-handed angle space stored on [FormFrame.angles].
     */
    internal fun limbAngleKey(physicalRightSideKey: String, isLeftHanded: Boolean): String {
        if (!isLeftHanded) return physicalRightSideKey
        return when {
            physicalRightSideKey.startsWith("right") -> "left" + physicalRightSideKey.substring(5)
            physicalRightSideKey.startsWith("left") -> "right" + physicalRightSideKey.substring(4)
            else -> physicalRightSideKey
        }
    }

    /**
     * Angle callouts attached to the physical throwing elbow, throwing shoulder,
     * and lead knee, reading their corresponding mirrored keys in [FormFrame.angles].
     */
    internal fun angleLabelsFor(
        isLeftHanded: Boolean,
        throwType: String = ThrowTypes.BACKHAND,
    ): List<AngleLabel> {
        val isBackhand = throwType == ThrowTypes.BACKHAND
        val throwingElbowVertex =
            if (isLeftHanded) "PoseLandmarkType.leftElbow" else "PoseLandmarkType.rightElbow"
        val throwingShoulderVertex =
            if (isLeftHanded) "PoseLandmarkType.leftShoulder" else "PoseLandmarkType.rightShoulder"
        // Lead leg physical side: RHBH -> right, RHFH -> left, LHBH -> left, LHFH -> right (XOR).
        val leadKneeIsPhysicalRight = isBackhand != isLeftHanded
        val leadKneeVertex =
            if (leadKneeIsPhysicalRight) "PoseLandmarkType.rightKnee" else "PoseLandmarkType.leftKnee"
        // In mirrored (right-handed pro-baseline) angle space:
        // BH lead knee = rightKneeAngle, FH lead knee = leftKneeAngle.
        val leadKneeAngleKey = if (isBackhand) "rightKneeAngle" else "leftKneeAngle"

        return listOf(
            AngleLabel(throwingElbowVertex, "rightElbowAngle"),
            AngleLabel(throwingShoulderVertex, "rightShoulderAngle"),
            AngleLabel(leadKneeVertex, leadKneeAngleKey),
        )
    }

    /**
     * Resolve phase-specific target angles for [frameIndex], snapping to the
     * nearest marked phase (or fractional `[0, 1/3, 2/3, 1]` fallback when
     * unmarked), merged over [IDEAL_ANGLES].
     */
    fun resolvePhaseTargets(
        frameIndex: Int,
        frameCount: Int,
        throwType: String,
        phaseFrameIndices: Map<String, Int>,
        proPhaseAngles: Map<String, Map<String, Double>>,
    ): Map<String, Double> {
        if (proPhaseAngles.isEmpty() || frameCount <= 0) return IDEAL_ANGLES

        val phaseOrder = if (ProBaselineDatabase.PLANT in proPhaseAngles) {
            ProBaselineDatabase.markedPhaseNames(throwType)
        } else {
            ProBaselineDatabase.phaseNames(throwType)
        }
        val markedAnchors = phaseOrder
            .filter { it in phaseFrameIndices && !proPhaseAngles[it].isNullOrEmpty() }
            .map { phaseFrameIndices.getValue(it) to it }
            .sortedBy { it.first }

        val anchors: List<Pair<Int, String>> = if (markedAnchors.isNotEmpty()) {
            markedAnchors
        } else {
            val denom = (phaseOrder.size - 1).coerceAtLeast(1)
            val lastIndex = (frameCount - 1).coerceAtLeast(0)
            phaseOrder.mapIndexedNotNull { i, phase ->
                if (proPhaseAngles[phase].isNullOrEmpty()) return@mapIndexedNotNull null
                val t = i.toDouble() / denom
                (t * lastIndex).roundToInt().coerceIn(0, lastIndex) to phase
            }
        }
        if (anchors.isEmpty()) return IDEAL_ANGLES

        val clampedFrame = frameIndex.coerceIn(0, (frameCount - 1).coerceAtLeast(0))
        var nearest = anchors.first()
        var minDist = abs(clampedFrame - nearest.first)
        for (anchor in anchors.drop(1)) {
            val d = abs(clampedFrame - anchor.first)
            if (d < minDist) {
                minDist = d
                nearest = anchor
            }
        }

        val phaseTargets = proPhaseAngles[nearest.second]
            ?.filterValues { it.isFinite() }
            .orEmpty()
        return if (phaseTargets.isEmpty()) IDEAL_ANGLES else IDEAL_ANGLES + phaseTargets
    }

    /**
     * Map a landmark into canvas space.
     *
     * Landmarks arrive in whatever space the detector produced: pixels when the
     * frame's dimensions are known, normalized 0-1 for a hand-corrected frame,
     * and pixels against a 640-wide working frame when neither is recorded.
     */
    fun scalePoint(point: Vec2, canvasSize: Size, frame: FormFrame): Offset {
        val imageWidth = frame.imageWidth
        val imageHeight = frame.imageHeight

        if (imageWidth != null && imageHeight != null && imageWidth > 0 && imageHeight > 0) {
            return Offset(
                (point.x * canvasSize.width / imageWidth).toFloat(),
                (point.y * canvasSize.height / imageHeight).toFloat(),
            )
        }
        if (point.x <= 1.0 && point.y <= 1.0) {
            return Offset(
                (point.x * canvasSize.width).toFloat(),
                (point.y * canvasSize.height).toFloat(),
            )
        }
        return Offset(
            (point.x * canvasSize.width / 640).toFloat(),
            (point.y * canvasSize.height / 640).toFloat(),
        )
    }

    /** Convert canvas coordinates back into the frame's own space. */
    fun canvasToImage(canvasPoint: Offset, canvasSize: Size, frame: FormFrame): Vec2 {
        if (canvasSize.width <= 0f || canvasSize.height <= 0f) {
            return Vec2(0.0, 0.0)
        }
        val imageWidth = frame.imageWidth
        val imageHeight = frame.imageHeight
        if (imageWidth != null && imageHeight != null && imageWidth > 0 && imageHeight > 0) {
            return Vec2(
                canvasPoint.x * imageWidth / canvasSize.width,
                canvasPoint.y * imageHeight / canvasSize.height,
            )
        }
        return Vec2(
            (canvasPoint.x / canvasSize.width).toDouble(),
            (canvasPoint.y / canvasSize.height).toDouble(),
        )
    }

    /**
     * The adjustable landmark nearest a tap, or null when nothing is within
     * [thresholdPx].
     */
    fun nearestLandmark(
        tapPoint: Offset,
        canvasSize: Size,
        frame: FormFrame,
        thresholdPx: Float,
    ): String? {
        var closest: String? = null
        var closestDistance = thresholdPx

        for (key in ADJUSTABLE_LANDMARKS) {
            val point = frame.keyPoints[key] ?: continue
            val distance = (scalePoint(point, canvasSize, frame) - tapPoint).getDistance()
            if (distance < closestDistance) {
                closestDistance = distance
                closest = key
            }
        }
        return closest
    }

    /** Density-aware overload defaulting to [DEFAULT_HIT_RADIUS]. */
    fun nearestLandmark(
        tapPoint: Offset,
        canvasSize: Size,
        frame: FormFrame,
        density: Density,
        threshold: Dp = DEFAULT_HIT_RADIUS,
    ): String? = nearestLandmark(
        tapPoint = tapPoint,
        canvasSize = canvasSize,
        frame = frame,
        thresholdPx = with(density) { threshold.toPx() },
    )

    /** Green through red, by how far an angle sits from its target. */
    fun angleColor(
        angleKey: String,
        angle: Double?,
        targetAngles: Map<String, Double> = IDEAL_ANGLES,
    ): Color {
        if (angle == null || !angle.isFinite()) return AppColors.Muted
        val ideal = targetAngles[angleKey]?.takeIf { it.isFinite() } ?: return AppColors.Accent
        val difference = abs(ProBaselineDatabase.comparableAngle(angleKey, angle) - ideal)
        return when {
            difference < 10.0 -> AppColors.Good
            difference < 25.0 -> AppColors.Warning
            else -> AppColors.Bad
        }
    }

    /**
     * The ring colour for an adjustable joint, by detector confidence.
     *
     * A frame with no confidence data was corrected by hand, and a correction
     * the user made is the most trustworthy landmark on screen.
     */
    fun confidenceColor(key: String, confidence: Map<String, Double>): Color {
        if (confidence.isEmpty()) return AppColors.Accent
        val value = confidence[key] ?: return AppColors.Bad
        return when {
            value >= 0.7 -> AppColors.Accent
            value >= 0.5 -> AppColors.Warning
            else -> AppColors.Bad
        }
    }

    internal fun newAngleLabelPaint(): android.graphics.Paint = android.graphics.Paint().apply {
        isAntiAlias = true
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    /** Draw the skeleton for [frame] across the whole draw scope. */
    fun DrawScope.drawSkeleton(
        frame: FormFrame,
        interactive: Boolean = false,
        selectedLandmark: String? = null,
        isLeftHanded: Boolean = false,
        throwType: String = ThrowTypes.BACKHAND,
        targetAngles: Map<String, Double> = IDEAL_ANGLES,
        labelPaint: android.graphics.Paint? = null,
    ) {
        if (frame.keyPoints.isEmpty()) return

        for (group in LIMB_GROUPS) {
            val angleKey = limbAngleKey(group.angleKey, isLeftHanded)
            val color = angleColor(angleKey, frame.angles[angleKey], targetAngles)
            for ((startKey, endKey) in group.bones) {
                val start = frame.keyPoints[startKey] ?: continue
                val end = frame.keyPoints[endKey] ?: continue
                drawLine(
                    color = color.copy(alpha = 0.8f),
                    start = scalePoint(start, size, frame),
                    end = scalePoint(end, size, frame),
                    strokeWidth = 2.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }

        for ((key, point) in frame.keyPoints) {
            val center = scalePoint(point, size, frame)
            if (interactive && key in ADJUSTABLE_LANDMARKS) {
                if (key == selectedLandmark) {
                    drawCircle(Color.Yellow.copy(alpha = 0.25f), radius = 12.dp.toPx(), center = center)
                    drawCircle(Color.Yellow, radius = 8.dp.toPx(), center = center)
                    drawCircle(
                        Color.Black,
                        radius = 8.dp.toPx(),
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                } else {
                    drawCircle(Color.White, radius = 6.dp.toPx(), center = center)
                    drawCircle(
                        confidenceColor(key, frame.landmarkConf),
                        radius = 6.dp.toPx(),
                        center = center,
                        style = Stroke(width = 2.dp.toPx()),
                    )
                }
            } else {
                drawCircle(Color.White, radius = 3.5.dp.toPx(), center = center)
                drawCircle(
                    Color.Black.copy(alpha = 0.5f),
                    radius = 3.5.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }

        drawAngleLabels(
            frame = frame,
            isLeftHanded = isLeftHanded,
            throwType = throwType,
            targetAngles = targetAngles,
            labelPaint = labelPaint,
        )
    }

    private fun DrawScope.drawAngleLabels(
        frame: FormFrame,
        isLeftHanded: Boolean,
        throwType: String,
        targetAngles: Map<String, Double>,
        labelPaint: android.graphics.Paint?,
    ) {
        val textSize = 11.sp.toPx()
        val paint = labelPaint ?: newAngleLabelPaint()
        paint.textSize = textSize

        for (label in angleLabelsFor(isLeftHanded, throwType)) {
            val vertex = frame.keyPoints[label.vertexKey] ?: continue
            val angle = frame.angles[label.angleKey] ?: continue
            if (!angle.isFinite()) continue

            val position = scalePoint(vertex, size, frame) + Offset(10f, -14f)
            val color = angleColor(label.angleKey, angle, targetAngles)
            val text = "${angle.toInt()}°"

            paint.color = color.toArgb()
            val textWidth = paint.measureText(text)

            drawRoundRect(
                color = Color.Black.copy(alpha = 0.7f),
                topLeft = Offset(position.x - 3f, position.y - textSize),
                size = Size(textWidth + 6f, textSize + 6f),
                cornerRadius = CornerRadius(4f, 4f),
            )

            drawContext.canvas.nativeCanvas.drawText(text, position.x, position.y, paint)
        }
    }
}

/** The skeleton for one frame, sized to fill its box. */
@Composable
fun SkeletonCanvas(
    frame: FormFrame,
    modifier: Modifier = Modifier,
    interactive: Boolean = false,
    selectedLandmark: String? = null,
    isLeftHanded: Boolean = false,
    throwType: String = ThrowTypes.BACKHAND,
    targetAngles: Map<String, Double> = SkeletonOverlay.IDEAL_ANGLES,
) {
    val labelPaint = remember { SkeletonOverlay.newAngleLabelPaint() }
    Canvas(modifier) {
        with(SkeletonOverlay) {
            drawSkeleton(
                frame = frame,
                interactive = interactive,
                selectedLandmark = selectedLandmark,
                isLeftHanded = isLeftHanded,
                throwType = throwType,
                targetAngles = targetAngles,
                labelPaint = labelPaint,
            )
        }
    }
}
