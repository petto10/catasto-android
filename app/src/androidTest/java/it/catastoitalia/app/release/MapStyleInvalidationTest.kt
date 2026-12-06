package it.catastoitalia.app.release

import android.content.Context
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.acceptTermsForTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

@RunWith(AndroidJUnit4::class)
class MapStyleInvalidationTest {
    @Test
    fun replacingStyleInvalidatesPreviousStyle() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("staleStyleBaseline") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        acceptTermsForTest()
        val preferences = context.getSharedPreferences("catasto", Context.MODE_PRIVATE)
        preferences.edit().putBoolean("benvenuto", true).putBoolean("basi_online", false)
            .putString("base", "CADASTRE").commit()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var map: MapLibreMap? = null
            var invalidationObserved = false
            withTimeout(60_000) {
                while (!invalidationObserved) {
                    scenario.onActivity { activity ->
                        val view = activity.window.decorView.findNativeMapView() ?: return@onActivity
                        if (map == null) view.getMapAsync { map = it }
                        val currentMap = map ?: return@onActivity
                        val oldStyle = currentMap.style ?: return@onActivity
                        assertNotNull(oldStyle.getSource("selected-parcel"))
                        currentMap.setStyle(Style.Builder().fromJson("""{"version":8,"sources":{},"layers":[]}"""))
                        val error = runCatching { oldStyle.getSource("selected-parcel") }.exceptionOrNull()
                        assertTrue(error.toString(), error is IllegalStateException)
                        Log.i("CatastoStyleProbe", "MapLibre rejected a reference to the invalidated style", error)
                        invalidationObserved = true
                    }
                    if (!invalidationObserved) delay(100)
                }
            }
        }
        Unit
    }
}
