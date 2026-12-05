package it.catastoitalia.app.release

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.CatastoViewModel
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.SurveyCoordinator
import it.catastoitalia.app.SurveyEvent
import it.catastoitalia.app.acceptTermsForTest
import it.catastoitalia.app.ui.ReportOptions
import it.catastoitalia.app.ui.ReportSection
import it.catastoitalia.app.ui.ReportTarget
import it.catastoitalia.app.ui.SearchQuery
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsFix
import it.catastoitalia.packages.DownloadTarget
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.survey.SurveyEntry
import it.catastoitalia.survey.SurveyFilter
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SurveyEvidenceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>().also { acceptTermsForTest() }

    @Test
    fun opensRealParcelInInspectionAndCapturesFieldWorkScreens() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("surveyEvidence") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val evidence = context.filesDir.resolve("evidence").apply { mkdirs() }
        val offline = OfflinePackages(context)
        val municipality = MunicipalityId("lombardia", "CO", "A898")
        val store = SurveyStore(context)
        val priorEntries = runBlocking { store.search(SurveyFilter()).map(SurveyEntry::id).toSet() }
        runBlocking(Dispatchers.IO) {
            val installed = withTimeoutOrNull(5_000) { offline.installed.first { rows -> rows.any { it.id == municipality } } }
            if (installed == null) {
                offline.refreshManifest()
                offline.download(DownloadTarget(municipality))
                withTimeout(180_000) { offline.installed.first { rows -> rows.any { it.id == municipality } } }
            }
        }

        compose.waitUntil(45_000) { existsTag("welcome-finish") || existsTag("tab-archive") }
        if (existsTag("welcome-finish")) compose.onNodeWithTag("welcome-finish").performClick()
        compose.onNodeWithTag("tab-archive").performClick()
        compose.onNodeWithTag("archive-inspections").performClick()
        compose.onNodeWithTag("inspection-new").performClick()
        compose.onNodeWithTag("inspection-title").performTextInput("Sopralluogo Bizzarone")
        compose.onNodeWithTag("inspection-save").performClick()
        waitForText("Sopralluogo Bizzarone")
        compose.onNodeWithText("Sopralluogo Bizzarone").performClick()
        compose.onNodeWithTag("inspection-add-parcel").performClick()
        compose.onNodeWithTag("search").performClick()
        compose.runOnIdle {
            ViewModelProvider(compose.activity)[CatastoViewModel::class.java]
                .search(SearchQuery(municipality = "A898", sheet = "4", parcel = "1"))
        }
        waitForText("A898_000400.1")
        compose.onNodeWithText("A898_000400.1").performClick()
        compose.waitUntil(30_000) { existsTag("parcel-add-inspection") }
        compose.onNodeWithTag("parcel-add-inspection").performScrollTo().performClick()
        confirmReading()
        waitForText("Mappale aggiunto al sopralluogo.")
        val withoutGps = runBlocking { store.search(SurveyFilter()).single { it.id !in priorEntries } }
        assertNull(withoutGps.fix)

        compose.onNodeWithTag("parcel-photo").performScrollTo().performClick()
        waitForText("Conferma riferimento prima dello scatto")
        compose.onNodeWithTag("capture-confirm").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-conferma-foto.png"))
        compose.onNodeWithText("Annulla").performClick()

        compose.onNodeWithTag("parcel-report").performScrollTo().performClick()
        waitForText("Relazione PDF")
        compose.onNodeWithTag("report-share").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-opzioni-pdf.png"))
        compose.onNodeWithText("Annulla").performClick()

        // Feed the location pipeline a known operator position, distinct from the parcel point.
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_COARSE_LOCATION)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        val operator = Coordinate(8.940729, 45.835593)
        val model = ViewModelProvider(compose.activity)[CatastoViewModel::class.java]
        compose.runOnIdle { model.setLocationEnabled(true) }
        compose.waitForIdle()
        compose.runOnIdle { model.onFix(GpsFix(operator, 7.0, SystemClock.elapsedRealtime())) }
        compose.onNodeWithTag("parcel-archive").performScrollTo().performClick()
        waitForText("Precisione stimata ± 7 m")
        capture(evidence.resolve("sopralluogo-verifica-gps.png"))
        confirmReading()
        waitForText("Mappale salvato nell’archivio.")
        val withGps = runBlocking { store.search(SurveyFilter()).single { it.id !in priorEntries && it.id != withoutGps.id } }
        assertEquals(SurveyOrigin.MANUAL, withGps.origin)
        assertEquals(withoutGps.parcel.reference, withGps.parcel.reference)
        val reading = requireNotNull(withGps.fix)
        assertEquals(operator.longitude, reading.longitude, 1e-8)
        assertEquals(operator.latitude, reading.latitude, 1e-8)
        assertEquals(7.0, requireNotNull(reading.accuracyMetres), 1e-6)
        assertTrue(reading.timestampMillis > 0)
        assertNotEquals(withGps.parcel.longitude to withGps.parcel.latitude, reading.longitude to reading.latitude)
        assertNull(runBlocking { store.search(SurveyFilter()).single { it.id == withoutGps.id }.fix })
        compose.runOnIdle { model.setLocationEnabled(false) }

        compose.onNodeWithText("Apri archivio").performClick()
        if (existsTag("archive-inspections")) compose.onNodeWithTag("archive-inspections").performClick()
        if (!existsText("Mappali · 1")) {
            waitForText("Sopralluogo Bizzarone")
            compose.onNodeWithText("Sopralluogo Bizzarone").performClick()
        }
        waitForText("Mappali · 1")
        compose.onNodeWithText("Mappali · 1").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-bizzarone.png"))
        runBlocking { exportEvidence(context, evidence, withGps.id, withoutGps.id) }
    }

    private fun confirmReading() {
        compose.waitUntil(15_000) { existsTag("capture-confirm") }
        if (existsTag("capture-acknowledge")) {
            compose.onNodeWithTag("capture-acknowledge").performScrollTo().performClick()
        }
        compose.onNodeWithTag("capture-confirm").performClick()
    }

    private suspend fun exportEvidence(context: Context, evidence: File, fixId: String, manualId: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val coordinator = SurveyCoordinator(
                context, scope, snapshot = { _, _ -> null }, currentCandidates = { emptyList() },
                nearbyBoundaries = { emptyList() }, needsConfirmation = { false }, message = {},
            )
            val exports = listOf("relazione-rilievo-gps" to fixId, "relazione-rilievo-manuale" to manualId)
            for ((name, id) in exports) {
                coordinator.actions.onCreateReport(ReportTarget.SavedParcel(id), ReportOptions(
                    title = "Rilievo ${if (id == fixId) "con GPS di prova" else "manuale"}",
                    sections = setOf(ReportSection.COORDINATES, ReportSection.GPS), share = false,
                ))
                val consent = withTimeout(20_000) { coordinator.state.first { it.reportConsent != null }.reportConsent }!!
                coordinator.actions.onConfirmReportConsent(consent.token, true, true)
                val event = withTimeout(20_000) { coordinator.events.first() } as SurveyEvent.SaveFile
                event.file.copyTo(evidence.resolve("$name.pdf"), overwrite = true)
            }
        } finally {
            scope.cancel()
        }
    }

    private fun capture(file: File) {
        compose.waitForIdle()
        val screenshot = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        try {
            file.outputStream().use { assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            screenshot.recycle()
        }
    }

    private fun waitForText(text: String) = compose.waitUntil(35_000) { existsText(text) }

    private fun existsTag(tag: String) = runCatching { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        .getOrDefault(false)

    private fun existsText(text: String) = runCatching { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        .getOrDefault(false)
}
