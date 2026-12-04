package it.catastoitalia.packages

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AssetIntegrityTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun refusesEitherWrongSizeOrWrongHash() {
        val file = folder.newFile("bytes.txt").apply { writeText("abc") }
        val digest = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        runBlocking { verifyFile(file, 3, digest) }
        assertThrows(InvalidPackage::class.java) { runBlocking { verifyFile(file, 4, digest) } }
        file.writeText("abd")
        assertThrows(InvalidPackage::class.java) { runBlocking { verifyFile(file, 3, digest) } }
    }
}
