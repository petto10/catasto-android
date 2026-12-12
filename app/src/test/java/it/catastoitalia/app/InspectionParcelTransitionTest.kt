package it.catastoitalia.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InspectionParcelTransitionTest {
    @Test
    fun staysOnConfirmedParcelAndWaitsForIndependentReliableReadings() {
        val transition = InspectionParcelTransition()
        assertFalse(transition.observe("A", 1_000, "A"))
        assertFalse(transition.observe("A", 5_000, "A"))
        assertFalse(transition.observe("B", 6_000, "A"))
        assertFalse(transition.observe("B", 6_000, "A"))
        assertFalse(transition.observe(null, 7_000, "A"))
        assertFalse(transition.observe("B", 8_000, "A"))
        assertTrue(transition.observe("B", 12_000, "A"))
        assertFalse(transition.observe("B", 19_000, "A"))
    }

    @Test
    fun anAmbiguousOrBriefBoundaryOscillationDoesNotRepeatAnOffer() {
        val transition = InspectionParcelTransition()
        assertFalse(transition.observe("B", 1_000, "A"))
        assertTrue(transition.observe("B", 5_000, "A"))
        assertFalse(transition.observe("A", 6_000, "A"))
        assertFalse(transition.observe("A", 10_000, "A"))
        assertFalse(transition.observe("B", 11_000, "A"))
        assertFalse(transition.observe("B", 16_000, "A"))
        assertFalse(transition.observe("C", 33_000, "A"))
        assertTrue(transition.observe("C", 37_000, "A"))
    }
}
