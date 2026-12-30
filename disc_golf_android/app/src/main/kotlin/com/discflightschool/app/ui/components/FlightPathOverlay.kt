package com.discflightschool.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.discflightschool.core.detection.CameraMotionFrame
import com.discflightschool.core.detection.CurveControlHandle
import com.discflightschool.core.detection.FlightTrackingResult
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.tracking.WorldAnchorFrame
import com.discflightschool.core.tracking.WorldLock
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The flight trail drawn over the video (legacy frame-indexed overload kept
 * for compatibility with WorldAnchor tests and previews).
 */
@Composable
fun FlightPathOverlay(
    result: FlightTrackingResult,
    currentFrame: Int,
    modifier: Modifier = Modifier,
    showTrail: Boolean = true,
    showCurrentDisc: Boolean = true,
    showFullTrail: Boolean = false,
    anchors: List<WorldAnchorFrame> = emptyList(),
    targetLine: Pair<Vec2, Vec2>? = null,
    keyframeMarkers: List<Vec2> = emptyList(),
    pendingPoint: Vec2? = null,
) {
    Canvas(modifier) {
        drawFlightPath(
            result = result,
            currentFrame = currentFrame,
            showTrail = showTrail,
            showCurrentDisc = showCurrentDisc,
            showFullTrail = showFullTrail,
            anchors = anchors,
        )

        targetLine?.let { (start, end) -> drawTargetLine(start, end) }

        for (marker in keyframeMarkers) {
            drawKeyframeMarker(marker)
        }

        pendingPoint?.let { drawPendingPoint(it) }
    }
}

/**
 * JomezPro-inspired broadcast flight trail overlay built on [FlightTrackPoint]s:
 *
 * 1. **Automatic camera-motion world locking:** Compensates past points with
 *    [cameraMotions] so the trail stays pinned to the fairway during tripod
 *    wind shake or gentle follow-panning.
 * 2. **Perspective-tapered 3-layer ribbon:** Tapers smoothly from bold near
 *    release (`7.5 dp`) down to crisp downrange (`2.0 dp`) with a dark outdoor
 *    contrast halo (legible over bright clouds), soft colored bloom, crisp
 *    arc-length-gradient core, and subtle white specular filament.
 * 3. **Foreground thrower occlusion:** When [personMask] is supplied (from
 *    offline ML Kit Selfie Segmentation), punches the thrower's silhouette out
 *    of an offscreen compositing layer (`BlendMode.DstOut`) so the trail
 *    emerges realistically *behind* the thrower's torso and follow-through arm.
 * 4. **Interactive 5-handle curve nudge markers:** Renders draggable Bezier
 *    control handles cleanly on top of the trail during "Nudge curve" editing.
 */
