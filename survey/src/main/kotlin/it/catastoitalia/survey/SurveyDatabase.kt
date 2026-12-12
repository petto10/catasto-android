package it.catastoitalia.survey

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

internal class SurveyDatabase(context: Context, databaseFile: File) : SQLiteOpenHelper(context, databaseFile.absolutePath, null, 3) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE entries (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                notes TEXT NOT NULL,
                parcel TEXT NOT NULL,
                municipality_code TEXT NOT NULL,
                source_version TEXT NOT NULL,
                source_fid INTEGER NOT NULL,
                origin TEXT NOT NULL,
                selection_fix TEXT,
                created_at INTEGER NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX entries_source ON entries(municipality_code, source_version, source_fid, created_at)")
        db.execSQL("""
            CREATE TABLE inspections (
                id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                description TEXT NOT NULL,
                date INTEGER NOT NULL,
                notes TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                operator_profile TEXT,
                category_id TEXT,
                category_name TEXT,
                suggested_interventions TEXT NOT NULL DEFAULT ''
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE inspection_entries (
                inspection_id TEXT NOT NULL REFERENCES inspections(id) ON DELETE CASCADE,
                entry_id TEXT NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
                notes TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (inspection_id, entry_id)
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX inspection_entries_entry ON inspection_entries(entry_id)")
        db.execSQL("""
            CREATE TABLE photos (
                id TEXT PRIMARY KEY NOT NULL,
                original_path TEXT NOT NULL,
                stamped_path TEXT NOT NULL,
                captured_at INTEGER NOT NULL,
                notes TEXT NOT NULL,
                parcel TEXT,
                origin TEXT NOT NULL,
                selection_fix TEXT,
                shot_fix TEXT,
                operator_fix TEXT,
                description TEXT NOT NULL DEFAULT '',
                sort_order INTEGER NOT NULL DEFAULT 0,
                association_corrections TEXT,
                entry_id TEXT REFERENCES entries(id) ON DELETE CASCADE,
                inspection_id TEXT REFERENCES inspections(id) ON DELETE SET NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX photos_entry ON photos(entry_id)")
        db.execSQL("CREATE INDEX photos_inspection ON photos(inspection_id)")
        db.execSQL("""
            CREATE TABLE pending_capture (
                slot INTEGER PRIMARY KEY CHECK (slot = 1),
                id TEXT NOT NULL,
                original_path TEXT NOT NULL,
                stamped_path TEXT NOT NULL,
                parcel TEXT,
                origin TEXT NOT NULL,
                selection_fix TEXT,
                entry_id TEXT REFERENCES entries(id) ON DELETE CASCADE,
                inspection_id TEXT REFERENCES inspections(id) ON DELETE CASCADE,
                started_at INTEGER NOT NULL,
                operator_fix TEXT
            )
        """.trimIndent())
        db.execSQL("CREATE TABLE media_cleanup (id TEXT PRIMARY KEY NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1 until newVersion && newVersion == 3) { "Migrazione archivio sopralluoghi mancante da $oldVersion a $newVersion" }
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE inspections ADD COLUMN operator_profile TEXT")
            db.execSQL("ALTER TABLE inspections ADD COLUMN category_id TEXT")
            db.execSQL("ALTER TABLE inspections ADD COLUMN category_name TEXT")
        }
        db.execSQL("ALTER TABLE inspections ADD COLUMN suggested_interventions TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE inspection_entries ADD COLUMN notes TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE photos ADD COLUMN operator_fix TEXT")
        db.execSQL("ALTER TABLE photos ADD COLUMN description TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE photos ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE photos ADD COLUMN association_corrections TEXT")
        db.execSQL("ALTER TABLE pending_capture ADD COLUMN operator_fix TEXT")
    }
}

internal inline fun <T> SQLiteDatabase.transaction(block: SQLiteDatabase.() -> T): T {
    beginTransaction()
    return try {
        val result = block()
        setTransactionSuccessful()
        result
    } finally {
        endTransaction()
    }
}

internal inline fun <T> SQLiteDatabase.rows(
    sql: String,
    values: Array<String> = emptyArray(),
    crossinline decode: (Cursor) -> T,
): List<T> = rawQuery(sql, values).use { cursor ->
    buildList { while (cursor.moveToNext()) add(decode(cursor)) }
}

internal fun Cursor.text(key: String) = getString(getColumnIndexOrThrow(key))!!
internal fun Cursor.nullableText(key: String): String? = getString(getColumnIndexOrThrow(key))
internal fun Cursor.number(key: String) = getLong(getColumnIndexOrThrow(key))
internal fun Cursor.parcel(): SurveyParcel? = nullableText("parcel")?.let(::decodeParcel)
internal fun Cursor.origin(): SurveyOrigin = SurveyOrigin.valueOf(text("origin"))
internal fun Cursor.fix(key: String): SurveyFix? = nullableText(key)?.let(::decodeFix)

internal fun rowOf(vararg columns: Pair<String, Any?>): ContentValues = ContentValues().apply {
    for ((key, value) in columns) {
        when (value) {
            null -> putNull(key)
            is String -> put(key, value)
            is Long -> put(key, value)
            is Int -> put(key, value)
            else -> error("Tipo SQLite non supportato")
        }
    }
}

internal fun SQLiteDatabase.readPending(): PendingCapture? = rows("SELECT * FROM pending_capture WHERE slot = 1") {
    PendingCapture(
        id = it.text("id"),
        originalRelativePath = it.text("original_path"),
        stampedRelativePath = it.text("stamped_path"),
        parcel = it.parcel(),
        origin = it.origin(),
        selectionFix = it.fix("selection_fix"),
        entryId = it.nullableText("entry_id"),
        inspectionId = it.nullableText("inspection_id"),
        startedAtMillis = it.number("started_at"),
        operatorFix = it.fix("operator_fix"),
    )
}.singleOrNull()

internal fun SQLiteDatabase.readArchive(): SurveyArchive {
    val links = rows("SELECT entry_id, inspection_id, notes FROM inspection_entries") {
        Triple(it.text("entry_id"), it.text("inspection_id"), it.text("notes"))
    }.groupBy({ it.first }, { it.second to it.third })
    val photos = rows("SELECT * FROM photos ORDER BY sort_order, captured_at DESC, id") {
        SurveyPhoto(
            id = it.text("id"),
            originalRelativePath = it.text("original_path"),
            stampedRelativePath = it.text("stamped_path"),
            capturedAtMillis = it.number("captured_at"),
            notes = it.text("notes"),
            parcel = it.parcel(),
            origin = it.origin(),
            selectionFix = it.fix("selection_fix"),
            shotFix = it.fix("shot_fix"),
            entryId = it.nullableText("entry_id"),
            inspectionId = it.nullableText("inspection_id"),
            operatorFix = it.fix("operator_fix"),
            description = it.text("description"),
            sortOrder = it.number("sort_order"),
            associationCorrections = it.nullableText("association_corrections")?.let(::decodeCorrections).orEmpty(),
        )
    }
    val photosByEntry = photos.groupBy { it.entryId }
    val photosByInspection = photos.groupBy { it.inspectionId }
    val entries = rows("SELECT * FROM entries ORDER BY created_at DESC, id") {
        val id = it.text("id")
        SurveyEntry(
            id = id,
            title = it.text("title"),
            notes = it.text("notes"),
            parcel = requireNotNull(it.parcel()),
            origin = it.origin(),
            fix = it.fix("selection_fix"),
            createdAtMillis = it.number("created_at"),
            inspectionIds = links[id].orEmpty().mapTo(linkedSetOf()) { it.first },
            photos = photosByEntry[id].orEmpty(),
        )
    }
    val entriesByInspection = entries.flatMap { entry -> entry.inspectionIds.map { it to entry } }
        .groupBy({ it.first }, { it.second })
    val inspections = rows("SELECT * FROM inspections ORDER BY date DESC, created_at DESC, id") {
        val id = it.text("id")
        val linkedEntries = entriesByInspection[id].orEmpty().map { entry ->
            entry.copy(
                photos = entry.photos.filter { photo -> photo.inspectionId == null || photo.inspectionId == id },
                inspectionNotes = links[entry.id]?.firstOrNull { link -> link.first == id }?.second,
            )
        }
        val linkedPhotos = linkedEntries.flatMap(SurveyEntry::photos)
        SurveyInspection(
            id = id,
            title = it.text("title"),
            description = it.text("description"),
            dateMillis = it.number("date"),
            notes = it.text("notes"),
            createdAtMillis = it.number("created_at"),
            entries = linkedEntries,
            photos = (photosByInspection[id].orEmpty() + linkedPhotos).distinctBy(SurveyPhoto::id)
                .sortedWith(compareBy(SurveyPhoto::sortOrder).thenByDescending(SurveyPhoto::capturedAtMillis).thenBy(SurveyPhoto::id)),
            category = it.nullableText("category_id")?.let { categoryId ->
                it.nullableText("category_name")?.let { name -> InspectionCategory(categoryId, name) }
            },
            operator = it.nullableText("operator_profile")?.let(::decodeOperatorProfile),
            suggestedInterventions = it.text("suggested_interventions"),
        )
    }
    return SurveyArchive(entries, inspections)
}
