package it.catastoitalia.app

import it.catastoitalia.app.ui.GnssAvailability
import it.catastoitalia.app.ui.GnssDuration
import org.junit.Assert.assertEquals
import org.junit.Test

class GnssObservationsTest {
    @Test
    fun countsSatellitesSeparatelyFromSignalsAndSeparatesVisibleFromUsed() {
        val snapshot = summarizeGnss(listOf(
            SatelliteReading(1, 21, false, 1_575_420_000.0),
            SatelliteReading(1, 21, true, 1_176_450_000.0),
            SatelliteReading(1, 7, false, 1_575_420_000.0),
            SatelliteReading(6, 21, true, 1_575_420_000.0),
            SatelliteReading(6, 21, false, 1_176_450_000.0),
        ))

        assertEquals(GnssAvailability.REPORTING, snapshot.availability)
        assertEquals(3, snapshot.visible)
        assertEquals(2, snapshot.used)
        assertEquals(listOf("GPS", "Galileo"), snapshot.constellations.map { it.name })
        assertEquals(listOf(2, 1), snapshot.constellations.map { it.visible })
        assertEquals(listOf(1, 1), snapshot.constellations.map { it.used })
        assertEquals(listOf("L5", "L1"), snapshot.constellations[0].frequencies.map { it.substringBefore(" · ") })
        assertEquals(listOf("E5a", "E1"), snapshot.constellations[1].frequencies.map { it.substringBefore(" · ") })
    }

    @Test
    fun preservesReportedConstellationsWithoutInferringMissingFrequencies() {
        val snapshot = summarizeGnss(listOf(
            SatelliteReading(2, 2, false, null),
            SatelliteReading(3, 3, false, Double.NaN),
            SatelliteReading(4, 4, false, Double.POSITIVE_INFINITY),
            SatelliteReading(5, 5, false, 0.0),
            SatelliteReading(7, 7, false, null),
        ))

        assertEquals(listOf("SBAS", "GLONASS", "QZSS", "BeiDou", "NavIC"), snapshot.constellations.map { it.name })
        assertEquals(5, snapshot.visible)
        assertEquals(0, snapshot.used)
        assertEquals(emptyList<String>(), snapshot.constellations.flatMap { it.frequencies })
        assertEquals(emptyList<String>(), summarizeGnss(emptyList()).constellations.map { it.name })
    }

    @Test
    fun offersSpecifiedAcquisitionWindows() {
        assertEquals(listOf(20_000L, 60_000L, 120_000L), GnssDuration.entries.map { it.millis })
    }
}
