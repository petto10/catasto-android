package it.catastoitalia.photo

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoStampTextTest {
    private val capturedAt = Instant.parse("2026-12-04T10:35:12Z").toEpochMilli()

    @Test
    fun usesExifCaptureTimeWithinTheCameraSession() {
        assertEquals(
            capturedAt,
            cameraCaptureTime(
                "2026:12:04 11:35:12", "+01:00", capturedAt - 6_000, capturedAt + 3_000,
                ZoneId.of("UTC"),
            ),
        )
        assertEquals(
            capturedAt,
            cameraCaptureTime(
                "2026:12:04 11:35:12", null, capturedAt - 6_000, capturedAt + 3_000,
                ZoneId.of("Europe/Rome"),
            ),
        )
    }

    @Test
    fun usesCameraReturnTimeForMissingOrStaleExif() {
        val completedAt = capturedAt + 3_000
        for (invalidDate in listOf(null, "data assente", "2024:12:04 11:35:12")) {
            assertEquals(
                completedAt,
                cameraCaptureTime(invalidDate, "+01:00", capturedAt - 6_000, completedAt),
            )
        }
    }

    @Test
    fun rendersSurveyFixAndOptionalSectionInItalian() {
        val info = PhotoStamp(
            municipality = "Bizzarone", province = "CO", section = "A",
            sheet = "4", parcel = "1", longitude = 8.940744, latitude = 45.835586,
            accuracyMetres = 4.2, captureStartedAtMillis = capturedAt - 2_000,
        )
        val lines = stampLines(info, capturedAt)
        assertEquals("Bizzarone (CO)", lines.first())
        assertTrue(lines.any { it.contains("Sezione") && it.endsWith("A") })
        assertTrue(lines.any { it.contains("45.835586° N · 8.940744° E") })
        assertTrue(lines.any { it.contains("± 4,2 m") })
        assertTrue(lines.last().contains("04/12/2026 11:35:12"))
        val unavailable = stampLines(info.copy(section = null, longitude = null), capturedAt)
        assertFalse(unavailable.any { it.contains("Sezione") || it.contains("±") })
        assertTrue(unavailable.any { it.contains("Coordinate del rilievo non disponibili") })
        val manual = stampLines(info.copy(isParcelPoint = true, province = ""), capturedAt)
        assertTrue(manual.first().contains("Provincia non disponibile"))
        assertTrue(manual.contains("Punto del mappale (selezione manuale)"))
        assertTrue(manual.contains("Precisione GPS non disponibile"))
        assertFalse(manual.any { it.startsWith("Rilievo") || it.contains("±") })
    }
}
