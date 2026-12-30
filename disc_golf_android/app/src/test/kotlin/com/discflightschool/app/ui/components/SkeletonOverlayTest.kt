package com.discflightschool.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.discflightschool.app.ui.theme.AppColors
import com.discflightschool.core.baseline.ProBaselineDatabase
import com.discflightschool.core.geometry.Vec2
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowTypes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM verification of skeleton mapping, lefty/forehand alignment, and phase-aware targets. */
class SkeletonOverlayTest {

    @Test
    fun `limbAngleKey keeps right-handed keys unchanged and mirrors left-handed limb keys`() {
        val keys = listOf(
            "rightElbowAngle",
            "leftElbowAngle",
            "rightKneeAngle",
            "leftKneeAngle",
            "spineAngle",
            "xFactor",
        )
        for (key in keys) {
            assertEquals(key, SkeletonOverlay.limbAngleKey(key, isLeftHanded = false))
        }

        assertEquals("leftElbowAngle", SkeletonOverlay.limbAngleKey("rightElbowAngle", isLeftHanded = true))
        assertEquals("rightElbowAngle", SkeletonOverlay.limbAngleKey("leftElbowAngle", isLeftHanded = true))
        assertEquals("leftKneeAngle", SkeletonOverlay.limbAngleKey("rightKneeAngle", isLeftHanded = true))
        assertEquals("rightKneeAngle", SkeletonOverlay.limbAngleKey("leftKneeAngle", isLeftHanded = true))
        assertEquals("spineAngle", SkeletonOverlay.limbAngleKey("spineAngle", isLeftHanded = true))
        assertEquals("xFactor", SkeletonOverlay.limbAngleKey("xFactor", isLeftHanded = true))
    }

    @Test
    fun `angleLabelsFor covers all four handedness and throw-type combinations`() {
        // RHBH: right arm throwing, right leg lead
        assertEquals(
            listOf(
                SkeletonOverlay.AngleLabel("PoseLandmarkType.rightElbow", "rightElbowAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.rightShoulder", "rightShoulderAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.rightKnee", "rightKneeAngle"),
            ),
            SkeletonOverlay.angleLabelsFor(isLeftHanded = false, throwType = ThrowTypes.BACKHAND),
        )

        // LHBH: physical left arm throwing (mirrored right* angle), physical left leg lead (mirrored rightKneeAngle)
        assertEquals(
            listOf(
                SkeletonOverlay.AngleLabel("PoseLandmarkType.leftElbow", "rightElbowAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.leftShoulder", "rightShoulderAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.leftKnee", "rightKneeAngle"),
            ),
            SkeletonOverlay.angleLabelsFor(isLeftHanded = true, throwType = ThrowTypes.BACKHAND),
        )

        // RHFH: right arm throwing, physical left leg lead (leftKneeAngle)
        assertEquals(
            listOf(
                SkeletonOverlay.AngleLabel("PoseLandmarkType.rightElbow", "rightElbowAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.rightShoulder", "rightShoulderAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.leftKnee", "leftKneeAngle"),
            ),
            SkeletonOverlay.angleLabelsFor(isLeftHanded = false, throwType = ThrowTypes.FOREHAND),
        )

        // LHFH: physical left arm throwing, physical right leg lead (mirrored leftKneeAngle)
        assertEquals(
            listOf(
                SkeletonOverlay.AngleLabel("PoseLandmarkType.leftElbow", "rightElbowAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.leftShoulder", "rightShoulderAngle"),
                SkeletonOverlay.AngleLabel("PoseLandmarkType.rightKnee", "leftKneeAngle"),
            ),
            SkeletonOverlay.angleLabelsFor(isLeftHanded = true, throwType = ThrowTypes.FOREHAND),
        )
    }

    @Test
    fun `resolvePhaseTargets falls back to IDEAL_ANGLES when pro data or frames are empty`() {
        assertEquals(
            SkeletonOverlay.IDEAL_ANGLES,
            SkeletonOverlay.resolvePhaseTargets(
                frameIndex = 0,
                frameCount = 20,
                throwType = ThrowTypes.BACKHAND,
                phaseFrameIndices = mapOf("reach_back" to 2),
                proPhaseAngles = emptyMap(),
            ),
        )
        assertEquals(
            SkeletonOverlay.IDEAL_ANGLES,
            SkeletonOverlay.resolvePhaseTargets(
                frameIndex = 0,
                frameCount = 0,
                throwType = ThrowTypes.BACKHAND,
                phaseFrameIndices = emptyMap(),
                proPhaseAngles = mapOf("reach_back" to mapOf("rightElbowAngle" to 165.0)),
            ),
        )
    }

