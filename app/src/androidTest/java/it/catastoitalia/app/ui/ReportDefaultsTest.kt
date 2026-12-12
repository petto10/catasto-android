package it.catastoitalia.app.ui

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.ReportConsentController
import it.catastoitalia.app.ReportDefaultsStore
import it.catastoitalia.report.ReportPhotoLayout
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReportDefaultsTest {
    @get:Rule val compose = createComposeRule()

    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = kotlin.io.path.createTempDirectory(app.cacheDir.toPath(), "report-defaults-").toFile()
    private val context = object : ContextWrapper(app) {
        override fun getFilesDir(): File = files
        override fun getSharedPreferences(name: String, mode: Int) = super.getSharedPreferences("${files.name}-$name", mode)
    }

    @After
    fun cleanup() {
        context.deleteSharedPreferences("${files.name}-report-pdf-defaults")
        files.deleteRecursively()
    }

    @Test
    fun allSettingsReopenAndKeepLegacyLogo() {
        val store = ReportDefaultsStore(context)
        val originalLogo = createLegacyLogo(store)
        val defaults = ReportDefaults(
            title = "Scheda di sopralluogo",
            header = "Servizio tecnico",
            studio = "Comune della prova",
            office = "Ufficio cartografia",
            surveyor = "Rilevatore della prova",
            sections = emptySet(),
        )

        store.save(defaults)

        val reopened = ReportDefaultsStore(context)
        assertEquals(defaults, reopened.read())
        assertEquals(ReportLogo.Default, reopened.read().options().logo)
        assertEquals("Ufficio cartografia", reopened.read().options().office)
        assertNotNull(reopened.logoInfo())
        assertArrayEquals(originalLogo, reopened.logo.readBytes())
    }

    @Test
    fun legacyAndReplacementLogosRequireRightsBeforeTheyCanBeUsed() = runBlocking {
        val store = ReportDefaultsStore(context)
        val original = createLegacyLogo(store)
        val state = MutableStateFlow(SurveyState())
        val controller = ReportConsentController(context, store, files.resolve("exports"), state)
        controller.initialize()
        assertTrue(state.value.reportDefaultRightsRequired)
        controller.authorizeDefaults()
        val legacy = requireNotNull(state.value.reportConsent)
        controller.confirm(legacy.token, rightsAccepted = true, responsibilityAccepted = false)
        assertNull(state.value.reportConsent)
        assertTrue(!state.value.reportDefaultRightsRequired)
        assertArrayEquals(original, store.logo.readBytes())

        val replacement = files.resolve("replacement.png")
        val expected = writeLogo(replacement, Color.RED)
        controller.importLogo(Uri.fromFile(replacement))
        val pending = requireNotNull(state.value.reportConsent)
        controller.confirm(pending.token, rightsAccepted = false, responsibilityAccepted = false)
        assertEquals(pending, state.value.reportConsent)
        assertArrayEquals(original, store.logo.readBytes())
        controller.confirm(pending.token, rightsAccepted = true, responsibilityAccepted = false)
        assertArrayEquals(expected, store.logo.readBytes())

        controller.initialize()
        assertTrue(!state.value.reportDefaultRightsRequired)
        assertNull(state.value.reportConsent)
    }

    @Test
    fun reportUsesSettingsAndKeepsSingleExportEditsLocal() {
        val store = ReportDefaultsStore(context)
        val originalLogo = createLegacyLogo(store)
        val initial = ReportDefaults(office = "Ufficio cartografia", sections = setOf(ReportSection.GPS, ReportSection.PHOTOS))
        store.save(initial)
        val reportState = MutableStateFlow(SurveyState())
        val controller = ReportConsentController(context, store, files.resolve("exports"), reportState)
        runBlocking { controller.initialize() }
        assertTrue(reportState.value.reportDefaultRightsRequired)
        var export: ReportOptions? = null
        compose.setContent {
            CatastoTheme {
                var openReport by remember { mutableStateOf(false) }
                val state by reportState.collectAsState()
                val scope = rememberCoroutineScope()
                val actions = SurveyActions(
                    onSaveReportDefaults = { draft -> scope.launch { controller.saveDefaults(draft) } },
                    onCreateReport = { _, options -> scope.launch { controller.requestDocument(options) { export = options } } },
                    onConfirmReportConsent = { token, rights, responsibility -> scope.launch {
                        controller.confirm(token, rights, responsibility)
                    } },
                    onDismissReportConsent = { token -> scope.launch { controller.dismiss(token) } },
                )
                Column {
                    ReportDefaultsPanel(state, actions)
                    Button(onClick = { openReport = true }) { Text("Nuovo PDF di prova") }
                }
                if (openReport) ReportOptionsDialog(ReportTarget.SavedParcel("test"), state, actions) { openReport = false }
                ReportConsentDialogs(state, actions)
            }
        }

        compose.waitUntil(5_000) { compose.onAllNodesWithTag("report-default-logo-preview").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("report-default-edit").performClick()
        compose.onNodeWithTag("report-default-office").performScrollTo().assertTextContains(initial.office)
            .performTextReplacement("Ufficio catastale")
        compose.onNodeWithTag("report-default-save").performClick()
        waitForConsent()
        compose.onNodeWithTag("report-consent-confirm").assertIsNotEnabled()
        assertEquals(initial, store.read())
        compose.onNodeWithTag("report-consent-rights").performScrollTo().performClick()
        compose.onNodeWithTag("report-consent-confirm").performClick()
        compose.waitUntil(5_000) { reportState.value.reportDefaults.office == "Ufficio catastale" }
        compose.onNodeWithText("Nuovo PDF di prova").performClick()
        compose.onNodeWithTag("report-format-docx").performScrollTo().performClick()
        compose.onNodeWithTag("report-office").performScrollTo().assertTextContains("Ufficio catastale")
            .performTextReplacement("Ufficio solo per questa relazione")
        compose.onNodeWithTag("report-logo-remove").performScrollTo().performClick()
        compose.onNodeWithTag("report-photo-layout-two_per_row").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithTag("report-save").performClick()
        waitForConsent()
        compose.onNodeWithTag("report-consent-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("report-consent-rights").performScrollTo().performClick()
        compose.onNodeWithTag("report-consent-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("report-consent-responsibility").performScrollTo().performClick()
        compose.onNodeWithTag("report-consent-confirm").performClick()
        compose.waitUntil(5_000) { export != null }

        compose.runOnIdle {
            assertEquals("Ufficio solo per questa relazione", export?.office)
            assertEquals(initial.sections, export?.sections)
            assertEquals(ReportLogo.Omit, export?.logo)
            assertEquals(ReportFormat.DOCX, export?.format)
            assertEquals(ReportPhotoLayout.TWO_PER_ROW, export?.photoLayout)
            assertEquals(initial.copy(office = "Ufficio catastale"), ReportDefaultsStore(context).read())
            assertArrayEquals(originalLogo, store.logo.readBytes())
        }
        compose.onNodeWithText("Nuovo PDF di prova").performClick()
        compose.onNodeWithTag("report-office").performScrollTo().assertTextContains("Ufficio catastale")
        compose.onNodeWithTag("report-photo-layout-one_per_row").performScrollTo().assertIsSelected()
        compose.onNodeWithTag("report-save").performClick()
        waitForConsent()
        compose.onNodeWithTag("report-consent-confirm").assertIsNotEnabled()
        compose.onNodeWithTag("report-consent-rights").assertDoesNotExist()
        assertEquals(ReportFormat.PDF, reportState.value.reportConsent?.format)
    }

    private fun waitForConsent() = compose.waitUntil(5_000) {
        compose.onAllNodesWithTag("report-consent-confirm").fetchSemanticsNodes().isNotEmpty()
    }

    private fun createLegacyLogo(store: ReportDefaultsStore): ByteArray = writeLogo(store.logo, Color.BLUE)

    private fun writeLogo(file: File, color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            requireNotNull(file.parentFile).mkdirs()
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            return file.readBytes()
        } finally {
            bitmap.recycle()
        }
    }
}
