package it.catastoitalia.app

import it.catastoitalia.cadastre.Coordinate
import it.catastoitalia.cadastre.GpsFix
import it.catastoitalia.map.MapPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsFixFilterTest {
    @Test
    fun rejectsOldFutureAndReorderedObservations() {
        val filter = GpsFixFilter()
        assertEquals(GpsFixFilter.Decision.IGNORE, filter.evaluate(fix(1_000), 11_000))
        assertEquals(GpsFixFilter.Decision.IGNORE, filter.evaluate(fix(11_001), 11_000))
        assertEquals(GpsFixFilter.Decision.ACCEPT, filter.evaluate(fix(10_950), 11_000))
        assertEquals(GpsFixFilter.Decision.IGNORE, filter.evaluate(fix(10_900), 11_000))
        assertEquals(GpsFixFilter.Decision.IGNORE, filter.evaluate(fix(10_950), 11_000))
    }

    @Test
    fun anIsolatedJumpDoesNotReplaceThePreviousObservation() {
        val filter = GpsFixFilter()
        assertEquals(GpsFixFilter.Decision.ACCEPT, filter.evaluate(fix(1_000), 1_000))
        assertEquals(GpsFixFilter.Decision.UNCONFIRMED_JUMP, filter.evaluate(fix(2_000, lon = 9.02), 2_000))
        assertEquals(GpsFixFilter.Decision.ACCEPT, filter.evaluate(fix(3_000, lon = 9.00001), 3_000))
    }

    @Test
    fun confirmsRelocationFromTwoConsistentObservations() {
        val filter = GpsFixFilter()
        assertEquals(GpsFixFilter.Decision.ACCEPT, filter.evaluate(fix(1_000), 1_000))
        assertEquals(GpsFixFilter.Decision.UNCONFIRMED_JUMP, filter.evaluate(fix(2_000, lon = 9.02), 2_000))
        assertEquals(GpsFixFilter.Decision.ACCEPT, filter.evaluate(fix(3_000, lon = 9.02001), 3_000))
        assertEquals(GpsFixFilter.Decision.ACCEPT, filter.evaluate(fix(4_000, lon = 9.02002), 4_000))
    }

    @Test
    fun earlierAssessmentOnlyCoversAnEnclosedAccuracyDisc() {
        val assessment = fix(1_000, accuracy = 8.0)
        assertTrue(assessment.covers(fix(2_000, lon = 9.00001, accuracy = 4.0)))
        assertFalse(assessment.covers(fix(2_000, lon = 9.00001, accuracy = 8.0)))
        assertFalse(assessment.covers(fix(2_000, accuracy = 10.0)))
    }

    @Test
    fun mapCallbacksWrapFiniteLongitudesAndRejectInvalidCoordinates() {
        assertEquals(Coordinate(-179.0, 45.0), MapPoint(181.0, 45.0).cadastralCoordinate())
        assertEquals(Coordinate(179.0, 45.0), MapPoint(-181.0, 45.0).cadastralCoordinate())
        assertNull(MapPoint(Double.NaN, 45.0).cadastralCoordinate())
        assertNull(MapPoint(8.9, 91.0).cadastralCoordinate())
    }

    private fun fix(millis: Long, lon: Double = 9.0, accuracy: Double = 4.0) =
        GpsFix(Coordinate(lon, 45.0), accuracy, millis)
}
