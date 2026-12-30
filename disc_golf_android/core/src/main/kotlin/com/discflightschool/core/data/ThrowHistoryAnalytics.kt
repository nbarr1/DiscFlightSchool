package com.discflightschool.core.data

import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes

/** Filter facet option for unified throw history. */
data class HistoryFilterOption(
    val key: String,
    val label: String,
)

/** Compact summary metrics for the currently filtered slice of throw history. */
data class ThrowHistoryStats(
    val totalCount: Int,
    val trackedFlightCount: Int,
    val avgFormScore: Double?,
    val bestDistanceFeet: Double?,
    val topFlightCurve: String?,
)

/**
 * Pure-JVM filtering, facet extraction, and trend aggregation for unified
 * [ThrowSessionSummary] history (Form + Flight + Disc).
 */
object ThrowHistoryAnalytics {

    /** Stable grouping key for a session's attached disc snapshot. */
    fun discKeyFor(session: ThrowSessionSummary): String? {
        val disc = session.disc ?: return null
        return disc.bagDiscId ?: "name:${disc.labelWithPlastic}"
    }

    /** Distinct discs present across [sessions], in recency order. */
    fun discFacets(sessions: List<ThrowSessionSummary>): List<HistoryFilterOption> {
        val seen = LinkedHashMap<String, String>()
        for (session in sessions) {
            val disc = session.disc ?: continue
            val key = discKeyFor(session) ?: continue
            seen.putIfAbsent(key, disc.labelWithPlastic)
        }
        return seen.entries.map { HistoryFilterOption(it.key, it.value) }
    }

    /** Distinct observed 2-D flight curves present across [sessions], in canonical display order. */
    fun flightCurveFacets(sessions: List<ThrowSessionSummary>): List<String> {
        val present = sessions.mapNotNull { it.flightSummary?.flightCurve }.toSet()
        if (present.isEmpty()) return emptyList()
        val canonical = listOf("Straight", "Hyzer Arc", "S-Curve", "Flex", "Turnover")
        val ordered = canonical.filter { it in present }
        val extras = present.filterNot { it in canonical }.sorted()
        return ordered + extras
    }

    /** Filter [sessions] by optional throw type, disc facet key, and flight curve. */
    fun filter(
        sessions: List<ThrowSessionSummary>,
        throwType: String? = null,
        discKey: String? = null,
        flightCurve: String? = null,
    ): List<ThrowSessionSummary> = sessions.filter { session ->
        (throwType == null || session.throwType == throwType) &&
            (discKey == null || discKeyFor(session) == discKey) &&
            (flightCurve == null || session.flightSummary?.flightCurve == flightCurve)
    }

    /** Chronological (oldest-to-newest) form score trend for [throwType], up to [n] entries. */
    fun formScoreTrend(
        sessions: List<ThrowSessionSummary>,
        throwType: String,
        n: Int = 10,
    ): List<Double> = ThrowSessionRepository.trendOf(sessions, throwType, n)
        .mapNotNull { it.formScore?.takeIf { s -> s.isFinite() } }

    /** Chronological (oldest-to-newest) self-reported throw distance trend (feet), up to [n] entries. */
    fun distanceTrendFeet(
        sessions: List<ThrowSessionSummary>,
        throwType: String? = null,
        n: Int = 12,
    ): List<Double> = sessions
        .asSequence()
        .filter { throwType == null || it.throwType == throwType }
        .filter { it.distanceFeet != null && it.distanceFeet.isFinite() && it.distanceFeet > 0.0 }
        .take(n.coerceAtLeast(1))
        .toList()
        .reversed()
        .mapNotNull { it.distanceFeet }

    /** Compute high-level summary stats for the visible filtered throw list. */
    fun summarize(sessions: List<ThrowSessionSummary>): ThrowHistoryStats {
        if (sessions.isEmpty()) {
            return ThrowHistoryStats(
                totalCount = 0,
                trackedFlightCount = 0,
                avgFormScore = null,
                bestDistanceFeet = null,
                topFlightCurve = null,
            )
        }
        val scores = sessions.mapNotNull { it.formScore?.takeIf { s -> s.isFinite() } }
        val distances = sessions.mapNotNull { it.distanceFeet?.takeIf { d -> d.isFinite() && d > 0.0 } }
        val curves = sessions.mapNotNull { it.flightSummary?.flightCurve }
        val topCurve = curves
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
        val trackedCount = sessions.count { (it.flightSummary?.pointCount ?: 0) >= 2 }

        return ThrowHistoryStats(
            totalCount = sessions.size,
            trackedFlightCount = trackedCount,
            avgFormScore = if (scores.isNotEmpty()) scores.average() else null,
            bestDistanceFeet = distances.maxOrNull(),
            topFlightCurve = topCurve,
        )
    }

    /** True when [sessions] includes both Backhand and Forehand entries. */
    fun hasBothThrowTypes(sessions: List<ThrowSessionSummary>): Boolean {
        val hasBh = sessions.any { it.throwType == ThrowTypes.BACKHAND }
        val hasFh = sessions.any { it.throwType == ThrowTypes.FOREHAND }
        return hasBh && hasFh
    }
}
