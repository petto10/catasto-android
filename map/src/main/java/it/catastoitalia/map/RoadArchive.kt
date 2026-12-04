package it.catastoitalia.map

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.tan

private const val PMTILES_HEADER_BYTES = 127
private const val PMTILES_INITIAL_READ = 16_384
private const val GZIP_COMPRESSION = 2
private const val MVT_VECTOR_TILE = 1

internal data class RoadTile(val zoom: Int, val x: Int, val y: Int) {
    // PMTiles v3 orders each zoom level along a Hilbert curve.
    val id: Long = tileId(zoom, x, y)
}

internal data class RoadTileRange(val zoom: Int, val x: IntRange, val y: IntRange) {
    val size: Int
        get() = (x.last - x.first + 1) * (y.last - y.first + 1)

    fun tiles(): Sequence<RoadTile> = sequence {
        for (row in y) for (column in x) yield(RoadTile(zoom, column, row))
    }
}

internal fun roadTileRanges(bounds: MapBounds): List<RoadTileRange> {
    require(
        bounds.west in -180.0..180.0 && bounds.east in -180.0..180.0 && bounds.west < bounds.east &&
            bounds.south in -WEB_MERCATOR_LIMIT..WEB_MERCATOR_LIMIT &&
            bounds.north in -WEB_MERCATOR_LIMIT..WEB_MERCATOR_LIMIT && bounds.south < bounds.north,
    ) { "Estensione stradale non valida." }
    return (0..ROAD_MAX_ZOOM).map { zoom ->
        val side = 1 shl zoom
        val x = tileX(bounds.west, side)..tileX(bounds.east, side)
        val y = tileY(bounds.north, side)..tileY(bounds.south, side)
        RoadTileRange(zoom, x, y)
    }
}

private fun tileX(longitude: Double, side: Int) =
    floor((longitude + 180.0) / 360.0 * side).toInt().coerceIn(0, side - 1)

private fun tileY(latitude: Double, side: Int) =
    floor((1.0 - asinh(tan(Math.toRadians(latitude))) / PI) / 2.0 * side)
        .toInt().coerceIn(0, side - 1)

internal fun tileId(zoom: Int, tileX: Int, tileY: Int): Long {
    var position = ((1L shl (2 * zoom)) - 1L) / 3L
    var x = tileX
    var y = tileY
    var scale = (1 shl zoom) / 2
    while (scale > 0) {
        val rx = if (x and scale != 0) 1 else 0
        val ry = if (y and scale != 0) 1 else 0
        position += scale.toLong() * scale * ((3 * rx) xor ry)
        if (ry == 0) {
            if (rx == 1) {
                x = scale - 1 - x
                y = scale - 1 - y
            }
            val swap = x
            x = y
            y = swap
        }
        scale /= 2
    }
    return position
}

internal data class RoadIndexEntry(val id: Long, val offset: Long, val size: Int)

internal fun writeRoadArchive(
    output: OutputStream,
    tileData: File,
    directory: List<RoadIndexEntry>,
    metadata: String,
    bounds: MapBounds,
) {
    val root = gzip(encodeDirectory(directory))
    if (root.size + PMTILES_HEADER_BYTES > PMTILES_INITIAL_READ) {
        throw IOException("Indice PMTiles oltre il limite del formato.")
    }
    val compressedMetadata = gzip(metadata.toByteArray(Charsets.UTF_8))
    val metadataOffset = PMTILES_HEADER_BYTES.toLong() + root.size
    val dataOffset = metadataOffset + compressedMetadata.size
    val count = directory.size.toLong()
    val header = ByteBuffer.allocate(PMTILES_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("PMTiles".toByteArray(Charsets.US_ASCII))
        put(3) // Version
        putLong(PMTILES_HEADER_BYTES.toLong())
        putLong(root.size.toLong())
        putLong(metadataOffset)
        putLong(compressedMetadata.size.toLong())
        putLong(dataOffset)
        putLong(0) // The bounded extract has no leaf directories.
        putLong(dataOffset)
        putLong(tileData.length())
        putLong(count) // Every logical tile has its own entry and content.
        putLong(count)
        putLong(count)
        put(1) // Tile data is clustered in increasing tile ID order.
        put(GZIP_COMPRESSION.toByte())
        put(GZIP_COMPRESSION.toByte())
        put(MVT_VECTOR_TILE.toByte())
        put(0)
        put(ROAD_MAX_ZOOM.toByte())
        putInt(coordinateE7(bounds.west))
        putInt(coordinateE7(bounds.south))
        putInt(coordinateE7(bounds.east))
        putInt(coordinateE7(bounds.north))
        put(12)
        putInt(coordinateE7(bounds.center.longitude))
        putInt(coordinateE7(bounds.center.latitude))
    }
    output.write(header.array())
    output.write(root)
    output.write(compressedMetadata)
    tileData.inputStream().use { it.copyTo(output) }
}

private fun coordinateE7(value: Double) = (value * 10_000_000.0).roundToInt()

internal fun encodeDirectory(directory: List<RoadIndexEntry>): ByteArray {
    val encoded = ByteArrayOutputStream()
    encoded.writeUnsignedVarint(directory.size.toLong())
    var previousId = 0L
    for (entry in directory) {
        encoded.writeUnsignedVarint(entry.id - previousId)
        previousId = entry.id
    }
    directory.forEach { encoded.writeUnsignedVarint(1) } // Run lengths
    directory.forEach { encoded.writeUnsignedVarint(it.size.toLong()) }
    var nextOffset = -1L
    for (entry in directory) {
        encoded.writeUnsignedVarint(if (entry.offset == nextOffset) 0 else entry.offset + 1)
        nextOffset = entry.offset + entry.size
    }
    return encoded.toByteArray()
}

private fun OutputStream.writeUnsignedVarint(value: Long) {
    require(value >= 0)
    var left = value
    while (left >= 128L) {
        write(((left and 127L) or 128L).toInt())
        left = left ushr 7
    }
    write(left.toInt())
}

internal fun gzip(bytes: ByteArray): ByteArray {
    val output = ByteArrayOutputStream()
    GZIPOutputStream(output).use { it.write(bytes) }
    return output.toByteArray()
}
