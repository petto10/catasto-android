package it.catastoitalia.app.release

import android.graphics.Bitmap
import android.graphics.Color
import android.content.Context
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
            assertEquals(InspectionZipPart.entries.associateWith { 1 }, counts)
            assertEquals(counts.size + 1, files.size)
            assertTrue(files.keys.all { name -> name.split('/').none { it.isBlank() || it == "." || it == ".." } })
            assertTrue(files.getValue("documenti/relazione.pdf").take(5).toByteArray().decodeToString() == "%PDF-")
            val docx = zipFiles(files.getValue("documenti/relazione.docx"))
            assertTrue(docx.getValue("word/document.xml").decodeToString().contains("Bizzarone"))
            assertArrayEquals(original.readBytes(), files.filterKeys { it.startsWith("foto/originali/") }.values.single())
            assertArrayEquals(stamped.readBytes(), files.filterKeys { it.startsWith("foto/riferimenti/") }.values.single())
            assertTrue(files.entries.any { it.key.startsWith("estratti/") && it.key.endsWith(".png") && it.value[0] == 0x89.toByte() })
            assertTrue(files.entries.any { it.key.startsWith("geometrie/kml/") && it.value.decodeToString().contains("<Polygon>") })
            assertTrue(files.entries.any { it.key.startsWith("geometrie/gpx/") && it.value.decodeToString().contains("<trk>") })
            val geoJson = files.filterKeys { it.startsWith("geometrie/geojson/") }.values.single().decodeToString()
            assertEquals("Feature", JSONObject(geoJson).getString("type"))
            assertFalse(geoJson.contains("45.800333"))
            val gps = JSONObject(files.getValue("dati/gps.json").decodeToString())
            assertEquals(45.800333, gps.getJSONArray("riferimenti").getJSONObject(0)
                .getJSONObject("posizione_operatore").getDouble("latitudine"), 0.000001)
            assertTrue(gps.getJSONArray("fotografie").getJSONObject(0).getJSONObject("posizione_scatto").isNull("precisione_m"))
            assertEquals("entry", gps.getJSONArray("fotografie").getJSONObject(0).getString("mappale_id"))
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
        assertEquals(setOf("dati/tecnici.json", "manifest.json"), contents.keys)
        val technical = contents.getValue("dati/tecnici.json").decodeToString()
        assertFalse(technical.contains("latitudine"))
        assertFalse(technical.contains("45.800333"))
        assertFalse(technical.contains("45.800666"))
        assertTrue(technical.contains("Misura lato nord"))
        assertEquals("Foto", JSONObject(technical).getJSONArray("fotografie").getJSONObject(0).getString("annotazioni"))
        assertNotNull(JSONObject(contents.getValue("manifest.json").decodeToString()).getString("attribuzione"))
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
        val map = mapsOnly.keys.single { it.startsWith("estratti/") }
        assertFalse("dati/gps.json" in mapsOnly)
        assertTrue("dati/gps.json" in mapsAndGps)
        assertFalse(mapsOnly.getValue(map).contentEquals(mapsAndGps.getValue(map)))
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
                assertEquals(setOf("documenti/relazione.pdf", "documenti/relazione.docx", "manifest.json"),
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
            SurveyFix(45.800666, 8.900444, null, time), "entry", "inspection")
        val entry = SurveyEntry("entry", "Mappale", "Misura lato nord", parcel, SurveyOrigin.MANUAL, fix, time,
            setOf("inspection"), listOf(shot))
        return SurveyInspection("inspection", "Verifica", "", time, "Note", time, listOf(entry), listOf(shot))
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
