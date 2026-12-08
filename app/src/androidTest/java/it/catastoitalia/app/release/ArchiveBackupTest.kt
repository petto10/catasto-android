package it.catastoitalia.app.release

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.catastoitalia.app.OperatorProfileStore
import it.catastoitalia.app.backup.BackupSettings
import it.catastoitalia.app.backup.parseBackupManifest
import it.catastoitalia.app.backup.readBackupZip
import it.catastoitalia.app.backup.writeBackupZip
import it.catastoitalia.survey.OperatorProfile
import it.catastoitalia.survey.SurveyFix
import it.catastoitalia.survey.SurveyOrigin
import it.catastoitalia.survey.SurveyParcel
import it.catastoitalia.survey.SurveyStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.io.path.createTempDirectory

@RunWith(AndroidJUnit4::class)
class ArchiveBackupTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun encryptedSurveyRoundTripRestoresGpsAndPreservesLocalEdits() = runBlocking {
        val work = createTempDirectory(context.cacheDir.toPath(), "backup-test-").toFile()
        val survey = SurveyStore(context)
        val inspection = survey.saveInspection("Test archivio", "Descrizione", 1000L, "Note")
        val parcel = SurveyParcel("A898", "Bizzarone", "CO", "", 1, "23", "", "", "Foglio 1, particella 23",
            "01", 45L, 45.8, 8.9, null, 76.0, 40.0)
        val fix = SurveyFix(45.801, 8.901, null, 2_000L, "Incerta", 2.0)
        val entry = survey.saveEntry(parcel, SurveyOrigin.MANUAL, fix, "Titolo nel backup", inspectionId = inspection.id)
        try {
            val source = work.resolve("source")
            survey.exportBackupArchive(source.resolve("survey"))
            val password = "Catasto di prova".toCharArray()
            val output = ByteArrayOutputStream()
            writeBackupZip(source, output, password, "0.3.0-beta.1")
            val stage = work.resolve("restore").apply { mkdirs() }
            val manifest = readBackupZip(output.toByteArray().inputStream(), stage, password)
            assertEquals("0.3.0-beta.1", manifest.applicationVersion)
            val archive = stage.resolve("survey")
            assertTrue(survey.previewBackupArchive(archive).existing >= 2)
            survey.deleteInspection(inspection.id)
            survey.deleteEntry(entry.id)
            survey.restoreBackupArchive(archive)
            assertEquals(fix, survey.entries.value.single { it.id == entry.id }.fix)
            assertTrue(survey.inspections.value.single { it.id == inspection.id }.entries.any { it.id == entry.id })
            survey.updateEntry(entry.id, "Titolo locale", "Note locali")
            val second = survey.restoreBackupArchive(archive)
            assertEquals(0, second.entries)
            assertEquals(0, second.inspections)
            assertEquals("Titolo locale", survey.entries.value.single { it.id == entry.id }.title)
        } finally {
            survey.deleteInspection(inspection.id)
            survey.deleteEntry(entry.id)
            work.deleteRecursively()
        }
    }

    @Test
    fun settingsBackupNeverCopiesTermsOrDeclarations() {
        val source = isolatedPreferences()
        val target = isolatedPreferences()
        val file = File.createTempFile("settings-", ".json", context.cacheDir)
        try {
            val profile = OperatorProfile(fullName = "Rilevatore di prova")
            OperatorProfileStore(source).save(profile, declared = true)
            source.getSharedPreferences("terms_acceptance", 0).edit().putString("version", "2.0").commit()
            source.getSharedPreferences("report-pdf-defaults", 0).edit()
                .putString("studio", "Ufficio sorgente").putString("default-rights-v1", "ricevuta").commit()
            BackupSettings(source).write(file)
            val destination = target.getSharedPreferences("report-pdf-defaults", 0)
            destination.edit().putString("studio", "Ufficio locale").commit()
            val backup = BackupSettings(target)
            backup.merge(checkNotNull(backup.read(file)))
            assertEquals(profile, OperatorProfileStore(target).read())
            assertNull(OperatorProfileStore(target).effective())
            assertFalse(target.getSharedPreferences("terms_acceptance", 0).contains("version"))
            assertFalse(destination.contains("default-rights-v1"))
            assertEquals("Ufficio locale", destination.getString("studio", null))
        } finally {
            file.delete()
            source.clear()
            target.clear()
        }
    }

    @Test
    fun unsafePathsAndUnsupportedVersionsAreRejected() {
        val sha = "0".repeat(64)
        val unsafe = """{"format":"it.catastoitalia.backup","version":1,"app_version":"0.3","created_at":0,"files":[{"path":"../survey/records.json","sha256":"$sha","size":2}]}"""
        assertThrows(IllegalArgumentException::class.java) { parseBackupManifest(unsafe) }
        assertThrows(IllegalArgumentException::class.java) { parseBackupManifest(unsafe.replace("\"version\":1", "\"version\":2")) }
    }

    private fun isolatedPreferences() = TestPreferences(context, UUID.randomUUID().toString())

    private class TestPreferences(base: Context, private val prefix: String) : ContextWrapper(base) {
        private val names = mutableSetOf<String>()
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val actual = "$prefix-$name"
            names.add(actual)
            return super.getSharedPreferences(actual, mode)
        }

        fun clear() { names.forEach { baseContext.deleteSharedPreferences(it) } }
    }
}
