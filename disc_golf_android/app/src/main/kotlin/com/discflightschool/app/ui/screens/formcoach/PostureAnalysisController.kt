package com.discflightschool.app.ui.screens.formcoach

import com.discflightschool.app.ui.WorkbenchState
import com.discflightschool.app.ui.components.PhaseMarker
import com.discflightschool.app.video.FrameExtractor
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.data.BagRepository
import com.discflightschool.core.data.FormHistoryRepository
import com.discflightschool.core.data.ThrowSessionRepository
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.FormSessionRecord
import com.discflightschool.core.model.ThrowSessionDetail
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes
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
    val suggestionsReady: Boolean = false,
)

/**
 * Pure-Kotlin state controller for the posture analysis screen.
 *
 * Owns pro filtering, throw-type phase remapping, deviation score & coaching
 * cue derivation, and idempotent session persistence across both
 * [FormHistoryRepository] and the unified [ThrowSessionRepository] (including
 * lazy per-throw detail blobs and disc snapshots).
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
        val score = if (database != null && pro != null) {
            val resolved = database.phaseAnglesWithFallback(pro, workbench.throwType)
            workbench.proPhaseAngles = resolved.angles
            workbench.proDataWarnings = resolved.qualityWarnings
            PostureMath.computeProDeviationScore(
                frames = current.frames,
                phaseAngles = resolved.angles,
                throwType = workbench.throwType,
                phaseFrameIndices = workbench.phaseFrameIndices.ifEmpty { null },
            )
        } else {
            workbench.proPhaseAngles = emptyMap()
            workbench.proDataWarnings = emptyList()
            null
        }

        val suggestions = FormSuggestions.generate(
            frames = current.frames,
            baseline = database,
            throwType = workbench.throwType,
            proPhaseAngles = workbench.proPhaseAngles.ifEmpty { null },
            phaseFrameIndices = workbench.phaseFrameIndices.ifEmpty { null },
            proName = workbench.proPlayer,
        )

        _state.value = PostureAnalysisUiState(
            players = filtered,
            deviationScore = score,
            suggestions = suggestions,
            suggestionsReady = true,
        )

        if (persistHistory) {
            val avgAngles = PostureMath.averageAngles(current.frames)
            val existingUnified = throwSessionRepository?.sessionById(current.id)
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
                    videoPath = current.videoPath,
                    trimStartMs = workbench.analysisStartMs,
                    trimEndMs = workbench.analysisEndMs,
                    disc = discSnapshot,
                    proPlayer = workbench.proPlayer,
                    formScore = score,
                    frameCount = current.frames.size,
                    avgAngles = avgAngles,
                    distanceFeet = existingDistance,
                    flightSummary = existingUnified?.flightSummary,
                    hasDetail = true,
                ),
                detail = ThrowSessionDetail(
                    id = current.id,
                    phaseFrameIndices = workbench.phaseFrameIndices.toMap(),
                    formFrames = current.frames,
                ),
            )
        }
    }

    suspend fun selectPro(proPlayer: String?) {
        workbench.proPlayer = proPlayer
        refreshDerived(persistHistory = true)
    }

    suspend fun selectThrowType(newThrowType: String) {
        workbench.setThrowTypeWithPhaseRemap(newThrowType)
        refreshDerived(persistHistory = true)
    }

    /** Attach, change, or clear the thrown disc for the current session. */
    fun selectDisc(bagDiscId: String?) {
        workbench.selectedBagDiscId = bagDiscId
        val sessionId = workbench.analysis?.takeIf { !it.isFailed }?.id ?: return
        val snapshot = bagDiscId?.let { bagRepository?.discById(it)?.toSnapshot() }
        throwSessionRepository?.setDisc(sessionId, snapshot)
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

        /** Where each pro phase angle sits on a given angle's waveform. */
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
            val fractions = listOf(0.0, 1.0 / 3.0, 2.0 / 3.0, 1.0)
            return phases.mapIndexedNotNull { index, phase ->
                val fraction = fractions.getOrNull(index) ?: return@mapIndexedNotNull null
                phase to (fraction * (frameCount - 1)).roundToInt().coerceIn(0, frameCount - 1)
            }.toMap()
        }

        private fun phaseShortLabel(phase: String): String = when (phase) {
            "reach_back" -> "RB"
            "wind_up" -> "WU"
            "power_pocket" -> "PP"
            "release" -> "Rel"
            "follow_through" -> "FT"
            else -> phase.take(2).uppercase(Locale.US)
        }
    }
}
