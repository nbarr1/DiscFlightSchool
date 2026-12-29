package com.discflightschool.app.ui.screens.roulette

import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.data.ScoringRepository
import com.discflightschool.core.model.RouletteResult
import com.discflightschool.core.model.ScoredRound
import com.discflightschool.core.model.ThrowRecord
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoundPlayStateTest {

    private fun sampleRound(id: String = "round-1") = ScoredRound(
        id = id,
        playerNames = listOf("Alice", "Bob"),
        startedAt = Instant.parse("2026-12-28T12:00:00Z"),
        coursePars = listOf(3, 3, 4),
        scores = emptyList(),
        useWeighting = true,
    )

    private fun sampleChallenge(): RouletteResult = RouletteResult.generate(listOf("Buzzz"))

    @Test
    fun `reattaching same round preserves spun challenge and putting mode`() {
        val state = RoundPlayState()
        val round = sampleRound()
        state.attach(round)
        val challenge = sampleChallenge()
        state.challenge.value = challenge
        state.isPutting.value = true

        state.attach(round)

        assertEquals(challenge, state.challenge.value)
        assertTrue(state.isPutting.value)
    }

    @Test
    fun `attaching a new round or clearing resets challenge and putting mode`() {
        val state = RoundPlayState()
        state.attach(sampleRound("round-1"))
        state.challenge.value = sampleChallenge()
        state.isPutting.value = true

        state.attach(sampleRound("round-2"))
        assertNull(state.challenge.value)
        assertEquals(false, state.isPutting.value)

        state.challenge.value = sampleChallenge()
        state.isPutting.value = true
        state.clear()
        assertNull(state.challenge.value)
        assertEquals(false, state.isPutting.value)
        assertEquals(1, state.holeNumber.value)
    }

    @Test
    fun `persisted hole draft survives process death and is cleared on clear`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        val round = sampleRound("round-persist")
        val initial = RoundPlayState(repo)
        initial.attach(round)

        val thrownChallenge = sampleChallenge()
        val activeChallenge = sampleChallenge()
        val throwRecord = ThrowRecord(throwNumber = 1, challenge = thrownChallenge, isPutt = false)
        initial.currentThrows += throwRecord
        initial.playerThrows["Bob"] = listOf(throwRecord)
        initial.challenge.value = activeChallenge
        initial.isPutting.value = true
        initial.persistDraft()

        // Simulate process death by constructing fresh repository + RoundPlayState from same store
        val restored = RoundPlayState(ScoringRepository(store))
        restored.attach(round)

        assertEquals(1, restored.holeNumber.value)
        assertEquals(listOf(throwRecord), restored.currentThrows.toList())
        assertEquals(listOf(throwRecord), restored.playerThrows["Bob"])
        assertEquals(activeChallenge, restored.challenge.value)
        assertTrue(restored.isPutting.value)

        // Clearing removes the stored draft
        restored.clear()
        assertNull(ScoringRepository(store).loadHoleDraft())
    }
}
