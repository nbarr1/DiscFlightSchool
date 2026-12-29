package com.discflightschool.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.discflightschool.app.ui.Formatting
import com.discflightschool.app.ui.theme.AppColors
import kotlin.math.roundToInt

/** A pro reference angle plotted on the waveform, at the frame it was measured. */
data class PhaseMarker(
    /** Position along the clip, 0-1. */
    val t: Double,
    val angle: Double,
    val label: String,
)

/** Vertical plot bounds across finite angle samples and markers. */
internal data class WaveformRange(val min: Double, val max: Double) {
    val span: Double get() = max - min
}

/**
 * One joint angle across the whole throw, with the current frame marked.
 *
 * Non-finite entries (such as `Double.NaN` on frames where the joint was not
 * detected) are rendered as gaps rather than zero-degree cliffs. Tapping or
 * dragging scrubs the video to that frame. TalkBack reads the angle's range
 * and current value, and offers the phase markers as actions, so seeking does
 * not depend on touching the plot.
 */
@Composable
fun AngleWaveform(
    angleData: List<Double>,
    currentFrame: Int,
    modifier: Modifier = Modifier,
    label: String = "Angle",
    phaseMarkers: List<PhaseMarker> = emptyList(),
    onSeekToFraction: ((Double) -> Unit)? = null,
) {
    val currentOnSeek by rememberUpdatedState(onSeekToFraction)
    val trace = remember { Path() }
    val fill = remember { Path() }
    val labelPaint = remember {
        android.graphics.Paint().apply {
            color = AppColors.Good.toArgb()
            isAntiAlias = true
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
    }

    Canvas(
        modifier = modifier
            .semantics {
                contentDescription = waveformDescription(label, angleData, currentFrame)
                val seek = currentOnSeek
                if (seek != null) {
                    customActions = listOf(
                        CustomAccessibilityAction("Go to the start") {
                            seek(0.0)
                            true
                        },
                    ) + phaseMarkers.filter { it.t.isFinite() }.map { marker ->
                        CustomAccessibilityAction("Go to ${marker.label}") {
                            seek(marker.t.coerceIn(0.0, 1.0))
                            true
                        }
                    }
                }
            }
            .then(
                if (onSeekToFraction == null) {
                    Modifier
                } else {
                    Modifier
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                if (size.width <= 0) return@detectTapGestures
                                currentOnSeek?.invoke(
                                    (offset.x / size.width).toDouble().coerceIn(0.0, 1.0),
                                )
                            }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                if (size.width <= 0) return@detectHorizontalDragGestures
                                currentOnSeek?.invoke(
                                    (change.position.x / size.width).toDouble().coerceIn(0.0, 1.0),
                                )
                            }
                        }
                },
            ),
    ) {
        if (angleData.isEmpty() || size.width <= 0f || size.height <= 0f) return@Canvas

        val range = waveformRange(angleData, phaseMarkers) ?: return@Canvas

        fun xFor(index: Int) =
            if (angleData.size == 1) size.width / 2f else (index.toFloat() / (angleData.size - 1)) * size.width

        fun yFor(value: Double) =
            size.height - ((value - range.min) / range.span).toFloat() * size.height

        // Grid first, so the trace sits on top of it.
        for (i in 0..4) {
            val y = (i / 4f) * size.height
            drawLine(
                color = AppColors.Muted.copy(alpha = 0.3f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 1f,
            )
        }

        val strokeWidthPx = 2.dp.toPx()
        val isolatedDotRadius = 3.dp.toPx()
        for (segment in finiteSegments(angleData)) {
            if (segment.first == segment.last) {
                val index = segment.first
                drawCircle(
                    color = AppColors.FlightTracker,
                    radius = isolatedDotRadius,
                    center = Offset(xFor(index), yFor(angleData[index])),
                )
            } else {
                trace.reset()
                fill.reset()
                for (index in segment) {
                    val x = xFor(index)
                    val y = yFor(angleData[index])
                    if (index == segment.first) {
                        trace.moveTo(x, y)
                        fill.moveTo(x, size.height)
                        fill.lineTo(x, y)
                    } else {
                        trace.lineTo(x, y)
                        fill.lineTo(x, y)
                    }
                }
                fill.lineTo(xFor(segment.last), size.height)
                fill.close()

                drawPath(fill, AppColors.FlightTracker.copy(alpha = 0.2f))
                drawPath(trace, AppColors.FlightTracker, style = Stroke(width = strokeWidthPx))
            }
        }

        val frameX = xFor(currentFrame.coerceIn(0, angleData.size - 1))
        drawLine(
            color = AppColors.Bad,
            start = Offset(frameX, 0f),
            end = Offset(frameX, size.height),
            strokeWidth = strokeWidthPx,
        )

        if (phaseMarkers.isNotEmpty()) {
            val textSize = 9.sp.toPx()
            labelPaint.textSize = textSize

            for (marker in phaseMarkers) {
                if (!marker.angle.isFinite() || !marker.t.isFinite()) continue
                val markerX = (marker.t.coerceIn(0.0, 1.0) * size.width).toFloat()
                val markerY = yFor(marker.angle)

                drawCircle(AppColors.Good, radius = 5.dp.toPx(), center = Offset(markerX, markerY))
                drawCircle(
                    Color.White,
                    radius = 5.dp.toPx(),
                    center = Offset(markerX, markerY),
                    style = Stroke(width = 1.5f),
                )

                val labelWidth = labelPaint.measureText(marker.label)
                val labelX = clampedLabelX(markerX, labelWidth, size.width)
                val labelY = (markerY + textSize + 4f).coerceIn(
                    textSize,
                    (size.height - 2f).coerceAtLeast(textSize),
                )
                drawContext.canvas.nativeCanvas.drawText(marker.label, labelX, labelY, labelPaint)
            }
        }
    }
}

