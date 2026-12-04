package it.catastoitalia.packages

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI

public const val CATASTO_MANIFEST_URL: String =
    "https://github.com/petto10/catasto-data/releases/latest/download/manifest.json"

private val regionPattern = Regex("[a-z0-9][a-z0-9_-]{0,62}")
private val areaPattern = Regex("[A-Z0-9][A-Z0-9_-]{0,15}")
private val cadastralCodePattern = Regex("[A-Z][0-9]{3}")
private val shaPattern = Regex("[a-f0-9]{64}")
private val assetNamePattern = Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{0,255}")

data class Bounds(val west: Double, val south: Double, val east: Double, val north: Double) {
    init {
        require(west in -180.0..east && east <= 180.0)
        require(south in -90.0..north && north <= 90.0)
    }

    internal fun toJson(): JSONArray = JSONArray(listOf(west, south, east, north))
}

data class MunicipalityId(val region: String, val area: String, val code: String) {
    init {
        require(regionPattern.matches(region) && areaPattern.matches(area) && cadastralCodePattern.matches(code))
    }
}

data class DownloadTarget(
    val region: String,
    val area: String? = null,
    val municipality: String? = null,
    val gpsCatalog: Boolean = false,
) {
    init {
        require(regionPattern.matches(region))
        require(area == null || areaPattern.matches(area))
        require(municipality == null || (area != null && cadastralCodePattern.matches(municipality)))
        require(!gpsCatalog || (area == null && municipality == null))
    }

    constructor(id: MunicipalityId) : this(id.region, id.area, id.code)

    internal val key: String get() = listOf(region, area.orEmpty(), municipality.orEmpty(), gpsCatalog.toString()).joinToString(":")

    internal companion object {
        fun fromKey(key: String): DownloadTarget {
            val values = key.split(':')
            require(values.size == 4)
            return DownloadTarget(values[0], values[1].ifEmpty { null }, values[2].ifEmpty { null }, values[3].toBooleanStrict())
        }
    }
}

data class RemoteAsset internal constructor(val name: String, val url: String, val sha256: String, val sizeBytes: Long)

data class RemoteArchive internal constructor(
    val version: String,
    val builtAt: String,
    val sha256: String,
    val sizeBytes: Long,
    val assets: List<RemoteAsset>,
)

data class CatalogMunicipality internal constructor(
    val id: MunicipalityId,
    val name: String,
    val adminName: String?,
    val bounds: Bounds,
    val archive: RemoteArchive,
    val geopackageBytes: Long,
    val pmtilesBytes: Long,
    val sourceDate: String?,
    internal val buildRevision: String,
    internal val contentSha256: String,
    val provinceCode: String? = null,
) {
    val packageVersion: String get() = archive.version
    val downloadBytes: Long get() = archive.sizeBytes
    val installedBytes: Long get() = Math.addExact(geopackageBytes, pmtilesBytes)
    val builtAt: String get() = archive.builtAt
}

data class CatalogArea internal constructor(
    val code: String,
    val name: String,
    val bounds: Bounds,
    val municipalities: List<CatalogMunicipality>,
    val aggregate: RemoteArchive?,
)

data class CatalogGps internal constructor(
    val asset: RemoteAsset,
    val version: String,
    val builtAt: String,
    val bounds: Bounds,
) {
    val downloadBytes: Long get() = asset.sizeBytes
}

data class CatalogRegion internal constructor(
    val key: String,
    val name: String,
    val bounds: Bounds,
    val areas: List<CatalogArea>,
    val gpsCatalog: CatalogGps?,
)

data class PackageCatalog internal constructor(
    val version: String,
    val generatedAt: String,
    val regions: List<CatalogRegion>,
) {
    fun downloadBytes(target: DownloadTarget): Long? = plan(target, emptyMap(), emptyMap())?.downloadBytes
}

data class InstalledMunicipality internal constructor(
    val id: MunicipalityId,
    val name: String,
    val bounds: Bounds,
    val version: String,
    val builtAt: String,
    val gpkg: File,
    val pmtiles: File,
    val sourceDate: String?,
    val provinceCode: String? = null,
)

data class InstalledGpsCatalog internal constructor(
    val region: String,
    val name: String,
    val bounds: Bounds,
    val version: String,
    val builtAt: String,
    val database: File,
)

data class StorageEstimate(val downloadBytes: Long, val requiredBytes: Long, val availableBytes: Long) {
    val enoughSpace: Boolean get() = availableBytes >= requiredBytes
}

internal object ManifestParser {
    fun parse(text: String): PackageCatalog {
        val root = JSONObject(text)
        require(root.getInt("schema_version") == 1) { "Versione del manifest Catasto Data non supportata." }
        require(root.getString("bounds_crs") == "OGC:CRS84") { "Coordinate del manifest non supportate." }
        val regions = root.getJSONObject("regions").mapObjects(::parseRegion)
        return PackageCatalog(root.getString("version"), root.getString("generated_at"), regions)
    }

