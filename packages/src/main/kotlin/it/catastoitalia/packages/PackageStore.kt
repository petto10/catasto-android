package it.catastoitalia.packages

import android.content.Context
import android.os.StatFs
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val objectIdPattern = Regex("[a-f0-9-]{36}")

internal class PackageStore(context: Context) {
    private val root = context.filesDir.resolve("catasto").apply { mkdirs() }
    private val municipalityRoot = root.resolve("packages")
    private val gpsRoot = root.resolve("gps")
    private val transferRoot = root.resolve("transfers")
    private val manifestFile = root.resolve("manifest.json")
    private val manifestLock = Mutex()
    private val storageLock = Any()
    private val transferLocks = ConcurrentHashMap<DownloadTarget, Mutex>()
    private val initialized = CompletableDeferred<Unit>()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val commandLock = Mutex()
    val catalog = MutableStateFlow<PackageCatalog?>(null)
    val installed = MutableStateFlow<List<InstalledMunicipality>>(emptyList())
    val gpsCatalogs = MutableStateFlow<List<InstalledGpsCatalog>>(emptyList())
    val preferences = context.getSharedPreferences("catasto_transfer", Context.MODE_PRIVATE)
    val stopReasons = MutableStateFlow(emptyMap<DownloadTarget, String>())

    init {
        scope.launch {
            try {
                manifestLock.withLock {
                    if (catalog.value == null && manifestFile.isFile) {
                        catalog.value = runCatching { ManifestParser.parse(manifestFile.readText()) }.getOrNull()
                    }
                }
                synchronized(storageLock) {
                    root.resolve("trash").deleteRecursively()
                    installed.value = readMunicipalities()
                    gpsCatalogs.value = readGpsCatalogs()
                }
                stopReasons.value = preferences.all.mapNotNull { (key, value) ->
                    if (key.startsWith(STOP_PREFIX) && value is String) {
                        runCatching { DownloadTarget.fromKey(key.removePrefix(STOP_PREFIX)) to value }.getOrNull()
                    } else null
                }.toMap()
            } finally {
                initialized.complete(Unit)
            }
        }
    }

    suspend fun ready() = initialized.await()

    suspend fun refreshManifest(transfer: AssetTransfer): PackageCatalog {
        ready()
        return manifestLock.withLock {
            val text = transfer.fetchManifest()
            val next = ManifestParser.parse(text)
            atomicWrite(manifestFile, text)
            catalog.value = next
            next
        }
    }

    fun setStopReason(target: DownloadTarget, reason: String?) {
        val update = preferences.edit()
        val key = STOP_PREFIX + target.key
        if (reason == null) {
            update.remove(key)
            stopReasons.value = stopReasons.value - target
        } else {
            update.putString(key, reason)
            stopReasons.value = stopReasons.value + (target to reason)
        }
        update.apply()
    }

    fun plan(catalog: PackageCatalog, target: DownloadTarget): DownloadPlan? = catalog.plan(
        target,
        installed.value.associate { it.id to it.version },
        gpsCatalogs.value.associate { it.region to it.version },
    )

    fun availableBytes(): Long = StatFs(root.absolutePath).availableBytes

    fun requiredBytes(target: DownloadTarget, plan: DownloadPlan): Long {
        val transfer = transferDirectory(target)
        if (!transfer.isDirectory) return plan.requiredBytes
        return plan.remainingSpace { step ->
            val work = transfer.resolve(step.checksum)
            step.assets.sumOf { asset ->
                val complete = work.resolve(asset.name)
                if (complete.length() == asset.sizeBytes) asset.sizeBytes else {
                    work.resolve("${asset.name}.partial").length().takeIf { it <= asset.sizeBytes } ?: 0L
                }
            }
        }
    }

    fun transferLock(target: DownloadTarget): Mutex = transferLocks.computeIfAbsent(target) { Mutex() }

    fun transferDirectory(target: DownloadTarget): File = transferRoot.resolve(target.key.replace(':', '.'))

    fun installedVersion(id: MunicipalityId): String? = installed.value.firstOrNull { it.id == id }?.version

    fun stagedTargets(): List<DownloadTarget> = transferRoot.listFiles().orEmpty().mapNotNull { directory ->
        runCatching { DownloadTarget.fromKey(directory.name.replace('.', ':')) }.getOrNull()
    }

    fun delete(target: DownloadTarget) {
        val deleted = synchronized(storageLock) {
            val home = if (target.gpsCatalog) gpsRoot.resolve(target.region) else
                listOfNotNull(target.region, target.area, target.municipality).fold(municipalityRoot, File::resolve)
            if (!home.exists()) return
            val trash = root.resolve("trash").apply { mkdirs() }
            val destination = trash.resolve(UUID.randomUUID().toString())
            moveAtomically(home, destination)
            if (target.gpsCatalog) {
                gpsCatalogs.value = gpsCatalogs.value.filterNot { it.region == target.region }
            } else {
                installed.value = installed.value.filterNot { target.contains(DownloadTarget(it.id)) }
            }
            destination
        }
        if (!deleted.deleteRecursively()) throw InvalidPackage("Eliminazione dei dati locali incompleta.")
    }

