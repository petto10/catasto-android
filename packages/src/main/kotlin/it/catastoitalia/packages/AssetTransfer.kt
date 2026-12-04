package it.catastoitalia.packages

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

internal class InvalidPackage(message: String) : IOException(message)
internal class TransferUnavailable(message: String) : IOException(message)
internal class TransferRejected(message: String) : IOException(message)

private const val MAX_MANIFEST_BYTES = 16 * 1024 * 1024
private const val MAX_REDIRECTS = 5
internal const val STREAM_BUFFER_BYTES = 128 * 1024
private val releaseHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com", "github-releases.githubusercontent.com")
private val rangePattern = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")

internal class AssetTransfer(private val checkNetwork: () -> Unit = {}) {
    suspend fun fetchManifest(): String {
        val response = connect(CATASTO_MANIFEST_URL, 0)
        try {
            requireStatus(response, setOf(HttpURLConnection.HTTP_OK))
            return response.inputStream.buffered().use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    checkNetwork()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_MANIFEST_BYTES) throw InvalidPackage("Manifest Catasto Data troppo grande.")
                    output.write(buffer, 0, count)
                }
                output.toByteArray().toString(Charsets.UTF_8)
            }
        } finally {
            response.disconnect()
        }
    }

    suspend fun fetchArchive(
        archive: RemoteArchive,
        directory: File,
        onProgress: suspend (Long) -> Unit,
    ): File {
        val parts = ArrayList<File>(archive.assets.size)
        var completedBytes = 0L
        for (asset in archive.assets) {
            val part = fetchAsset(asset, directory) { bytes -> onProgress(completedBytes + bytes) }
            parts += part
            completedBytes += asset.sizeBytes
        }
        if (parts.size == 1) return parts.single()

        val combined = directory.resolve("ricostruito.zip")
        FileOutputStream(combined).use { output ->
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            for (part in parts) {
                part.inputStream().buffered().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            output.fd.sync()
        }
        verifyFile(combined, archive.sizeBytes, archive.sha256)
        return combined
    }

    suspend fun fetchAsset(asset: RemoteAsset, directory: File, onProgress: suspend (Long) -> Unit): File {
        directory.mkdirs()
        val complete = directory.resolve(asset.name)
        val partial = directory.resolve("${asset.name}.partial")
        if (complete.exists()) {
            if (verified(complete, asset.sizeBytes, asset.sha256)) {
                onProgress(asset.sizeBytes)
                return complete
            }
            complete.delete()
        }
        if (partial.length() > asset.sizeBytes) partial.delete()
        if (partial.length() == asset.sizeBytes) {
            if (verified(partial, asset.sizeBytes, asset.sha256)) {
                moveAtomically(partial, complete)
                onProgress(asset.sizeBytes)
                return complete
            }
            partial.delete()
        }

        var offset = partial.length()
        val response = connect(asset.url, offset)
        try {
            when (response.responseCode) {
                HttpURLConnection.HTTP_PARTIAL -> try {
                    validateContentRange(response, offset, asset.sizeBytes)
                } catch (error: InvalidPackage) {
                    partial.delete()
                    throw error
                }
                HttpURLConnection.HTTP_OK -> offset = 0L
                else -> requireStatus(response, setOf(HttpURLConnection.HTTP_OK, HttpURLConnection.HTTP_PARTIAL))
            }
            if (!response.contentEncoding.isNullOrBlank() && response.contentEncoding != "identity") {
                throw InvalidPackage("Codifica inattesa dell'asset ${asset.name}.")
            }
            response.inputStream.buffered().use { input ->
                FileOutputStream(partial, offset > 0).use { output ->
                    val buffer = ByteArray(STREAM_BUFFER_BYTES)
                    var received = offset
                    onProgress(received)
                    try {
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            checkNetwork()
                            val count = input.read(buffer)
                            if (count < 0) break
                            received += count
                            if (received > asset.sizeBytes) throw InvalidPackage("Dimensione eccessiva per ${asset.name}.")
                            output.write(buffer, 0, count)
                            onProgress(received)
                        }
                    } finally {
                        output.fd.sync()
                    }
                    if (received != asset.sizeBytes) throw EOFException("Ricezione incompleta di ${asset.name}.")
                }
            }
            if (!verified(partial, asset.sizeBytes, asset.sha256)) {
                partial.delete()
                throw InvalidPackage("L'asset ${asset.name} non supera la verifica SHA-256.")
            }
            moveAtomically(partial, complete)
            return complete
        } finally {
            response.disconnect()
        }
    }

    private suspend fun connect(initialUrl: String, offset: Long): HttpURLConnection {
        var url = URI(initialUrl)
        repeat(MAX_REDIRECTS + 1) {
            currentCoroutineContext().ensureActive()
            checkNetwork()
            if (url.scheme != "https" || url.host !in releaseHosts || url.userInfo != null || url.port != -1) {
                throw TransferRejected("L'asset è ospitato su una destinazione inattesa.")
            }
            val response = (URL(url.toASCIIString()).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "CatastoItalia-Android")
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            val status = try {
                response.responseCode
            } catch (error: IOException) {
                response.disconnect()
                throw error
            }
            if (status !in setOf(301, 302, 303, 307, 308)) return response
            val location = response.getHeaderField("Location")
            response.disconnect()
            if (location == null) throw TransferRejected("Reindirizzamento GitHub privo di destinazione.")
            url = url.resolve(location)
        }
        throw TransferRejected("Troppi reindirizzamenti durante il download GitHub.")
    }

    private fun validateContentRange(response: HttpURLConnection, offset: Long, expectedBytes: Long) {
        val range = response.getHeaderField("Content-Range")?.let(rangePattern::matchEntire)
        val match = range?.groupValues
        if (match == null || match[1].toLongOrNull() != offset || match[2].toLongOrNull() != expectedBytes - 1 ||
            match[3].toLongOrNull() != expectedBytes
        ) {
            throw InvalidPackage("Dimensioni inattese durante la ripresa del download.")
        }
    }

    private fun requireStatus(response: HttpURLConnection, allowed: Set<Int>) {
        val status = response.responseCode
        if (status in allowed) return
        if (status >= 500 || status == 429 || status == 408) throw TransferUnavailable("GitHub non disponibile (HTTP $status).")
        throw TransferRejected("GitHub ha rifiutato il download (HTTP $status).")
    }
}

internal suspend fun verifyFile(file: File, bytes: Long, sha256: String) {
    if (!verified(file, bytes, sha256)) throw InvalidPackage("Dimensioni o SHA-256 non validi per ${file.name}.")
}

private suspend fun verified(file: File, bytes: Long, sha256: String): Boolean {
    if (!file.isFile || file.length() != bytes) return false
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(STREAM_BUFFER_BYTES)
    file.inputStream().buffered().use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    val hex = "0123456789abcdef"
    val encoded = buildString(64) {
        for (byte in digest.digest()) {
            val value = byte.toInt() and 0xff
            append(hex[value shr 4])
            append(hex[value and 0x0f])
        }
    }
    return encoded == sha256
}
