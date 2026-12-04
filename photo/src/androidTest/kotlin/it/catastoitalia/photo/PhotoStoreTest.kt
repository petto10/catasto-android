package it.catastoitalia.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoStoreTest {
    @Test
    fun retainsOriginalBytesAndWritesAnOrientedJpegWithStamp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.filesDir, "survey/photos/test-${UUID.randomUUID()}").apply { mkdirs() }
        val original = File(directory, "original.jpg")
        val stamped = File(directory, "stamped.jpg")
        try {
            val simulatedCameraImage = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            Canvas(simulatedCameraImage).drawColor(Color.WHITE)
            Canvas(simulatedCameraImage).drawRect(0f, 0f, 320f, 240f, Paint().apply { color = Color.RED })
            original.outputStream().use { assertTrue(simulatedCameraImage.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
            simulatedCameraImage.recycle()
            ExifInterface(original).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:04 11:35:12")
                setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, "+01:00")
                setLatLong(45.835586, 8.940744)
                setAttribute(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, "7/2")
                saveAttributes()
            }
            val capturedAt = Instant.parse("2026-12-04T10:35:12Z").toEpochMilli()
            val originalBytes = original.readBytes()
            val store = SurveyPhotoStore(context)
            val cameraUri = store.cameraUri(original)
            assertEquals("content", cameraUri.scheme)
            assertEquals("${context.packageName}.photo-files", cameraUri.authority)
            val result = store.completeCapture(
                original, stamped,
                PhotoStamp(
                    "Bizzarone", "CO", null, "4", "1", 8.940744, 45.835586, 4.2,
                    captureStartedAtMillis = capturedAt - 6_000, captureCompletedAtMillis = capturedAt + 3_000,
                ),
            )

            assertArrayEquals(originalBytes, original.readBytes())
            assertEquals(stamped, result.stamped)
            assertEquals(capturedAt, result.capturedAtMillis)
            assertEquals(45.835586, checkNotNull(result.shotLatitude), 0.000001)
            assertEquals(8.940744, checkNotNull(result.shotLongitude), 0.000001)
            assertEquals(3.5, checkNotNull(result.shotAccuracyMetres), 0.000001)
            val rendered = checkNotNull(BitmapFactory.decodeFile(stamped.path))
            assertEquals(480, rendered.width)
            assertEquals(640, rendered.height)
            val rotatedPatch = rendered.getPixel(440, 40)
            assertTrue(Color.red(rotatedPatch) > 200 && Color.green(rotatedPatch) < 70)
            assertNotEquals(Color.WHITE, rendered.getPixel(18, 620))
            rendered.recycle()
        } finally {
            directory.deleteRecursively()
        }
    }
}
