package it.catastoitalia.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import it.catastoitalia.app.CURRENT_TERMS_VERSION
import it.catastoitalia.app.TermsAcceptance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class LegalDocument(val fileName: String, val title: String, val tag: String) {
    TERMS("TERMS_OF_USE.md", "Condizioni d’uso", "legal-terms"),
    PRIVACY("PRIVACY.md", "Informativa privacy", "legal-privacy"),
    DISCLAIMER("DISCLAIMER.md", "Avvertenze", "legal-disclaimer"),
}

@Composable
internal fun TermsGate(state: ScreenState, actions: ScreenActions, onAccept: () -> Unit) {
    var exportOnly by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            actions.onMessageShown()
        }
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            if (exportOnly) {
                RestrictedWorkspace(state, actions) { exportOnly = false }
            } else {
                TermsReview(onAccept, onExport = { exportOnly = true })
            }
        }
    }
}

@Composable
private fun TermsReview(onAccept: () -> Unit, onExport: () -> Unit) {
    var accepted by rememberSaveable { mutableStateOf(false) }
    var document by rememberSaveable { mutableStateOf<LegalDocument?>(null) }
    val terms by legalContent(LegalDocument.TERMS)

    Column(
        Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PageHeader("Condizioni d’uso", "Versione $CURRENT_TERMS_VERSION")
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).testTag("terms-text")) {
            LegalMarkdown(terms, onDocument = { document = it })
        }
        HorizontalDivider()
        TextButton(onClick = { document = LegalDocument.PRIVACY }, modifier = Modifier.testTag("terms-privacy")) {
            Text("Leggi l’informativa privacy")
        }
        LegalCheckbox(accepted, { accepted = it }, "Ho letto e accetto le condizioni d’uso", Modifier.testTag("terms-check"))
        Button(
            enabled = accepted && terms?.isSuccess == true,
            onClick = onAccept,
            modifier = Modifier.fillMaxWidth().testTag("terms-accept"),
        ) { Text("Accetta e continua") }
        TextButton(onClick = onExport, modifier = Modifier.fillMaxWidth().testTag("terms-export")) {
            Text("Non accetto · Vai all’archivio")
        }
    }
    document?.let { LegalDocumentDialog(it, { document = it }, onDismiss = { document = null }) }
}

@Composable
private fun RestrictedWorkspace(state: ScreenState, actions: ScreenActions, onReviewTerms: () -> Unit) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var reportTarget by remember { mutableStateOf<ReportTarget?>(null) }
    BackHandler {
        if (showSettings) showSettings = false else onReviewTerms()
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Text("Archivio ed esportazioni", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onReviewTerms, modifier = Modifier.testTag("terms-reopen")) {
                Text("Rivedi le condizioni d’uso")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showSettings = false }, enabled = showSettings) { Text("Archivio") }
                TextButton(
                    onClick = { showSettings = true }, enabled = !showSettings,
                    modifier = Modifier.testTag("terms-settings"),
                ) { Text("Impostazioni") }
            }
            if (state.survey.reportInProgress) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        HorizontalDivider()
        if (showSettings) {
            SettingsScreen(state, actions, readOnly = true) {}
        } else {
            SurveyArchive(
                state.survey, actions.survey, onAddParcelToInspection = {},
                onReport = { reportTarget = it }, readOnly = true,
            )
        }
    }
    reportTarget?.let { ReportOptionsDialog(it, state.survey, actions.survey) { reportTarget = null } }
    ReportConsentDialogs(state.survey, actions.survey)
}

@Composable
internal fun LegalDocumentsPanel(acceptance: TermsAcceptance?) {
    var document by rememberSaveable { mutableStateOf<LegalDocument?>(null) }
    Panel {
        Text("Condizioni e privacy", style = MaterialTheme.typography.titleMedium)
        acceptance?.let {
            Text("Condizioni ${it.version} accettate il ${timeLabel(it.acceptedAtMillis)}", style = MaterialTheme.typography.bodySmall)
        }
        LegalDocument.entries.forEach { item ->
            TextButton(onClick = { document = item }, modifier = Modifier.testTag(item.tag)) { Text(item.title) }
        }
    }
    document?.let { LegalDocumentDialog(it, { document = it }, onDismiss = { document = null }) }
}

@Composable
private fun LegalDocumentDialog(document: LegalDocument, onDocument: (LegalDocument) -> Unit, onDismiss: () -> Unit) {
    val content by legalContent(document)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(document.title) },
        text = {
            key(document) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).testTag("legal-document-text")) {
                    LegalMarkdown(content, onDocument)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Chiudi") } },
    )
}

@Composable
internal fun LegalCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Checkbox, onValueChange = onCheckedChange),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun legalContent(document: LegalDocument): State<Result<List<String>>?> {
    val context = LocalContext.current.applicationContext
    return produceState<Result<List<String>>?>(null, document, context) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching { context.assets.open("legal/${document.fileName}").bufferedReader(Charsets.UTF_8).use { it.readLines() } }
        }
    }
}

private val markdownLink = Regex("\\[([^]]+)]\\(([^)]+)\\)")

@Composable
private fun LegalMarkdown(content: Result<List<String>>?, onDocument: (LegalDocument) -> Unit) {
    if (content == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val lines = content.getOrNull()
    if (lines == null) {
        Text("Documento locale non disponibile.", color = MaterialTheme.colorScheme.error)
        return
    }
    val style = TextLinkStyles(style = SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    for (line in lines) {
        when {
            line.isBlank() || line.startsWith("# ") -> Unit
            line.startsWith("##") -> Text(
                line.trimStart('#', ' '),
                Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
            else -> {
                val value = line.replace("**", "").replace("`", "").let {
                    if (it.startsWith("- ")) "• ${it.removePrefix("- ")}" else it
                }
                val paragraph = buildAnnotatedString {
                    var end = 0
                    for (match in markdownLink.findAll(value)) {
                        append(value.substring(end, match.range.first))
                        val (label, destination) = match.destructured
                        val local = LegalDocument.entries.firstOrNull { it.fileName == destination }
                        when {
                            local != null -> withLink(LinkAnnotation.Clickable(destination, style) { onDocument(local) }) { append(label) }
                            destination.startsWith("https://") -> withLink(LinkAnnotation.Url(destination, style)) { append(label) }
                            destination.startsWith("README.md") -> withLink(
                                LinkAnnotation.Url("https://github.com/petto10/catasto-android/blob/main/$destination", style),
                            ) { append(label) }
                            else -> append(label)
                        }
                        end = match.range.last + 1
                    }
                    append(value.substring(end))
                }
                Text(paragraph, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
