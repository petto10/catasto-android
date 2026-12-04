package it.catastoitalia.packages

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

private val municipalFiles = setOf("catasto.gpkg", "catasto.pmtiles", "pacchetto.json", "DATA-LICENSE.md")
private val pmtilesSignature = byteArrayOf(80, 77, 84, 105, 108, 101, 115, 3)

internal class PackageInstaller(private val store: PackageStore, private val transfer: AssetTransfer) {
    suspend fun install(
        plan: DownloadPlan,
        target: DownloadTarget,
        requireInstalled: Boolean,
        onProgress: suspend (Long) -> Unit,
    ) {
        val directory = store.transferDirectory(target)
        directory.mkdirs()
        var completed = 0L
        for (step in plan.steps) {
            currentCoroutineContext().ensureActive()
            val digest = when (step) {
                is DownloadStep.Municipality -> step.municipality.archive.sha256
                is DownloadStep.Area -> step.archive.sha256
                is DownloadStep.Gps -> step.catalog.asset.sha256
            }
            // Old partial assets are never reused for a different version.
            val work = directory.resolve(digest).apply { mkdirs() }
            for (staging in work.listFiles().orEmpty().filter { it.name.startsWith("stage-") }) staging.deleteRecursively()
            when (step) {
                is DownloadStep.Municipality -> {
                    val municipality = step.municipality
                    if (store.installedVersion(municipality.id) != municipality.packageVersion) {
                        val archive = transfer.fetchArchive(municipality.archive, work) { onProgress(completed + it) }
                        installMunicipality(archive, municipality, work, requireInstalled)
                    }
                }
                is DownloadStep.Area -> {
                    val archive = transfer.fetchArchive(step.archive, work) { onProgress(completed + it) }
                    installArea(archive, step, work)
                }
                is DownloadStep.Gps -> {
                    val file = transfer.fetchAsset(step.catalog.asset, work) { onProgress(completed + it) }
                    installGps(file, step, work)
                }
            }
            work.deleteRecursively()
            completed += step.bytes
            onProgress(completed)
        }
        directory.deleteRecursively()
    }

    private suspend fun installArea(file: File, step: DownloadStep.Area, work: File) {
        val expected = step.members.associateBy { it.archive.assets.singleOrNull()?.name ?: invalidArea() }
        ZipFile(file).use { zip ->
            val entries = zip.entries().toList()
            if (entries.size != expected.size || entries.map { it.name }.toSet() != expected.keys || entries.any { it.isDirectory }) invalidArea()
            for (municipality in step.pending) {
                currentCoroutineContext().ensureActive()
                if (store.installedVersion(municipality.id) == municipality.packageVersion) continue
                val name = municipality.archive.assets.single().name
                val entry = zip.getEntry(name) ?: invalidArea()
                val local = work.resolve(name)
                try {
                    extract(zip, entry, local, municipality.downloadBytes, exact = true)
                    verifyFile(local, municipality.downloadBytes, municipality.archive.sha256)
                    installMunicipality(local, municipality, work, requireInstalled = false)
                } finally {
                    local.delete()
                }
            }
        }
    }

    private suspend fun installMunicipality(file: File, municipality: CatalogMunicipality, work: File, requireInstalled: Boolean) {
        val stage = work.resolve("stage-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries().toList()
                if (entries.size != municipalFiles.size || entries.map { it.name }.toSet() != municipalFiles || entries.any { it.isDirectory }) {
                    throw InvalidPackage("File inattesi nel pacchetto di ${municipality.name}.")
                }
                val sizes = mapOf("catasto.gpkg" to municipality.geopackageBytes, "catasto.pmtiles" to municipality.pmtilesBytes)
                for ((name, size) in sizes) extract(zip, zip.getEntry(name), stage.resolve(name), size, exact = true)
                for (name in listOf("pacchetto.json", "DATA-LICENSE.md")) {
                    extract(zip, zip.getEntry(name), stage.resolve(name), PACKAGE_METADATA_BYTES, exact = false)
                }
            }
            val metadata = JSONObject(stage.resolve("pacchetto.json").readText())
            if (!matches(metadata, municipality)) throw InvalidPackage("Metadati incoerenti per ${municipality.name}.")
            val map = stage.resolve("catasto.pmtiles")
            if (!map.inputStream().use { input -> pmtilesSignature.all { input.read() == it.toInt() } }) {
                throw InvalidPackage("Archivio PMTiles v3 non valido per ${municipality.name}.")
            }
            validateSqlite(stage.resolve("catasto.gpkg"), setOf("gpkg_contents", "gpkg_spatial_ref_sys", "particelle", "fogli", "rtree_particelle_geom"))
            currentCoroutineContext().ensureActive()
            store.installMunicipality(municipality, stage, requireInstalled)
        } finally {
            stage.deleteRecursively()
        }
    }

    private suspend fun installGps(file: File, step: DownloadStep.Gps, work: File) {
        val stage = work.resolve("stage-${UUID.randomUUID()}").apply { mkdirs() }
        try {
            validateSqlite(file, setOf("municipalities", "municipality_rtree"))
            currentCoroutineContext().ensureActive()
            moveAtomically(file, stage.resolve("catalog.sqlite"))
            store.installGps(step.region, step.catalog, stage)
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun matches(metadata: JSONObject, municipality: CatalogMunicipality): Boolean {
        val fixture = metadata.getJSONObject("size_bytes")
        return metadata.getString("cadastral_code") == municipality.id.code &&
            metadata.getString("region") == municipality.id.region &&
            metadata.getString("area_code") == municipality.id.area &&
            metadata.getString("content_sha256") == municipality.contentSha256 &&
            metadata.getString("build_revision") == municipality.buildRevision &&
            metadata.getString("source_sha256").let { it.length == 64 } &&
            metadata.getJSONObject("license").getString("id") == "CC-BY-4.0" &&
            fixture.getLong("catasto.gpkg") == municipality.geopackageBytes &&
            fixture.getLong("catasto.pmtiles") == municipality.pmtilesBytes
    }

    private suspend fun extract(zip: ZipFile, entry: ZipEntry, destination: File, allowedBytes: Long, exact: Boolean) {
        val bytes = entry.size
        if (bytes <= 0 || bytes > allowedBytes || (exact && bytes != allowedBytes)) {
            throw InvalidPackage("Dimensione ZIP inattesa per ${entry.name}.")
        }
        val crc = CRC32()
        zip.getInputStream(entry).buffered().use { input ->
            FileOutputStream(destination).use { output ->
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                var copied = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    copied += count
                    if (copied > bytes) throw InvalidPackage("File ZIP più grande della dimensione attesa.")
                    crc.update(buffer, 0, count)
                    output.write(buffer, 0, count)
                }
                if (copied != bytes) throw EOFException("File ZIP incompleto.")
                if (crc.value != entry.crc) throw InvalidPackage("CRC ZIP non valido per ${entry.name}.")
                output.fd.sync()
            }
        }
    }

    private fun invalidArea(): Nothing = throw InvalidPackage("Contenuto inatteso nell'aggregato territoriale.")
}
