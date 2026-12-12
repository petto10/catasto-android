package it.catastoitalia.app

import it.catastoitalia.app.ui.GpsSignal
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.RecordedFix
import it.catastoitalia.app.ui.SurveyGpsObservation
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin

private val positionSignals = setOf(GpsSignal.GOOD, GpsSignal.LIMITED, GpsSignal.WEAK, GpsSignal.INSUFFICIENT)

internal fun SurveyGpsObservation.freshAt(nowMillis: Long): Boolean =
    nowMillis - elapsedMillis in 0 until MAX_FIX_AGE_MILLIS && quality in positionSignals &&
        reading.latitude in -90.0..90.0 && reading.longitude in -180.0..180.0 &&
        reading.accuracyMetres?.let { it.isFinite() && it >= 0.0 } != false

internal fun SurveyGpsObservation.readingFor(parcelId: String): RecordedFix {
    val match = parcelMatches?.get(parcelId)
    val certainty = match?.certainty ?: parcelMatches?.let { PositionCertainty.AMBIGUOUS }
    return reading.copy(
        certainty = if (certainty == PositionCertainty.RELIABLE && reading.accuracyMetres == null) {
            PositionCertainty.CAUTION_GENERIC
        } else certainty,
        boundaryDistanceMetres = match?.boundaryDistanceMetres?.takeIf { it.isFinite() && it >= 0.0 },
    )
}

internal fun SurveyGpsObservation.requiresAcknowledgement(parcelId: String): Boolean {
    val position = readingFor(parcelId)
    return quality == GpsSignal.WEAK || quality == GpsSignal.INSUFFICIENT || position.accuracyMetres == null ||
        position.certainty == PositionCertainty.BORDER || position.certainty == PositionCertainty.CAUTION_GENERIC ||
        position.certainty == PositionCertainty.AMBIGUOUS
}

internal fun SurveyGpsObservation.freezeFor(parcelId: String, nowMillis: Long): SurveyFix? {
    if (!freshAt(nowMillis)) return null
    val recorded = readingFor(parcelId)
    return SurveyFix(recorded.latitude, recorded.longitude, recorded.accuracyMetres, recorded.observedAtMillis,
        recorded.certainty?.name, recorded.boundaryDistanceMetres)
}

internal fun SurveyReference.withLiveFix(fix: SurveyFix?, surveyedAt: Long) = copy(
    // The origin describes how the parcel was selected. A manual selection can carry an operator fix.
    origin = origin.takeIf { fix?.assessment == PositionCertainty.RELIABLE.name } ?: SurveyOrigin.MANUAL,
    fix = fix,
    recordedAt = surveyedAt,
)
