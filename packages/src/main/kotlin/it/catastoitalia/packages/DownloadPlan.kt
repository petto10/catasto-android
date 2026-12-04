package it.catastoitalia.packages

internal const val PACKAGE_METADATA_BYTES = 64L * 1024
private const val METADATA_RESERVE = 2 * PACKAGE_METADATA_BYTES

internal sealed interface DownloadStep {
    val bytes: Long
    val stagedBytes: Long
    val expandedBytes: Long
    val checksum: String
    val assets: List<RemoteAsset>

    data class Municipality(val municipality: CatalogMunicipality) : DownloadStep {
        override val bytes: Long get() = municipality.downloadBytes
        override val stagedBytes: Long get() = municipality.archive.stagingBytes
        override val expandedBytes: Long get() = municipality.installedBytes + METADATA_RESERVE
        override val checksum: String get() = municipality.archive.sha256
        override val assets: List<RemoteAsset> get() = municipality.archive.assets
    }

    data class Area(
        val archive: RemoteArchive,
        val members: List<CatalogMunicipality>,
        val pending: List<CatalogMunicipality>,
    ) : DownloadStep {
        override val bytes: Long get() = archive.sizeBytes
        override val stagedBytes: Long get() = archive.stagingBytes + pending.maxOf { it.downloadBytes }
        override val expandedBytes: Long get() = pending.sumOf { it.installedBytes + METADATA_RESERVE }
        override val checksum: String get() = archive.sha256
        override val assets: List<RemoteAsset> get() = archive.assets
    }

    data class Gps(val region: CatalogRegion, val catalog: CatalogGps) : DownloadStep {
        override val bytes: Long get() = catalog.downloadBytes
        override val stagedBytes: Long get() = 0
        override val expandedBytes: Long get() = bytes
        override val checksum: String get() = catalog.asset.sha256
        override val assets: List<RemoteAsset> get() = listOf(catalog.asset)
    }
}

private val RemoteArchive.stagingBytes: Long
    get() = if (assets.size == 1) sizeBytes else Math.multiplyExact(sizeBytes, 2)

internal data class DownloadPlan(val steps: List<DownloadStep>) {
    val downloadBytes: Long get() = steps.sumOf { it.bytes }

    // Reserve room for installed data and one transfer, while keeping existing versions intact.
    val requiredBytes: Long get() = remainingSpace { 0L }

    fun remainingSpace(stagedBytes: (DownloadStep) -> Long): Long {
        var peak = 0L
        var installedDelta = 0L
        for (step in steps) {
            installedDelta = Math.addExact(installedDelta, step.expandedBytes - stagedBytes(step))
            peak = maxOf(peak, Math.addExact(installedDelta, step.stagedBytes))
        }
        return peak
    }
}

internal fun PackageCatalog.plan(
    target: DownloadTarget,
    installed: Map<MunicipalityId, String>,
    gpsInstalled: Map<String, String>,
): DownloadPlan? {
    val region = regions.firstOrNull { it.key == target.region } ?: return null
    if (target.gpsCatalog) {
        val catalog = region.gpsCatalog ?: return null
        val steps = if (gpsInstalled[region.key] == catalog.version) emptyList() else listOf(DownloadStep.Gps(region, catalog))
        return DownloadPlan(steps)
    }
    val areas = target.area?.let { code ->
        listOf(region.areas.firstOrNull { it.code == code } ?: return null)
    } ?: region.areas
    val steps = buildList {
        for (area in areas) {
            val municipalities = target.municipality?.let { cadastralCode ->
                listOf(area.municipalities.firstOrNull { it.id.code == cadastralCode } ?: return null)
            } ?: area.municipalities
            val pending = municipalities.filter { installed[it.id] != it.packageVersion }
            if (pending.isEmpty()) continue
            val aggregate = area.aggregate
            if (aggregate != null && target.municipality == null) {
                add(DownloadStep.Area(aggregate, municipalities, pending))
            } else {
                pending.forEach { add(DownloadStep.Municipality(it)) }
            }
        }
    }
    return DownloadPlan(steps)
}
