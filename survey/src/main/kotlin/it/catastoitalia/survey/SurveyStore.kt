package it.catastoitalia.survey

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

class SurveyStore internal constructor(private val storage: SurveyStorage) {
    constructor(context: Context) : this(SurveyStorage.shared(context.applicationContext))

    val archive: StateFlow<SurveyArchive> = storage.archive.asStateFlow()
    val entries: StateFlow<List<SurveyEntry>> = storage.entries.asStateFlow()
    val inspections: StateFlow<List<SurveyInspection>> = storage.inspections.asStateFlow()
    val pending: StateFlow<PendingCapture?> = storage.pending.asStateFlow()

    suspend fun search(filter: SurveyFilter): List<SurveyEntry> = storage.search(filter)

    suspend fun exportBackupArchive(destination: File) = storage.exportBackup(destination)

    suspend fun previewBackupArchive(source: File): SurveyBackupSummary = storage.previewBackup(source)

    suspend fun restoreBackupArchive(source: File): SurveyBackupSummary = storage.restoreBackup(source)

    suspend fun saveEntry(
        parcel: SurveyParcel,
        origin: SurveyOrigin,
        fix: SurveyFix? = null,
        title: String = "",
        notes: String = "",
        inspectionId: String? = null,
        createdAtMillis: Long = System.currentTimeMillis(),
    ): SurveyEntry {
        val (id, archive) = storage.mutate {
            validateSelection(parcel, origin, fix)
            val existing = inspectionId?.let { findInspectionEntry(it, parcel) }
            existing ?: newId().also { id ->
                insertEntry(id, parcel, origin, fix, title, notes, createdAtMillis)
                if (inspectionId != null) link(inspectionId, id)
            }
        }
        return archive.entries.first { it.id == id }
    }

    suspend fun attachOrReuseEntry(
        inspectionId: String,
        parcel: SurveyParcel,
        origin: SurveyOrigin,
        fix: SurveyFix?,
        createdAtMillis: Long = System.currentTimeMillis(),
    ): SurveyEntry = saveEntry(parcel, origin, fix, inspectionId = inspectionId, createdAtMillis = createdAtMillis)

    suspend fun findInspectionParcel(inspectionId: String, parcel: SurveyParcel): SurveyEntry? = storage.read {
        val id = findInspectionEntry(inspectionId, parcel) ?: return@read null
        readArchive().inspections.firstOrNull { it.id == inspectionId }?.entries?.firstOrNull { it.id == id }
    }

    suspend fun updateEntry(id: String, title: String, notes: String) {
        require(title.isNotBlank()) { "Inserisci un titolo per la particella salvata." }
        storage.mutate {
            val updated = update("entries", rowOf("title" to title.trim(), "notes" to notes), "id = ?", arrayOf(id))
            check(updated == 1) { "Particella salvata non trovata." }
        }
    }

    suspend fun deleteEntry(id: String) {
        storage.mutate {
            rows("SELECT id FROM photos WHERE entry_id = ? UNION SELECT id FROM pending_capture WHERE entry_id = ?", arrayOf(id, id)) {
                it.text("id")
            }.forEach { scheduleRemoval(it) }
            delete("entries", "id = ?", arrayOf(id))
        }
    }

    suspend fun saveInspection(
        title: String,
        description: String,
        dateMillis: Long,
        notes: String,
        category: InspectionCategory? = null,
        operator: OperatorProfile? = null,
        suggestedInterventions: String = "",
    ): SurveyInspection {
        require(title.isNotBlank()) { "Inserisci il titolo del sopralluogo." }
        val id = newId()
        val (_, archive) = storage.mutate {
            insertOrThrow("inspections", null, rowOf(
                "id" to id, "title" to title.trim(), "description" to description, "date" to dateMillis,
                "notes" to notes, "created_at" to System.currentTimeMillis(),
                "operator_profile" to operator?.takeUnless(OperatorProfile::isBlank)?.let(::encodeOperatorProfile),
                "category_id" to category?.id, "category_name" to category?.name,
                "suggested_interventions" to suggestedInterventions,
            ))
        }
        return archive.inspections.first { it.id == id }
    }

