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
        val id = newId()
        val (_, archive) = storage.mutate {
            validateSelection(parcel, origin, fix)
            insertEntry(id, parcel, origin, fix, title, notes, createdAtMillis)
            if (inspectionId != null) link(inspectionId, id)
        }
        return archive.entries.first { it.id == id }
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
    ): SurveyInspection {
        require(title.isNotBlank()) { "Inserisci il titolo del sopralluogo." }
        val id = newId()
        val (_, archive) = storage.mutate {
            insertOrThrow("inspections", null, rowOf(
                "id" to id, "title" to title.trim(), "description" to description, "date" to dateMillis,
                "notes" to notes, "created_at" to System.currentTimeMillis(),
                "operator_profile" to operator?.takeUnless(OperatorProfile::isBlank)?.let(::encodeOperatorProfile),
                "category_id" to category?.id, "category_name" to category?.name,
            ))
        }
        return archive.inspections.first { it.id == id }
    }

    suspend fun updateInspection(id: String, title: String, description: String, dateMillis: Long, notes: String) =
        updateInspection(id, title, description, dateMillis, notes, replaceCategory = false, category = null)

    suspend fun updateInspection(
        id: String, title: String, description: String, dateMillis: Long, notes: String, category: InspectionCategory?,
    ) = updateInspection(id, title, description, dateMillis, notes, replaceCategory = true, category = category)

    private suspend fun updateInspection(
        id: String, title: String, description: String, dateMillis: Long, notes: String,
        replaceCategory: Boolean, category: InspectionCategory?,
    ) {
        require(title.isNotBlank()) { "Inserisci il titolo del sopralluogo." }
        storage.mutate {
            val fields = rowOf("title" to title.trim(), "description" to description, "date" to dateMillis, "notes" to notes)
            if (replaceCategory) fields.putAll(rowOf("category_id" to category?.id, "category_name" to category?.name))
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

    suspend fun unlinkEntry(inspectionId: String, entryId: String) {
        storage.mutate { delete("inspection_entries", "inspection_id = ? AND entry_id = ?", arrayOf(inspectionId, entryId)) }
    }

    suspend fun moveEntry(entryId: String, fromInspectionId: String, toInspectionId: String) {
        if (fromInspectionId == toInspectionId) return
        storage.mutate {
            link(toInspectionId, entryId)
            delete("inspection_entries", "inspection_id = ? AND entry_id = ?", arrayOf(fromInspectionId, entryId))
        }
    }

    suspend fun prepareCapture(
        parcel: SurveyParcel?,
        origin: SurveyOrigin,
        fix: SurveyFix? = null,
        entryId: String? = null,
        inspectionId: String? = null,
    ): PendingCapture = prepareCapture(parcel, origin, fix, entryId, inspectionId, reuseEntry = true)

    /** A new survey records its own fix even when this cadastral feature was already archived. */
    suspend fun prepareNewCapture(
        parcel: SurveyParcel,
        origin: SurveyOrigin,
        fix: SurveyFix?,
        inspectionId: String?,
    ): PendingCapture = prepareCapture(parcel, origin, fix, null, inspectionId, reuseEntry = false)

    private suspend fun prepareCapture(
        parcel: SurveyParcel?,
        origin: SurveyOrigin,
        fix: SurveyFix?,
        entryId: String?,
        inspectionId: String?,
        reuseEntry: Boolean,
    ): PendingCapture {
        val id = newId()
        val (capture, _) = storage.mutate(archiveChanged = false) {
            check(readPending() == null) { "Concludi o annulla la foto in corso." }
            val stored = entryId?.let { selected ->
                rows("SELECT parcel FROM entries WHERE id = ?", arrayOf(selected)) { it.parcel() }.singleOrNull()
                    ?: error("Particella salvata non trovata.")
            }
            require(parcel == null || stored == null || parcel.sameFeature(stored)) { "Riferimento catastale cambiato." }
            val frozen = stored ?: parcel
            require(frozen != null || inspectionId != null) { "Seleziona una particella o un sopralluogo per la foto." }
            validateSelection(frozen, origin, fix)
            val linkedEntry = entryId ?: frozen?.takeIf { reuseEntry }?.let { findEntry(it, inspectionId) }
            val capture = PendingCapture(id, originalPath(id), stampedPath(id), frozen, origin, fix,
                linkedEntry, inspectionId, System.currentTimeMillis())
            val directory = storage.mediaDirectory(id)
            check(directory.mkdirs() || directory.isDirectory) { "Impossibile preparare la cartella della foto." }
            try {
                insertOrThrow("pending_capture", null, rowOf(
                    "slot" to 1, "id" to id, "original_path" to capture.originalRelativePath,
                    "stamped_path" to capture.stampedRelativePath, "parcel" to frozen?.encode(), "origin" to origin.name,
                    "selection_fix" to fix?.encode(), "entry_id" to linkedEntry, "inspection_id" to inspectionId,
                    "started_at" to capture.startedAtMillis,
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
                newId().also { id ->
                    insertEntry(id, parcel, capture.origin, capture.selectionFix, title = "", notes = "", createdAtMillis = capturedAtMillis)
                }
            }
            if (entryId != null && capture.inspectionId != null) link(capture.inspectionId, entryId)
            insertOrThrow("photos", null, rowOf(
                "id" to capture.id, "original_path" to capture.originalRelativePath, "stamped_path" to capture.stampedRelativePath,
                "captured_at" to capturedAtMillis, "notes" to notes, "parcel" to capture.parcel?.encode(), "origin" to capture.origin.name,
                "selection_fix" to capture.selectionFix?.encode(), "shot_fix" to shotFix?.encode(), "entry_id" to entryId,
                "inspection_id" to capture.inspectionId,
            ))
            delete("pending_capture", "id = ?", arrayOf(captureId))
            SurveyPhoto(capture.id, capture.originalRelativePath, capture.stampedRelativePath, capturedAtMillis, notes,
                capture.parcel, capture.origin, capture.selectionFix, shotFix, entryId, capture.inspectionId)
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

private fun SQLiteDatabase.link(inspectionId: String, entryId: String) {
    insertWithOnConflict("inspection_entries", null, rowOf("inspection_id" to inspectionId, "entry_id" to entryId), SQLiteDatabase.CONFLICT_IGNORE)
}

private fun SQLiteDatabase.scheduleRemoval(id: String) {
    insertWithOnConflict("media_cleanup", null, rowOf("id" to id), SQLiteDatabase.CONFLICT_IGNORE)
}
