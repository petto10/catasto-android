package it.catastoitalia.app

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import it.catastoitalia.app.ui.ReportConsentPrompt
import it.catastoitalia.app.ui.ReportDefaults
import it.catastoitalia.app.ui.ReportFormat
import it.catastoitalia.app.ui.ReportLogo
import it.catastoitalia.app.ui.ReportOptions
import it.catastoitalia.app.ui.SurveyState
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns temporary logo files and consumes each declaration token at most once. */
internal class ReportConsentController(
    private val context: Context,
    private val store: ReportDefaultsStore,
    private val output: File,
    private val state: MutableStateFlow<SurveyState>,
) {
    private val mutex = Mutex()
    private var pending: Pending? = null

    suspend fun initialize() = mutex.withLock { refreshSettings() }

    suspend fun importLogo(uri: Uri) = propose {
        val staged = withContext(Dispatchers.IO) { stageReportLogo(context, uri, output) }
        offerLogo(staged) {
            val identity = withContext(Dispatchers.IO) { store.read().options().rightsIdentity(staged) }
            request(requiresRights = true, stagedLogo = staged) {
                withContext(Dispatchers.IO) {
                    requireNotNull(store.logo.parentFile).mkdirs()
                    Files.move(staged.toPath(), store.logo.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    store.rememberRights(identity)
                }
                refreshSettings(logoChanged = true)
            }
        }
    }

    suspend fun clearLogo() = propose {
        val identity = withContext(Dispatchers.IO) { store.read().options().rightsIdentity(null) }
        request(requiresRights = store.requiresRights(identity)) {
            withContext(Dispatchers.IO) {
                check(!store.logo.isFile || store.logo.delete())
                store.rememberRights(identity)
            }
            refreshSettings(logoChanged = true)
        }
    }

    suspend fun saveDefaults(defaults: ReportDefaults) = propose {
        val identity = withContext(Dispatchers.IO) { defaults.options().rightsIdentity(localLogo()) }
        request(requiresRights = store.requiresRights(identity)) {
            withContext(Dispatchers.IO) { store.save(defaults, identity) }
            refreshSettings()
        }
    }

    suspend fun authorizeDefaults() = propose {
        val identity = withContext(Dispatchers.IO) { defaultIdentity() }
        request(requiresRights = store.requiresRights(identity)) {
            withContext(Dispatchers.IO) { store.rememberRights(identity) }
            refreshSettings()
        }
    }

    suspend fun requestDocument(options: ReportOptions, generate: suspend (File?) -> Unit) = propose {
        val staged = withContext(Dispatchers.IO) {
            when (val choice = options.logo) {
                ReportLogo.Default -> localLogo()?.let { stageReportLogo(context, Uri.fromFile(it), output) }
                ReportLogo.Omit -> null
                is ReportLogo.Custom -> stageReportLogo(context, Uri.parse(choice.uri), output)
            }
        }
        offerLogo(staged) {
            val identity = withContext(Dispatchers.IO) { options.rightsIdentity(staged) }
            val requiresRights = store.requiresRights(identity, singleReport = true)
            request(requiresRights, format = options.format, stagedLogo = staged) {
                if (requiresRights) {
                    val isDefault = withContext(Dispatchers.IO) {
                        val isDefault = identity == defaultIdentity()
                        store.rememberRights(identity, singleReport = !isDefault)
                        isDefault
                    }
                    if (isDefault) refreshSettings()
                }
                generate(staged)
            }
        }
    }

    suspend fun confirm(token: String, rightsAccepted: Boolean, responsibilityAccepted: Boolean) = mutex.withLock {
        val choice = pending?.takeIf { it.prompt.token == token } ?: return@withLock
        if (choice.prompt.requiresRights && !rightsAccepted || choice.prompt.generatesDocument && !responsibilityAccepted) {
            return@withLock
        }
        clear()
        try {
            choice.complete()
        } finally {
            withContext(Dispatchers.IO) { choice.stagedLogo?.delete() }
        }
    }

    suspend fun dismiss(token: String) = mutex.withLock {
        val choice = pending?.takeIf { it.prompt.token == token } ?: return@withLock
        clear()
        withContext(Dispatchers.IO) { choice.stagedLogo?.delete() }
    }

    private suspend fun propose(prepare: suspend () -> Unit) = mutex.withLock {
        if (pending == null && !state.value.reportInProgress) prepare()
    }

    private suspend fun offerLogo(staged: File?, prepare: suspend () -> Unit) {
        try {
            prepare()
        } catch (error: Exception) {
            staged?.delete()
            throw error
        }
    }

    private suspend fun request(
        requiresRights: Boolean,
        format: ReportFormat? = null,
        stagedLogo: File? = null,
        complete: suspend () -> Unit,
    ) {
        if (!requiresRights && format == null) {
            complete()
            return
        }
        val prompt = ReportConsentPrompt(UUID.randomUUID().toString(), requiresRights, format)
        pending = Pending(prompt, stagedLogo, complete)
        state.update { it.copy(reportConsent = prompt) }
    }

    private fun clear() {
        pending = null
        state.update { it.copy(reportConsent = null) }
    }

    private fun localLogo() = store.logo.takeIf(File::isFile)
    private fun defaultIdentity() = store.read().options().rightsIdentity(localLogo())

    private suspend fun refreshSettings(logoChanged: Boolean = false) {
        val (defaults, asset, rightsRequired) = withContext(Dispatchers.IO) {
            val defaults = store.read()
            val asset = if (logoChanged) store.logoInfo(SystemClock.elapsedRealtimeNanos()) else store.logoInfo()
            Triple(defaults, asset, store.requiresRights(defaults.options().rightsIdentity(localLogo())))
        }
        state.update { it.copy(reportDefaults = defaults, reportLogo = asset, reportDefaultRightsRequired = rightsRequired) }
    }

    private data class Pending(
        val prompt: ReportConsentPrompt,
        val stagedLogo: File?,
        val complete: suspend () -> Unit,
    )
}
