package it.catastoitalia.app.backup

import android.content.Context
import android.content.SharedPreferences
import it.catastoitalia.app.OperatorProfileStore
import it.catastoitalia.app.ui.BaseMap
import it.catastoitalia.app.ui.ReportSection
import it.catastoitalia.app.ui.ThemeMode
import it.catastoitalia.survey.decodeOperatorProfile
import it.catastoitalia.survey.defaultInspectionCategories
import it.catastoitalia.survey.encodeOperatorProfile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

private const val SETTINGS_LIMIT = 4L * 1024 * 1024
private val mapBooleans = listOf("vibrazione", "particelle", "fogli", "etichette", "orientamento", "basi_online")
private val mapDecimals = listOf("opacita", "opacita_ortofoto")
private val reportStrings = listOf("title", "header", "studio", "office", "surveyor")
private val appKeys = mapBooleans + mapDecimals + listOf("tema", "base", "preferiti", "inspection_zip_parts")
private val reportKeys = reportStrings + "sections"
private val updateKeys = listOf("automatic", "wifi_only")
private val parcelFields = setOf("id", "municipality", "sheet", "parcel", "code", "section", "annex",
    "development", "reference", "area", "perimeter", "lat", "lon", "invalid")

internal class BackupSettings(private val context: Context) {
    private val map = context.preferences("catasto")
    private val report = context.preferences("report-pdf-defaults")
    private val updates = context.preferences("app-updates")
    private val mapUpdates = context.preferences("catasto_transfer")
    private val categories = context.preferences("inspection-categories")
    private val profile = OperatorProfileStore(context)

    fun write(file: File) {
        val json = JSONObject().put("map", map.export(appKeys)).put("report", report.export(reportKeys))
            .put("updates", updates.export(updateKeys)).put("map_updates", mapUpdates.export(listOf("auto_update")))
            .put("categories", categories.getString("custom", null))
            .put("profile", profile.read()?.let(::encodeOperatorProfile))
        file.writeText(json.toString())
        require(file.length() <= SETTINGS_LIMIT)
    }

    fun read(file: File): JSONObject? {
        if (!file.isFile) return null
        require(file.length() in 1..SETTINGS_LIMIT)
        val json = JSONObject(file.readText())
        val maps = json.getJSONObject("map")
        for (key in mapBooleans) if (maps.has(key)) require(maps.get(key) is Boolean)
        for (key in mapDecimals) if (maps.has(key)) require(maps.get(key) is Number && maps.getDouble(key) in 0.0..1.0)
        if (maps.has("tema")) require(ThemeMode.entries.any { it.name == maps.getString("tema") })
        if (maps.has("base")) require(BaseMap.entries.any { it.name == maps.getString("base") })
        if (maps.has("preferiti")) favorites(maps.getString("preferiti"))
        if (maps.has("inspection_zip_parts")) arrayStrings(maps.getJSONArray("inspection_zip_parts"))
        val reports = json.getJSONObject("report")
        for (key in reportStrings) if (reports.has(key)) require(reports.getString(key).length <= 4_096)
        if (reports.has("sections")) require(arrayStrings(reports.getJSONArray("sections")).all { name -> ReportSection.entries.any { it.name == name } })
        for (key in updateKeys) json.getJSONObject("updates").let { if (it.has(key)) require(it.get(key) is Boolean) }
        json.getJSONObject("map_updates").let { if (it.has("auto_update")) require(it.get("auto_update") is Boolean) }
        if (!json.isNull("categories")) customCategories(json.getString("categories"))
        if (!json.isNull("profile")) decodeOperatorProfile(json.getString("profile")).normalized()
        return json
    }

    fun merge(settings: JSONObject) {
        val maps = settings.getJSONObject("map")
        val localFavorites = runCatching { favorites(map.getString("preferiti", null) ?: "[]") }.getOrNull()
        val incomingFavorites = maps.optString("preferiti", "[]").let(::favorites)
        if (localFavorites != null && incomingFavorites.isNotEmpty()) {
            val merged = (localFavorites + incomingFavorites).distinctBy { it.getString("id") }
            check(map.edit().putString("preferiti", JSONArray(merged).toString()).commit())
        }
        map.mergeMissing(maps, appKeys - "preferiti", mapDecimals.toSet())
        report.mergeMissing(settings.getJSONObject("report"), reportKeys)
        updates.mergeMissing(settings.getJSONObject("updates"), updateKeys)
        mapUpdates.mergeMissing(settings.getJSONObject("map_updates"), listOf("auto_update"))
        if (!settings.isNull("profile")) profile.restoreDraft(decodeOperatorProfile(settings.getString("profile")))
        if (!settings.isNull("categories")) synchronized(categories) {
            val local = runCatching { customCategories(categories.getString("custom", null) ?: "[]") }.getOrNull()
            if (local != null) {
                val knownIds = (local.map { it.getString("id") } + defaultInspectionCategories.map { it.id }).toMutableSet()
                val knownNames = (local.map { it.getString("name") } + defaultInspectionCategories.map { it.name }).mapTo(hashSetOf()) { it.lowercase() }
                val additions = customCategories(settings.getString("categories")).filter {
                    knownIds.add(it.getString("id")) && knownNames.add(it.getString("name").lowercase())
                }
                check(categories.edit().putString("custom", JSONArray(local + additions).toString()).commit())
            }
        }
    }
}

private fun Context.preferences(name: String): SharedPreferences = getSharedPreferences(name, Context.MODE_PRIVATE)

private fun SharedPreferences.export(keys: List<String>): JSONObject = JSONObject().apply {
    val stored = all
    for (key in keys) {
        val value = stored[key] ?: continue
        put(key, if (value is Set<*>) JSONArray(value.toList()) else value)
    }
}

private fun SharedPreferences.mergeMissing(values: JSONObject, keys: List<String>, realKeys: Set<String> = emptySet()) {
    val writer = edit()
    for (key in keys) {
        if (!values.has(key) || contains(key)) continue
        when (val value = values.get(key)) {
            is Boolean -> writer.putBoolean(key, value)
            is String -> writer.putString(key, value)
            is JSONArray -> writer.putStringSet(key, arrayStrings(value))
            is Number -> if (key in realKeys) writer.putFloat(key, value.toFloat())
        }
    }
    check(writer.commit())
}

private fun arrayStrings(array: JSONArray): Set<String> {
    require(array.length() <= 32)
    return (0 until array.length()).mapTo(linkedSetOf()) { array.getString(it).also { value -> require(value.length <= 64) } }
}

private fun favorites(encoded: String): List<JSONObject> = readArray(encoded, 20_000).onEach { entry ->
    require(entry.keys().asSequence().all { it in parcelFields })
    for (key in listOf("id", "municipality", "sheet", "parcel")) require(entry.getString(key).length in 1..512)
}

private fun customCategories(encoded: String): List<JSONObject> = readArray(encoded, 5_000).onEach {
    val id = it.getString("id")
    require(UUID.fromString(id).toString() == id && it.getString("name").trim().length in 1..80)
}

private fun readArray(encoded: String, limit: Int): List<JSONObject> {
    val array = JSONArray(encoded)
    require(array.length() <= limit)
    return List(array.length(), array::getJSONObject)
}
