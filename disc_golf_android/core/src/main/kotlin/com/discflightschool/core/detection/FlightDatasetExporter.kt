package com.discflightschool.core.detection

import com.discflightschool.core.model.FlightTrackPoint
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Privacy-safe, self-contained training clip annotation record exported by
 * Disc Flight School (`wasb_clip_v1`) so verified / nudged throws can be fed
 * straight into the `ml/wasb_lite/` Python training pipeline.
 */
@Serializable
data class WasbTrainingClipExport(
    val schemaVersion: String = SCHEMA_VERSION,
    val videoFileName: String,
    val throwType: String,
    val isLeftHanded: Boolean,
    val fps: Double,
    val videoWidth: Int,
    val videoHeight: Int,
    val isManualOrNudged: Boolean,
    val releaseTimestampMs: Long? = null,
    val points: List<WasbLabeledPoint>,
) {
    companion object {
        const val SCHEMA_VERSION = "wasb_clip_v1"
    }
}

@Serializable
data class WasbLabeledPoint(
    val timestampMs: Long,
    /** Normalized `[0..1]` horizontal disc center. */
    val x: Double,
    /** Normalized `[0..1]` vertical disc center. */
    val y: Double,
    val confidence: Double,
    val visibility: Int = 1,
)

object FlightDatasetExporter {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun buildExport(
        videoFileName: String,
        throwType: String,
        isLeftHanded: Boolean,
        fps: Double,
        videoWidth: Int,
        videoHeight: Int,
        isManualOrNudged: Boolean,
        releaseTimestampMs: Long?,
        points: List<FlightTrackPoint>,
    ): WasbTrainingClipExport = WasbTrainingClipExport(
        videoFileName = videoFileName,
        throwType = throwType,
        isLeftHanded = isLeftHanded,
        fps = fps,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        isManualOrNudged = isManualOrNudged,
        releaseTimestampMs = releaseTimestampMs,
        points = points
            .sortedBy { it.timestampMs }
            .map { pt ->
                WasbLabeledPoint(
                    timestampMs = pt.timestampMs,
                    x = pt.x.coerceIn(0.0, 1.0),
                    y = pt.y.coerceIn(0.0, 1.0),
                    confidence = pt.confidence.coerceIn(0.0, 1.0),
                    visibility = if (pt.confidence > 0.05) 1 else 0,
                )
            },
    )

    fun toJson(export: WasbTrainingClipExport): String = prettyJson.encodeToString(export)
}
