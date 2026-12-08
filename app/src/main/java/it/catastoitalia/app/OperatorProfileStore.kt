package it.catastoitalia.app

import android.content.Context
import android.content.SharedPreferences
import it.catastoitalia.survey.InspectionCategory
import it.catastoitalia.survey.OperatorProfile
import it.catastoitalia.survey.decodeOperatorProfile
import it.catastoitalia.survey.defaultInspectionCategories
import it.catastoitalia.survey.encodeOperatorProfile
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import org.json.JSONArray
import org.json.JSONObject

internal class OperatorProfileStore(context: Context) {
    private val preferences = context.getSharedPreferences("operator-profile", Context.MODE_PRIVATE)

    val changes = preferences.updates()

    fun read(): OperatorProfile? = preferences.getString("profile", null)?.let { stored ->
        runCatching { decodeOperatorProfile(stored).normalized().takeUnless(OperatorProfile::isBlank) }.getOrNull()
    }

    fun effective(): OperatorProfile? = synchronized(preferences) {
        read()?.takeIf {
            preferences.getLong("declared_at", 0L) > 0L && preferences.getString("declared_fingerprint", null) == it.fingerprint()
        }
    }

    val offerSetup: Boolean get() = !preferences.getBoolean("onboarding_complete", false)

    fun save(draft: OperatorProfile, declared: Boolean) = synchronized(preferences) {
        val profile = draft.normalized()
        if (profile.isBlank) {
            check(preferences.edit().remove("profile").remove("declared_at").remove("declared_fingerprint")
                .putBoolean("onboarding_complete", true).commit())
            return@synchronized
        }
        require(declared) { "Conferma la dichiarazione sul profilo operatore." }
        check(preferences.edit()
            .putString("profile", encodeOperatorProfile(profile))
            .putString("declared_fingerprint", profile.fingerprint())
            .putLong("declared_at", System.currentTimeMillis())
            .putBoolean("onboarding_complete", true).commit())
    }

    fun restoreDraft(draft: OperatorProfile) = synchronized(preferences) {
        val profile = draft.normalized()
        if (profile.isBlank || preferences.contains("profile")) return@synchronized
        check(preferences.edit().putString("profile", encodeOperatorProfile(profile))
            .remove("declared_at").remove("declared_fingerprint").commit())
    }

    fun skip() {
        check(preferences.edit().putBoolean("onboarding_complete", true).commit())
    }
}

internal class CustomCategoryStore(context: Context) {
    private val preferences = context.getSharedPreferences("inspection-categories", Context.MODE_PRIVATE)

    val changes = preferences.updates()

    fun categories(): List<InspectionCategory> = defaultInspectionCategories + customCategories()

    fun save(id: String?, name: String) = synchronized(preferences) {
        val title = name.trim()
        require(title.isNotEmpty() && title.length <= 80)
        val custom = customCategories()
        if (id != null) require(custom.any { it.id == id })
        require(categories().none { it.id != id && it.name.equals(title, ignoreCase = true) }) { "La categoria esiste già." }
        val changed = if (id == null) {
            custom + InspectionCategory(UUID.randomUUID().toString(), title)
        } else {
            custom.map { if (it.id == id) it.copy(name = title) else it }
        }
        write(changed)
    }

    fun remove(id: String) = synchronized(preferences) { write(customCategories().filterNot { it.id == id }) }

    private fun customCategories(): List<InspectionCategory> = runCatching {
        val json = JSONArray(preferences.getString("custom", null) ?: "[]")
        List(json.length()) { index ->
            json.getJSONObject(index).run { InspectionCategory(getString("id"), getString("name")) }
        }.filter { category -> defaultInspectionCategories.none { it.id == category.id } }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    private fun write(categories: List<InspectionCategory>) {
        val content = JSONArray()
        categories.forEach { content.put(JSONObject().put("id", it.id).put("name", it.name)) }
        check(preferences.edit().putString("custom", content.toString()).commit())
    }
}

private fun SharedPreferences.updates() = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
    registerOnSharedPreferenceChangeListener(listener)
    trySend(Unit)
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}.conflate()

private fun OperatorProfile.fingerprint() = MessageDigest.getInstance("SHA-256")
    .digest(encodeOperatorProfile(this).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
