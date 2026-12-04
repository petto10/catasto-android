package it.catastoitalia.cadastre

import net.sf.geographiclib.Geodesic
import net.sf.geographiclib.PolygonArea
import net.sf.geographiclib.PolygonResult
import org.locationtech.jts.geom.Coordinate as JtsCoordinate
import org.locationtech.jts.geom.CoordinateSequence
import org.locationtech.jts.geom.CoordinateSequenceFilter
import org.locationtech.jts.geom.Envelope
import org.locationtech.jts.geom.Geometry
import org.locationtech.proj4j.CoordinateTransformFactory
import org.locationtech.proj4j.ProjCoordinate
import org.locationtech.proj4j.util.CRSCache
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val earth = Geodesic.WGS84

fun distanceMeters(first: Coordinate, second: Coordinate): Double =
    earth.Inverse(first.latitude, first.longitude, second.latitude, second.longitude).s12

fun measurePathMeters(points: List<Coordinate>): Double =
    points.zipWithNext().sumOf { (first, second) -> distanceMeters(first, second) }

fun measureAreaSquareMeters(points: List<Coordinate>): Double =
    if (points.size < 3) 0.0 else abs(ringMetrics(points).area)

internal data class SurfaceMetrics(val areaSquareMeters: Double, val perimeterMeters: Double)

internal fun measurePolygons(polygons: List<Polygon>): SurfaceMetrics {
    var area = 0.0
    var perimeter = 0.0
    for (polygon in polygons) {
        val shell = ringMetrics(polygon.shell)
        area += abs(shell.area)
        perimeter += shell.perimeter
        for (hole in polygon.holes) {
            val metrics = ringMetrics(hole)
            area -= abs(metrics.area)
            perimeter += metrics.perimeter
        }
    }
    return SurfaceMetrics(area.coerceAtLeast(0.0), perimeter)
}

private fun ringMetrics(points: List<Coordinate>): PolygonResult {
    val ring = PolygonArea(earth, false)
    for (point in points) ring.AddPoint(point.latitude, point.longitude)
    return ring.Compute(false, true)
}

/** The local azimuthal equidistant plane is centred on the observation.
 * It keeps distances from the observation in metres regardless of the database's native units.
 */
internal class LocalMetric(private val origin: Coordinate) {
    fun project(point: Coordinate): JtsCoordinate {
        if (point == origin) return JtsCoordinate(0.0, 0.0)
        val polar = earth.Inverse(origin.latitude, origin.longitude, point.latitude, point.longitude)
        val azimuth = polar.azi1 * PI / 180
        return JtsCoordinate(sin(azimuth) * polar.s12, cos(azimuth) * polar.s12)
    }

    fun unproject(x: Double, y: Double): Coordinate = atDistance(
        atan2(x, y) * 180 / PI,
        hypot(x, y),
    )

    fun atDistance(azimuth: Double, distance: Double): Coordinate {
        val point = earth.Direct(origin.latitude, origin.longitude, azimuth, distance)
        return Coordinate(point.lon2, point.lat2)
    }
}

private val epsgDefinitions = CRSCache()

internal class DatasetCrs(authority: String, code: Int, definition: String) {
    init {
        require(authority.equals("EPSG", ignoreCase = true) && code > 0 && definition.isNotBlank()) {
            "Sistema di riferimento GeoPackage non supportato: $authority:$code"
        }
    }

    private val isWgs84 = code == 4326
    private val wgs84 = epsgDefinitions.createFromName("EPSG:4326")
    private val nativeCrs = epsgDefinitions.createFromName("EPSG:$code")
    private val transforms = CoordinateTransformFactory()
    private val toNative = transforms.createTransform(wgs84, nativeCrs)
    private val fromNative = transforms.createTransform(nativeCrs, wgs84)

    fun native(point: Coordinate): JtsCoordinate {
        if (isWgs84) return JtsCoordinate(point.longitude, point.latitude)
        val output = toNative.transform(ProjCoordinate(point.longitude, point.latitude), ProjCoordinate())
        require(output.x.isFinite() && output.y.isFinite()) { "Trasformazione verso il CRS di origine non valida" }
        return JtsCoordinate(output.x, output.y)
    }

    fun geographic(point: JtsCoordinate): Coordinate {
        if (isWgs84) return Coordinate(point.x, point.y)
        val output = fromNative.transform(ProjCoordinate(point.x, point.y), ProjCoordinate())
        return Coordinate(output.x, output.y)
    }
}

/**
 * An enclosing R-Tree window for local observations. Sampling a circumscribed
 * radius leaves padding in all directions, including between sampled bearings.
 */
internal fun searchEnvelope(
    origin: Coordinate,
    radiusMeters: Double,
    toNative: (Coordinate) -> JtsCoordinate,
): Envelope {
    require(radiusMeters.isFinite() && radiusMeters >= 0)
    val bounds = Envelope(toNative(origin))
    if (radiusMeters == 0.0) return bounds
    val metric = LocalMetric(origin)
    val paddedRadius = radiusMeters * 1.02 + 0.05
    repeat(24) { index ->
        bounds.expandToInclude(toNative(metric.atDistance(index * 15.0, paddedRadius)))
    }
    return bounds
}

internal fun Geometry.toMetric(metric: LocalMetric, geographic: (JtsCoordinate) -> Coordinate): Geometry =
    copy().also { transformed ->
        transformed.apply(object : CoordinateSequenceFilter {
            override fun filter(sequence: CoordinateSequence, index: Int) {
                val point = metric.project(geographic(sequence.getCoordinate(index)))
                sequence.setOrdinate(index, 0, point.x)
                sequence.setOrdinate(index, 1, point.y)
            }

            override fun isDone() = false
            override fun isGeometryChanged() = true
        })
    }
