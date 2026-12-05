package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SurveyScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun opensSurveyArchiveAndDispatchesInspectionDraft() {
        var saved: InspectionDraft? = null
        compose.setContent {
            CatastoTheme {
                CatastoScreen(
                    state = ScreenState(),
                    actions = ScreenActions(survey = SurveyActions(onSaveInspection = { _, draft -> saved = draft })),
                ) { modifier, shown -> if (shown) Box(modifier) }
            }
        }

        compose.onNodeWithTag("tab-archive").performClick()
        compose.onNodeWithTag("archive-inspections").performClick()
        compose.onNodeWithText("Nessun sopralluogo").assertIsDisplayed()
        compose.onNodeWithTag("inspection-new").performClick()
        compose.onNodeWithTag("inspection-save").assertIsNotEnabled()
        compose.onNodeWithTag("inspection-title").performTextInput("Verifica confine")
        compose.onNodeWithTag("inspection-save").performClick()
        compose.runOnIdle { assertEquals("Verifica confine", saved?.title) }
    }

    @Test
    fun uncertainGpsReferenceMustBeSelectedAndAcknowledgedBeforeCapture() {
        var confirmation: CaptureConfirmation? = null
        val reference = CaptureReferenceOption(
            id = "ref-test",
            reference = RecordedParcel(
                parcel = ParcelInfo("fixture", "Comune della prova UI", "1", "12", provinceCode = "CO"),
                origin = ParcelOrigin.GPS,
                recordedAtMillis = 1_700_000_000_000,
                mapVersion = "fixture",
                fix = RecordedFix(45.0, 9.0, 8.0, 1_700_000_000_000, PositionCertainty.AMBIGUOUS),
            ),
            requiresManualConfirmation = true,
        )

        compose.setContent {
            CatastoTheme {
                CaptureReferenceDialog(
                    prompt = CapturePrompt("token-test", listOf(reference), suggestedReferenceId = reference.id),
                    inspections = emptyList(),
                    actions = SurveyActions(onConfirmCapture = { confirmation = it }),
                )
            }
        }

        val confirm = compose.onNodeWithTag("capture-confirm")
        confirm.assertIsNotEnabled()
        compose.onNodeWithTag("capture-ref-ref-test").performClick()
        confirm.assertIsNotEnabled()
        compose.onNodeWithTag("capture-acknowledge").performScrollTo().performClick()
        confirm.assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals("token-test", confirmation?.token)
            assertEquals("ref-test", confirmation?.referenceId)
            assertTrue(confirmation?.acknowledgeUncertainty == true)
        }
    }
}
