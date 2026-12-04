package it.catastoitalia.cadastre

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

fun assessPosition(
    fix: GpsFix,
    databases: List<CadastreDatabase>,
    municipalities: List<MunicipalityMatch>,
    cartographyAllowanceMeters: Double = DEFAULT_CARTOGRAPHY_ALLOWANCE_METERS,
    installedMunicipalities: Set<String> = databases.map { it.municipalityCode }.toSet(),
): PositionAssessment {
    require(cartographyAllowanceMeters.isFinite() && cartographyAllowanceMeters >= 0)
    val radius = fix.accuracyMeters + cartographyAllowanceMeters
    val missing = municipalities.filter { match ->
        (match.cadastralCode == null || match.cadastralCode !in installedMunicipalities) &&
            match.distanceMeters <= radius + CATALOG_ALLOWANCE_METERS
    }
    if (fix.accuracyMeters > MAX_PARCEL_GPS_ACCURACY_METERS) {
        return PositionAssessment(Reliability.AMBIGUOUS, fix, emptyList(), null, missing, accuracyTooLow = true)
    }
    val candidates = databases.flatMap { it.candidates(fix.coordinate, radius) }
        .distinctBy { it.parcel.key }
        .sortedWith(compareBy({ !it.contains }, { it.distanceMeters }, { it.parcel.reference }, { it.parcel.key.fid }))
    return PositionAssessment(
        status = reliabilityFor(candidates, missing, radius),
        fix = fix,
        candidates = candidates,
        boundaryDistanceMeters = candidates.minOfOrNull { it.distanceToBoundaryMeters },
        missingMunicipalities = missing,
    )
}

internal fun reliabilityFor(
    candidates: List<ParcelCandidate>,
    missing: List<MunicipalityMatch>,
    radiusMeters: Double,
): Reliability {
    val parcel = candidates.singleOrNull()
    return when {
        missing.isNotEmpty() || parcel == null || !parcel.contains -> Reliability.AMBIGUOUS
        parcel.repaired || parcel.distanceToBoundaryMeters <= radiusMeters -> Reliability.CAUTION
        else -> Reliability.RELIABLE
    }
}

/**
 * Estimates a stationary fix from a timed acquisition. Rejects isolated jumps using
 * median distance and dispersion, then averages in a local metric plane. The result
 * retains at least the median reported accuracy because fixes can share systematic error.
 */
fun estimateFix(samples: List<GpsFix>): GpsFix? {
    val fixes = samples.distinctBy { it.elapsedMillis }.sortedBy { it.elapsedMillis }
    if (fixes.size < 3) return null
    val roughCentre = fixes.minBy { anchor ->
        fixes.map { distanceMeters(anchor.coordinate, it.coordinate) }.median()
    }
    val local = LocalMetric(roughCentre.coordinate)
    val points = fixes.map { local.project(it.coordinate) }
    val displacement = points.map { hypot(it.x, it.y) }
    val medianDistance = displacement.median()
    val dispersion = displacement.map { abs(it - medianDistance) }.median()
    val medianAccuracy = fixes.map { it.accuracyMeters }.median()
    val threshold = max(medianDistance + 3 * max(1.0, dispersion), 1.5 * medianAccuracy)
    val retained = fixes.indices.filter { displacement[it] <= threshold }
    if (retained.size < 3) return null

    var weightedX = 0.0
    var weightedY = 0.0
    var totalWeight = 0.0
    for (index in retained) {
        val accuracy = fixes[index].accuracyMeters.coerceAtLeast(1.0)
        val weight = 1.0 / (accuracy * accuracy)
        weightedX += points[index].x * weight
        weightedY += points[index].y * weight
        totalWeight += weight
    }
    val center = local.unproject(weightedX / totalWeight, weightedY / totalWeight)
    val spread = retained.maxOf { distanceMeters(center, fixes[it].coordinate) }
    val typicalAccuracy = retained.map { fixes[it].accuracyMeters }.median()
    return GpsFix(center, max(typicalAccuracy, spread), fixes.last().elapsedMillis)
}

private fun List<Double>.median(): Double {
    val ordered = sorted()
    val right = ordered.size / 2
    return if (ordered.size % 2 == 0) (ordered[right - 1] + ordered[right]) / 2 else ordered[right]
}
