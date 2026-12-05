package it.catastoitalia.app.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticLogTest {
    @Test
    fun keepsCodeLocationsAndOmitsMessagesUnknownSymbolsAndFileNames() {
        val error = IllegalStateException("password=sample! GPS 45.835586,8.940745 /storage/photos/image.jpg").apply {
            stackTrace = arrayOf(
                StackTraceElement("it.catastoitalia.map.CadastreMap", "updateStyle", "private-file.jpg", 31),
                StackTraceElement("com.example.secret", "customMethod", "secret-file.txt", 15),
                StackTraceElement("java.lang.Thread", "45.835586/8.940745", "Thread.java", 19),
            )
            addSuppressed(IllegalArgumentException("note with user content"))
        }
        val captured = safeStack(error)
        assertEquals("java.lang.IllegalStateException it.catastoitalia.map.CadastreMap.updateStyle(31)", captured)
    }

    @Test
    fun rotatesByBytesAndRetainsMostRecentRecords() {
        var log = DiagnosticLog()
        for (number in 1L..100) {
            log = log.append(DiagnosticRecord(number, DiagnosticProblem.JAVA_CRASH, "x".repeat(2_000)))
        }
        assertTrue(log.serialize().toByteArray(Charsets.US_ASCII).size <= MAX_LOG_BYTES)
        assertEquals(100L, log.records.last().timestampMillis)
        assertTrue(log.records.first().timestampMillis > 80L)
        assertEquals(log, DiagnosticLog.parse(log.serialize()))
    }

    @Test
    fun deduplicatesOsReportsAndNeverRestoresClearedExitHistory() {
        var log = DiagnosticLog().append(DiagnosticRecord(1_500, DiagnosticProblem.JAVA_CRASH))
        val osCrash = DiagnosticRecord(2_000, DiagnosticProblem.PROCESS_CRASH)
        val nativeCrash = DiagnosticRecord(8_000, DiagnosticProblem.NATIVE_CRASH, "signal=11")
        log = log.importExits(listOf(nativeCrash, osCrash))
        assertEquals(listOf(DiagnosticProblem.JAVA_CRASH, DiagnosticProblem.NATIVE_CRASH), log.records.map { it.problem })
        assertEquals(log, log.importExits(listOf(nativeCrash, osCrash)))
        val cleared = DiagnosticLog.parse(log.cleared(9_000).serialize())
        assertTrue(cleared.importExits(listOf(nativeCrash, osCrash)).records.isEmpty())
        assertFalse(cleared.importExits(listOf(nativeCrash.copy(timestampMillis = 10_000))).records.isEmpty())
    }
}
