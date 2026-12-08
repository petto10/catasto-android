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
    fun estimatesStationaryFixWithoutAnOutlierAndEnclosesRetainedAccuracyDiscs() {
        val origin = Coordinate(9.0, 45.0)
        val local = LocalMetric(origin)
        val fixes = listOf(
            GpsFix(local.unproject(-1.0, 0.3), 4.0, 0),
            GpsFix(local.unproject(0.5, 0.5), 4.0, 5_000),
            GpsFix(local.unproject(0.7, -0.5), 4.0, 10_000),
            GpsFix(local.unproject(-0.2, 0.2), 5.0, 15_000),
            GpsFix(local.unproject(800.0, 100.0), 2.0, 20_000),
        )
        val refinement = refineFix(fixes) as FixRefinement.Success
        val estimate = refinement.fix
        assertTrue(distanceMeters(origin, estimate.coordinate) < 1)
        assertEquals(4, refinement.usedSamples)
        assertEquals(15_000L, estimate.elapsedMillis)
        val requiredRadius = fixes.take(4).maxOf {
            distanceMeters(estimate.coordinate, it.coordinate) + it.accuracyMeters
        }
        assertEquals(requiredRadius, estimate.accuracyMeters, 1e-8)
        assertNull(estimateFix(fixes.take(2)))
    }

    @Test
    fun rejectsInsufficientTimeSpanAndGroupsBurstSamples() {
        val origin = Coordinate(9.0, 45.0)
        fun fixes(vararg millis: Long) = millis.map { GpsFix(origin, 4.0, it) }
        assertEquals(
            FixRefinement.Rejected(FixRefinementFailure.INSUFFICIENT_SAMPLES),
            refineFix(fixes(50, 100, 150, 200)),
        )
        assertEquals(
            FixRefinement.Rejected(FixRefinementFailure.INSUFFICIENT_TIME_SPAN),
            refineFix(fixes(0, 1_000, 2_500, 7_000)),
        )
    }

    @Test
    fun refinementExcludesObservationsOutsideTheWindowAndRequiresAFreshEnding() {
        val origin = Coordinate(9.0, 45.0)
        fun fixes(vararg millis: Long) = millis.map { GpsFix(origin, 4.0, it) }
        assertEquals(
            FixRefinement.Rejected(FixRefinementFailure.STALE_OBSERVATIONS),
            refineFix(fixes(9_000, 10_000, 15_000, 20_000, 23_000, 32_000), 30_000),
        )
        val refined = refineFix(fixes(9_000, 10_000, 15_000, 20_000, 28_000, 32_000), 30_000)
            as FixRefinement.Success
        assertEquals(4, refined.usedSamples)
        assertEquals(28_000L, refined.fix.elapsedMillis)
        assertTrue(refined.fix.accuracyMeters >= 4.0)
    }

    @Test
    fun rejectsCoherentMovementBetweenTwoClusters() {
        val origin = Coordinate(9.0, 45.0)
        val local = LocalMetric(origin)
        val initial = (0..5).map { GpsFix(local.unproject(it * 0.15, 0.0), 2.0, it * 2_000L) }
        val relocated = (0..2).map { GpsFix(local.unproject(25.0 + it * 0.15, 0.0), 2.0, 16_000 + it * 2_000L) }
        assertEquals(FixRefinement.Rejected(FixRefinementFailure.MOVEMENT), refineFix(initial + relocated))
    }

    @Test
    fun extendedRefinementRequiresRecentObservationsAcrossTheSelectedWindow() {
        val origin = Coordinate(9.0, 45.0)
        val local = LocalMetric(origin)
        val startedAt = 30_000L
        val endedAt = 150_000L
        val distinctFixes = (0..12).map { index ->
            GpsFix(local.unproject(if (index % 2 == 0) 0.6 else -0.6, 0.0), 6.0, startedAt + index * 10_000L)
        }
        val excluded = listOf(
            GpsFix(local.unproject(500.0, 0.0), 2.0, startedAt - 1),
            GpsFix(local.unproject(500.0, 0.0), 2.0, endedAt + 1),
        )
        val refined = refineFix(distinctFixes + excluded, endedAt, startedAt) as FixRefinement.Success
        assertEquals(distinctFixes.size, refined.usedSamples)
        assertEquals(endedAt, refined.fix.elapsedMillis)
        assertTrue(refined.fix.accuracyMeters > 6.0)
        assertEquals(FixRefinement.Rejected(FixRefinementFailure.INSUFFICIENT_TIME_SPAN),
            refineFix(distinctFixes.takeLast(3), endedAt, startedAt))
        assertEquals(FixRefinement.Rejected(FixRefinementFailure.STALE_OBSERVATIONS),
            refineFix(distinctFixes.dropLast(1), endedAt, startedAt))
    }

    @Test
    fun aSingleOutlierAmongThreeSamplesDoesNotEstablishMovement() {
        val local = LocalMetric(Coordinate(9.0, 45.0))
        val fixes = listOf(
            GpsFix(local.unproject(0.0, 0.0), 3.0, 0L),
            GpsFix(local.unproject(80.0, 0.0), 3.0, 6_000L),
            GpsFix(local.unproject(0.8, 0.0), 3.0, 12_000L),
        )
        assertEquals(FixRefinement.Rejected(FixRefinementFailure.INSUFFICIENT_SAMPLES), refineFix(fixes))
    }

    @Test
    fun rejectsTemporaryMovementEvenIfTheUserReturnsToTheStart() {
        val local = LocalMetric(Coordinate(9.0, 45.0))
        val fixes = (0..10).map { index ->
            val x = if (index in 4..6) 25.0 else 0.0
            GpsFix(local.unproject(x, 0.0), 2.0, index * 2_000L)
        }
        assertEquals(FixRefinement.Rejected(FixRefinementFailure.MOVEMENT), refineFix(fixes))
    }

    @Test
    fun classifiesAParcelOnlyWhenCoverageAndBoundaryPermitIt() {
        val coord = Coordinate(9.0, 45.0)
        val parcel = Parcel(ParcelKey("A898", "v1", 1), "", 4, "1", "0", "0",
            "A898_000400.1", 1.0, 4.0, coord, emptyList(), false)
        val hit = ParcelCandidate(parcel, true, 6.0, 0.0, false)
        val home = MunicipalityMatch("A898", null, "Bizzarone", null, true, 0.0, 200.0)
        val missing = MunicipalityMatch("L640", null, "Valmorea", null, false, 1.0, 1.0)
        val nearby = home.copy(distanceToBoundaryMeters = 29.0)
        fun reason(
            hits: List<ParcelCandidate> = listOf(hit),
            missingPlaces: List<MunicipalityMatch> = emptyList(),
            municipalities: List<MunicipalityMatch> = listOf(home),
            radius: Double = 5.0,
        ) = positionReason(hits, missingPlaces, municipalities, radius)

        val interior = reason()
        assertEquals(PositionReason.RELIABLE_INTERIOR, interior)
        assertEquals(Reliability.RELIABLE, interior.reliability)
        val boundary = reason(radius = 6.0)
        assertEquals(PositionReason.NEAR_PARCEL_BOUNDARY, boundary)
        assertEquals(Reliability.CAUTION, boundary.reliability)
        assertEquals(PositionReason.CATALOG_COVERAGE_UNCONFIRMED, reason(municipalities = emptyList()))
        assertEquals(PositionReason.CATALOG_COVERAGE_UNCONFIRMED, reason(municipalities = listOf(nearby)))
        assertEquals(PositionReason.INVALID_SOURCE_GEOMETRY, reason(hits = listOf(hit.copy(repaired = true))))
        val incomplete = reason(missingPlaces = listOf(missing))
        assertEquals(PositionReason.ADJACENT_DATA_MISSING, incomplete)
        assertEquals(Reliability.AMBIGUOUS, incomplete.reliability)
        val second = parcel.copy(key = parcel.key.copy(fid = 2))
        val multiple = reason(hits = listOf(hit, hit.copy(parcel = second, contains = false, distanceMeters = 1.0)))
        assertEquals(PositionReason.MULTIPLE_COMPATIBLE_PARCELS, multiple)
        assertEquals(Reliability.AMBIGUOUS, multiple.reliability)
        assertEquals(PositionReason.PARCEL_OUTSIDE_FIX_CENTRE, reason(hits = listOf(hit.copy(contains = false))))
    }

    @Test
    fun normalizesOnlyNumericParcelLeadingZeros() {
        assertEquals("12", normalizeParcelNumber(" 0012 "))
        assertEquals("0", normalizeParcelNumber("0000"))
        assertEquals("ACQUA228", normalizeParcelNumber("acqua228"))
        assertEquals("003STRADA", normalizeParcelNumber("003strada"))
    }
}
