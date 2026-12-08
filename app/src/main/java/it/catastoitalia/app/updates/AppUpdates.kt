package it.catastoitalia.app.updates

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import it.catastoitalia.app.MainActivity
import it.catastoitalia.app.R
import it.catastoitalia.app.TermsAcceptanceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val PREFERENCES = "app-updates"
private const val AUTOMATIC = "automatic"
private const val WIFI_ONLY = "wifi_only"
private const val CHECK_WORK = "catasto-app-update-check"
private const val PERIODIC_WORK = "catasto-app-update-periodic"
internal const val DOWNLOAD_WORK = "catasto-app-update-download"
private const val CHECK_ERROR = "check_error"
private const val DOWNLOAD_ERROR = "download_error"
private const val AVAILABLE = "available"
private const val READY = "ready"
private const val READY_DIGEST = "ready_digest"
private const val LAST_CHECK = "last_check"
private const val LAST_NOTICE = "last_notice"
private const val LAST_IN_APP_NOTICE = "last_in_app_notice"
private const val NOTIFICATION_CHANNEL = "catasto-app-updates"
private const val NOTIFICATION_ID = 1617
internal const val PROGRESS_BYTES = "content_length_read"
internal const val PROGRESS_TOTAL = "content_length"
private val checkedThisProcess = AtomicBoolean(false)
private val updateDownloadLock = Mutex()

internal data class AppUpdateState(
    val automatic: Boolean = true,
    val wifiOnly: Boolean = true,
    val candidate: UpdateRelease? = null,
    val ready: Boolean = false,
    val checkError: String? = null,
    val downloadError: String? = null,
    val lastCheck: Long = 0,
)

