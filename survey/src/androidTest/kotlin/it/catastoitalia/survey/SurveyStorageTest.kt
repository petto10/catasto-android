package it.catastoitalia.survey

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SurveyStorageTest {
    @Test
    fun reopensLockedReferenceAndCommitsOriginalAndStampedExactlyOnce() = withArchive { store, reopen ->
        val parcel = sampleParcel()
        val selection = SurveyFix(45.84, 8.94, 3.2, 300, "RELIABLE")
        val actual = SurveyFix(45.841, 8.943, null, 650)
        val site = store.saveInspection("Confine nord", "Verifica accessi", 100, "Primo sopralluogo")
        val first = store.prepareCapture(parcel, SurveyOrigin.GPS, selection, inspectionId = site.id)
        val original = store.fileForOriginal(first)
        val stamped = store.fileForStamped(first)
        writeImage(original, Color.BLUE)
        assertTrue(store.entries.value.isEmpty())
        val restored = reopen()
        assertEquals(first, restored.pendingCapture())
        val orphan = original.parentFile!!.parentFile!!.resolve(UUID.randomUUID().toString()).apply { mkdirs() }
        val sameArchive = reopen()
        assertEquals(first, sameArchive.pendingCapture())
        writeImage(stamped, Color.YELLOW)
        val photo = sameArchive.commitCapture(first.id, original, stamped, actual, 650, "Lato strada")
        assertFalse(orphan.exists())
        assertNull(sameArchive.pendingCapture())
        assertEquals(parcel, photo.parcel)
        assertEquals(selection, photo.selectionFix)
        assertEquals(actual, photo.shotFix)
        assertEquals(listOf(photo), sameArchive.inspections.value.single().photos)
        assertEquals(listOf(photo), sameArchive.entries.value.single().photos)
        assertNotEquals(original.readBytes().toList(), stamped.readBytes().toList())
        assertEquals(sameArchive.fileForOriginal(photo), original)
        assertEquals(sameArchive.fileForStamped(photo), stamped)

        val next = sameArchive.prepareCapture(parcel, SurveyOrigin.MANUAL, inspectionId = site.id)
        assertEquals(photo.entryId, next.entryId)
        sameArchive.cancelCapture(next.id)
        assertEquals(1, sameArchive.entries.value.size)
        assertFalse(sameArchive.fileForOriginal(next).parentFile!!.exists())
    }

    @Test
    fun supportsManyParcelsAndInspectionsAndDeletesTheIntendedMedia() = withArchive { store, _ ->
        val first = store.saveInspection("Nord", "", 100, "")
        val second = store.saveInspection("Sud", "", 200, "")
        val parcel = sampleParcel()
        val left = store.saveEntry(parcel, SurveyOrigin.MANUAL, inspectionId = first.id)
        val right = store.saveEntry(parcel.copy(parcel = "2", sourceFid = 2), SurveyOrigin.MANUAL, inspectionId = first.id)
        store.linkEntry(second.id, left.id)
        store.linkEntry(second.id, left.id)
        store.moveEntry(right.id, first.id, second.id)
        store.updateInspection(second.id, "Sud aggiornato", "Accessi", 210, "Richiamo")
        store.updateEntry(left.id, "Particella all’angolo", "Visibile dal sentiero")
        assertEquals(listOf(left.id), store.inspections.value.first { it.id == first.id }.entries.map { it.id })
        assertEquals(setOf(left.id, right.id), store.inspections.value.first { it.id == second.id }.entries.map { it.id }.toSet())
        assertEquals(listOf(left.id), store.search(SurveyFilter(text = "sentiero", inspectionId = second.id)).map { it.id })

        val parcelPhoto = capture(store, parcel, left.id, first.id)
        val directPhoto = capture(store, null, null, first.id)
        store.updatePhotoNotes(parcelPhoto.id, "Nuova nota")
        assertEquals(setOf(parcelPhoto.id, directPhoto.id), store.inspections.value.first { it.id == first.id }.photos.map { it.id }.toSet())
        assertTrue(store.inspections.value.first { it.id == second.id }.photos.isEmpty())
        store.deleteInspection(first.id)
        assertFalse(store.fileForOriginal(directPhoto).exists())
        assertTrue(store.fileForOriginal(parcelPhoto).exists())
        assertEquals(setOf(second.id), store.entries.value.first { it.id == left.id }.inspectionIds)
        assertEquals("Nuova nota", store.entries.value.first { it.id == left.id }.photos.single().notes)
        store.deleteEntry(left.id)
        assertFalse(store.fileForOriginal(parcelPhoto).exists())
        assertFalse(store.fileForStamped(parcelPhoto).exists())
        assertEquals(listOf(right.id), store.inspections.value.single().entries.map { it.id })
    }

    @Test
    fun missingStampedCopyAndConcurrentPreparationKeepThePendingReference() = withArchive { store, _ ->
        val parcel = sampleParcel()
        val first = store.prepareCapture(parcel, SurveyOrigin.MANUAL)
        val original = store.fileForOriginal(first)
        writeImage(original, Color.BLUE)
        assertThrows(IllegalStateException::class.java) { runBlocking { store.prepareCapture(parcel.copy(sourceFid = 2), SurveyOrigin.MANUAL) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.commitCapture(first.id, original, store.fileForStamped(first)) } }
        assertEquals(first, store.pendingCapture())
        assertTrue(store.entries.value.isEmpty())
        store.cancelCapture(first.id)
        assertNull(store.pendingCapture())
        assertFalse(original.exists())
    }

    @Test
    fun newPhotographicSurveyKeepsHistoricalEntryAndSeparatesBothReadings() = withArchive { store, reopen ->
        val parcel = sampleParcel()
        val historical = store.saveEntry(parcel, SurveyOrigin.MANUAL, title = "Scheda storica")
        val locked = SurveyFix(45.81, 8.91, 6.0, 500, "BORDER", 2.0)
        val photoPosition = SurveyFix(45.82, 8.92, null, 800)
        val pending = store.prepareNewCapture(parcel, SurveyOrigin.MANUAL, locked, inspectionId = null)
        val current = reopen()
        val restored = requireNotNull(current.pendingCapture())
        assertEquals(locked, restored.selectionFix)
        val original = current.fileForOriginal(restored)
        val stamped = current.fileForStamped(restored)
        writeImage(original, Color.BLUE)
        writeImage(stamped, Color.YELLOW)
        val photo = current.commitCapture(pending.id, original, stamped, photoPosition, 800)

        assertNotEquals(historical.id, photo.entryId)
        assertEquals(parcel, photo.parcel)
        assertEquals(locked, photo.selectionFix)
        assertEquals(photoPosition, photo.shotFix)
        val entries = current.entries.value
        assertEquals(historical, entries.single { it.id == historical.id })
        assertEquals(locked, entries.single { it.id == photo.entryId }.fix)
    }

    @Test
    fun reopeningAndEditingInspectionsPreservesTheirOperatorSnapshots() = withArchive { store, reopen ->
        val former = OperatorProfile("Rilevatore storico", "Geometra", "Studio", "Ufficio", "M1", "A2", "Recapito")
        val current = former.copy(fullName = "Rilevatore attuale")
        val category = InspectionCategory("sentieri", "Verifica sentieri")
        val first = store.saveInspection("Scheda storica", "", 100, "", category, former)
        val legacy = store.saveInspection("Sopralluogo senza profilo", "", 150, "")
        val second = store.saveInspection("Scheda attuale", "", 200, "", category, current)

        store.updateInspection(first.id, "Scheda storica corretta", "Descrizione", 110, "Nota", category.copy(name = "Sentieri"))
        store.updateInspection(second.id, "Scheda attuale corretta", "", 210, "")
        store.updateInspection(legacy.id, "Sopralluogo precedente", "", 160, "", category)
        val persisted = reopen().inspections.value.associateBy { it.id }
        assertEquals(former, persisted.getValue(first.id).operator)
        assertEquals(category.copy(name = "Sentieri"), persisted.getValue(first.id).category)
        assertEquals(current, persisted.getValue(second.id).operator)
        assertEquals(category, persisted.getValue(second.id).category)
        assertNull(persisted.getValue(legacy.id).operator)
        assertEquals(category, persisted.getValue(legacy.id).category)
    }

    private fun withArchive(test: suspend (SurveyStore, suspend () -> SurveyStore) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = context.filesDir.resolve("survey-test-${UUID.randomUUID()}")
        var storage = SurveyStorage(context, root)
        try {
            test(SurveyStore(storage)) {
                storage.close()
                storage = SurveyStorage(context, root)
                SurveyStore(storage).also { it.search(SurveyFilter()) }
            }
        } finally {
            storage.close()
            root.deleteRecursively()
        }
    }

    private suspend fun capture(store: SurveyStore, parcel: SurveyParcel?, entryId: String?, inspectionId: String): SurveyPhoto {
        val pending = store.prepareCapture(parcel, SurveyOrigin.MANUAL, entryId = entryId, inspectionId = inspectionId)
        val original = store.fileForOriginal(pending)
        val stamped = store.fileForStamped(pending)
        writeImage(original, Color.BLUE)
        writeImage(stamped, Color.YELLOW)
        return store.commitCapture(pending.id, original, stamped)
    }

    private fun writeImage(file: File, color: Int) {
        val picture = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            picture.eraseColor(color)
            file.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.JPEG, 90, it)) }
        } finally {
            picture.recycle()
        }
    }

    private fun sampleParcel() = SurveyParcel(
        cadastralCode = "A898", municipality = "Bizzarone", provinceCode = "CO", section = "", sheet = 4,
        parcel = "1", annex = "", development = "", reference = "A898_000400.1", sourceVersion = "edizione1", sourceFid = 1,
        latitude = 45.8, longitude = 8.9, geometryGeoJson = null, areaSquareMetres = null, perimeterMetres = null,
    )
}
