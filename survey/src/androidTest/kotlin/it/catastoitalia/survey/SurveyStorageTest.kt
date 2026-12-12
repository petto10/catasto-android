package it.catastoitalia.survey

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
        val operator = SurveyFix(45.819, 8.919, 8.0, 750)
        val photoPosition = SurveyFix(45.82, 8.92, null, 800)
        val pending = store.prepareNewCapture(parcel, SurveyOrigin.MANUAL, locked, inspectionId = null, operatorFix = operator)
        val current = reopen()
        val restored = requireNotNull(current.pendingCapture())
        assertEquals(locked, restored.selectionFix)
        assertEquals(operator, restored.operatorFix)
        val original = current.fileForOriginal(restored)
        val stamped = current.fileForStamped(restored)
        writeImage(original, Color.BLUE)
        writeImage(stamped, Color.YELLOW)
        val photo = current.commitCapture(pending.id, original, stamped, photoPosition, 800)

        assertNotEquals(historical.id, photo.entryId)
        assertEquals(parcel, photo.parcel)
        assertEquals(locked, photo.selectionFix)
        assertEquals(operator, photo.operatorFix)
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

    @Test
    fun activeParcelSelectionIsAtomicAndKeepsRepeatedPublishedReferencesDistinct() = withArchive { store, _ ->
        val site = store.saveInspection("Confine", "", 100, "")
        val parcel = sampleParcel().copy(geometryGeoJson = polygon)
        val duplicates = coroutineScope {
            List(2) { async { store.attachOrReuseEntry(site.id, parcel, SurveyOrigin.MANUAL, null) } }.map { it.await() }
        }
        assertEquals(duplicates[0].id, duplicates[1].id)
        val nextEdition = parcel.copy(sourceVersion = "edizione2", sourceFid = 15)
        assertEquals(duplicates[0].id, store.attachOrReuseEntry(site.id, nextEdition, SurveyOrigin.MANUAL, null).id)
        val currentFix = SurveyFix(45.804, 8.904, 5.0, 100)
        val pending = store.prepareNewCapture(nextEdition, SurveyOrigin.GPS, currentFix, site.id, operatorFix = currentFix)
        assertEquals(duplicates[0].id, pending.entryId)
        assertEquals(parcel, pending.parcel)
        assertEquals(SurveyOrigin.MANUAL, pending.origin)
        assertNull(pending.selectionFix)
        assertEquals(currentFix, pending.operatorFix)
        store.cancelCapture(pending.id)
        assertTrue(parcel.sameCadastralFeature(nextEdition))
        val repeatedReference = parcel.copy(sourceFid = 2)
        assertFalse(parcel.sameCadastralFeature(repeatedReference))
        assertNotEquals(duplicates[0].id, store.attachOrReuseEntry(site.id, repeatedReference, SurveyOrigin.MANUAL, null).id)
        assertNull(store.findInspectionParcel(site.id, nextEdition))
        assertEquals(2, store.inspections.value.single().entries.size)
    }

    @Test
    fun photographAuditAndScopedNotesSurviveBackupAndRestore() = withArchive { store, reopen ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backup = context.cacheDir.resolve("survey-backup-test-${UUID.randomUUID()}")
        try {
            val site = store.saveInspection("Sopralluogo", "", 100, "Conclusioni", suggestedInterventions = "Controllare l’accesso")
            val another = store.saveInspection("Altro sopralluogo", "", 200, "")
            val first = store.attachOrReuseEntry(site.id, sampleParcel(), SurveyOrigin.MANUAL, null)
            val target = store.attachOrReuseEntry(site.id, sampleParcel().copy(sourceFid = 2, parcel = "2"), SurveyOrigin.MANUAL, null)
            val foreign = store.attachOrReuseEntry(another.id, sampleParcel().copy(sourceFid = 3, parcel = "3"), SurveyOrigin.MANUAL, null)
            store.linkEntry(another.id, first.id)
            store.updateInspectionParcelNotes(site.id, first.id, "Nota del primo sopralluogo")
            store.updateInspectionParcelNotes(another.id, first.id, "Nota del secondo sopralluogo")
            val firstPhoto = capture(store, first.parcel, first.id, site.id)
            val secondPhoto = capture(store, target.parcel, target.id, site.id)
            val original = store.fileForOriginal(firstPhoto).readBytes().toList()
            val stamped = store.fileForStamped(firstPhoto).readBytes().toList()
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { store.reassociatePhoto(firstPhoto.id, site.id, foreign.id) }
            }
            store.reassociatePhoto(firstPhoto.id, site.id, target.id)
            store.reassociatePhoto(firstPhoto.id, site.id, target.id)
            store.updatePhotoDescription(firstPhoto.id, "Descrizione foto")
            store.reorderPhotos(site.id, target.id, listOf(firstPhoto.id, secondPhoto.id))
            val current = reopen()
            val inspection = current.inspections.value.first { it.id == site.id }
            assertEquals("Controllare l’accesso", inspection.suggestedInterventions)
            assertEquals("Nota del primo sopralluogo", inspection.entries.first { it.id == first.id }.inspectionNotes)
            assertEquals("Nota del secondo sopralluogo", current.inspections.value.first { it.id == another.id }
                .entries.first { it.id == first.id }.inspectionNotes)
            val targetPhotos = inspection.entries.single { it.id == target.id }.photos
            assertEquals(listOf(firstPhoto.id, secondPhoto.id), targetPhotos.map { it.id })
            val corrected = targetPhotos.first()
            assertEquals(first.parcel, corrected.parcel)
            assertEquals(target.parcel, corrected.currentParcel)
            assertEquals(listOf(first.parcel to target.parcel), corrected.associationCorrections.map { it.previousParcel to it.newParcel })
            assertEquals("Descrizione foto", corrected.description)
            assertEquals(original, current.fileForOriginal(corrected).readBytes().toList())
            assertEquals(stamped, current.fileForStamped(corrected).readBytes().toList())
            current.exportBackupArchive(backup)
            current.deleteInspection(site.id)
            current.deleteInspection(another.id)
            listOf(first, target, foreign).forEach { current.deleteEntry(it.id) }
            current.restoreBackupArchive(backup)
            val restored = current.inspections.value.first { it.id == site.id }
            assertEquals(inspection, restored)
            assertEquals(stamped, current.fileForStamped(restored.photos.first { it.id == corrected.id }).readBytes().toList())
        } finally {
            backup.deleteRecursively()
        }
    }

    @Test
    fun unassignedOrderIncludesPhotosOfUnlinkedParcels() = withArchive { store, _ ->
        val site = store.saveInspection("Confine", "", 100, "")
        val entry = store.attachOrReuseEntry(site.id, sampleParcel(), SurveyOrigin.MANUAL, null)
        val fromParcel = capture(store, entry.parcel, entry.id, site.id)
        val direct = capture(store, null, null, site.id)
        store.unlinkEntry(site.id, entry.id)

        store.reorderPhotos(site.id, null, listOf(direct.id, fromParcel.id))
        val archived = store.inspections.value.single()
        assertTrue(archived.entries.isEmpty())
        assertEquals(listOf(direct.id, fromParcel.id), archived.photos.map { it.id })
        assertEquals(entry.parcel, archived.photos.last().parcel)
    }

    @Test
    fun previousBackupSchemaDefaultsNewFieldsWithoutInventingHistoricalPositions() = withArchive { store, _ ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val backup = context.cacheDir.resolve("survey-legacy-test-${UUID.randomUUID()}")
        try {
            val site = store.saveInspection("Archivio precedente", "", 100, "Note precedenti")
            val entry = store.attachOrReuseEntry(site.id, sampleParcel(), SurveyOrigin.MANUAL, null)
            val photo = capture(store, entry.parcel, entry.id, site.id)
            store.exportBackupArchive(backup)
            val index = backup.resolve("records.json")
            val legacy = JSONObject(index.readText()).put("version", 1)
            legacy.getJSONArray("inspections").getJSONObject(0).remove("suggested_interventions")
            legacy.getJSONArray("inspection_entries").getJSONObject(0).remove("notes")
            legacy.getJSONArray("photos").getJSONObject(0).let { old ->
                listOf("operator_fix", "association_corrections", "sort_order", "description").forEach(old::remove)
            }
            index.writeText(legacy.toString())
            store.deleteInspection(site.id)
            store.deleteEntry(entry.id)
            store.restoreBackupArchive(backup)
            val old = store.inspections.value.single()
            assertEquals("Note precedenti", old.notes)
            assertEquals("", old.suggestedInterventions)
            assertEquals("", old.entries.single().inspectionNotes)
            assertEquals(photo, old.photos.single())
            assertNull(old.photos.single().operatorFix)
        } finally {
            backup.deleteRecursively()
        }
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

    private val polygon = """{"type":"Polygon","coordinates":[[[8.9,45.8],[8.91,45.8],[8.91,45.81],[8.9,45.8]]]}"""

    private fun sampleParcel() = SurveyParcel(
        cadastralCode = "A898", municipality = "Bizzarone", provinceCode = "CO", section = "", sheet = 4,
        parcel = "1", annex = "", development = "", reference = "A898_000400.1", sourceVersion = "edizione1", sourceFid = 1,
        latitude = 45.8, longitude = 8.9, geometryGeoJson = null, areaSquareMetres = null, perimeterMetres = null,
    )
}