@Composable
fun FlightTrackOverlay(
    points: List<FlightTrackPoint>,
    currentPositionMs: Long,
    modifier: Modifier = Modifier,
    showTrail: Boolean = true,
    showCurrentDisc: Boolean = true,
    showFullTrail: Boolean = false,
    cameraMotions: List<CameraMotionFrame> = emptyList(),
    personMask: ImageBitmap? = null,
    keyframeMarkers: List<Vec2> = emptyList(),
    curveHandles: List<CurveControlHandle> = emptyList(),
    activeHandleId: String? = null,
) {
    val canvasModifier = if (personMask != null) {
        modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    } else {
        modifier
    }

    Canvas(canvasModifier) {
        val currentMotion = nearestCameraMotion(cameraMotions, currentPositionMs)
        val fullTotalCount = points.size.coerceAtLeast(2)

        val visible = if (showFullTrail) {
            points
        } else {
            points.filter { it.timestampMs <= currentPositionMs }
        }

        val offsets = visible.map { pt ->
            val srcMotion = nearestCameraMotion(cameraMotions, pt.timestampMs)
            val (wx, wy) = CameraMotionFrame.compensate(
                x = pt.x,
                y = pt.y,
                sourceMotion = srcMotion,
                targetMotion = currentMotion,
            )
            Offset(
                x = wx.toFloat().coerceIn(-0.15f, 1.15f) * size.width,
                y = wy.toFloat().coerceIn(-0.15f, 1.15f) * size.height,
            )
        }

        if (showTrail && offsets.size >= 2) {
            val totalFraction = (visible.size.toFloat() / fullTotalCount.toFloat()).coerceIn(0.05f, 1f)
            drawBroadcastFlightRibbon(
                rawPoints = offsets,
                progressScale = if (showFullTrail) 1f else totalFraction,
            )

            // Subtle apex & landing markers for instant flight-shape readability.
            if (showFullTrail || (points.isNotEmpty() && currentPositionMs >= points.last().timestampMs - 40L)) {
                val landing = offsets.last()
                drawCircle(
                    color = Color.Black.copy(alpha = 0.45f),
                    radius = 7.dp.toPx(),
                    center = landing,
                )
                drawCircle(
                    color = RIBBON_END,
                    radius = 4.5.dp.toPx(),
                    center = landing,
                )
                drawCircle(
                    color = Color.White,
                    radius = 2.dp.toPx(),
                    center = landing,
                )
            }
        }

        if (showCurrentDisc && points.isNotEmpty()) {
            val discPos = interpolateDiscPosition(points, currentPositionMs)
            if (discPos != null) {
                val srcMotion = nearestCameraMotion(cameraMotions, currentPositionMs)
                val (wx, wy) = CameraMotionFrame.compensate(
                    x = discPos.x,
                    y = discPos.y,
                    sourceMotion = srcMotion,
                    targetMotion = currentMotion,
                )
                val center = Offset(
                    x = wx.toFloat().coerceIn(0f, 1f) * size.width,
                    y = wy.toFloat().coerceIn(0f, 1f) * size.height,
                )
                drawCircle(Color.Black.copy(alpha = 0.35f), radius = 14.dp.toPx(), center = center)
                drawCircle(Color.White.copy(alpha = 0.16f), radius = 13.dp.toPx(), center = center)
                drawCircle(
                    Color.White,
                    radius = 7.dp.toPx(),
                    center = center,
                    style = Stroke(width = 2.dp.toPx()),
                )
                drawCircle(Color.White, radius = 2.8.dp.toPx(), center = center)
            }
        }

        // Punch the segmented thrower silhouette out of the flight ribbon layer
        // so the trail genuinely emerges behind the thrower's body & arm.
        if (personMask != null && size.width > 1f && size.height > 1f) {
            drawImage(
                image = personMask,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                blendMode = BlendMode.DstOut,
            )
        }

        // Interactive edit handles & keyframe markers always draw crisp above the occlusion mask.
        for (marker in keyframeMarkers) {
            drawKeyframeMarker(marker)
        }
        for (handle in curveHandles) {
            drawCurveControlHandle(
                handle = handle,
                isActive = handle.id == activeHandleId,
            )
        }
    }
}

/**
 * Draw a JomezPro-style perspective-tapered, 3-layer broadcast flight ribbon:
 * dark contrast halo + soft outer bloom + arc-length-colored core + white center glint.
 */
private fun DrawScope.drawBroadcastFlightRibbon(
    rawPoints: List<Offset>,
    progressScale: Float,
) {
    if (rawPoints.size < 2) return

    // Densify via midpoint quadratic smoothing so tapered segments never visibly kink.
    val smooth = subdivideSmoothPolyline(rawPoints, subdivisionsPerSpan = 3)
    if (smooth.size < 2) return

    // Compute cumulative arc length for true arc-length gradient & smooth perspective taper.
    val cumLen = FloatArray(smooth.size)
    for (i in 1 until smooth.size) {
        cumLen[i] = cumLen[i - 1] + hypot(smooth[i].x - smooth[i - 1].x, smooth[i].y - smooth[i - 1].y)
    }
    val totalLen = cumLen.last().coerceAtLeast(1f)

    val startWidthPx = 7.5.dp.toPx()
    val endWidthPx = 2.0.dp.toPx()

    // Pass 1: Dark outdoor sky contrast halo (keeps bright lines legible over white clouds).
    for (i in 0 until smooth.lastIndex) {
        val u = ((cumLen[i] + cumLen[i + 1]) * 0.5f / totalLen) * progressScale
        val coreW = startWidthPx + (endWidthPx - startWidthPx) * u
        drawLine(
            color = Color.Black.copy(alpha = 0.42f),
            start = smooth[i],
            end = smooth[i + 1],
            strokeWidth = coreW * 1.95f,
            cap = StrokeCap.Round,
        )
    }

    // Pass 2: Soft broadcast outer glow bloom.
    for (i in 0 until smooth.lastIndex) {
        val u = ((cumLen[i] + cumLen[i + 1]) * 0.5f / totalLen) * progressScale
        val coreW = startWidthPx + (endWidthPx - startWidthPx) * u
        val color = ribbonColorAt(u)
        drawLine(
            color = color.copy(alpha = 0.24f),
            start = smooth[i],
            end = smooth[i + 1],
            strokeWidth = coreW * 2.85f,
            cap = StrokeCap.Round,
        )
    }

    // Pass 3: Crisp arc-length-shaded core ribbon.
    for (i in 0 until smooth.lastIndex) {
        val u = ((cumLen[i] + cumLen[i + 1]) * 0.5f / totalLen) * progressScale
        val coreW = startWidthPx + (endWidthPx - startWidthPx) * u
        val color = ribbonColorAt(u)
        drawLine(
            color = color.copy(alpha = 0.96f),
            start = smooth[i],
            end = smooth[i + 1],
            strokeWidth = coreW,
            cap = StrokeCap.Round,
        )
    }

    // Pass 4: Crisp inner specular highlight filament.
    for (i in 0 until smooth.lastIndex) {
        val u = ((cumLen[i] + cumLen[i + 1]) * 0.5f / totalLen) * progressScale
        val coreW = startWidthPx + (endWidthPx - startWidthPx) * u
        drawLine(
            color = Color.White.copy(alpha = 0.52f),
            start = smooth[i],
            end = smooth[i + 1],
            strokeWidth = (coreW * 0.28f).coerceAtLeast(0.8.dp.toPx()),
            cap = StrokeCap.Round,
        )
    }
}

