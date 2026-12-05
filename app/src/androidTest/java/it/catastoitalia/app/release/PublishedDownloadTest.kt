package it.catastoitalia.app.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.acceptTermsForTest
import it.catastoitalia.cadastre.CadastreDatabase
import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsCatalog
import it.catastoitalia.cadastre.ParcelQuery
import it.catastoitalia.map.MapPoint
import it.catastoitalia.map.downloadOfflineRoad
import it.catastoitalia.map.roadDownloadArea
import it.catastoitalia.packages.DownloadTarget
import it.catastoitalia.packages.MunicipalityId
import it.catastoitalia.packages.OfflinePackages
import java.io.DataInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap

@RunWith(AndroidJUnit4::class)
class PublishedDownloadTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val checks = listOf(
        PublishedParcel("CO", "A898", 4, "1", "A898_000400.1", Coordinate(8.940744843221141, 45.835586)),
        PublishedParcel("MI", "F205", 390, "H", "F205_039000.H", Coordinate(9.191, 45.4641)),
    )

    @Test
    fun previouslyInstalledRealPackagesRenderLocally() = runBlocking(Dispatchers.IO) {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("localRendering") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val roadCoverage = arguments.getString("roadCoverage")
        verifyNativeRendering(context, checks, roadCoverage)
    }

    @Test
    fun publishedPackagesInstallAndOpenThroughTheApp() = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveRelease") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val offline = OfflinePackages(context)
        val lombardy = offline.refreshManifest().regions.single { it.key == "lombardia" }
        val gpsEntry = requireNotNull(lombardy.gpsCatalog)
        val gpsTarget = DownloadTarget("lombardia", gpsCatalog = true)
        offline.downloadGpsCatalog("lombardia")
        val gps = awaitInstall(offline, gpsTarget, offline.gpsCatalogs) { it.region == "lombardia" }
        assertEquals(gpsEntry.version, gps.version)
        assertEquals(gpsEntry.downloadBytes, gps.database.length())

        for (check in checks) {
            val id = MunicipalityId(lombardy.key, check.area, check.code)
            val municipality = lombardy.areas.single { it.code == check.area }.municipalities.single { it.id == id }
            val target = DownloadTarget(id)
            offline.download(target)
            val installed = awaitInstall(offline, target, offline.installed) { it.id == id }
            assertEquals(municipality.packageVersion, installed.version)
            assertEquals(municipality.geopackageBytes, installed.gpkg.length())
            assertEquals(municipality.pmtilesBytes, installed.pmtiles.length())
            val signature = ByteArray(8)
            DataInputStream(installed.pmtiles.inputStream()).use { it.readFully(signature) }
            assertArrayEquals(byteArrayOf(80, 77, 84, 105, 108, 101, 115, 3), signature)

            GpsCatalog(gps.database).use { catalog ->
                assertTrue(catalog.candidates(check.coordinate, 10.0).any { it.cadastralCode == check.code && it.contains })
            }
            CadastreDatabase(installed.gpkg, check.code, installed.version).use { cadastre ->
                val results = cadastre.search(ParcelQuery(check.code, "", check.sheet, check.number))
                assertTrue(results.any { it.reference == check.reference })
                assertTrue(cadastre.candidates(check.coordinate, 10.0).any { it.parcel.reference == check.reference && it.contains })
            }
        }

        val testRoad = InstrumentationRegistry.getArguments().getString("testRoad") == "true"
        if (testRoad) {
            val milano = checks.last().coordinate
            val roadFile = context.filesDir.resolve("strade.pmtiles")
            downloadOfflineRoad(roadDownloadArea(MapPoint(milano.longitude, milano.latitude)), roadFile)
            assertTrue("Archivio stradale vuoto", roadFile.length() > 127)
        }
        verifyNativeRendering(context, checks, "F205".takeIf { testRoad }, checkNavigation = true)

        val bizzarone = MunicipalityId(lombardy.key, "CO", "A898")
        offline.remove(bizzarone)
        assertTrue(offline.installed.value.none { it.id == bizzarone })
        assertTrue(offline.installed.value.any { it.id.code == "F205" })
    }

    private suspend fun verifyNativeRendering(
        context: Context,
        checks: List<PublishedParcel>,
        roadCoverage: String?,
        checkNavigation: Boolean = false,
    ) {
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)
        val initialSettings = preferences.all
        preferences.edit().putBoolean("benvenuto", true).putBoolean("basi_online", false)
            .putString("base", if (roadCoverage != null) "ROAD" else "CADASTRE").putBoolean("particelle", true).commit()
        try {
            acceptTermsForTest()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                for (check in checks) {
                    var map: MapLibreMap? = null
                    var requestedMap = false
                    var moved = false
                    var lastStatus = "vista cartografica assente"
                    val requireRoad = roadCoverage == check.code
                    try {
                        withTimeout(60_000) {
                            var matchingChecks = 0
                            while (matchingChecks < 2) {
                                // The Compose rule advances recompositions when synchronized. Polling only
                                // the native view can leave the installed package state waiting for a frame.
                                compose.waitForIdle()
                                var featuresVisible = false
                                scenario.onActivity { activity ->
                                    val view = activity.window.decorView.findNativeMapView() ?: return@onActivity
                                    lastStatus = "vista ${view.width}×${view.height}, attesa mappa nativa"
                                    if (!requestedMap) {
                                        requestedMap = true
                                        view.getMapAsync { map = it }
                                    }
                                    val nativeMap = map ?: return@onActivity
                                    lastStatus = "mappa nativa pronta, attesa stile"
                                    val style = nativeMap.style ?: return@onActivity
                                    if (!moved && view.width > 0 && view.height > 0) {
                                        val point = check.coordinate
                                        moved = true
                                        nativeMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), 17.0))
                                        return@onActivity
                                    }
                                    val viewBounds = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
                                    val parcelLayers = style.layers
                                        .filter { it.id.endsWith("-parcels") && check.code in it.id }
                                        .map { it.id }
                                        .toTypedArray()
                                    val parcelFeatures = if (parcelLayers.isEmpty()) 0 else
                                        nativeMap.queryRenderedFeatures(viewBounds, *parcelLayers).size
                                    val roadRendered = !requireRoad ||
                                        nativeMap.queryRenderedFeatures(viewBounds, "road-street").isNotEmpty()
                                    val sources = style.sources.filter { it.id.startsWith("cat-") }.map { it.id }
                                    lastStatus = "zoom ${nativeMap.cameraPosition.zoom}, sorgenti $sources, " +
                                        "livelli particelle ${parcelLayers.size}, geometrie renderizzate $parcelFeatures, strade $roadRendered"
                                    featuresVisible = parcelFeatures > 0 && roadRendered
                                }
                                matchingChecks = if (featuresVisible) matchingChecks + 1 else 0
                                if (matchingChecks < 2) delay(250)
                            }
                        }
                    } catch (error: TimeoutCancellationException) {
                        throw AssertionError("Rendering PMTiles ${check.code} non verificato dopo 60 s. $lastStatus", error)
                    }
                    val bitmap = captureMapWindow(scenario)
                    val directory = context.filesDir.resolve("evidence").apply { mkdirs() }
                    directory.resolve("${check.code}-mappa.png").outputStream().use { output ->
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    }
                    bitmap.recycle()
                }
                if (checkNavigation) {
                    verifyMapNavigationStress(scenario, compose, checks.first().coordinate, checks.last().coordinate)
                }
            }
        } finally {
            val edit = preferences.edit()
            for (key in listOf("benvenuto", "basi_online", "base", "particelle")) {
                when (val value = initialSettings[key]) {
                    is Boolean -> edit.putBoolean(key, value)
                    is String -> edit.putString(key, value)
                    else -> edit.remove(key)
                }
            }
            edit.commit()
        }
    }

    private suspend fun <T> awaitInstall(
        offline: OfflinePackages,
        target: DownloadTarget,
        installed: StateFlow<List<T>>,
        matches: (T) -> Boolean,
    ): T = withTimeout(300_000) {
        combine(installed, offline.jobs) { items, jobs ->
            val job = jobs.firstOrNull { it.target == target }
            check(job?.state != WorkInfo.State.FAILED && job?.state != WorkInfo.State.CANCELLED) {
                "Installazione $target fallita: ${job?.message}"
            }
            items.firstOrNull(matches)
        }.first { it != null }!!
    }

    private data class PublishedParcel(
        val area: String,
        val code: String,
        val sheet: Int,
        val number: String,
        val reference: String,
        val coordinate: Coordinate,
    )
}
