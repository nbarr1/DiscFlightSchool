package com.discflightschool.core.posture

import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import java.util.Locale
import kotlin.math.abs

/** One coaching suggestion, optionally linked to a knowledge base drill or article. */
data class FormSuggestion(val text: String, val kbArticleId: String? = null)

/**
 * Turns measured deviations from [CompositeFormTargets] (default) or an optional
 * individual pro baseline into prioritized, plain-language coaching cues linked
 * directly to actionable drills.
 *
 * By default, cues are deduplicated per body segment and capped to the
 * [MAX_BEGINNER_SUGGESTIONS] (top 3) highest-impact fixes so beginners focus on
 * one concrete adjustment at a time instead of drowning in 15 raw angle alerts.
 */
object FormSuggestions {

    const val MAX_BEGINNER_SUGGESTIONS = 3

    private data class RankedSuggestion(
        val segment: String,
        val impact: Double,
        val suggestion: FormSuggestion,
    )

    /**
     * Generate prioritized coaching suggestions for an analysis.
     *
     * - When [proPhaseAngles] is null (the default), evaluates all five throw
     *   phases — including `plant` bracing — against [CompositeFormTargets].
     * - When [proPhaseAngles] and [baseline] are supplied, compares against
     *   that specific pro's phase snapshots.
     */
    fun generate(
        frames: List<FormFrame>,
        baseline: ProBaselineDatabase? = null,
        throwType: String = ThrowTypes.BACKHAND,
        proPhaseAngles: Map<String, Map<String, Double>>? = null,
        phaseFrameIndices: Map<String, Int>? = null,
        proName: String? = null,
        maxSuggestions: Int = MAX_BEGINNER_SUGGESTIONS,
    ): List<FormSuggestion> {
        if (frames.isEmpty()) return genericSuggestions(throwType)

        val candidates = ArrayList<RankedSuggestion>()
        var evaluatedCount = 0

        if (proPhaseAngles != null && proPhaseAngles.isNotEmpty() && baseline != null) {
            val summary = baseline.baselineSummary(throwType)
            val userPhaseAngles = PostureMath.extractUserPhaseAngles(
                frames = frames,
                throwType = throwType,
                phaseFrameIndices = phaseFrameIndices,
                windowRadius = 1,
            )

            for (phaseName in ProBaselineDatabase.phaseNames(throwType)) {
                val userAngles = userPhaseAngles[phaseName] ?: continue
                val proAngles = proPhaseAngles[phaseName] ?: continue
                val phaseStats = summary[phaseName]

                for ((appKey, userAngle) in userAngles) {
                    val refAngle = proAngles[appKey] ?: continue
                    val jsonKey = PostureMath.reverseAngleKey(appKey, throwType)
                    val refSD = jsonKey?.let { phaseStats?.get(it)?.get("sd") } ?: 15.0
                    if (!refAngle.isFinite() || !refSD.isFinite() || refSD == 0.0 || !userAngle.isFinite()) {
                        continue
                    }
                    val comparableUser = ProBaselineDatabase.comparableAngle(appKey, userAngle)
                    val deviationSD = (comparableUser - refAngle) / refSD
                    if (!deviationSD.isFinite()) continue

                    evaluatedCount++
                    if (abs(deviationSD) <= 1.0) continue

                    val cue = suggestionForAngle(
                        appKey = appKey,
                        phaseName = phaseName,
                        throwType = throwType,
                        userAngle = comparableUser,
                        refAngle = refAngle,
                        refLabel = proName ?: "pro",
                        deviationSD = deviationSD,
                    ) ?: continue

                    candidates += RankedSuggestion(
                        segment = segmentFor(appKey, throwType),
                        impact = abs(deviationSD) * impactWeight(appKey, phaseName),
                        suggestion = cue,
                    )
                }
            }
        } else {
            val targets = CompositeFormTargets.targetsFor(throwType)
            val userPhaseAngles = PostureMath.extractAllPhaseAngles(
                frames = frames,
                throwType = throwType,
                phaseFrameIndices = phaseFrameIndices,
                windowRadius = 1,
            )

            for ((phaseName, phaseTargets) in targets) {
                val userAngles = userPhaseAngles[phaseName] ?: continue
                for ((appKey, range) in phaseTargets) {
                    val userAngle = userAngles[appKey] ?: continue
                    if (!userAngle.isFinite()) continue
                    val comparableUser = ProBaselineDatabase.comparableAngle(appKey, userAngle)
                    val signedOutside = range.signedDeviation(comparableUser)
                    if (!signedOutside.isFinite()) continue

                    evaluatedCount++
                    // Small buffer (5°) avoids nagging over marginal edge readings.
                    if (abs(signedOutside) < 5.0) continue

                    val normalizedSeverity = signedOutside / 10.0
                    val cue = suggestionForTargetRange(
                        appKey = appKey,
                        phaseName = phaseName,
                        throwType = throwType,
                        userAngle = comparableUser,
                        range = range,
                        signedOutside = signedOutside,
                    ) ?: continue

                    candidates += RankedSuggestion(
                        segment = segmentFor(appKey, throwType),
                        impact = abs(normalizedSeverity) * impactWeight(appKey, phaseName),
                        suggestion = cue,
                    )
                }
            }

            // Plant-to-release lead-knee bracing check (Tervonen 2025):
            // Flag when the lead knee collapses noticeably between plant and release.
            val leadKneeKey = if (throwType == ThrowTypes.BACKHAND) "rightKneeAngle" else "leftKneeAngle"
            val kneeAtPlant = userPhaseAngles[ProBaselineDatabase.PLANT]?.get(leadKneeKey)
            val kneeAtRelease = userPhaseAngles["release"]?.get(leadKneeKey)
            if (kneeAtPlant != null && kneeAtRelease != null && kneeAtPlant.isFinite() && kneeAtRelease.isFinite()) {
                val collapseDeg = kneeAtPlant - kneeAtRelease
                if (collapseDeg >= 12.0 && kneeAtRelease < 158.0) {
                    candidates += RankedSuggestion(
                        segment = "lead_knee",
                        impact = (collapseDeg / 8.0) * 1.35,
                        suggestion = FormSuggestion(
                            "Your lead knee collapsed from ${format1(kneeAtPlant)}° at plant to " +
                                "${format1(kneeAtRelease)}° at release — brace and extend firmly " +
                                "through the front leg to transfer power into the disc.",
                            kbArticleId = "drill_plant_brace",
                        ),
                    )
                }
            }
        }

        if (candidates.isEmpty()) {
            return if (evaluatedCount > 0) positiveSuggestions() else insufficientMeasurementsSuggestions()
        }

        val limit = maxSuggestions.coerceAtLeast(1)
        val bestBySegment = LinkedHashMap<String, RankedSuggestion>()
        for (candidate in candidates.sortedByDescending { it.impact }) {
            bestBySegment.putIfAbsent(candidate.segment, candidate)
        }
        return bestBySegment.values
            .take(limit)
            .map { it.suggestion }
    }