private fun subdivideSmoothPolyline(
    points: List<Offset>,
    subdivisionsPerSpan: Int = 3,
): List<Offset> {
    if (points.size <= 2) return points
    val out = ArrayList<Offset>(points.size * subdivisionsPerSpan)
    out += points.first()
    for (i in 1 until points.lastIndex) {
        val prev = points[i - 1]
        val curr = points[i]
        val next = points[i + 1]
        val startMid = Offset((prev.x + curr.x) * 0.5f, (prev.y + curr.y) * 0.5f)
        val endMid = Offset((curr.x + next.x) * 0.5f, (curr.y + next.y) * 0.5f)
        for (step in 1..subdivisionsPerSpan) {
            val t = step.toFloat() / subdivisionsPerSpan.toFloat()
            val inv = 1f - t
            val x = inv * inv * startMid.x + 2f * inv * t * curr.x + t * t * endMid.x
            val y = inv * inv * startMid.y + 2f * inv * t * curr.y + t * t * endMid.y
            out += Offset(x, y)
        }
    }
    out += points.last()
    return out
}

internal fun ribbonColorAt(u: Float): Color {
    val clamped = u.coerceIn(0f, 1f)
    return if (clamped < 0.5f) {
        lerp(RIBBON_START, RIBBON_MID, clamped * 2f)
    } else {
        lerp(RIBBON_MID, RIBBON_END, (clamped - 0.5f) * 2f)
    }
}

private fun nearestCameraMotion(
    motions: List<CameraMotionFrame>,
    timestampMs: Long,
): CameraMotionFrame? {
    if (motions.isEmpty()) return null
    var best = motions.first()
    var bestDelta = abs(best.timestampMs - timestampMs)
    for (i in 1 until motions.size) {
        val m = motions[i]
        val d = abs(m.timestampMs - timestampMs)
        if (d < bestDelta) {
            bestDelta = d
            best = m
        }
    }
    return best
}

private fun DrawScope.drawCurveControlHandle(
    handle: CurveControlHandle,
    isActive: Boolean,
) {
    val center = Offset(
        x = handle.x.toFloat().coerceIn(0f, 1f) * size.width,
        y = handle.y.toFloat().coerceIn(0f, 1f) * size.height,
    )
    val outerRadius = if (isActive) 18.dp.toPx() else 13.dp.toPx()
    val innerRadius = if (isActive) 9.dp.toPx() else 7.dp.toPx()

    drawCircle(
        color = Color.Black.copy(alpha = 0.65f),
        radius = outerRadius,
        center = center,
    )
    drawCircle(
        color = if (isActive) Color(0xFFFFE033) else Color(0xFF38D4FF),
        radius = innerRadius,
        center = center,
    )
    drawCircle(
        color = Color.White,
        radius = innerRadius,
        center = center,
        style = Stroke(width = 2.dp.toPx()),
    )
}

private fun interpolateDiscPosition(
    points: List<FlightTrackPoint>,
    positionMs: Long,
): Vec2? {
    if (points.isEmpty()) return null
    val first = points.first()
    val last = points.last()
    if (positionMs < first.timestampMs - 80L || positionMs > last.timestampMs + 80L) return null
    if (positionMs <= first.timestampMs) return Vec2(first.x, first.y)
    if (positionMs >= last.timestampMs) return Vec2(last.x, last.y)

    for (i in 0 until points.lastIndex) {
        val a = points[i]
        val b = points[i + 1]
        if (positionMs in a.timestampMs..b.timestampMs) {
            val span = b.timestampMs - a.timestampMs
            if (span <= 0L) return Vec2(a.x, a.y)
            val t = (positionMs - a.timestampMs).toDouble() / span.toDouble()
            return Vec2(
                x = a.x + (b.x - a.x) * t,
                y = a.y + (b.y - a.y) * t,
            )
        }
    }
    val nearest = points.minByOrNull { abs(it.timestampMs - positionMs) } ?: return null
    return if (abs(nearest.timestampMs - positionMs) <= 80L) Vec2(nearest.x, nearest.y) else null
}

