package it.catastoitalia.app.diagnostics

import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.acceptTermsForTest
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiagnosticsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>().also { acceptTermsForTest() }

    @Test
    fun readsPersistentEventsAndExposesClearAndExportInBothThemes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dataDir = context.cacheDir.resolve("diagnostics-test").apply { mkdirs() }
        val log = dataDir.resolve("events.txt")
        log.delete()
        val record = DiagnosticRecord(4_000L, DiagnosticProblem.JAVA_CRASH, "java.lang.IllegalStateException")
        try {
            DiagnosticStore(log).append(record)
            val reopened = DiagnosticStore(log)
            assertEquals(listOf(record), reopened.read().records)
            val queuedBeforeClear = SystemClock.elapsedRealtimeNanos()
            reopened.clear(5_000L)
            assertFalse(reopened.append(record.copy(timestampMillis = 6_000), queuedAtNanos = queuedBeforeClear))
            DiagnosticStore(log).importExits(listOf(record.copy(problem = DiagnosticProblem.NATIVE_CRASH)))
            assertTrue(DiagnosticStore(log).read().records.isEmpty())
        } finally {
            dataDir.deleteRecursively()
        }
        val report = context.cacheDir.resolve("diagnostics-test-export.txt")
        try {
            Diagnostics.clear()
            Diagnostics.record(DiagnosticProblem.GPS_QUERY_FAILED, IllegalStateException("45.835586 secret test note"))
            runBlocking {
                withTimeout(10_000) {
                    while (Diagnostics.snapshot(context).records.none { it.problem == DiagnosticProblem.GPS_QUERY_FAILED }) delay(50)
                }
            }
            Diagnostics.export(context, Uri.fromFile(report))
            val exported = report.readText()
            assertTrue(exported.contains("Catasto Italia · Diagnostica"))
            assertTrue(exported.contains("MapLibre Native"))
            assertTrue(exported.contains(DiagnosticProblem.GPS_QUERY_FAILED.label))
            assertFalse(exported.contains("45.835586"))
            assertFalse(exported.contains("secret test note"))
        } finally {
            report.delete()
            Diagnostics.clear()
        }

        compose.waitUntil(30_000) { existsTag("welcome-finish") || existsTag("tab-settings") }
        if (existsTag("welcome-finish")) compose.onNodeWithTag("welcome-finish").performClick()
        compose.onNodeWithTag("tab-settings").performClick()
        val evidence = context.filesDir.resolve("evidence").apply { mkdirs() }
        chooseTheme("Chiaro")
        compose.onNodeWithTag("diagnostics-expand").performScrollTo().performClick()
        compose.waitUntil(10_000) { existsTag("diagnostics-count") }
        compose.onNodeWithTag("diagnostics-export").performScrollTo().assertIsDisplayed()
        capture(evidence.resolve("diagnostica-chiaro.png"))

        chooseTheme("Scuro")
        compose.onNodeWithTag("diagnostics-export").performScrollTo().assertIsDisplayed()
        capture(evidence.resolve("diagnostica-scuro.png"))

        compose.onNodeWithTag("diagnostics-clear").performScrollTo().performClick()
        compose.onNodeWithTag("diagnostics-confirm-clear").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Log cancellato.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("diagnostics-count").performScrollTo()
        compose.onNodeWithText("Nessun errore registrato.").assertIsDisplayed()
        chooseTheme("Sistema")
    }

    private fun chooseTheme(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
    }

    private fun capture(file: File) {
        val resultReady = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        val screenshot = compose.runOnIdle {
            val window = compose.activity.window
            val view = window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { bitmap ->
                PixelCopy.request(window, bitmap, { code ->
                    result = code
                    resultReady.countDown()
                }, Handler(Looper.getMainLooper()))
            }
        }
        try {
            assertTrue("Scaduto il tempo per la cattura", resultReady.await(10, TimeUnit.SECONDS))
            assertEquals(PixelCopy.SUCCESS, result)
            file.outputStream().use { assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            screenshot.recycle()
        }
    }

    private fun existsTag(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
}
