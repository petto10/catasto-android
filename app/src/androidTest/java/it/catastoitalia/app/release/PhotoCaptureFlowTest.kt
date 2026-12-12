package it.catastoitalia.app.release

import android.graphics.Bitmap
import android.graphics.Color
import android.media.ExifInterface
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.SurveyCoordinator
import it.catastoitalia.app.SurveyEvent
import it.catastoitalia.app.ui.CaptureConfirmation
import it.catastoitalia.app.ui.CaptureStart
import it.catastoitalia.app.ui.GpsSignal
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.RecordedFix
import it.catastoitalia.app.ui.SurveyGpsMatch
import it.catastoitalia.app.ui.SurveyGpsObservation
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoCaptureFlowTest {
    @Test
    fun keepsArchivedPreCameraAndExifFixesIndependentAndRejectsStaleReadings() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SurveyStore(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val messages = Channel<String>(Channel.UNLIMITED)
        val historical = SurveyFix(45.8, 8.9, 3.0, 1000, "RELIABLE")
        val entry = store.saveEntry(parcel(), SurveyOrigin.MANUAL, historical)
        val coordinator = SurveyCoordinator(
            context, scope, snapshot = { _, _ -> null }, currentCandidates = { emptyList() },
            nearbyBoundaries = { emptyList() }, needsConfirmation = { false },
            message = { messages.trySend(it) },
        )
        try {
            coordinator.actions.onPrepareCapture(CaptureStart(savedParcelId = entry.id))
            val prompt = withTimeout(10_000) { coordinator.state.first { it.capturePrompt != null }.capturePrompt }!!
            val candidate = prompt.references.single()
            val recorded = RecordedFix(45.811, 8.911, 5.0, System.currentTimeMillis())
            fun observation(elapsed: Long) = SurveyGpsObservation(
                recorded, elapsed, GpsSignal.GOOD,
                mapOf(candidate.reference.parcel.id to SurveyGpsMatch(PositionCertainty.RELIABLE, 25.0)),
            )
            val confirmation = CaptureConfirmation(prompt.token, candidate.id)
            coordinator.actions.onConfirmCapture(confirmation.copy(observation = observation(SystemClock.elapsedRealtime() - 60_000)))
            assertTrue(withTimeout(10_000) { messages.receive() }.contains("scaduta"))
            assertNull(store.pendingCapture())

            coordinator.actions.onConfirmCapture(confirmation.copy(observation = observation(SystemClock.elapsedRealtime())))
            val event = withTimeout(10_000) { coordinator.events.first() } as SurveyEvent.OpenCamera
            val pending = requireNotNull(store.pendingCapture())
            assertEquals(entry.id, pending.entryId)
            assertEquals(historical, pending.selectionFix)
            assertEquals(SurveyFix(45.811, 8.911, 5.0, recorded.observedAtMillis, "RELIABLE", 25.0), pending.operatorFix)
            val picture = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
            try {
                picture.eraseColor(Color.BLUE)
                requireNotNull(context.contentResolver.openOutputStream(event.uri)).use {
                    assertTrue(picture.compress(Bitmap.CompressFormat.JPEG, 90, it))
                }
            } finally {
                picture.recycle()
            }
            val original = store.fileForOriginal(pending)
            ExifInterface(original.absolutePath).apply {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "45/1,30/1,0/1")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "8/1,30/1,0/1")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
                saveAttributes()
            }
            val bytes = original.readBytes()
            coordinator.receivePhoto(saved = true)
            val archived = withTimeout(15_000) {
                store.entries.first { entries -> entries.any { it.id == entry.id && it.photos.isNotEmpty() } }
                    .single { it.id == entry.id }
            }
            val photo = archived.photos.single()
            assertEquals(historical, archived.fix)
            assertEquals(historical, photo.selectionFix)
            assertEquals(pending.operatorFix, photo.operatorFix)
            val shot = requireNotNull(photo.shotFix)
            assertEquals(45.5, shot.latitude, 0.000001)
            assertEquals(8.5, shot.longitude, 0.000001)
            assertArrayEquals(bytes, store.fileForOriginal(photo).readBytes())
            assertTrue(store.fileForStamped(photo).length() > 0L)
        } finally {
            scope.cancel()
            store.pendingCapture()?.takeIf { it.entryId == entry.id }?.let { store.cancelCapture(it.id) }
            store.deleteEntry(entry.id)
            messages.close()
        }
    }

    private fun parcel() = SurveyParcel(
        cadastralCode = "A898", municipality = "Bizzarone", provinceCode = "CO", section = "",
        sheet = 4, parcel = "1", annex = "", development = "", reference = "A898_000400.1",
        sourceVersion = "prova-foto", sourceFid = 1, latitude = 45.801, longitude = 8.901, geometryGeoJson = null,
    )
}
