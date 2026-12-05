package it.catastoitalia.map

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val OPENFREEMAP_HOST = "tiles.openfreemap.org"
private const val USER_AGENT = "CatastoItalia/0.1.0-alpha01 (+https://github.com/petto10/catasto-android)"
const val MAX_ROAD_DOWNLOAD_BYTES = 50_000_000L
internal const val MAX_ROAD_TILES = 3_000
internal const val ROAD_MAX_ZOOM = 14
internal const val WEB_MERCATOR_LIMIT = 85.05112878

data class RoadDownloadProgress(val completedTiles: Int, val totalTiles: Int, val downloadedBytes: Long)

fun roadDownloadArea(center: MapPoint): MapBounds {
    val longitude = center.longitude.coerceIn(-179.0, 179.0)
    val latitude = center.latitude.coerceIn(-85.0, 85.0)
    val deltaLatitude = 5.0 / 111.2
    val deltaLongitude = deltaLatitude / cos(Math.toRadians(latitude))
    return MapBounds(
        longitude - deltaLongitude, latitude - deltaLatitude, longitude + deltaLongitude, latitude + deltaLatitude,
    )
}

fun roadDownloadTileCount(bounds: MapBounds): Int = roadTileRanges(bounds).sumOf { it.size }

/**
 * Downloads a user-selected rectangle of OpenFreeMap data with one in-flight request.
 * The 50 MB limit includes the response bytes for TileJSON and vector tiles.
 */
suspend fun downloadOfflineRoad(
    bounds: MapBounds,
    destination: File,
    onProgress: (RoadDownloadProgress) -> Unit = {},
): File = withContext(Dispatchers.IO) {
    val ranges = roadTileRanges(bounds)
    val count = ranges.sumOf { it.size }
    require(count <= MAX_ROAD_TILES) { "L'area stradale supera il limite di 3.000 tasselli." }

    val parent = checkNotNull(destination.absoluteFile.parentFile)
    if (!parent.mkdirs() && !parent.isDirectory) throw IOException("Cartella della mappa stradale non disponibile.")
    if (parent.usableSpace < MAX_ROAD_DOWNLOAD_BYTES * 2) {
        throw IOException("Servono 100 MB liberi per scaricare e installare la mappa stradale.")
    }

    val tileJsonBytes = getProviderBytes(OPENFREEMAP_TILE_JSON, 2_000_000L, acceptGzip = false)
    val tileJson = JSONObject(tileJsonBytes.toString(Charsets.UTF_8))
    val template = tileJson.getJSONArray("tiles").getString(0)
    val metadata = jsonObject(
        "name" to "Mappa stradale offline",
        "description" to "Estratto OpenFreeMap per la consultazione locale",
        "attribution" to ROAD_ATTRIBUTION,
        "vector_layers" to tileJson.getJSONArray("vector_layers"),
    )
    val tiles = ranges.flatMap { it.tiles() }.sortedBy(RoadTile::id)
    val stagingTiles = File.createTempFile("road-tiles-", ".part", parent)
    val stagingArchive = File.createTempFile("road-package-", ".part", parent)
    try {
        var received = tileJsonBytes.size.toLong()
        var written = 0L
        val directory = ArrayList<RoadIndexEntry>(count)
        onProgress(RoadDownloadProgress(0, count, received))
        stagingTiles.outputStream().buffered().use { output ->
            for ((index, tile) in tiles.withIndex()) {
                currentCoroutineContext().ensureActive()
                val tileUrl = template
                    .replace("{z}", tile.zoom.toString())
                    .replace("{x}", tile.x.toString())
                    .replace("{y}", tile.y.toString())
                val bytes = getProviderBytes(tileUrl, MAX_ROAD_DOWNLOAD_BYTES - received, acceptGzip = true)
                received += bytes.size
                val compressed = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                    bytes
                } else {
                    gzip(bytes)
                }
                directory.add(RoadIndexEntry(tile.id, written, compressed.size))
                output.write(compressed)
                written += compressed.size
                onProgress(RoadDownloadProgress(index + 1, count, received))
            }
        }

        FileOutputStream(stagingArchive).use { output ->
            writeRoadArchive(output, stagingTiles, directory, metadata.toString(), bounds)
            output.fd.sync()
        }
        if (stagingArchive.length() > MAX_ROAD_DOWNLOAD_BYTES) {
            throw IOException("Il pacchetto stradale supera il limite di 50 MB.")
        }
        currentCoroutineContext().ensureActive()
        Files.move(
            stagingArchive.toPath(), destination.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
        )
        destination
    } finally {
        stagingTiles.delete()
        stagingArchive.delete()
    }
}

private suspend fun getProviderBytes(url: String, limit: Long, acceptGzip: Boolean): ByteArray {
    if (limit <= 0) throw IOException("Il download della mappa stradale supera il limite di 50 MB.")
    val target = URI(url)
    if (target.scheme != "https" || target.host != OPENFREEMAP_HOST ||
        target.port != -1 || target.userInfo != null
    ) {
        throw IOException("Indirizzo OpenFreeMap inatteso.")
    }
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 12_000
        readTimeout = 12_000
        instanceFollowRedirects = false
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept-Encoding", if (acceptGzip) "gzip" else "identity")
    }
    try {
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) throw IOException("OpenFreeMap ha restituito HTTP $status.")
        val expectedBytes = connection.contentLengthLong
        if (expectedBytes > limit) throw IOException("Il download della mappa stradale supera il limite di 50 MB.")
        val buffer = ByteArray(16_384)
        return connection.inputStream.use { input ->
            val output = ByteArrayOutputStream()
            while (true) {
                currentCoroutineContext().ensureActive()
                val bytes = input.read(buffer)
                if (bytes < 0) break
                if (output.size().toLong() + bytes > limit) {
                    throw IOException("Il download della mappa stradale supera il limite di 50 MB.")
                }
                output.write(buffer, 0, bytes)
            }
            if (expectedBytes >= 0 && output.size().toLong() != expectedBytes) {
                throw IOException("Risposta OpenFreeMap incompleta.")
            }
            output.toByteArray()
        }
    } finally {
        connection.disconnect()
    }
}