    suspend fun updateInspection(id: String, title: String, description: String, dateMillis: Long, notes: String) =
        updateInspection(id, title, description, dateMillis, notes, replaceCategory = false, category = null, suggestedInterventions = null)

    suspend fun updateInspection(
        id: String, title: String, description: String, dateMillis: Long, notes: String, category: InspectionCategory?,
        suggestedInterventions: String? = null,
    ) = updateInspection(id, title, description, dateMillis, notes, replaceCategory = true,
        category = category, suggestedInterventions = suggestedInterventions)

    private suspend fun updateInspection(
        id: String, title: String, description: String, dateMillis: Long, notes: String,
        replaceCategory: Boolean, category: InspectionCategory?, suggestedInterventions: String?,
    ) {
        require(title.isNotBlank()) { "Inserisci il titolo del sopralluogo." }
        storage.mutate {
            val fields = rowOf("title" to title.trim(), "description" to description, "date" to dateMillis, "notes" to notes)
            if (replaceCategory) fields.putAll(rowOf("category_id" to category?.id, "category_name" to category?.name))
            if (suggestedInterventions != null) fields.put("suggested_interventions", suggestedInterventions)
            val updated = update("inspections", fields, "id = ?", arrayOf(id))
            check(updated == 1) { "Sopralluogo non trovato." }
        }
    }

    suspend fun deleteInspection(id: String) {
        storage.mutate {
            rows("""
                SELECT id FROM photos WHERE inspection_id = ? AND entry_id IS NULL
                UNION SELECT id FROM pending_capture WHERE inspection_id = ?
            """.trimIndent(), arrayOf(id, id)) { it.text("id") }.forEach { scheduleRemoval(it) }
            delete("photos", "inspection_id = ? AND entry_id IS NULL", arrayOf(id))
            delete("inspections", "id = ?", arrayOf(id))
        }
    }

    suspend fun linkEntry(inspectionId: String, entryId: String) {
        storage.mutate { link(inspectionId, entryId) }
    }

    suspend fun updateInspectionParcelNotes(inspectionId: String, entryId: String, notes: String) {
        storage.mutate {
            val updated = update("inspection_entries", rowOf("notes" to notes), "inspection_id = ? AND entry_id = ?",
                arrayOf(inspectionId, entryId))
            check(updated == 1) { "Particella associata al sopralluogo non trovata." }
        }
    }

    suspend fun unlinkEntry(inspectionId: String, entryId: String) {
        storage.mutate { delete("inspection_entries", "inspection_id = ? AND entry_id = ?", arrayOf(inspectionId, entryId)) }
    }

    suspend fun moveEntry(entryId: String, fromInspectionId: String, toInspectionId: String) {
        if (fromInspectionId == toInspectionId) return
        storage.mutate {
            val notes = rows("SELECT notes FROM inspection_entries WHERE inspection_id = ? AND entry_id = ?",
                arrayOf(fromInspectionId, entryId)) { it.text("notes") }.singleOrNull().orEmpty()
            link(toInspectionId, entryId, notes)
            delete("inspection_entries", "inspection_id = ? AND entry_id = ?", arrayOf(fromInspectionId, entryId))
        }
    }

    suspend fun prepareCapture(
        parcel: SurveyParcel?,
        origin: SurveyOrigin,
        fix: SurveyFix? = null,
        entryId: String? = null,
        inspectionId: String? = null,
        operatorFix: SurveyFix? = null,
    ): PendingCapture = prepareCapture(parcel, origin, fix, entryId, inspectionId, reuseEntry = true, operatorFix = operatorFix)

