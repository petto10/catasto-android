package it.catastoitalia.app.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.InspectionZip
import it.catastoitalia.app.SurveyCoordinator
import it.catastoitalia.app.SurveyEvent
import it.catastoitalia.app.forReport
import it.catastoitalia.app.snapshot
import it.catastoitalia.app.ui.InspectionZipPart
import it.catastoitalia.app.ui.ReportFormat
import it.catastoitalia.report.ReportConfig
import it.catastoitalia.report.ReportPayload
import it.catastoitalia.survey.SurveyEntry
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyInspection
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyPhoto
import it.catastoitalia.survey.SurveyStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InspectionZipTest {
    @Test
    fun writesEditableDocumentsGeometriesAndBothPhotoCopies() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val original = File.createTempFile("survey-original-", ".jpg", context.cacheDir)
        val stamped = File.createTempFile("survey-stamped-", ".jpg", context.cacheDir)
        try {
            photo(original, Color.BLUE)
            photo(stamped, Color.GREEN)
            val survey = inspection()
            val output = ByteArrayOutputStream()
            val report = ReportConfig() to ReportPayload(listOf(survey.entries.single().snapshot().forReport()))
            val counts = InspectionZip.write(output, survey, InspectionZipPart.entries.toSet(), report,
                originalPhoto = { original }, stampedPhoto = { stamped }, nearbyBoundaries = { emptyList() })
            val files = zipFiles(output.toByteArray())
            assertEquals(InspectionZipPart.entries.associateWith {
                if (it == InspectionZipPart.MAPS || it == InspectionZipPart.TECHNICAL) 2 else 1
            }, counts)
            assertEquals(counts.values.sum() + 1, files.size)
            assertTrue(files.keys.all { name -> name.split('/').none { it.isBlank() || it == "." || it == ".." } })
            assertTrue(files.getValue("relazione.pdf").take(5).toByteArray().decodeToString() == "%PDF-")
            val docx = zipFiles(files.getValue("relazione.docx"))
            assertTrue(docx.getValue("word/document.xml").decodeToString().contains("Bizzarone"))
            val parcelPath = "comuni/Bizzarone-A898/foglio-4/mappale-1-scheda-1"
            assertArrayEquals(original.readBytes(), files.getValue("$parcelPath/foto/originali/01-photo.jpg"))
            assertArrayEquals(stamped.readBytes(), files.getValue("$parcelPath/foto/riferimenti/01-photo.jpg"))
            assertEquals(0x89.toByte(), files.getValue("$parcelPath/estratto.png")[0])
            assertEquals(0x89.toByte(), files.getValue("estratto-generale.png")[0])
            assertTrue(files.getValue("$parcelPath/geometria.kml").decodeToString().contains("<Polygon>"))
            assertTrue(files.getValue("$parcelPath/geometria.gpx").decodeToString().contains("<trk>"))
            val geoJson = files.getValue("$parcelPath/geometria.geojson").decodeToString()
            assertEquals("Feature", JSONObject(geoJson).getString("type"))
            assertFalse(geoJson.contains("45.800333"))
            val gps = JSONObject(files.getValue("gps.json").decodeToString())
            assertEquals(45.800333, gps.getJSONArray("riferimenti").getJSONObject(0)
                .getJSONObject("posizione_operatore").getDouble("latitudine"), 0.000001)
            val photoMetadata = gps.getJSONArray("fotografie").getJSONObject(0)
            assertTrue(photoMetadata.getJSONObject("posizione_scatto_exif").isNull("precisione_m"))
            assertEquals(45.800333, photoMetadata.getJSONObject("posizione_al_blocco").getDouble("latitudine"), 0.000001)
            assertEquals(45.800444, photoMetadata.getJSONObject("posizione_operatore_pre_fotocamera").getDouble("latitudine"), 0.000001)
            assertEquals("EXIF", photoMetadata.getString("fonte_posizione_foto"))
            assertEquals("entry", photoMetadata.getString("mappale_id"))
        } finally {
            original.delete()
            stamped.delete()
        }
    }

    @Test
    fun technicalExportOmitsUnselectedPhotosGeometryAndPreciseGps() {
        val output = ByteArrayOutputStream()
        InspectionZip.write(output, inspection(), setOf(InspectionZipPart.TECHNICAL), null,
            originalPhoto = { error("Foto originale non selezionata") },
            stampedPhoto = { error("Foto con riferimenti non selezionata") },
            nearbyBoundaries = { error("Estratto cartografico non selezionato") })
        val contents = zipFiles(output.toByteArray())
        val parcelPath = "comuni/Bizzarone-A898/foglio-4/mappale-1-scheda-1/dati-tecnici.json"
        assertEquals(setOf("sopralluogo.json", parcelPath, "manifest.json"), contents.keys)
        val technical = contents.getValue(parcelPath).decodeToString()
        assertFalse(technical.contains("latitudine"))
        assertFalse(technical.contains("45.800333"))
        assertFalse(technical.contains("45.800666"))
        assertTrue(technical.contains("Misura lato sud"))
        val photoMetadata = JSONObject(technical).getJSONArray("fotografie").getJSONObject(0)
        assertEquals("Foto", photoMetadata.getString("annotazioni"))
        assertEquals("Accesso dalla strada", photoMetadata.getString("descrizione"))
        val general = JSONObject(contents.getValue("sopralluogo.json").decodeToString())
        assertEquals("Note", general.getString("conclusioni"))
        assertEquals("Ripetere la verifica", general.getString("interventi_suggeriti"))
        val manifest = JSONObject(contents.getValue("manifest.json").decodeToString())
        assertNotNull(manifest.getString("attribuzione"))
        assertEquals(2, manifest.getInt("versione_formato"))
    }

    @Test
    fun mapExtractCanOmitOperatorPosition() {
        fun entriesWith(selected: Set<InspectionZipPart>): Map<String, ByteArray> {
            val output = ByteArrayOutputStream()
            InspectionZip.write(output, inspection(), selected, null, { error("Foto non selezionata") },
                { error("Foto non selezionata") }, { emptyList() })
            return zipFiles(output.toByteArray())
        }
        val mapsOnly = entriesWith(setOf(InspectionZipPart.MAPS))
        val mapsAndGps = entriesWith(setOf(InspectionZipPart.MAPS, InspectionZipPart.GPS))
        val map = mapsOnly.keys.single { it.endsWith("/estratto.png") }
        assertFalse("gps.json" in mapsOnly)
        assertTrue("gps.json" in mapsAndGps)
        assertFalse(mapsOnly.getValue(map).contentEquals(mapsAndGps.getValue(map)))
    }

    @Test
    fun keepsRepeatedReferencesSeparateAndAppliesPhotoOrderAndProvenance() {
        val survey = inspection()
        val firstEntry = survey.entries.single()
        val firstPhoto = survey.photos.single().copy(sortOrder = 20)
        val secondPhoto = firstPhoto.copy(id = "before", shotFix = null, sortOrder = 10)
        val thirdPhoto = firstPhoto.copy(id = "without-position", shotFix = null, operatorFix = null, sortOrder = 30)
        val repeatedEntry = firstEntry.copy(id = "other", parcel = firstEntry.parcel.copy(sourceFid = 2))
        val output = ByteArrayOutputStream()
        InspectionZip.write(output, survey.copy(entries = listOf(firstEntry, repeatedEntry), photos = listOf(firstPhoto, thirdPhoto, secondPhoto)),
            setOf(InspectionZipPart.GEOJSON, InspectionZipPart.GPS), null,
            { error("Foto non selezionata") }, { error("Foto non selezionata") }, { emptyList() })
        val contents = zipFiles(output.toByteArray())
        val sheet = "comuni/Bizzarone-A898/foglio-4"
        assertTrue("$sheet/mappale-1-scheda-1/geometria.geojson" in contents)
        assertTrue("$sheet/mappale-1-scheda-2/geometria.geojson" in contents)
        val photos = JSONObject(contents.getValue("gps.json").decodeToString()).getJSONArray("fotografie")
        val before = photos.getJSONObject(0)
        assertEquals("before", before.getString("id"))
        assertEquals("GNSS_PRE_FOTOCAMERA_STIMATA", before.getString("fonte_posizione_foto"))
        assertTrue(before.isNull("posizione_scatto_exif"))
        val withoutPosition = photos.getJSONObject(2)
        assertEquals("without-position", withoutPosition.getString("id"))
        assertTrue(withoutPosition.isNull("fonte_posizione_foto"))
        assertNotNull(withoutPosition.getJSONObject("posizione_al_blocco"))
    }

    @Test
    fun zipWithDocumentsRequiresResponsibilityThenSeparateExportConfirmation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)
        val previousParts = prefs.getStringSet("inspection_zip_parts", null)?.toSet()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = SurveyStore(context)
        val inspection = store.saveInspection("Esportazione di prova", "", System.currentTimeMillis(), "")
        val coordinator = SurveyCoordinator(
            context, scope, snapshot = { _, _ -> null }, currentCandidates = { emptyList() },
            nearbyBoundaries = { emptyList() }, needsConfirmation = { false }, message = {},
        )
        val parts = setOf(InspectionZipPart.PDF, InspectionZipPart.DOCX)
        try {
            coordinator.actions.onPrepareInspectionZip(inspection.id, parts)
            val prompt = withTimeout(10_000) { requireNotNull(coordinator.state.first { it.reportConsent != null }.reportConsent) }
            assertEquals(ReportFormat.ZIP, prompt.format)
            withContext(Dispatchers.Main.immediate) {
                coordinator.actions.onConfirmReportConsent(prompt.token, true, false)
                assertEquals(prompt.token, coordinator.state.value.reportConsent?.token)
                assertNull(coordinator.state.value.inspectionZip.ready)
                coordinator.actions.onConfirmReportConsent(prompt.token, true, true)
            }
            val ready = withTimeout(30_000) {
                requireNotNull(coordinator.state.first { it.inspectionZip.ready != null }.inspectionZip.ready)
            }
            assertEquals(parts.associateWith { 1 }, ready.contents)
            assertNull(withTimeoutOrNull(200) { coordinator.events.first() })
            coordinator.actions.onSendInspectionZip(ready.token, false)
            val event = withTimeout(10_000) { coordinator.events.first() } as SurveyEvent.SaveFile
            try {
                assertEquals("application/zip", event.mime)
                assertEquals(setOf("relazione.pdf", "relazione.docx", "manifest.json"),
                    zipFiles(event.file.readBytes()).keys)
            } finally {
                event.file.parentFile?.deleteRecursively()
            }
        } finally {
            scope.cancel()
            store.deleteInspection(inspection.id)
            prefs.edit().putStringSet("inspection_zip_parts", previousParts).apply()
        }
    }

    private fun inspection(): SurveyInspection {
        val parcel = SurveyParcel(
            cadastralCode = "A898", municipality = "Bizzarone", provinceCode = "CO", section = "", sheet = 4, parcel = "1",
            annex = "", development = "", reference = "../A898_000400.1", sourceVersion = "test", sourceFid = 1,
            latitude = 45.8005, longitude = 8.9005,
            geometryGeoJson = """{"type":"Polygon","coordinates":[[[8.9,45.8],[8.901,45.8],[8.901,45.801],[8.9,45.801],[8.9,45.8]]]}""",
        )
        val time = 1_767_225_600_000L
        val fix = SurveyFix(45.800333, 8.900222, 8.4, time)
        val shot = SurveyPhoto("photo", "original.jpg", "stamped.jpg", time, "Foto", parcel, SurveyOrigin.MANUAL, fix,
            SurveyFix(45.800666, 8.900444, null, time), "entry", "inspection",
            operatorFix = SurveyFix(45.800444, 8.900333, 7.0, time), description = "Accesso dalla strada")
        val entry = SurveyEntry("entry", "Mappale", "Misura lato nord", parcel, SurveyOrigin.MANUAL, fix, time,
            setOf("inspection"), listOf(shot), inspectionNotes = "Misura lato sud")
        return SurveyInspection("inspection", "Verifica", "", time, "Note", time, listOf(entry), listOf(shot),
            suggestedInterventions = "Ripetere la verifica")
    }

    private fun photo(file: File, color: Int) {
        val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun zipFiles(bytes: ByteArray): Map<String, ByteArray> = ZipInputStream(bytes.inputStream()).use { input ->
        buildMap {
            while (true) {
                val entry = input.nextEntry ?: break
                put(entry.name, input.readBytes())
                input.closeEntry()
            }
        }
    }
}
