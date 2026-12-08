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
    val catalogueRadius = radius + CATALOG_ALLOWANCE_METERS
    val missing = municipalities.filter { match ->
        !match.isInstalled(installedMunicipalities) && match.distanceMeters <= catalogueRadius
    }
    val accuracyTooLow = fix.accuracyMeters > MAX_PARCEL_GPS_ACCURACY_METERS
    val candidates = if (accuracyTooLow) emptyList() else {
        databases.flatMap { it.candidates(fix.coordinate, radius) }
            .distinctBy { it.parcel.key }
            .sortedWith(compareBy({ !it.contains }, { it.distanceMeters }, { it.parcel.reference }, { it.parcel.key.fid }))
    }
    val reason = if (accuracyTooLow) PositionReason.LOW_GPS_ACCURACY else {
        positionReason(candidates, missing, municipalities, radius)
    }
    return PositionAssessment(
        status = reason.reliability,
        fix = fix,
        candidates = candidates,
        boundaryDistanceMeters = candidates.minOfOrNull { it.distanceToBoundaryMeters },
        missingMunicipalities = missing,
        accuracyTooLow = accuracyTooLow,
        reason = reason,
        uncertaintyRadiusMeters = radius,
    )
}

private fun MunicipalityMatch.isInstalled(installed: Set<String>): Boolean =
    cadastralCode?.let(installed::contains) == true

internal fun positionReason(
    candidates: List<ParcelCandidate>,
    missing: List<MunicipalityMatch>,
    municipalities: List<MunicipalityMatch>,
    radiusMeters: Double,
): PositionReason {
    if (missing.isNotEmpty()) return PositionReason.ADJACENT_DATA_MISSING
    if (candidates.isEmpty()) return PositionReason.NO_COMPATIBLE_PARCEL
    if (candidates.size > 1) return PositionReason.MULTIPLE_COMPATIBLE_PARCELS
    val hit = candidates.single()
    if (!hit.contains) return PositionReason.PARCEL_OUTSIDE_FIX_CENTRE
    if (hit.repaired) return PositionReason.INVALID_SOURCE_GEOMETRY
    if (hit.distanceToBoundaryMeters <= radiusMeters) return PositionReason.NEAR_PARCEL_BOUNDARY

    // The catalog uses generalized boundaries. Require a clear interior margin
    // before ruling out unavailable data across the municipal boundary.
    val coverageConfirmed = municipalities.any { match ->
        match.cadastralCode == hit.parcel.key.municipalityCode &&
            match.contains && match.distanceToBoundaryMeters > radiusMeters + CATALOG_ALLOWANCE_METERS
    }
    return if (coverageConfirmed) PositionReason.RELIABLE_INTERIOR else PositionReason.CATALOG_COVERAGE_UNCONFIRMED
}

private const val SAMPLE_INTERVAL_MILLIS = 1_000L
private const val MIN_SAMPLE_SPAN_MILLIS = 10_000L
private const val MAX_FINAL_SAMPLE_GAP_MILLIS = 5_000L
private const val MIN_SAMPLES = 3

/**
 * Estimates a stationary fix over the requested acquisition window. By default
 * the latest twenty seconds are used.
 * Distinct observations must span the acquisition. Coherent displacement across
 * the acquisition is treated as movement, including a shift between two clusters.
 * The reported radius encloses the input accuracy discs retained in the estimate.
 */
