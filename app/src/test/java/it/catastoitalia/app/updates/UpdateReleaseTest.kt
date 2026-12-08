package it.catastoitalia.app.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReleaseTest {
    private val current = InstalledVersion("0.2.2-alpha01", 4, true)
    private val beta = UpdateRelease("v0.3.0-beta.1", 5, 10, "", null)
    private val validApk = ApkIdentity(APP_ID, beta.versionName, beta.code, listOf(CERTIFICATE_SHA256))

    @Test
    fun comparesAlphaBetaStableAndRequiresBothMonotoneCounters() {
        fun version(value: String) = requireNotNull(ReleaseVersion.parse(value))
        assertTrue(version("v0.3.0-alpha09") < version("v0.3.0-beta.1"))
        assertTrue(version("v0.3.0-beta.2") < version("v0.3.0-beta.10"))
        assertTrue(version("v0.3.0-beta.10") < version("v0.3.0"))
        assertTrue(version("v0.3.0") < version("v0.4.0-alpha01"))
        val stable = beta.copy(tag = "v0.3.0", code = 8)
        val lowerCode = beta.copy(tag = "v1.2.0", code = 3)
        val lowerVersion = beta.copy(tag = "v0.2.1-alpha01", code = 30)
        assertEquals(stable, chooseRelease(current, listOf(stable, beta, lowerCode, lowerVersion)))
        assertFalse(current.canUpgradeTo(beta.copy(code = current.code)))
        assertFalse(current.canUpgradeTo(lowerVersion))
        assertNull(ReleaseVersion.parse("v0.3.0-rc.1"))
        assertNull(ReleaseVersion.parse("v0.3.0-beta.1.1"))
    }

    @Test
    fun verifiesPackageExactVersionSingleSignatureAndExistingSignature() {
        verifyIdentity(validApk, beta, current)
        listOf(
            validApk.copy(packageName = "it.altro.app"),
            validApk.copy(versionName = "0.3.0-beta.2"),
            validApk.copy(code = 400),
            validApk.copy(signers = listOf("a".repeat(64))),
            validApk.copy(signers = listOf(CERTIFICATE_SHA256, "a".repeat(64))),
        ).forEach { apk -> assertThrows(InvalidUpdate::class.java) { verifyIdentity(apk, beta, current) } }
        assertThrows(InvalidUpdate::class.java) { verifyIdentity(validApk, beta, current.copy(usesReleaseCertificate = false)) }
        assertThrows(InvalidUpdate::class.java) { verifyIdentity(validApk, beta, current.copy(code = 5)) }
    }

    @Test
    fun checksumOnlyBelongsToUniqueExactApkFilename() {
        val hash = "0123456789abcdef".repeat(4)
        val entry = "$hash  ${beta.apkName}"
        assertEquals(hash, checksumFor("$entry\n", beta.apkName))
        assertNull(checksumFor("$entry\n$entry\n", beta.apkName))
        assertNull(checksumFor("$hash  sub/${beta.apkName}\n", beta.apkName))
        assertNull(checksumFor("corrotto  ${beta.apkName}\n", beta.apkName))
    }
}
