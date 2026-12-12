package it.catastoitalia.app.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.ConnectivityManager
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.CustomCategoryStore
import it.catastoitalia.app.OperatorProfileStore
import it.catastoitalia.app.ReportDefaultsStore
import it.catastoitalia.app.SurveyCoordinator
import it.catastoitalia.app.SurveyEvent
import it.catastoitalia.app.TermsAcceptanceStore
import it.catastoitalia.app.rightsIdentity
import it.catastoitalia.app.geoJson
import it.catastoitalia.app.ui.ReportDefaults
import it.catastoitalia.app.ui.ReportSection
import it.catastoitalia.app.ui.ReportTarget
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.Parcel
import it.catastoitalia.cadastre.ParcelQuery
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.survey.InspectionCategory
import it.catastoitalia.survey.OperatorProfile
import it.catastoitalia.survey.SurveyFilter
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyStore
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
    private val parcelReference = "A898_000400.1"
    private val operator = OperatorProfile(fullName = "Rilevatore di archivio", qualification = "Geometra", organization = "Comune di Bizzarone")
    private val categoryName = "Verifica mappali di archivio"
    private val defaults = ReportDefaults(
        title = "Relazione verificata",
        header = "Servizio catastale",
        studio = "Comune di Bizzarone",
        office = "Ufficio tecnico",
        surveyor = "Rilevatore di prova",
        sections = setOf(ReportSection.GPS, ReportSection.PHOTOS),
    )

    @Test
    fun downloadedGeodataAndSurveyArchiveSurviveReplacement() = runBlocking(Dispatchers.IO) {
        val phase = InstrumentationRegistry.getArguments().getString("upgradePhase")
        assumeTrue(phase == "verify" || phase == "restart")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(6L, versionCode(context))
        assertNull(context.getSystemService(ConnectivityManager::class.java).activeNetwork)
        val marker = context.filesDir.resolve("upgrade-check.json")
        assertTrue("Marker del confronto assente dopo l’aggiornamento", marker.isFile)
        val previous = JSONObject(marker.readText())
        val survey = previous.getJSONObject("survey")
        val reportSettings = ReportDefaultsStore(context)
        val acceptance = requireNotNull(TermsAcceptanceStore(context).readCurrent())
        assertEquals("2.0", acceptance.version)
        assertEquals(previous.getLong("baselineTermsAt"), acceptance.acceptedAtMillis)
        assertEquals(survey.getString("logoSha256"), reportSettings.logo.sha256())
        val configuredIdentity = defaults.options().rightsIdentity(reportSettings.logo)
        assertEquals(defaults, reportSettings.read())
        assertTrue(!reportSettings.requiresRights(configuredIdentity))
        assertEquals(operator, OperatorProfileStore(context).effective())
        assertEquals(survey.getString("categoryId"), CustomCategoryStore(context).categories().single { it.name == categoryName }.id)
        val updatePreferences = context.getSharedPreferences("app-updates", Context.MODE_PRIVATE)
        assertTrue(updatePreferences.contains("automatic") && !updatePreferences.getBoolean("automatic", true))
        assertTrue(updatePreferences.contains("wifi_only") && !updatePreferences.getBoolean("wifi_only", true))

        if (phase == "restart") {
            verifyDefaultLogoInNewPdf(context, reportSettings.read(), survey.getString("entryId"))
        } else {
            val parcel = verifyGeodataAndPreferences(context, previous)
            verifySurvey(context, parcel, survey)
        }
    }

    private suspend fun verifyDefaultLogoInNewPdf(context: Context, configured: ReportDefaults, entryId: String) {
        val archive = SurveyStore(context)
        withTimeout(20_000) { archive.entries.first { entries -> entries.any { it.id == entryId } } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val coordinator = SurveyCoordinator(
                context, scope, snapshot = { _, _ -> null }, currentCandidates = { emptyList() },
                nearbyBoundaries = { emptyList() }, needsConfirmation = { false }, message = {},
            )
            coordinator.actions.onCreateReport(ReportTarget.SavedParcel(entryId), configured.options().copy(share = false))
            val confirmation = requireNotNull(withTimeout(20_000) { coordinator.state.first { it.reportConsent != null }.reportConsent })
            assertTrue(confirmation.generatesPdf && !confirmation.requiresRights)
            coordinator.actions.onConfirmReportConsent(confirmation.token, false, true)
            val export = withTimeout(20_000) { coordinator.events.first() } as SurveyEvent.SaveFile
            val descriptor = ParcelFileDescriptor.open(export.file, ParcelFileDescriptor.MODE_READ_ONLY)
            PdfRenderer(descriptor).use { renderer ->
                renderer.openPage(0).use { page ->
                    val image = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                    try {
                        page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        // The baseline logo uses the blue camera fixture.
                        val logo = image.getPixel(60, 48)
                        assertTrue("Logo predefinito assente dalla nuova relazione", Color.blue(logo) > 200 && Color.red(logo) < 40)
                    } finally {
                        image.recycle()
                    }
                }
            }
        } finally {
            scope.cancel()
        }
    }

    private suspend fun verifyGeodataAndPreferences(context: Context, previous: JSONObject): Parcel {
        val offline = OfflinePackages(context)
        val municipality = withTimeout(30_000) { offline.installed.first { rows -> rows.any { it.id == bizzarone } } }
            .single { it.id == bizzarone }
        val gps = withTimeout(30_000) { offline.gpsCatalogs.first { rows -> rows.any { it.region == "lombardia" } } }
            .single { it.region == "lombardia" }
        assertEquals(previous.getString("version"), municipality.version)
        assertEquals(previous.getString("gpsVersion"), gps.version)
        assertEquals(previous.getString("gpkgSha256"), municipality.gpkg.sha256())
        assertEquals(previous.getString("pmtilesSha256"), municipality.pmtiles.sha256())
        assertEquals(previous.getString("gpsSha256"), gps.database.sha256())
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)
        assertEquals("DARK", preferences.getString("tema", null))
        assertTrue(preferences.contains("basi_online") && !preferences.getBoolean("basi_online", true))
        assertTrue(preferences.getBoolean("vibrazione", false))
        assertEquals(0.65f, preferences.getFloat("opacita", 0f), 0.001f)
        assertEquals(0.55f, preferences.getFloat("opacita_ortofoto", 0f), 0.001f)
        val parcel = CadastreDatabase(municipality.gpkg, bizzarone.code, municipality.version).use { cadastre ->
            cadastre.search(ParcelQuery(bizzarone.code, "", 4, "1")).first { it.reference == parcelReference }
        }
        val favorites = JSONArray(preferences.getString("preferiti", "[]"))
        assertEquals(1, favorites.length())
        assertEquals(previous.getString("favoriteJson"), favorites.getJSONObject(0).toString())
        assertEquals(parcel.reference, favorites.getJSONObject(0).getString("reference"))
        return parcel
    }

    private suspend fun verifySurvey(context: Context, parcel: Parcel, previous: JSONObject) {
        val store = SurveyStore(context)
        val survey = withTimeout(30_000) {
            store.inspections.first { rows -> rows.any { it.id == previous.getString("inspectionId") } }
        }.single { it.id == previous.getString("inspectionId") }
        assertEquals("Sopralluogo di prova", survey.title)
        assertEquals("Archivio 0.3", survey.description)
        assertEquals("Nota del sopralluogo", survey.notes)
        assertEquals(operator, survey.operator)
        assertEquals(InspectionCategory(previous.getString("categoryId"), categoryName), survey.category)
        val entry = survey.entries.single()
        assertEquals(previous.getString("entryId"), entry.id)
        assertEquals("Mappale archiviato", entry.title)
        assertEquals("Nota del mappale", entry.notes)
        assertEquals(parcel.reference, entry.parcel.reference)
        assertEquals(parcel.key.version, entry.parcel.sourceVersion)
        assertEquals(parcel.geoJson().toString(), entry.parcel.geometryGeoJson)
        assertEquals(SurveyOrigin.MANUAL, entry.origin)
        val selection = SurveyFix(
            previous.getDouble("selectionLatitude"), previous.getDouble("selectionLongitude"),
            5.0, previous.getLong("selectionAt"), assessment = "BORDER", boundaryDistanceMetres = 2.5,
        )
        assertEquals(selection, entry.fix)
        assertNotEquals(parcel.coordinate.latitude, selection.latitude)
        assertNotEquals(parcel.coordinate.longitude, selection.longitude)
        assertEquals(entry.id, store.search(SurveyFilter(text = "Nota del mappale", inspectionId = survey.id)).single().id)
        val partial = store.entries.value.single { it.id == previous.getString("partialId") }
        assertEquals(SurveyOrigin.MANUAL, partial.origin)
        assertEquals(selection.copy(accuracyMetres = null), partial.fix)
        val manual = store.entries.value.single { it.id == previous.getString("manualId") }
        assertEquals(SurveyOrigin.MANUAL, manual.origin)
        assertNull(manual.fix)
        val photo = entry.photos.single()
        assertEquals(previous.getString("photoId"), photo.id)
        assertEquals(survey.id, photo.inspectionId)
        assertEquals("Nota della foto", photo.notes)
        assertEquals(entry.parcel, photo.parcel)
        assertEquals(entry.fix, photo.selectionFix)
        assertEquals(SurveyFix(previous.getDouble("shotLatitude"), previous.getDouble("shotLongitude"),
            null, previous.getLong("shotAt")), photo.shotFix)
        assertNotEquals(photo.selectionFix?.latitude, photo.shotFix?.latitude)
        assertNull(photo.operatorFix)
        assertEquals(photo.parcel, photo.currentParcel)
        assertTrue(photo.associationCorrections.isEmpty())
        assertEquals(previous.getString("originalSha256"), store.fileForOriginal(photo).sha256())
        assertEquals(previous.getString("stampedSha256"), store.fileForStamped(photo).sha256())
        val documents = checkNotNull(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS))
        val pdf = documents.resolve("sopralluogo-upgrade.pdf")
        assertEquals(previous.getString("reportSha256"), pdf.sha256())
        ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
            PdfRenderer(descriptor).use { renderer -> assertTrue(renderer.pageCount > 0) }
        }
        val docx = documents.resolve("sopralluogo-upgrade.docx")
        assertEquals(previous.getString("wordSha256"), docx.sha256())
        ZipFile(docx).use { assertTrue(it.getEntry("word/document.xml") != null) }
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
