package it.catastoitalia.app

import it.catastoitalia.app.ui.GpsSignal
import it.catastoitalia.app.ui.PositionCertainty
import it.catastoitalia.app.ui.RecordedFix
import it.catastoitalia.app.ui.SurveyGpsObservation
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin

internal fun SurveyGpsObservation.freshAt(nowMillis: Long): Boolean =
    nowMillis - elapsedMillis in 0 until MAX_FIX_AGE_MILLIS

internal fun SurveyGpsObservation.readingFor(parcelId: String): RecordedFix {
    val match = parcelMatches?.get(parcelId)
    return reading.copy(
        certainty = match?.certainty ?: parcelMatches?.let { PositionCertainty.AMBIGUOUS },
        boundaryDistanceMetres = match?.boundaryDistanceMetres,
    )
}

internal fun SurveyGpsObservation.requiresAcknowledgement(parcelId: String): Boolean {
    val certainty = readingFor(parcelId).certainty
    return quality == GpsSignal.WEAK || quality == GpsSignal.INSUFFICIENT ||
        certainty == PositionCertainty.BORDER || certainty == PositionCertainty.AMBIGUOUS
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