    @Test
    fun `resolvePhaseTargets snaps to nearest marked phase ignoring plant with earlier tie-break`() {
        val proAngles = mapOf(
            "reach_back" to mapOf("rightElbowAngle" to 165.0),
            "power_pocket" to mapOf("rightElbowAngle" to 72.0, "leftElbowAngle" to Double.NaN),
            "release" to mapOf("rightElbowAngle" to 150.0),
            "follow_through" to mapOf("rightElbowAngle" to 110.0),
        )
        val marks = mapOf(
            "reach_back" to 4,
            "plant" to 6, // ignored by baseline lookup
            "power_pocket" to 10,
            "release" to 16,
            "follow_through" to 20,
        )

        // Midpoint between 4 and 10 is 7 -> earlier anchor (reach_back) wins tie-break.
        val atMidpoint = SkeletonOverlay.resolvePhaseTargets(7, 25, ThrowTypes.BACKHAND, marks, proAngles)
        assertEquals(165.0, atMidpoint.getValue("rightElbowAngle"), 1e-9)

        // Frame 8 is closer to power_pocket (10); NaN angle falls back to IDEAL_ANGLES.
        val atPowerPocket = SkeletonOverlay.resolvePhaseTargets(8, 25, ThrowTypes.BACKHAND, marks, proAngles)
        assertEquals(72.0, atPowerPocket.getValue("rightElbowAngle"), 1e-9)
        assertEquals(
            SkeletonOverlay.IDEAL_ANGLES.getValue("leftElbowAngle"),
            atPowerPocket.getValue("leftElbowAngle"),
            1e-9,
        )
        assertEquals(
            SkeletonOverlay.IDEAL_ANGLES.getValue("spineAngle"),
            atPowerPocket.getValue("spineAngle"),
            1e-9,
        )
    }

    @Test
    fun `resolvePhaseTargets uses fractional fallback when unmarked or only plant marked`() {
        val proAngles = mapOf(
            "wind_up" to mapOf("rightElbowAngle" to 105.0),
            "power_pocket" to mapOf("rightElbowAngle" to 85.0),
            "release" to mapOf("rightElbowAngle" to 145.0),
            "follow_through" to mapOf("rightElbowAngle" to 130.0),
        )
        val onlyPlant = mapOf("plant" to 5)

        // 31 frames -> anchors at 0, 10, 20, 30.
        assertEquals(
            105.0,
            SkeletonOverlay.resolvePhaseTargets(1, 31, ThrowTypes.FOREHAND, onlyPlant, proAngles)
                .getValue("rightElbowAngle"),
            1e-9,
        )
        assertEquals(
            85.0,
            SkeletonOverlay.resolvePhaseTargets(10, 31, ThrowTypes.FOREHAND, emptyMap(), proAngles)
                .getValue("rightElbowAngle"),
            1e-9,
        )
        assertEquals(
            145.0,
            SkeletonOverlay.resolvePhaseTargets(20, 31, ThrowTypes.FOREHAND, emptyMap(), proAngles)
                .getValue("rightElbowAngle"),
            1e-9,
        )
        assertEquals(
            130.0,
            SkeletonOverlay.resolvePhaseTargets(30, 31, ThrowTypes.FOREHAND, emptyMap(), proAngles)
                .getValue("rightElbowAngle"),
            1e-9,
        )
    }