    /** A new survey records its own fix even when this cadastral feature was already archived. */
    suspend fun prepareNewCapture(
        parcel: SurveyParcel,
        origin: SurveyOrigin,
        fix: SurveyFix?,
        inspectionId: String?,
        operatorFix: SurveyFix? = null,
    ): PendingCapture = prepareCapture(parcel, origin, fix, null, inspectionId, reuseEntry = false, operatorFix = operatorFix)

    private suspend fun prepareCapture(
        parcel: SurveyParcel?,
        origin: SurveyOrigin,
        fix: SurveyFix?,
        entryId: String?,
        inspectionId: String?,
        reuseEntry: Boolean,
        operatorFix: SurveyFix?,
    ): PendingCapture {
        val id = newId()
        val (capture, _) = storage.mutate(archiveChanged = false) {
            check(readPending() == null) { "Concludi o annulla la foto in corso." }
            val linkedEntry = entryId ?: parcel?.let { selected ->
                inspectionId?.let { findInspectionEntry(it, selected) }
                    ?: selected.takeIf { reuseEntry }?.let { findEntry(it, inspectionId) }
            }
            val stored = linkedEntry?.let { selected ->
                rows("SELECT parcel, origin, selection_fix FROM entries WHERE id = ?", arrayOf(selected)) {
                    EntrySnapshot(requireNotNull(it.parcel()), it.origin(), it.fix("selection_fix"))
                }.singleOrNull() ?: error("Particella salvata non trovata.")
            }
            require(parcel == null || stored == null || parcel.sameCadastralFeature(stored.parcel)) { "Riferimento catastale cambiato." }
            val frozenParcel = stored?.parcel ?: parcel
            val frozenOrigin = stored?.origin ?: origin
            val frozenFix = if (stored == null) fix else stored.fix
            require(frozenParcel != null || inspectionId != null) { "Seleziona una particella o un sopralluogo per la foto." }
            validateSelection(frozenParcel, frozenOrigin, frozenFix)
            val capture = PendingCapture(id, originalPath(id), stampedPath(id), frozenParcel, frozenOrigin, frozenFix,
                linkedEntry, inspectionId, System.currentTimeMillis(), operatorFix)
            val directory = storage.mediaDirectory(id)
            check(directory.mkdirs() || directory.isDirectory) { "Impossibile preparare la cartella della foto." }
            try {
                insertOrThrow("pending_capture", null, rowOf(
                    "slot" to 1, "id" to id, "original_path" to capture.originalRelativePath,
                    "stamped_path" to capture.stampedRelativePath, "parcel" to capture.parcel?.encode(), "origin" to capture.origin.name,
                    "selection_fix" to capture.selectionFix?.encode(), "entry_id" to linkedEntry, "inspection_id" to inspectionId,
                    "started_at" to capture.startedAtMillis, "operator_fix" to operatorFix?.encode(),
                ))
            } catch (error: Exception) {
                directory.deleteRecursively()
                throw error
            }
            capture
        }
        return capture
    }

    suspend fun pendingCapture(): PendingCapture? = storage.read { readPending() }

    fun fileForOriginal(capture: PendingCapture): File = storage.mediaFile(capture.id, capture.originalRelativePath, originalPath(capture.id))
    fun fileForStamped(capture: PendingCapture): File = storage.mediaFile(capture.id, capture.stampedRelativePath, stampedPath(capture.id))
    fun fileForOriginal(photo: SurveyPhoto): File = storage.mediaFile(photo.id, photo.originalRelativePath, originalPath(photo.id))
    fun fileForStamped(photo: SurveyPhoto): File = storage.mediaFile(photo.id, photo.stampedRelativePath, stampedPath(photo.id))

