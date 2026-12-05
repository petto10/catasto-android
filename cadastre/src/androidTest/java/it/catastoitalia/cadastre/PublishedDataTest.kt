package it.catastoitalia.cadastre

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Runs against original Catasto Data assets supplied by the release-fixture script.
 * Use requireFixtures=true in CI to fail when an asset is unavailable.
 */
@RunWith(AndroidJUnit4::class)
class PublishedDataTest {
    @Test
    fun bizzaroneSearchAndGpsUseRealGeoPackageAndSharedBoundary() {
        CadastreDatabase(fixture("bizzaronePath"), "A898", "fixture").use { db ->
            val parcel = db.search(ParcelQuery("a898", "_", 4, "0001", "0", "0")).single()
            assertEquals("A898_000400.1", parcel.reference)
            assertEquals("fixture", parcel.key.version)
            assertEquals(parcel.reference, db.find(parcel.key.fid)?.reference)
            assertTrue(parcel.areaSquareMeters!! > 0)
            assertTrue(parcel.perimeterMeters!! > 0)
            val interior = Coordinate(8.940744843221141, 45.835586)
            assertEquals(parcel.key, db.candidates(interior, 0.0).single().parcel.key)

            val fix = GpsFix(interior, 1.0, 1)
            val noCatalog = assessPosition(fix, listOf(db), emptyList())
            assertEquals(PositionReason.CATALOG_COVERAGE_UNCONFIRMED, noCatalog.reason)
            val catalogue = GpsCatalog(fixture("catalogPath")).use { it.candidates(interior, 30.0) }
            val precise = assessPosition(fix, listOf(db), catalogue)
            assertEquals(Reliability.RELIABLE, precise.status)
            assertEquals(PositionReason.RELIABLE_INTERIOR, precise.reason)
            assertEquals(3.0, precise.uncertaintyRadiusMeters, 0.0)
            assertEquals(5.15, precise.boundaryDistanceMeters!!, 0.2)

            val shared = GpsFix(Coordinate(8.94062464, 45.835630120000005), 1.0, 1)
            val result = assessPosition(shared, listOf(db), emptyList())
            assertEquals(Reliability.AMBIGUOUS, result.status)
            assertEquals(PositionReason.MULTIPLE_COMPATIBLE_PARCELS, result.reason)
            assertTrue(result.nearBoundary)
            assertTrue(result.boundaryDistanceMeters!! < 0.10)
            assertTrue(result.candidates.map { it.parcel.reference }.containsAll(
                listOf("A898_000400.1", "A898_000400.14"),
            ))
        }
    }

    @Test
    fun milanoFindsAllMatchingFidsAndGpsUsesSpatialIndex() {
        CadastreDatabase(fixture("milanoPath"), "F205", "fixture").use { db ->
            val repeated = db.search(ParcelQuery("F205", "", 676, "acqua228", "0", "0"))
            assertTrue(repeated.size >= 2)
            assertEquals(setOf("F205_067600.ACQUA228"), repeated.map { it.reference }.toSet())
            assertEquals(repeated.size, repeated.map { it.key.fid }.toSet().size)
            val target = db.search(ParcelQuery("F205", "", 702, "1", "0", "0"))
                .first { it.reference == "F205_070200.1" }
            val coordinate = Coordinate(9.193456585199701, 45.394594795)
            val hits = db.candidates(coordinate, 0.0)
            assertTrue(hits.any { it.parcel.key == target.key && it.contains })
            val catalogue = GpsCatalog(fixture("catalogPath")).use { it.candidates(coordinate, 30.0) }
            val assessment = assessPosition(GpsFix(coordinate, 1.0, 1), listOf(db), catalogue)
            assertTrue(assessment.candidates.any { it.parcel.key == target.key })
            assertEquals(Reliability.RELIABLE, assessment.status)
            assertEquals(70.44, assessment.boundaryDistanceMeters!!, 0.4)
        }
    }

    @Test
    fun catalogUsesHistoricalCodesAndReportsUninstalledNeighbors() {
        GpsCatalog(fixture("catalogPath")).use { catalog ->
            val magasa = catalog.candidates(Coordinate(10.636074622006788, 45.77882873858451), 0.0).single()
            assertEquals("E800", magasa.cadastralCode)
            assertEquals("Magasa", magasa.adminName)
            val valvestino = catalog.candidates(Coordinate(10.591139744215393, 45.76290305729364), 0.0).single()
            assertEquals("L468", valvestino.cadastralCode)
            assertEquals("Valvestino", valvestino.adminName)
            val lirio = catalog.candidates(Coordinate(9.257050679110513, 44.99784286176123), 0.0).single()
            assertEquals("E608", lirio.cadastralCode)
            assertEquals("F417", lirio.adminCadastralCode)
            assertEquals("Montalto Pavese", lirio.adminName)
            val border = GpsFix(Coordinate(8.937802605046762, 45.829196960061125), 4.0, 1)
            val adjacent = catalog.candidates(border.coordinate, 4.0 + CATALOG_ALLOWANCE_METERS)
            assertTrue(adjacent.map { it.cadastralCode }.containsAll(listOf("A898", "L640")))
            CadastreDatabase(fixture("bizzaronePath"), "A898", "fixture").use { db ->
                val result = assessPosition(border, listOf(db), adjacent)
                assertEquals(Reliability.AMBIGUOUS, result.status)
                assertEquals(PositionReason.ADJACENT_DATA_MISSING, result.reason)
                assertTrue(result.missingMunicipalities.any { it.cadastralCode == "L640" })
            }
        }
    }

    private fun fixture(argument: String): File {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().context
        val path = args.getString(argument)?.let { configured ->
            File(configured).let { if (it.isAbsolute) it else File(context.filesDir, configured) }
        }
        val available = path?.isFile == true && path.canRead()
        if (args.getString("requireFixtures").toBoolean()) {
            check(available) { "Fixture non disponibile: $argument → $path" }
        }
        assumeTrue("Fixture non disponibile: $argument", available)
        return checkNotNull(path)
    }
}