    private fun parseRegion(key: String, value: JSONObject): CatalogRegion {
        require(regionPattern.matches(key) && value.getString("code") == key)
        val sourceDate = value.optJSONObject("source")?.nullableString("last_modified")
        return CatalogRegion(
            key = key,
            name = value.getString("name"),
            bounds = value.getJSONArray("bbox").toBounds(),
            areas = value.getJSONObject("areas").mapObjects { code, area -> parseArea(key, code, area, sourceDate) },
            gpsCatalog = value.optJSONObject("catalog")?.let(::parseGpsCatalog),
        )
    }

    private fun parseArea(region: String, code: String, value: JSONObject, sourceDate: String?): CatalogArea {
        require(areaPattern.matches(code) && value.getString("area_code") == code)
        val municipalities = value.getJSONObject("municipalities").mapObjects { cadastralCode, municipality ->
            parseMunicipality(MunicipalityId(region, code, cadastralCode), municipality, sourceDate)
        }
        val aggregate = value.optJSONObject("aggregate")?.let { parseArchive(it, allowSingleAsset = true) }
        return CatalogArea(code, value.getString("name"), value.getJSONArray("bbox").toBounds(), municipalities, aggregate)
    }

    private fun parseGpsCatalog(value: JSONObject): CatalogGps {
        require(value.getString("format") == "sqlite-wkb-rtree-v1" && value.getString("crs") == "EPSG:4326")
        val asset = parseAsset(value)
        return CatalogGps(asset, value.getString("version"), value.getString("built_at"), value.getJSONArray("bbox").toBounds())
    }

    private fun parseMunicipality(id: MunicipalityId, value: JSONObject, sourceDate: String?): CatalogMunicipality {
        require(value.getString("region") == id.region && value.getString("area_code") == id.area && value.getString("cadastral_code") == id.code)
        val sizes = value.getJSONObject("size_bytes")
        return CatalogMunicipality(
            id = id,
            name = value.getString("name"),
            adminName = value.nullableString("admin_name"),
            bounds = value.getJSONArray("bbox").toBounds(),
            archive = parseArchive(value.getJSONObject("package")),
            geopackageBytes = sizes.positiveSize("catasto.gpkg"),
            pmtilesBytes = sizes.positiveSize("catasto.pmtiles"),
            sourceDate = sourceDate,
            buildRevision = value.getString("build_revision"),
            contentSha256 = value.getString("content_sha256").also { require(shaPattern.matches(it)) },
            provinceCode = value.nullableString("province_code"),
        )
    }

    private fun parseArchive(value: JSONObject, allowSingleAsset: Boolean = false): RemoteArchive {
        val assetList = value.optJSONArray("assets")
        val assets = if (assetList == null && allowSingleAsset) listOf(parseAsset(value)) else {
            requireNotNull(assetList)
            List(assetList.length()) { parseAsset(assetList.getJSONObject(it)) }
        }
        val size = value.positiveSize("size_bytes")
        val sha = value.getString("sha256")
        require(shaPattern.matches(sha) && assets.isNotEmpty())
        require(assets.map { it.name }.toSet().size == assets.size)
        require(assets.fold(0L) { total, part -> Math.addExact(total, part.sizeBytes) } == size)
        if (assets.size == 1) require(assets.single().sha256 == sha)
        return RemoteArchive(value.getString("version"), value.getString("built_at"), sha, size, assets)
    }

    private fun parseAsset(value: JSONObject): RemoteAsset {
        val url = value.getString("url")
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "github.com" && uri.userInfo == null && uri.port == -1)
        require(uri.path.startsWith("/petto10/catasto-data/releases/download/") && uri.query == null && uri.fragment == null)
        val name = value.nullableString("name") ?: uri.path.substringAfterLast('/')
        val sha = value.getString("sha256")
        require(assetNamePattern.matches(name) && uri.path.substringAfterLast('/') == name && shaPattern.matches(sha))
        return RemoteAsset(name, url, sha, value.positiveSize("size_bytes"))
    }
}

internal fun JSONArray.toBounds(): Bounds {
    require(length() == 4)
    return Bounds(getDouble(0), getDouble(1), getDouble(2), getDouble(3))
}

internal fun JSONObject.nullableString(key: String): String? = if (isNull(key)) null else getString(key)

private fun JSONObject.positiveSize(key: String): Long = getLong(key).also { require(it > 0) }

private fun <T> JSONObject.mapObjects(transform: (String, JSONObject) -> T): List<T> =
    keys().asSequence().map { transform(it, getJSONObject(it)) }.toList()
