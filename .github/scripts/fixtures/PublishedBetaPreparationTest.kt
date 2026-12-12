package it.catastoitalia.app.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import it.catastoitalia.app.CustomCategoryStore
import it.catastoitalia.app.OperatorProfileStore
import it.catastoitalia.app.ReportDefaultsStore
import it.catastoitalia.app.SurveyCoordinator
import it.catastoitalia.app.SurveyEvent
import it.catastoitalia.app.TermsAcceptanceStore
import it.catastoitalia.app.geoJson
import it.catastoitalia.app.rightsIdentity
import it.catastoitalia.app.ui.ReportDefaults
import it.catastoitalia.app.ui.ReportFormat
import it.catastoitalia.app.ui.ReportSection
import it.catastoitalia.app.ui.ReportTarget
import it.catastoitalia.app.updates.UpdateRelease
import it.catastoitalia.app.updates.chooseRelease
import it.catastoitalia.app.updates.installedVersion
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.ParcelQuery
import it.catastoitalia.packages.DownloadTarget
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.survey.OperatorProfile
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyStore
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PublishedBetaPreparationTest {
    private val defaults = ReportDefaults(
        title = "Relazione verificata",
        header = "Servizio catastale",
        studio = "Comune di Bizzarone",
        office = "Ufficio tecnico",
        surveyor = "Rilevatore di prova",
        sections = setOf(ReportSection.GPS, ReportSection.PHOTOS),
    )
    private val bizzarone = MunicipalityId("lombardia", "CO", "A898")
    private val gpsTarget = DownloadTarget("lombardia", gpsCatalog = true)
    private val parcelReference = "A898_000400.1"
    private val operator = OperatorProfile(fullName = "Rilevatore di archivio", qualification = "Geometra", organization = "Comune di Bizzarone")
    private val categoryName = "Verifica mappali di archivio"

    @Test
    fun preparesExistingDataAndRecognizesTheCandidateWithThePublishedBetaCode() = runBlocking(Dispatchers.IO) {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("upgradePhase") == "prepare")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val offline = OfflinePackages(context)
        val marker = context.filesDir.resolve("upgrade-check.json")
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)

        verifyCandidateRelease(context, requireNotNull(arguments.getString("candidateRelease")))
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
            .putBoolean("vibrazione", true).putFloat("opacita", 0.65f).putFloat("opacita_ortofoto", 0.55f)
            .putString("preferiti", JSONArray().put(favorite).toString()).commit())
        val terms = TermsAcceptanceStore(context).accept()
        assertEquals("2.0", terms.version)
        OperatorProfileStore(context).save(operator, declared = true)
        CustomCategoryStore(context).save(null, categoryName)
        val updatePreferences = context.getSharedPreferences("app-updates", Context.MODE_PRIVATE)
        assertTrue(updatePreferences.edit().putBoolean("automatic", false).putBoolean("wifi_only", false).commit())
        marker.writeText(
            JSONObject().put("version", municipality.version).put("gpsVersion", gps.version)
                .put("gpkgSha256", municipality.gpkg.sha256()).put("pmtilesSha256", municipality.pmtiles.sha256())
                .put("gpsSha256", gps.database.sha256()).put("favoriteJson", favorite.toString())
                .put("survey", prepareSurvey(context, parcel))
                .put("baselineTermsAt", terms.acceptedAtMillis).toString(),
        )
    }

    private fun verifyCandidateRelease(context: Context, encoded: String) {
        val installed = context.installedVersion()
        assertEquals("0.3.0-beta.1", installed.name)
        assertEquals(5L, installed.code)
        val json = JSONObject(Base64.decode(encoded, Base64.NO_WRAP).toString(Charsets.UTF_8))
        assertTrue(json.getBoolean("prerelease"))
        val release = requireNotNull(UpdateRelease.fromGitHub(json))
        assertEquals("v0.5.0-beta.1", release.tag)
        assertEquals(6L, release.code)
        assertEquals("Catasto-Italia-v0.5.0-beta.1.apk", release.apkName)
        val apk = json.getJSONArray("assets").getJSONObject(0)
        assertEquals(apk.getLong("size"), release.apkBytes)
        assertEquals(apk.getString("digest").removePrefix("sha256:"), release.assetDigest)
        assertTrue(release.notes.isNotBlank() && "catasto-version-code" !in release.notes)
        assertEquals(release, chooseRelease(installed, listOf(release)))
    }

    private suspend fun prepareSurvey(context: Context, parcel: Parcel): JSONObject {
        val store = SurveyStore(context)
        val category = CustomCategoryStore(context).categories().single { it.name == categoryName }
        val survey = store.saveInspection("Sopralluogo di prova", "Archivio 0.3", System.currentTimeMillis(), "Nota del sopralluogo",
            category, OperatorProfileStore(context).effective())
        val selection = SurveyFix(
            parcel.coordinate.latitude + 0.00015, parcel.coordinate.longitude - 0.0001, 5.0,
            System.currentTimeMillis(), assessment = "BORDER", boundaryDistanceMetres = 2.5,
        )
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
            reference, SurveyOrigin.MANUAL, selection, title = "Mappale archiviato", notes = "Nota del mappale", inspectionId = survey.id,
        )
        val partial = store.saveEntry(
            reference, SurveyOrigin.MANUAL, selection.copy(accuracyMetres = null), title = "Posizione senza stima",
        )
        val manual = store.saveEntry(reference, SurveyOrigin.MANUAL, title = "Selezione senza GPS")
        val capture = store.prepareCapture(reference, SurveyOrigin.MANUAL, selection, entry.id, survey.id)
        val original = store.fileForOriginal(capture)
        // A technical camera-input fixture exercises the 0.3 photo pipeline without a physical camera.
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.BLUE)
            original.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
        } finally {
            bitmap.recycle()
        }
        ExifInterface(original.absolutePath).apply {
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "45/1,50/1,12/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "8/1,57/1,20/1")
            setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
            saveAttributes()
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

            val shot = requireNotNull(stored.shotFix)
            assertEquals(45.8366666667, shot.latitude, 0.0000001)
            assertEquals(8.9555555556, shot.longitude, 0.0000001)
            coordinator.importLogo(Uri.fromFile(original))
            val logoConsent = requireNotNull(withTimeout(30_000) {
                coordinator.state.first { it.reportConsent != null }.reportConsent
            })
            coordinator.actions.onConfirmReportConsent(logoConsent.token, true, false)
            withTimeout(30_000) { coordinator.state.first { it.reportLogo != null } }
            val logoHash = context.filesDir.resolve("survey/report-logo").sha256()
            assertEquals(originalHash, logoHash)

            val reports = ReportDefaultsStore(context)
            reports.save(defaults, defaults.options().rightsIdentity(reports.logo))
            val pdf = exportReport(coordinator, context, survey.id, ReportFormat.PDF, "pdf")
            verifyReadableReport(pdf)
            val docx = exportReport(coordinator, context, survey.id, ReportFormat.DOCX, "docx")
            ZipFile(docx).use { assertTrue(it.getEntry("word/document.xml") != null) }
            return JSONObject().put("inspectionId", survey.id).put("entryId", entry.id).put("photoId", stored.id)
                .put("categoryId", category.id)
                .put("originalSha256", originalHash).put("stampedSha256", stampedHash)
                .put("reportSha256", pdf.sha256()).put("wordSha256", docx.sha256()).put("logoSha256", logoHash)
                .put("partialId", partial.id).put("manualId", manual.id)
                .put("selectionAt", selection.timestampMillis).put("selectionLatitude", selection.latitude)
                .put("selectionLongitude", selection.longitude).put("shotAt", shot.timestampMillis)
                .put("shotLatitude", shot.latitude).put("shotLongitude", shot.longitude)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun exportReport(
        coordinator: SurveyCoordinator,
        context: Context,
        inspectionId: String,
        format: ReportFormat,
        extension: String,
    ): File {
        coordinator.actions.onCreateReport(ReportTarget.Inspection(inspectionId), defaults.options().copy(share = false, format = format))
        val consent = requireNotNull(withTimeout(30_000) { coordinator.state.first { it.reportConsent != null }.reportConsent })
        coordinator.actions.onConfirmReportConsent(consent.token, false, true)
        val event = withTimeout(30_000) { coordinator.events.first() } as SurveyEvent.SaveFile
        val file = checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)).resolve("sopralluogo-upgrade.$extension")
        coordinator.writeExport(event.file, Uri.fromFile(file))
        return file
    }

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