    fun installMunicipality(municipality: CatalogMunicipality, stage: File, requireInstalled: Boolean) {
        synchronized(storageLock) {
            val current = installedVersion(municipality.id)
            if (current == municipality.packageVersion || (requireInstalled && current == null)) return
            val currentManifest = catalog.value?.regions?.firstOrNull { it.key == municipality.id.region }
                ?.areas?.firstOrNull { it.code == municipality.id.area }
                ?.municipalities?.firstOrNull { it.id.code == municipality.id.code }
            if (currentManifest?.packageVersion != municipality.packageVersion) {
                throw TransferRejected("Il catalogo è cambiato. Riprendi il download per usare la nuova versione.")
            }
            val pointer = JSONObject()
                .put("version", municipality.packageVersion)
                .put("name", municipality.name)
                .put("bbox", municipality.bounds.toJson())
                .put("built_at", municipality.builtAt)
                .put("source_date", municipality.sourceDate)
                .put("province_code", municipality.provinceCode)
            val home = municipalityHome(municipality.id)
            activate(home, stage, pointer)
            val installedMunicipality = readMunicipality(home, municipality.id)!!
            installed.value = (installed.value.filterNot { it.id == municipality.id } + installedMunicipality)
                .sortedBy { it.name }
        }
    }

    fun installGps(region: CatalogRegion, next: CatalogGps, stage: File) {
        synchronized(storageLock) {
            if (gpsCatalogs.value.any { it.region == region.key && it.version == next.version }) return
            val currentRegion = catalog.value?.regions?.firstOrNull { it.key == region.key }
            if (currentRegion?.gpsCatalog?.version != next.version) {
                throw TransferRejected("Il catalogo GPS è cambiato. Riprendi il download per usare la nuova versione.")
            }
            val pointer = JSONObject()
                .put("version", next.version)
                .put("name", region.name)
                .put("bbox", next.bounds.toJson())
                .put("built_at", next.builtAt)
            val home = gpsRoot.resolve(region.key)
            activate(home, stage, pointer)
            val installedCatalog = readGpsCatalog(home)!!
            gpsCatalogs.value = (gpsCatalogs.value.filterNot { it.region == region.key } + installedCatalog)
                .sortedBy { it.name }
        }
    }

    private fun activate(home: File, stage: File, pointer: JSONObject) {
        val pointerFile = home.resolve("current.json")
        val previous = runCatching { readPointer(home)?.nullableString("object_id") }.getOrNull()
        val objectId = UUID.randomUUID().toString()
        val versions = home.resolve("versions").apply { mkdirs() }
        val next = versions.resolve(objectId)
        moveAtomically(stage, next)
        try {
            pointer.put("object_id", objectId)
            atomicWrite(pointerFile, pointer.toString())
        } catch (error: Exception) {
            next.deleteRecursively()
            throw error
        }
        // Keep one previous generation available while existing readers switch to the new files.
        for (old in versions.listFiles().orEmpty()) {
            if (old.name != objectId && old.name != previous && objectIdPattern.matches(old.name)) old.deleteRecursively()
        }
    }

    private fun municipalityHome(id: MunicipalityId): File = municipalityRoot.resolve(id.region).resolve(id.area).resolve(id.code)

    fun backupMaps(destination: File) = synchronized(storageLock) {
        for (municipality in installed.value) {
            val id = municipality.id
            val output = destination.resolve("packages/${id.region}/${id.area}/${id.code}").apply { mkdirs() }
            val source = checkNotNull(municipality.gpkg.parentFile)
            for (name in listOf("catasto.gpkg", "catasto.pmtiles", "pacchetto.json", "DATA-LICENSE.md")) {
                source.resolve(name).copyTo(output.resolve(name))
            }
            output.resolve("meta.json").writeText(backupMapMetadata(municipality.name, municipality.version,
                municipality.bounds, municipality.builtAt).put("source_date", municipality.sourceDate)
                .put("province_code", municipality.provinceCode).toString())
        }
        for (gps in gpsCatalogs.value) {
            val output = destination.resolve("gps/${gps.region}").apply { mkdirs() }
            gps.database.copyTo(output.resolve("catalog.sqlite"))
            output.resolve("meta.json").writeText(backupMapMetadata(gps.name, gps.version, gps.bounds, gps.builtAt).toString())
        }
    }

