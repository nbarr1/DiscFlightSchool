package com.discflightschool.core

import com.discflightschool.core.model.FormAnalysis
import com.discflightschool.core.model.FormSessionRecord
import com.discflightschool.core.model.Hindrance
import com.discflightschool.core.model.PowerModifier
import com.discflightschool.core.model.RouletteResult
import com.discflightschool.core.model.ShotType
import com.discflightschool.core.model.ThrowTypes
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Persisted shapes must round-trip cleanly and reject synthetic legacy mock frames.
 */
class DataContractsTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun parse(raw: String) = json.parseToJsonElement(raw).jsonObject

    @Test
    fun `FormAnalysis treats legacy isMock JSON as failed with empty frames`() {
        val restored = FormAnalysis.fromJson(
            parse(
                """
                {
                  "id": "legacy-mock",
                  "date": "2026-05-07T00:00:00Z",
                  "videoPath": "/tmp/clip.mp4",
                  "frames": [{"timestamp": 0, "angles": {"rightElbowAngle": 120.0}, "keyPoints": {}}],
                  "score": 0.0,
                  "isMock": true,
                  "failureReason": null
                }
                """.trimIndent(),
            ),
        )

        assertTrue(restored.isFailed)
        assertTrue(restored.frames.isEmpty())
    }

    @Test
    fun `FormSessionRecord preserves the default throw type for legacy JSON`() {
        val record = FormSessionRecord.fromJson(
            parse(
                """
                {
                  "id": "form-1",
                  "date": "2026-05-07T00:00:00.000Z",
                  "score": 87,
                  "frameCount": 4,
                  "avgAngles": {"elbow": 123.4}
                }
                """.trimIndent(),
            ),
        )

        assertEquals(ThrowTypes.BACKHAND, record.throwType)
        assertEquals(123.4, record.avgAngles.getValue("elbow"), 1e-9)
    }

    @Test
    fun `a roulette result round-trips through JSON`() {
        val result = RouletteResult(
            shotType = ShotType.SCOOBER,
            discName = "Midrange",
            powerModifier = PowerModifier.X_STEP,
            hindrance = Hindrance.OFF_HAND,
            timestamp = Instant.parse("2026-05-07T12:34:56Z"),
        )

        val restored = RouletteResult.fromJson(result.toJson())

        assertEquals(result, restored)
        assertEquals(result.difficultyMultiplier, restored.difficultyMultiplier, 1e-12)
    }

    @Test
    fun `a form session record round-trips through JSON`() {
        val record = FormSessionRecord(
            id = "form-2",
            date = Instant.parse("2026-05-07T00:00:00Z"),
            score = 72.5,
            throwType = ThrowTypes.FOREHAND,
            proPlayer = "Wysocki",
            frameCount = 30,
            avgAngles = mapOf("rightElbowAngle" to 94.0),
        )

        assertEquals(record, FormSessionRecord.fromJson(record.toJson()))
    }
}
