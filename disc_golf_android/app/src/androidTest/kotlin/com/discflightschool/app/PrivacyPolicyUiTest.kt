package com.discflightschool.app

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.discflightschool.app.ui.AppNavHost
import com.discflightschool.app.ui.screens.settings.PrivacyPolicy
import com.discflightschool.app.ui.theme.DiscFlightSchoolTheme
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented UI smoke test verifying the in-app Privacy Policy screen is
 * reachable from the Home app bar and renders its canonical sections.
 */
@RunWith(AndroidJUnit4::class)
class PrivacyPolicyUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var container: AppContainer

    @Before
    fun setUp() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        appContext.getSharedPreferences("disc_flight_school", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        container = AppContainer(appContext)
    }

    @Test
    fun privacyPolicyScreenOpensFromHomeAndRendersCanonicalSections() {
        composeRule.setContent {
            DiscFlightSchoolTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    AppNavHost(startOnHome = true)
                }
            }
        }

        composeRule.onNodeWithContentDescription("Privacy policy").performClick()
        composeRule.onNodeWithText("Privacy policy").assertIsDisplayed()
        composeRule.onNodeWithText("Last updated: ${PrivacyPolicy.LAST_UPDATED}").assertIsDisplayed()
        composeRule.onNodeWithText(PrivacyPolicy.SECTIONS.first().title).assertIsDisplayed()
    }
}
