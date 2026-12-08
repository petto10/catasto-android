package it.catastoitalia.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import it.catastoitalia.survey.InspectionCategory
import it.catastoitalia.survey.OperatorProfile
import it.catastoitalia.survey.defaultInspectionCategories

internal val professionalQualifications = listOf(
    "Tecnico comunale",
    "Responsabile di ufficio o servizio",
    "Responsabile di area",
    "Funzionario amministrativo",
    "Istruttore tecnico",
    "Istruttore amministrativo",
    "Guardia Ecologica Volontaria (GEV)",
    "Agente di Polizia Locale",
    "Geometra",
    "Architetto",
    "Ingegnere",
    "Agronomo",
    "Dottore forestale",
    "Operatore di Protezione Civile",
    "Libero professionista",
    "Volontario",
    "Privato cittadino",
)

@Composable
internal fun OperatorProfilePanel(state: SurveyState, actions: SurveyActions) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    Panel {
        Text("Profilo operatore", style = MaterialTheme.typography.titleMedium)
        val profile = state.operatorDraft
        if (profile == null) {
            Text("Compila i dati che vuoi inserire nei nuovi documenti.", style = MaterialTheme.typography.bodyMedium)
        } else {
            profile.fullName.takeIf(String::isNotBlank)?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
            profile.qualification.takeIf(String::isNotBlank)?.let { Text(it) }
            profile.organization.takeIf(String::isNotBlank)?.let { Text(it) }
            if (state.operatorProfile == null) {
                Text("Conferma i dati ripristinati e la dichiarazione per usare il profilo nei nuovi documenti.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { editing = true }, modifier = Modifier.testTag("operator-edit")) {
                Text(if (profile == null) "Configura profilo" else "Modifica profilo")
            }
            if (profile != null) TextButton(onClick = { removing = true }) { Text("Rimuovi") }
        }
    }
    if (editing) OperatorProfileEditor(state.operatorDraft, false, onDismiss = { editing = false }) { profile ->
        actions.onSaveOperatorProfile(profile, true)
        editing = false
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text("Rimuovere il profilo attuale?") },
            text = { Text("I sopralluoghi già archiviati mantengono i dati acquisiti in origine.") },
            confirmButton = {
                TextButton(onClick = {
                    actions.onSaveOperatorProfile(OperatorProfile(), false)
                    removing = false
                }) { Text("Rimuovi") }
            },
            dismissButton = { TextButton(onClick = { removing = false }) { Text("Annulla") } },
        )
    }
}

@Composable
internal fun OperatorSetupDialog(state: SurveyState, actions: SurveyActions, onDismiss: () -> Unit) {
    OperatorProfileEditor(state.operatorDraft, true, onDismiss = {
        actions.onSkipOperatorSetup()
        onDismiss()
    }) { profile ->
        actions.onSaveOperatorProfile(profile, true)
        onDismiss()
    }
}

@Composable
private fun OperatorProfileEditor(
    initial: OperatorProfile?,
    guided: Boolean,
    onDismiss: () -> Unit,
    onSave: (OperatorProfile) -> Unit,
) {
    val profile = initial ?: OperatorProfile()
    var fullName by rememberSaveable { mutableStateOf(profile.fullName) }
    val hasCustomQualification = profile.qualification.isNotBlank() && profile.qualification !in professionalQualifications
    var qualification by rememberSaveable {
        mutableStateOf(if (hasCustomQualification) CUSTOM_QUALIFICATION else profile.qualification)
    }
    var customQualification by rememberSaveable { mutableStateOf(profile.qualification.takeIf { hasCustomQualification }.orEmpty()) }
    var organization by rememberSaveable { mutableStateOf(profile.organization) }
    var office by rememberSaveable { mutableStateOf(profile.office) }
    var employeeId by rememberSaveable { mutableStateOf(profile.employeeId) }
    var registration by rememberSaveable { mutableStateOf(profile.registration) }
    var contact by rememberSaveable { mutableStateOf(profile.contact) }
    var accepted by rememberSaveable { mutableStateOf(false) }
    val draft = OperatorProfile(fullName, if (qualification == CUSTOM_QUALIFICATION) customQualification else qualification,
        organization, office, employeeId, registration, contact)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (guided) "Configura il profilo operatore" else "Profilo operatore") },
        text = {
            DialogColumn {
                Text("Il profilo è facoltativo. Le qualifiche sono autodichiarate.",
                    style = MaterialTheme.typography.bodyMedium)
                OperatorField(fullName, { fullName = it; accepted = false }, "Nome e cognome", "operator-name")
                CatalogChoice(
                    label = qualification.ifBlank { "Scegli una qualifica" },
                    options = listOf("") + professionalQualifications + CUSTOM_QUALIFICATION,
                    itemLabel = { it.ifBlank { "Nessuna qualifica" } },
                    modifier = Modifier.testTag("operator-qualification"),
                ) { qualification = it; accepted = false }
                if (qualification == CUSTOM_QUALIFICATION) {
                    OperatorField(customQualification, { customQualification = it; accepted = false }, "Qualifica personalizzata")
                }
                OperatorField(organization, { organization = it; accepted = false }, "Ente di appartenenza")
                OperatorField(office, { office = it; accepted = false }, "Ufficio o servizio")
                OperatorField(employeeId, { employeeId = it; accepted = false }, "Matricola o numero identificativo")
                OperatorField(registration, { registration = it; accepted = false }, "Numero di iscrizione all’albo")
                OperatorField(contact, { contact = it; accepted = false }, "Recapito professionale")
                LegalCheckbox(accepted, { accepted = it },
                    "Dichiaro che i dati e le qualifiche indicati sono veritieri e di disporre delle autorizzazioni eventualmente necessarie.",
                    Modifier.testTag("operator-declaration"))
            }
        },
        confirmButton = {
            TextButton(
                enabled = accepted && !draft.isBlank && (qualification != CUSTOM_QUALIFICATION || customQualification.isNotBlank()),
                onClick = { onSave(draft) }, modifier = Modifier.testTag("operator-save"),
            ) { Text("Salva profilo") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (guided) "Salta" else "Annulla") } },
    )
}

