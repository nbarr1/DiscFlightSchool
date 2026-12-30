package com.discflightschool.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.discflightschool.app.pose.TimestampedPersonMask
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.data.KeyValueStore
import com.discflightschool.core.detection.CameraMotionFrame
import com.discflightschool.core.detection.CurveControlHandle
import com.discflightschool.core.detection.DetectionQualityReport
import com.discflightschool.core.detection.FlightMetricsAnalyzer
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.ThrowSessionDetail
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.FormSuggestion
import com.discflightschool.core.tracking.TrackerSeedPoint
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The clip being worked on and everything measured from it.
 *
 * Form Coach is several screens deep — trim, then mark, then analyse, then
 * compare — all operating on one video. Passing a whole analysis through
 * navigation arguments would mean serializing it at every step; holding it here
 * keeps the routes to plain identifiers and keeps a back-navigation from
 * discarding work.
 *
 * Lightweight draft metadata (`formVideoPath`, trim bounds, phase marks, pro
 * selection, throw type, handedness, verification step) is persisted to [store]
 * when provided so process death does not wipe out an in-progress clip setup.
 */
class WorkbenchState(private val store: KeyValueStore? = null) {

    // ── Persisted Form Coach Draft ───────────────────────────────────────

    private val _formVideoPath = mutableStateOf<String?>(null)
    var formVideoPath: String?
        get() = _formVideoPath.value
        set(value) {
            _formVideoPath.value = value
            persistDraftIfEnabled()
        }

    private val _proPlayer = mutableStateOf<String?>(null)
    var proPlayer: String?
        get() = _proPlayer.value
        set(value) {
            _proPlayer.value = value
            persistDraftIfEnabled()
        }

    private val _throwType = mutableStateOf(ThrowTypes.BACKHAND)
    var throwType: String
        get() = _throwType.value
        set(value) {
            _throwType.value = value
            persistDraftIfEnabled()
        }

    private val _isLeftHanded = mutableStateOf(false)
    var isLeftHanded: Boolean
        get() = _isLeftHanded.value
        set(value) {
            _isLeftHanded.value = value
            persistDraftIfEnabled()
        }

    private val _selectedBagDiscId = mutableStateOf<String?>(null)
    var selectedBagDiscId: String?
        get() = _selectedBagDiscId.value
        set(value) {
            _selectedBagDiscId.value = value
            persistDraftIfEnabled()
        }

    /** The analysed range of the clip, in milliseconds from the start of the file. */
    private val _analysisStartMs = mutableLongStateOf(0L)
    var analysisStartMs: Long
        get() = _analysisStartMs.longValue
        set(value) {
            _analysisStartMs.longValue = value
            persistDraftIfEnabled()
        }

    private val _analysisEndMs = mutableLongStateOf(0L)
    var analysisEndMs: Long
        get() = _analysisEndMs.longValue
        set(value) {
            _analysisEndMs.longValue = value
            persistDraftIfEnabled()
        }

    private val _analysisFrameCount = mutableIntStateOf(0)
    var analysisFrameCount: Int
        get() = _analysisFrameCount.intValue
        set(value) {
            _analysisFrameCount.intValue = value
            persistDraftIfEnabled()
        }

    /** Phase name to the frame index the user marked it at. */
    private val _phaseFrameIndices = mutableStateOf<Map<String, Int>>(emptyMap())
    var phaseFrameIndices: Map<String, Int>
        get() = _phaseFrameIndices.value
        set(value) {
            _phaseFrameIndices.value = value
            persistDraftIfEnabled()
        }

    /** Current step in the post-analysis phase verification flow (`-1` when inactive). */
    private val _verificationIndex = mutableIntStateOf(-1)
    var verificationIndex: Int
        get() = _verificationIndex.intValue
        set(value) {
            _verificationIndex.intValue = value
            persistDraftIfEnabled()
        }

    // ── Transient Analysis State ─────────────────────────────────────────

    var analysis by mutableStateOf<FormAnalysis?>(null)

    /** The selected pro's phase angles, resolved with baseline fallbacks. */
    var proPhaseAngles by mutableStateOf<Map<String, Map<String, Double>>>(emptyMap())

    /** Warnings raised while resolving the pro data, for the analysis screen. */
    var proDataWarnings by mutableStateOf<List<String>>(emptyList())

    /** Tracked disc flight trajectory on the shared clip timeline. */
    var flightPoints by mutableStateOf<List<FlightTrackPoint>>(emptyList())

    /** Compact flight summary metrics for the active clip. */
    var flightSummary by mutableStateOf<FlightSummary?>(null)

    /** Flight coaching cues linked to Knowledge Base articles. */
    var flightCues by mutableStateOf<List<FormSuggestion>>(emptyList())

    /** Honest quality report for automatic flight tracking. */
    var flightQuality by mutableStateOf<DetectionQualityReport?>(null)

