package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatastoScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun welcomeNavigationAndSearchDispatch() {
        val state = mutableStateOf(ScreenState(showWelcome = true))
        var sentQuery: SearchQuery? = null
        compose.setContent {
            CatastoTheme(ThemeMode.LIGHT) {
                CatastoScreen(
                    state = state.value,
                    actions = ScreenActions(
                        onFinishWelcome = { state.value = state.value.copy(showWelcome = false) },
                        onSearch = { sentQuery = it },
                    ),
                ) { modifier, shown -> if (shown) Box(modifier) }
            }
        }

        compose.onNodeWithTag("welcome-finish").performClick()
        compose.onNodeWithTag("gps").assertIsDisplayed()
        compose.onNodeWithTag("tab-offline").performClick()
        compose.onNodeWithText("Mappe offline").assertIsDisplayed()
        compose.onNodeWithTag("tab-map").performClick()
        compose.onNodeWithTag("search").performClick()
        compose.onNodeWithTag("search-municipality").performTextInput("Bizzarone")
        compose.onNodeWithTag("search-submit").performClick()
        compose.runOnIdle { assertEquals("Bizzarone", sentQuery?.municipality) }
    }

    @Test
    fun boundaryWarningIsDisplayedWithAccuracyAndSampling() {
        compose.setContent {
            CatastoTheme(ThemeMode.DARK) {
                CatastoScreen(
                    state = ScreenState(
                        location = LocationStatus(
                            active = true,
                            certainty = PositionCertainty.BORDER,
                            precisionMetres = 6.0,
                            borderMetres = 2.0,
                            resampleProgress = 0.4f,
                        ),
                    ),
                    actions = ScreenActions(),
                ) { modifier, shown -> if (shown) Box(modifier) }
            }
        }

        compose.onNodeWithText(BORDER_WARNING).assertIsDisplayed()
        compose.onNodeWithTag("gps-summary").performClick()
        compose.onNodeWithText("Precisione GPS stimata").assertIsDisplayed()
        compose.onNodeWithText("Rilevazione in corso · 40%").assertIsDisplayed()
    }
}
