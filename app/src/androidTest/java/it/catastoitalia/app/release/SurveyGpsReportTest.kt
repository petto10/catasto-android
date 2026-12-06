package it.catastoitalia.app.release

import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.forReport
import it.catastoitalia.app.snapshot
import it.catastoitalia.report.PdfReport
import it.catastoitalia.report.ReportConfig
import it.catastoitalia.report.ReportPayload
import it.catastoitalia.report.ReportSections
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 35)
class SurveyGpsReportTest {
    @Test
    fun rendersArchivedOperatorPositionWithAndWithoutEstimatedAccuracy() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SurveyStore(context)
        val time = Instant.parse("2026-03-19T13:42:00Z").toEpochMilli()
        val complete = SurveyFix(45.800333, 8.900222, 8.4, time, "BORDER", 2.7)
        val partial = SurveyFix(45.800666, 8.900444, null, time)
        // SurveyStore.saveEntry returns a snapshot read back from SQLite, with a manual parcel origin.
        val entries = listOf(complete, partial, null).map { fix ->
            store.saveEntry(sampleParcel(), SurveyOrigin.MANUAL, fix)
        }
        try {
            assertEquals(listOf(complete, partial, null), entries.map { it.fix })
            val texts = entries.map { entry ->
                val file = File.createTempFile("survey-gps-", ".pdf", context.cacheDir)
                try {
                    file.outputStream().use { output ->
                        PdfReport.generate(
                            output,
                            ReportConfig(sections = ReportSections(qrCode = false, signature = false)),
                            ReportPayload(listOf(entry.snapshot().forReport())),
                        )
                    }
                    readPdfText(file)
                } finally {
                    file.delete()
                }
            }
            assertIncludes(
                texts[0], "45,800333", "8,900222", "45,800500", "8,900500",
                "Precisione stimata ± 8,4 m", "Distanza stimata dal confine 2,7 m", "Vicinanza al confine", "14:42",
            )
            assertIncludes(texts[1], "45,800666", "8,900444", "Precisione stimata non disponibile", "14:42", "Punto GPS")
            assertFalse(texts[1].containsPdfText("non ha un rilevamento GPS associato"))
            assertIncludes(texts[2], "non ha un rilevamento GPS associato", "45,800500", "8,900500")
            assertFalse(texts[2].containsPdfText("Posizione dell’operatore"))
            for (text in texts) {
                assertIncludes(text, "Agenzia delle Entrate", "CC BY 4.0")
                assertFalse(text.containsPdfText("non sostituiscono un rilievo professionale"))
                assertFalse(text.containsPdfText("Dichiarazione di responsabilità"))
            }
        } finally {
            entries.forEach { store.deleteEntry(it.id) }
        }
    }

    private fun assertIncludes(text: String, vararg expected: String) {
        expected.forEach { value -> assertTrue("Testo atteso nel PDF: $value\nTesto estratto: $text", text.containsPdfText(value)) }
    }

    // PdfRenderer can omit a space between two adjacent text runs.
    private fun String.containsPdfText(value: String) = filterNot(Char::isWhitespace).contains(value.filterNot(Char::isWhitespace))

    private fun readPdfText(file: File): String {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return PdfRenderer(descriptor).use { renderer ->
            (0 until renderer.pageCount).joinToString(" ") { index ->
                renderer.openPage(index).use { page -> page.textContents.joinToString(" ") { it.text } }
            }.replace(Regex("[\\s\u00a0\u202f]+"), " ")
        }
    }

    private fun sampleParcel() = SurveyParcel(
        cadastralCode = "A898", municipality = "Bizzarone", provinceCode = "CO", section = "", sheet = 4,
        parcel = "1", annex = "", development = "", reference = "A898_000400.1", sourceVersion = "test", sourceFid = 1,
        latitude = 45.8005, longitude = 8.9005,
        geometryGeoJson = """{"type":"Polygon","coordinates":[[[8.9,45.8],[8.901,45.8],[8.901,45.801],[8.9,45.801],[8.9,45.8]]]}""",
    )
}