    /** Build a phase-accurate coaching suggestion for one composite target range deviation. */
    fun suggestionForTargetRange(
        appKey: String,
        phaseName: String,
        throwType: String,
        userAngle: Double,
        range: AngleTargetRange,
        signedOutside: Double,
    ): FormSuggestion? {
        if (!userAngle.isFinite() || !signedOutside.isFinite() || signedOutside == 0.0) return null
        val isAbove = signedOutside > 0.0
        val user = format1(ProBaselineDatabase.comparableAngle(appKey, userAngle))
        val targetText = "target ${range.rangeLabel}"
        return buildCue(
            appKey = appKey,
            phaseName = phaseName,
            throwType = throwType,
            userText = "$user°",
            refText = targetText,
            isAbove = isAbove,
        )
    }

    /** Build a specific phase-accurate coaching suggestion for one SD deviation against a pro reference. */
    fun suggestionForAngle(
        appKey: String,
        phaseName: String,
        throwType: String,
        userAngle: Double,
        refAngle: Double,
        refLabel: String,
        deviationSD: Double,
    ): FormSuggestion? {
        if (!userAngle.isFinite() || !refAngle.isFinite() || !deviationSD.isFinite() || abs(deviationSD) <= 1.0) {
            return null
        }
        val user = format1(ProBaselineDatabase.comparableAngle(appKey, userAngle))
        val ref = format1(refAngle)
        return buildCue(
            appKey = appKey,
            phaseName = phaseName,
            throwType = throwType,
            userText = "$user°",
            refText = "$refLabel ($ref°)",
            isAbove = deviationSD > 0.0,
        )
    }