    suspend fun commitCapture(
        captureId: String,
        original: File,
        stamped: File,
        shotFix: SurveyFix? = null,
        capturedAtMillis: Long = System.currentTimeMillis(),
        notes: String = "",
    ): SurveyPhoto {
        val (photo, _) = storage.mutate {
            val capture = readPending()?.takeIf { it.id == captureId } ?: error("Foto in corso non trovata.")
            storage.verifyMediaPath(original, originalPath(capture.id))
            storage.verifyMediaPath(stamped, stampedPath(capture.id))
            verifyPhoto(original)
            verifyPhoto(stamped)
            val entryId = capture.entryId ?: capture.parcel?.let { parcel ->
                capture.inspectionId?.let { findInspectionEntry(it, parcel) } ?: newId().also { id ->
                    insertEntry(id, parcel, capture.origin, capture.selectionFix, title = "", notes = "", createdAtMillis = capturedAtMillis)
                }
            }
            if (entryId != null && capture.inspectionId != null) link(capture.inspectionId, entryId)
            val sortOrder = nextPhotoOrder(capture.inspectionId, entryId)
            insertOrThrow("photos", null, rowOf(
                "id" to capture.id, "original_path" to capture.originalRelativePath, "stamped_path" to capture.stampedRelativePath,
                "captured_at" to capturedAtMillis, "notes" to notes, "parcel" to capture.parcel?.encode(), "origin" to capture.origin.name,
                "selection_fix" to capture.selectionFix?.encode(), "shot_fix" to shotFix?.encode(), "entry_id" to entryId,
                "inspection_id" to capture.inspectionId, "operator_fix" to capture.operatorFix?.encode(),
                "sort_order" to sortOrder,
            ))
            delete("pending_capture", "id = ?", arrayOf(captureId))
            SurveyPhoto(capture.id, capture.originalRelativePath, capture.stampedRelativePath, capturedAtMillis, notes,
                capture.parcel, capture.origin, capture.selectionFix, shotFix, entryId, capture.inspectionId,
                operatorFix = capture.operatorFix, sortOrder = sortOrder)
        }
        return photo
    }

    suspend fun cancelCapture(captureId: String) {
        storage.mutate(archiveChanged = false) {
            val removed = delete("pending_capture", "id = ?", arrayOf(captureId))
            if (removed == 1) scheduleRemoval(captureId)
        }
    }

    suspend fun updatePhotoNotes(id: String, notes: String) {
        storage.mutate {
            val updated = update("photos", rowOf("notes" to notes), "id = ?", arrayOf(id))
            check(updated == 1) { "Foto non trovata." }
        }
    }

    suspend fun updatePhotoDescription(id: String, description: String) {
        storage.mutate {
            val updated = update("photos", rowOf("description" to description), "id = ?", arrayOf(id))
            check(updated == 1) { "Foto non trovata." }
        }
    }

    suspend fun reorderPhotos(inspectionId: String, entryId: String?, orderedPhotoIds: List<String>) {
        storage.mutate {
            if (entryId == null) {
                check(rows("SELECT id FROM inspections WHERE id = ?", arrayOf(inspectionId)) { it.text("id") }.isNotEmpty())
            } else requireNotNull(inspectionParcel(inspectionId, entryId)) { "Particella associata al sopralluogo non trovata." }
            val photoIds = photoGroup(inspectionId, entryId).map { it.first }.toSet()
            require(orderedPhotoIds.size == photoIds.size && orderedPhotoIds.toSet() == photoIds) {
                "L’elenco delle foto è cambiato. Aggiorna l’ordine."
            }
            for ((order, id) in orderedPhotoIds.withIndex()) {
                update("photos", rowOf("sort_order" to order), "id = ?", arrayOf(id))
            }
        }
    }

