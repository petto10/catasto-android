package it.catastoitalia.app

import android.content.Context
import it.catastoitalia.app.ui.ActiveInspection
import org.json.JSONObject

/** Foreground workflow state stays local and is never imported as part of another user's archive. */
internal class ActiveInspectionSession(context: Context) {
    private val preferences = context.getSharedPreferences("active-inspection", Context.MODE_PRIVATE)
    var current: ActiveInspection? = read(preferences.getString("current", null))
        private set

    fun start(id: String, now: Long) {
        val running = current?.takeIf { it.id == id }
        if (running?.running == true) return
        if (current?.id != id) pause(now)
        write((read(id) ?: ActiveInspection(id)).copy(runningSinceMillis = now))
    }

    fun pause(now: Long) {
        val running = current?.takeIf(ActiveInspection::running) ?: return
        write(running.copy(elapsedMillis = running.elapsedAt(now), runningSinceMillis = null))
    }

    fun end() {
        val id = current?.id ?: return
        preferences.edit().remove("current").remove("inspection:$id").apply()
        current = null
    }

    fun confirmReference(inspectionId: String, entryId: String?) {
        current?.takeIf { it.id == inspectionId && it.entryId != entryId }?.let { write(it.copy(entryId = entryId)) }
    }

    private fun read(id: String?): ActiveInspection? = id?.let { key ->
        preferences.getString("inspection:$key", null)?.let { data ->
            runCatching {
                val saved = JSONObject(data)
                ActiveInspection(key, saved.optString("entry").takeIf(String::isNotEmpty),
                    saved.optLong("elapsed").coerceAtLeast(0), saved.optLong("since").takeIf { it > 0 })
            }.getOrNull()
        }
    }

    private fun write(inspection: ActiveInspection) {
        val data = JSONObject().put("entry", inspection.entryId.orEmpty()).put("elapsed", inspection.elapsedMillis)
            .put("since", inspection.runningSinceMillis ?: 0)
        preferences.edit().putString("current", inspection.id).putString("inspection:${inspection.id}", data.toString()).apply()
        current = inspection
    }
}

/** A move is eligible only after independent, spaced reliable readings of the same parcel. */
internal class InspectionParcelTransition {
    private var candidate: Candidate? = null
    private var lastOffered: String? = null
    private var lastOfferAt: Long? = null
    private var lastStable: String? = null
    private data class Candidate(val id: String, val firstAt: Long, val lastAt: Long)

    fun observe(id: String?, fixAt: Long, confirmedId: String?): Boolean {
        if (id == null) {
            candidate = null
            return false
        }
        val previous = candidate
        if (previous == null || previous.id != id || fixAt - previous.firstAt > 25_000) {
            candidate = Candidate(id, fixAt, fixAt)
            return false
        }
        if (fixAt <= previous.lastAt) return false
        candidate = previous.copy(lastAt = fixAt)
        if (fixAt - previous.firstAt < 3_000) return false
        if (lastStable == id) return false
        if (id == confirmedId) {
            lastStable = id
            return false
        }
        if (lastOfferAt?.let { fixAt - it < 25_000 } == true && lastOffered != null) return false
        lastStable = id
        lastOffered = id
        lastOfferAt = fixAt
        return true
    }

    fun restart() {
        candidate = null
        lastStable = null
        lastOffered = null
        lastOfferAt = null
    }
}
