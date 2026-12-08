package it.catastoitalia.app.updates

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

class UpdateTransportTest {
    @get:Rule val folder = TemporaryFolder()
    private val binary = ByteArray(16) { it.toByte() }
    private val release = UpdateRelease("v0.3.0-beta.1", 5, binary.size.toLong(), "", null)
    private val checksum = "${binary.sha256()}  ${release.apkName}\n".toByteArray()

    @Test
    fun resumesAnInterruptedTransferWithMatchingRangeAndDigest() = runBlocking {
        val file = folder.newFile()
        val progress = mutableListOf<Long>()
        file.writeBytes(binary.copyOf(5))
        val apk = FakeConnection(release.assetUrl(release.apkName), 206, binary.copyOfRange(5, binary.size),
            mapOf("Content-Range" to "bytes 5-15/16"))
        val transport = UpdateTransport { uri ->
            if (uri.path.endsWith(CHECKSUM_ASSET)) FakeConnection(uri, 200, checksum) else apk
        }
        assertEquals(binary.sha256(), transport.download(release, file, { true }, progress::addProgress))
        assertEquals("bytes=5-", apk.getRequestProperty("Range"))
        assertEquals(listOf(5L, 16L), progress)
        assertArrayEquals(binary, file.readBytes())
    }

    @Test
    fun keepsPartialBytesOnInterruptionAndRejectsSameLengthCorruption() {
        val partial = folder.newFile()
        val truncated = UpdateTransport { uri ->
            if (uri.path.endsWith(CHECKSUM_ASSET)) FakeConnection(uri, 200, checksum)
            else FakeConnection(uri, 200, binary.copyOf(7), reportedLength = -1)
        }
        assertThrows(IOException::class.java) { runBlocking { truncated.download(release, partial, { true }) {} } }
        assertEquals(7, partial.length())
        val tampered = UpdateTransport { uri ->
            if (uri.path.endsWith(CHECKSUM_ASSET)) FakeConnection(uri, 200, checksum)
            else FakeConnection(uri, 200, ByteArray(binary.size))
        }
        assertThrows(InvalidUpdate::class.java) { runBlocking { tampered.download(release, partial, { true }) {} } }
    }

    @Test
    fun restartsIfGitHubReturnsTheCompleteApkAndPreservesPartialForWrongRange() = runBlocking {
        val partial = folder.newFile()
        partial.writeBytes(byteArrayOf(125, 126))
        val wrongRange = UpdateTransport { uri ->
            if (uri.path.endsWith(CHECKSUM_ASSET)) FakeConnection(uri, 200, checksum)
            else FakeConnection(uri, 206, binary.copyOfRange(1, binary.size), mapOf("Content-Range" to "bytes 1-15/16"))
        }
        assertThrows(InvalidUpdate::class.java) { runBlocking { wrongRange.download(release, partial, { true }) {} } }
        assertArrayEquals(byteArrayOf(125, 126), partial.readBytes())
        val complete = UpdateTransport { uri ->
            if (uri.path.endsWith(CHECKSUM_ASSET)) FakeConnection(uri, 200, checksum) else FakeConnection(uri, 200, binary)
        }
        assertEquals(binary.sha256(), complete.download(release, partial, { true }) {})
        assertArrayEquals(binary, partial.readBytes())
    }

    @Test
    fun neverMakesUnsupportedRedirectRequests() {
        var second: URI? = null
        val transport = UpdateTransport { uri ->
            if (uri.path.endsWith(CHECKSUM_ASSET)) FakeConnection(uri, 302, ByteArray(0),
                mapOf("Location" to "https://github.com.invalid.example/SHA256SUMS.txt"))
            else FakeConnection(uri.also { second = it }, 200, checksum)
        }
        assertThrows(InvalidUpdate::class.java) { runBlocking { transport.download(release, folder.newFile(), { true }) {} } }
        assertNull(second)
    }

    private class FakeConnection(
        uri: URI,
        private val status: Int,
        private val bytes: ByteArray,
        private val headers: Map<String, String> = emptyMap(),
        private val reportedLength: Long = bytes.size.toLong(),
    ) : HttpURLConnection(uri.toURL()) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getInputStream() = ByteArrayInputStream(bytes)
        override fun getHeaderField(name: String) = headers[name]
        override fun getContentLengthLong() = reportedLength
    }
}

private suspend fun MutableList<Long>.addProgress(value: Long) { add(value) }
