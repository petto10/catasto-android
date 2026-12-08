package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@Composable
internal fun ReportConsentDialogs(state: SurveyState, actions: SurveyActions) {
    val prompt = state.reportConsent ?: return
    var rights by rememberSaveable(prompt.token) { mutableStateOf(false) }
    var responsibility by rememberSaveable(prompt.token) { mutableStateOf(false) }
    val dismiss = { actions.onDismissReportConsent(prompt.token) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (prompt.generatesDocument) "Dichiarazione di responsabilità" else "Dichiarazione sui diritti d’uso") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (prompt.generatesDocument) {
                    Text(reportResponsibility)
                    LegalCheckbox(responsibility, { responsibility = it }, reportResponsibilityConfirmation,
                        Modifier.testTag("report-consent-responsibility"))
                }
                if (prompt.requiresRights) {
                    LegalCheckbox(rights, { rights = it }, reportIdentityDeclaration, Modifier.testTag("report-consent-rights"))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = (!prompt.requiresRights || rights) && (!prompt.generatesDocument || responsibility),
                onClick = { actions.onConfirmReportConsent(prompt.token, rights, responsibility) },
                modifier = Modifier.testTag("report-consent-confirm"),
            ) { Text(prompt.format?.let { "Genera ${it.label}" } ?: "Conferma") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Annulla") } },
    )
}

private const val reportIdentityDeclaration = "Dichiaro di disporre dei diritti e delle autorizzazioni necessari per l'utilizzo dei loghi, degli stemmi, dei marchi e delle denominazioni inserite. Mi assumo la responsabilità del loro utilizzo e della diffusione dei documenti generati."

private val reportResponsibility = """
    L'utente è responsabile della correttezza dei dati inseriti, dell'utilizzo autorizzato di loghi, stemmi, marchi, denominazioni e intestazioni, nonché della successiva diffusione del documento.

    La generazione del documento mediante Catasto Italia non conferisce automaticamente valore ufficiale, certificativo o peritale. L'eventuale carattere ufficiale dipende dalle qualifiche, dalle competenze e dalle autorizzazioni del soggetto che lo redige, nonché dal rispetto della normativa applicabile.

    Le informazioni catastali e le rilevazioni GPS devono essere opportunamente verificate.
""".trimIndent()

private const val reportResponsibilityConfirmation = "Dichiaro di aver letto e compreso quanto sopra e di disporre delle eventuali autorizzazioni necessarie."
