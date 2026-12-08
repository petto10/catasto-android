package it.catastoitalia.app.backup

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val INDEX_NAME = "manifest.json"
private const val FORMAT_NAME = "it.catastoitalia.backup"
private const val FORMAT_VERSION = 1
private const val MAX_FILES = 100_000
private const val MAX_BYTES = 32L * 1024 * 1024 * 1024
private const val MAX_INDEX = 18 * 1024 * 1024
private const val ROOM_FOR_RESTORE = 16L * 1024 * 1024
private const val BUFFER_SIZE = 64 * 1024
private val shaPattern = Regex("[a-f0-9]{64}")
private const val ID = "[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}"
private const val REGION = "[a-z0-9][a-z0-9_-]{0,62}"
private val mediaPattern = Regex("survey/photos/$ID/(?:original|stamped)\\.jpg")
private val documentPattern = Regex("documents/[a-f0-9]{64}/[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,139}\\.(?:pdf|docx|zip|geojson|kml|gpx)")
private val municipalFile = Regex("maps/packages/$REGION/[A-Z0-9][A-Z0-9_-]{0,15}/[A-Z][0-9]{3}/(?:meta\\.json|catasto\\.gpkg|catasto\\.pmtiles|pacchetto\\.json|DATA-LICENSE\\.md)")
private val gpsFile = Regex("maps/gps/$REGION/(?:meta\\.json|catalog\\.sqlite)")

internal fun allowedBackupFile(path: String): Boolean = path in setOf(
    "survey/records.json", "settings.json", "report-logo", "maps/strade.pmtiles",
) || mediaPattern.matches(path) || documentPattern.matches(path) || municipalFile.matches(path) || gpsFile.matches(path)

internal suspend fun writeBackupZip(source: File, output: OutputStream, password: CharArray?, applicationVersion: String) {
    val cancellation = currentCoroutineContext()
    val paths = source.walkTopDown().filter(File::isFile).map { it.relativeTo(source).invariantSeparatorsPath }.sorted().toList()
    require(paths.size in 1..MAX_FILES && paths.all(::allowedBackupFile)) { "Troppi file o struttura del backup non valida." }
    require("survey/records.json" in paths)
    val index = paths.map { path ->
        val file = source.resolve(path)
        cancellation.ensureActive()
        require(file.length() in 1..MAX_BYTES)
        BackupFile(path, file.length(), file.backupSha256 { cancellation.ensureActive() })
    }
    require(index.sumOf(BackupFile::size) <= MAX_BYTES)
    val manifest = JSONObject().put("format", FORMAT_NAME).put("version", FORMAT_VERSION)
        .put("app_version", applicationVersion).put("created_at", System.currentTimeMillis())
        .put("files", JSONArray(index.map { item ->
            JSONObject().put("path", item.path).put("size", item.size).put("sha256", item.sha256)
        })).toString().toByteArray(Charsets.UTF_8)
    require(manifest.size <= MAX_INDEX)
    val protected = password?.let { EncryptedBackupOutput(output, it) } ?: output
    ZipOutputStream(protected.buffered()).use { zip ->
        zip.setLevel(Deflater.BEST_SPEED)
        zip.putNextEntry(ZipEntry(INDEX_NAME))
        zip.write(manifest)
        zip.closeEntry()
        val bytes = ByteArray(BUFFER_SIZE)
        for (item in index) {
            cancellation.ensureActive()
            zip.putNextEntry(ZipEntry(item.path))
            source.resolve(item.path).inputStream().use { input ->
                while (true) {
                    cancellation.ensureActive()
                    val count = input.read(bytes)
                    if (count < 0) break
                    zip.write(bytes, 0, count)
                }
            }
            zip.closeEntry()
        }
    }
}

internal suspend fun readBackupZip(input: InputStream, destination: File, password: CharArray?): BackupManifest {
    val cancellation = currentCoroutineContext()
    val protected = password?.let { EncryptedBackupInput(input, it) }
    ZipInputStream((protected ?: input).buffered()).use { zip ->
        require(zip.nextEntry?.name == INDEX_NAME) { "Manifesto del backup mancante." }
        val raw = ByteArrayOutputStream()
        val bytes = ByteArray(BUFFER_SIZE)
        while (true) {
            val count = zip.read(bytes)
            if (count < 0) break
            require(raw.size() + count <= MAX_INDEX) { "Manifesto del backup troppo grande." }
            raw.write(bytes, 0, count)
        }
        val index = parseBackupManifest(raw.toString(Charsets.UTF_8.name()))
        check(destination.usableSpace >= index.files.values.sumOf(BackupFile::size) + ROOM_FOR_RESTORE) {
            "Spazio insufficiente per esaminare il backup."
        }
        val seen = hashSetOf<String>()
        while (true) {
            cancellation.ensureActive()
            val member = zip.nextEntry ?: break
            val item = requireNotNull(index.files[member.name]) { "Il backup contiene file inattesi." }
            require(!member.isDirectory && seen.add(member.name)) { "Il backup contiene un percorso duplicato." }
            val file = destination.resolve(item.path)
            check(file.parentFile!!.mkdirs() || file.parentFile!!.isDirectory)
            val hash = MessageDigest.getInstance("SHA-256")
            var size = 0L
            file.outputStream().buffered().use { stream ->
                while (true) {
                    cancellation.ensureActive()
                    val count = zip.read(bytes)
                    if (count < 0) break
                    size += count
                    require(size <= item.size) { "Le dimensioni di un file non coincidono con il manifesto." }
                    hash.update(bytes, 0, count)
                    stream.write(bytes, 0, count)
                }
            }
            require(size == item.size && hash.digest().backupHex() == item.sha256) { "Controllo di integrità non superato." }
        }
        require(seen.size == index.files.size) { "Il backup è incompleto." }
        protected?.verifyEnd()
        return index
    }
}

internal data class BackupFile(val path: String, val size: Long, val sha256: String)

internal data class BackupManifest(val applicationVersion: String, val createdAt: Long, val files: Map<String, BackupFile>)

internal fun parseBackupManifest(text: String): BackupManifest {
    val manifest = JSONObject(text)
    require(manifest.getString("format") == FORMAT_NAME && manifest.getInt("version") == FORMAT_VERSION) {
        "Versione del backup non compatibile."
    }
    val files = manifest.getJSONArray("files")
    require(files.length() in 1..MAX_FILES)
    val contents = linkedMapOf<String, BackupFile>()
    var size = 0L
    for (index in 0 until files.length()) {
        val record = files.getJSONObject(index)
        val item = BackupFile(record.getString("path"), record.getLong("size"), record.getString("sha256"))
        require(allowedBackupFile(item.path) && item.size in 1..MAX_BYTES && shaPattern.matches(item.sha256))
        require(contents.put(item.path, item) == null)
        size += item.size
        require(size <= MAX_BYTES)
    }
    require("survey/records.json" in contents)
    return BackupManifest(manifest.getString("app_version").take(32), manifest.getLong("created_at"), contents)
}

internal fun File.backupSha256(yieldPoint: () -> Unit = {}): String {
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(inputStream().buffered(), digest).use { stream ->
        val buffer = ByteArray(BUFFER_SIZE)
        while (stream.read(buffer) >= 0) yieldPoint()
    }
    return digest.digest().backupHex()
}

private fun ByteArray.backupHex(): String = joinToString("") { "%02x".format(it) }