    suspend fun reassociatePhoto(photoId: String, inspectionId: String, targetEntryId: String) {
        storage.mutate {
            val target = requireNotNull(inspectionParcel(inspectionId, targetEntryId)) {
                "Seleziona un mappale dello stesso sopralluogo."
            }
            val photo = rows("""
                SELECT photos.* FROM photos WHERE id = ? AND (inspection_id = ? OR
                    (inspection_id IS NULL AND entry_id IN (SELECT entry_id FROM inspection_entries WHERE inspection_id = ?)))
            """.trimIndent(), arrayOf(photoId, inspectionId, inspectionId)) {
                PhotoAssociation(it.nullableText("entry_id"), it.parcel(),
                    it.nullableText("association_corrections")?.let(::decodeCorrections).orEmpty())
            }.singleOrNull() ?: error("Foto associata al sopralluogo non trovata.")
            if (photo.entryId == targetEntryId) return@mutate
            val correction = PhotoAssociationCorrection(newId(), photo.corrections.lastOrNull()?.newParcel ?: photo.original,
                target, System.currentTimeMillis())
            val updated = update("photos", rowOf("entry_id" to targetEntryId, "inspection_id" to inspectionId,
                "sort_order" to nextPhotoOrder(inspectionId, targetEntryId),
                "association_corrections" to (photo.corrections + correction).encodeCorrections()), "id = ?", arrayOf(photoId))
            check(updated == 1)
        }
    }

    suspend fun deletePhoto(id: String) {
        storage.mutate {
            val removed = delete("photos", "id = ?", arrayOf(id))
            if (removed == 1) scheduleRemoval(id)
        }
    }
}

internal class SurveyStorage(context: Context, private val directory: File) {
    private val photos = directory.resolve("photos")
    private val lock = Mutex()
    private val database = SurveyDatabase(context, directory.resolve("archive.sqlite"))
    val archive = MutableStateFlow(SurveyArchive())
    val entries = MutableStateFlow(emptyList<SurveyEntry>())
    val inspections = MutableStateFlow(emptyList<SurveyInspection>())
    val pending = MutableStateFlow<PendingCapture?>(null)

    private val initialization = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        runCatching {
            read {
                scheduleOrphanMedia(this)
                cleanMedia(this)
                refreshArchive(this)
                pending.value = readPending()
            }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        initialization.join()
        lock.withLock { database.close() }
    }

    suspend fun <T> read(block: SQLiteDatabase.() -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            check(directory.mkdirs() || directory.isDirectory) { "Impossibile aprire l’archivio locale." }
            database.writableDatabase.block()
        }
    }

    suspend fun search(filter: SurveyFilter): List<SurveyEntry> = withContext(Dispatchers.IO) {
        initialization.join()
        archive.value.search(filter)
    }

    suspend fun <T> mutate(archiveChanged: Boolean = true, block: SQLiteDatabase.() -> T): Pair<T, SurveyArchive> = read {
        val result = transaction(block)
        val snapshot = if (archiveChanged) refreshArchive(this) else archive.value
        pending.value = readPending()
        cleanMedia(this)
        result to snapshot
    }

    fun mediaDirectory(id: String): File {
        require(UUID_PATTERN.matches(id))
        return photos.resolve(id)
    }

    fun mediaFile(id: String, relativePath: String, expectedPath: String): File {
        require(UUID_PATTERN.matches(id) && relativePath == expectedPath)
        return directory.resolve(relativePath)
    }

    fun verifyMediaPath(file: File, relativePath: String) {
        require(file.canonicalFile == directory.canonicalFile.resolve(relativePath)) {
            "I file non appartengono alla foto in corso."
        }
    }

    private fun refreshArchive(db: SQLiteDatabase): SurveyArchive {
        val snapshot = db.readArchive()
        archive.value = snapshot
        entries.value = snapshot.entries
        inspections.value = snapshot.inspections
        return snapshot
    }

    private fun scheduleOrphanMedia(db: SQLiteDatabase) {
        val tracked = db.rows("SELECT id FROM photos UNION SELECT id FROM pending_capture") { it.text("id") }.toSet()
        for (file in photos.listFiles().orEmpty()) {
            if (UUID_PATTERN.matches(file.name) && file.name !in tracked) db.scheduleRemoval(file.name)
        }
    }

    private fun cleanMedia(db: SQLiteDatabase) {
        val scheduled = db.rows("SELECT id FROM media_cleanup") { it.text("id") }
        for (id in scheduled) {
            if (mediaDirectory(id).deleteRecursively()) db.delete("media_cleanup", "id = ?", arrayOf(id))
        }
    }

    companion object {
        @Volatile private var instance: SurveyStorage? = null

        fun shared(context: Context): SurveyStorage = instance ?: synchronized(this) {
            instance ?: SurveyStorage(context, context.filesDir.resolve("survey")).also { instance = it }
        }
    }
}

