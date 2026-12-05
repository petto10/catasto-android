package it.catastoitalia.app.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import it.catastoitalia.app.MainActivity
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
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

@RunWith(AndroidJUnit4::class)
class PublishedDownloadTest {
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
        verifyNativeRendering(context, checks, "F205".takeIf { testRoad })

        val bizzarone = MunicipalityId(lombardy.key, "CO", "A898")
        offline.remove(bizzarone)
        assertTrue(offline.installed.value.none { it.id == bizzarone })
        assertTrue(offline.installed.value.any { it.id.code == "F205" })
    }

    private suspend fun verifyNativeRendering(context: Context, checks: List<PublishedParcel>, roadCoverage: String?) {
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)
        val initialSettings = preferences.all
        preferences.edit().putBoolean("benvenuto", true).putBoolean("basi_online", false)
            .putString("base", if (roadCoverage != null) "ROAD" else "CADASTRE").putBoolean("particelle", true).commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                for (check in checks) {
                    var map: MapLibreMap? = null
                    var mapView: MapView? = null
                    var moved = false
                    var frameDrawn = false
                    val frameListener = MapView.OnDidFinishRenderingFrameListener { complete, _, _ ->
                        if (moved && complete) frameDrawn = true
                    }
                    val requireRoad = roadCoverage == check.code
                    try {
                        withTimeout(120_000) {
                            var matchingChecks = 0
                            while (matchingChecks < 2) {
                                var featuresVisible = false
                                scenario.onActivity { activity ->
                                    val view = activity.window.decorView.findMapView() ?: return@onActivity
                                    if (mapView == null) {
                                        mapView = view
                                        view.addOnDidFinishRenderingFrameListener(frameListener)
                                        view.getMapAsync { map = it }
                                    }
                                    val nativeMap = map ?: return@onActivity
                                    if (!moved && view.width > 0 && view.height > 0) {
                                        val point = check.coordinate
                                        moved = true
                                        nativeMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), 17.0))
                                    }
                                    val style = nativeMap.style ?: return@onActivity
                                    val viewBounds = RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
                                    val parcelLayers = style.layers
                                        .filter { it.id.endsWith("-parcels") && check.code in it.id }
                                        .map { it.id }
                                        .toTypedArray()
                                    featuresVisible = frameDrawn && parcelLayers.isNotEmpty() &&
                                        nativeMap.queryRenderedFeatures(viewBounds, *parcelLayers).isNotEmpty() &&
                                        (!requireRoad || nativeMap.queryRenderedFeatures(viewBounds, "road-street").isNotEmpty())
                                }
                                matchingChecks = if (featuresVisible) matchingChecks + 1 else 0
                                if (matchingChecks < 2) delay(250)
                            }
                        }
                    } finally {
                        scenario.onActivity { mapView?.removeOnDidFinishRenderingFrameListener(frameListener) }
                    }
                    val bitmap = captureWindow(scenario)
                    val directory = context.filesDir.resolve("evidence").apply { mkdirs() }
                    directory.resolve("${check.code}-mappa.png").outputStream().use { output ->
                        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    }
                    bitmap.recycle()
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

    private suspend fun captureWindow(scenario: ActivityScenario<MainActivity>): Bitmap = withTimeout(10_000) {
        suspendCancellableCoroutine { continuation ->
            scenario.onActivity { activity ->
                val window = activity.window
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

    private fun View.findMapView(): MapView? {
        if (this is MapView) return this
        if (this is ViewGroup) {
            for (index in 0 until childCount) getChildAt(index).findMapView()?.let { return it }
        }
        return null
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
