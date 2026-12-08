package it.catastoitalia.app

import it.catastoitalia.app.ui.GnssAvailability
import it.catastoitalia.app.ui.GnssConstellation
import it.catastoitalia.app.ui.GnssSnapshot
import kotlin.math.abs
import java.text.NumberFormat
import java.util.Locale

internal data class SatelliteReading(
    val constellation: Int,
    val id: Int,
    val used: Boolean,
    val frequencyHz: Double?,
)

internal fun summarizeGnss(readings: List<SatelliteReading>): GnssSnapshot {
    val format = NumberFormat.getNumberInstance(Locale.ITALY).apply { maximumFractionDigits = 2 }
    val constellations = readings.groupBy { it.constellation }.toSortedMap().map { (system, signals) ->
        val satellites = signals.groupBy { it.id }.values
        GnssConstellation(
            name = constellationLabel(system),
            visible = satellites.size,
            used = satellites.count { satellite -> satellite.any { it.used } },
            frequencies = signals.mapNotNull { it.frequencyHz?.takeIf { hz -> hz.isFinite() && hz > 0 } }
                .distinct().sorted().map { frequencyLabel(system, it / 1e6, format) }.distinct(),
        )
    }
    return GnssSnapshot(GnssAvailability.REPORTING, constellations)
}

// Android's documented GnssStatus constellation IDs. No unreported systems are inferred.
private fun constellationLabel(system: Int): String = when (system) {
    1 -> "GPS"
    2 -> "SBAS"
    3 -> "GLONASS"
    4 -> "QZSS"
    5 -> "BeiDou"
    6 -> "Galileo"
    7 -> "NavIC"
    else -> "Costellazione non identificata ($system)"
}

private fun frequencyLabel(system: Int, mhz: Double, format: NumberFormat): String {
    val band = when {
        system == 1 && abs(mhz - 1575.42) <= 1 -> "L1"
        system == 1 && abs(mhz - 1176.45) <= 1 -> "L5"
        system == 6 && abs(mhz - 1575.42) <= 1 -> "E1"
        system == 6 && abs(mhz - 1176.45) <= 1 -> "E5a"
        else -> null
    }
    val frequency = "${format.format(mhz)} MHz"
    return if (band == null) frequency else "$band · $frequency"
}