private val UUID_PATTERN = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
private fun newId() = UUID.randomUUID().toString()
private fun originalPath(id: String) = "photos/$id/original.jpg"
private fun stampedPath(id: String) = "photos/$id/stamped.jpg"

private fun SurveyParcel.sameFeature(other: SurveyParcel): Boolean =
    cadastralCode == other.cadastralCode && sourceVersion == other.sourceVersion && sourceFid == other.sourceFid

private fun validateSelection(parcel: SurveyParcel?, origin: SurveyOrigin, fix: SurveyFix?) {
    require(origin != SurveyOrigin.GPS || fix != null) { "Il riferimento GPS deve includere la posizione registrata." }
    val geoJson = parcel?.geometryGeoJson ?: return
    val document = JSONObject(geoJson)
    val geometry = if (document.getString("type") == "Feature") document.getJSONObject("geometry") else document
    require(geometry.getString("type") in setOf("Polygon", "MultiPolygon") && geometry.getJSONArray("coordinates").length() > 0) {
        "Geometria GeoJSON della particella non valida."
    }
}

private fun verifyPhoto(file: File) {
    require(file.isFile && file.length() >= 4) { "File della foto mancante o incompleto." }
    RandomAccessFile(file, "rw").use {
        require(it.readUnsignedByte() == 0xff && it.readUnsignedByte() == 0xd8) { "Formato foto non valido." }
        it.fd.sync()
    }
}

private fun SQLiteDatabase.insertEntry(
    id: String,
    parcel: SurveyParcel,
    origin: SurveyOrigin,
    fix: SurveyFix?,
    title: String,
    notes: String,
    createdAtMillis: Long,
) {
    val defaultTitle = "${parcel.municipality} · Foglio ${parcel.sheet ?: "–"} · Particella ${parcel.parcel}"
    insertOrThrow("entries", null, rowOf(
        "id" to id, "title" to title.trim().ifEmpty { defaultTitle }, "notes" to notes, "parcel" to parcel.encode(),
        "municipality_code" to parcel.cadastralCode, "source_version" to parcel.sourceVersion, "source_fid" to parcel.sourceFid,
        "origin" to origin.name, "selection_fix" to fix?.encode(), "created_at" to createdAtMillis,
    ))
}

private fun SQLiteDatabase.findEntry(parcel: SurveyParcel, inspectionId: String?): String? {
    val keys = arrayOf(parcel.cadastralCode, parcel.sourceVersion, parcel.sourceFid.toString())
    val ids = if (inspectionId == null) {
        rows("SELECT id FROM entries WHERE municipality_code = ? AND source_version = ? AND source_fid = ? ORDER BY created_at DESC LIMIT 1", keys) {
            it.text("id")
        }
    } else {
        rows("""
            SELECT entries.id FROM entries
            LEFT JOIN inspection_entries ON entries.id = inspection_entries.entry_id AND inspection_entries.inspection_id = ?
            WHERE municipality_code = ? AND source_version = ? AND source_fid = ?
            ORDER BY inspection_entries.inspection_id IS NULL, created_at DESC LIMIT 1
        """.trimIndent(), arrayOf(inspectionId) + keys) { it.text("id") }
    }
    return ids.firstOrNull()
}

private fun SQLiteDatabase.link(inspectionId: String, entryId: String, notes: String = "") {
    insertWithOnConflict("inspection_entries", null, rowOf("inspection_id" to inspectionId, "entry_id" to entryId, "notes" to notes),
        SQLiteDatabase.CONFLICT_IGNORE)
}

