package com.discflightschool.core.detection

import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FlightTrackPoint
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** A detected disc position in a single frame. */
data class DiscDetection(
    val frameIndex: Int,
    /** Center x, normalized 0-1. */
    val x: Double,
    /** Center y, normalized 0-1. */
    val y: Double,
    /** Box width, normalized 0-1. */
    val width: Double,
    /** Box height, normalized 0-1. */
    val height: Double,
    /** Model confidence, or -1 for a point invented by gap interpolation. */
    val confidence: Double,
    val timestampMs: Long,
) {
    val center: Vec2 get() = Vec2(x, y)

    /** True when this point came from the model rather than from interpolation. */
    val isReal: Boolean get() = confidence >= 0

    /** Convert to unified [FlightTrackPoint] shifted onto the shared clip timeline. */
    fun toFlightTrackPoint(baseTimestampMs: Long = 0L): FlightTrackPoint = FlightTrackPoint(
        timestampMs = baseTimestampMs + timestampMs,
        x = x,
        y = y,
        confidence = if (isReal) confidence else 0.0,
        interpolated = !isReal,
    )

    companion object {
        fun timestampFor(frameIndex: Int, fps: Double): Long =
            (frameIndex * 1000.0 / fps).roundToLong()
    }
}

/** The result of tracking a full video — disc positions per frame. */
data class FlightTrackingResult(
    val detections: List<DiscDetection>,
    val videoWidth: Double,
    val videoHeight: Double,
    val fps: Double,
    val totalFrames: Int,
    /** Optional per-frame automatic camera motion estimates for background world-locking. */
    val cameraMotions: List<CameraMotionFrame> = emptyList(),
) {
    /** The disc position at a given frame, or null if it was never detected there. */
    fun detectionAtFrame(frame: Int): DiscDetection? =
        detections.firstOrNull { it.frameIndex == frame }

    /** Every detection up to and including [frame]. */
    fun detectionsUpToFrame(frame: Int): List<DiscDetection> =
        detections.filter { it.frameIndex <= frame }

    /** Trail points up to the current frame. */
    fun trail(currentFrame: Int): List<Vec2> =
        detectionsUpToFrame(currentFrame).map { Vec2(it.x, it.y) }

    /** Convert all tracked points onto the unified [FlightTrackPoint] timeline. */
    fun toFlightTrackPoints(baseTimestampMs: Long = 0L): List<FlightTrackPoint> =
        detections.map { it.toFlightTrackPoint(baseTimestampMs) }

    companion object {
        /** Reconstruct a [FlightTrackingResult] from persisted unified [FlightTrackPoint]s. */
        fun fromFlightTrackPoints(
            points: List<FlightTrackPoint>,
            fps: Double = 30.0,
            baseTimestampMs: Long = 0L,
            videoWidth: Double = 1280.0,
            videoHeight: Double = 720.0,
        ): FlightTrackingResult {
            if (points.isEmpty()) {
                return FlightTrackingResult(emptyList(), videoWidth, videoHeight, fps, 0)
            }
            val safeFps = fps.coerceAtLeast(1.0)
            val detections = points.sortedBy { it.timestampMs }.map { pt ->
                val relMs = (pt.timestampMs - baseTimestampMs).coerceAtLeast(0L)
                val frameIdx = ((relMs * safeFps) / 1000.0).roundToInt().coerceAtLeast(0)
                DiscDetection(
                    frameIndex = frameIdx,
                    x = pt.x,
                    y = pt.y,
                    width = 0.03,
                    height = 0.03,
                    confidence = if (pt.interpolated) -1.0 else pt.confidence,
                    timestampMs = relMs,
                )
            }
            val total = (detections.maxOfOrNull { it.frameIndex } ?: 0) + 1
            return FlightTrackingResult(
                detections = detections,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                fps = safeFps,
                totalFrames = total,
            )
        }
    }
}

/**
 * Thrown when a detection run was stopped by the user rather than failing on
 * its own. Callers should treat this as "the user changed their mind" and stay
 * quiet, not surface it as an error.
 */
class DetectionCancelledException : Exception("Disc detection was cancelled")

/**
 * Thrown when the detector model could not be loaded at all, so automatic
 * detection cannot run. Kept distinct from "ran, and found nothing" so the UI
 * can tell the user which of the two actually happened.
 */
class DetectorModelUnavailableException(cause: Throwable) :
    Exception("Disc detector model unavailable: $cause", cause)
