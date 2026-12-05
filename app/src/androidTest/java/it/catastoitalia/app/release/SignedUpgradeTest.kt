package it.catastoitalia.app.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import it.catastoitalia.app.SurveyCoordinator
import it.catastoitalia.app.SurveyEvent
import it.catastoitalia.app.geoJson
import it.catastoitalia.app.ui.ReportOptions
import it.catastoitalia.app.ui.ReportTarget
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.ParcelQuery
import it.catastoitalia.packages.DownloadTarget
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.survey.SurveyFilter
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyStore
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SignedUpgradeTest {
    private val bizzarone = MunicipalityId("lombardia", "CO", "A898")
    private val gpsTarget = DownloadTarget("lombardia", gpsCatalog = true)
    private val parcelReference = "A898_000400.1"

    @Test
    fun downloadedGeodataAndSurveyArchiveSurviveReplacement() = runBlocking(Dispatchers.IO) {
        val phase = InstrumentationRegistry.getArguments().getString("upgradePhase")
        assumeTrue(phase == "prepare" || phase == "verify")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val offline = OfflinePackages(context)
        val marker = context.filesDir.resolve("upgrade-check.json")
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)

        if (phase == "prepare") {
            assertEquals(2L, versionCode(context))
            val manifest = offline.refreshManifest()
            val region = manifest.regions.single { it.key == "lombardia" }
            val published = region.areas.single { it.code == "CO" }.municipalities.single { it.id == bizzarone }
            offline.downloadGpsCatalog("lombardia")
            val gps = awaitDownload(offline, gpsTarget, offline.gpsCatalogs) { it.region == "lombardia" }
            val target = DownloadTarget(bizzarone)
            offline.download(target)
            val municipality = awaitDownload(offline, target, offline.installed) { it.id == bizzarone }
            assertEquals(published.packageVersion, municipality.version)
            assertEquals(published.geopackageBytes, municipality.gpkg.length())
            assertEquals(published.pmtilesBytes, municipality.pmtiles.length())
            val parcel = realParcel(municipality.gpkg, municipality.version)
            val favorite = previousFavorite(parcel)
            assertTrue(preferences.edit().putString("tema", "DARK").putBoolean("basi_online", false)
                .putBoolean("vibrazione", true).putFloat("opacita", 0.65f)
                .putString("preferiti", JSONArray().put(favorite).toString()).commit())
            marker.writeText(
                JSONObject().put("version", municipality.version).put("gpsVersion", gps.version)
                    .put("gpkgSha256", municipality.gpkg.sha256()).put("pmtilesSha256", municipality.pmtiles.sha256())
                    .put("gpsSha256", gps.database.sha256()).put("favoriteJson", favorite.toString())
                    .put("survey", prepareSurvey(context, parcel)).toString(),
            )
        } else {
            assertEquals(3L, versionCode(context))
            assertNull(context.getSystemService(ConnectivityManager::class.java).activeNetwork)
            assertTrue("Marker del confronto assente dopo l’aggiornamento", marker.isFile)
            val previous = JSONObject(marker.readText())
            val municipality = withTimeout(30_000) { offline.installed.first { rows -> rows.any { it.id == bizzarone } } }
                .single { it.id == bizzarone }
            val gps = withTimeout(30_000) { offline.gpsCatalogs.first { rows -> rows.any { it.region == "lombardia" } } }
                .single { it.region == "lombardia" }
            assertEquals(previous.getString("version"), municipality.version)
            assertEquals(previous.getString("gpsVersion"), gps.version)
            assertEquals(previous.getString("gpkgSha256"), municipality.gpkg.sha256())
            assertEquals(previous.getString("pmtilesSha256"), municipality.pmtiles.sha256())
            assertEquals(previous.getString("gpsSha256"), gps.database.sha256())
            assertEquals("DARK", preferences.getString("tema", null))
            assertTrue(preferences.contains("basi_online") && !preferences.getBoolean("basi_online", true))
            assertTrue(preferences.getBoolean("vibrazione", false))
            assertEquals(0.65f, preferences.getFloat("opacita", 0f), 0.001f)
            val parcel = realParcel(municipality.gpkg, municipality.version)
            val favorites = JSONArray(preferences.getString("preferiti", "[]"))
            assertEquals(1, favorites.length())
            assertEquals(previous.getString("favoriteJson"), favorites.getJSONObject(0).toString())
            assertEquals(parcel.reference, favorites.getJSONObject(0).getString("reference"))
            verifySurvey(context, parcel, previous.getJSONObject("survey"))
        }
    }

    private suspend fun prepareSurvey(context: Context, parcel: Parcel): JSONObject {
        val store = SurveyStore(context)
        val survey = store.saveInspection("Sopralluogo di prova", "Archivio 0.2", System.currentTimeMillis(), "Nota del sopralluogo")
        val selection = SurveyFix(parcel.coordinate.latitude, parcel.coordinate.longitude, 5.0, System.currentTimeMillis())
        val reference = SurveyParcel(
            cadastralCode = parcel.key.municipalityCode,
            municipality = "Bizzarone",
            provinceCode = bizzarone.area,
            section = parcel.section,
            sheet = parcel.sheet,
            parcel = parcel.number,
            annex = parcel.annex,
            development = parcel.development,
            reference = parcel.reference,
            sourceVersion = parcel.key.version,
            sourceFid = parcel.key.fid,
            latitude = parcel.coordinate.latitude,
            longitude = parcel.coordinate.longitude,
            geometryGeoJson = parcel.geoJson().toString(),
            areaSquareMetres = parcel.areaSquareMeters,
            perimeterMetres = parcel.perimeterMeters,
        )
        val entry = store.saveEntry(
            reference, SurveyOrigin.GPS, selection, title = "Mappale archiviato", notes = "Nota del mappale", inspectionId = survey.id,
        )
        val capture = store.prepareCapture(reference, SurveyOrigin.GPS, selection, entry.id, survey.id)
        val original = store.fileForOriginal(capture)
        // A technical camera-input fixture exercises the 0.2 photo pipeline without a physical camera.
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.BLUE)
            original.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        } finally {
            bitmap.recycle()
        }
        val originalHash = original.sha256()

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val coordinator = SurveyCoordinator(
                context, scope, snapshot = { _, _ -> null }, currentCandidates = { emptyList() },
                nearbyBoundaries = { emptyList() }, needsConfirmation = { false },
                message = { Log.i("SignedUpgradeTest", it) },
            )
            coordinator.receivePhoto(saved = true)
            val stored = withTimeout(30_000) {
                store.entries.first { entries -> entries.any { it.id == entry.id && it.photos.isNotEmpty() } }
            }.single { it.id == entry.id }.photos.single()
            store.updatePhotoNotes(stored.id, "Nota della foto")
            val stampedHash = store.fileForStamped(stored).sha256()
            assertEquals(originalHash, original.sha256())
            assertNotEquals(originalHash, stampedHash)

            coordinator.actions.onCreateReport(ReportTarget.Inspection(survey.id), ReportOptions(share = false))
            val event = withTimeout(30_000) { coordinator.events.first() } as SurveyEvent.SaveFile
            val pdf = exportedReport(context)
            coordinator.writeExport(event.file, Uri.fromFile(pdf))
            verifyReadableReport(pdf)
            return JSONObject().put("inspectionId", survey.id).put("entryId", entry.id).put("photoId", stored.id)
                .put("originalSha256", originalHash).put("stampedSha256", stampedHash)
                .put("reportSha256", pdf.sha256()).put("selectionAt", selection.timestampMillis)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun verifySurvey(context: Context, parcel: Parcel, previous: JSONObject) {
        val store = SurveyStore(context)
        val survey = withTimeout(30_000) {
            store.inspections.first { rows -> rows.any { it.id == previous.getString("inspectionId") } }
        }.single { it.id == previous.getString("inspectionId") }
        assertEquals("Sopralluogo di prova", survey.title)
        assertEquals("Archivio 0.2", survey.description)
        assertEquals("Nota del sopralluogo", survey.notes)
        val entry = survey.entries.single()
        assertEquals(previous.getString("entryId"), entry.id)
        assertEquals("Mappale archiviato", entry.title)
        assertEquals("Nota del mappale", entry.notes)
        assertEquals(parcel.reference, entry.parcel.reference)
        assertEquals(parcel.key.version, entry.parcel.sourceVersion)
        assertEquals(parcel.geoJson().toString(), entry.parcel.geometryGeoJson)
        assertEquals(SurveyOrigin.GPS, entry.origin)
        assertEquals(SurveyFix(parcel.coordinate.latitude, parcel.coordinate.longitude, 5.0, previous.getLong("selectionAt")), entry.fix)
        assertEquals(entry.id, store.search(SurveyFilter(text = "Nota del mappale", inspectionId = survey.id)).single().id)
        val photo = entry.photos.single()
        assertEquals(previous.getString("photoId"), photo.id)
        assertEquals(survey.id, photo.inspectionId)
        assertEquals("Nota della foto", photo.notes)
        assertEquals(entry.parcel, photo.parcel)
        assertEquals(entry.fix, photo.selectionFix)
        assertEquals(previous.getString("originalSha256"), store.fileForOriginal(photo).sha256())
        assertEquals(previous.getString("stampedSha256"), store.fileForStamped(photo).sha256())
        val pdf = exportedReport(context)
        assertEquals(previous.getString("reportSha256"), pdf.sha256())
        verifyReadableReport(pdf)
    }

    private fun exportedReport(context: Context): File =
        checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)).resolve("sopralluogo-upgrade.pdf")

    private fun verifyReadableReport(pdf: File) {
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer -> assertTrue(renderer.pageCount > 0) }
        }
    }

    private fun realParcel(database: File, version: String): Parcel =
        CadastreDatabase(database, bizzarone.code, version).use { cadastre ->
            cadastre.search(ParcelQuery(bizzarone.code, "", 4, "1")).first { it.reference == parcelReference }
        }

    private fun previousFavorite(parcel: Parcel) = JSONObject()
        .put("id", "${parcel.key.municipalityCode}|${parcel.key.version}|${parcel.key.fid}")
        .put("municipality", "Bizzarone").put("code", bizzarone.code)
        .put("sheet", parcel.sheet.toString()).put("parcel", parcel.number)
        .put("section", parcel.section.ifBlank { null }).put("annex", parcel.annex.ifBlank { null })
        .put("development", parcel.development.ifBlank { null }).put("invalid", parcel.repaired)
        .put("area", parcel.areaSquareMeters).put("perimeter", parcel.perimeterMeters)
        .put("reference", parcel.reference).put("lat", parcel.coordinate.latitude).put("lon", parcel.coordinate.longitude)

    private suspend fun <T> awaitDownload(
        offline: OfflinePackages,
        target: DownloadTarget,
        installed: StateFlow<List<T>>,
        matches: (T) -> Boolean,
    ): T = withTimeout(180_000) {
        combine(installed, offline.jobs) { items, jobs ->
            val job = jobs.firstOrNull { it.target == target }
            check(job?.state != WorkInfo.State.FAILED && job?.state != WorkInfo.State.CANCELLED) {
                "Installazione $target fallita: ${job?.message}"
            }
            items.firstOrNull(matches)
        }.first { it != null }!!
    }

    @Suppress("DEPRECATION")
    private fun versionCode(context: Context): Long {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
    }

    private fun File.sha256(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val bytes = input.read(buffer)
                if (bytes < 0) break
                digest.update(buffer, 0, bytes)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
