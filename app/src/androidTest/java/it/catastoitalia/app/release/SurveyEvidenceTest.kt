package it.catastoitalia.app.release

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.CatastoViewModel
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.ui.SearchQuery
import it.catastoitalia.packages.DownloadTarget
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SurveyEvidenceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun opensRealParcelInInspectionAndCapturesFieldWorkScreens() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("surveyEvidence") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val evidence = context.filesDir.resolve("evidence").apply { mkdirs() }
        val offline = OfflinePackages(context)
        val municipality = MunicipalityId("lombardia", "CO", "A898")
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
        waitForText("Mappale aggiunto al sopralluogo.")

        compose.onNodeWithTag("parcel-photo").performScrollTo().performClick()
        waitForText("Conferma riferimento prima dello scatto")
        compose.onNodeWithTag("capture-confirm").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-conferma-foto.png"), dialog = true)
        compose.onNodeWithText("Annulla").performClick()

        compose.onNodeWithTag("parcel-report").performScrollTo().performClick()
        waitForText("Relazione PDF")
        compose.onNodeWithTag("report-share").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-opzioni-pdf.png"), dialog = true)
        compose.onNodeWithText("Annulla").performClick()

        compose.onNodeWithText("Apri archivio").performClick()
        if (existsTag("archive-inspections")) compose.onNodeWithTag("archive-inspections").performClick()
        if (!existsText("Mappali · 1")) {
            waitForText("Sopralluogo Bizzarone")
            compose.onNodeWithText("Sopralluogo Bizzarone").performClick()
        }
        waitForText("Mappali · 1")
        compose.onNodeWithText("Mappali · 1").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-bizzarone.png"))
    }

    private fun capture(file: File, dialog: Boolean = false) {
        compose.waitForIdle()
        val activity = compose.activity
        val screenshot = runBlocking {
            withTimeout(15_000) {
                suspendCancellableCoroutine<Bitmap> { continuation ->
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        val window = if (dialog) dialogWindow() else activity.window
                        val decor = window.decorView
                        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                        PixelCopy.request(window, bitmap, { result ->
                            if (result == PixelCopy.SUCCESS && continuation.isActive) {
                                continuation.resume(bitmap)
                            } else {
                                bitmap.recycle()
                                if (continuation.isActive) {
                                    continuation.resumeWithException(AssertionError("Cattura della finestra non riuscita: $result"))
                                }
                            }
                        }, Handler(Looper.getMainLooper()))
                    }
                }
            }
        }
        try {
            file.outputStream().use { assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            screenshot.recycle()
        }
    }

    private fun dialogWindow(): Window {
        check(Build.VERSION.SDK_INT >= 29) { "La cattura della finestra di dialogo richiede API 29" }
        return checkNotNull(WindowInspector.getGlobalWindowViews().asReversed().firstNotNullOfOrNull { it.findDialogWindow() }) {
            "Finestra di dialogo Compose non visibile"
        }
    }

    private fun View.findDialogWindow(): Window? {
        if (this is DialogWindowProvider) return window
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).findDialogWindow()?.let { return it }
        }
        return null
    }

    private fun waitForText(text: String) = compose.waitUntil(35_000) { existsText(text) }

    private fun existsTag(tag: String) = runCatching { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        .getOrDefault(false)

    private fun existsText(text: String) = runCatching { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        .getOrDefault(false)
}
