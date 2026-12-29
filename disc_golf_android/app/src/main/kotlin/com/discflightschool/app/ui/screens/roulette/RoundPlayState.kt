package com.discflightschool.app.ui.screens.roulette

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import com.discflightschool.core.data.ScoringRepository
import com.discflightschool.core.model.ActiveHoleDraft
import com.discflightschool.core.model.RouletteResult
import com.discflightschool.core.model.ScoredRound
import com.discflightschool.core.model.ThrowRecord

/**
 * App-scoped draft state so opening the scorecard or surviving process death
 * cannot discard a live hole's throws or spun challenge.
 */
class RoundPlayState(private val scoringRepository: ScoringRepository? = null) {
    var roundId: String? = null
    val holeNumber = mutableStateOf(1)
    val isPutting = mutableStateOf(false)
    val challenge = mutableStateOf<RouletteResult?>(null)
    val currentThrows = mutableStateListOf<ThrowRecord>()
    val playerThrows = mutableStateMapOf<String, List<ThrowRecord>>()
    val playerStrokes = mutableStateMapOf<String, Int>()
    val completedPlayers = mutableStateListOf<String>()

    fun attach(round: ScoredRound) {
        if (roundId == round.id) return
        roundId = round.id
        val firstIncomplete = (1..round.coursePars.size).firstOrNull { hole ->
            round.playerNames.any { player ->
                round.scores.none { it.holeNumber == hole && it.playerName == player }
            }
        } ?: (round.coursePars.size + 1)
        holeNumber.value = firstIncomplete
        isPutting.value = false
        challenge.value = null
        currentThrows.clear()
        playerThrows.clear()
        playerStrokes.clear()
        completedPlayers.clear()
        round.scores.filter { it.holeNumber == firstIncomplete }.forEach { score ->
            completedPlayers += score.playerName
            playerThrows[score.playerName] = score.throws
            playerStrokes[score.playerName] = score.strokes
        }

        // Restore any in-progress hole throws or active spun challenge from disk
        // when recovering from process death on the same round and hole.
        val draft = scoringRepository?.loadHoleDraft()
        if (draft != null && draft.roundId == round.id && draft.holeNumber == firstIncomplete) {
            isPutting.value = draft.isPutting
            challenge.value = draft.activeChallenge
            currentThrows.addAll(draft.currentThrows)
            draft.playerThrows.forEach { (player, throws) ->
                if (player !in completedPlayers && player in round.playerNames) {
                    playerThrows[player] = throws
                }
            }
        }
    }

    /** Persist the current hole's in-progress throws and challenge to storage. */
    fun persistDraft() {
        val activeId = roundId ?: return
        scoringRepository?.saveHoleDraft(
            ActiveHoleDraft(
                roundId = activeId,
                holeNumber = holeNumber.value,
                currentThrows = currentThrows.toList(),
                playerThrows = playerThrows.toMap(),
                playerStrokes = playerStrokes.toMap(),
                completedPlayers = completedPlayers.toList(),
                activeChallenge = challenge.value,
                isPutting = isPutting.value,
            ),
        )
    }

    fun clear() {
        roundId = null
        holeNumber.value = 1
        isPutting.value = false
        challenge.value = null
        currentThrows.clear()
        playerThrows.clear()
        playerStrokes.clear()
        completedPlayers.clear()
        scoringRepository?.saveHoleDraft(null)
    }
}
