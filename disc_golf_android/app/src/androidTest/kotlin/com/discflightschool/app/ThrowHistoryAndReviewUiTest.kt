package com.discflightschool.app

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.discflightschool.app.ui.AppNavHost
import com.discflightschool.app.ui.theme.DiscFlightSchoolTheme
import com.discflightschool.core.detection.FlightCurves
import com.discflightschool.core.detection.LaunchBands
import com.discflightschool.core.model.DiscCategories
import com.discflightschool.core.model.DiscSnapshot
import com.discflightschool.core.model.FlightSummary
import com.discflightschool.core.model.FlightTrackPoint
import com.discflightschool.core.model.FormFrame
import com.discflightschool.core.model.ThrowSessionDetail
import com.discflightschool.core.model.ThrowSessionSummary
import com.discflightschool.core.model.ThrowTypes
import java.io.File
import java.time.Instant
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented UI test verifying unified Throw History filters and reopening
 * a saved throw whose original `.mp4` clip was removed to free storage.
 */
@RunWith(AndroidJUnit4::class)
class ThrowHistoryAndReviewUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var appContext: Context
    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.getSharedPreferences("disc_flight_school", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(appContext.filesDir, "throws").deleteRecursively()
        container = AppContainer(appContext)
    }

    @Test
    fun savedThrowWithoutVideoOpensCleanlyFromHistoryIntoUnifiedReview() {
        val disc = DiscSnapshot(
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
        val summary = ThrowSessionSummary(
            id = "saved-throw-1",
            date = Instant.parse("2026-08-15T14:30:00Z"),
            throwType = ThrowTypes.BACKHAND,
            isLeftHanded = false,
            videoPath = null, // Original .mp4 deleted to free device storage
            trimStartMs = 1_000L,
            trimEndMs = 3_000L,
            disc = disc,
            formScore = 88.0,
            frameCount = 5,
            distanceFeet = 315.0,
            flightSummary = FlightSummary(
                hangTimeSeconds = 3.4,
                hangTimeTruncated = false,
                flightCurve = FlightCurves.S_CURVE,
                apparentLaunchBand = LaunchBands.LEVEL,
                apparentLaunchDeg = 11.5,
                pointCount = 6,
            ),
            hasDetail = true,
        )
        val detail = ThrowSessionDetail(
            id = "saved-throw-1",
            phaseFrameIndices = mapOf(
                "reach_back" to 0,
                "plant" to 1,
                "power_pocket" to 2,
                "release" to 3,
                "follow_through" to 4,
            ),
            formFrames = (0 until 5).map { idx ->
                FormFrame(
                    timestampMs = idx * 50L,
                    angles = mapOf("rightElbowAngle" to 92.0, "spineAngle" to 74.0),
                )
            },
            flightPoints = listOf(
                FlightTrackPoint(1_150L, 0.50, 0.68),
                FlightTrackPoint(1_450L, 0.55, 0.56),
                FlightTrackPoint(1_750L, 0.60, 0.46),
                FlightTrackPoint(2_050L, 0.62, 0.44),
                FlightTrackPoint(2_350L, 0.56, 0.52),
                FlightTrackPoint(2_650L, 0.49, 0.65),
            ),
        )
        container.throwSessionRepository.upsertSession(summary, detail)

        composeRule.setContent {
            DiscFlightSchoolTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    AppNavHost(startOnHome = true)
                }
            }
        }

        // Open Throw History from Home quick-review button
        composeRule.onNodeWithText("Review 1 saved throw").performClick()
        composeRule.onNodeWithText("Throw history").assertIsDisplayed()
        composeRule.onNodeWithText("Innova TeeBird (Star)", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("S-Curve", substring = true).assertIsDisplayed()

        // Tap saved throw to reopen unified Throw Review without source .mp4
        composeRule.onNodeWithText("Video removed (analytics kept)", substring = true).performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            container.workbench.analysis != null
        }
        composeRule.onNodeWithText("Throw review").assertIsDisplayed()
        composeRule.onNodeWithText("Original video removed · showing saved analytics").assertIsDisplayed()
        composeRule.onNodeWithText("Innova TeeBird (Star)").assertIsDisplayed()
    }
}