    @Test
    fun `real pro baseline power pocket colors acute elbow good instead of static ideal bad`() {
        val db = ProBaselineDatabase.parse(locateAsset("pro_baseline_db.json").readText())
        val proName = db.playerNames.first { db.hasThrowType(it, ThrowTypes.BACKHAND) }
        val resolved = db.phaseAnglesWithFallback(proName, ThrowTypes.BACKHAND).angles
        val powerPocketTarget = resolved["power_pocket"]?.get("rightElbowAngle")
        assertTrue("Expected finite power_pocket elbow angle in baseline asset", powerPocketTarget != null)

        val targets = SkeletonOverlay.resolvePhaseTargets(
            frameIndex = 10,
            frameCount = 30,
            throwType = ThrowTypes.BACKHAND,
            phaseFrameIndices = mapOf("reach_back" to 2, "power_pocket" to 10, "release" to 18, "follow_through" to 25),
            proPhaseAngles = resolved,
        )
        val userElbow = powerPocketTarget!!
        assertEquals(AppColors.Good, SkeletonOverlay.angleColor("rightElbowAngle", userElbow, targets))
    }

    @Test
    fun `composite 5-phase targets include plant and color 3D power pocket green`() {
        val compositeIdeals = com.discflightschool.core.posture.CompositeFormTargets.phaseIdeals(ThrowTypes.BACKHAND)
        val marks = mapOf(
            "reach_back" to 2,
            ProBaselineDatabase.PLANT to 6,
            "power_pocket" to 10,
            "release" to 15,
            "follow_through" to 20,
        )
        val atPlant = SkeletonOverlay.resolvePhaseTargets(6, 25, ThrowTypes.BACKHAND, marks, compositeIdeals)
        assertEquals(
            compositeIdeals.getValue(ProBaselineDatabase.PLANT).getValue("rightKneeAngle"),
            atPlant.getValue("rightKneeAngle"),
            1e-9,
        )
        val atPocket = SkeletonOverlay.resolvePhaseTargets(10, 25, ThrowTypes.BACKHAND, marks, compositeIdeals)
        assertEquals(AppColors.Good, SkeletonOverlay.angleColor("rightElbowAngle", 88.0, atPocket))
        assertEquals(AppColors.Good, SkeletonOverlay.angleColor("rightShoulderAngle", 90.0, atPocket))
    }

    @Test
    fun `angleColor handles non-finite inputs, boundaries, custom targets, and signed xFactor`() {
        assertEquals(AppColors.Muted, SkeletonOverlay.angleColor("rightElbowAngle", null))
        assertEquals(AppColors.Muted, SkeletonOverlay.angleColor("rightElbowAngle", Double.NaN))
        assertEquals(AppColors.Muted, SkeletonOverlay.angleColor("rightElbowAngle", Double.POSITIVE_INFINITY))
        assertEquals(AppColors.Muted, SkeletonOverlay.angleColor("rightElbowAngle", Double.NEGATIVE_INFINITY))
        assertEquals(AppColors.Accent, SkeletonOverlay.angleColor("unknownAngle", 90.0))

        // Static rightElbowAngle ideal = 120.0 -> <10 Good, <25 Warning, >=25 Bad.
        assertEquals(AppColors.Good, SkeletonOverlay.angleColor("rightElbowAngle", 129.9))
        assertEquals(AppColors.Warning, SkeletonOverlay.angleColor("rightElbowAngle", 130.0))
        assertEquals(AppColors.Warning, SkeletonOverlay.angleColor("rightElbowAngle", 144.9))
        assertEquals(AppColors.Bad, SkeletonOverlay.angleColor("rightElbowAngle", 145.0))

        // Signed negative xFactor compares magnitude via ProBaselineDatabase.comparableAngle.
        val xTargets = mapOf("xFactor" to 45.0)
        assertEquals(AppColors.Good, SkeletonOverlay.angleColor("xFactor", -45.0, xTargets))
        assertEquals(AppColors.Good, SkeletonOverlay.angleColor("xFactor", -40.0, xTargets))
        assertEquals(AppColors.Bad, SkeletonOverlay.angleColor("xFactor", -10.0, xTargets))
    }

    @Test
    fun `confidenceColor respects empty map, missing key, and thresholds`() {
        assertEquals(AppColors.Accent, SkeletonOverlay.confidenceColor("any", emptyMap()))
        assertEquals(AppColors.Bad, SkeletonOverlay.confidenceColor("missing", mapOf("other" to 0.9)))
        assertEquals(AppColors.Accent, SkeletonOverlay.confidenceColor("k", mapOf("k" to 0.7)))
        assertEquals(AppColors.Warning, SkeletonOverlay.confidenceColor("k", mapOf("k" to 0.5)))
        assertEquals(AppColors.Bad, SkeletonOverlay.confidenceColor("k", mapOf("k" to 0.49)))
    }

