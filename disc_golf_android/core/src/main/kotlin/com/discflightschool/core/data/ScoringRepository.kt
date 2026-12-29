package com.discflightschool.core.data

import com.discflightschool.core.model.ActiveHoleDraft
import com.discflightschool.core.model.HoleScore
import com.discflightschool.core.model.ScoredRound
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** Aggregate statistics across every completed round. */
data class ScoringStatistics(
    val totalRounds: Int,
    val playerScores: Map<String, List<Int>>,
    val playerRoundsPlayed: Map<String, Int>,
    val playerAverages: Map<String, Double>,
) {
    val isEmpty: Boolean get() = totalRounds == 0

    companion object {
        val EMPTY = ScoringStatistics(0, emptyMap(), emptyMap(), emptyMap())
    }
}

/**
 * The in-progress round and the archive of completed ones.
 *
 * A round is saved by id rather than appended. Completing a round, undoing the
 * last hole, and re-entering it re-triggers the save; appending would persist
 * the same round twice and double-count it in [statistics].
 */
class ScoringRepository(
    private val store: KeyValueStore,
    autoLoad: Boolean = true,
) {

    private val writeLock = Any()

    private val _currentRound = MutableStateFlow<ScoredRound?>(null)
    val currentRound: StateFlow<ScoredRound?> = _currentRound.asStateFlow()

    private val _savedRounds = MutableStateFlow<List<ScoredRound>>(emptyList())
    val savedRounds: StateFlow<List<ScoredRound>> = _savedRounds.asStateFlow()

    private val _currentPlayer = MutableStateFlow<String?>(null)
    val currentPlayer: StateFlow<String?> = _currentPlayer.asStateFlow()

    init {
        if (autoLoad) reload()
    }

    /** Reload saved rounds and any incomplete active round draft from the store. */
    fun reload() {
        synchronized(writeLock) {
            _savedRounds.value = loadSaved()
            val draft = loadDraftRound()
            if (draft != null && !draft.isComplete) {
                _currentRound.value = draft
                _currentPlayer.value = store.getString(ACTIVE_PLAYER_KEY)
                    ?.takeIf { it in draft.playerNames }
                    ?: draft.playerNames.firstOrNull()
            } else {
                if (draft != null) clearDraftStorage()
                _currentRound.value = null
                _currentPlayer.value = null
            }
        }
    }

    fun startNewRound(
        playerNames: List<String>,
        customPars: List<Int>? = null,
        useWeighting: Boolean = true,
        now: Instant = Instant.now(),
    ) {
        synchronized(writeLock) {
            val round = ScoredRound(
                id = now.toEpochMilli().toString(),
                playerNames = playerNames,
                startedAt = now,
                coursePars = customPars ?: ScoredRound.defaultCourse(),
                scores = emptyList(),
                useWeighting = useWeighting,
            )
            val initialPlayer = playerNames.firstOrNull()
            _currentRound.updateAndGet { round }
            _currentPlayer.updateAndGet { initialPlayer }
            store.remove(ACTIVE_HOLE_DRAFT_KEY)
            persistDraft(round, initialPlayer)
        }
    }

    fun setCurrentPlayer(playerName: String) {
        synchronized(writeLock) {
            _currentPlayer.updateAndGet { playerName }
            store.putString(ACTIVE_PLAYER_KEY, playerName)
        }
    }

    fun addHoleScore(score: HoleScore, now: Instant = Instant.now()) {
        synchronized(writeLock) {
            if (_currentPlayer.value == null) return

            val updated = _currentRound.updateAndGet { round ->
                if (round == null) return@updateAndGet null

                // Re-entering a hole replaces its record rather than creating a
                // duplicate (for example after navigation restored round progress).
                val updatedScores = round.scores.filterNot {
                    it.holeNumber == score.holeNumber && it.playerName == score.playerName
                } + score
                val willBeComplete = round.playerNames.all { player ->
                    updatedScores.filter { it.playerName == player }.map { it.holeNumber }.distinct().size >=
                        round.coursePars.size
                }

                round.copy(
                    completedAt = if (willBeComplete) now else null,
                    scores = updatedScores,
                )
            } ?: return

            if (updated.isComplete) {
                saveRound(updated)
                clearDraftStorage()
            } else {
                persistDraft(updated, _currentPlayer.value)
            }
        }
    }

    fun undoLastScore() {
        synchronized(writeLock) {
            var undone = false
            var removedRoundId: String? = null
            val updated = _currentRound.updateAndGet { round ->
                undone = false
                removedRoundId = null
                if (round == null || round.scores.isEmpty()) return@updateAndGet round
                undone = true
                val remainingScores = round.scores.dropLast(1)
                val next = round.copy(
                    // Reset completion, since a hole is being taken back.
                    completedAt = null,
                    scores = remainingScores,
                )
                if (next.isComplete) {
                    round.copy(scores = remainingScores)
                } else {
                    if (round.isComplete) removedRoundId = round.id
                    next
                }
            } ?: return
            if (!undone) return

            removedRoundId?.let { id ->
                val remaining = _savedRounds.updateAndGet { list -> list.filterNot { it.id == id } }
                persistSaved(remaining)
            }
            if (updated.isComplete) {
                saveRound(updated)
                clearDraftStorage()
            } else {
                persistDraft(updated, _currentPlayer.value)
            }
        }
    }

    fun clearCurrentRound() {
        synchronized(writeLock) {
            _currentRound.updateAndGet { null }
            _currentPlayer.updateAndGet { null }
            clearDraftStorage()
        }
    }

    fun saveHoleDraft(draft: ActiveHoleDraft?) {
        synchronized(writeLock) {
            if (draft == null) {
                store.remove(ACTIVE_HOLE_DRAFT_KEY)
            } else {
                store.putString(ACTIVE_HOLE_DRAFT_KEY, draft.toJson().toString())
            }
        }
    }

    fun loadHoleDraft(): ActiveHoleDraft? {
        val raw = store.getString(ACTIVE_HOLE_DRAFT_KEY) ?: return null
        return runCatching {
            ActiveHoleDraft.fromJson(json.parseToJsonElement(raw).jsonObject)
        }.getOrNull()
    }

    fun deleteRound(id: String) {
        synchronized(writeLock) {
            val remaining = _savedRounds.updateAndGet { list -> list.filterNot { it.id == id } }
            persistSaved(remaining)
        }
    }

    fun clearSavedRounds() {
        synchronized(writeLock) {
            _savedRounds.updateAndGet { emptyList() }
            store.remove(KEY)
        }
    }

    fun roundsForPlayer(playerName: String): List<ScoredRound> =
        _savedRounds.value.filter { playerName in it.playerNames }

    fun roundById(id: String): ScoredRound? = _savedRounds.value.firstOrNull { it.id == id }

    fun statistics(): ScoringStatistics {
        val completed = _savedRounds.value.filter { it.isComplete }
        if (completed.isEmpty()) return ScoringStatistics.EMPTY

        val playerScores = LinkedHashMap<String, MutableList<Int>>()
        val playerRoundsPlayed = LinkedHashMap<String, Int>()

        for (round in completed) {
            for (player in round.playerNames) {
                playerScores.getOrPut(player) { mutableListOf() } += round.rawScoreToPar(player)
                playerRoundsPlayed[player] = (playerRoundsPlayed[player] ?: 0) + 1
            }
        }

        return ScoringStatistics(
            totalRounds = completed.size,
            playerScores = playerScores.mapValues { it.value.toList() },
            playerRoundsPlayed = playerRoundsPlayed,
            playerAverages = playerScores
                .filterValues { it.isNotEmpty() }
                .mapValues { (_, scores) -> scores.sum().toDouble() / scores.size },
        )
    }

    private fun saveRound(round: ScoredRound) {
        if (!round.isComplete) return
        val updated = _savedRounds.updateAndGet { current ->
            val existing = current.indexOfFirst { it.id == round.id }
            if (existing == -1) {
                current + round
            } else {
                current.toMutableList().apply { set(existing, round) }
            }
        }
        persistSaved(updated)
    }

    private fun persistSaved(rounds: List<ScoredRound>) {
        store.putStringList(KEY, rounds.map { it.toJson().toString() })
    }

    private fun persistDraft(round: ScoredRound, playerName: String?) {
        store.putString(ACTIVE_ROUND_KEY, round.toJson().toString())
        if (playerName != null) {
            store.putString(ACTIVE_PLAYER_KEY, playerName)
        } else {
            store.remove(ACTIVE_PLAYER_KEY)
        }
    }

    private fun clearDraftStorage() {
        store.remove(ACTIVE_ROUND_KEY)
        store.remove(ACTIVE_PLAYER_KEY)
        store.remove(ACTIVE_HOLE_DRAFT_KEY)
    }

    private fun loadDraftRound(): ScoredRound? {
        val raw = store.getString(ACTIVE_ROUND_KEY) ?: return null
        return runCatching {
            ScoredRound.fromJson(json.parseToJsonElement(raw).jsonObject)
        }.getOrNull()
    }

    /**
     * Decode entry by entry: one corrupt record must not discard the rest of the
     * user's round history, and must not leave the repository unable to save.
     */
    private fun loadSaved(): List<ScoredRound> {
        val stored = store.getStringList(KEY) ?: return emptyList()
        val loaded = ArrayList<ScoredRound>(stored.size)
        for (entry in stored) {
            runCatching {
                ScoredRound.fromJson(json.parseToJsonElement(entry).jsonObject)
            }.onSuccess { loaded += it }
        }
        return loaded
    }

    companion object {
        const val KEY = "saved_rounds"
        const val ACTIVE_ROUND_KEY = "active_scored_round"
        const val ACTIVE_PLAYER_KEY = "active_scored_player"
        const val ACTIVE_HOLE_DRAFT_KEY = "active_hole_draft"
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    }
}
