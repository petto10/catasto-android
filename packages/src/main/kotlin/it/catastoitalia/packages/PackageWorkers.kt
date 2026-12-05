package it.catastoitalia.packages

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.zip.ZipException

private const val CHANNEL_ID = "catasto_offline_downloads"

class PackageDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val key = inputData.getString(TARGET_KEY) ?: return@withContext Result.failure()
        val target = runCatching { DownloadTarget.fromKey(key) }.getOrElse { return@withContext Result.failure() }
        val store = PackageStore.get(applicationContext)
        val automatic = inputData.getBoolean(AUTOMATIC_KEY, false)
        store.ready()
        store.transferLock(target).withLock {
            performDownload(target, store, automatic)
        }
    }

    private suspend fun performDownload(target: DownloadTarget, store: PackageStore, automatic: Boolean): Result {
        var total = 0L
        var downloaded = 0L
        try {
            if (automatic && !store.preferences.getBoolean(AUTO_UPDATE_SETTING, false)) return Result.success()
            val transfer = AssetTransfer(networkCheck(applicationContext, automatic))
            val manifest = store.catalog.value ?: store.refreshManifest(transfer)
            val plan = store.plan(manifest, target) ?: throw TransferRejected("Zona assente dal catalogo Catasto Data.")
            if (automatic && store.installed.value.none { DownloadTarget(it.id) == target }) return Result.success()
            total = plan.downloadBytes
            if (store.requiredBytes(target, plan) > store.availableBytes()) {
                throw TransferRejected("Spazio insufficiente per scaricare e installare la cartografia.")
            }
            if (total == 0L) return Result.success()
            var lastReportedAt = Long.MIN_VALUE / 2
            val title = if (target.gpsCatalog) "Catalogo GPS ${target.region}" else "Cartografia ${target.municipality ?: target.area ?: target.region}"
            setForeground(downloadNotification(title, 0, total))
            PackageInstaller(store, transfer).install(plan, target, automatic) { bytes ->
                downloaded = bytes
                val now = SystemClock.elapsedRealtime()
                if (now - lastReportedAt >= 500) {
                    lastReportedAt = now
                    setProgress(workDataOf(DOWNLOADED_KEY to bytes, TOTAL_KEY to total))
                    setForeground(downloadNotification(title, bytes, total))
                }
            }
            return Result.success(workDataOf(DOWNLOADED_KEY to total, TOTAL_KEY to total))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val canRetry = error is IOException && error !is InvalidPackage && error !is TransferRejected && error !is ZipException
            if (canRetry && runAttemptCount < 3) return Result.retry()
            val message = when (error) {
                is TransferRejected, is InvalidPackage, is TransferUnavailable -> error.message
                is IOException -> "Trasferimento interrotto. Verifica la connessione e lo spazio, quindi riprendi."
                else -> "Il pacchetto non è installabile. Aggiorna il catalogo e riprova."
            }
            return Result.failure(workDataOf(DOWNLOADED_KEY to downloaded, TOTAL_KEY to total, MESSAGE_KEY to message))
        }
    }

    private fun downloadNotification(title: String, bytes: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Download cartografia", NotificationManager.IMPORTANCE_LOW))
        val cancel = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val percent = (bytes.toDouble() / total * 100).toInt().coerceIn(0, 100)
        val notification = Notification.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, percent, percent == 100)
            .setContentText(if (percent == 100) "Verifica e installazione" else "$percent%")
            .addAction(Notification.Action.Builder(null, "Interrompi", cancel).build())
            .build()
        val notificationId = id.hashCode() and Int.MAX_VALUE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId.coerceAtLeast(1), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(notificationId.coerceAtLeast(1), notification)
    }
}

class PackageAutoUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val store = PackageStore.get(applicationContext)
        store.ready()
        if (!store.preferences.getBoolean(AUTO_UPDATE_SETTING, false) || store.installed.value.isEmpty()) return@withContext Result.success()
        try {
            val manifest = store.refreshManifest(AssetTransfer(networkCheck(applicationContext, true)))
            val updated = manifest.regions.flatMap { it.areas }.flatMap { it.municipalities }.associateBy { it.id }
            val work = WorkManager.getInstance(applicationContext)
            store.commandLock.withLock {
                for (municipality in store.installed.value) {
                    val available = updated[municipality.id] ?: continue
                    val target = DownloadTarget(municipality.id)
                    if (!store.preferences.getBoolean(AUTO_UPDATE_SETTING, false)) break
                    if (available.packageVersion != municipality.version && target !in store.stopReasons.value) {
                        enqueueDownload(work, target, automatic = true)
                    }
                }
            }
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: TransferRejected) {
            Result.failure()
        } catch (_: IOException) {
            Result.retry()
        } catch (_: Exception) {
            Result.failure()
        }
    }
}

private fun networkCheck(context: Context, automatic: Boolean): () -> Unit {
    if (!automatic) return {}
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    var checkedAt = Long.MIN_VALUE / 2
    return {
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt >= 500) {
            val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
                throw TransferUnavailable("Aggiornamento in attesa di una connessione Wi-Fi.")
            }
            checkedAt = now
        }
    }
}
