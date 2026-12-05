package it.catastoitalia.cadastre

/** Geographic coordinates in WGS 84, in longitude/latitude order. */
data class Coordinate(val longitude: Double, val latitude: Double) {
    init {
        require(longitude in -180.0..180.0 && latitude in -90.0..90.0) {
            "Coordinate WGS 84 non valide"
        }
    }
}

data class GpsFix(val coordinate: Coordinate, val accuracyMeters: Double, val elapsedMillis: Long) {
    init {
        require(accuracyMeters.isFinite() && accuracyMeters > 0 && elapsedMillis >= 0)
    }
}

data class Polygon(val shell: List<Coordinate>, val holes: List<List<Coordinate>>)

/** A source FID is unique only within this municipality's specific database version. */
data class ParcelKey(val municipalityCode: String, val version: String, val fid: Long)

data class Parcel(
    val key: ParcelKey,
    val section: String,
    val sheet: Int?,
    val number: String,
    val annex: String,
    val development: String,
    val reference: String,
    val areaSquareMeters: Double?,
    val perimeterMeters: Double?,
    val coordinate: Coordinate,
    val geometry: List<Polygon>,
    val repaired: Boolean,
    val sourceId: String? = null,
    val label: String? = null,
)

data class ParcelQuery(
    val municipalityCode: String,
    val section: String? = null,
    val sheet: Int? = null,
    val number: String? = null,
    val annex: String? = null,
    val development: String? = null,
)

data class ParcelCandidate(
    val parcel: Parcel,
    val contains: Boolean,
    val distanceToBoundaryMeters: Double,
    val distanceMeters: Double,
    val repaired: Boolean,
)

data class MunicipalityMatch(
    val cadastralCode: String?,
    val adminCode: String?,
    val adminName: String,
    val adminCadastralCode: String?,
    val contains: Boolean,
    val distanceMeters: Double,
    val distanceToBoundaryMeters: Double,
    val historicalIstatCode: String? = null,
)

enum class Reliability { RELIABLE, CAUTION, AMBIGUOUS }

enum class PositionReason(val reliability: Reliability) {
    RELIABLE_INTERIOR(Reliability.RELIABLE),
    NEAR_PARCEL_BOUNDARY(Reliability.CAUTION),
    CATALOG_COVERAGE_UNCONFIRMED(Reliability.CAUTION),
    MULTIPLE_COMPATIBLE_PARCELS(Reliability.AMBIGUOUS),
    NO_COMPATIBLE_PARCEL(Reliability.AMBIGUOUS),
    PARCEL_OUTSIDE_FIX_CENTRE(Reliability.AMBIGUOUS),
    ADJACENT_DATA_MISSING(Reliability.AMBIGUOUS),
    INVALID_SOURCE_GEOMETRY(Reliability.AMBIGUOUS),
    LOW_GPS_ACCURACY(Reliability.AMBIGUOUS),
}

data class PositionAssessment(
    val status: Reliability,
    val fix: GpsFix,
    val candidates: List<ParcelCandidate>,
    val boundaryDistanceMeters: Double?,
    val missingMunicipalities: List<MunicipalityMatch>,
    val accuracyTooLow: Boolean = false,
    val reason: PositionReason? = null,
    val uncertaintyRadiusMeters: Double = fix.accuracyMeters + DEFAULT_CARTOGRAPHY_ALLOWANCE_METERS,
) {
    val nearBoundary: Boolean
        get() = boundaryDistanceMeters?.let { it <= uncertaintyRadiusMeters } == true
}

enum class FixRefinementFailure { INSUFFICIENT_SAMPLES, INSUFFICIENT_TIME_SPAN, STALE_OBSERVATIONS, MOVEMENT }

sealed interface FixRefinement {
    data class Success(val fix: GpsFix, val usedSamples: Int) : FixRefinement
    data class Rejected(val reason: FixRefinementFailure) : FixRefinement
}

const val DEFAULT_CARTOGRAPHY_ALLOWANCE_METERS = 2.0
const val CATALOG_ALLOWANCE_METERS = 25.0
const val MAX_PARCEL_GPS_ACCURACY_METERS = 150.0
const val FIX_REFINEMENT_MILLIS = 20_000L
