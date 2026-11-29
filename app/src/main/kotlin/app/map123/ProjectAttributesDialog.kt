package app.map123

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta

enum class AttributeProblem { MISSING, NOT_A_NUMBER, TOO_LONG, NOT_A_CHOICE }

/** Null when the value may be saved (P-04). */
internal fun attributeProblem(a: ProjectAttribute): AttributeProblem? = when {
    a.value.isBlank() -> if (a.required) AttributeProblem.MISSING else null
    a.maxLength > 0 && a.value.length > a.maxLength -> AttributeProblem.TOO_LONG
    a.type == ProjectAttributeType.NUMERIC && a.value.trim().replace(',', '.').toDoubleOrNull()?.isFinite() != true -> AttributeProblem.NOT_A_NUMBER
    a.type == ProjectAttributeType.OPTIONS && a.value !in a.choices -> AttributeProblem.NOT_A_CHOICE
    else -> null
}

/** Values and definitions of the project's attributes (P-04, S16). */
@Composable
fun ProjectAttributesDialog(attributes: List<ProjectAttribute>, onSave: (List<ProjectAttribute>) -> Unit, onDismiss: () -> Unit) {
    val list = remember { mutableStateListOf<ProjectAttribute>().apply { addAll(attributes) } }
    var editing by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.project_attributes)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("attributes"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (list.isEmpty()) Text(stringResource(R.string.attributes_empty))
                list.forEachIndexed { i, a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { ValueInput(a) { list[i] = a.copy(value = it) } }
                        IconButton({ editing = i }, Modifier.testTag("attribute_edit_${a.name}")) { Icon(Icons.Outlined.Edit, stringResource(R.string.action_rename)) }
                        IconButton({ list.removeAt(i) }, Modifier.testTag("attribute_delete_${a.name}")) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_remove)) }
                    }
                }
                TextButton({ editing = list.size }, Modifier.testTag("attribute_add")) { Text(stringResource(R.string.attribute_new)) }
            }
        },
        confirmButton = {
            TextButton({ onSave(list.toList()) }, Modifier.testTag("attributes_save"), enabled = list.all { attributeProblem(it) == null }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    editing?.let { i ->
        AttributeDialog(
            list.getOrNull(i), taken = list.filterIndexed { k, _ -> k != i }.map { it.name.lowercase() },
            onOk = { if (i < list.size) list[i] = it else list += it; editing = null }, onDismiss = { editing = null },
        )
    }
}

@Composable
private fun ValueInput(a: ProjectAttribute, onValue: (String) -> Unit) {
    val label = a.name + if (a.required) " *" else ""
    val problem = attributeProblem(a)
    if (a.type == ProjectAttributeType.OPTIONS) {
        var open by remember { mutableStateOf(false) }
        Box {
            OutlinedButton({ open = true }, Modifier.fillMaxWidth().testTag("attribute_${a.name}")) { Text("$label: " + a.value.ifBlank { "–" }) }
            DropdownMenu(open, { open = false }) {
                (listOf("") + a.choices).forEach { c -> DropdownMenuItem({ Text(c.ifEmpty { "–" }) }, { open = false; onValue(c) }, Modifier.testTag("choice_$c")) }
            }
        }
    } else {
        OutlinedTextField(
            a.value, onValue, Modifier.fillMaxWidth().testTag("attribute_${a.name}"), label = { Text(label) }, singleLine = true, isError = problem != null,
            supportingText = problem?.takeIf { it != AttributeProblem.MISSING }?.let { p ->
                { Text(stringResource(if (p == AttributeProblem.TOO_LONG) R.string.attribute_too_long else R.string.attribute_not_number, a.maxLength)) }
            },
            keyboardOptions = KeyboardOptions(keyboardType = if (a.type == ProjectAttributeType.NUMERIC) KeyboardType.Decimal else KeyboardType.Text),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttributeDialog(initial: ProjectAttribute?, taken: List<String>, onOk: (ProjectAttribute) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var type by remember { mutableStateOf(initial?.type ?: ProjectAttributeType.TEXT) }
    var choices by remember { mutableStateOf(initial?.choices.orEmpty().joinToString("\n")) }
    var required by remember { mutableStateOf(initial?.required ?: false) }
    var length by remember { mutableStateOf(initial?.maxLength?.takeIf { it > 0 }?.toString() ?: "") }
    val options = type == ProjectAttributeType.OPTIONS
    val max = if (length.isBlank()) 0 else length.trim().toIntOrNull()?.takeIf { it in 1..10_000 }
    val ok = name.isNotBlank() && name.trim().lowercase() !in taken && max != null && (!options || parseChoices(choices).isNotEmpty())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(initial?.name ?: stringResource(R.string.attribute_new)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("attribute_name"), label = { Text(stringResource(R.string.form_name)) }, singleLine = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        ProjectAttributeType.TEXT to R.string.field_text, ProjectAttributeType.NUMERIC to R.string.field_number,
                        ProjectAttributeType.OPTIONS to R.string.field_options,
                    ).forEach { (t, label) -> FilterChip(type == t, { type = t }, { Text(stringResource(label)) }, Modifier.testTag("attribute_type_${t.name}")) }
                }
                if (options) {
                    OutlinedTextField(choices, { choices = it }, Modifier.fillMaxWidth().testTag("attribute_choices"), label = { Text(stringResource(R.string.field_choices)) })
                } else {
                    OutlinedTextField(
                        length, { length = it }, Modifier.fillMaxWidth().testTag("attribute_length"), label = { Text(stringResource(R.string.attribute_length)) },
                        singleLine = true, isError = max == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
                CheckRow(stringResource(R.string.attribute_required), required, Modifier.testTag("attribute_required")) { required = it }
            }
        },
        confirmButton = {
            TextButton(
                {
                    val base = initial ?: ProjectAttribute(SyncMeta("", 0, 0, ""), "", "", type, emptyList(), false, 0)
                    val list = if (options) parseChoices(choices) else emptyList()
                    val changed = base.copy(name = name.trim(), type = type, choices = list, required = required, maxLength = if (options) 0 else max ?: 0)
                    // A value that no longer fits the type is dropped; the rest shows its problem.
                    onOk(if (options && changed.value !in list) changed.copy(value = "") else changed)
                },
                Modifier.testTag("attribute_ok"), enabled = ok,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
