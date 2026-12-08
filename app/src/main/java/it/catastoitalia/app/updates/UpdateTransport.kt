package it.catastoitalia.app.updates

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

internal class InvalidUpdate(message: String) : IOException(message)

internal class UpdateTransport(
    private val connect: (URI) -> HttpURLConnection = { it.toURL().openConnection() as HttpURLConnection },
) {
    suspend fun findRelease(installed: InstalledVersion): UpdateRelease? {
        var page = 1
        var selected: UpdateRelease? = null
        do {
            currentCoroutineContext().ensureActive()
            val response = open(releasesUrl(page), accept = "application/vnd.github+json")
            val nextPage = response.use {
                val possible = JSONArray(it.body.readBounded(12 * 1024 * 1024))
                val matching = (0 until possible.length()).asSequence().mapNotNull { index ->
                    possible.optJSONObject(index)?.let(UpdateRelease::fromGitHub)
                }.toList()
                selected = chooseRelease(installed, listOfNotNull(selected) + matching)
                it.connection.getHeaderField("Link")?.contains("rel=\"next\"") == true
            }
            page++
        } while (nextPage)
        return selected
    }

    suspend fun download(
        release: UpdateRelease,
        partial: File,
        mayTransfer: () -> Boolean,
        progress: suspend (Long) -> Unit,
    ): String {
        if (!mayTransfer()) throw IOException("Connessione richiesta")
        val expected = open(release.assetUrl(CHECKSUM_ASSET)).use {
            checksumFor(it.body.readBounded(4 * 1024), release.apkName)
        } ?: throw InvalidUpdate("Checksum dell’APK assente o non valido.")
        if (release.assetDigest != null && release.assetDigest != expected) throw InvalidUpdate("Impronte del rilascio discordanti.")

        if (partial.length() > release.apkBytes && !partial.delete()) throw IOException("Archivio parziale non eliminabile")
        var offset = partial.length()
        if (offset != release.apkBytes) {
            val byteRange = "bytes=$offset-".takeIf { offset > 0L }
            open(release.assetUrl(release.apkName), range = byteRange).use { response ->
                when (response.connection.responseCode) {
                    200 -> offset = 0L
                    206 -> {
                        val expectedRange = "bytes $offset-${release.apkBytes - 1}/${release.apkBytes}"
                        if (offset == 0L || response.connection.getHeaderField("Content-Range") != expectedRange) {
                            throw InvalidUpdate("Intervallo del download non valido.")
                        }
                    }
                    else -> throw IOException("Download non disponibile")
                }
                val declaredLength = response.connection.contentLengthLong
                if (declaredLength >= 0L && declaredLength != release.apkBytes - offset) throw InvalidUpdate("Dimensione dell’APK inattesa.")
                var transferred = offset
                var previousProgress = offset
                progress(transferred)
                FileOutputStream(partial, offset > 0L).buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (!mayTransfer()) throw IOException("Connessione richiesta")
                        val count = response.body.read(buffer)
                        if (count < 0) break
                        transferred += count
                        if (transferred > release.apkBytes) throw InvalidUpdate("Dimensione dell’APK inattesa.")
                        output.write(buffer, 0, count)
                        if (transferred - previousProgress >= 1024 * 1024L) {
                            progress(transferred)
                            previousProgress = transferred
                        }
                    }
                }
                if (transferred != release.apkBytes) throw IOException("Trasferimento interrotto")
            }
        }
        progress(release.apkBytes)
        if (partial.sha256() != expected) throw InvalidUpdate("SHA-256 dell’APK non corrispondente.")
        return expected
    }

    private fun open(initial: URI, accept: String = "application/octet-stream", range: String? = null): Response {
        var uri = initial
        repeat(5) {
            if (!authorizedGithubHost(uri)) throw InvalidUpdate("Destinazione di download non autorizzata.")
            val connection = connect(uri)
            var retain = false
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 12_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", "Catasto-Italia-Android")
                connection.setRequestProperty("Accept", accept)
                connection.setRequestProperty("Accept-Encoding", "identity")
                range?.let { connection.setRequestProperty("Range", it) }
                when (connection.responseCode) {
                    200, 206 -> {
                        val response = Response(connection, connection.inputStream)
                        retain = true
                        return response
                    }
                    301, 302, 303, 307, 308 -> uri = uri.resolve(connection.getHeaderField("Location")
                        ?: throw IOException("Reindirizzamento privo di destinazione"))
                    404, 410 -> throw InvalidUpdate("File di aggiornamento non disponibile.")
                    else -> throw IOException("GitHub non raggiungibile")
                }
            } finally {
                if (!retain) connection.disconnect()
            }
        }
        throw IOException("Troppi reindirizzamenti")
    }

    private class Response(val connection: HttpURLConnection, val body: InputStream) : Closeable {
        override fun close() {
            try {
                body.close()
            } finally {
                connection.disconnect()
            }
        }
    }
}

private fun InputStream.readBounded(maximum: Int): String {
    val bytes = ByteArrayOutputStream()
    val buffer = ByteArray(8 * 1024)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        if (count > maximum - bytes.size()) throw InvalidUpdate("Risposta GitHub troppo grande.")
        bytes.write(buffer, 0, count)
    }
    return bytes.toString(Charsets.UTF_8.name())
}

internal fun ByteArray.sha256(): String = MessageDigest.getInstance("SHA-256").digest(this).hex()

internal fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { stream ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().hex()
}

private fun ByteArray.hex(): String = joinToString("") { "%02x".format(Locale.ROOT, it) }
