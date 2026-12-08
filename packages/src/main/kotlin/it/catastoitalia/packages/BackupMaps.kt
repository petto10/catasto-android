package it.catastoitalia.packages

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.File

class VerifiedBackupMaps internal constructor(
    internal val municipalities: List<Triple<MunicipalityId, File, JSONObject>>,
    internal val gps: List<Triple<String, File, JSONObject>>,
) {
    val count get() = municipalities.size + gps.size
}

data class BackupMapRestore(val municipalities: Int, val gpsCatalogs: Int, val skipped: Int)

internal fun backupMapMetadata(name: String, version: String, bounds: Bounds, builtAt: String) = JSONObject()
    .put("name", name).put("version", version).put("bbox", bounds.toJson()).put("built_at", builtAt)

/** Validate immutable staging files before making any package visible to an existing installation. */
suspend fun verifyBackupMaps(source: File): VerifiedBackupMaps {
    val cancellation = currentCoroutineContext()
    val gps = source.resolve("gps").listFiles().orEmpty().map { directory ->
        cancellation.ensureActive()
        val region = DownloadTarget(directory.name, gpsCatalog = true).region
        require(directory.list()?.toSet() == setOf("meta.json", "catalog.sqlite"))
        validateGpsDatabase(directory.resolve("catalog.sqlite"))
        Triple(region, directory, directory.mapMetadata())
    }
    val municipalities = buildList {
        for (region in source.resolve("packages").listFiles().orEmpty()) {
            for (area in region.listFiles().orEmpty()) {
                for (directory in area.listFiles().orEmpty()) {
                    cancellation.ensureActive()
                    val id = MunicipalityId(region.name, area.name, directory.name)
                    require(directory.list()?.toSet() == setOf("meta.json", "catasto.gpkg", "catasto.pmtiles", "pacchetto.json", "DATA-LICENSE.md"))
                    val metadata = directory.resolve("pacchetto.json").parsedMetadata()
                    require(metadata.getString("cadastral_code") == id.code && metadata.getString("region") == id.region &&
                        metadata.getString("area_code") == id.area && metadata.getJSONObject("license").getString("id") == "CC-BY-4.0")
                    val sizes = metadata.getJSONObject("size_bytes")
                    val gpkg = directory.resolve("catasto.gpkg")
                    val pmtiles = directory.resolve("catasto.pmtiles")
                    require(gpkg.length() == sizes.getLong("catasto.gpkg") && pmtiles.length() == sizes.getLong("catasto.pmtiles"))
                    validateMunicipalityDatabase(gpkg)
                    validatePmtilesBackup(pmtiles)
                    add(Triple(id, directory, directory.mapMetadata()))
                }
            }
        }
    }
    return VerifiedBackupMaps(municipalities, gps)
}

private fun File.mapMetadata(): JSONObject {
    val raw = resolve("meta.json").parsedMetadata()
    return backupMapMetadata(raw.mapString("name"), raw.mapString("version"), raw.getJSONArray("bbox").toBounds(), raw.mapString("built_at"))
        .put("source_date", raw.nullableString("source_date")?.also { require(it.length <= 512) })
        .put("province_code", raw.nullableString("province_code")?.also { require(it.matches(Regex("[A-Z]{2}"))) })
}

private fun JSONObject.mapString(key: String) = getString(key).also { require(it.isNotBlank() && it.length <= 512) }
private fun File.parsedMetadata(): JSONObject {
    require(length() in 1..131_072L)
    return JSONObject(readText())
}
