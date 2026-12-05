package it.catastoitalia.app.release

import android.view.View
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import it.catastoitalia.app.MainActivity
import it.catastoitalia.cadastre.Coordinate
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

internal suspend fun verifyMapNavigationStress(
    scenario: ActivityScenario<MainActivity>,
    compose: ComposeTestRule,
    bizzarone: Coordinate,
    milano: Coordinate,
) {
    val tabs = listOf("tab-offline", "tab-archive", "tab-favorites", "tab-settings")
    var view: MapView? = null
    var map: MapLibreMap? = null
    var style: Style? = null
    scenario.onActivity { activity ->
        val mapView = requireNotNull(activity.window.decorView.findNativeMapView())
        view = mapView
        mapView.getMapAsync { native ->
            map = native
            style = native.style
        }
    }
    val retainedView = requireNotNull(view)
    val retainedMap = requireNotNull(map)
    val retainedStyle = requireNotNull(style)

    suspend fun moveAndCheck(point: Coordinate, zoom: Double, municipality: String?) {
        scenario.onActivity {
            retainedMap.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), zoom))
        }
        var matches = false
        withTimeout(15_000) {
            while (!matches) {
                scenario.onActivity {
                    assertSame("Lo spostamento ha sostituito lo stile", retainedStyle, retainedMap.style)
                    val sources = retainedStyle.sources.filter { it.id.startsWith("cat-") }.map { it.id }
                    matches = if (municipality == null) sources.isEmpty()
                    else sources.size == 1 && municipality in sources.single()
                }
                if (!matches) delay(100)
            }
        }
    }

    repeat(4) { round ->
        moveAndCheck(bizzarone, 16.0 + round / 2.0, "A898")
        for (tab in tabs) {
            compose.onNodeWithTag(tab).performClick().assertIsSelected()
            scenario.onActivity { activity ->
                assertSame(retainedView, activity.window.decorView.findNativeMapView())
                assertTrue("La mappa nascosta riceve ancora input di tocco", retainedView.visibility == View.INVISIBLE)
            }
            compose.onNodeWithTag("tab-map").performClick().assertIsSelected()
            scenario.onActivity { activity ->
                assertSame(retainedView, activity.window.decorView.findNativeMapView())
                assertTrue("La mappa non è tornata visibile", retainedView.visibility == View.VISIBLE)
            }
        }
        moveAndCheck(milano, 8.0, null)
        moveAndCheck(milano, 17.0 + round / 2.0, "F205")
    }
}
