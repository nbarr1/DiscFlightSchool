package com.discflightschool.app.ui.screens.formcoach

import com.discflightschool.app.ui.WorkbenchState
import com.discflightschool.app.ui.components.PhaseMarker
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.data.BagRepository
import com.discflightschool.core.data.FormHistoryRepository
import com.discflightschool.core.data.ThrowSessionRepository
import com.discflightschool.core.detection.DetectionQualityReport
import com.discflightschool.core.detection.FlightMetricsAnalyzer
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.FormSessionRecord
import com.discflightschool.core.model.ThrowSessionDetail
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes
import com.discflightschool.core.posture.AutoPhaseDetector
import com.discflightschool.core.posture.CompositeFormTargets
import com.discflightschool.core.posture.FormFlightInsights
import com.discflightschool.core.posture.FormSuggestion
import com.discflightschool.core.posture.FormSuggestions
import com.discflightschool.core.posture.PostureMath
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Derived UI state for [PostureAnalysisScreen]. */
data class PostureAnalysisUiState(
    val players: List<String> = emptyList(),
    val deviationScore: Double? = null,
    val suggestions: List<FormSuggestion> = emptyList(),
    val formFlightInsights: List<FormSuggestion> = emptyList(),
    val suggestionsReady: Boolean = false,
)

/**
 * Pure-Kotlin state controller for the posture analysis screen.
 *
 * Defaults to [CompositeFormTargets] (3-D anatomical target bands across all
 * five phases, including `plant` bracing) so every throw gets an immediate,
 * scientifically honest score and top-3 coaching cues without forcing pro
 * selection. Individual pro comparisons remain optional overrides.
 */