fun DrawScope.drawFlightPath(
    result: FlightTrackingResult,
    currentFrame: Int,
    showTrail: Boolean = true,
    showCurrentDisc: Boolean = true,
    showFullTrail: Boolean = false,
    anchors: List<WorldAnchorFrame> = emptyList(),
) {
    val detections = if (showFullTrail) {
        result.detections
    } else {
        result.detectionsUpToFrame(currentFrame)
    }
    if (detections.isEmpty()) return

    val points = detections.map { detection ->
        val position = WorldLock.toCanvas(
            detection = detection,
            currentFrame = currentFrame,
            width = size.width.toDouble(),
            height = size.height.toDouble(),
            anchors = anchors,
        )
        Offset(position.x.toFloat(), position.y.toFloat())
    }

    if (showTrail && points.size >= 2) {
        val total = result.detections.size.coerceAtLeast(2)
        val frac = if (showFullTrail) 1f else (detections.size.toFloat() / total.toFloat()).coerceIn(0.05f, 1f)
        drawBroadcastFlightRibbon(rawPoints = points, progressScale = frac)
    }

    if (showCurrentDisc) {
        val detection = result.detectionAtFrame(currentFrame) ?: return
        val center = Offset(detection.x.toFloat() * size.width, detection.y.toFloat() * size.height)
        drawCircle(Color.White.copy(alpha = 0.14f), radius = 14.dp.toPx(), center = center)
        drawCircle(
            Color.White,
            radius = 7.dp.toPx(),
            center = center,
            style = Stroke(width = 2.dp.toPx()),
        )
        drawCircle(Color.White, radius = 2.8.dp.toPx(), center = center)
    }
}

/** The reference line the user draws for throw direction. */
fun DrawScope.drawTargetLine(start: Vec2, end: Vec2) {
    val from = Offset(start.x.toFloat() * size.width, start.y.toFloat() * size.height)
    val to = Offset(end.x.toFloat() * size.width, end.y.toFloat() * size.height)

    drawLine(
        color = Color.Cyan.copy(alpha = 0.9f),
        start = from,
        end = to,
        strokeWidth = 2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)),
    )
    drawCircle(Color.Cyan, radius = 4.dp.toPx(), center = from)
    drawCircle(Color.Cyan, radius = 4.dp.toPx(), center = to)
}

/** A point the user has marked the disc at. */
fun DrawScope.drawKeyframeMarker(point: Vec2) {
    val center = Offset(point.x.toFloat() * size.width, point.y.toFloat() * size.height)
    drawCircle(Color.Black.copy(alpha = 0.55f), radius = 11.dp.toPx(), center = center)
    drawCircle(Color.Yellow.copy(alpha = 0.3f), radius = 10.dp.toPx(), center = center)
    drawCircle(
        Color.Yellow,
        radius = 6.dp.toPx(),
        center = center,
        style = Stroke(width = 2.dp.toPx()),
    )
}

/** The first corner of a bounding box, waiting for its second tap. */
fun DrawScope.drawPendingPoint(point: Vec2) {
    val center = Offset(point.x.toFloat() * size.width, point.y.toFloat() * size.height)
    drawCircle(
        Color.Magenta,
        radius = 8.dp.toPx(),
        center = center,
        style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))),
    )
    drawLine(
        Color.Magenta,
        start = Offset(center.x - 14f, center.y),
        end = Offset(center.x + 14f, center.y),
        strokeWidth = 1.5f,
        blendMode = BlendMode.SrcOver,
    )
    drawLine(
        Color.Magenta,
        start = Offset(center.x, center.y - 14f),
        end = Offset(center.x, center.y + 14f),
        strokeWidth = 1.5f,
    )
}

// High-contrast broadcast palette: Release Emerald -> Apex Solar Gold -> Fade Sky Cyan.
// Chosen to stay crisp against both glaring overcast sky and dark pine tree lines.
private val RIBBON_START = Color(0xFF18E68C)
private val RIBBON_MID = Color(0xFFFFE033)
private val RIBBON_END = Color(0xFF38D4FF)
