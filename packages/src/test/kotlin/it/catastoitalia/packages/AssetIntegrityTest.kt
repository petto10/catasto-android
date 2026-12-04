package it.catastoitalia.packages

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat

class AssetIntegrityTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun reconstructsTestSplitOfPublishedBizzaroneAndRejectsReversedOrder() {
        val configuredPath = System.getenv("CATASTO_A898_ZIP")
        assumeTrue("Configurare CATASTO_A898_ZIP con il pacchetto pubblicato e verificato.", !configuredPath.isNullOrBlank())
        val published = File(requireNotNull(configuredPath))
        val manifest = published.parentFile.parentFile.resolve("manifest.json")
        val metadata = ManifestParser.parse(manifest.readText()).regions.single { it.key == "lombardia" }
            .areas.single { it.code == "CO" }.municipalities.single { it.id.code == "A898" }.archive
        runBlocking { verifyFile(published, metadata.sizeBytes, metadata.sha256) }
        val bytes = published.readBytes()
        val split = bytes.size / 3
        val work = folder.newFolder()
        val parts = listOf(bytes.copyOfRange(0, split), bytes.copyOfRange(split, bytes.size)).mapIndexed { index, part ->
            val name = "bizzarone-prova.zip.part000${index + 1}"
            work.resolve(name).writeBytes(part)
            val digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(part))
            RemoteAsset(name, "https://github.com/petto10/catasto-data/releases/download/fixture-locale/$name", digest, part.size.toLong())
        }
        val locallySplit = metadata.copy(assets = parts)
        val transfer = AssetTransfer { error("Il test deve usare solo le parti create in locale.") }
        val reconstructed = runBlocking { transfer.fetchArchive(locallySplit, work) {} }
        assertArrayEquals(bytes, reconstructed.readBytes())
        assertThrows(InvalidPackage::class.java) {
            runBlocking { transfer.fetchArchive(locallySplit.copy(assets = parts.reversed()), work) {} }
        }
    }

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
