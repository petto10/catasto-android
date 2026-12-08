package it.catastoitalia.app.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class BackupEnvelopeTest {
    private val password = "caffè catastale 2026".toCharArray()

    @Test
    fun encryptedRoundTripCrossesFrameBoundary() {
        val plain = ByteArray(1024 * 1024 + 39) { (it % 239).toByte() }
        val bytes = protect(plain)
        assertTrue(isEncryptedBackup(bytes.inputStream()))
        assertFalse(isEncryptedBackup(plain.inputStream()))
        EncryptedBackupInput(bytes.inputStream(), password).use { input ->
            assertArrayEquals(plain, input.readBytes())
            input.verifyEnd()
        }
    }

    @Test
    fun refusesWrongPasswordTamperedFramesAndMissingTerminator() {
        val bytes = protect("Rilievo".encodeToByteArray())
        assertThrows(Exception::class.java) {
            EncryptedBackupInput(bytes.inputStream(), "wrong password".toCharArray()).use { it.read() }
        }
        val changed = bytes.copyOf().apply { this[42] = (this[42].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) {
            EncryptedBackupInput(changed.inputStream(), password).use { it.read() }
        }
        for (invalid in listOf(bytes.copyOf(bytes.size - 1), bytes + 17.toByte())) {
            assertThrows(Exception::class.java) {
                EncryptedBackupInput(invalid.inputStream(), password).use { input ->
                    input.read()
                    input.verifyEnd()
                }
            }
        }
    }

    private fun protect(value: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        EncryptedBackupOutput(this, password).use { it.write(value) }
    }.toByteArray()
}
