package it.catastoitalia.app

import it.catastoitalia.cadastre.GpsFix
import it.catastoitalia.cadastre.distanceMeters
import kotlin.math.max

internal const val MAX_FIX_AGE_MILLIS = 10_000L

internal fun GpsFix.isFreshAt(nowMillis: Long): Boolean =
    nowMillis - elapsedMillis in 0 until MAX_FIX_AGE_MILLIS

internal fun GpsFix.covers(other: GpsFix): Boolean =
    distanceMeters(coordinate, other.coordinate) + other.accuracyMeters <= accuracyMeters

/** Requires a second consistent observation before accepting an isolated implausible jump. */
internal class GpsFixFilter {
    enum class Decision { ACCEPT, IGNORE, UNCONFIRMED_JUMP }

    private var accepted: GpsFix? = null
    private var unconfirmed: GpsFix? = null
    private var lastTimestamp = -1L

    fun evaluate(fix: GpsFix, nowMillis: Long): Decision {
        if (!fix.isFreshAt(nowMillis) || fix.elapsedMillis <= lastTimestamp) return Decision.IGNORE
        lastTimestamp = fix.elapsedMillis
        val previous = accepted
        val pending = unconfirmed
        if (previous != null && previous.isFreshAt(nowMillis) && !plausibleMovement(previous, fix) &&
            (pending == null || !pending.isFreshAt(nowMillis) || !plausibleMovement(pending, fix))
        ) {
            unconfirmed = fix
            return Decision.UNCONFIRMED_JUMP
        }
        accepted = fix
        unconfirmed = null
        return Decision.ACCEPT
    }

    fun reset() {
        accepted = null
        unconfirmed = null
        lastTimestamp = -1L
    }

    private fun plausibleMovement(from: GpsFix, to: GpsFix): Boolean {
        val seconds = (to.elapsedMillis - from.elapsedMillis) / 1_000.0
        val maxDisplacement = max(15.0, seconds * 40.0) + from.accuracyMeters + to.accuracyMeters
        return distanceMeters(from.coordinate, to.coordinate) <= maxDisplacement
    }
}