internal class AppUpdates(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val work = WorkManager.getInstance(app)
    val installed = app.installedVersion()

    fun state(): AppUpdateState {
        val candidate = candidate()
        return AppUpdateState(
            automatic = prefs.getBoolean(AUTOMATIC, true),
            wifiOnly = prefs.getBoolean(WIFI_ONLY, true),
            candidate = candidate,
            ready = candidate != null && readyFor(candidate) != null && apk(candidate).isFile,
            checkError = prefs.getString(CHECK_ERROR, null),
            downloadError = prefs.getString(DOWNLOAD_ERROR, null),
            lastCheck = prefs.getLong(LAST_CHECK, 0),
        )
    }

    val states = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(state()) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(state())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val downloads = work.getWorkInfosForUniqueWorkFlow(DOWNLOAD_WORK)
    val checks = work.getWorkInfosForUniqueWorkFlow(CHECK_WORK)

    fun onAcceptedStartup() {
        if (!installed.usesReleaseCertificate || !prefs.getBoolean(AUTOMATIC, true) || !checkedThisProcess.compareAndSet(false, true)) return
        if (prefs.getLong(LAST_NOTICE, 0) <= installed.code) app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        schedulePeriodic()
        check()
    }

    fun automatic(enabled: Boolean) {
        prefs.edit().putBoolean(AUTOMATIC, enabled).apply()
        if (enabled && installed.usesReleaseCertificate) {
            schedulePeriodic()
            check()
        } else {
            work.cancelUniqueWork(PERIODIC_WORK)
        }
    }

    fun wifiOnly(enabled: Boolean) {
        prefs.edit().putBoolean(WIFI_ONLY, enabled).apply()
    }

    fun check() {
        prefs.edit().remove(CHECK_ERROR).apply()
        val request = OneTimeWorkRequestBuilder<AppReleaseCheckWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        work.enqueueUniqueWork(CHECK_WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun download(release: UpdateRelease) {
        if (!installed.usesReleaseCertificate || !installed.canUpgradeTo(release)) return
        prefs.edit().remove(DOWNLOAD_ERROR).apply()
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED)
        if (prefs.getBoolean(WIFI_ONLY, true) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            constraints.setRequiredNetworkRequest(wifi, NetworkType.CONNECTED)
        }
        val request = OneTimeWorkRequestBuilder<AppUpdateDownloadWorker>()
            .setInputData(workDataOf("tag" to release.tag))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .setConstraints(constraints.build()).build()
        work.enqueueUniqueWork(DOWNLOAD_WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun pauseDownload() {
        work.cancelUniqueWork(DOWNLOAD_WORK)
    }

    fun shouldShowAvailability(release: UpdateRelease): Boolean {
        if (!installed.usesReleaseCertificate || prefs.getLong(LAST_IN_APP_NOTICE, 0) >= release.code) return false
        prefs.edit().putLong(LAST_IN_APP_NOTICE, release.code).apply()
        return true
    }

    suspend fun installerIntent(release: UpdateRelease): Intent = withContext(Dispatchers.IO) {
        val selected = candidate()?.takeIf { it.tag == release.tag && it.code == release.code }
            ?: throw InvalidUpdate("Controlla quale aggiornamento è disponibile.")
        val current = readyFor(selected)
            ?: throw InvalidUpdate("Scarica e verifica l’aggiornamento prima di installarlo.")
        val file = apk(current.first)
        try {
            app.verifyApk(file, current.first, current.second)
        } catch (invalid: InvalidUpdate) {
            prefs.edit().remove(READY).remove(READY_DIGEST).apply()
            file.delete()
            throw invalid
        }
        if (!app.packageManager.canRequestPackageInstalls()) {
            return@withContext Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.app-updates", file)
        val install = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val handler = app.packageManager.queryIntentActivities(install,
            PackageManager.MATCH_DEFAULT_ONLY or PackageManager.MATCH_SYSTEM_ONLY).firstOrNull()?.activityInfo
            ?: throw InvalidUpdate("Installazione di pacchetti non disponibile in Android.")
        install.setClassName(handler.packageName, handler.name)
    }

    internal fun candidate() = prefs.getString(AVAILABLE, null)?.let(UpdateRelease::decode)?.takeIf(installed::canUpgradeTo)

    internal fun recordCheck(release: UpdateRelease?) {
        val editor = prefs.edit().putLong(LAST_CHECK, System.currentTimeMillis()).remove(CHECK_ERROR)
        if (release == null) editor.remove(AVAILABLE) else editor.putString(AVAILABLE, release.encode())
        editor.apply()
        if (release == null) app.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        else notifyAvailability(release)
    }

    internal fun recordCheckError(message: String) {
        prefs.edit().putString(CHECK_ERROR, message).apply()
    }

    internal fun recordDownloadError(message: String?) {
        prefs.edit().putString(DOWNLOAD_ERROR, message).apply()
    }

    internal fun saveVerified(release: UpdateRelease, digest: String, partial: File) {
        val target = apk(release)
        check(target.parentFile?.let { it.mkdirs() || it.isDirectory } == true)
        java.nio.file.Files.move(partial.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        prefs.edit().putString(READY, release.encode()).putString(READY_DIGEST, digest).remove(DOWNLOAD_ERROR).apply()
        target.parentFile?.listFiles()?.filter { it.isFile && it != target }?.forEach(File::delete)
        partial.parentFile?.listFiles()?.filter(File::isFile)?.forEach(File::delete)
    }

    internal fun partial(release: UpdateRelease): File = File(File(app.filesDir, "app-update-downloads"), "${release.apkName}.part").also {
        check(it.parentFile?.let { dir -> dir.mkdirs() || dir.isDirectory } == true)
    }

    internal fun downloadNetwork(scheduled: Network?): Network? {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        return (scheduled ?: manager.activeNetwork)?.takeIf(::mayTransferOn)
    }

    internal fun mayTransferOn(network: Network): Boolean {
        val capabilities = app.getSystemService(ConnectivityManager::class.java).getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (!prefs.getBoolean(WIFI_ONLY, true) || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }

    internal fun isAutomaticEnabled() = prefs.getBoolean(AUTOMATIC, true) && installed.usesReleaseCertificate

    private fun apk(release: UpdateRelease) = File(File(app.filesDir, "app-updates"), release.apkName)

    private fun readyFor(candidate: UpdateRelease): Pair<UpdateRelease, String>? {
        val saved = prefs.getString(READY, null)?.let(UpdateRelease::decode)?.takeIf(installed::canUpgradeTo) ?: return null
        val digest = prefs.getString(READY_DIGEST, null)?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
        if (saved.tag != candidate.tag || saved.code != candidate.code || saved.apkBytes != candidate.apkBytes) return null
        if (candidate.assetDigest != null && candidate.assetDigest != digest) return null
        return candidate to digest
    }

    private fun schedulePeriodic() {
        val periodic = PeriodicWorkRequestBuilder<AppReleaseCheckWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(24, TimeUnit.HOURS).setInputData(workDataOf("periodic" to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        work.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, periodic)
    }

    private fun notifyAvailability(release: UpdateRelease) {
        if (prefs.getLong(LAST_NOTICE, 0) >= release.code) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return
        val notifications = app.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return
        notifications.createNotificationChannel(NotificationChannel(NOTIFICATION_CHANNEL, "Aggiornamenti Catasto Italia", NotificationManager.IMPORTANCE_DEFAULT))
        val target = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notice = NotificationCompat.Builder(app, NOTIFICATION_CHANNEL)
            .setSmallIcon(R.drawable.ic_app_update_notification).setContentTitle("Aggiornamento Catasto Italia disponibile")
            .setContentText("Versione ${release.versionName}. Apri Impostazioni → Aggiornamenti.")
            .setContentIntent(target).setAutoCancel(true).build()
        try {
            notifications.notify(NOTIFICATION_ID, notice)
            prefs.edit().putLong(LAST_NOTICE, release.code).apply()
        } catch (_: SecurityException) {
            // Notification permission may be revoked between checking and posting.
        }
    }
}

class AppUpdateProvider : FileProvider()

class AppReleaseCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (TermsAcceptanceStore(applicationContext).readCurrent() == null) return@withContext Result.success()
        val updates = AppUpdates(applicationContext)
        if (inputData.getBoolean("periodic", false) && !updates.isAutomaticEnabled()) return@withContext Result.success()
        try {
            updates.recordCheck(UpdateTransport().findRelease(updates.installed))
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            updates.recordCheckError("Controllo non riuscito. Riprova con una connessione a GitHub.")
            Result.failure()
        }
    }
}

class AppUpdateDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        updateDownloadLock.withLock { transfer() }
    }

    private suspend fun transfer(): Result {
        if (TermsAcceptanceStore(applicationContext).readCurrent() == null) return Result.failure()
        val updates = AppUpdates(applicationContext)
        if (!updates.installed.usesReleaseCertificate) return Result.failure()
        val release = updates.candidate()?.takeIf { it.tag == inputData.getString("tag") } ?: return Result.failure()
        var partial: File? = null
        return try {
            val scheduled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) network else null
            val connection = updates.downloadNetwork(scheduled) ?: throw IOException("Connessione richiesta")
            val transport = UpdateTransport { connection.openConnection(it.toURL()) as HttpURLConnection }
            val file = updates.partial(release).also { partial = it }
            val expected = transport.download(release, file, { updates.mayTransferOn(connection) }) { downloaded ->
                setProgress(workDataOf(PROGRESS_BYTES to downloaded, PROGRESS_TOTAL to release.apkBytes))
            }
            applicationContext.verifyApk(file, release, expected, verifyDigest = false)
            updates.saveVerified(release, expected, file)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (invalid: InvalidUpdate) {
            partial?.delete()
            updates.recordDownloadError(invalid.message ?: "APK non valido.")
            Result.failure()
        } catch (_: IOException) {
            updates.recordDownloadError("Download interrotto. Il trasferimento parziale viene conservato.")
            if (runAttemptCount < 4) Result.retry() else Result.failure()
        } catch (_: Exception) {
            updates.recordDownloadError("Impossibile scaricare o salvare l’aggiornamento.")
            Result.failure()
        }
    }
}
