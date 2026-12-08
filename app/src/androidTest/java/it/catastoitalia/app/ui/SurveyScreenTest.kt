package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.catastoitalia.survey.InspectionCategory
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
        val custom = InspectionCategory("fixture-category", "Verifica degli accessi")
        compose.setContent {
            CatastoTheme {
                CatastoScreen(
                    state = ScreenState(survey = SurveyState(inspectionCategories = listOf(custom))),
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
        compose.onNodeWithTag("inspection-category").performScrollTo().performClick()
        compose.onNodeWithText(custom.name).performClick()
        compose.onNodeWithTag("inspection-save").performClick()
        compose.runOnIdle {
            assertEquals("Verifica confine", saved?.title)
            assertEquals(custom, saved?.category)
        }
    }

    @Test
    fun archiveExposesCategoryFilterForHistoricalCategories() {
        val inspected = InspectionInfo("a", InspectionDraft("Relazione da mantenere", category = InspectionCategory("storica", "Categoria storica")))
        val excluded = InspectionInfo("b", InspectionDraft("Relazione senza categoria"))
        compose.setContent {
            CatastoTheme {
                SurveyArchive(
                    state = SurveyState(inspections = listOf(inspected, excluded)),
                    actions = SurveyActions(),
                    onAddParcelToInspection = {},
                    onReport = {},
                )
            }
        }

        compose.onNodeWithTag("archive-inspections").performClick()
        compose.onNodeWithText(excluded.details.title).assertIsDisplayed()
        compose.onNodeWithTag("archive-filters").performClick()
        val filter = compose.onNodeWithTag("archive-category-filter")
        val category = requireNotNull(inspected.details.category)
        filter.performClick()
        compose.onNodeWithText(category.name).performScrollTo().assertIsDisplayed().performClick()
        filter.assertTextContains(category.name)
        compose.onNodeWithTag("archive-apply-filters").performClick()
        compose.onNodeWithText(inspected.details.title).assertIsDisplayed()
        compose.onNodeWithText(excluded.details.title).assertDoesNotExist()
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
