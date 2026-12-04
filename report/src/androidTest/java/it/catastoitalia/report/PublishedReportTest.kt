package it.catastoitalia.report

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.ParcelQuery
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the real public GeoPackages supplied by the release-fixture script. */
@RunWith(AndroidJUnit4::class)
class PublishedReportTest {
    @Test
    fun singleParcelProducesPrintableMapAndDecodableQr() {
        val parcel = bizzarone()
        val file = outputFile("relazione-bizzarone.pdf")
        val example = parcel.copy(
            notes = "Campione di verifica su cartografia pubblicata. I dati del controllo provengono dal GeoPackage di Bizzarone.",
        )
        file.outputStream().use { output ->
            PdfReport.generate(output, ReportConfig(title = "Relazione catastale di prova"), ReportPayload(listOf(example)))
        }
        openPdf(file).use { renderer ->
            assertTrue(renderer.pageCount >= 1)
            renderer.openPage(0).use { page ->
                assertEquals(595, page.width)
                assertEquals(842, page.height)
                val bitmap = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
                try {
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
                    val qr = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true))
                    val point = parcel.parcel.coordinate
                    assertEquals("geo:${point.latitude},${point.longitude}", qr.text)
                    val highlighted = pixels.count { pixel ->
                        Color.red(pixel) in 130..146 && Color.green(pixel) in 194..210 && Color.blue(pixel) in 157..173
                    }
                    assertTrue("La geometria evidenziata deve essere visibile", highlighted > 100)
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    @Test
    fun multiParcelReportPaginatesAndContainsBothRealParcels() {
        val bizzarone = bizzarone()
        val milano = CadastreDatabase(
            fixture("milanoPath"), "F205", "sha256:07425aed89d95709c8d2e07d3bec686b87531690fc08daa7b10d970091c329ef",
        ).use { db ->
            val parcel = db.search(ParcelQuery("F205", "", 390, "H")).single { it.reference == "F205_039000.H" }
            ReportParcel(parcel, "Milano", "Lombardia", "Milano e Monza e Brianza", "23 settembre 2026", provinceCode = "MI")
        }
        val config = ReportConfig(title = "Relazione catastale di prova", sections = ReportSections(gps = false))
        val payload = ReportPayload(
            parcels = listOf(bizzarone, milano),
            notes = "Verifica su due GeoPackage distribuiti pubblicamente da Catasto Data.",
            projectName = "Pacchetti pubblicati Catasto Data",
            inspectionId = "verifica-report",
        )
        val file = outputFile("relazione-bizzarone-milano.pdf")
        file.outputStream().use { output -> PdfReport.generate(output, config, payload) }
        openPdf(file).use { renderer -> assertEquals(3, renderer.pageCount) }

        val pagination = File.createTempFile("paginazione-", ".pdf", InstrumentationRegistry.getInstrumentation().context.cacheDir)
        try {
            val longNotes = "Controllo della paginazione delle note.\n".repeat(90)
            pagination.outputStream().use { output -> PdfReport.generate(output, config, payload.copy(notes = longNotes)) }
            openPdf(pagination).use { renderer -> assertTrue(renderer.pageCount >= 4) }
        } finally {
            pagination.delete()
        }
    }

    private fun bizzarone(): ReportParcel = CadastreDatabase(
        fixture("bizzaronePath"), "A898", "sha256:e6863c04a56971fae194f4a8f1a0bddfc81bffb1a8bde7a923422834dd84f837",
    ).use { db ->
        val parcel = db.search(ParcelQuery("A898", "", 4, "1")).single()
        val neighbors = db.candidates(parcel.coordinate, 50.0).filter { it.parcel.key != parcel.key }.flatMap { it.parcel.geometry }
        ReportParcel(parcel, "Bizzarone", "Lombardia", "Como", "23 settembre 2026", provinceCode = "CO", nearbyBoundaries = neighbors)
    }

    private fun fixture(argument: String): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        val path = arguments.getString(argument)?.let {
            File(it).let { candidate ->
                if (candidate.isAbsolute) candidate else File(instrumentation.context.filesDir, it)
            }
        }
        val available = path?.isFile == true && path.canRead()
        if (arguments.getString("requireFixtures").toBoolean()) check(available) { "Fixture non disponibile: $argument → $path" }
        assumeTrue("Fixture non disponibile: $argument", available)
        return checkNotNull(path)
    }

    private fun outputFile(name: String): File {
        val root = InstrumentationRegistry.getInstrumentation().context.filesDir.resolve("evidence")
        root.mkdirs()
        return root.resolve(name)
    }

    private fun openPdf(file: File): PdfRenderer {
        assertTrue(file.length() > 5_000)
        return PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY))
    }
}
