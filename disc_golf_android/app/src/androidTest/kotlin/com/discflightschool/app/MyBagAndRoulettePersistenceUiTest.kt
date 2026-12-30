package com.discflightschool.app

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.discflightschool.app.ui.screens.bag.MyBagScreen
import com.discflightschool.app.ui.theme.DiscFlightSchoolTheme
import com.discflightschool.core.model.ActiveHoleDraft
import com.discflightschool.core.model.ScoredRound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented UI & Android SharedPreferences integration tests for Personal
 * Bag catalog search/add and Disc Roulette process-death draft recovery.
 */
@RunWith(AndroidJUnit4::class)
class MyBagAndRoulettePersistenceUiTest {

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
    fun myBagLoadsOfflineCatalogAndAddsDisc() {
        composeRule.setContent {
            DiscFlightSchoolTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    MyBagScreen(onBack = {})
                }
            }
        }

        composeRule.onNodeWithContentDescription("Add disc").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            container.discCatalogRepository.isLoaded.value
        }

        composeRule.onNodeWithText("Search brand or mold...").performTextInput("Buzzz")
        composeRule.onNodeWithText("Discraft Buzzz", substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Add Discraft Buzzz").performClick()

        composeRule.waitUntil(timeoutMillis = 3_000L) {
            container.bagRepository.discs.value.isNotEmpty()
        }
        assertTrue(container.bagRepository.discs.value.any { it.mold.equals("Buzzz", ignoreCase = true) })
    }

    @Test
    fun rouletteActiveRoundAndHoleDraftSurviveContainerRestart() {
        container.scoringRepository.startNewRound(
            playerNames = listOf("Jordan"),
            customPars = ScoredRound.defaultCourse(holes = 18, defaultPar = 3),
        )
        val round = container.scoringRepository.currentRound.value!!
        container.scoringRepository.saveHoleDraft(
            ActiveHoleDraft(
                roundId = round.id,
                holeNumber = 1,
                currentThrows = emptyList(),
            ),
        )

        // Simulate Android process restart by building a fresh AppContainer on the same SharedPreferences.
        val restarted = AppContainer(appContext)
        val restoredRound = restarted.scoringRepository.currentRound.value
        val restoredDraft = restarted.scoringRepository.loadHoleDraft()

        assertNotNull(restoredRound)
        assertEquals(round.id, restoredRound!!.id)
        assertNotNull(restoredDraft)
        assertEquals(1, restoredDraft!!.holeNumber)
        assertEquals(round.id, restoredDraft.roundId)
    }
}
