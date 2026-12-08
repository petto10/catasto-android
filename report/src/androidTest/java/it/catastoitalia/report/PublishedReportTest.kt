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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the real public GeoPackages supplied by the release-fixture script. */
@RunWith(AndroidJUnit4::class)
class PublishedReportTest {
    @Test
    fun wordReportKeepsEditableTextTablesAndAttributedEmbeddedMedia() {
        val parcel = bizzarone()
        val illustration = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        val imageBytes = try {
            illustration.eraseColor(Color.BLUE)
            ByteArrayOutputStream().also { check(illustration.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally {
            illustration.recycle()
        }
        val image = ReportImage("Confronto foto & mappa") { ByteArrayInputStream(imageBytes) }
        val title = "Verifica dell’area <nord> & sopralluogo"
        val payload = ReportPayload(
            parcels = listOf(parcel.copy(
                gps = ReportGps(parcel.parcel.coordinate, capturedAt = Instant.parse("2026-09-23T12:30:00Z")),
                photos = listOf(image),
            )),
            projectName = "Verifica catastale",
            inspectionId = "relazione-bizzarone",
            category = "Sopralluogo tecnico",
            operator = ReportOperator("Tecnico di collaudo", "Geometra", organization = "Ente di collaudo"),
            notes = "Annotazione da modificare.",
        )
        val zipped = ByteArrayOutputStream()
        DocxReport.generate(zipped, ReportConfig(title = title, studio = "Ente di collaudo", logo = image), payload)
        val parts = ZipInputStream(ByteArrayInputStream(zipped.toByteArray())).use { zip ->
            buildMap {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    put(entry.name, zip.readBytes())
                }
            }
        }
        val parser = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
        val document = parser.parse(ByteArrayInputStream(parts.getValue("word/document.xml")))
        val wordNs = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
        val texts = document.getElementsByTagNameNS(wordNs, "t")
        val editable = List(texts.length) { texts.item(it).textContent }
        assertTrue(document.getElementsByTagNameNS(wordNs, "tbl").length >= 3)
        assertTrue(editable.containsAll(listOf(
            title, parcel.parcel.reference, "Sopralluogo tecnico", "Tecnico di collaudo", "Geometra",
            "Annotazione da modificare.", "Confronto foto & mappa", "Posizione GPS dell’operatore",
            "Non disponibile", "Firma",
        )))
        assertEquals(1, editable.count { it == "Ente di collaudo" })
        assertTrue(editable.any { "Agenzia delle Entrate, CC BY 4.0" in it })
        assertTrue(editable.any { "creativecommons.org/licenses/by/4.0/" in it })
        assertFalse(editable.any { "Dichiarazione di responsabilità" in it })
        assertEquals(4, document.getElementsByTagNameNS(wordNs, "drawing").length)

        assertTrue(parts.containsKey("[Content_Types].xml"))
        assertTrue(parts.containsKey("word/styles.xml"))
        val relationships = parser.parse(ByteArrayInputStream(parts.getValue("word/_rels/document.xml.rels")))
        val includes = relationships.getElementsByTagNameNS(
            "http://schemas.openxmlformats.org/package/2006/relationships", "Relationship",
        )
        for (index in 0 until includes.length) {
            val target = includes.item(index).attributes.getNamedItem("Target").nodeValue
            assertTrue(parts.getValue("word/$target").isNotEmpty())
        }
        assertEquals(5, includes.length)
    }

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
