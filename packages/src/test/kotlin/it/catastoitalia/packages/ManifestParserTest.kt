package it.catastoitalia.packages

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestParserTest {
    private val sourceHash = "a".repeat(64)
    private val archiveHash = "b".repeat(64)
    private val partHash = "c".repeat(64)
    private val builtAt = "2026-12-03T22:44:46+00:00"
    private val region = "lombardia"
    private val area = "MI"
    private val id = MunicipalityId(region, area, "F205")
    private val bounds = JSONArray(listOf(8.9, 45.6, 9.2, 45.9))

    @Test
    fun archivesRetainPublishedPartOrderAndUseOpaquePackageVersions() {
        val catalog = parse(packageObject = archive(multipart = true))
        val municipality = catalog.regions.single().areas.single().municipalities.single()
        assertEquals(id, municipality.id)
        assertEquals("Milano amministrativo", municipality.adminName)
        assertEquals("versione-pacchetto", municipality.packageVersion)
        assertEquals(listOf("f205.zip.part0001", "f205.zip.part0002"), municipality.archive.assets.map { it.name })
        assertEquals(20L, municipality.downloadBytes)
        assertEquals(80L, municipality.installedBytes)
        assertEquals("Wed, 23 Sep 2026 19:39:56 GMT", municipality.sourceDate)
    }

    @Test
    fun retainsRealProvinceWithoutChangingMilanoMonzaDownloadArea() {
        val municipality = parse(province = "MB").regions.single().areas.single().municipalities.single()
        assertEquals("MI", municipality.id.area)
        assertEquals("F704", municipality.id.code)
        assertEquals("MB", municipality.provinceCode)
        assertNull(parse().regions.single().areas.single().municipalities.single().provinceCode)
    }

    @Test
    fun picksAggregateForBulkAndMunicipalAssetForIndividual() {
        val aggregate = asset("area.zip", archiveHash, 19).put("built_at", builtAt).put("version", "versione-area")
        val catalog = parse(aggregate = aggregate)
        assertEquals(19L, catalog.downloadBytes(DownloadTarget(region, area)))
        assertEquals(19L, catalog.downloadBytes(DownloadTarget(region)))
        assertEquals(20L, catalog.downloadBytes(DownloadTarget(id)))
        assertNull(catalog.downloadBytes(DownloadTarget(region, "CO")))
    }

    @Test
    fun plansOnlyChangedVersionsAndSeparatesGpsCatalog() {
        val catalog = parse()
        val changed = catalog.plan(DownloadTarget(id), mapOf(id to "archivio-precedente"), emptyMap())!!
        assertEquals(20L, changed.downloadBytes)
        assertTrue(changed.requiredBytes > changed.downloadBytes)
        val unchanged = catalog.plan(DownloadTarget(id), mapOf(id to "versione-pacchetto"), emptyMap())!!
        assertEquals(0L, unchanged.downloadBytes)
        assertEquals(0L, unchanged.requiredBytes)
        assertEquals(25L, catalog.downloadBytes(DownloadTarget(region, gpsCatalog = true)))
        assertEquals(0L, catalog.plan(DownloadTarget(region, gpsCatalog = true), emptyMap(), mapOf(region to "versione-gps"))!!.downloadBytes)
        assertTrue(DownloadTarget(region).contains(DownloadTarget(id)))
        assertFalse(DownloadTarget(region).contains(DownloadTarget(region, gpsCatalog = true)))
    }

    @Test
    fun preflightSubtractsPreviouslyDownloadedBytesFromRequiredFreeSpace() {
        val plan = parse().plan(DownloadTarget(id), emptyMap(), emptyMap())!!
        assertEquals(plan.requiredBytes - 12, plan.remainingSpace { 12L })
        val gps = parse().plan(DownloadTarget(region, gpsCatalog = true), emptyMap(), emptyMap())!!
        assertEquals(7L, gps.remainingSpace { 18L })
    }

    @Test
    fun rejectsUnsupportedSchemaAndInconsistentMultipartSizes() {
        assertThrows(IllegalArgumentException::class.java) { parse(schema = 2) }
        val archive = archive(multipart = true).put("size_bytes", 19)
        assertThrows(IllegalArgumentException::class.java) { parse(packageObject = archive) }
    }

    @Test
    fun rejectsAnAssetOutsideTheReleaseAndATargetThatCouldEscapeTheStore() {
        val archive = archive()
        archive.getJSONArray("assets").getJSONObject(0).put("url", "https://example.com/f205.zip")
        assertThrows(IllegalArgumentException::class.java) { parse(packageObject = archive) }
        assertThrows(IllegalArgumentException::class.java) { DownloadTarget("../another-directory") }
        assertThrows(IllegalArgumentException::class.java) { DownloadTarget(region, area, "../x") }
    }

    private fun parse(
        schema: Int = 1,
        packageObject: JSONObject = archive(),
        aggregate: JSONObject? = null,
        province: String? = null,
    ): PackageCatalog {
        val municipalityCode = if (province == "MB") "F704" else id.code
        val municipalityName = if (province == "MB") "Monza" else "Milano"
        val municipality = JSONObject()
            .put("region", region).put("area_code", area).put("cadastral_code", municipalityCode)
            .put("name", municipalityName).put("admin_name", "$municipalityName amministrativo").put("bbox", bounds)
            .put("province_code", province)
            .put("content_sha256", sourceHash).put("build_revision", sourceHash)
            .put("size_bytes", JSONObject().put("catasto.gpkg", 60).put("catasto.pmtiles", 20))
            .put("package", packageObject)
        val areaObject = JSONObject().put("area_code", area).put("name", "Milano e Monza e Brianza").put("bbox", bounds)
            .put("municipalities", JSONObject().put(municipalityCode, municipality))
            .put("aggregate", aggregate ?: JSONObject.NULL)
        val gps = asset("comuni-lombardia.sqlite", sourceHash, 25)
            .put("version", "versione-gps").put("built_at", builtAt).put("bbox", bounds)
            .put("crs", "EPSG:4326").put("format", "sqlite-wkb-rtree-v1")
        val regionObject = JSONObject().put("code", region).put("name", "Lombardia").put("bbox", bounds)
            .put("catalog", gps).put("areas", JSONObject().put(area, areaObject))
            .put("source", JSONObject().put("last_modified", "Wed, 23 Sep 2026 19:39:56 GMT"))
        val root = JSONObject().put("schema_version", schema).put("bounds_crs", "OGC:CRS84").put("version", "manifest")
            .put("generated_at", builtAt).put("regions", JSONObject().put(region, regionObject))
        return ManifestParser.parse(root.toString())
    }

    private fun archive(multipart: Boolean = false): JSONObject {
        val assets = if (multipart) listOf(asset("f205.zip.part0001", partHash, 12), asset("f205.zip.part0002", sourceHash, 8))
        else listOf(asset("f205.zip", archiveHash, 20))
        return JSONObject().put("version", "versione-pacchetto").put("sha256", archiveHash)
            .put("built_at", builtAt).put("size_bytes", 20).put("assets", JSONArray(assets))
    }

    private fun asset(name: String, sha256: String, bytes: Int): JSONObject = JSONObject()
        .put("name", name).put("url", "https://github.com/petto10/catasto-data/releases/download/release/$name")
        .put("sha256", sha256).put("size_bytes", bytes)
}
