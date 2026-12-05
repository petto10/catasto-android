package it.catastoitalia.app.release

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import it.catastoitalia.app.MainActivity
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.maplibre.android.maps.MapView

internal suspend fun captureMapWindow(scenario: ActivityScenario<MainActivity>): Bitmap = withTimeout(10_000) {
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

internal fun View.findNativeMapView(): MapView? {
    if (this is MapView) return this
    if (this is ViewGroup) {
        for (index in 0 until childCount) getChildAt(index).findNativeMapView()?.let { return it }
    }
    return null
}
