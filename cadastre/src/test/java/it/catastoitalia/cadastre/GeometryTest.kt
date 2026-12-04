package it.catastoitalia.cadastre

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.locationtech.jts.geom.Coordinate as JtsCoordinate
import org.locationtech.jts.io.WKBReader
import org.locationtech.jts.io.WKBWriter
import org.locationtech.jts.io.WKTReader
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GeometryTest {
    @Test
    fun parsesGeoPackageFlagsAndValidatesSrs() {
        val shape = WKTReader().read("POLYGON ((8 45, 9 45, 9 46, 8 45))")
        val wkb = WKBWriter().write(shape)
        for ((flags, endian, envelopeBytes) in listOf(
            Triple(3, ByteOrder.LITTLE_ENDIAN, 32),
            Triple(0, ByteOrder.BIG_ENDIAN, 0),
        )) {
            val blob = ByteBuffer.allocate(8 + envelopeBytes + wkb.size).order(endian)
                .put('G'.code.toByte()).put('P'.code.toByte()).put(0).put(flags.toByte()).putInt(6706)
                .put(ByteArray(envelopeBytes)).put(wkb).array()
            assertTrue(shape.equalsExact(decodeGeoPackage(blob, WKBReader(), 6706)))
            val mismatch = runCatching { decodeGeoPackage(blob, WKBReader(), 4326) }
            assertTrue(mismatch.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test
    fun honorsHolesAndSharedBoundary() {
        val reader = WKTReader()
        val west = reader.read(
            "MULTIPOLYGON (((9 45, 9.01 45, 9.01 45.01, 9 45.01, 9 45)," +
                "(9.003 45.003, 9.003 45.007, 9.007 45.007, 9.007 45.003, 9.003 45.003))," +
                "((8.99 45, 8.995 45, 8.995 45.01, 8.99 45.01, 8.99 45)))",
        )
        val east = reader.read("POLYGON ((9.01 45, 9.02 45, 9.02 45.01, 9.01 45.01, 9.01 45))")
        val shared = Coordinate(9.01, 45.005)
        val hole = Coordinate(9.005, 45.005)
        fun locate(shape: org.locationtech.jts.geom.Geometry, point: Coordinate): SpatialMatch =
            testLocation(shape, JtsCoordinate(point.longitude, point.latitude), LocalMetric(point)) {
                Coordinate(it.x, it.y)
            }
        assertTrue(locate(west, shared).contains)
        assertTrue(locate(east, shared).contains)
        assertFalse(locate(west, hole).contains)
        assertTrue(locate(west, hole).distanceMeters > 100)
    }

    @Test
    fun repairsCopyOfInvalidGeometry() {
        val bow = WKTReader().read("POLYGON ((9 45, 9.01 45.01, 9 45.01, 9.01 45, 9 45))")
        val originalBytes = WKBWriter().write(bow)
        val prepared = preparePolygonalShape(bow)
        assertNotNull(prepared)
        assertTrue(prepared!!.repaired)
        assertTrue(prepared.geometry.isValid)
        assertFalse(bow.isValid)
        assertTrue(originalBytes.contentEquals(WKBWriter().write(bow)))
    }

    @Test
    fun usesEpsgMetadataAndTraditionalXyOrder() {
        val geographic = DatasetCrs("EPSG", 6706, "GEOGCS[\"RDN2008\"]")
        val point = Coordinate(8.940744843221141, 45.835586)
        assertEquals(point.longitude, geographic.native(point).x, 1e-8)
        assertEquals(point.latitude, geographic.native(point).y, 1e-8)
        val projected = DatasetCrs("EPSG", 32632, "PROJCS[\"WGS 84 / UTM zone 32N\"]")
        val native = projected.native(Coordinate(9.0, 45.0))
        assertEquals(500000.0, native.x, 0.001)
        assertEquals(4982950.4, native.y, 0.1)
        assertEquals(9.0, projected.geographic(native).longitude, 1e-8)
        assertEquals(45.0, projected.geographic(native).latitude, 1e-8)
    }

    @Test
    fun geometricMetricsAccountForHoles() {
        val origin = Coordinate(9.0, 45.0)
        val metric = LocalMetric(origin)
        fun square(a: Double, b: Double) = listOf(
            metric.unproject(a, a), metric.unproject(b, a), metric.unproject(b, b),
            metric.unproject(a, b), metric.unproject(a, a),
        )
        val full = square(0.0, 100.0)
        val hole = square(25.0, 75.0)
        val measure = measurePolygons(listOf(Polygon(full, listOf(hole))))
        assertEquals(7500.0, measure.areaSquareMeters, 0.02)
        assertEquals(600.0, measure.perimeterMeters, 0.001)
        assertEquals(100.0, distanceMeters(full[0], full[1]), 1e-6)
    }

    @Test
    fun estimatesStationaryFixWithoutAnOutlierAndDoesNotInflatePrecision() {
        val origin = Coordinate(9.0, 45.0)
        val local = LocalMetric(origin)
        val fixes = listOf(
            GpsFix(local.unproject(-1.0, 0.3), 4.0, 0),
            GpsFix(local.unproject(0.5, 0.5), 4.0, 5_000),
            GpsFix(local.unproject(800.0, 100.0), 2.0, 10_000),
            GpsFix(local.unproject(0.7, -0.5), 4.0, 15_000),
            GpsFix(local.unproject(-0.2, 0.2), 5.0, 20_000),
        )
        val estimate = estimateFix(fixes)
        assertNotNull(estimate)
        assertTrue(distanceMeters(origin, estimate!!.coordinate) < 1)
        assertEquals(4.0, estimate.accuracyMeters, 0.0)
        assertEquals(20_000L, estimate.elapsedMillis)
        assertNull(estimateFix(fixes.take(2)))
    }

    @Test
    fun classifiesAParcelOnlyWhenCoverageAndBoundaryPermitIt() {
        val coord = Coordinate(9.0, 45.0)
        val parcel = Parcel(ParcelKey("A898", "v1", 1), "", 4, "1", "0", "0",
            "A898_000400.1", 1.0, 4.0, coord, emptyList(), false)
        val hit = ParcelCandidate(parcel, true, 6.0, 0.0, false)
        val missing = MunicipalityMatch("L640", null, "Valmorea", null, false, 1.0, 1.0)
        assertEquals(Reliability.RELIABLE, reliabilityFor(listOf(hit), emptyList(), 5.0))
        assertEquals(Reliability.CAUTION, reliabilityFor(listOf(hit), emptyList(), 6.0))
        assertEquals(Reliability.CAUTION, reliabilityFor(listOf(hit.copy(repaired = true)), emptyList(), 5.0))
        assertEquals(Reliability.AMBIGUOUS, reliabilityFor(listOf(hit), listOf(missing), 5.0))
        assertEquals(Reliability.AMBIGUOUS, reliabilityFor(listOf(hit, hit.copy(contains = false)), emptyList(), 5.0))
        assertEquals(Reliability.AMBIGUOUS, reliabilityFor(listOf(hit.copy(contains = false)), emptyList(), 5.0))
    }

    @Test
    fun normalizesOnlyNumericParcelLeadingZeros() {
        assertEquals("12", normalizeParcelNumber(" 0012 "))
        assertEquals("0", normalizeParcelNumber("0000"))
        assertEquals("ACQUA228", normalizeParcelNumber("acqua228"))
        assertEquals("003STRADA", normalizeParcelNumber("003strada"))
    }
}
