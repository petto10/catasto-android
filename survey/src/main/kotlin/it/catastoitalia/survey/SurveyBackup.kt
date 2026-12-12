package it.catastoitalia.survey

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

private const val ARCHIVE_INDEX = "records.json"
private const val ARCHIVE_VERSION = 2
private const val MAX_RECORD_BYTES = 48L * 1024 * 1024
private val archiveId = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

/** Counts in a snapshot. Existing IDs are preserved during restore. */
data class SurveyBackupSummary(val entries: Int, val inspections: Int, val photos: Int, val existing: Int = 0)

private typealias BackupRow = Map<String, Any?>

private enum class ArchiveTable(
    val key: String,
    val requiredText: List<String>,
    val numbers: List<String> = emptyList(),
    val optional: List<String> = emptyList(),
) {
    ENTRIES("entries", listOf("id", "title", "notes", "parcel", "municipality_code", "source_version", "origin"),
        listOf("source_fid", "created_at"), listOf("selection_fix")),
    INSPECTIONS("inspections", listOf("id", "title", "description", "notes", "suggested_interventions"), listOf("date", "created_at"),
        listOf("operator_profile", "category_id", "category_name")),
    LINKS("inspection_entries", listOf("inspection_id", "entry_id", "notes")),
    PHOTOS("photos", listOf("id", "original_path", "stamped_path", "notes", "origin", "description"),
        listOf("captured_at", "sort_order"), listOf("parcel", "selection_fix", "shot_fix", "entry_id", "inspection_id", "operator_fix",
            "association_corrections")),
}

private class BackupRows(val rows: Map<ArchiveTable, List<BackupRow>>) {
    operator fun get(table: ArchiveTable) = rows.getValue(table)

    fun summary(existing: Int = 0) = SurveyBackupSummary(
        this[ArchiveTable.ENTRIES].size, this[ArchiveTable.INSPECTIONS].size, this[ArchiveTable.PHOTOS].size, existing,
    )

    fun externalFiles(): Set<String> = this[ArchiveTable.PHOTOS].flatMap { row ->
        listOf(row.getValue("original_path") as String, row.getValue("stamped_path") as String)
    }.toSet()
}

internal suspend fun SurveyStorage.exportBackup(destination: File) {
    val cancellation = currentCoroutineContext()
    read {
        val snapshot = readBackupRows()
        for (row in snapshot[ArchiveTable.PHOTOS]) {
            cancellation.ensureActive()
            val id = row.getValue("id") as String
            for ((key, name) in listOf("original_path" to "original.jpg", "stamped_path" to "stamped.jpg")) {
                val relative = row.getValue(key) as String
                val source = mediaFile(id, relative, "photos/$id/$name")
                require(source.isFile) { "Una fotografia archiviata non è disponibile." }
                val copy = destination.resolve(relative)
                check(copy.parentFile!!.mkdirs() || copy.parentFile!!.isDirectory)
                source.inputStream().use { input -> copy.outputStream().use { output -> input.copyTo(output) } }
            }
        }
        check(destination.isDirectory || destination.mkdirs())
        val json = JSONObject().put("version", ARCHIVE_VERSION)
        for ((table, records) in snapshot.rows) {
            json.put(table.key, JSONArray(records.map { row -> JSONObject(row) }))
        }
        val index = destination.resolve(ARCHIVE_INDEX)
        index.writeText(json.toString())
        require(index.length() <= MAX_RECORD_BYTES) { "Indice dell’archivio troppo grande." }
    }
}

internal suspend fun SurveyStorage.previewBackup(source: File): SurveyBackupSummary = withContext(Dispatchers.IO) {
    val incoming = readBackupIndex(source)
    read {
        val local = readBackupRows()
        val duplicates = ArchiveTable.entries.filter { it != ArchiveTable.LINKS }.sumOf { table ->
            val localIds = local[table].mapTo(hashSetOf()) { it.getValue("id") }
            incoming[table].count { it.getValue("id") in localIds }
        }
        incoming.summary(duplicates)
    }
}

