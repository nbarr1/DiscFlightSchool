package com.discflightschool.core

import com.discflightschool.core.data.InMemoryKeyValueStore
import com.discflightschool.core.data.ScoringRepository
import com.discflightschool.core.model.ActiveHoleDraft
import com.discflightschool.core.model.Hindrance
import com.discflightschool.core.model.HoleScore
import com.discflightschool.core.model.PowerModifier
import com.discflightschool.core.model.RouletteResult
import com.discflightschool.core.model.ScoredRound
import com.discflightschool.core.model.ShotType
import com.discflightschool.core.model.ThrowRecord
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoringRepositoryTest {

    private fun challenge() = RouletteResult(
        shotType = ShotType.HYZER,
        powerModifier = PowerModifier.STANDSTILL,
        hindrance = Hindrance.NONE,
        timestamp = Instant.parse("2026-01-01T00:00:00Z"),
    )

    private fun holeScore(player: String, hole: Int, strokes: Int = 3, par: Int = 3) = HoleScore(
        holeNumber = hole,
        par = par,
        strokes = strokes,
        playerName = player,
        throws = listOf(ThrowRecord(throwNumber = 1, challenge = challenge())),
    )

    private fun playRound(repository: ScoringRepository, players: List<String>, holes: Int) {
        for (hole in 1..holes) {
            for (player in players) {
                repository.setCurrentPlayer(player)
                repository.addHoleScore(holeScore(player, hole))
            }
        }
    }

    private val holes = ScoredRound.defaultCourse().size

    @Test
    fun `a completed round is saved exactly once`() {
        val repository = ScoringRepository(InMemoryKeyValueStore())
        repository.startNewRound(listOf("Alice"))

        playRound(repository, listOf("Alice"), holes)

        assertEquals(1, repository.savedRounds.value.size)
    }

    @Test
    fun `undoing and re-entering the final hole does not save the round twice`() {
        // Saving on completion plus an unconditional append would persist the
        // same round a second time and double-count it in the statistics.
        val repository = ScoringRepository(InMemoryKeyValueStore())
        repository.startNewRound(listOf("Alice"))

        playRound(repository, listOf("Alice"), holes)
        assertEquals(1, repository.savedRounds.value.size)

        repository.undoLastScore()
        assertFalse(repository.currentRound.value!!.isComplete)

        repository.setCurrentPlayer("Alice")
        repository.addHoleScore(holeScore("Alice", holes, strokes = 4))

        assertEquals(
            "the round should be updated in place, not appended again",
            1,
            repository.savedRounds.value.size,
        )
        // And the correction should be the version that survives.
        assertEquals(4, repository.savedRounds.value.single().scores.last().strokes)
    }

    @Test
    fun `repeated undo and redo cycles never accumulate duplicates`() {
        val repository = ScoringRepository(InMemoryKeyValueStore())
        repository.startNewRound(listOf("Alice"))
        playRound(repository, listOf("Alice"), holes)

        for (i in 0 until 5) {
            repository.undoLastScore()
            repository.setCurrentPlayer("Alice")
            repository.addHoleScore(holeScore("Alice", holes, strokes = 3 + i))
        }

        assertEquals(1, repository.savedRounds.value.size)
    }

    @Test
    fun `statistics count a round once per player`() {
        val repository = ScoringRepository(InMemoryKeyValueStore())
        repository.startNewRound(listOf("Alice", "Bob"))

        playRound(repository, listOf("Alice", "Bob"), holes)

        repository.undoLastScore()
        repository.setCurrentPlayer("Bob")
        repository.addHoleScore(holeScore("Bob", holes))

        val stats = repository.statistics()
        assertEquals(1, stats.totalRounds)
        assertEquals(1, stats.playerRoundsPlayed["Alice"])
        assertEquals(1, stats.playerRoundsPlayed["Bob"])
    }

    @Test
    fun `one corrupt stored round does not discard the others`() {
        val good = ScoredRound(
            id = "good-1",
            playerNames = listOf("Alice"),
            startedAt = Instant.parse("2026-01-01T00:00:00Z"),
            completedAt = Instant.parse("2026-01-01T01:00:00Z"),
            coursePars = ScoredRound.defaultCourse(),
            scores = emptyList(),
        )

        val store = InMemoryKeyValueStore(
            mapOf(
                ScoringRepository.KEY to listOf(
                    good.toJson().toString(),
                    "{ this is not valid json",
                    """{"id": "missing-required-fields"}""",
                ),
            ),
        )

        val repository = ScoringRepository(store)

        assertEquals(1, repository.savedRounds.value.size)
        assertEquals("good-1", repository.savedRounds.value.single().id)
    }

    @Test
    fun `a fully corrupt store still leaves the repository usable`() {
        val store = InMemoryKeyValueStore(
            mapOf(ScoringRepository.KEY to listOf("nonsense", "also nonsense")),
        )
        val repository = ScoringRepository(store)

        assertTrue(repository.savedRounds.value.isEmpty())

        // Saving must still work after a bad load.
        repository.startNewRound(listOf("Alice"))
        playRound(repository, listOf("Alice"), holes)

        assertEquals(1, repository.savedRounds.value.size)
    }

    @Test
    fun `saved rounds survive a reload from the same store`() {
        val store = InMemoryKeyValueStore()
        val repository = ScoringRepository(store)
        repository.startNewRound(listOf("Alice"))
        playRound(repository, listOf("Alice"), holes)

        val reloaded = ScoringRepository(store)
        assertEquals(1, reloaded.savedRounds.value.size)
        assertEquals(holes, reloaded.savedRounds.value.single().scores.size)
    }

    @Test
    fun `undo clears the completed timestamp`() {
        val repository = ScoringRepository(InMemoryKeyValueStore())
        repository.startNewRound(listOf("Alice"))
        playRound(repository, listOf("Alice"), holes)

        assertTrue(repository.currentRound.value!!.completedAt != null)
        repository.undoLastScore()
        assertNull(repository.currentRound.value!!.completedAt)
    }

    @Test
    fun `undo on an empty round is a no-op`() {
        val repository = ScoringRepository(InMemoryKeyValueStore())
        repository.startNewRound(listOf("Alice"))
        repository.undoLastScore()
        assertTrue(repository.currentRound.value!!.scores.isEmpty())
    }

    @Test
    fun `addHoleScore without an active round is ignored`() {
        val repository = ScoringRepository(InMemoryKeyValueStore())
        repository.addHoleScore(holeScore("Alice", 1))
        assertNull(repository.currentRound.value)
    }

    @Test
    fun `statistics are empty when nothing is saved`() {
        assertTrue(ScoringRepository(InMemoryKeyValueStore()).statistics().isEmpty)
    }

    @Test
    fun `roundById returns null for an unknown id`() {
        assertNull(ScoringRepository(InMemoryKeyValueStore()).roundById("nope"))
    }

    @Test
    fun `weighted scoring reflects the difficulty of the throws taken`() {
        val hardChallenge = RouletteResult(
            shotType = ShotType.GRENADE,
            powerModifier = PowerModifier.OVERHAND,
            hindrance = Hindrance.EYES_CLOSED,
            timestamp = Instant.parse("2026-01-01T00:00:00Z"),
        )
        val doubleBogey = HoleScore(
            holeNumber = 1,
            par = 3,
            strokes = 5,
            playerName = "Alice",
            throws = listOf(ThrowRecord(1, hardChallenge)),
        )
        assertEquals(2, doubleBogey.rawScore)
        assertEquals(3.6, doubleBogey.averageMultiplier, 1e-12)
        assertEquals(2.0 / 3.6, doubleBogey.weightedScore, 1e-12)

        val birdie = doubleBogey.copy(strokes = 2)
        assertEquals(-1, birdie.rawScore)
        assertEquals(-3.6, birdie.weightedScore, 1e-12)

        val par = doubleBogey.copy(strokes = 3)
        assertEquals(0, par.rawScore)
        assertEquals(0.0, par.weightedScore, 1e-12)
    }

    @Test
    fun `a deleted round is gone from the store as well`() {
        val store = InMemoryKeyValueStore()
        val repository = ScoringRepository(store)
        repository.startNewRound(listOf("Alice"))
        playRound(repository, listOf("Alice"), holes)
        val id = repository.savedRounds.value.single().id

        repository.deleteRound(id)

        assertTrue(repository.savedRounds.value.isEmpty())
        assertTrue(ScoringRepository(store).savedRounds.value.isEmpty())
    }

    @Test
    fun `in-progress round and current player survive reload from store`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        repo.startNewRound(listOf("Alice", "Bob"), customPars = listOf(3, 4, 3))
        repo.addHoleScore(holeScore("Alice", hole = 1, strokes = 3))
        repo.setCurrentPlayer("Bob")

        val reloaded = ScoringRepository(store)
        assertNotNull(reloaded.currentRound.value)
        assertEquals(1, reloaded.currentRound.value!!.scores.size)
        assertEquals("Bob", reloaded.currentPlayer.value)
        assertFalse(reloaded.currentRound.value!!.isComplete)
    }

    @Test
    fun `completed round clears active draft and stale completed draft is cleaned on reload`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        repo.startNewRound(listOf("Alice"), customPars = listOf(3, 3))
        repo.saveHoleDraft(ActiveHoleDraft(roundId = repo.currentRound.value!!.id, holeNumber = 1))
        playRound(repo, listOf("Alice"), holes = 2)

        val reloaded = ScoringRepository(store)
        assertNull(reloaded.currentRound.value)
        assertNull(reloaded.currentPlayer.value)
        assertNull(reloaded.loadHoleDraft())
        assertEquals(1, reloaded.savedRounds.value.size)

        // Even if a stale completed draft exists in the store, reload clears it.
        val completed = reloaded.savedRounds.value.single()
        store.putString(ScoringRepository.ACTIVE_ROUND_KEY, completed.toJson().toString())
        store.putString(ScoringRepository.ACTIVE_PLAYER_KEY, "Alice")

        val afterStale = ScoringRepository(store)
        assertNull(afterStale.currentRound.value)
        assertNull(afterStale.currentPlayer.value)
        assertNull(store.getString(ScoringRepository.ACTIVE_ROUND_KEY))
        assertNull(store.getString(ScoringRepository.ACTIVE_PLAYER_KEY))
    }

    @Test
    fun `clearCurrentRound removes active round, player, and hole draft from store`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        repo.startNewRound(listOf("Alice"), customPars = listOf(3, 3))
        repo.addHoleScore(holeScore("Alice", hole = 1))
        repo.saveHoleDraft(ActiveHoleDraft(roundId = repo.currentRound.value!!.id, holeNumber = 2))

        repo.clearCurrentRound()

        assertNull(repo.currentRound.value)
        assertNull(repo.currentPlayer.value)
        assertNull(repo.loadHoleDraft())
        assertNull(ScoringRepository(store).currentRound.value)
    }

    @Test
    fun `undoLastScore on a completed round removes it from savedRounds and disk and re-persists draft`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        repo.startNewRound(listOf("Alice"), customPars = listOf(3, 3))
        playRound(repo, listOf("Alice"), holes = 2)
        assertEquals(1, repo.savedRounds.value.size)

        repo.undoLastScore()

        assertTrue(repo.savedRounds.value.isEmpty())
        assertFalse(repo.currentRound.value!!.isComplete)

        val reloaded = ScoringRepository(store)
        assertTrue(reloaded.savedRounds.value.isEmpty())
        assertNotNull(reloaded.currentRound.value)
        assertEquals(1, reloaded.currentRound.value!!.scores.size)
        assertEquals("Alice", reloaded.currentPlayer.value)
    }

    @Test
    fun `saveHoleDraft and loadHoleDraft persist, clear, and tolerate corrupt JSON`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        val draft = ActiveHoleDraft(
            roundId = "r1",
            holeNumber = 3,
            currentThrows = listOf(ThrowRecord(1, challenge())),
            playerStrokes = mapOf("Alice" to 1),
            activeChallenge = challenge(),
            isPutting = true,
        )

        repo.saveHoleDraft(draft)
        assertEquals(draft, ScoringRepository(store).loadHoleDraft())

        repo.saveHoleDraft(null)
        assertNull(repo.loadHoleDraft())

        store.putString(ScoringRepository.ACTIVE_HOLE_DRAFT_KEY, "{not-valid-json")
        assertNull(repo.loadHoleDraft())
    }

    @Test
    fun `autoLoad false defers loading saved rounds and active draft until reload`() {
        val store = InMemoryKeyValueStore()
        val writer = ScoringRepository(store)
        writer.startNewRound(listOf("Alice"), customPars = listOf(3))
        playRound(writer, listOf("Alice"), holes = 1)
        writer.startNewRound(listOf("Bob"), customPars = listOf(3, 3))
        writer.addHoleScore(holeScore("Bob", hole = 1))

        val lazyRepo = ScoringRepository(store, autoLoad = false)
        assertTrue(lazyRepo.savedRounds.value.isEmpty())
        assertNull(lazyRepo.currentRound.value)
        assertNull(lazyRepo.currentPlayer.value)

        lazyRepo.reload()
        assertEquals(1, lazyRepo.savedRounds.value.size)
        assertNotNull(lazyRepo.currentRound.value)
        assertEquals("Bob", lazyRepo.currentPlayer.value)
    }

    @Test
    fun `reload falls back to first player when ACTIVE_PLAYER_KEY is invalid and survives corrupt ACTIVE_ROUND_KEY`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        repo.startNewRound(listOf("Alice", "Bob"), customPars = listOf(3, 3))
        repo.addHoleScore(holeScore("Alice", hole = 1))

        // Corrupt ACTIVE_PLAYER_KEY to a player not in the round.
        store.putString(ScoringRepository.ACTIVE_PLAYER_KEY, "GhostPlayer")
        val reloadedInvalidPlayer = ScoringRepository(store)
        assertNotNull(reloadedInvalidPlayer.currentRound.value)
        assertEquals("Alice", reloadedInvalidPlayer.currentPlayer.value)

        // Corrupt ACTIVE_ROUND_KEY JSON must not throw and must clear active state.
        store.putString(ScoringRepository.ACTIVE_ROUND_KEY, "{not-valid-json")
        val reloadedCorruptRound = ScoringRepository(store)
        assertNull(reloadedCorruptRound.currentRound.value)
        assertNull(reloadedCorruptRound.currentPlayer.value)
    }

    @Test
    fun `undoLastScore keeps round archived and clears draft when round remains complete`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        repo.startNewRound(listOf("Alice"), customPars = listOf(3, 3))
        playRound(repo, listOf("Alice"), holes = 2)
        // Simulate an out-of-contract extra hole added after completion.
        repo.addHoleScore(holeScore("Alice", hole = 3, strokes = 4))
        assertEquals(1, repo.savedRounds.value.size)
        assertEquals(3, repo.currentRound.value!!.scores.size)

        repo.undoLastScore()

        assertTrue(repo.currentRound.value!!.isComplete)
        assertEquals(2, repo.currentRound.value!!.scores.size)
        assertEquals(1, repo.savedRounds.value.size)
        assertEquals(2, repo.savedRounds.value.single().scores.size)
        assertNull(store.getString(ScoringRepository.ACTIVE_ROUND_KEY))
    }

    @Test
    fun `clearSavedRounds removes every completed round from memory and storage`() {
        val store = InMemoryKeyValueStore()
        val repo = ScoringRepository(store)
        repo.startNewRound(
            listOf("Alice"),
            customPars = listOf(3),
            now = Instant.parse("2026-12-29T10:00:00Z"),
        )
        playRound(repo, listOf("Alice"), holes = 1)
        repo.startNewRound(
            listOf("Bob"),
            customPars = listOf(3),
            now = Instant.parse("2026-12-29T11:00:00Z"),
        )
        playRound(repo, listOf("Bob"), holes = 1)
        assertEquals(2, repo.savedRounds.value.size)

        repo.clearSavedRounds()

        assertTrue(repo.savedRounds.value.isEmpty())
        assertTrue(ScoringRepository(store).savedRounds.value.isEmpty())
    }
}
