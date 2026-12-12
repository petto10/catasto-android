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
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.ParcelQuery
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.util.zip.ZipFile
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
        assertEquals(5, document.getElementsByTagNameNS(wordNs, "drawing").length)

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
        assertEquals(6, includes.length)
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

    @Test
    fun threeParcelsKeepSixPhotographsAndTheirDistinctCoordinateSources() {
        val source = bizzarone()
        val parcels = CadastreDatabase(fixture("bizzaronePath"), "A898", source.parcel.key.version).use { db ->
            db.search(ParcelQuery("A898", "", 4), limit = 12).filter { it.geometry.isNotEmpty() }.distinctBy { it.reference }.take(3)
        }
        assertEquals(3, parcels.size)
        val stamp = Instant.parse("2026-09-23T12:31:00Z")
        val examplePixels = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
        val imageBytes = try {
            examplePixels.eraseColor(Color.rgb(218, 26, 192))
            ByteArrayOutputStream().also { check(examplePixels.compress(Bitmap.CompressFormat.PNG, 100, it)) }.toByteArray()
        } finally {
            examplePixels.recycle()
        }
        val reportParcels = parcels.mapIndexed { index, parcel ->
            val base = parcel.coordinate
            val exif = Coordinate(base.longitude + 0.00006, base.latitude + 0.00006)
            val preCamera = ReportGps(Coordinate(base.longitude - 0.00004, base.latitude + 0.00005), 8.0, capturedAt = stamp.minusSeconds(4))
            val first = ReportImage(
                caption = "Descrizione di collaudo ${index + 1}a",
                captureCoordinate = exif,
                capturedAt = stamp,
                preCaptureGps = preCamera,
                selectionCoordinate = base,
            ) { ByteArrayInputStream(imageBytes) }
            val second = first.copy(
                caption = "Descrizione di collaudo ${index + 1}b",
                captureCoordinate = null,
                preCaptureGps = preCamera.takeIf { index != parcels.lastIndex },
            )
            source.copy(parcel = parcel, notes = "Annotazione mappale ${index + 1}", photos = listOf(first, second))
        }
        val payload = ReportPayload(
            parcels = reportParcels,
            projectName = "Verifica dell’archivio",
            inspectionId = "tre-mappali",
            notes = "Nota complessiva",
            conclusions = "Conclusione di collaudo",
            suggestedInterventions = "Intervento di collaudo",
        )
        val config = ReportConfig(sections = ReportSections(qrCode = false), photoLayout = ReportPhotoLayout.TWO_PER_ROW)

        val word = outputFile("sopralluogo-tre-mappali.docx")
        word.outputStream().use { DocxReport.generate(it, config, payload) }
        ZipFile(word).use { zipped ->
            val xml = zipped.getInputStream(zipped.getEntry("word/document.xml")).use { stream ->
                DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(stream)
            }
            val wordNs = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
            val paragraphs = xml.getElementsByTagNameNS(wordNs, "t")
            val text = List(paragraphs.length) { paragraphs.item(it).textContent }
            assertEquals((1..6).map { "Foto $it" }, text.filter { it.matches(Regex("Foto [1-6]")) })
            assertEquals(3, text.count { it == "Posizione di scatto · GPS EXIF" })
            assertEquals(5, text.count { it == "Posizione approssimativa · GNSS prima dello scatto" })
            assertEquals(1, text.count { it == "Coordinate di scatto non disponibili" })
            assertEquals(6, text.count { it.startsWith("Posizione di selezione ·") })
            assertTrue(text.any { "Mappali · 3" in it && "Fotografie · 6" in it })
            assertTrue(text.containsAll(listOf(
                "Inquadramento catastale generale", "Conclusione di collaudo", "Intervento di collaudo", "Firma",
                "Annotazione mappale 1", "Annotazione mappale 2", "Annotazione mappale 3",
            )))
            val headings = text.filter { it.matches(Regex("Mappale [1-3] · .*")) }
            assertEquals(parcels.mapIndexed { index, parcel -> "Mappale ${index + 1} · Bizzarone · ${parcel.reference}" }, headings)
            assertEquals(3, xml.getElementsByTagNameNS(wordNs, "pageBreakBefore").length)
            assertEquals(3, xml.getElementsByTagNameNS(wordNs, "cantSplit").length)
            assertEquals(10, xml.getElementsByTagNameNS(wordNs, "drawing").length)
            assertEquals(6, zipped.entries().asSequence().count { it.name.endsWith(".jpeg") })
        }

        val pdf = outputFile("sopralluogo-tre-mappali.pdf")
        pdf.outputStream().use { PdfReport.generate(it, config, payload) }
        openPdf(pdf).use { renderer ->
            assertTrue(renderer.pageCount >= 4)
            val pagesWithTwoPhotographs = (0 until renderer.pageCount).count { index ->
                renderer.openPage(index).use { page ->
                    val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                    try {
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        (100 until 740 step 5).any { row ->
                            val left = bitmap.getPixel(165, row)
                            val right = bitmap.getPixel(430, row)
                            listOf(left, right).all { color ->
                                Color.red(color) > 180 && Color.green(color) < 70 && Color.blue(color) > 155
                            }
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
            assertEquals(3, pagesWithTwoPhotographs)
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