internal suspend fun SurveyStorage.restoreBackup(source: File): SurveyBackupSummary = withContext(Dispatchers.IO) {
    val incoming = readBackupIndex(source)
    val cancellation = currentCoroutineContext()
    val copied = mutableListOf<String>()
    try {
        val (result, _) = mutate {
            val local = readBackupRows()
            val entries = importParents(ArchiveTable.ENTRIES, incoming, local)
            val inspections = importParents(ArchiveTable.INSPECTIONS, incoming, local)
            for (row in incoming[ArchiveTable.LINKS]) {
                cancellation.ensureActive()
                if (row["entry_id"] in entries.compatible && row["inspection_id"] in inspections.compatible) {
                    insertWithOnConflict(ArchiveTable.LINKS.key, null, rowValues(row), SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            val existingPhotos = local[ArchiveTable.PHOTOS].mapTo(hashSetOf()) { it.getValue("id") }
            for (row in incoming[ArchiveTable.PHOTOS]) {
                cancellation.ensureActive()
                val id = row.getValue("id") as String
                if (id in existingPhotos || (row["entry_id"] != null && row["entry_id"] !in entries.compatible) ||
                    (row["inspection_id"] != null && row["inspection_id"] !in inspections.compatible)) continue
                val media = mediaDirectory(id)
                check(!media.exists() && media.mkdirs()) { "Esiste già una cartella per la fotografia." }
                copied.add(id)
                for ((key, name) in listOf("original_path" to "original.jpg", "stamped_path" to "stamped.jpg")) {
                    val original = source.resolve(row.getValue(key) as String)
                    original.inputStream().use { input ->
                        FileOutputStream(media.resolve(name)).use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                }
                insertOrThrow(ArchiveTable.PHOTOS.key, null, rowValues(row))
            }
            val skipped = incoming[ArchiveTable.ENTRIES].size - entries.inserted +
                incoming[ArchiveTable.INSPECTIONS].size - inspections.inserted +
                incoming[ArchiveTable.PHOTOS].size - copied.size
            SurveyBackupSummary(entries.inserted, inspections.inserted, copied.size, skipped)
        }
        result
    } catch (error: Exception) {
        // A failure while publishing the new in-memory snapshot must leave committed files intact.
        withContext(NonCancellable) {
            if (copied.isNotEmpty()) runCatching {
                read {
                    for (id in copied) {
                        if (rows("SELECT id FROM photos WHERE id = ?", arrayOf(id)) { it.text("id") }.isEmpty()) {
                            mediaDirectory(id).deleteRecursively()
                        }
                    }
                }
            }
        }
        throw error
    }
}

private data class ImportedParents(val compatible: Set<Any?>, val inserted: Int)

private fun SQLiteDatabase.importParents(table: ArchiveTable, incoming: BackupRows, local: BackupRows): ImportedParents {
    val existing = local[table].associateBy { it.getValue("id") }
    val compatible = mutableSetOf<Any?>()
    var inserted = 0
    for (row in incoming[table]) {
        val id = row.getValue("id")
        val current = existing[id]
        if (current == null) {
            insertOrThrow(table.key, null, rowValues(row.filterKeys { it in columnNames(table) }))
            inserted++
        } else if (current != row) continue
        compatible.add(id)
    }
    return ImportedParents(compatible, inserted)
}

private fun SQLiteDatabase.columnNames(table: ArchiveTable) = rows("PRAGMA table_info(${table.key})") { it.text("name") }.toSet()

private fun SQLiteDatabase.readBackupRows(): BackupRows = BackupRows(ArchiveTable.entries.associateWith { table ->
    val columns = columnNames(table)
    rows("SELECT * FROM ${table.key}") { row ->
        buildMap<String, Any?> {
            table.requiredText.forEach { put(it, row.text(it)) }
            table.numbers.forEach { put(it, row.number(it)) }
            table.optional.forEach { put(it, it.takeIf { key -> key in columns }?.let(row::nullableText)) }
        }
    }
})

private fun readBackupIndex(source: File): BackupRows {
    val file = source.resolve(ARCHIVE_INDEX)
    require(file.isFile && file.length() in 1..MAX_RECORD_BYTES) { "Indice del sopralluogo non valido." }
    val json = JSONObject(file.readText())
    val version = json.getInt("version")
    require(version in 1..ARCHIVE_VERSION) { "Versione dell’archivio sopralluoghi non compatibile." }
    val snapshot = BackupRows(ArchiveTable.entries.associateWith { table ->
        val records = json.getJSONArray(table.key)
        require(records.length() <= 120_000)
        List(records.length()) { index ->
            val data = records.getJSONObject(index)
            buildMap<String, Any?> {
                val legacyText = when (table) {
                    ArchiveTable.INSPECTIONS -> "suggested_interventions"
                    ArchiveTable.LINKS -> "notes"
                    ArchiveTable.PHOTOS -> "description"
                    ArchiveTable.ENTRIES -> null
                }
                table.requiredText.forEach { key ->
                    put(key, if (version == 1 && key == legacyText) "" else data.get(key) as String)
                }
                table.numbers.forEach { key ->
                    val number = if (version == 1 && key == "sort_order") 0 else data.get(key)
                    require(number is Int || number is Long)
                    put(key, (number as Number).toLong())
                }
                table.optional.forEach { key ->
                    val legacy = version == 1 && key in setOf("operator_fix", "association_corrections")
                    put(key, if (legacy) null else data.opt(key).takeUnless { value -> value == JSONObject.NULL } as String?)
                }
            }
        }
    })
    val entries = recordIds(snapshot[ArchiveTable.ENTRIES])
    val entryParcels = snapshot[ArchiveTable.ENTRIES].associate { it.getValue("id") to it.getValue("parcel") }
    val inspections = recordIds(snapshot[ArchiveTable.INSPECTIONS])
    recordIds(snapshot[ArchiveTable.PHOTOS])
    val links = snapshot[ArchiveTable.LINKS]
    require(links.map { it["inspection_id"] to it["entry_id"] }.toSet().size == links.size)
    require(links.all { it["inspection_id"] in inspections && it["entry_id"] in entries })
    for (row in snapshot[ArchiveTable.ENTRIES] + snapshot[ArchiveTable.PHOTOS]) {
        val origin = SurveyOrigin.valueOf(row.getValue("origin") as String)
        val fix = (row["selection_fix"] as String?)?.let(::decodeFix)
        require(origin != SurveyOrigin.GPS || fix != null)
        (row["shot_fix"] as String?)?.let(::decodeFix)
        (row["parcel"] as String?)?.let { reference ->
            val parcel = decodeParcel(reference)
            if ("source_fid" in row) {
                require(parcel.sourceFid == row["source_fid"] && parcel.cadastralCode == row["municipality_code"] &&
                    parcel.sourceVersion == row["source_version"])
            }
            parcel.geometryGeoJson?.let { raw ->
                val value = JSONObject(raw)
                val geometry = if (value.getString("type") == "Feature") value.getJSONObject("geometry") else value
                require(geometry.getString("type") in setOf("Polygon", "MultiPolygon") && geometry.getJSONArray("coordinates").length() > 0)
            }
        }
    }
    for (row in snapshot[ArchiveTable.INSPECTIONS]) {
        (row["operator_profile"] as String?)?.let { JSONObject(it) }
    }
    for (row in snapshot[ArchiveTable.PHOTOS]) {
        require(row["sort_order"] as Long in 0 until Long.MAX_VALUE)
        (row["operator_fix"] as String?)?.let(::decodeFix)
        (row["association_corrections"] as String?)?.let { raw ->
            val corrections = decodeCorrections(raw)
            var previous = (row["parcel"] as String?)?.let(::decodeParcel)
            val seen = hashSetOf<String>()
            for (record in corrections) {
                require(record.previousParcel == previous && archiveId.matches(record.id) && seen.add(record.id))
                previous = record.newParcel
            }
            val target = (entryParcels[row["entry_id"]] as String?)?.let(::decodeParcel)
            require(corrections.isNotEmpty() && previous == target)
        }
        require(row["entry_id"] == null || row["entry_id"] in entries)
        require(row["inspection_id"] == null || row["inspection_id"] in inspections)
        val id = row.getValue("id")
        require(row["original_path"] == "photos/$id/original.jpg" && row["stamped_path"] == "photos/$id/stamped.jpg")
    }
    for (path in snapshot.externalFiles()) {
        val photo = source.resolve(path)
        require(photo.isFile && photo.length() >= 4) { "Fotografia mancante nel backup." }
        require(photo.inputStream().use { it.read() == 0xff && it.read() == 0xd8 }) { "Formato fotografia non valido." }
    }
    return snapshot
}

private fun recordIds(rows: List<BackupRow>): Set<String> {
    val ids = rows.mapTo(hashSetOf()) { (it.getValue("id") as String).also { id -> require(archiveId.matches(id)) } }
    require(ids.size == rows.size) { "Il backup contiene riferimenti duplicati." }
    return ids
}

private fun rowValues(row: BackupRow) = rowOf(*row.map { (key, value) -> key to value }.toTypedArray())
