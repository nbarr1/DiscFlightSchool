package com.discflightschool.core.model

import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.util.DateTimes
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * One analysed video frame: the joint angles measured in it, the landmark
 * positions they were measured from, and the per-landmark depth and confidence
 * the pose detector reported.
 */
data class FormFrame(
    /** Offset from the start of the analysed range, in milliseconds. */
    val timestampMs: Long,
    val angles: Map<String, Double> = emptyMap(),
    val keyPoints: Map<String, Vec2> = emptyMap(),
    /**
     * Z-depth per landmark from ML Kit (relative, same scale as x).
     * Positive means in front of the camera. Empty for manually corrected frames.
     */
    val landmarkZ: Map<String, Double> = emptyMap(),
    /**
     * Per-landmark detection confidence (0-1) from ML Kit likelihood.
     * Empty for manually corrected frames — treat those as fully trusted.
     */
    val landmarkConf: Map<String, Double> = emptyMap(),
    val imageWidth: Double? = null,
    val imageHeight: Double? = null,
) {
    fun withKeyPoint(key: String, point: Vec2): FormFrame =
        copy(keyPoints = keyPoints + (key to point))

    fun withKeyPoints(updates: Map<String, Vec2>): FormFrame =
        copy(keyPoints = keyPoints + updates)

    fun withAngles(newAngles: Map<String, Double>): FormFrame =
        copy(angles = newAngles.toMap())

    /**
     * Returns an isolated snapshot with defensive copies of all four maps.
     */
    fun deepCopy(): FormFrame = copy(
        angles = angles.toMap(),
        keyPoints = keyPoints.toMap(),
        landmarkZ = landmarkZ.toMap(),
        landmarkConf = landmarkConf.toMap(),
    )

    fun toJson(): JsonObject = buildJsonObject {
        put("timestamp", JsonPrimitive(timestampMs))
        put("angles", JsonObject(angles.mapValues { JsonPrimitive(it.value) }))
        put(
            "keyPoints",
            JsonObject(
                keyPoints.mapValues { (_, point) ->
                    buildJsonObject {
                        put("dx", JsonPrimitive(point.x))
                        put("dy", JsonPrimitive(point.y))
                    }
                },
            ),
        )
        if (landmarkZ.isNotEmpty()) {
            put("landmarkZ", JsonObject(landmarkZ.mapValues { JsonPrimitive(it.value) }))
        }
        if (landmarkConf.isNotEmpty()) {
            put("landmarkConf", JsonObject(landmarkConf.mapValues { JsonPrimitive(it.value) }))
        }
        imageWidth?.let { put("imageWidth", JsonPrimitive(it)) }
        imageHeight?.let { put("imageHeight", JsonPrimitive(it)) }
    }

    companion object {
        fun fromJson(json: JsonObject): FormFrame {
            val angles = parseFiniteDoubleMap(json["angles"])

            val keyPoints = (json["keyPoints"] as? JsonObject)
                ?.entries
                ?.mapNotNull { (key, value) ->
                    val point = value as? JsonObject ?: return@mapNotNull null
                    val x = (point["dx"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
                        ?: return@mapNotNull null
                    val y = (point["dy"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
                        ?: return@mapNotNull null
                    key to Vec2(x, y)
                }
                ?.toMap()
                ?: emptyMap()

            return FormFrame(
                timestampMs = json.getValue("timestamp").jsonPrimitive.long(),
                angles = angles,
                keyPoints = keyPoints,
                landmarkZ = parseFiniteDoubleMap(json["landmarkZ"]),
                landmarkConf = parseFiniteDoubleMap(json["landmarkConf"]),
                imageWidth = (json["imageWidth"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() },
                imageHeight = (json["imageHeight"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() },
            )
        }

        private fun parseFiniteDoubleMap(element: JsonElement?): Map<String, Double> =
            (element as? JsonObject)
                ?.entries
                ?.mapNotNull { (key, value) ->
                    val parsed = (value as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
                        ?: return@mapNotNull null
                    key to parsed
                }
                ?.toMap()
                ?: emptyMap()

        private fun JsonPrimitive.long(): Long = content.toDouble().toLong()
    }
}

/** A complete form analysis: every frame of a throw, plus how it scored. */
data class FormAnalysis(
    val id: String,
    val date: Instant,
    val videoPath: String,
    val frames: List<FormFrame>,
    val score: Double,
    /**
     * Non-null when pose detection could not produce measurements (for example,
     * no frames could be extracted or no person was detected). When non-null,
     * [frames] is empty and downstream screens show filming guidance rather
     * than synthetic placeholder angles.
     */
    val failureReason: String? = null,
) {
    /** True when pose analysis failed to produce real measurements. */
    val isFailed: Boolean get() = failureReason != null

    /** The analysis with every frame's maps detached from this one. */
    fun deepCopy(): FormAnalysis = copy(frames = frames.map { it.deepCopy() })

    fun toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("date", JsonPrimitive(DateTimes.format(date)))
        put("videoPath", JsonPrimitive(videoPath))
        put("frames", JsonArray(frames.map { it.toJson() }))
        put("score", JsonPrimitive(score))
        put("failureReason", failureReason?.let { JsonPrimitive(it) } ?: JsonNull)
    }

    companion object {
        fun fromJson(json: JsonObject): FormAnalysis {
            val legacyMock = json["isMock"]?.asBooleanOrNull() ?: false
            val parsedReason = json["failureReason"]?.asStringOrNull()
                ?: if (legacyMock) "Pose analysis could not be completed for this video." else null
            val parsedFrames = if (legacyMock || parsedReason != null) {
                emptyList()
            } else {
                json.getValue("frames").jsonArray.map { FormFrame.fromJson(it.jsonObject) }
            }
            return FormAnalysis(
                id = json.getValue("id").jsonPrimitive.content,
                date = DateTimes.parse(json.getValue("date").jsonPrimitive.content),
                videoPath = json.getValue("videoPath").jsonPrimitive.content,
                frames = parsedFrames,
                score = json.getValue("score").jsonPrimitive.double,
                failureReason = parsedReason,
            )
        }

        private fun JsonElement.asBooleanOrNull(): Boolean? =
            runCatching { jsonPrimitive.boolean }.getOrNull()

        private fun JsonElement.asStringOrNull(): String? =
            runCatching { jsonPrimitive }.getOrNull()
                ?.takeIf { it !is JsonNull && it.isString }
                ?.content
    }
}

/** Which throw the analysis is of. */
object ThrowTypes {
    const val BACKHAND = "BH"
    const val FOREHAND = "FH"
}
