package it.catastoitalia.app.release

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.acceptTermsForTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.RasterLayer

@RunWith(AndroidJUnit4::class)
class AgeaRenderingTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun rendersLiveAgeaImageryAtBizzarone() = runBlocking(Dispatchers.IO) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("testAgea") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        acceptTermsForTest()
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)
        val before = preferences.all
        val parcelLayers = listOf("particelle", "fogli", "etichette")
        val edit = preferences.edit().putBoolean("benvenuto", true).putBoolean("basi_online", true)
            .putString("base", "SATELLITE").putFloat("opacita_ortofoto", 1f)
        parcelLayers.forEach { edit.putBoolean(it, false) }
        assertTrue(edit.commit())
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val rendered = awaitImage(scenario)
                try {
                    val evidence = context.filesDir.resolve("evidence").apply { mkdirs() }
                    evidence.resolve("A898-ortofoto-agea.png").outputStream().use { output ->
                        assertTrue(rendered.bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                    }
                } finally {
                    rendered.bitmap.recycle()
                }
                verifyOpacityChange(scenario, rendered.base)
            }
        } finally {
            val restore = preferences.edit()
            for (key in parcelLayers + listOf("benvenuto", "basi_online", "base", "opacita_ortofoto")) {
                when (val value = before[key]) {
                    is Boolean -> restore.putBoolean(key, value)
                    is String -> restore.putString(key, value)
                    is Float -> restore.putFloat(key, value)
                    else -> restore.remove(key)
                }
            }
            restore.commit()
        }
    }

    private suspend fun awaitImage(scenario: ActivityScenario<MainActivity>): VisibleRaster = withTimeoutOrNull(60_000) {
        var map: MapLibreMap? = null
        var moved = false
        var requestedMap = false
        var image: VisibleRaster? = null
        while (image == null) {
            var capture: CaptureArea? = null
            scenario.onActivity { activity ->
                val view = activity.window.decorView.findNativeMapView() ?: return@onActivity
                if (!requestedMap) {
                    requestedMap = true
                    view.getMapAsync { map = it }
                }
                val liveMap = map ?: return@onActivity
                val style = liveMap.style ?: return@onActivity
                if (style.getLayer("agea-ortofoto") == null || style.getSource("roads") != null ||
                    view.width == 0 || view.height == 0
                ) return@onActivity
                if (!moved) {
                    liveMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(45.835586, 8.940744843221141), 17.5))
                    moved = true
                } else {
                    val location = IntArray(2).also(view::getLocationInWindow)
                    val area = Rect(
                        location[0] + view.width * 2 / 5,
                        location[1] + view.height * 2 / 5,
                        location[0] + view.width * 3 / 5,
                        location[1] + view.height * 3 / 5,
                    )
                    capture = CaptureArea(area, RenderedStyle(liveMap, style))
                }
            }
            capture?.let { sample ->
                val frame = captureMapWindow(scenario)
                if (frame.hasVisibleImagery(sample.centralArea)) {
                    image = VisibleRaster(frame, sample.base)
                } else {
                    frame.recycle()
                }
            }
            if (image == null) delay(650)
        }
        image
    } ?: throw AssertionError("Il raster AGEA non è diventato visibile a Bizzarone entro 60 secondi.")

    private suspend fun verifyOpacityChange(scenario: ActivityScenario<MainActivity>, base: RenderedStyle) {
        compose.onNodeWithTag("layers").performClick()
        compose.onNodeWithTag("ortho-opacity").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { set ->
            assertTrue(set(0.35f))
        }
        var nativeOpacity: Float? = null
        var storedOpacity: Float? = null
        val applied = withTimeoutOrNull(10_000) {
            while (nativeOpacity?.let { abs(it - 0.35f) < 0.005f } != true) {
                // Idle the Compose test clock before reading the native layer updated by AndroidView.
                compose.waitForIdle()
                scenario.onActivity { activity ->
                    assertSame("L’opacità non deve ricaricare lo stile", base.style, base.map.style)
                    nativeOpacity = base.style.getLayerAs<RasterLayer>("agea-ortofoto")?.rasterOpacity?.value
                    storedOpacity = activity.getSharedPreferences("catasto", Context.MODE_PRIVATE)
                        .getFloat("opacita_ortofoto", 1f)
                }
                if (nativeOpacity?.let { abs(it - 0.35f) < 0.005f } != true) delay(100)
            }
            true
        } ?: false
        assertTrue("Opacità AGEA attesa 0,35, layer=$nativeOpacity, preferenza=$storedOpacity", applied)
    }

    // The test hides cadastral overlays. Sampling the central map area rejects
    // a uniform background even when MapLibre has already created the raster layer.
    private fun Bitmap.hasVisibleImagery(area: Rect): Boolean {
        if (!Rect(0, 0, width, height).contains(area)) return false
        val colors = List(4) { mutableSetOf<Int>() }
        for (y in area.top until area.bottom step 6) {
            for (x in area.left until area.right step 6) {
                val pixel = getPixel(x, y)
                val red = Color.red(pixel) / 8
                val green = Color.green(pixel) / 8
                val blue = Color.blue(pixel) / 8
                val column = if (x < area.centerX()) 0 else 1
                val row = if (y < area.centerY()) 0 else 2
                colors[column + row].add(red * 1024 + green * 32 + blue)
            }
        }
        return colors.all { it.size >= 11 }
    }

    private data class RenderedStyle(val map: MapLibreMap, val style: Style)
    private data class CaptureArea(val centralArea: Rect, val base: RenderedStyle)
    private data class VisibleRaster(val bitmap: Bitmap, val base: RenderedStyle)
}
