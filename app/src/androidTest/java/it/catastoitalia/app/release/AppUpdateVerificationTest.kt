package it.catastoitalia.app.release

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.updates.APP_ID
import it.catastoitalia.app.updates.InstalledVersion
import it.catastoitalia.app.updates.InvalidUpdate
import it.catastoitalia.app.updates.UpdateRelease
import it.catastoitalia.app.updates.readApkIdentity
import it.catastoitalia.app.updates.sha256
import it.catastoitalia.app.updates.verifyApk
import it.catastoitalia.app.updates.verifyIdentity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile

@RunWith(AndroidJUnit4::class)
class AppUpdateVerificationTest {
    @Test
    @Suppress("DEPRECATION")
    fun androidVerifiesApkSignatureOnDiskAndRejectsTampering() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("app-update-", ".apk.part", context.cacheDir)
        try {
            File(context.applicationInfo.sourceDir).copyTo(file, overwrite = true)
            val apk = context.readApkIdentity(file)
            assertEquals(APP_ID, apk.packageName)
            assertTrue(apk.signers.isNotEmpty())
            val release = UpdateRelease("v${apk.versionName}", apk.code, file.length(), "", null)
            val previous = InstalledVersion("0.2.2-alpha01", 4, usesReleaseCertificate = true)
            val debugSignatureError = assertThrows(InvalidUpdate::class.java) { verifyIdentity(apk, release, previous) }
            assertEquals("Certificato di firma dell’APK incompatibile.", debugSignatureError.message)

            val foreignApk = context.readApkIdentity(File(instrumentation.context.applicationInfo.sourceDir))
            val foreignPackageError = assertThrows(InvalidUpdate::class.java) { verifyIdentity(foreignApk, release, previous) }
            assertEquals("Identificativo dell’APK non autorizzato.", foreignPackageError.message)

            val originalDigest = file.sha256()
            RandomAccessFile(file, "rw").use { apkFile ->
                val offset = apkFile.length() / 2
                apkFile.seek(offset)
                val original = apkFile.readUnsignedByte()
                apkFile.seek(offset)
                apkFile.writeByte(original xor 1)
            }
            assertNotNull(context.packageManager.getPackageArchiveInfo(file.absolutePath, 0))
            assertThrows(InvalidUpdate::class.java) { context.readApkIdentity(file) }
            val digestError = assertThrows(InvalidUpdate::class.java) { context.verifyApk(file, release, originalDigest) }
            assertEquals("Integrità dell’APK non verificata.", digestError.message)
        } finally {
            file.delete()
        }
    }

    @Test
    fun readsTheWorkflowReleaseMarkerAndRemovesItFromVisibleNotes() {
        val tag = "v0.3.0-beta.1"
        val digest = "0a".repeat(32)
        val release = githubRelease(tag, true, "Testo delle novità\r\n\r\n<!-- catasto-version-code: 5 -->\r\n", digest)
        val parsed = requireNotNull(UpdateRelease.fromGitHub(release))
        assertEquals(5L, parsed.code)
        assertEquals("Testo delle novità", parsed.notes)
        assertEquals(digest, parsed.assetDigest)
        assertEquals(4L, UpdateRelease.fromGitHub(githubRelease("v0.2.2-alpha01", true, "", digest))?.code)
        assertEquals(6L, UpdateRelease.fromGitHub(githubRelease("v0.3.0", false, "<!-- catasto-version-code: 6 -->", digest))?.code)
        assertNull(UpdateRelease.fromGitHub(githubRelease(tag, false, "<!-- catasto-version-code: 5 -->", digest)))
        assertNull(UpdateRelease.fromGitHub(githubRelease(tag, true, "", digest)))
        assertNull(UpdateRelease.fromGitHub(githubRelease(tag, true,
            "<!-- catasto-version-code: 5 -->\n<!-- catasto-version-code: 6 -->", digest)))
    }

    private fun githubRelease(tag: String, prerelease: Boolean, notes: String, digest: String): JSONObject {
        return JSONObject().put("draft", false).put("prerelease", prerelease).put("tag_name", tag).put("body", notes)
            .put("assets", JSONArray()
                .put(JSONObject().put("name", "Catasto-Italia-$tag.apk").put("state", "uploaded")
                    .put("size", 10).put("digest", "sha256:$digest"))
                .put(JSONObject().put("name", "SHA256SUMS.txt").put("state", "uploaded")))
    }
}