private fun SQLiteDatabase.inspectionParcel(inspectionId: String, entryId: String): SurveyParcel? = rows("""
    SELECT entries.parcel FROM entries JOIN inspection_entries ON entry_id = entries.id
    WHERE inspection_id = ? AND entries.id = ?
""".trimIndent(), arrayOf(inspectionId, entryId)) { it.parcel() }.singleOrNull()

private fun SQLiteDatabase.findInspectionEntry(inspectionId: String, parcel: SurveyParcel): String? {
    val candidates = rows("""
        SELECT entries.id, entries.parcel FROM entries JOIN inspection_entries ON entry_id = entries.id
        WHERE inspection_id = ? AND municipality_code = ? ORDER BY created_at DESC, entries.id
    """.trimIndent(), arrayOf(inspectionId, parcel.cadastralCode)) { it.text("id") to requireNotNull(it.parcel()) }
    val exact = candidates.firstOrNull { (_, saved) -> parcel.sameFeature(saved) }
    if (exact != null) return exact.first
    if (candidates.any { (_, saved) -> saved.sourceVersion == parcel.sourceVersion && parcel.sameCadastralReference(saved) }) return null
    return candidates.singleOrNull { (_, saved) -> parcel.sameFeatureAcrossEditions(saved) }?.first
}

/** A published row within one edition, or the same cadastral reference and unchanged geometry across editions. */
fun SurveyParcel.sameCadastralFeature(other: SurveyParcel): Boolean = sameFeature(other) || sameFeatureAcrossEditions(other)

private fun SurveyParcel.sameCadastralReference(other: SurveyParcel) =
    cadastralCode == other.cadastralCode && sheet == other.sheet && section.equals(other.section, ignoreCase = true) &&
        parcel == other.parcel && annex == other.annex && development == other.development

private fun SurveyParcel.sameFeatureAcrossEditions(other: SurveyParcel): Boolean {
    if (sourceVersion == other.sourceVersion || !sameCadastralReference(other)) return false
    // Catasto Data can repeat the full printed reference. Match across revisions only with unchanged geometry.
    val geometry = geometryGeoJson?.let(::geometryIdentity) ?: return false
    return geometry == other.geometryGeoJson?.let(::geometryIdentity)
}

private fun geometryIdentity(raw: String): String = JSONObject(raw).let { document ->
    val geometry = if (document.getString("type") == "Feature") document.getJSONObject("geometry") else document
    geometry.getString("type") + geometry.getJSONArray("coordinates").toString()
}

private data class EntrySnapshot(val parcel: SurveyParcel, val origin: SurveyOrigin, val fix: SurveyFix?)

private data class PhotoAssociation(val entryId: String?, val original: SurveyParcel?, val corrections: List<PhotoAssociationCorrection>)

private fun SQLiteDatabase.photoGroup(inspectionId: String?, entryId: String?): List<Pair<String, Long>> {
    val inspection = if (inspectionId == null) "inspection_id IS NULL" else if (entryId == null) "inspection_id = ?"
    else "(inspection_id = ? OR inspection_id IS NULL)"
    val entry = when {
        entryId != null -> "entry_id = ?"
        inspectionId == null -> "entry_id IS NULL"
        else -> """
            NOT EXISTS (SELECT 1 FROM inspection_entries
                WHERE inspection_entries.inspection_id = photos.inspection_id AND inspection_entries.entry_id = photos.entry_id)
        """.trimIndent()
    }
    return rows("SELECT id, sort_order FROM photos WHERE $inspection AND $entry", listOfNotNull(inspectionId, entryId).toTypedArray()) {
        it.text("id") to it.number("sort_order")
    }
}

private fun SQLiteDatabase.nextPhotoOrder(inspectionId: String?, entryId: String?) =
    (photoGroup(inspectionId, entryId).maxOfOrNull { it.second } ?: -1).coerceAtMost(Long.MAX_VALUE - 1) + 1


private fun SQLiteDatabase.scheduleRemoval(id: String) {
    insertWithOnConflict("media_cleanup", null, rowOf("id" to id), SQLiteDatabase.CONFLICT_IGNORE)
}
