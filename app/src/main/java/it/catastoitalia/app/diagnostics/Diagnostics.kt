package it.catastoitalia.app.diagnostics

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import androidx.core.content.pm.PackageInfoCompat
import it.catastoitalia.map.BuildConfig as MapBuildConfig
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal object Diagnostics {
    private data class QueuedRecord(val elapsedNanos: Long, val record: DiagnosticRecord)

    private lateinit var store: DiagnosticStore
    private val pending = Channel<QueuedRecord>(32, BufferOverflow.DROP_OLDEST)
    private val _changes = MutableStateFlow(0L)
    val changes = _changes.asStateFlow()

    fun install(app: Application) {
        if (::store.isInitialized) return
        store = DiagnosticStore(app.noBackupFilesDir.resolve("diagnostics/events.txt"))
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                store.append(DiagnosticRecord(System.currentTimeMillis(), DiagnosticProblem.JAVA_CRASH, safeStack(error)))
            } catch (_: Throwable) {
                // Android's crash handler must still run if storage or memory is unavailable.
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Application.getProcessName() == app.packageName) {
                runCatching { store.importExits(androidExits(app)) }.getOrNull()?.let { if (it) signalChange() }
            }
            for ((elapsedNanos, record) in pending) {
                runCatching { store.append(record, queuedAtNanos = elapsedNanos) }.getOrNull()?.let { if (it) signalChange() }
            }
        }
    }

    fun record(problem: DiagnosticProblem, error: Throwable? = null) {
        val elapsedNanos = SystemClock.elapsedRealtimeNanos()
        val record = DiagnosticRecord(System.currentTimeMillis(), problem, error?.let(::safeStack).orEmpty())
        pending.trySend(QueuedRecord(elapsedNanos, record))
    }

    fun snapshot(context: Context): DiagnosticSnapshot {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        val runtime = Runtime.getRuntime()
        val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        return DiagnosticSnapshot(
            app = "${pInfo.versionName} (${PackageInfoCompat.getLongVersionCode(pInfo)})",
            android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            device = "${Build.MANUFACTURER} ${Build.MODEL}".replace(Regex("[\\p{Cntrl}]+"), " ").take(120),
            mapEngine = "MapLibre Native ${MapBuildConfig.MAPLIBRE_VERSION} · OpenGL ES ${manager.deviceConfigurationInfo.glEsVersion}",
            memory = "Heap app ${(runtime.totalMemory() - runtime.freeMemory()).mib()} / ${runtime.maxMemory().mib()} MB, " +
                "heap nativo ${Debug.getNativeHeapAllocatedSize().mib()} MB, RAM disponibile ${info.availMem.mib()} / ${info.totalMem.mib()} MB" +
                if (info.lowMemory) " · Memoria di sistema ridotta" else "",
            records = store.read().records,
        )
    }

    fun export(context: Context, uri: Uri) {
        val text = snapshot(context).format()
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Output unavailable")
        output.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
    }

    fun clear() {
        store.clear(System.currentTimeMillis())
        signalChange()
    }

    @Synchronized
    private fun signalChange() {
        _changes.value += 1
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun androidExits(app: Application): List<DiagnosticRecord> = app.getSystemService(ActivityManager::class.java)
        .getHistoricalProcessExitReasons(app.packageName, 0, 32).mapNotNull { exit ->
            if (exit.processName != app.packageName || exit.timestamp <= 0) return@mapNotNull null
            val problem = when (exit.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> DiagnosticProblem.NATIVE_CRASH
                ApplicationExitInfo.REASON_CRASH -> DiagnosticProblem.PROCESS_CRASH
                ApplicationExitInfo.REASON_ANR -> DiagnosticProblem.PROCESS_ANR
                ApplicationExitInfo.REASON_LOW_MEMORY -> DiagnosticProblem.PROCESS_LOW_MEMORY
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> DiagnosticProblem.PROCESS_INITIALIZATION_FAILURE
                else -> return@mapNotNull null
            }
            // Status is a numeric signal or exit code. OS description and trace stream are intentionally skipped.
            val detail = if (problem == DiagnosticProblem.NATIVE_CRASH && exit.status in 1..64) "signal=${exit.status}" else ""
            DiagnosticRecord(exit.timestamp, problem, detail)
        }
}

internal data class DiagnosticSnapshot(
    val app: String,
    val android: String,
    val device: String,
    val mapEngine: String,
    val memory: String,
    val records: List<DiagnosticRecord>,
) {
    fun format(): String = buildString {
        appendLine("Catasto Italia · Diagnostica")
        appendLine("App $app")
        appendLine("Android $android")
        appendLine("Dispositivo $device")
        appendLine("Motore cartografico $mapEngine")
        appendLine(memory)
        appendLine()
        if (records.isEmpty()) appendLine("Nessun errore registrato.")
        records.asReversed().forEach { appendLine(it.format()) }
    }
}

internal class DiagnosticStore(file: File) {
    private val atomic = AtomicFile(file)
    private var clearedAtNanos = 0L

    @Synchronized
    fun read(): DiagnosticLog = try {
        atomic.openRead().bufferedReader(Charsets.US_ASCII).use { reader ->
            val chars = CharArray(MAX_LOG_BYTES)
            var read = 0
            while (read < chars.size) {
                val count = reader.read(chars, read, chars.size - read)
                if (count < 0) break
                read += count
            }
            DiagnosticLog.parse(String(chars, 0, read))
        }
    } catch (_: FileNotFoundException) {
        DiagnosticLog()
    }

    @Synchronized
    fun append(record: DiagnosticRecord, queuedAtNanos: Long? = null): Boolean {
        if (queuedAtNanos != null && queuedAtNanos <= clearedAtNanos) return false
        return edit { it.append(record, groupRepeats = queuedAtNanos != null) }
    }

    @Synchronized
    fun importExits(records: List<DiagnosticRecord>): Boolean = edit { it.importExits(records) }

    @Synchronized
    fun clear(now: Long) {
        edit { it.cleared(now) }
        clearedAtNanos = SystemClock.elapsedRealtimeNanos()
    }

    private fun edit(transform: (DiagnosticLog) -> DiagnosticLog): Boolean {
        val before = read()
        val after = transform(before)
        if (before == after) return false
        val stream = atomic.startWrite()
        try {
            stream.write(after.serialize().toByteArray(Charsets.US_ASCII))
            atomic.finishWrite(stream)
        } catch (error: Throwable) {
            atomic.failWrite(stream)
            throw error
        }
        return true
    }
}

private fun Long.mib() = this / (1024 * 1024)
