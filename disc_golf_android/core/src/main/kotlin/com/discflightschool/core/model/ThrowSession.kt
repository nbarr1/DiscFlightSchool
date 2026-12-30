package com.discflightschool.core.model

import com.discflightschool.core.util.DateTimes
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Compact summary of flight-tracking takeaways for a unified throw session.
 *
 * Populated by the on-device flight tracker in Milestone M3 while remaining
 * nullable for form-only throws.
 */
data class FlightSummary(
    val hangTimeSeconds: Double? = null,
    /** True when the disc left the frame before landing so hang time is a lower bound. */
    val hangTimeTruncated: Boolean = false,
    /** Observed 2-D flight curve classification (e.g. Straight, Hyzer Arc, Turnover, S-Curve). */
    val flightCurve: String? = null,
    /** Qualitative apparent launch elevation band (Low, Level, High, Nose-Up Risk). */
    val apparentLaunchBand: String? = null,
    /** Frame-relative apparent launch angle in degrees (uncalibrated to world horizon). */
    val apparentLaunchDeg: Double? = null,
    val pointCount: Int = 0,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("hangTimeSeconds", hangTimeSeconds?.takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
        put("hangTimeTruncated", JsonPrimitive(hangTimeTruncated))
        put("flightCurve", flightCurve?.let(::JsonPrimitive) ?: JsonNull)
        put("apparentLaunchBand", apparentLaunchBand?.let(::JsonPrimitive) ?: JsonNull)
        put("apparentLaunchDeg", apparentLaunchDeg?.takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
        put("pointCount", JsonPrimitive(pointCount))
    }

    companion object {
        fun fromJson(json: JsonObject): FlightSummary = FlightSummary(
            hangTimeSeconds = json["hangTimeSeconds"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 },
            hangTimeTruncated = json["hangTimeTruncated"]?.jsonPrimitive?.booleanOrNull ?: false,
            flightCurve = json["flightCurve"]?.asStringOrNull(),
            apparentLaunchBand = json["apparentLaunchBand"]?.asStringOrNull(),
            apparentLaunchDeg = json["apparentLaunchDeg"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() },
            pointCount = (json["pointCount"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0),
        )
    }
}

/** One normalized 2-D disc detection point on a shared trim-relative timestamp grid. */
data class FlightTrackPoint(
    val timestampMs: Long,
    val x: Double,
    val y: Double,
    val confidence: Double = 1.0,
    val interpolated: Boolean = false,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("timestampMs", JsonPrimitive(timestampMs))
        put("x", JsonPrimitive(x))
        put("y", JsonPrimitive(y))
        put("confidence", JsonPrimitive(confidence))
        put("interpolated", JsonPrimitive(interpolated))
    }

    companion object {
        fun fromJson(json: JsonObject): FlightTrackPoint? {
            val timestampMs = json["timestampMs"]?.jsonPrimitive?.longOrNull ?: return null
            val x = json["x"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: return null
            val y = json["y"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: return null
            val confidence = json["confidence"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() } ?: 1.0
            val interpolated = json["interpolated"]?.jsonPrimitive?.booleanOrNull ?: false
            return FlightTrackPoint(
                timestampMs = timestampMs,
                x = x,
                y = y,
                confidence = confidence,
                interpolated = interpolated,
            )
        }
    }
}

/**
 * Compact index record for one unified throw session (Form + Flight + Disc).
 *
 * Designed to stay ~1-2 KB so history lists, disc filtering, and trend charts
 * load instantaneously even across hundreds of throws. Heavy per-frame pose
 * landmarks and flight trajectories live separately in [ThrowSessionDetail]
 * (stored lazily as per-throw gzipped files via `ThrowDetailStore`).
 */
data class ThrowSessionSummary(
    val id: String,
    val date: Instant,
    /** Either `BH` or `FH`. */
    val throwType: String,
    val isLeftHanded: Boolean = false,
    /** App-private video file path, or null if the user deleted the clip to free storage. */
    val videoPath: String? = null,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    /** Snapshot of the disc thrown, preserving specs even if the bag later changes. */
    val disc: DiscSnapshot? = null,
    val proPlayer: String? = null,
    val formScore: Double? = null,
    val frameCount: Int = 0,
    val avgAngles: Map<String, Double> = emptyMap(),
    val distanceFeet: Double? = null,
    val flightSummary: FlightSummary? = null,
    /** True when a corresponding [ThrowSessionDetail] blob exists in `ThrowDetailStore`. */
    val hasDetail: Boolean = false,
) {
    fun toFormSessionRecord(): FormSessionRecord = FormSessionRecord(
        id = id,
        date = date,
        score = formScore,
        throwType = throwType,
        proPlayer = proPlayer,
        frameCount = frameCount,
        avgAngles = avgAngles,
        distanceFeet = distanceFeet,
    )

    fun toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("date", JsonPrimitive(DateTimes.format(date)))
        put("throwType", JsonPrimitive(throwType))
        put("isLeftHanded", JsonPrimitive(isLeftHanded))
        put("videoPath", videoPath?.let(::JsonPrimitive) ?: JsonNull)
        put("trimStartMs", JsonPrimitive(trimStartMs))
        put("trimEndMs", JsonPrimitive(trimEndMs))
        put("disc", disc?.toJson() ?: JsonNull)
        put("proPlayer", proPlayer?.let(::JsonPrimitive) ?: JsonNull)
        put("formScore", formScore?.takeIf { it.isFinite() }?.let(::JsonPrimitive) ?: JsonNull)
        put("frameCount", JsonPrimitive(frameCount))
        put("avgAngles", JsonObject(avgAngles.filterValues { it.isFinite() }.mapValues { JsonPrimitive(it.value) }))
        put("distanceFeet", distanceFeet?.takeIf { it.isFinite() && it > 0.0 }?.let(::JsonPrimitive) ?: JsonNull)
        put("flightSummary", flightSummary?.toJson() ?: JsonNull)
        put("hasDetail", JsonPrimitive(hasDetail))
    }

    companion object {
        fun fromLegacyFormRecord(record: FormSessionRecord): ThrowSessionSummary = ThrowSessionSummary(
            id = record.id,
            date = record.date,
            throwType = record.throwType,
            proPlayer = record.proPlayer,
            formScore = record.score,
            frameCount = record.frameCount,
            avgAngles = record.avgAngles,
            distanceFeet = record.distanceFeet,
            hasDetail = false,
        )

        fun fromJson(json: JsonObject): ThrowSessionSummary = ThrowSessionSummary(
            id = json.getValue("id").jsonPrimitive.content,
            date = DateTimes.parse(json.getValue("date").jsonPrimitive.content),
            throwType = json["throwType"]?.asStringOrNull()
                ?.takeIf { it == ThrowTypes.BACKHAND || it == ThrowTypes.FOREHAND }
                ?: ThrowTypes.BACKHAND,
            isLeftHanded = json["isLeftHanded"]?.jsonPrimitive?.booleanOrNull ?: false,
            videoPath = json["videoPath"]?.asStringOrNull(),
            trimStartMs = (json["trimStartMs"]?.jsonPrimitive?.longOrNull ?: 0L).coerceAtLeast(0L),
            trimEndMs = (json["trimEndMs"]?.jsonPrimitive?.longOrNull ?: 0L).coerceAtLeast(0L),
            disc = (json["disc"] as? JsonObject)?.let { runCatching { DiscSnapshot.fromJson(it) }.getOrNull() },
            proPlayer = json["proPlayer"]?.asStringOrNull(),
            formScore = json["formScore"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() },
            frameCount = (json["frameCount"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0),
            avgAngles = (json["avgAngles"] as? JsonObject)
                ?.entries
                ?.mapNotNull { (k, v) ->
                    val parsed = (v as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
                        ?: return@mapNotNull null
                    k to parsed
                }
                ?.toMap()
                ?: emptyMap(),
            distanceFeet = json["distanceFeet"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it > 0.0 },
            flightSummary = (json["flightSummary"] as? JsonObject)
                ?.let { runCatching { FlightSummary.fromJson(it) }.getOrNull() },
            hasDetail = json["hasDetail"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }
}

/**
 * Heavy per-throw detail payload stored lazily outside `SharedPreferences`
 * (compressed per-throw `.json.gz` files on Android).
 */
data class ThrowSessionDetail(
    val id: String,
    val phaseFrameIndices: Map<String, Int> = emptyMap(),
    val formFrames: List<FormFrame> = emptyList(),
    val flightPoints: List<FlightTrackPoint> = emptyList(),
    val notes: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(id))
        put("phaseFrameIndices", JsonObject(phaseFrameIndices.mapValues { JsonPrimitive(it.value) }))
        put("formFrames", JsonArray(formFrames.map { it.toJson() }))
        put("flightPoints", JsonArray(flightPoints.map { it.toJson() }))
        put("notes", notes?.let(::JsonPrimitive) ?: JsonNull)
    }

    companion object {
        fun fromJson(json: JsonObject): ThrowSessionDetail = ThrowSessionDetail(
            id = json.getValue("id").jsonPrimitive.content,
            phaseFrameIndices = (json["phaseFrameIndices"] as? JsonObject)
                ?.entries
                ?.mapNotNull { (k, v) ->
                    val idx = (v as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }
                        ?: return@mapNotNull null
                    k to idx
                }
                ?.toMap()
                ?: emptyMap(),
            formFrames = (json["formFrames"] as? JsonArray)
                ?.mapNotNull { elem -> runCatching { FormFrame.fromJson(elem.jsonObject) }.getOrNull() }
                ?: emptyList(),
            flightPoints = (json["flightPoints"] as? JsonArray)
                ?.mapNotNull { elem -> runCatching { FlightTrackPoint.fromJson(elem.jsonObject) }.getOrNull() }
                ?: emptyList(),
            notes = json["notes"]?.asStringOrNull(),
        )
    }
}

private fun JsonElement.asStringOrNull(): String? {
    val primitive = this as? JsonPrimitive ?: return null
    if (primitive is JsonNull || !primitive.isString) return null
    return primitive.content.takeIf { it.isNotEmpty() }
}