class PostureAnalysisController(
    private val workbench: WorkbenchState,
    private val formHistoryRepository: FormHistoryRepository,
    private val throwSessionRepository: ThrowSessionRepository? = null,
    private val bagRepository: BagRepository? = null,
    private val loadDatabase: suspend () -> ProBaselineDatabase?,
) {
    private val _state = MutableStateFlow(PostureAnalysisUiState())
    val state: StateFlow<PostureAnalysisUiState> = _state.asStateFlow()

    /** Recompute pro list, score, coaching cues, and upsert history when ready. */
    suspend fun refreshDerived(persistHistory: Boolean = true) {
        val database = loadDatabase()
        val filtered = filteredPlayers(database, workbench.throwType)

        if (workbench.proPlayer != null && workbench.proPlayer !in filtered) {
            workbench.proPlayer = null
        }

        val current = workbench.analysis
        if (current == null) {
            _state.update { it.copy(players = filtered) }
            return
        }

        if (current.isFailed || current.frames.isEmpty()) {
            workbench.proPhaseAngles = emptyMap()
            workbench.proDataWarnings = emptyList()
            workbench.verificationIndex = -1
            _state.value = PostureAnalysisUiState(
                players = filtered,
                deviationScore = null,
                suggestions = emptyList(),
                suggestionsReady = true,
            )
            return
        }

        val pro = workbench.proPlayer
        val phaseIndices = workbench.phaseFrameIndices.ifEmpty { null }
        val score: Double?
        val suggestions: List<FormSuggestion>

        if (database != null && pro != null) {
            val resolved = database.phaseAnglesWithFallback(pro, workbench.throwType)
            workbench.proPhaseAngles = resolved.angles
            workbench.proDataWarnings = buildList {
                add(PRO_2D_CAVEAT)
                addAll(resolved.qualityWarnings)
            }
            score = PostureMath.computePhaseMatchScore(
                frames = current.frames,
                phaseAngles = resolved.angles,
                throwType = workbench.throwType,
                phaseFrameIndices = phaseIndices,
            )
            suggestions = FormSuggestions.generate(
                frames = current.frames,
                baseline = database,
                throwType = workbench.throwType,
                proPhaseAngles = resolved.angles.ifEmpty { null },
                phaseFrameIndices = phaseIndices,
                proName = pro,
            )
        } else {
            workbench.proPhaseAngles = CompositeFormTargets.phaseIdeals(workbench.throwType)
            workbench.proDataWarnings = emptyList()
            score = CompositeFormTargets.computeCompositeScore(
                frames = current.frames,
                throwType = workbench.throwType,
                phaseFrameIndices = phaseIndices,
            )
            suggestions = FormSuggestions.generate(
                frames = current.frames,
                baseline = database,
                throwType = workbench.throwType,
                proPhaseAngles = null,
                phaseFrameIndices = phaseIndices,
                proName = null,
            )
        }

        val discForInsights = workbench.selectedBagDiscId
            ?.let { bagRepository?.discById(it)?.toSnapshot() }
            ?: throwSessionRepository?.sessionById(current.id)?.disc
        val effectiveFlightSummaryForUi = workbench.flightSummary
            ?: throwSessionRepository?.sessionById(current.id)?.flightSummary
        val insights = FormFlightInsights.generate(
            frames = current.frames,
            phaseFrameIndices = phaseIndices,
            throwType = workbench.throwType,
            flightSummary = effectiveFlightSummaryForUi,
            disc = discForInsights,
        )

        _state.value = PostureAnalysisUiState(
            players = filtered,
            deviationScore = score,
            suggestions = suggestions,
            formFlightInsights = insights,
            suggestionsReady = true,
        )

        if (persistHistory) {
            val avgAngles = PostureMath.averageAngles(current.frames)
            val existingUnified = throwSessionRepository?.sessionById(current.id)
            val existingDetail = if (workbench.flightPoints.isEmpty()) {
                throwSessionRepository?.loadDetail(current.id)
            } else {
                null
            }
            val effectiveFlightPoints = workbench.flightPoints.ifEmpty {
                existingDetail?.flightPoints ?: emptyList()
            }
            val effectiveFlightSummary = workbench.flightSummary ?: existingUnified?.flightSummary
            val existingDistance = existingUnified?.distanceFeet
                ?: formHistoryRepository.sessions.value
                    .firstOrNull { it.id == current.id }
                    ?.distanceFeet
            val discSnapshot = workbench.selectedBagDiscId
                ?.let { bagRepository?.discById(it)?.toSnapshot() }
                ?: existingUnified?.disc

            formHistoryRepository.upsertSession(
                FormSessionRecord(
                    id = current.id,
                    date = current.date,
                    score = score,
                    throwType = workbench.throwType,
                    proPlayer = workbench.proPlayer,
                    frameCount = current.frames.size,
                    avgAngles = avgAngles,
                    distanceFeet = existingDistance,
                ),
            )

            throwSessionRepository?.upsertSession(
                summary = ThrowSessionSummary(
                    id = current.id,
                    date = current.date,
                    throwType = workbench.throwType,
                    isLeftHanded = workbench.isLeftHanded,
                    videoPath = current.videoPath.ifBlank { null },
                    trimStartMs = workbench.analysisStartMs,
                    trimEndMs = workbench.analysisEndMs,
                    disc = discSnapshot,
                    proPlayer = workbench.proPlayer,
                    formScore = score,
                    frameCount = current.frames.size,
                    avgAngles = avgAngles,
                    distanceFeet = existingDistance,
                    flightSummary = effectiveFlightSummary,
                    hasDetail = true,
                ),
                detail = ThrowSessionDetail(
                    id = current.id,
                    phaseFrameIndices = workbench.phaseFrameIndices.toMap(),
                    formFrames = current.frames,
                    flightPoints = effectiveFlightPoints,
                ),
            )
        }
    }

    /** Re-run kinematic 5-phase detection on the currently loaded frames. */
    suspend fun autoDetectPhases() {
        val current = workbench.analysis ?: return
        if (current.isFailed || current.frames.isEmpty()) return
        val detected = AutoPhaseDetector.detectPhases(
            frames = current.frames,
            throwType = workbench.throwType,
            isLeftHanded = workbench.isLeftHanded,
        )
        workbench.phaseFrameIndices = detected.phaseFrameIndices
        refreshDerived(persistHistory = true)
    }

    /** Apply and persist tracked disc flight trajectory, metrics, and cues for the active throw. */
    fun applyFlightTracking(
        points: List<FlightTrackPoint>,
        summary: FlightSummary,
        cues: List<FormSuggestion>,
        quality: DetectionQualityReport,
        isManualTouchUp: Boolean,
        backendName: String? = workbench.flightBackendName,
        cameraMotions: List<com.discflightschool.core.detection.CameraMotionFrame> = workbench.flightCameraMotions,
        throwerMasks: List<com.discflightschool.app.pose.TimestampedPersonMask> = workbench.flightThrowerMasks,
    ) {
        workbench.flightPoints = points
        workbench.flightSummary = summary.takeIf { points.isNotEmpty() }
        workbench.flightCues = cues
        workbench.flightQuality = quality
        workbench.flightIsManualTouchUp = isManualTouchUp
        workbench.flightBackendName = backendName
        workbench.flightCameraMotions = cameraMotions
        workbench.flightThrowerMasks = throwerMasks
        refreshFormFlightInsights()
        persistFlightToSession()
    }

    /** Clear tracked flight trajectory from the workbench and persisted session. */
    fun clearFlightTracking() {
        workbench.clearFlightTracking()
        refreshFormFlightInsights()
        persistFlightToSession()
    }

    suspend fun selectPro(proPlayer: String?) {
        workbench.proPlayer = proPlayer
        refreshDerived(persistHistory = true)
    }

    suspend fun selectThrowType(newThrowType: String) {
        workbench.setThrowTypeWithPhaseRemap(newThrowType)
        recomputeFlightMetricsForSetup()
        refreshDerived(persistHistory = true)
    }

    /** Attach, change, or clear the thrown disc for the current session. */
    fun selectDisc(bagDiscId: String?) {
        workbench.selectedBagDiscId = bagDiscId
        val sessionId = workbench.analysis?.takeIf { !it.isFailed }?.id ?: return
        val snapshot = bagDiscId?.let { bagRepository?.discById(it)?.toSnapshot() }
        throwSessionRepository?.setDisc(sessionId, snapshot)
        if (workbench.flightPoints.isNotEmpty()) {
            recomputeFlightMetricsForSetup()
            persistFlightToSession()
        } else {
            refreshFormFlightInsights()
        }
    }

    private fun refreshFormFlightInsights() {
        val current = workbench.analysis
        if (current == null || current.isFailed || current.frames.isEmpty()) {
            _state.update { it.copy(formFlightInsights = emptyList()) }
            return
        }
        val discSnapshot = workbench.selectedBagDiscId
            ?.let { bagRepository?.discById(it)?.toSnapshot() }
            ?: throwSessionRepository?.sessionById(current.id)?.disc
        val insights = FormFlightInsights.generate(
            frames = current.frames,
            phaseFrameIndices = workbench.phaseFrameIndices.ifEmpty { null },
            throwType = workbench.throwType,
            flightSummary = workbench.flightSummary,
            disc = discSnapshot,
        )
        _state.update { it.copy(formFlightInsights = insights) }
    }

    private fun recomputeFlightMetricsForSetup() {
        val points = workbench.flightPoints
        if (points.isEmpty()) return
        val current = workbench.analysis
        val releaseIdx = workbench.phaseFrameIndices["release"]
        val releaseMs = if (current != null && releaseIdx != null && releaseIdx in current.frames.indices) {
            workbench.analysisStartMs + current.frames[releaseIdx].timestampMs
        } else {
            null
        }
        val discSnapshot = workbench.selectedBagDiscId
            ?.let { bagRepository?.discById(it)?.toSnapshot() }
            ?: current?.let { throwSessionRepository?.sessionById(it.id)?.disc }
        val recomputed = FlightMetricsAnalyzer.analyze(
            points = points,
            throwType = workbench.throwType,
            isLeftHanded = workbench.isLeftHanded,
            releaseTimestampMs = releaseMs,
            disc = discSnapshot,
        )
        workbench.flightSummary = recomputed.summary
        workbench.flightCues = recomputed.cues
        refreshFormFlightInsights()
    }

    private fun persistFlightToSession() {
        val current = workbench.analysis?.takeIf { !it.isFailed } ?: return
        val repo = throwSessionRepository ?: return
        val existing = repo.sessionById(current.id)
        val discSnapshot = workbench.selectedBagDiscId
            ?.let { bagRepository?.discById(it)?.toSnapshot() }
            ?: existing?.disc
        val avgAngles = existing?.avgAngles ?: PostureMath.averageAngles(current.frames)
        val summary = existing?.copy(
            throwType = workbench.throwType,
            isLeftHanded = workbench.isLeftHanded,
            disc = discSnapshot,
            flightSummary = workbench.flightSummary,
            hasDetail = true,
        ) ?: ThrowSessionSummary(
            id = current.id,
            date = current.date,
            throwType = workbench.throwType,
            isLeftHanded = workbench.isLeftHanded,
            videoPath = current.videoPath,
            trimStartMs = workbench.analysisStartMs,
            trimEndMs = workbench.analysisEndMs,
            disc = discSnapshot,
            proPlayer = workbench.proPlayer,
            formScore = _state.value.deviationScore,
            frameCount = current.frames.size,
            avgAngles = avgAngles,
            flightSummary = workbench.flightSummary,
            hasDetail = true,
        )
        repo.upsertSession(
            summary = summary,
            detail = ThrowSessionDetail(
                id = current.id,
                phaseFrameIndices = workbench.phaseFrameIndices.toMap(),
                formFrames = current.frames,
                flightPoints = workbench.flightPoints,
            ),
        )
    }

    fun startVerificationIfNeeded() {
        val current = workbench.analysis ?: return
        if (current.isFailed || current.frames.isEmpty()) return
        if (workbench.phaseFrameIndices.isNotEmpty() && workbench.verificationIndex < 0) {
            workbench.verificationIndex = 0
        }
    }

    /**
     * Advance verification to the next marked phase. Returns `true` when the
     * final phase has been approved and verification is complete.
     */
    fun approveCurrentPhase(sortedPhaseCount: Int): Boolean {
        val next = workbench.verificationIndex + 1
        return if (next < sortedPhaseCount) {
            workbench.verificationIndex = next
            false
        } else {
            workbench.verificationIndex = -1
            true
        }
    }

    /** Validate and persist a user-entered throw distance (blank clears). */
    fun saveDistance(sessionId: String, feet: Double?): Boolean {
        if (feet != null && (!feet.isFinite() || feet < MIN_DISTANCE_FEET || feet > MAX_DISTANCE_FEET)) {
            return false
        }
        val legacySaved = formHistoryRepository.setDistance(sessionId, feet)
        val unifiedSaved = throwSessionRepository?.setDistance(sessionId, feet) ?: false
        return legacySaved || unifiedSaved
    }

    companion object {
        const val MIN_DISTANCE_FEET = 1.0
        const val MAX_DISTANCE_FEET = 1500.0

        internal const val PRO_2D_CAVEAT =
            "Individual pro references were measured from 2D side-view clips; " +
                "compare shoulder and trunk angles qualitatively on 3/4 rear video."

        fun filteredPlayers(database: ProBaselineDatabase?, throwType: String): List<String> =
            database?.playerNames?.filter { database.hasThrowType(it, throwType) }.orEmpty()

        /** Ordered union of all angle keys observed on any frame of the analysis. */
        fun unionAngleKeys(frames: List<FormFrame>): List<String> =
            frames.flatMapTo(LinkedHashSet()) { it.angles.keys }.toList()

        /** Per-frame values for [angleKey], using `Double.NaN` for unmeasured frames. */
        fun angleSeries(frames: List<FormFrame>, angleKey: String): List<Double> =
            frames.map { it.angles[angleKey] ?: Double.NaN }

        /** Inclusive upper playback bound covered by the analysed frames. */
        fun endBoundMs(
            startMs: Long,
            frameCount: Int,
            intervalMs: Long = FrameExtractor.POSE_INTERVAL_MS,
        ): Long = if (frameCount <= 0) startMs else startMs + (frameCount - 1).toLong() * intervalMs

        fun throwTypeLabel(throwType: String): String =
            if (throwType == ThrowTypes.BACKHAND) "Backhand" else "Forehand"

        /**
         * Non-truncating formatter for distance input fields (e.g. `310.0` -> `"310"`,
         * `312.5` -> `"312.5"`, `312.25` -> `"312.25"`).
         */
        fun formatDistanceInput(feet: Double?): String {
            if (feet == null || !feet.isFinite()) return ""
            return BigDecimal.valueOf(feet).stripTrailingZeros().toPlainString()
        }

        fun parseDistanceInput(text: String): Double? =
            if (text.isBlank()) null else text.trim().toDoubleOrNull()

        fun isValidDistanceInput(text: String): Boolean {
            if (text.isBlank()) return true
            val entered = text.trim().toDoubleOrNull() ?: return false
            return entered.isFinite() && entered >= MIN_DISTANCE_FEET && entered <= MAX_DISTANCE_FEET
        }

        /** Where each target/pro phase angle sits on a given angle's waveform. */
        fun phaseMarkersFor(
            angleKeys: Set<String>,
            proPhaseAngles: Map<String, Map<String, Double>>,
            phaseFrameIndices: Map<String, Int>,
            phases: List<String>,
            frameCount: Int,
        ): Map<String, List<PhaseMarker>> {
            if (proPhaseAngles.isEmpty() || frameCount <= 0) return emptyMap()

            val hasMatchingMark = phases.any { it in phaseFrameIndices }
            val indices = if (hasMatchingMark) {
                phaseFrameIndices
            } else {
                evenlySpacedPhaseIndices(frameCount, phases)
            }

            return angleKeys.associateWith { angleKey ->
                phases.mapNotNull { phase ->
                    val angle = proPhaseAngles[phase]?.get(angleKey)?.takeIf { it.isFinite() }
                        ?: return@mapNotNull null
                    val frameIndex = indices[phase] ?: return@mapNotNull null
                    PhaseMarker(
                        t = if (frameCount > 1) {
                            (frameIndex.coerceIn(0, frameCount - 1).toDouble()) / (frameCount - 1)
                        } else {
                            0.0
                        },
                        angle = angle,
                        label = phaseShortLabel(phase),
                    )
                }
            }.filterValues { it.isNotEmpty() }
        }

        private fun evenlySpacedPhaseIndices(frameCount: Int, phases: List<String>): Map<String, Int> {
            val denom = (phases.size - 1).coerceAtLeast(1)
            return phases.mapIndexed { index, phase ->
                val fraction = index.toDouble() / denom
                phase to (fraction * (frameCount - 1)).roundToInt().coerceIn(0, frameCount - 1)
            }.toMap()
        }

        private fun phaseShortLabel(phase: String): String = when (phase) {
            "reach_back" -> "RB"
            "wind_up" -> "WU"
            ProBaselineDatabase.PLANT -> "PL"
            "power_pocket" -> "PP"
            "release" -> "Rel"
            "follow_through" -> "FT"
            else -> phase.take(2).uppercase(Locale.US)
        }
    }
}
