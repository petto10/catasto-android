package it.catastoitalia.app.diagnostics

import java.time.Instant

internal enum class DiagnosticProblem(val label: String) {
    JAVA_CRASH("Arresto Java/Kotlin"),
    NATIVE_CRASH("Arresto nativo segnalato da Android"),
    PROCESS_CRASH("Arresto segnalato da Android"),
    PROCESS_ANR("App senza risposta"),
    PROCESS_LOW_MEMORY("Processo terminato per memoria insufficiente"),
    PROCESS_INITIALIZATION_FAILURE("Errore di avvio del processo"),
    MAP_LOAD_FAILED("Caricamento della mappa non riuscito"),
    GPS_QUERY_FAILED("Interrogazione della cartografia per il GPS non riuscita"),
}

internal const val MAX_LOG_BYTES = 32 * 1024
private const val MAX_RECORDS = 80
private const val MIN_REPEAT_MILLIS = 60_000L
private const val MAX_RECORD_DETAIL = 2_500
private val safeDetail = Regex("[A-Za-z0-9_$.<> /():,=;-]{0,$MAX_RECORD_DETAIL}")
private val codeSymbol = Regex("[A-Za-z0-9_$.<>]{1,125}")
private val namespaces = listOf(
    "it.catastoitalia.", "org.maplibre.", "android.", "androidx.", "java.", "dalvik.",
    "kotlin.", "kotlinx.coroutines.", "org.locationtech.jts.", "org.locationtech.proj4j.",
)

internal data class DiagnosticRecord(val timestampMillis: Long, val problem: DiagnosticProblem, val detail: String = "") {
    fun serialize(): String = "$timestampMillis\t${problem.name}\t$detail"

    fun format(): String = listOf(Instant.ofEpochMilli(timestampMillis).toString(), problem.label, detail)
        .filter(String::isNotEmpty).joinToString(" · ")

    companion object {
        fun parse(line: String): DiagnosticRecord? {
            val fields = line.split('\t', limit = 3)
            if (fields.size != 3 || !safeDetail.matches(fields[2])) return null
            val timestamp = fields[0].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val problem = DiagnosticProblem.entries.firstOrNull { it.name == fields[1] } ?: return null
            return DiagnosticRecord(timestamp, problem, fields[2])
        }
    }
}

internal data class DiagnosticLog(val latestExitMillis: Long = 0, val records: List<DiagnosticRecord> = emptyList()) {
    fun append(record: DiagnosticRecord, groupRepeats: Boolean = false): DiagnosticLog {
        if (groupRepeats && records.any {
                it.problem == record.problem && record.timestampMillis - it.timestampMillis in 0 until MIN_REPEAT_MILLIS
            }) return this
        return copy(records = (records + record).sortedBy(DiagnosticRecord::timestampMillis)).bounded()
    }

    fun cleared(now: Long) = DiagnosticLog(maxOf(now, latestExitMillis))

    fun importExits(exits: List<DiagnosticRecord>): DiagnosticLog {
        val unseen = exits.filter { it.timestampMillis > latestExitMillis }
        val newWatermark = unseen.maxOfOrNull(DiagnosticRecord::timestampMillis) ?: return this
        val newRecords = unseen.filterNot { exit ->
            // Android can report the same JVM crash already written by the uncaught handler.
            exit.problem == DiagnosticProblem.PROCESS_CRASH && records.any { existing ->
                existing.problem == DiagnosticProblem.JAVA_CRASH &&
                    kotlin.math.abs(existing.timestampMillis - exit.timestampMillis) <= 5_000
            }
        }
        return DiagnosticLog(newWatermark, (records + newRecords).sortedBy(DiagnosticRecord::timestampMillis)).bounded()
    }

    fun serialize(): String = buildString {
        appendLine(latestExitMillis)
        records.forEach { appendLine(it.serialize()) }
    }

    private fun bounded(): DiagnosticLog {
        var size = latestExitMillis.toString().length + 1
        val retained = records.asReversed().take(MAX_RECORDS).takeWhile {
            size += it.serialize().length + 1
            // The on-disk format contains only ASCII characters.
            size <= MAX_LOG_BYTES
        }
        return copy(records = retained.asReversed())
    }

    companion object {
        fun parse(serialized: String): DiagnosticLog {
            val lines = serialized.lineSequence().iterator()
            val latest = if (lines.hasNext()) lines.next().toLongOrNull()?.coerceAtLeast(0) ?: 0 else 0
            val records = lines.asSequence().mapNotNull(DiagnosticRecord::parse).toList()
            return DiagnosticLog(latest, records).bounded()
        }
    }
}

/** Keep code symbols and line numbers. Messages, suppressed exceptions and file names can contain user data. */
internal fun safeStack(error: Throwable): String = generateSequence(error) { it.cause }.take(2).joinToString("; ") { cause ->
    val exceptionName = trustedClass(cause.javaClass.name) ?: "Throwable"
    val knownFrames = cause.stackTrace.asSequence().filter {
        trustedClass(it.className) != null && codeSymbol.matches(it.methodName)
    }.take(8).map { "${it.className}.${it.methodName}(${it.lineNumber})" }.toList()
    (listOf(exceptionName) + knownFrames).joinToString(" ")
}.take(MAX_RECORD_DETAIL)

private fun trustedClass(name: String): String? = name.takeIf { codeSymbol.matches(it) && namespaces.any(it::startsWith) }