    private fun buildCue(
        appKey: String,
        phaseName: String,
        throwType: String,
        userText: String,
        refText: String,
        isAbove: Boolean,
    ): FormSuggestion? {
        val phaseLabel = phaseName.replace('_', ' ')
        val isForehand = throwType == ThrowTypes.FOREHAND

        return when (appKey) {
            "rightElbowAngle" -> if (isForehand) {
                val cue = when (phaseName) {
                    "wind_up" -> if (isAbove) {
                        "keep a relaxed bend during the wind-up so your elbow can lead forward"
                    } else {
                        "avoid cramping the arm too tightly during the wind-up"
                    }
                    "release" -> if (isAbove) {
                        "avoid locking the elbow stiffly—let the wrist snap smoothly through release"
                    } else {
                        "extend smoothly through release to maximize forehand leverage and spin"
                    }
                    else -> if (isAbove) {
                        "tuck the elbow closer to your hip through the pocket for cleaner forehand snap"
                    } else {
                        "open the elbow slightly as you accelerate to increase leverage at release"
                    }
                }
                FormSuggestion(
                    "Your throwing elbow at $phaseLabel ($userText) is " +
                        "${if (isAbove) "straighter" else "more bent"} than $refText — $cue.",
                    kbArticleId = "drill_forehand_snap",
                )
            } else {
                val cue = when (phaseName) {
                    "reach_back" -> if (isAbove) {
                        "keep a smooth, relaxed reach-back rather than locking the joint"
                    } else {
                        "extend your arm more smoothly away from your chest on the reach-back"
                    }
                    "power_pocket" -> if (isAbove) {
                        "bend the elbow toward ~90° and lead with the elbow to avoid rounding"
                    } else {
                        "keep roughly a 90° lever in the pocket so your forearm can whip cleanly"
                    }
                    "release" -> if (isAbove) {
                        "keep a smooth, relaxed follow-through after release"
                    } else {
                        "let your forearm whip out into full extension toward the target at release"
                    }
                    ProBaselineDatabase.PLANT -> if (isAbove) {
                        "start hinging into the pocket as the front foot plants"
                    } else {
                        "avoid collapsing the arm behind your torso before the front foot lands"
                    }
                    else -> if (isAbove) {
                        "let the arm swing through naturally on the follow-through"
                    } else {
                        "let the arm extend freely after release instead of pulling up short"
                    }
                }
                FormSuggestion(
                    "Your throwing elbow at $phaseLabel ($userText) is " +
                        "${if (isAbove) "straighter" else "more bent"} than $refText — $cue.",
                    kbArticleId = "drill_power_pocket",
                )
            }

            "rightShoulderAngle" -> if (isForehand) {
                val cue = if (isAbove) {
                    "keep your throwing arm closer to your torso through the swing to reduce wobble"
                } else {
                    "give your arm enough room away from your ribs to swing on a clean plane"
                }
                FormSuggestion(
                    "Your throwing shoulder at $phaseLabel ($userText) is " +
                        "${if (isAbove) "wider" else "tighter"} than $refText — $cue.",
                    kbArticleId = "drill_forehand_snap",
                )
            } else {
                val cue = when (phaseName) {
                    "reach_back" -> if (isAbove) {
                        "reach slightly out from your chest rather than wrapping behind your back"
                    } else {
                        "keep ~90° between upper arm and torso so the disc doesn't collapse into your chest"
                    }
                    "power_pocket" -> if (isAbove) {
                        "keep your upper arm near 90° to your torso in the pocket to prevent rounding"
                    } else {
                        "maintain space between your upper arm and chest so the disc pulls on a straight line"
                    }
                    else -> if (isAbove) {
                        "keep the shoulder on plane through release instead of swinging wide"
                    } else {
                        "let the throwing shoulder stay open near 90° through the hit"
                    }
                }
                FormSuggestion(
                    "Your throwing shoulder at $phaseLabel ($userText) is " +
                        "${if (isAbove) "above" else "below"} $refText — $cue.",
                    kbArticleId = "drill_power_pocket",
                )
            }

            "rightKneeAngle", "leftKneeAngle" -> {
                val side = PostureMath.kneeSideLabel(appKey, throwType) ?: return null
                val cue = if (side == "lead") {
                    if (!isAbove) {
                        if (phaseName == ProBaselineDatabase.PLANT || phaseName == "release" || phaseName == "power_pocket") {
                            "brace firmly and extend the front leg to transfer momentum into the throw"
                        } else {
                            "stay athletic without sinking too deep over the front knee"
                        }
                    } else {
                        "keep a slight athletic bend at load before driving into a firm brace"
                    }
                } else {
                    if (!isAbove) {
                        "avoid collapsing onto the back knee as you shift forward"
                    } else {
                        "load the trail leg with a slight athletic bend to push into the plant"
                    }
                }
                FormSuggestion(
                    "Your $side knee at $phaseLabel ($userText) is " +
                        "${if (isAbove) "above" else "below"} $refText — $cue.",
                    kbArticleId = "drill_plant_brace",
                )
            }

            "spineAngle" -> {
                val cue = if (!isAbove) {
                    "keep a balanced athletic hinge rather than hunching over the disc"
                } else {
                    "add a slight athletic hinge from the hips to hold a consistent swing plane"
                }
                FormSuggestion(
                    "Your trunk posture at $phaseLabel ($userText) is " +
                        "${if (isAbove) "more upright" else "more leaned"} than $refText — $cue.",
                    kbArticleId = "drill_posture_nose_angle",
                )
            }

            "xFactor" -> if (!isAbove) {
                FormSuggestion(
                    "Your hip-shoulder separation at $phaseLabel ($userText) is below $refText — " +
                        "let your hips start turning as the front foot plants while the shoulders stay coiled.",
                    kbArticleId = "drill_hip_shoulder_timing",
                )
            } else {
                null
            }

            "leftElbowAngle" -> if (!isForehand && !isAbove) {
                FormSuggestion(
                    "Your off-arm at $phaseLabel ($userText) is tucked tighter than $refText — " +
                        "punch the off-arm straight down toward your front hip as you plant to speed up rotation.",
                    kbArticleId = "drill_off_arm",
                )
            } else {
                null
            }

            else -> null
        }
    }

