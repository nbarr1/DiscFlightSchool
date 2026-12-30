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
import com.discflightschool.core.model.ScoredRound
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented Compose UI tests covering first-launch onboarding, home hub
 * navigation cards, and active-round resume visibility.
 */
@RunWith(AndroidJUnit4::class)
class OnboardingAndHomeUiTest {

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
        container = AppContainer(appContext)
    }

    @Test
    fun onboardingWalkthroughCompletesAndLandsOnUnifiedHome() {
        composeRule.setContent {
            DiscFlightSchoolTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    AppNavHost(startOnHome = false)
                }
            }
        }

        composeRule.onNodeWithText("Welcome to\nDisc Flight School").assertIsDisplayed()
        composeRule.onNodeWithText("Next").performClick()
        composeRule.onNodeWithText("Form & Flight Tracking").assertIsDisplayed()
        composeRule.onNodeWithText("Skip").performClick()

        composeRule.onNodeWithText("Analyze Throw").assertIsDisplayed()
        composeRule.onNodeWithText("My Bag").assertIsDisplayed()
        composeRule.onNodeWithText("Disc Roulette").assertIsDisplayed()
        composeRule.onNodeWithText("Knowledge Base").assertIsDisplayed()
        assertTrue(container.appPreferences.onboardingComplete)
    }

    @Test
    fun homeSurfacesActiveRoundResumeBannerWhenRoundIsInProgress() {
        container.scoringRepository.startNewRound(
            playerNames = listOf("Alex"),
            customPars = ScoredRound.defaultCourse(holes = 9, defaultPar = 3),
        )

        composeRule.setContent {
            DiscFlightSchoolTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    AppNavHost(startOnHome = true)
                }
            }
        }

        composeRule.onNodeWithText("Resume active round").assertIsDisplayed()
        composeRule.onNodeWithText("Hole 1 of 9 · 1 player").assertIsDisplayed()
    }
}