    @Test
    fun `scalePoint and canvasToImage round-trip and guard zero canvas size`() {
        val pixelFrame = FormFrame(timestampMs = 0, imageWidth = 640.0, imageHeight = 360.0)
        val canvas = Size(320f, 180f)
        val scaled = SkeletonOverlay.scalePoint(Vec2(160.0, 90.0), canvas, pixelFrame)
        assertEquals(80f, scaled.x, 1e-4f)
        assertEquals(45f, scaled.y, 1e-4f)

        val roundTrip = SkeletonOverlay.canvasToImage(scaled, canvas, pixelFrame)
        assertEquals(160.0, roundTrip.x, 1e-4)
        assertEquals(90.0, roundTrip.y, 1e-4)

        // Normalized fallback
        val normalizedFrame = FormFrame(timestampMs = 0)
        val normScaled = SkeletonOverlay.scalePoint(Vec2(0.5, 0.25), canvas, normalizedFrame)
        assertEquals(160f, normScaled.x, 1e-4f)
        assertEquals(45f, normScaled.y, 1e-4f)

        // 640 fallback when no dimensions and coords > 1
        val legacyScaled = SkeletonOverlay.scalePoint(Vec2(320.0, 160.0), Size(640f, 640f), normalizedFrame)
        assertEquals(320f, legacyScaled.x, 1e-4f)
        assertEquals(160f, legacyScaled.y, 1e-4f)

        // Zero-size canvas returns (0, 0) without NaN/Infinity
        val zero = SkeletonOverlay.canvasToImage(Offset(10f, 20f), Size.Zero, pixelFrame)
        assertEquals(0.0, zero.x, 1e-9)
        assertEquals(0.0, zero.y, 1e-9)
    }

    @Test
    fun `nearestLandmark ignores non-adjustable joints and scales hit radius with density`() {
        val frame = FormFrame(
            timestampMs = 0,
            keyPoints = mapOf(
                "PoseLandmarkType.nose" to Vec2(100.0, 100.0),
                "PoseLandmarkType.rightElbow" to Vec2(200.0, 200.0),
            ),
            imageWidth = 400.0,
            imageHeight = 400.0,
        )
        val canvas = Size(400f, 400f)

        // Nose is not in ADJUSTABLE_LANDMARKS
        assertNull(SkeletonOverlay.nearestLandmark(Offset(100f, 100f), canvas, frame, thresholdPx = 30f))

        // Strict `< thresholdPx` check
        assertNull(SkeletonOverlay.nearestLandmark(Offset(230f, 200f), canvas, frame, thresholdPx = 30f))
        assertEquals(
            "PoseLandmarkType.rightElbow",
            SkeletonOverlay.nearestLandmark(Offset(229f, 200f), canvas, frame, thresholdPx = 30f),
        )

        // Density-aware overload: 28.dp = 28px at 1x (miss at 50px), 84px at 3x (hit at 50px)
        assertNull(
            SkeletonOverlay.nearestLandmark(
                tapPoint = Offset(250f, 200f),
                canvasSize = canvas,
                frame = frame,
                density = Density(1f),
                threshold = 28.dp,
            ),
        )
        assertEquals(
            "PoseLandmarkType.rightElbow",
            SkeletonOverlay.nearestLandmark(
                tapPoint = Offset(250f, 200f),
                canvasSize = canvas,
                frame = frame,
                density = Density(3f),
                threshold = 28.dp,
            ),
        )
    }

    private fun locateAsset(fileName: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val direct = File(dir, "src/main/assets/data/$fileName")
            if (direct.isFile) return direct
            val nested = File(dir, "disc_golf_android/app/src/main/assets/data/$fileName")
            if (nested.isFile) return nested
            val appNested = File(dir, "app/src/main/assets/data/$fileName")
            if (appNested.isFile) return appNested
            dir = dir.parentFile
        }
        error("Could not locate asset $fileName from ${File("").absolutePath}")
    }
}
