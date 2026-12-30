package com.discflightschool.core.posture

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.detection.LaunchBands
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import java.util.Locale

/**
 * Synthesizes plain-language insights connecting measured body mechanics
 * ([FormFrame]s + throw phases) to the observed 2-D [FlightSummary] and
 * [DiscSnapshot].
 *
 * Strict honesty rule: an insight is emitted only when BOTH the tracked flight
 * summary and measured pose/disc evidence directly support the connection.
 */
object FormFlightInsights {

    const val MAX_INSIGHTS = 2

    fun generate(
        frames: List<FormFrame>,
        phaseFrameIndices: Map<String, Int>?,
        throwType: String,
        flightSummary: FlightSummary?,
        disc: DiscSnapshot? = null,
    ): List<FormSuggestion> {
        if (frames.isEmpty() || flightSummary == null || flightSummary.pointCount < 2) {
            return emptyList()
        }

        val phaseAngles = PostureMath.extractAllPhaseAngles(
            frames = frames,
            throwType = throwType,
            phaseFrameIndices = phaseFrameIndices,
            windowRadius = 1,
        )
        val plantAngles = phaseAngles[ProBaselineDatabase.PLANT].orEmpty()
        val pocketAngles = phaseAngles["power_pocket"].orEmpty()
        val releaseAngles = phaseAngles["release"].orEmpty()

        val insights = ArrayList<FormSuggestion>(3)

        // 1. Nose-Up Risk correlated with upright release posture or cramped arm extension.
        if (flightSummary.apparentLaunchBand == LaunchBands.NOSE_UP_RISK) {
            val releaseSpine = releaseAngles["spineAngle"]?.let {
                ProBaselineDatabase.comparableAngle("spineAngle", it)
            }
            val releaseElbow = releaseAngles["rightElbowAngle"]
            when {
                releaseSpine != null && releaseSpine < 10.0 -> {
                    insights += FormSuggestion(
                        text = "Your steep apparent launch pairs with a very upright torso (${format1(releaseSpine)}° lean) at release. Leaning slightly over your toes helps keep the pull plane flat and the nose down.",
                        kbArticleId = "drill_posture_nose_angle",
                    )
                }
                releaseElbow != null && releaseElbow < 132.0 -> {
                    insights += FormSuggestion(
                        text = "Steep apparent launch paired with incomplete arm extension (${format1(releaseElbow)}° elbow at release) often indicates swooping upward out of the pocket. Focus on level extension and nose-down wrist tilt.",
                        kbArticleId = "drill_posture_nose_angle",
                    )
                }
                else -> {
                    insights += FormSuggestion(
                        text = "Apparent launch trajectory climbed steeply — check wrist angle ('pour the coffee') and pull-through plane to prevent air-bounce stalls.",
                        kbArticleId = "drill_posture_nose_angle",
                    )
                }
            }
        }

        // 2. Hyzer Arc correlated with lead-knee brace collapse or high-speed disc mismatch.
        if (flightSummary.flightCurve == FlightCurves.HYZER_ARC) {
            val leadKneeKey = if (throwType == ThrowTypes.BACKHAND) "rightKneeAngle" else "leftKneeAngle"
            val kneeAtPlant = plantAngles[leadKneeKey]
            val kneeAtRelease = releaseAngles[leadKneeKey]
            val kneeCollapse = if (kneeAtPlant != null && kneeAtRelease != null) {
                kneeAtPlant - kneeAtRelease
            } else {
                0.0
            }
            val hang = flightSummary.hangTimeSeconds
            when {
                kneeCollapse >= 10.0 && kneeAtRelease != null && kneeAtRelease < 160.0 -> {
                    insights += FormSuggestion(
                        text = "Lead knee softened from ${format1(kneeAtPlant!!)}° at plant to ${format1(kneeAtRelease)}° at release, bleeding forward momentum into an early hyzer fade. Firming up the brace transfers more speed into the disc.",
                        kbArticleId = "drill_plant_brace",
                    )
                }
                disc != null && disc.speed >= 10.0 && hang != null && !flightSummary.hangTimeTruncated && hang < 2.8 -> {
                    insights += FormSuggestion(
                        text = "${disc.displayName} (speed ${formatCompact(disc.speed)}) faded early (${format1(hang)}s hang). Pairing your current release speed with a 6–8 speed fairway will hold straighter longer.",
                        kbArticleId = "flight_tip_1",
                    )
                }
            }
        }

        // 3. Turnover correlated with backhand rounding or forehand elbow flare.
        if (flightSummary.flightCurve == FlightCurves.TURNOVER) {
            val pocketElbow = pocketAngles["rightElbowAngle"]
            when {
                throwType == ThrowTypes.BACKHAND && pocketElbow != null && pocketElbow > 115.0 -> {
                    insights += FormSuggestion(
                        text = "Your wide power-pocket elbow (${format1(pocketElbow)}°) can introduce off-axis torque and cause discs to turn over unexpectedly. Tucking closer to 90° creates cleaner spin.",
                        kbArticleId = "drill_power_pocket",
                    )
                }
                throwType == ThrowTypes.FOREHAND && pocketElbow != null && pocketElbow > 120.0 -> {
                    insights += FormSuggestion(
                        text = "Forehand turnover paired with a wide elbow (${format1(pocketElbow)}° in the pocket) often points to wrist roll / off-axis torque. Lead with a tucked elbow and keep palm up through release.",
                        kbArticleId = "drill_forehand_snap",
                    )
                }
                disc != null && disc.turn >= -1.0 -> {
                    insights += FormSuggestion(
                        text = "Even with ${disc.displayName} (${disc.flightNumbersLabel}), the disc held a turnover line — check release angle and smooth spin to eliminate wobble.",
                        kbArticleId = "flight_faq_4",
                    )
                }
            }
        }

        // 4. Positive reinforcement when clean body mechanics produce a Straight or S-Curve flight.
        if (insights.isEmpty() && (flightSummary.flightCurve == FlightCurves.S_CURVE || flightSummary.flightCurve == FlightCurves.STRAIGHT)) {
            val pocketElbow = pocketAngles["rightElbowAngle"]
            val cleanPocket = if (throwType == ThrowTypes.BACKHAND) {
                pocketElbow != null && pocketElbow in 68.0..112.0
            } else {
                pocketElbow != null && pocketElbow in 75.0..118.0
            }
            if (cleanPocket) {
                val discNote = disc?.let { " with your ${it.displayName}" } ?: ""
                insights += FormSuggestion(
                    text = "Clean power-pocket leverage (${format1(pocketElbow!!)}° elbow) translated directly into a controlled ${flightSummary.flightCurve!!.lowercase(Locale.US)} flight$discNote.",
                    kbArticleId = "flight_tip_3",
                )
            }
        }

        return insights.take(MAX_INSIGHTS)
    }

    private fun format1(v: Double): String = String.format(Locale.US, "%.1f", v)

    private fun formatCompact(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else format1(v)
}
