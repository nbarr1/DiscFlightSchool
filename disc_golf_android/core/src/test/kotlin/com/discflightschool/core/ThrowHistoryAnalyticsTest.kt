package com.discflightschool.core

import com.discflightschool.core.data.ThrowHistoryAnalytics
import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.model.DiscCategories
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThrowHistoryAnalyticsTest {

    private val buzzz = DiscSnapshot(
        bagDiscId = "bag-buzzz",
        brand = "Discraft",
        mold = "Buzzz",
        category = DiscCategories.MIDRANGE,
        speed = 5.0,
        glide = 4.0,
        turn = -1.0,
        fade = 1.0,
        plastic = "ESP",
    )

    private val teebird = DiscSnapshot(
        bagDiscId = "bag-teebird",
        brand = "Innova",
        mold = "TeeBird",
        category = DiscCategories.FAIRWAY_DRIVER,
        speed = 7.0,
        glide = 5.0,
        turn = 0.0,
        fade = 2.0,
        plastic = "Star",
    )

    private fun session(
        id: String,
        epochSec: Long,
        throwType: String = ThrowTypes.BACKHAND,
        disc: DiscSnapshot? = null,
        score: Double? = 82.0,
        distanceFeet: Double? = null,
        curve: String? = null,
        videoPath: String? = "/tmp/$id.mp4",
    ): ThrowSessionSummary = ThrowSessionSummary(
        id = id,
        date = Instant.ofEpochSecond(epochSec),
        throwType = throwType,
        videoPath = videoPath,
        disc = disc,
        formScore = score,
        frameCount = 40,
        distanceFeet = distanceFeet,
        flightSummary = curve?.let { FlightSummary(hangTimeSeconds = 3.2, flightCurve = it, pointCount = 24) },
        hasDetail = true,
    )

    @Test
    fun `extracts disc and flight-curve facets in stable order`() {
        val sessions = listOf(
            session("s4", 400, disc = buzzz, curve = FlightCurves.TURNOVER),
            session("s3", 300, disc = teebird, curve = FlightCurves.STRAIGHT),
            session("s2", 200, disc = buzzz, curve = FlightCurves.HYZER_ARC),
            session("s1", 100, disc = null, curve = null),
        )

        val discs = ThrowHistoryAnalytics.discFacets(sessions)
        assertEquals(listOf("bag-buzzz", "bag-teebird"), discs.map { it.key })

        val curves = ThrowHistoryAnalytics.flightCurveFacets(sessions)
        assertEquals(
            listOf(FlightCurves.STRAIGHT, FlightCurves.HYZER_ARC, FlightCurves.TURNOVER),
            curves,
        )
    }

    @Test
    fun `filters across Throw Type, Bag Disc, and Flight Curve simultaneously`() {
        val sessions = listOf(
            session("bh-buzzz-s", 400, ThrowTypes.BACKHAND, buzzz, 88.0, 290.0, FlightCurves.STRAIGHT),
            session("bh-buzzz-h", 300, ThrowTypes.BACKHAND, buzzz, 80.0, 270.0, FlightCurves.HYZER_ARC),
            session("fh-teebird-h", 200, ThrowTypes.FOREHAND, teebird, 76.0, 260.0, FlightCurves.HYZER_ARC, videoPath = null),
            session("bh-teebird-s", 100, ThrowTypes.BACKHAND, teebird, 84.0, 310.0, FlightCurves.STRAIGHT),
        )

        assertTrue(ThrowHistoryAnalytics.hasBothThrowTypes(sessions))
        assertFalse(ThrowHistoryAnalytics.hasBothThrowTypes(sessions.filter { it.throwType == ThrowTypes.BACKHAND }))

        val hyzerOnly = ThrowHistoryAnalytics.filter(sessions, flightCurve = FlightCurves.HYZER_ARC)
        assertEquals(listOf("bh-buzzz-h", "fh-teebird-h"), hyzerOnly.map { it.id })

        val fhTeebirdHyzer = ThrowHistoryAnalytics.filter(
            sessions = sessions,
            throwType = ThrowTypes.FOREHAND,
            discKey = "bag-teebird",
            flightCurve = FlightCurves.HYZER_ARC,
        )
        assertEquals(listOf("fh-teebird-h"), fhTeebirdHyzer.map { it.id })
        // Video-deleted session stays intact and queryable
        assertNull(fhTeebirdHyzer.single().videoPath)
    }

    @Test
    fun `computes chronological form score trends, distance trends, and summary stats`() {
        // Stored newest-first (as ThrowSessionRepository maintains them)
        val sessions = listOf(
            session("newest", 300, ThrowTypes.BACKHAND, buzzz, score = 90.0, distanceFeet = 325.0, curve = FlightCurves.STRAIGHT),
            session("middle", 200, ThrowTypes.BACKHAND, buzzz, score = 84.0, distanceFeet = 300.0, curve = FlightCurves.STRAIGHT),
            session("oldest", 100, ThrowTypes.BACKHAND, teebird, score = 78.0, distanceFeet = 280.0, curve = FlightCurves.HYZER_ARC),
        )

        assertEquals(listOf(78.0, 84.0, 90.0), ThrowHistoryAnalytics.formScoreTrend(sessions, ThrowTypes.BACKHAND))
        assertEquals(listOf(280.0, 300.0, 325.0), ThrowHistoryAnalytics.distanceTrendFeet(sessions))

        val stats = ThrowHistoryAnalytics.summarize(sessions)
        assertEquals(3, stats.totalCount)
        assertEquals(3, stats.trackedFlightCount)
        assertEquals(84.0, stats.avgFormScore!!, 1e-6)
        assertEquals(325.0, stats.bestDistanceFeet!!, 1e-6)
        assertEquals(FlightCurves.STRAIGHT, stats.topFlightCurve)

        val empty = ThrowHistoryAnalytics.summarize(emptyList())
        assertEquals(0, empty.totalCount)
        assertNull(empty.avgFormScore)
        assertNull(empty.bestDistanceFeet)
        assertNull(empty.topFlightCurve)
    }
}
