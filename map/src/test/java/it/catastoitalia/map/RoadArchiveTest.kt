package it.catastoitalia.map

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RoadArchiveTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun tileIdsUseThePmtilesZoomOffsetsAndHilbertOrder() {
        assertEquals(0L, tileId(0, 0, 0))
        assertEquals(1L, tileId(1, 0, 0))
        assertEquals(2L, tileId(1, 0, 1))
        assertEquals(3L, tileId(1, 1, 1))
        assertEquals(4L, tileId(1, 1, 0))
        assertEquals(5L, tileId(2, 0, 0))
        assertEquals(20L, tileId(2, 3, 0))
        val ids = (0..15).flatMap { x -> (0..15).map { y -> tileId(4, x, y) } }
        assertEquals((85L..340L).toList(), ids.sorted())
    }

    @Test
    fun smallRoadAreaStaysWithinProviderTileLimit() {
        val milano = MapPoint(9.19, 45.4642)
        val area = roadDownloadArea(milano)
        assertTrue(area.contains(milano))
        assertTrue(roadDownloadTileCount(area) in 10..500)
        val ranges = roadTileRanges(area)
        assertEquals(1, ranges.first().size)
        assertEquals(ROAD_MAX_ZOOM, ranges.last().zoom)
        assertThrows(IllegalArgumentException::class.java) {
            roadDownloadTileCount(MapBounds(9.0, 45.0, 8.0, 46.0))
        }
    }

    @Test
    fun archiveRoundTripRetainsDirectoryAndCompressedTileBytes() {
        val tile1 = gzip(byteArrayOf(1, 2, 3))
        val tile2 = gzip(byteArrayOf(4, 5))
        val tileData = temporaryFolder.newFile().apply { writeBytes(tile1 + tile2) }
        val index = listOf(RoadIndexEntry(0, 0, tile1.size), RoadIndexEntry(4, tile1.size.toLong(), tile2.size))
        val out = ByteArrayOutputStream()
        val bounds = roadDownloadArea(MapPoint(9.19, 45.4642))
        writeRoadArchive(out, tileData, index, "{}", bounds)
        val archive = out.toByteArray()
        val header = ByteBuffer.wrap(archive).order(ByteOrder.LITTLE_ENDIAN)
        assertArrayEquals("PMTiles".toByteArray(), archive.copyOfRange(0, 7))
        assertEquals(3.toByte(), header.get(7))
        assertEquals(127L, header.getLong(8))
        val rootLength = header.getLong(16).toInt()
        val root = GZIPInputStream(archive.copyOfRange(127, 127 + rootLength).inputStream()).use { it.readBytes() }
        assertArrayEquals(byteArrayOf(2, 0, 4, 1, 1, tile1.size.toByte(), tile2.size.toByte(), 1, 0), root)
        val tileOffset = header.getLong(56).toInt()
        assertArrayEquals(tile1 + tile2, archive.copyOfRange(tileOffset, archive.size))
    }

    @Test
    fun optInDownloadsARealBizzaroneOpenfreemapExtract() = runBlocking {
        assumeTrue(
            "Abilitare con CATASTO_VERIFY_OPENFREEMAP=1.",
            System.getenv("CATASTO_VERIFY_OPENFREEMAP") == "1",
        )
        val target = System.getenv("CATASTO_PROBE_ROAD_OUTPUT")
            ?.let(::File) ?: temporaryFolder.newFile("bizzarone.pmtiles")
        val bounds = roadDownloadArea(MapPoint(8.9407448, 45.835586))
        val count = roadDownloadTileCount(bounds)
        val events = mutableListOf<RoadDownloadProgress>()
        assertEquals(target, downloadOfflineRoad(bounds, target) { events.add(it) })
        assertEquals(count + 1, events.size)
        assertEquals(count, events.last().completedTiles)
        assertTrue(events.last().downloadedBytes in 1..MAX_ROAD_DOWNLOAD_BYTES)
        assertTrue(target.length() > 127)
        assertEquals("PMTiles", target.inputStream().use { it.readNBytes(7).toString(Charsets.UTF_8) })
    }
}
