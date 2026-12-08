package it.catastoitalia.app.backup

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import it.catastoitalia.app.ReportDefaultsStore
import it.catastoitalia.packages.OfflinePackages
import it.catastoitalia.packages.VerifiedBackupMaps
import it.catastoitalia.packages.validatePmtilesBackup
import it.catastoitalia.packages.verifyBackupMaps
import it.catastoitalia.survey.SurveyBackupSummary
import it.catastoitalia.survey.SurveyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

internal class AppBackup(private val context: Context) {
    private val cache = context.cacheDir.resolve("backups")
    private val settings = BackupSettings(context)
    private val survey = SurveyStore(context)
    private val report = ReportDefaultsStore(context)
    private val offline by lazy { OfflinePackages(context) }
    private val road = context.filesDir.resolve("strade.pmtiles")
    private val documentRoot = context.filesDir.resolve("documents")
    private val generated = context.cacheDir.resolve("survey-export")

    suspend fun export(destination: Uri, includeMaps: Boolean, password: CharArray?) = withContext(Dispatchers.IO) {
        val stage = newStage()
        try {
            survey.exportBackupArchive(stage.resolve("survey"))
            settings.write(stage.resolve("settings.json"))
            if (report.logo.isFile) report.logo.copyTo(stage.resolve("report-logo"))
            for (document in storedDocuments() + generated.listFiles().orEmpty().filter(::isDocument)) {
                val name = document.name.safeDocumentName()
                val snapshot = stage.resolve("document-part")
                document.copyTo(snapshot)
                val target = stage.resolve("documents/${snapshot.backupSha256()}/$name")
                if (!target.exists()) {
                    target.parentFile!!.mkdirs()
                    check(snapshot.renameTo(target))
                } else check(snapshot.delete())
            }
            if (includeMaps) {
                offline.exportBackupMaps(stage.resolve("maps"))
                if (road.isFile) road.copyTo(stage.resolve("maps/strade.pmtiles"))
            }
            requireNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { stream ->
                val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
                writeBackupZip(stage, stream, password, version)
            }
        } finally {
            stage.deleteRecursively()
        }
    }

    suspend fun encrypted(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        requireNotNull(context.contentResolver.openInputStream(uri)).use(::isEncryptedBackup)
    }

    suspend fun preview(uri: Uri, password: CharArray?): BackupPreview = withContext(Dispatchers.IO) {
        val stage = newStage()
        var keep = false
        try {
            val manifest = requireNotNull(context.contentResolver.openInputStream(uri)).use { readBackupZip(it, stage, password) }
            val content = survey.previewBackupArchive(stage.resolve("survey"))
            val localSettings = settings.read(stage.resolve("settings.json"))
            val maps = verifyBackupMaps(stage.resolve("maps"))
            val road = stage.resolve("maps/strade.pmtiles").takeIf(File::isFile)?.also(::validatePmtilesBackup)
            val logo = stage.resolve("report-logo").takeIf(File::isFile)?.also(::verifyLogo)
            val documents = manifest.files.values.filter { it.path.startsWith("documents/") }.onEach {
                require(it.path.split('/')[1] == it.sha256)
            }.map { stage.resolve(it.path) }
            BackupPreview(stage, manifest, content, localSettings, maps, road, logo, documents).also { keep = true }
        } finally {
            if (!keep) stage.deleteRecursively()
        }
    }

    suspend fun restore(preview: BackupPreview, includeMaps: Boolean): BackupRestored = withContext(Dispatchers.IO + NonCancellable) {
        // All streams, archive rows and optional maps were checked before the user confirmed.
        val result = survey.restoreBackupArchive(preview.stage.resolve("survey"))
        val documentCount = preview.documents.count { file ->
            val destination = documentRoot.resolve("${file.parentFile!!.name}/${file.name}")
            installMissing(file, destination)
        }
        preview.logo?.let { if (installMissing(it, report.logo)) report.clearImportedLogoRights() }
        preview.settings?.let(settings::merge)
        var maps = 0
        var skippedMaps = 0
        if (includeMaps) {
            val restored = offline.restoreBackupMaps(preview.maps)
            maps = restored.municipalities + restored.gpsCatalogs
            skippedMaps = restored.skipped
            preview.road?.let { if (installMissing(it, road)) maps++ else skippedMaps++ }
        }
        BackupRestored(result, documentCount, maps, skippedMaps)
    }

    fun storedDocuments(): List<File> = documentRoot.listFiles().orEmpty().flatMap { parent ->
        parent.listFiles().orEmpty().filter(::isDocument)
    }.sortedBy(File::getName)

    suspend fun copyDocument(file: File, destination: Uri) = withContext(Dispatchers.IO) {
        require(file in storedDocuments())
        requireNotNull(context.contentResolver.openOutputStream(destination, "wt")).use { output ->
            file.inputStream().use { it.copyTo(output) }
        }
    }

    private fun newStage(): File {
        check(cache.isDirectory || cache.mkdirs())
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        for (old in cache.listFiles().orEmpty()) {
            if (old.name.startsWith("stage-") && old.lastModified() in 1 until cutoff) old.deleteRecursively()
        }
        return kotlin.io.path.createTempDirectory(cache.toPath(), "stage-").toFile()
    }
}

internal data class BackupPreview(
    val stage: File,
    val manifest: BackupManifest,
    val content: SurveyBackupSummary,
    val settings: JSONObject?,
    val maps: VerifiedBackupMaps,
    val road: File?,
    val logo: File?,
    val documents: List<File>,
) {
    val mapCount get() = maps.count + if (road != null) 1 else 0
}

internal data class BackupRestored(val content: SurveyBackupSummary, val documents: Int, val maps: Int, val skippedMaps: Int)

private fun verifyLogo(file: File) {
    require(file.length() in 1..8_000_000L)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    require(bounds.outWidth in 1..8_192 && bounds.outHeight in 1..8_192)
}

private val documentTypes = setOf("pdf", "docx", "zip", "geojson", "kml", "gpx")
private fun isDocument(file: File) = file.isFile && file.length() > 0 && file.extension.lowercase() in documentTypes
private fun String.safeDocumentName(): String {
    val name = substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9_.-]"), "_")
        .trimStart('.', '-').take(138).ifBlank { "documento" }
    return "$name.${substringAfterLast('.').lowercase()}"
}

/** A same-directory hard link publishes only a completed file and can never overwrite one. */
private fun installMissing(source: File, destination: File): Boolean {
    if (destination.exists()) return false
    val parent = checkNotNull(destination.parentFile)
    check(parent.isDirectory || parent.mkdirs())
    val temporary = File.createTempFile("restore-", ".tmp", parent)
    try {
        source.inputStream().use { input -> FileOutputStream(temporary).use { output ->
            input.copyTo(output)
            output.fd.sync()
        } }
        Os.link(temporary.path, destination.path)
        return true
    } catch (error: ErrnoException) {
        if (error.errno == OsConstants.EEXIST) return false
        throw error
    } finally {
        temporary.delete()
    }
}
