package it.catastoitalia.packages

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

internal const val DOWNLOAD_WORK_TAG = "catasto-download"
internal const val AUTOMATIC_WORK_TAG = "catasto-automatic-download"
internal const val TARGET_TAG = "catasto-target:"
internal const val TIMESTAMP_TAG = "catasto-timestamp:"
internal const val TARGET_KEY = "target"
internal const val AUTOMATIC_KEY = "automatic"
internal const val AUTO_UPDATE_SETTING = "auto_update"
internal const val DOWNLOADED_KEY = "downloaded_bytes"
internal const val TOTAL_KEY = "total_bytes"
internal const val MESSAGE_KEY = "message"
private const val AUTO_UPDATE_WORK = "catasto-auto-update"

internal val wifiDownloadConstraints: Constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()
private val manualConstraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

data class DownloadJob(
    val target: DownloadTarget,
    val state: WorkInfo.State,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val message: String?,
) {
    val paused: Boolean get() = state == WorkInfo.State.CANCELLED && message != "Annullato"
}

class OfflinePackages(context: Context) {
    private val store = PackageStore.get(context)
    private val work = WorkManager.getInstance(context)

    val catalog: StateFlow<PackageCatalog?> = store.catalog.asStateFlow()
    val installed: StateFlow<List<InstalledMunicipality>> = store.installed.asStateFlow()
    val gpsCatalogs: StateFlow<List<InstalledGpsCatalog>> = store.gpsCatalogs.asStateFlow()
    val autoUpdate: Boolean get() = store.preferences.getBoolean(AUTO_UPDATE_SETTING, false)

    val jobs: Flow<List<DownloadJob>> = combine(work.getWorkInfosByTagFlow(DOWNLOAD_WORK_TAG), store.stopReasons) { workInfos, reasons ->
        workInfos.mapNotNull { info ->
            val key = info.tags.firstOrNull { it.startsWith(TARGET_TAG) }?.removePrefix(TARGET_TAG) ?: return@mapNotNull null
            runCatching { DownloadTarget.fromKey(key) to info }.getOrNull()
        }.groupBy({ it.first }, { it.second }).map { (target, jobs) ->
            val info = jobs.maxWith(compareBy<WorkInfo> { !it.state.isFinished }.thenBy { stamp(it) })
            val data = if (info.state.isFinished && info.state != WorkInfo.State.CANCELLED) info.outputData else info.progress
            val message = if (info.state == WorkInfo.State.CANCELLED) reasons[target] ?: "Interrotto" else data.getString(MESSAGE_KEY)
            DownloadJob(target, info.state, data.getLong(DOWNLOADED_KEY, 0), data.getLong(TOTAL_KEY, 0), message)
        }.sortedWith(compareBy<DownloadJob> { it.state.isFinished }.thenBy { it.target.key })
    }

    suspend fun refreshManifest(): PackageCatalog = withContext(Dispatchers.IO) { store.refreshManifest(AssetTransfer()) }

    suspend fun exportBackupMaps(destination: java.io.File) = withContext(Dispatchers.IO) {
        store.ready()
        store.backupMaps(destination)
    }

    suspend fun restoreBackupMaps(backup: VerifiedBackupMaps): BackupMapRestore = withContext(Dispatchers.IO) {
        store.ready()
        store.commandLock.withLock { store.restoreMaps(backup) }
    }

    fun estimate(target: DownloadTarget): StorageEstimate? {
        val current = catalog.value ?: return null
        val plan = store.plan(current, target) ?: return null
        return StorageEstimate(plan.downloadBytes, store.requiredBytes(target, plan), store.availableBytes())
    }

    fun download(target: DownloadTarget) {
        store.scope.launch {
            store.ready()
            store.commandLock.withLock {
                store.setStopReason(target, null)
                enqueueDownload(work, target, automatic = false)
            }
        }
    }

    fun resume(target: DownloadTarget) = download(target)

    fun pause(target: DownloadTarget) = stop(target, discardTransfer = false)

    fun cancel(target: DownloadTarget) = stop(target, discardTransfer = true)

    fun downloadGpsCatalog(region: String) = download(DownloadTarget(region, gpsCatalog = true))

    suspend fun remove(id: MunicipalityId) = remove(DownloadTarget(id))

    suspend fun remove(target: DownloadTarget) = withContext(Dispatchers.IO) {
        store.ready()
        store.commandLock.withLock {
            val related = jobs.first().filter { job ->
                target.contains(job.target) || (!job.state.isFinished && job.target.contains(target))
            }.map { it.target }
            val staged = store.stagedTargets().filter(target::contains)
            for (candidate in (related + staged + target).distinct()) {
                cancelDownload(work, store, candidate, discardTransfer = target.contains(candidate))
            }
            store.delete(target)
        }
    }

    fun setAutoUpdate(enabled: Boolean) {
        store.preferences.edit().putBoolean(AUTO_UPDATE_SETTING, enabled).apply()
        if (enabled) {
            val request = PeriodicWorkRequestBuilder<PackageAutoUpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(wifiDownloadConstraints)
                .build()
            work.enqueueUniquePeriodicWork(AUTO_UPDATE_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            work.cancelUniqueWork(AUTO_UPDATE_WORK)
            work.cancelAllWorkByTag(AUTOMATIC_WORK_TAG)
        }
    }

    private fun stop(target: DownloadTarget, discardTransfer: Boolean) {
        store.scope.launch {
            store.ready()
            store.commandLock.withLock { cancelDownload(work, store, target, discardTransfer) }
        }
    }
}

private fun stamp(info: WorkInfo): Long = info.tags.firstOrNull { it.startsWith(TIMESTAMP_TAG) }
    ?.removePrefix(TIMESTAMP_TAG)?.toLongOrNull() ?: 0L

internal fun DownloadTarget.contains(other: DownloadTarget): Boolean = gpsCatalog == other.gpsCatalog &&
    region == other.region && (area == null || area == other.area) && (municipality == null || municipality == other.municipality)

private fun workName(target: DownloadTarget): String = "$DOWNLOAD_WORK_TAG:${target.key}"

internal suspend fun enqueueDownload(work: WorkManager, target: DownloadTarget, automatic: Boolean) {
    val builder = OneTimeWorkRequestBuilder<PackageDownloadWorker>()
        .setInputData(workDataOf(TARGET_KEY to target.key, AUTOMATIC_KEY to automatic))
        .setConstraints(if (automatic) wifiDownloadConstraints else manualConstraints)
        .addTag(DOWNLOAD_WORK_TAG)
        .addTag(TARGET_TAG + target.key)
        .addTag(TIMESTAMP_TAG + System.currentTimeMillis())
    if (automatic) builder.addTag(AUTOMATIC_WORK_TAG)
    work.enqueueUniqueWork(workName(target), ExistingWorkPolicy.KEEP, builder.build()).await()
}

private suspend fun cancelDownload(work: WorkManager, store: PackageStore, target: DownloadTarget, discardTransfer: Boolean) {
    store.setStopReason(target, if (discardTransfer) "Annullato" else "In pausa")
    work.cancelUniqueWork(workName(target)).await()
    if (discardTransfer) {
        store.transferLock(target).withLock { store.transferDirectory(target).deleteRecursively() }
    }
}