    private fun segmentFor(appKey: String, throwType: String): String = when (appKey) {
        "rightElbowAngle" -> "throwing_elbow"
        "rightShoulderAngle" -> "throwing_shoulder"
        "rightKneeAngle", "leftKneeAngle" -> "${PostureMath.kneeSideLabel(appKey, throwType) ?: appKey}_knee"
        "spineAngle" -> "trunk"
        "xFactor" -> "hip_shoulder"
        "leftElbowAngle" -> "off_arm"
        else -> appKey
    }

    private fun impactWeight(appKey: String, phaseName: String): Double = when {
        appKey == "rightElbowAngle" && phaseName in setOf("power_pocket", "release") -> 1.35
        (appKey == "rightKneeAngle" || appKey == "leftKneeAngle") &&
            phaseName in setOf(ProBaselineDatabase.PLANT, "release") -> 1.25
        appKey == "rightShoulderAngle" && phaseName == "power_pocket" -> 1.2
        appKey == "xFactor" && phaseName in setOf("reach_back", "wind_up", ProBaselineDatabase.PLANT) -> 1.15
        appKey == "spineAngle" && phaseName in setOf("power_pocket", "release") -> 1.05
        else -> 0.9
    }

    fun genericSuggestions(throwType: String): List<FormSuggestion> = listOf(
        FormSuggestion("Upload or record a throw video to get personalized coaching fixes."),
        FormSuggestion(
            if (throwType == ThrowTypes.FOREHAND) {
                "Focus on tucking your elbow near your hip and keeping your palm up through release."
            } else {
                "Focus on bracing over your front foot and pulling through a clean 90° power pocket."
            },
            kbArticleId = if (throwType == ThrowTypes.FOREHAND) "drill_forehand_snap" else "drill_power_pocket",
        ),
        FormSuggestion(
            "Film from a 3/4 rear angle (behind the tee and 25–35° to your chest side) in even light.",
        ),
    )

    fun positiveSuggestions(): List<FormSuggestion> = listOf(
        FormSuggestion(
            "Your measured angles sit inside the target form range — clean mechanics!",
            kbArticleId = "drill_plant_brace",
        ),
        FormSuggestion("Focus on smooth, repeatable timing from front-foot plant through release."),
        FormSuggestion("Keep filming from the 3/4 rear angle to track consistency across discs."),
    )

    fun insufficientMeasurementsSuggestions(): List<FormSuggestion> = listOf(
        FormSuggestion(
            "Not enough joint angles could be measured clearly in this clip to generate " +
                "reliable form cues.",
        ),
        FormSuggestion(
            "Set your phone on a tripod at a 3/4 rear angle (behind and slightly to your " +
                "open side) with your full body visible in good light, then try again.",
        ),
    )

    private fun format1(value: Double): String {
        val normalized = if (value == 0.0) 0.0 else value
        return String.format(Locale.US, "%.1f", normalized)
    }
}
