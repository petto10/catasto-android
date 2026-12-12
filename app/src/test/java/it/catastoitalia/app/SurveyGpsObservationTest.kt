package it.catastoitalia.app

import it.catastoitalia.app.ui.GpsSignal
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.RecordedFix
import it.catastoitalia.app.ui.SurveyGpsMatch
import it.catastoitalia.app.ui.SurveyGpsObservation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurveyGpsObservationTest {
    private val latest = SurveyGpsObservation(
        reading = RecordedFix(45.8, 8.9, 7.0, 1_767_225_600_000L),
        elapsedMillis = 13_000L,
        quality = GpsSignal.GOOD,
        parcelMatches = mapOf("mappale" to SurveyGpsMatch(PositionCertainty.RELIABLE, 14.0)),
    )

    @Test
    fun freezesFreshCoordinatesAndRelevantBoundaryMetadata() {
        val saved = requireNotNull(latest.freezeFor("mappale", 14_000L))
        assertEquals(latest.reading.latitude, saved.latitude, 0.0)
        assertEquals(latest.reading.longitude, saved.longitude, 0.0)
        assertEquals(latest.reading.accuracyMetres, saved.accuracyMetres)
        assertEquals(latest.reading.observedAtMillis, saved.timestampMillis)
        assertEquals("RELIABLE", saved.assessment)
        assertEquals(14.0, requireNotNull(saved.boundaryDistanceMetres), 0.0)
        assertFalse(latest.requiresAcknowledgement("mappale"))
        assertTrue(latest.requiresAcknowledgement("altro"))
        assertNull(latest.freezeFor("altro", 14_000L)?.boundaryDistanceMetres)
    }

    @Test
    fun expiredAndFutureFixesAreUnavailable() {
        assertNull(latest.freezeFor("mappale", 23_000L))
        assertNull(latest.freezeFor("mappale", 12_999L))
    }

    @Test
    fun unstableOrMalformedReadingsCannotBeLockedBeforeOpeningTheCamera() {
        assertNull(latest.copy(quality = GpsSignal.UNSTABLE).freezeFor("mappale", 14_000L))
        assertNull(latest.copy(reading = latest.reading.copy(latitude = Double.NaN)).freezeFor("mappale", 14_000L))
        assertNull(latest.copy(reading = latest.reading.copy(accuracyMetres = -1.0)).freezeFor("mappale", 14_000L))
    }

    @Test
    fun unknownPrecisionAndCautionRequireConfirmationWithoutRejectingCoordinates() {
        val reading = latest.copy(reading = latest.reading.copy(accuracyMetres = null))
        assertTrue(reading.requiresAcknowledgement("mappale"))
        val saved = requireNotNull(reading.freezeFor("mappale", 14_000L))
        assertEquals(45.8, saved.latitude, 0.0)
        assertEquals("CAUTION_GENERIC", saved.assessment)
        val caution = latest.copy(parcelMatches = mapOf("mappale" to SurveyGpsMatch(PositionCertainty.CAUTION_GENERIC, 14.0)))
        assertTrue(caution.requiresAcknowledgement("mappale"))
    }

    @Test
    fun weakSignalRequiresConfirmationWithoutInventingPrecision() {
        val weak = latest.copy(quality = GpsSignal.WEAK, reading = latest.reading.copy(accuracyMetres = 80.0), parcelMatches = null)
        assertTrue(weak.requiresAcknowledgement("mappale"))
        val saved = requireNotNull(weak.freezeFor("mappale", 14_000L))
        assertEquals(80.0, requireNotNull(saved.accuracyMetres), 0.0)
        assertNull(saved.assessment)
    }
}
