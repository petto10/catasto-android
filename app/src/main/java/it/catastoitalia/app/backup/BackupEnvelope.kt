package it.catastoitalia.app.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private val magic = "CATZENC1".toByteArray(Charsets.US_ASCII)
private const val SALT_BYTES = 16
private const val NONCE_PREFIX_BYTES = 8
private const val TAG_BYTES = 16
private const val CHUNK_BYTES = 1024 * 1024
private const val ITERATIONS = 310_000
private val random = SecureRandom()

internal fun isEncryptedBackup(input: InputStream): Boolean = DataInputStream(input).let { stream ->
    val bytes = ByteArray(magic.size)
    try {
        stream.readFully(bytes)
        bytes.contentEquals(magic)
    } catch (_: java.io.EOFException) {
        false
    }
}

/** Fixed-size authenticated records keep AES-GCM streaming even on providers that buffer an entire message. */
internal class EncryptedBackupOutput(output: OutputStream, password: CharArray) : OutputStream() {
    private val raw = DataOutputStream(output)
    private val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
    private val prefix = ByteArray(NONCE_PREFIX_BYTES).also(random::nextBytes)
    private val header = magic + salt + prefix
    private val key = backupKey(password, salt)
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val buffer = ByteArray(CHUNK_BYTES)
    private var count = 0
    private var index = 0
    private var closed = false

    init {
        raw.write(header)
    }

    override fun write(value: Int) {
        check(!closed)
        buffer[count++] = value.toByte()
        if (count == buffer.size) frame()
    }

    override fun write(source: ByteArray, offset: Int, length: Int) {
        check(!closed)
        require(offset >= 0 && length >= 0 && offset <= source.size - length)
        var cursor = offset
        val end = offset + length
        while (cursor < end) {
            val size = minOf(end - cursor, buffer.size - count)
            source.copyInto(buffer, count, cursor, cursor + size)
            cursor += size
            count += size
            if (count == buffer.size) frame()
        }
    }

    override fun flush() = raw.flush()

    override fun close() {
        if (closed) return
        closed = true
        try {
            if (count > 0) frame()
            frame() // A zero-length authenticated final record prevents silent truncation.
            raw.flush()
        } finally {
            buffer.fill(0)
            raw.close()
        }
    }

    private fun frame() {
        require(index < Int.MAX_VALUE)
        prepare(cipher, Cipher.ENCRYPT_MODE, key, header, prefix, index++, count)
        raw.writeInt(count)
        raw.write(cipher.doFinal(buffer, 0, count))
        count = 0
    }
}

internal class EncryptedBackupInput(input: InputStream, password: CharArray) : InputStream() {
    private val raw = DataInputStream(input)
    private val header = ByteArray(magic.size + SALT_BYTES + NONCE_PREFIX_BYTES).also(raw::readFully)
    private val salt = header.copyOfRange(magic.size, magic.size + SALT_BYTES)
    private val prefix = header.takeLast(NONCE_PREFIX_BYTES).toByteArray()
    private val key = backupKey(password, salt)
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var decoded = ByteArray(0)
    private var offset = 0
    private var index = 0
    private var finished = false

    init {
        require(header.copyOfRange(0, magic.size).contentEquals(magic)) { "Formato cifrato sconosciuto." }
    }

    override fun read(): Int {
        if (offset >= decoded.size && !nextFrame()) return -1
        return decoded[offset++].toInt() and 0xff
    }

    override fun read(destination: ByteArray, begin: Int, length: Int): Int {
        require(begin >= 0 && length >= 0 && begin <= destination.size - length)
        if (length == 0) return 0
        if (offset >= decoded.size && !nextFrame()) return -1
        val count = minOf(length, decoded.size - offset)
        decoded.copyInto(destination, begin, offset, offset + count)
        offset += count
        return count
    }

    fun verifyEnd() {
        // ZIP readers can stop at the central directory without reading the stream's end.
        while (!finished) nextFrame()
    }

    override fun close() {
        decoded.fill(0)
        raw.close()
    }

    private fun nextFrame(): Boolean {
        if (finished) return false
        require(index < Int.MAX_VALUE)
        val length = raw.readInt()
        require(length in 0..CHUNK_BYTES) { "Frame del backup non valido." }
        val encrypted = ByteArray(length + TAG_BYTES).also(raw::readFully)
        prepare(cipher, Cipher.DECRYPT_MODE, key, header, prefix, index++, length)
        decoded.fill(0)
        decoded = cipher.doFinal(encrypted)
        offset = 0
        require(decoded.size == length)
        if (length == 0) {
            require(raw.read() == -1) { "Dati dopo la fine del backup." }
            finished = true
        }
        return !finished
    }
}

private fun backupKey(password: CharArray, salt: ByteArray): SecretKeySpec {
    require(password.isNotEmpty()) { "Inserisci la password del backup." }
    val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
    try {
        val material = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(material, "AES").also { material.fill(0) }
    } finally {
        spec.clearPassword()
    }
}

private fun prepare(
    cipher: Cipher, mode: Int, key: SecretKeySpec, header: ByteArray, prefix: ByteArray, index: Int, length: Int,
) {
    val nonce = ByteBuffer.allocate(12).put(prefix).putInt(index).array()
    cipher.init(mode, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
    cipher.updateAAD(header)
    cipher.updateAAD(ByteBuffer.allocate(8).putInt(index).putInt(length).array())
}
