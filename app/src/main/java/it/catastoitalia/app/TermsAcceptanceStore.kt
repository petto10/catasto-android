package it.catastoitalia.app

import android.content.Context

// Update together with TERMS_OF_USE.md whenever acceptance must be renewed.
internal const val CURRENT_TERMS_VERSION = "1.0"

internal data class TermsAcceptance(val version: String, val acceptedAtMillis: Long)

internal class TermsAcceptanceStore(context: Context) {
    private val preferences = context.getSharedPreferences("terms_acceptance", Context.MODE_PRIVATE)

    fun readCurrent(): TermsAcceptance? {
        val version = preferences.getString("version", null)
        val acceptedAt = preferences.getLong("accepted_at", 0L)
        return if (version == CURRENT_TERMS_VERSION && acceptedAt > 0) TermsAcceptance(version, acceptedAt) else null
    }

    fun accept(): TermsAcceptance {
        val acceptance = TermsAcceptance(CURRENT_TERMS_VERSION, System.currentTimeMillis())
        check(preferences.edit().putString("version", acceptance.version)
            .putLong("accepted_at", acceptance.acceptedAtMillis).commit())
        return acceptance
    }
}