fun refineFix(
    samples: List<GpsFix>,
    acquisitionEndedAtMillis: Long? = null,
    acquisitionStartedAtMillis: Long? = null,
): FixRefinement {
    val end = acquisitionEndedAtMillis ?: samples.maxOfOrNull { it.elapsedMillis } ?: return insufficientSamples()
    val start = acquisitionStartedAtMillis ?: (end - FIX_REFINEMENT_MILLIS).coerceAtLeast(0L)
    require(start in 0..end)
    val minSampleSpan = if (acquisitionStartedAtMillis == null) MIN_SAMPLE_SPAN_MILLIS
    else max(MIN_SAMPLE_SPAN_MILLIS, (end - start) / 2)
    val fixes = samples.asSequence()
        .filter { it.elapsedMillis in start..end && it.accuracyMeters <= MAX_PARCEL_GPS_ACCURACY_METERS }
        .groupBy { (it.elapsedMillis - start) / SAMPLE_INTERVAL_MILLIS }
        .values.map { interval -> interval.minBy { it.accuracyMeters } }
        .sortedBy { it.elapsedMillis }
    if (fixes.size < MIN_SAMPLES) return insufficientSamples()
    val medianAccuracy = fixes.map { it.accuracyMeters }.median()
    val qualityLimit = max(15.0, medianAccuracy * 3)
    val usable = fixes.filter { it.accuracyMeters <= qualityLimit }
    if (usable.size < MIN_SAMPLES) return insufficientSamples()
    if (usable.last().elapsedMillis - usable.first().elapsedMillis < minSampleSpan) {
        return FixRefinement.Rejected(FixRefinementFailure.INSUFFICIENT_TIME_SPAN)
    }

    val roughCentre = usable.minBy { anchor ->
        usable.map { distanceMeters(anchor.coordinate, it.coordinate) }.median()
    }
    val local = LocalMetric(roughCentre.coordinate)
    val points = usable.map { fix ->
        val point = local.project(fix.coordinate)
        MetricFix(fix, point.x, point.y)
    }
    if (showsMovement(points)) return FixRefinement.Rejected(FixRefinementFailure.MOVEMENT)

    val displacement = points.map { hypot(it.x, it.y) }
    val medianDistance = displacement.median()
    val dispersion = displacement.map { abs(it - medianDistance) }.median()
    val threshold = max(medianDistance + 3 * max(1.0, dispersion), 1.5 * medianAccuracy)
    val retained = points.filterIndexed { index, _ -> displacement[index] <= threshold }
    if (retained.size < MIN_SAMPLES) return insufficientSamples()
    if (end - retained.last().fix.elapsedMillis > MAX_FINAL_SAMPLE_GAP_MILLIS) {
        return FixRefinement.Rejected(FixRefinementFailure.STALE_OBSERVATIONS)
    }
    if (retained.last().fix.elapsedMillis - retained.first().fix.elapsedMillis < minSampleSpan) {
        return FixRefinement.Rejected(FixRefinementFailure.INSUFFICIENT_TIME_SPAN)
    }

    val typicalAccuracy = retained.map { it.fix.accuracyMeters }.median().coerceAtLeast(1.0)
    var weightedX = 0.0
    var weightedY = 0.0
    var totalWeight = 0.0
    for (point in retained) {
        val accuracy = point.fix.accuracyMeters.coerceIn(typicalAccuracy / 2, typicalAccuracy * 2)
        val weight = 1.0 / accuracy
        weightedX += point.x * weight
        weightedY += point.y * weight
        totalWeight += weight
    }
    val centre = local.unproject(weightedX / totalWeight, weightedY / totalWeight)
    // Consecutive GNSS fixes can share multipath and satellite errors. Never reduce
    // the reported uncertainty by dividing the radius by a function of sample count.
    val radius = retained.maxOf { distanceMeters(centre, it.fix.coordinate) + it.fix.accuracyMeters }
    return FixRefinement.Success(GpsFix(centre, radius, retained.last().fix.elapsedMillis), retained.size)
}

fun estimateFix(samples: List<GpsFix>): GpsFix? = (refineFix(samples) as? FixRefinement.Success)?.fix

private data class MetricFix(val fix: GpsFix, val x: Double, val y: Double)

private data class SampleCluster(val x: Double, val y: Double, val radius: Double)

private fun showsMovement(points: List<MetricFix>): Boolean {
    val groupSize = max(2, points.size / 3)
    val step = (groupSize / 2).coerceAtLeast(1)
    val clusters = points.windowed(groupSize, step).map { it.cluster() }.toMutableList()
    if ((points.size - groupSize) % step != 0) clusters += points.takeLast(groupSize).cluster()
    return clusters.indices.any { index ->
        val first = clusters[index]
        clusters.drop(index + 1).any { other ->
            hypot(first.x - other.x, first.y - other.y) > max(4.0, first.radius + other.radius)
        }
    }
}

private fun List<MetricFix>.cluster(): SampleCluster {
    val x = map { it.x }.median()
    val y = map { it.y }.median()
    return SampleCluster(x, y, map { hypot(it.x - x, it.y - y) + it.fix.accuracyMeters }.median())
}

private fun insufficientSamples() = FixRefinement.Rejected(FixRefinementFailure.INSUFFICIENT_SAMPLES)

private fun List<Double>.median(): Double {
    val ordered = sorted()
    val right = ordered.size / 2
    return if (ordered.size % 2 == 0) (ordered[right - 1] + ordered[right]) / 2 else ordered[right]
}
