package it.catastoitalia.app.release

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.ActiveInspectionSession
import it.catastoitalia.app.CatastoViewModel
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.SurveyCoordinator
import it.catastoitalia.app.SurveyEvent
import it.catastoitalia.app.acceptTermsForTest
import it.catastoitalia.app.ui.ReportOptions
import it.catastoitalia.app.ui.ReportFormat
import it.catastoitalia.app.ui.ReportSection
import it.catastoitalia.app.ui.ReportTarget
import it.catastoitalia.app.ui.SearchQuery
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsFix
import it.catastoitalia.packages.DownloadTarget
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.survey.SurveyEntry
import it.catastoitalia.survey.SurveyFilter
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyStore
import java.io.File
import java.util.zip.ZipFile
import org.maplibre.android.geometry.LatLng
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SurveyEvidenceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>().also { acceptTermsForTest() }

    @Test
    fun opensRealParcelInInspectionAndCapturesFieldWorkScreens() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("surveyEvidence") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val evidence = context.filesDir.resolve("evidence").apply { mkdirs() }
        val offline = OfflinePackages(context)
        val municipality = MunicipalityId("lombardia", "CO", "A898")
        val store = SurveyStore(context)
        val priorEntries = runBlocking { store.search(SurveyFilter()).map(SurveyEntry::id).toSet() }
        runBlocking(Dispatchers.IO) {
            val installed = withTimeoutOrNull(5_000) { offline.installed.first { rows -> rows.any { it.id == municipality } } }
            if (installed == null) {
                offline.refreshManifest()
                offline.download(DownloadTarget(municipality))
                withTimeout(180_000) { offline.installed.first { rows -> rows.any { it.id == municipality } } }
            }
        }

        compose.waitUntil(45_000) { existsTag("welcome-finish") || existsTag("tab-archive") }
        if (existsTag("welcome-finish")) compose.onNodeWithTag("welcome-finish").performClick()
        compose.onNodeWithTag("tab-settings").activate()
        waitForText("Profilo operatore")
        capture(evidence.resolve("beta-impostazioni.png"))
        compose.onNodeWithTag("tab-archive").performClick()
        compose.onNodeWithTag("archive-inspections").performClick()
        compose.onNodeWithTag("inspection-new").performClick()
        compose.onNodeWithTag("inspection-title").performTextInput("Sopralluogo Bizzarone")
        compose.onNodeWithTag("inspection-save").performClick()
        waitForText("Sopralluogo Bizzarone")
        compose.onNodeWithText("Sopralluogo Bizzarone").performClick()
        compose.onNodeWithTag("inspection-add-parcel").performClick()
        compose.onNodeWithTag("search").performClick()
        compose.runOnIdle {
            ViewModelProvider(compose.activity)[CatastoViewModel::class.java]
                .search(SearchQuery(municipality = "A898", sheet = "4", parcel = "1"))
        }
        waitForText("A898_000400.1")
        compose.onNodeWithText("A898_000400.1").performClick()
        compose.waitUntil(30_000) { existsTag("parcel-add-inspection") }
        compose.onNodeWithTag("parcel-add-inspection").performScrollTo().performClick()
        confirmReading()
        waitForText("Mappale presente nel sopralluogo.")
        val withoutGps = runBlocking { store.search(SurveyFilter()).single { it.id !in priorEntries } }
        assertNull(withoutGps.fix)

        compose.onNodeWithTag("parcel-photo").performScrollTo().performClick()
        waitForText("Conferma riferimento prima dello scatto")
        compose.onNodeWithTag("capture-confirm").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-conferma-foto.png"), dialog = true)
        compose.onNodeWithText("Annulla").performClick()

        compose.onNodeWithTag("parcel-report").performScrollTo().performClick()
        waitForText("Relazione PDF")
        compose.onNodeWithTag("report-share").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-opzioni-pdf.png"), dialog = true)
        compose.onNodeWithText("Annulla").performClick()

        // Feed the location pipeline a known operator position, distinct from the parcel point.
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_COARSE_LOCATION)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
        val operator = Coordinate(8.940729, 45.835593)
        val model = ViewModelProvider(compose.activity)[CatastoViewModel::class.java]
        compose.runOnIdle { model.setLocationEnabled(true) }
        compose.waitForIdle()
        compose.runOnIdle { model.onFix(GpsFix(operator, 7.0, SystemClock.elapsedRealtime())) }
        compose.onNodeWithTag("parcel-archive").performScrollTo().performClick()
        waitForText("Precisione stimata ± 7 m")
        capture(evidence.resolve("sopralluogo-verifica-gps.png"), dialog = true)
        compose.runOnIdle { model.onFix(GpsFix(operator, 7.0, SystemClock.elapsedRealtime())) }
        confirmReading()
        val withGps = runBlocking {
            withTimeout(20_000) { store.entries.first { entries -> entries.any { it.id !in priorEntries && it.id != withoutGps.id } } }
                .single { it.id !in priorEntries && it.id != withoutGps.id }
        }
        assertEquals(SurveyOrigin.MANUAL, withGps.origin)
        assertEquals(withoutGps.parcel.reference, withGps.parcel.reference)
        val reading = requireNotNull(withGps.fix)
        assertEquals(operator.longitude, reading.longitude, 1e-8)
        assertEquals(operator.latitude, reading.latitude, 1e-8)
        assertEquals(7.0, requireNotNull(reading.accuracyMetres), 1e-6)
        assertTrue(reading.timestampMillis > 0)
        assertNotEquals(withGps.parcel.longitude to withGps.parcel.latitude, reading.longitude to reading.latitude)
        assertNull(runBlocking { store.search(SurveyFilter()).single { it.id == withoutGps.id }.fix })
        compose.runOnIdle { model.setLocationEnabled(false) }

        compose.onNodeWithText("Apri archivio").activate()
        if (existsTag("archive-inspections")) compose.onNodeWithTag("archive-inspections").activate()
        if (!existsText("Mappali · 1")) {
            waitForText("Sopralluogo Bizzarone")
            compose.onNodeWithText("Sopralluogo Bizzarone").activate()
        }
        waitForText("Mappali · 1")
        compose.onNodeWithText("Mappali · 1").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-bizzarone.png"))
        compose.onNodeWithTag("inspection-zip-open").performScrollTo().activate()
        val maps = compose.onNodeWithTag("inspection-zip-include-maps")
        maps.performScrollTo()
        if (maps.fetchSemanticsNode().config[SemanticsProperties.ToggleableState] != ToggleableState.On) maps.activate()
        compose.onNodeWithTag("inspection-zip-prepare").activate()
        compose.waitUntil(30_000) { existsTag("report-consent-confirm") || existsTag("inspection-zip-share") }
        if (existsTag("report-consent-confirm")) {
            compose.onNodeWithTag("report-consent-responsibility").performScrollTo().activate()
            if (existsTag("report-consent-rights")) {
                compose.onNodeWithTag("report-consent-rights").performScrollTo().activate()
            }
            compose.onNodeWithTag("report-consent-confirm").activate()
        }
        waitForText("Archivio ZIP pronto")
        compose.onNodeWithText("Estratti cartografici PNG · 2 file").assertIsDisplayed()
        capture(evidence.resolve("sopralluogo-archivio-zip.png"), dialog = true)
        compose.onNodeWithText("Annulla").activate()
        runBlocking { exportEvidence(context, evidence, withGps.id, withoutGps.id) }
        verifyActiveInspection(context, evidence, model, store, withoutGps)
    }

    private fun verifyActiveInspection(
        context: Context, evidence: File, model: CatastoViewModel, store: SurveyStore, entry: SurveyEntry,
    ) {
        val inspection = entry.inspectionIds.single()
        val lat = requireNotNull(entry.parcel.latitude)
        val lon = requireNotNull(entry.parcel.longitude)
        val offset = SurveyFix(lat + 0.00006, lon, 9.0, System.currentTimeMillis())
        val exif = offset.copy(latitude = lat, longitude = lon - 0.00012, accuracyMetres = null)
        val ids = runBlocking {
            listOf(offset to exif, offset to null, null to null).map { (operator, shot) ->
                val capture = store.prepareCapture(entry.parcel, entry.origin, entry.fix, entry.id, inspection, operator)
                val original = store.fileForOriginal(capture)
                val stamped = store.fileForStamped(capture)
                val pixels = Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888)
                try {
                    pixels.eraseColor(Color.rgb(27, 91, 83))
                    original.outputStream().use { assertTrue(pixels.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
                } finally {
                    pixels.recycle()
                }
                original.copyTo(stamped)
                store.commitCapture(capture.id, original, stamped, shot, notes = "Foto di collaudo").id
            }
        }
        compose.onNodeWithTag("inspection-session-start").performScrollTo().activate()
        compose.onNodeWithTag("active-inspection-panel").assertIsDisplayed()
        compose.runOnIdle { model.setInspectionTracking(false) }
        compose.waitUntil(20_000) { model.map.value.inspectionPhotos.size == 2 }
        val markers = model.map.value.inspectionPhotos.associateBy { it.id }
        assertEquals(ids.take(2).toSet(), markers.keys)
        assertEquals(exif.longitude, requireNotNull(markers[ids[0]]).point.longitude, 1e-8)
        assertEquals(offset.latitude, requireNotNull(markers[ids[1]]).point.latitude, 1e-8)
        assertTrue(requireNotNull(markers[ids[1]]).estimated)
        compose.runOnIdle { model.closeParcel() }
        var markerCenters = emptyList<Pair<Int, Int>>()
        compose.waitUntil(20_000) {
            compose.runOnIdle {
                val mapView = compose.activity.window.decorView.findNativeMapView() ?: return@runOnIdle false
                mapView.getMapAsync { map ->
                    val points = listOf(exif, offset).map { map.projection.toScreenLocation(LatLng(it.latitude, it.longitude)) }
                    val bounds = RectF(points.minOf { it.x } - 28, points.minOf { it.y } - 28,
                        points.maxOf { it.x } + 28, points.maxOf { it.y } + 28)
                    val idsInMap = map.queryRenderedFeatures(bounds, "inspection-photo-points")
                        .flatMap { it.getStringProperty("photos").split(',') }.toSet()
                    if (ids.take(2).all(idsInMap::contains)) {
                        val origin = IntArray(2).also(mapView::getLocationInWindow)
                        markerCenters = points.map { (it.x.toInt() + origin[0]) to (it.y.toInt() + origin[1]) }
                    }
                }
                markerCenters.size == 2
            }
        }
        compose.waitUntil(12_000) { !existsText("Mappale salvato nell’archivio.") }
        val screenshot = evidence.resolve("sopralluogo-attivo.png")
        capture(screenshot)
        val pixels = requireNotNull(BitmapFactory.decodeFile(screenshot.path))
        try {
            val radius = (5f * context.resources.displayMetrics.density).toInt()
            for ((x, y) in markerCenters) {
                var white = 0
                var purple = 0
                for (column in x - radius..x + radius) for (row in y - radius..y + radius) {
                    val color = pixels.getPixel(column, row)
                    if (Color.red(color) > 240 && Color.green(color) > 240 && Color.blue(color) > 240) white++
                    if (Color.green(color) in 55..75 && Color.blue(color) in 125..155) purple++
                }
                assertTrue("Numero assente nel disco fotografico ($x, $y): $white pixel chiari, $purple viola", white > 6 && purple > 30)
            }
        } finally {
            pixels.recycle()
        }
        compose.onNodeWithTag("active-inspection-options").activate()
        compose.onNodeWithTag("active-inspection-pause").activate()
        compose.onNodeWithTag("active-inspection-resume").assertIsDisplayed()
        assertEquals(inspection, ActiveInspectionSession(context).current?.id)
        assertEquals(false, ActiveInspectionSession(context).current?.running)
        compose.onNodeWithTag("active-inspection-resume").activate()
        compose.waitUntil(15_000) { ActiveInspectionSession(context).current?.running == true }
        compose.runOnIdle { model.endActiveInspection() }
        assertNull(ActiveInspectionSession(context).current)
    }

    private fun confirmReading() {
        compose.waitUntil(15_000) { existsTag("capture-confirm") }
        if (existsTag("capture-acknowledge")) {
            compose.onNodeWithTag("capture-acknowledge").performScrollTo().activate()
        }
        compose.onNodeWithTag("capture-confirm").activate()
    }

    private fun SemanticsNodeInteraction.activate() {
        performSemanticsAction(SemanticsActions.OnClick) { action -> assertTrue(action()) }
    }

    private suspend fun exportEvidence(context: Context, evidence: File, fixId: String, manualId: String) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val coordinator = SurveyCoordinator(
                context, scope, snapshot = { _, _ -> null }, currentCandidates = { emptyList() },
                nearbyBoundaries = { emptyList() }, needsConfirmation = { false }, message = {},
            )
            val exports = listOf(
                Triple("relazione-rilievo-gps.pdf", fixId, ReportFormat.PDF),
                Triple("relazione-rilievo-manuale.pdf", manualId, ReportFormat.PDF),
                Triple("relazione-rilievo-gps.docx", fixId, ReportFormat.DOCX),
            )
            for ((name, id, format) in exports) {
                coordinator.actions.onCreateReport(ReportTarget.SavedParcel(id), ReportOptions(
                    title = "Rilievo ${if (id == fixId) "con GPS di prova" else "manuale"}",
                    sections = if (format == ReportFormat.DOCX) {
                        setOf(ReportSection.COORDINATES, ReportSection.GPS, ReportSection.CARTOGRAPHY, ReportSection.MEASUREMENTS)
                    } else setOf(ReportSection.COORDINATES, ReportSection.GPS),
                    share = false, format = format,
                ))
                val consent = withTimeout(20_000) { coordinator.state.first { it.reportConsent != null }.reportConsent }!!
                coordinator.actions.onConfirmReportConsent(consent.token, true, true)
                val event = withTimeout(20_000) { coordinator.events.first() } as SurveyEvent.SaveFile
                val exported = event.file.copyTo(evidence.resolve(name), overwrite = true)
                if (format == ReportFormat.DOCX) {
                    ZipFile(exported).use { docx ->
                        val document = docx.getInputStream(requireNotNull(docx.getEntry("word/document.xml")))
                            .bufferedReader().use { it.readText() }
                        assertTrue("Dati catastali modificabili assenti", "<w:tbl>" in document && "A898" in document)
                        assertTrue("Attribuzione assente", "Agenzia delle Entrate" in document)
                    }
                }
            }
        } finally {
            scope.cancel()
        }
    }

    private fun capture(file: File, dialog: Boolean = false) {
        compose.waitForIdle()
        val activity = compose.activity
        val screenshot = runBlocking {
            withTimeout(15_000) {
                suspendCancellableCoroutine<Bitmap> { continuation ->
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        val window = if (dialog) dialogWindow() else activity.window
                        val decor = window.decorView
                        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
                        PixelCopy.request(window, bitmap, { result ->
                            if (result == PixelCopy.SUCCESS && continuation.isActive) {
                                continuation.resume(bitmap)
                            } else {
                                bitmap.recycle()
                                if (continuation.isActive) {
                                    continuation.resumeWithException(AssertionError("Cattura della finestra non riuscita: $result"))
                                }
                            }
                        }, Handler(Looper.getMainLooper()))
                    }
                }
            }
        }
        try {
            file.outputStream().use { assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            screenshot.recycle()
        }
    }

    private fun dialogWindow(): Window {
        check(Build.VERSION.SDK_INT >= 29) { "La cattura della finestra di dialogo richiede API 29" }
        return checkNotNull(WindowInspector.getGlobalWindowViews().asReversed().firstNotNullOfOrNull { it.findDialogWindow() })
    }

    private fun View.findDialogWindow(): Window? {
        if (this is DialogWindowProvider) return window
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).findDialogWindow()?.let { return it }
        }
        return null
    }

    private fun waitForText(text: String) = compose.waitUntil(35_000) { existsText(text) }

    private fun existsTag(tag: String) = runCatching { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
        .getOrDefault(false)

    private fun existsText(text: String) = runCatching { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        .getOrDefault(false)
}
