package it.catastoitalia.app.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.CURRENT_TERMS_VERSION
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.TermsAcceptanceStore
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TermsGateTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun outdatedTermsRequireRenewalAndArchiveStaysExportableOnDecline() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = context.getSharedPreferences("terms_acceptance", Context.MODE_PRIVATE)
        val priorVersion = preferences.getString("version", null)
        val priorDate = preferences.getLong("accepted_at", 0L)
        val store = SurveyStore(context)
        val title = "Mappale archiviato – prova condizioni"
        val entry = runBlocking {
            store.saveEntry(
                SurveyParcel("T111", "Comune di prova", null, "", 1, "3", "", "", "T111-1-3", "v1", 3L,
                    45.0, 9.0, """{"type":"Polygon","coordinates":[[[9.0,45.0],[9.1,45.0],[9.1,45.1],[9.0,45.0]]]}"""),
                SurveyOrigin.MANUAL, title = title,
            )
        }
        try {
            check(preferences.edit().putString("version", "0.9").putLong("accepted_at", 1L).commit())
            assertNull(TermsAcceptanceStore(context).readCurrent())
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                waitForTag("terms-check")
                compose.onNodeWithTag("terms-check").assertIsOff()
                compose.onNodeWithTag("terms-accept").assertIsNotEnabled()
                compose.onNodeWithTag("terms-privacy").assertIsDisplayed()
                    .performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
                waitForTag("legal-document-text")
                compose.waitUntil(20_000) { compose.onAllNodesWithText("Ambito").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("Chiudi").performClick()
                compose.onNodeWithTag("terms-check").assertIsOff()

                compose.onNodeWithTag("terms-export").performClick()
                compose.onNodeWithTag("tab-map").assertDoesNotExist()
                compose.onNodeWithTag("archive-search").performTextInput("prova condizioni")
                compose.onNodeWithText(title).performClick()
                compose.onNodeWithTag("record-edit").assertDoesNotExist()
                compose.onNodeWithText("Esporta geometria").performScrollTo().performClick()
                compose.onNodeWithText("GeoJSON").assertExists()
                compose.onNodeWithText("Chiudi").performClick()
                assertEquals("0.9", preferences.getString("version", null))
                assertEquals(1L, preferences.getLong("accepted_at", 0L))
                assertTrue(store.entries.value.any { it.id == entry.id })

                compose.onNodeWithTag("terms-reopen").performClick()
                compose.onNodeWithTag("terms-check").assertIsOff().performClick()
                compose.waitUntil(10_000) { runCatching { compose.onNodeWithTag("terms-accept").assertIsEnabled() }.isSuccess }
                val minimumTime = System.currentTimeMillis()
                compose.onNodeWithTag("terms-accept").performClick()
                val acceptance = awaitAcceptance(context)
                assertEquals(CURRENT_TERMS_VERSION, acceptance.version)
                assertTrue(acceptance.acceptedAtMillis >= minimumTime)

                scenario.recreate()
                waitForTag("tab-map")
                compose.onNodeWithTag("terms-check").assertDoesNotExist()
                assertEquals(acceptance, TermsAcceptanceStore(context).readCurrent())
            }
        } finally {
            runBlocking { store.deleteEntry(entry.id) }
            check(preferences.edit().remove("version").remove("accepted_at").apply {
                priorVersion?.let { putString("version", it) }
                if (priorDate > 0) putLong("accepted_at", priorDate)
            }.commit())
        }
    }

    private fun waitForTag(tag: String) = compose.waitUntil(30_000) {
        compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitAcceptance(context: Context): it.catastoitalia.app.TermsAcceptance {
        val store = TermsAcceptanceStore(context)
        compose.waitUntil(10_000) { store.readCurrent() != null }
        return requireNotNull(store.readCurrent())
    }
}
