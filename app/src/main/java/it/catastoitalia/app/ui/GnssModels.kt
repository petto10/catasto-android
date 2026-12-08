package it.catastoitalia.app.ui

enum class GnssDuration(val label: String, val seconds: Int) {
    RAPID("Rapida", 20), PRECISE("Precisa", 60), ADVANCED("Avanzata", 120);

    val millis: Long get() = seconds * 1_000L
}

enum class GnssAvailability { INACTIVE, WAITING_FOR_STATUS, REPORTING, UNAVAILABLE }

data class GnssConstellation(
    val name: String,
    val visible: Int,
    val used: Int,
    val frequencies: List<String>,
)

data class GnssSnapshot(
    val availability: GnssAvailability = GnssAvailability.INACTIVE,
    val constellations: List<GnssConstellation> = emptyList(),
) {
    val visible: Int get() = constellations.sumOf { it.visible }
    val used: Int get() = constellations.sumOf { it.used }
}

data class AcquisitionStatus(
    val duration: GnssDuration,
    val elapsedMillis: Long = 0,
    val samples: Int = 0,
    val spreadMetres: Double? = null,
    val finishing: Boolean = false,
) {
    val elapsedSeconds: Long get() = elapsedMillis / 1_000L
    val remainingSeconds: Long get() = ((duration.millis - elapsedMillis).coerceAtLeast(0L) + 999L) / 1_000L
}