    /** User-tapped keyframe seeds for 1-tap spline touch-up. */
    var flightTouchUpSeeds by mutableStateOf<List<TrackerSeedPoint>>(emptyList())

    /** True when the active flight path was built from manual keyframe touch-up or curve nudge. */
    var flightIsManualTouchUp by mutableStateOf(false)

    /** Name of the active tracker backend (`WASB-Lite (LiteRT)`, `TemporalMotionV2`, etc.). */
    var flightBackendName by mutableStateOf<String?>(null)

    /** Automatic per-frame camera motion estimates for background world-locking. */
    var flightCameraMotions by mutableStateOf<List<CameraMotionFrame>>(emptyList())

    /** Cached foreground thrower masks for broadcast "behind the thrower" compositing. */
    var flightThrowerMasks by mutableStateOf<List<TimestampedPersonMask>>(emptyList())

    /** Active draggable 5-handle curve control points during "Nudge curve" editing. */
    var flightCurveHandles by mutableStateOf<List<CurveControlHandle>>(emptyList())

    private var suppressPersist = false

    init {
        restoreDraft()
    }

    /** Re-read any persisted clip draft from [store] (for async startup hooks). */
    fun reloadDraft() {
        restoreDraft()
    }

    fun clearFlightTracking() {
        flightPoints = emptyList()
        flightSummary = null
        flightCues = emptyList()
        flightQuality = null
        flightTouchUpSeeds = emptyList()
        flightIsManualTouchUp = false
        flightBackendName = null
        flightCameraMotions = emptyList()
        flightThrowerMasks = emptyList()
        flightCurveHandles = emptyList()
    }

    fun startFormSession(
        videoPath: String,
        proPlayer: String?,
        throwType: String,
        isLeftHanded: Boolean,
        bagDiscId: String? = null,
    ) {
        batchPersist {
            formVideoPath = videoPath
            this.proPlayer = proPlayer
            this.throwType = throwType
            this.isLeftHanded = isLeftHanded
            selectedBagDiscId = bagDiscId
            analysisStartMs = 0L
            analysisEndMs = 0L
            analysisFrameCount = 0
            phaseFrameIndices = emptyMap()
            verificationIndex = -1
            analysis = null
            proPhaseAngles = emptyMap()
            proDataWarnings = emptyList()
            clearFlightTracking()
        }
    }

    /**
     * Load a previously saved [ThrowSessionSummary] (and optional lazy
     * [ThrowSessionDetail]) back into the workbench for unified review.
     *
     * Works seamlessly even when the original `.mp4` clip was deleted to free
     * space (`summary.videoPath == null`), preserving all saved form frames,
     * phase marks, flight points, and takeaways.
     */
    fun loadSavedSession(
        summary: ThrowSessionSummary,
        detail: ThrowSessionDetail?,
    ) {
        val frames = detail?.formFrames.orEmpty()
        val phases = detail?.phaseFrameIndices.orEmpty()
        val points = detail?.flightPoints.orEmpty()
        val analyzedFlight = if (points.size >= 2) {
            val releaseIdx = phases["release"]
            val releaseMs = releaseIdx?.takeIf { it in frames.indices }
                ?.let { summary.trimStartMs + frames[it].timestampMs }
            FlightMetricsAnalyzer.analyze(
                points = points,
                throwType = summary.throwType,
                isLeftHanded = summary.isLeftHanded,
                releaseTimestampMs = releaseMs,
                disc = summary.disc,
            )
        } else {
            null
        }

        batchPersist {
            formVideoPath = summary.videoPath
            proPlayer = summary.proPlayer
            throwType = summary.throwType
            isLeftHanded = summary.isLeftHanded
            selectedBagDiscId = summary.disc?.bagDiscId
            analysisStartMs = summary.trimStartMs
            analysisEndMs = summary.trimEndMs
            analysisFrameCount = frames.size.takeIf { it > 0 } ?: summary.frameCount
            phaseFrameIndices = phases
            verificationIndex = -1
            analysis = FormAnalysis(
                id = summary.id,
                date = summary.date,
                videoPath = summary.videoPath.orEmpty(),
                frames = frames,
                score = summary.formScore ?: 0.0,
            )
            proPhaseAngles = emptyMap()
            proDataWarnings = emptyList()
            flightPoints = points
            flightSummary = summary.flightSummary ?: analyzedFlight?.summary
            flightCues = analyzedFlight?.cues.orEmpty()
            flightQuality = null
            flightTouchUpSeeds = emptyList()
            flightIsManualTouchUp = false
        }
    }

    /** Reset all Form Coach session state and remove any persisted draft. */
    fun clearFormSession() {
        batchPersist {
            formVideoPath = null
            proPlayer = null
            throwType = ThrowTypes.BACKHAND
            isLeftHanded = false
            selectedBagDiscId = null
            analysisStartMs = 0L
            analysisEndMs = 0L
            analysisFrameCount = 0
            phaseFrameIndices = emptyMap()
            verificationIndex = -1
            analysis = null
            proPhaseAngles = emptyMap()
            proDataWarnings = emptyList()
            clearFlightTracking()
        }
    }