    fun restoreMaps(backup: VerifiedBackupMaps): BackupMapRestore = synchronized(storageLock) {
        val municipalities = backup.municipalities.filter { (id, _, _) ->
            installed.value.none { it.id == id } && !municipalityHome(id).resolve("current.json").exists()
        }
        val gps = backup.gps.filter { (region, _, _) ->
            gpsCatalogs.value.none { it.region == region } && !gpsRoot.resolve(region).resolve("current.json").exists()
        }
        try {
            for ((id, dir, pointer) in municipalities) activate(municipalityHome(id), dir, pointer)
            for ((region, dir, pointer) in gps) activate(gpsRoot.resolve(region), dir, pointer)
        } finally {
            installed.value = readMunicipalities()
            gpsCatalogs.value = readGpsCatalogs()
        }
        BackupMapRestore(municipalities.size, gps.size, backup.count - municipalities.size - gps.size)
    }

    private fun readMunicipalities(): List<InstalledMunicipality> = buildList {
        for (region in municipalityRoot.listFiles().orEmpty()) {
            for (area in region.listFiles().orEmpty()) {
                for (municipality in area.listFiles().orEmpty()) {
                    val installed = runCatching { readMunicipality(municipality, MunicipalityId(region.name, area.name, municipality.name)) }
                        .getOrNull()
                    if (installed != null) add(installed)
                }
            }
        }
    }.sortedBy { it.name }

    private fun readMunicipality(home: File, id: MunicipalityId): InstalledMunicipality? {
        val pointer = readPointer(home) ?: return null
        val directory = activeDirectory(home, pointer)
        val gpkg = directory.resolve("catasto.gpkg")
        val pmtiles = directory.resolve("catasto.pmtiles")
        if (!gpkg.isFile || !pmtiles.isFile) return null
        return InstalledMunicipality(
            id, pointer.getString("name"), pointer.getJSONArray("bbox").toBounds(),
            pointer.getString("version"), pointer.getString("built_at"), gpkg, pmtiles,
            pointer.nullableString("source_date"),
            pointer.nullableString("province_code") ?: catalog.value?.regions?.firstOrNull { it.key == id.region }
                ?.areas?.firstOrNull { it.code == id.area }?.municipalities?.firstOrNull { it.id.code == id.code }?.provinceCode,
        )
    }

    private fun readGpsCatalogs(): List<InstalledGpsCatalog> = gpsRoot.listFiles().orEmpty()
        .mapNotNull { runCatching { readGpsCatalog(it) }.getOrNull() }
        .sortedBy { it.name }

    private fun readGpsCatalog(home: File): InstalledGpsCatalog? {
        val pointer = readPointer(home) ?: return null
        val database = activeDirectory(home, pointer).resolve("catalog.sqlite")
        if (!database.isFile) return null
        return InstalledGpsCatalog(
            home.name, pointer.getString("name"), pointer.getJSONArray("bbox").toBounds(),
            pointer.getString("version"), pointer.getString("built_at"), database,
        )
    }

    private fun readPointer(home: File): JSONObject? = home.resolve("current.json").takeIf(File::isFile)?.let {
        JSONObject(it.readText())
    }

    private fun activeDirectory(home: File, pointer: JSONObject): File {
        val objectId = pointer.getString("object_id")
        require(objectIdPattern.matches(objectId))
        return home.resolve("versions").resolve(objectId)
    }

    companion object {
        private const val STOP_PREFIX = "stop:"
        @Volatile private var instance: PackageStore? = null

        fun get(context: Context): PackageStore = instance ?: synchronized(this) {
            instance ?: PackageStore(context.applicationContext).also { instance = it }
        }
    }
}

internal fun atomicWrite(file: File, contents: String) {
    val temp = file.parentFile!!.resolve(".write-${UUID.randomUUID()}")
    try {
        FileOutputStream(temp).use { output ->
            output.write(contents.toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        moveAtomically(temp, file)
    } finally {
        temp.delete()
    }
}

internal fun moveAtomically(from: File, to: File) {
    Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
}

internal fun validateSqlite(file: File, requiredTables: Set<String>) {
    BundledSQLiteDriver().open(file.absolutePath, SQLITE_OPEN_READONLY).use { database ->
        database.prepare("PRAGMA quick_check(1)").use {
            if (!it.step() || it.getText(0) != "ok") throw InvalidPackage("Database SQLite non integro.")
        }
        database.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").use {
            val tables = buildSet { while (it.step()) add(it.getText(0)) }
            if (!tables.containsAll(requiredTables)) throw InvalidPackage("Schema inatteso nel database SQLite.")
        }
        for (table in requiredTables.filter { it.startsWith("rtree_") || it == "municipality_rtree" }) {
            database.prepare("SELECT id FROM $table LIMIT 1").use { it.step() }
        }
    }
}
