package it.catastoitalia.cadastre

import org.locationtech.jts.geom.Coordinate as JtsCoordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryCollection
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.geom.Polygon as JtsPolygon
import org.locationtech.jts.geom.util.GeometryFixer
import org.locationtech.jts.io.WKBReader
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal val geometryFactory = GeometryFactory()
private val envelopeLengths = intArrayOf(0, 32, 48, 48, 64)

internal fun decodeGeoPackage(
    blob: ByteArray,
    reader: WKBReader,
    expectedSrsId: Int,
): Geometry {
    require(blob.size >= 8 && blob[0] == 'G'.code.toByte() && blob[1] == 'P'.code.toByte() && blob[2] == 0.toByte()) {
        "Header geometria GeoPackage non valido"
    }
    val flags = blob[3].toInt() and 0xff
    require(flags and 0xe0 == 0) { "Tipo geometria GeoPackage non supportato" }
    val envelopeType = (flags shr 1) and 7
    require(envelopeType < envelopeLengths.size) { "Estensione GeoPackage non valida" }
    val order = if (flags and 1 == 1) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    val srsId = ByteBuffer.wrap(blob, 4, 4).order(order).int
    require(srsId == expectedSrsId) { "CRS della geometria incoerente con il layer" }
    val wkbStart = 8 + envelopeLengths[envelopeType]
    require(wkbStart < blob.size) { "Geometria WKB mancante" }
    return reader.read(blob.copyOfRange(wkbStart, blob.size))
}

internal data class PolygonalShape(val geometry: Geometry, val repaired: Boolean)

internal fun preparePolygonalShape(source: Geometry): PolygonalShape? {
    val repaired = !source.isValid
    val exposed = if (repaired) GeometryFixer.fix(source) else source
    val polygons = exposed.polygons()
    if (polygons.isEmpty()) return null
    val shape = if (polygons.size == 1) {
        polygons.single()
    } else {
        source.factory.createMultiPolygon(polygons.toTypedArray())
    }
    return PolygonalShape(shape, repaired)
}

internal fun Geometry.polygons(): List<JtsPolygon> = when {
    isEmpty -> emptyList()
    this is JtsPolygon -> listOf(this)
    this is GeometryCollection -> (0 until numGeometries).flatMap { getGeometryN(it).polygons() }
    else -> emptyList()
}

internal fun Geometry.geographicPolygons(geographic: (JtsCoordinate) -> Coordinate): List<Polygon> =
    polygons().map { polygon ->
        Polygon(
            shell = polygon.exteriorRing.coordinates.map(geographic),
            holes = (0 until polygon.numInteriorRing).map { index ->
                polygon.getInteriorRingN(index).coordinates.map(geographic)
            },
        )
    }

internal data class SpatialMatch(
    val contains: Boolean,
    val distanceMeters: Double,
    val distanceToBoundaryMeters: Double,
)

internal fun testLocation(
    shape: Geometry,
    nativePoint: JtsCoordinate,
    metric: LocalMetric,
    geographic: (JtsCoordinate) -> Coordinate,
): SpatialMatch {
    val contains = shape.covers(geometryFactory.createPoint(nativePoint))
    val origin = geometryFactory.createPoint(JtsCoordinate(0.0, 0.0))
    val boundaryDistance = shape.boundary.toMetric(metric, geographic).distance(origin)
    return SpatialMatch(
        contains = contains,
        distanceMeters = if (contains) 0.0 else boundaryDistance,
        distanceToBoundaryMeters = boundaryDistance,
    )
}