    /** Remap throw-specific phase keys (`reach_back` <-> `wind_up`) for [newThrowType]. */
    fun remapPhaseKeysForThrowType(newThrowType: String) {
        val remapped = ProBaselineDatabase.remapPhaseFrameIndices(phaseFrameIndices, newThrowType)
        if (remapped != phaseFrameIndices) {
            phaseFrameIndices = remapped
        }
    }

    /** Update [throwType] and remap phase keys in a single draft write. */
    fun setThrowTypeWithPhaseRemap(newThrowType: String) {
        batchPersist {
            throwType = newThrowType
            val remapped = ProBaselineDatabase.remapPhaseFrameIndices(phaseFrameIndices, newThrowType)
            if (remapped != phaseFrameIndices) {
                phaseFrameIndices = remapped
            }
        }
    }

    private inline fun batchPersist(block: () -> Unit) {
        val wasSuppressed = suppressPersist
        suppressPersist = true
        try {
            block()
        } finally {
            suppressPersist = wasSuppressed
        }
        persistDraftIfEnabled()
    }

    private fun persistDraftIfEnabled() {
        if (suppressPersist) return
        val backingStore = store ?: return
        val path = _formVideoPath.value
        if (path.isNullOrBlank()) {
            backingStore.remove(DRAFT_KEY)
            return
        }
        val payload = buildJsonObject {
            put("formVideoPath", JsonPrimitive(path))
            put("proPlayer", _proPlayer.value?.let(::JsonPrimitive) ?: JsonNull)
            put("throwType", JsonPrimitive(_throwType.value))
            put("isLeftHanded", JsonPrimitive(_isLeftHanded.value))
            put("selectedBagDiscId", _selectedBagDiscId.value?.let(::JsonPrimitive) ?: JsonNull)
            put("analysisStartMs", JsonPrimitive(_analysisStartMs.longValue))
            put("analysisEndMs", JsonPrimitive(_analysisEndMs.longValue))
            put("analysisFrameCount", JsonPrimitive(_analysisFrameCount.intValue))
            put(
                "phaseFrameIndices",
                JsonObject(_phaseFrameIndices.value.mapValues { JsonPrimitive(it.value) }),
            )
            put("verificationIndex", JsonPrimitive(_verificationIndex.intValue))
        }
        backingStore.putString(DRAFT_KEY, payload.toString())
    }

    private fun restoreDraft() {
        val backingStore = store ?: return
        val raw = backingStore.getString(DRAFT_KEY) ?: return
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        if (obj == null) {
            backingStore.remove(DRAFT_KEY)
            return
        }

        val videoPath = obj["formVideoPath"]?.asNonBlankStringOrNull()
        if (videoPath == null || !File(videoPath).isFile) {
            backingStore.remove(DRAFT_KEY)
            return
        }

        val parsedThrowType = obj["throwType"]?.asNonBlankStringOrNull()
            ?.takeIf { it == ThrowTypes.BACKHAND || it == ThrowTypes.FOREHAND }
            ?: ThrowTypes.BACKHAND
        val parsedPhases = (obj["phaseFrameIndices"] as? JsonObject)
            ?.entries
            ?.mapNotNull { (key, value) ->
                val index = (value as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }
                    ?: return@mapNotNull null
                key to index
            }
            ?.toMap()
            ?: emptyMap()

        suppressPersist = true
        try {
            _formVideoPath.value = videoPath
            _proPlayer.value = obj["proPlayer"]?.asNonBlankStringOrNull()
            _throwType.value = parsedThrowType
            _isLeftHanded.value = (obj["isLeftHanded"] as? JsonPrimitive)?.booleanOrNull ?: false
            _selectedBagDiscId.value = obj["selectedBagDiscId"]?.asNonBlankStringOrNull()
            _analysisStartMs.longValue =
                ((obj["analysisStartMs"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L)
            _analysisEndMs.longValue =
                ((obj["analysisEndMs"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L)
            _analysisFrameCount.intValue =
                ((obj["analysisFrameCount"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
            _phaseFrameIndices.value = parsedPhases
            _verificationIndex.intValue =
                ((obj["verificationIndex"] as? JsonPrimitive)?.intOrNull ?: -1).coerceAtLeast(-1)
        } finally {
            suppressPersist = false
        }
    }

    companion object {
        const val DRAFT_KEY = "workbench_draft"

        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        private fun JsonElement.asNonBlankStringOrNull(): String? {
            val primitive = this as? JsonPrimitive ?: return null
            if (primitive is JsonNull || !primitive.isString) return null
            return primitive.content.takeIf { it.isNotBlank() }
        }
    }
}
