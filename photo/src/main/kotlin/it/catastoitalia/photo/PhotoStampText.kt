package it.catastoitalia.photo

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import kotlin.math.abs

private val EXIF_DATE = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val ITALIAN_CAPTURE_DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss z", Locale.ITALY)
    .withZone(ZoneId.of("Europe/Rome"))
private const val CAMERA_CLOCK_TOLERANCE_MS = 120_000L

internal fun cameraCaptureTime(
    rawDate: String?,
    rawOffset: String?,
    startedMillis: Long,
    completedMillis: Long,
    cameraLocalZone: ZoneId = ZoneId.systemDefault(),
): Long {
    val parsedMillis = rawDate?.let { date ->
        runCatching {
            val localDate = LocalDateTime.parse(date.trim(), EXIF_DATE)
            val offset = rawOffset?.let { runCatching { ZoneOffset.of(it.trim()) }.getOrNull() }
            localDate.atZone(offset ?: cameraLocalZone).toInstant().toEpochMilli()
        }.getOrNull()
    }
    val earliest = minOf(startedMillis, completedMillis) - CAMERA_CLOCK_TOLERANCE_MS
    val latest = maxOf(startedMillis, completedMillis) + CAMERA_CLOCK_TOLERANCE_MS
    return parsedMillis?.takeIf { it in earliest..latest } ?: completedMillis
}

internal fun stampLines(stamp: PhotoStamp, captureMillis: Long): List<String> = buildList {
    val province = stamp.province.trim().takeIf(String::isNotEmpty)
    add(if (province == null) "${stamp.municipality} · Provincia non disponibile" else "${stamp.municipality} ($province)")
    stamp.zone?.takeIf(String::isNotBlank)?.let { add("Zona catastale · $it") }
    stamp.section?.takeIf(String::isNotBlank)?.let { add("Sezione · $it") }
    add("Foglio ${stamp.sheet} · Particella ${stamp.parcel}")

    val latitude = stamp.latitude?.takeIf { it.isFinite() && it in -90.0..90.0 }
    val longitude = stamp.longitude?.takeIf { it.isFinite() && it in -180.0..180.0 }
    if (latitude != null && longitude != null) {
        val coordinates = "${angle(latitude, "N", "S")} · ${angle(longitude, "E", "O")}"
        if (stamp.isParcelPoint) {
            add("Punto del mappale (selezione manuale)")
            add(coordinates)
        } else {
            add("Rilievo originario · $coordinates")
        }
    } else {
        add("Coordinate del rilievo non disponibili")
    }
    val accuracy = stamp.accuracyMetres?.takeIf { it.isFinite() && it >= 0.0 && !stamp.isParcelPoint && latitude != null && longitude != null }
    add(
        if (accuracy == null) "Precisione GPS non disponibile"
        else "Precisione GPS stimata · ± ${String.format(Locale.ITALY, "%.1f", accuracy)} m",
    )
    if (stamp.showOperatorPosition) {
        val operator = stamp.operatorPosition?.takeIf {
            it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0
        }
        if (operator == null) {
            add("GPS operatore prima dello scatto · non disponibile")
        } else {
            add("GPS operatore prima dello scatto")
            val operatorAccuracy = operator.accuracyMetres?.takeIf { it.isFinite() && it >= 0.0 }
            val precision = operatorAccuracy?.let { "± ${String.format(Locale.ITALY, "%.1f", it)} m" }
                ?: "precisione non disponibile"
            add("${angle(operator.latitude, "N", "S")} · ${angle(operator.longitude, "E", "O")} · $precision")
            add(
                when (operator.boundaryAssessment) {
                    "RELIABLE" -> "GPS pre-scatto compatibile con il mappale"
                    "BORDER" -> "GPS pre-scatto vicino a un confine"
                    "CAUTION_GENERIC" -> "Compatibilità catastale da verificare"
                    "AMBIGUOUS" -> "Compatibilità catastale incerta"
                    else -> "Compatibilità catastale non valutata"
                },
            )
        }
    }
    add("Scatto · ${ITALIAN_CAPTURE_DATE.format(Instant.ofEpochMilli(captureMillis))}")
}

private fun angle(value: Double, positive: String, negative: String): String =
    String.format(Locale.ROOT, "%.6f° %s", abs(value), if (value >= 0.0) positive else negative)