internal fun waveformRange(
    angleData: List<Double>,
    phaseMarkers: List<PhaseMarker> = emptyList(),
): WaveformRange? {
    var minAngle = Double.POSITIVE_INFINITY
    var maxAngle = Double.NEGATIVE_INFINITY
    for (value in angleData) {
        if (!value.isFinite()) continue
        if (value < minAngle) minAngle = value
        if (value > maxAngle) maxAngle = value
    }
    if (!minAngle.isFinite() || !maxAngle.isFinite()) return null

    for (marker in phaseMarkers) {
        if (!marker.angle.isFinite()) continue
        if (marker.angle < minAngle) minAngle = marker.angle - 5.0
        if (marker.angle > maxAngle) maxAngle = marker.angle + 5.0
    }
    if (maxAngle - minAngle == 0.0) {
        minAngle -= 5.0
        maxAngle += 5.0
    }
    return WaveformRange(min = minAngle, max = maxAngle)
}

internal fun finiteSegments(angleData: List<Double>): List<IntRange> {
    val segments = ArrayList<IntRange>()
    var start = -1
    for (i in angleData.indices) {
        if (angleData[i].isFinite()) {
            if (start == -1) start = i
        } else if (start != -1) {
            segments += start..(i - 1)
            start = -1
        }
    }
    if (start != -1) segments += start..angleData.lastIndex
    return segments
}

internal fun clampedLabelX(markerX: Float, labelWidth: Float, canvasWidth: Float): Float =
    (markerX - labelWidth / 2f).coerceIn(0f, (canvasWidth - labelWidth).coerceAtLeast(0f))

/** What TalkBack reads for the plot: the angle's range, then where the clip is now. */
internal fun waveformDescription(label: String, data: List<Double>, currentFrame: Int): String {
    if (data.isEmpty()) return "$label, no data"
    val finite = data.filter { it.isFinite() }
    if (finite.isEmpty()) return "$label, no data"
    val now = data[currentFrame.coerceIn(0, data.size - 1)]
    val nowText = if (now.isFinite()) Formatting.degrees(now) else "not measured"
    return "$label from ${Formatting.degrees(finite.min())} to ${Formatting.degrees(finite.max())}, " +
        "now $nowText"
}

/** The frame a 0-1 position along the waveform refers to. */
fun frameForFraction(fraction: Double, frameCount: Int): Int =
    if (frameCount <= 1 || !fraction.isFinite()) {
        0
    } else {
        (fraction.coerceIn(0.0, 1.0) * (frameCount - 1)).roundToInt().coerceIn(0, frameCount - 1)
    }