@Composable
private fun OperatorField(value: String, onChange: (String) -> Unit, label: String, tag: String? = null) {
    val modifier = Modifier.fillMaxWidth()
    OutlinedTextField(
        value = value, onValueChange = { onChange(it.take(160)) }, label = { Text(label) }, singleLine = true,
        modifier = if (tag == null) modifier else modifier.testTag(tag),
    )
}

@Composable
internal fun InspectionCategoryPicker(
    category: InspectionCategory?,
    categories: List<InspectionCategory>,
    emptyLabel: String,
    modifier: Modifier = Modifier,
    onSelect: (InspectionCategory?) -> Unit,
) {
    val options = if (category != null && categories.none { it.id == category.id }) categories + category else categories
    CatalogChoice(
        label = category?.name ?: emptyLabel,
        options = listOf<InspectionCategory?>(null) + options,
        itemLabel = { it?.name ?: emptyLabel },
        modifier = modifier,
        onSelect = onSelect,
    )
}

@Composable
internal fun <T> CatalogChoice(
    label: String,
    options: List<T>,
    itemLabel: (T) -> String,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { expanded = true }, modifier = modifier.fillMaxWidth()) {
            Text(label, modifier = Modifier.fillMaxWidth())
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(itemLabel(option)) }, onClick = {
                    expanded = false
                    onSelect(option)
                })
            }
        }
    }
}

@Composable
internal fun InspectionCategoriesPanel(state: SurveyState, actions: SurveyActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var editId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val custom = state.inspectionCategories.filter { category -> defaultInspectionCategories.none { it.id == category.id } }
    Panel {
        Text("Categorie di sopralluogo", style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = { open = true }, modifier = Modifier.testTag("manage-inspection-categories")) {
            Text("Gestisci categorie personalizzate")
        }
    }
    if (open && !editing && deletingId == null) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Categorie personalizzate") },
            text = {
                DialogColumn {
                    if (custom.isEmpty()) Text("Nessuna categoria personalizzata.")
                    custom.forEach { category ->
                        Text(category.name, style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { editId = category.id; editing = true }) { Text("Modifica") }
                            TextButton(onClick = { deletingId = category.id }) { Text("Rimuovi") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { editId = null; editing = true }) { Text("Nuova categoria") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Chiudi") } },
        )
    }
    if (editing) {
        var name by rememberSaveable(editId) { mutableStateOf(custom.firstOrNull { it.id == editId }?.name.orEmpty()) }
        val duplicate = state.inspectionCategories.any { it.id != editId && it.name.equals(name.trim(), ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(if (editId == null) "Nuova categoria" else "Modifica categoria") },
            text = {
                Column(Modifier.padding(vertical = 4.dp)) {
                    OutlinedTextField(name, { name = it.take(80) }, label = { Text("Nome") }, singleLine = true,
                        isError = duplicate, modifier = Modifier.fillMaxWidth().testTag("inspection-category-name"))
                    if (duplicate) Text("Il nome è già in uso.", color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !duplicate, onClick = {
                    actions.onSaveInspectionCategory(editId, name)
                    editing = false
                }, modifier = Modifier.testTag("inspection-category-save")) { Text("Salva categoria") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Annulla") } },
        )
    }
    deletingId?.let { id ->
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text("Rimuovere la categoria?") },
            text = { Text("La categoria rimane nei sopralluoghi ai quali è già stata assegnata.") },
            confirmButton = { TextButton(onClick = { actions.onDeleteInspectionCategory(id); deletingId = null }) { Text("Rimuovi") } },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text("Annulla") } },
        )
    }
}

private const val CUSTOM_QUALIFICATION = "Altra qualifica personalizzata"
