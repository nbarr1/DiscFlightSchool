package com.discflightschool.core

import com.discflightschool.core.model.ActiveHoleDraft
import com.discflightschool.core.model.Hindrance
import com.discflightschool.core.model.HoleScore
import com.discflightschool.core.model.PowerModifier
import com.discflightschool.core.model.PuttStyle
import com.discflightschool.core.model.RouletteResult
import com.discflightschool.core.model.ScoredRound
import com.discflightschool.core.model.ShotType
import com.discflightschool.core.model.ThrowRecord
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoredRoundTest {

    private val easyChallenge = RouletteResult(
        shotType = ShotType.FLAT,
        discName = "Putter",
        powerModifier = PowerModifier.FULL_POWER,
        hindrance = Hindrance.NONE,
        timestamp = Instant.parse("2026-01-01T00:00:00Z"),
    )

    private val hardChallenge = RouletteResult(
        shotType = ShotType.GRENADE, // +0.7
        discName = "Midrange",
        powerModifier = PowerModifier.OVERHAND, // +0.4
        hindrance = Hindrance.EYES_CLOSED, // +1.5 -> 3.6x
        timestamp = Instant.parse("2026-01-01T00:00:00Z"),
    )

    private fun holeScore(
        player: String,
        hole: Int,
        strokes: Int,
        par: Int = 3,
        challenge: RouletteResult = easyChallenge,
    ) = HoleScore(
        holeNumber = hole,
        par = par,
        strokes = strokes,
        throws = listOf(ThrowRecord(throwNumber = 1, challenge = challenge)),
        playerName = player,
    )

    @Test
    fun `rawScoreToPar reflects only played holes and equals totalRawStrokes minus totalPar when complete`() {
        val pars = ScoredRound.defaultCourse(holes = 18, defaultPar = 3)
        val start = Instant.parse("2026-05-01T10:00:00Z")

        val empty = ScoredRound(
            id = "r1",
            playerNames = listOf("Alice"),
            startedAt = start,
            coursePars = pars,
            scores = emptyList(),
        )
        assertEquals(0, empty.playedPar("Alice"))
        assertEquals(0, empty.rawScoreToPar("Alice"))

        val afterParHole1 = empty.copy(scores = listOf(holeScore("Alice", hole = 1, strokes = 3, par = 3)))
        assertEquals(3, afterParHole1.playedPar("Alice"))
        assertEquals(0, afterParHole1.rawScoreToPar("Alice"))

        val afterBogeyHole1 = empty.copy(scores = listOf(holeScore("Alice", hole = 1, strokes = 4, par = 3)))
        assertEquals(1, afterBogeyHole1.rawScoreToPar("Alice"))

        val after9 = empty.copy(
            scores = (1..9).map { hole ->
                holeScore("Alice", hole = hole, strokes = if (hole <= 2) 2 else 3, par = 3)
            },
        )
        assertEquals(27, after9.playedPar("Alice"))
        assertEquals(-2, after9.rawScoreToPar("Alice"))

        val complete = empty.copy(
            scores = (1..18).map { hole ->
                holeScore("Alice", hole = hole, strokes = if (hole == 1) 4 else 3, par = 3)
            },
        )
        assertEquals(54, complete.playedPar("Alice"))
        assertEquals(complete.totalRawStrokes("Alice") - complete.totalPar, complete.rawScoreToPar("Alice"))
        assertEquals(1, complete.rawScoreToPar("Alice"))
    }

    @Test
    fun `playedPar and currentHole track each player independently in multiplayer rounds`() {
        val round = ScoredRound(
            id = "r2",
            playerNames = listOf("Alice", "Bob"),
            startedAt = Instant.parse("2026-05-01T10:00:00Z"),
            coursePars = listOf(3, 4, 3),
            scores = listOf(
                holeScore("Alice", hole = 1, strokes = 3, par = 3),
                holeScore("Alice", hole = 2, strokes = 5, par = 4),
                holeScore("Bob", hole = 1, strokes = 2, par = 3),
            ),
        )

        assertEquals(7, round.playedPar("Alice"))
        assertEquals(3, round.playedPar("Bob"))
        assertEquals(1, round.rawScoreToPar("Alice"))
        assertEquals(-1, round.rawScoreToPar("Bob"))
        assertEquals(3, round.currentHole("Alice"))
        assertEquals(2, round.currentHole("Bob"))
        assertFalse(round.isComplete)

        val finished = round.copy(
            scores = round.scores + listOf(
                holeScore("Alice", hole = 3, strokes = 3, par = 3),
                holeScore("Bob", hole = 2, strokes = 4, par = 4),
                holeScore("Bob", hole = 3, strokes = 3, par = 3),
            ),
        )
        assertTrue(finished.isComplete)
    }

    @Test
    fun `HoleScore weightedScore amplifies birdies, zeroes par, and softens bogeys`() {
        val birdie = holeScore("Alice", hole = 1, strokes = 2, par = 3, challenge = hardChallenge)
        val par = holeScore("Alice", hole = 2, strokes = 3, par = 3, challenge = hardChallenge)
        val bogey = holeScore("Alice", hole = 3, strokes = 4, par = 3, challenge = hardChallenge)
        val doubleBogey = holeScore("Alice", hole = 4, strokes = 5, par = 3, challenge = hardChallenge)

        assertEquals(-3.6, birdie.weightedScore, 1e-12)
        assertEquals(0.0, par.weightedScore, 1e-12)
        assertEquals(1.0 / 3.6, bogey.weightedScore, 1e-12)
        assertEquals(2.0 / 3.6, doubleBogey.weightedScore, 1e-12)

        val round = ScoredRound(
            id = "r3",
            playerNames = listOf("Alice"),
            startedAt = Instant.EPOCH,
            coursePars = listOf(3, 3, 3, 3),
            scores = listOf(birdie, par, bogey, doubleBogey),
        )
        assertEquals(-3.6 + (1.0 / 3.6) + (2.0 / 3.6), round.totalWeightedScore("Alice"), 1e-12)
    }

    @Test
    fun `ScoredRound and ActiveHoleDraft round-trip through JSON including optional nulls`() {
        val puttChallenge = RouletteResult(
            shotType = ShotType.FLAT,
            discName = "Putter",
            powerModifier = PowerModifier.STANDSTILL,
            hindrance = Hindrance.NONE,
            puttStyle = PuttStyle.STRADDLE,
            timestamp = Instant.parse("2026-05-01T10:15:00Z"),
        )
        val round = ScoredRound(
            id = "round-42",
            playerNames = listOf("Alice", "Bob"),
            startedAt = Instant.parse("2026-05-01T10:00:00Z"),
            completedAt = Instant.parse("2026-05-01T11:30:00Z"),
            coursePars = listOf(3, 4),
            scores = listOf(holeScore("Alice", hole = 1, strokes = 2, par = 3, challenge = hardChallenge)),
            useWeighting = false,
        )
        assertEquals(round, ScoredRound.fromJson(round.toJson()))

        val draft = ActiveHoleDraft(
            roundId = "round-42",
            holeNumber = 2,
            currentThrows = listOf(ThrowRecord(1, hardChallenge, isPutt = false)),
            playerThrows = mapOf(
                "Alice" to listOf(
                    ThrowRecord(1, easyChallenge, isPutt = false),
                    ThrowRecord(2, puttChallenge, isPutt = true),
                ),
            ),
            playerStrokes = mapOf("Alice" to 2),
            completedPlayers = listOf("Alice"),
            activeChallenge = puttChallenge,
            isPutting = true,
        )
        assertEquals(draft, ActiveHoleDraft.fromJson(draft.toJson()))

        // Minimal / explicit-null optional fields decode to clean defaults.
        val minimal = ActiveHoleDraft.fromJson(
            Json.parseToJsonElement(
                """
                {
                  "roundId": "round-42",
                  "holeNumber": 1,
                  "activeChallenge": null,
                  "currentThrows": null,
                  "playerThrows": null,
                  "playerStrokes": null,
                  "completedPlayers": null
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals("round-42", minimal.roundId)
        assertEquals(1, minimal.holeNumber)
        assertTrue(minimal.currentThrows.isEmpty())
        assertTrue(minimal.playerThrows.isEmpty())
        assertTrue(minimal.playerStrokes.isEmpty())
        assertTrue(minimal.completedPlayers.isEmpty())
        assertNull(minimal.activeChallenge)
        assertFalse(minimal.isPutting)
    }
}
