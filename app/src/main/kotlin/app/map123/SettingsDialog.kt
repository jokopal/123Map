package app.map123

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.WheelSide

/** Every choice applies at once. */
@Composable
fun SettingsDialog(prefs: AppPrefs, onChange: (AppPrefs) -> Unit, onLicenses: () -> Unit = {}, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(
                    R.string.set_wheel_side, "set_side", prefs.wheelSide,
                    listOf(WheelSide.LEFT to R.string.side_left, WheelSide.RIGHT to R.string.side_right),
                ) { onChange(prefs.copy(wheelSide = it)) }
                Choice(
                    R.string.set_units, "set_units", prefs.units,
                    listOf(Units.METRIC to R.string.units_metric, Units.IMPERIAL to R.string.units_imperial),
                ) { onChange(prefs.copy(units = it)) }
                Row(
                    Modifier.toggleable(prefs.crashReports, role = Role.Switch) { onChange(prefs.copy(crashReports = it)) }.testTag("set_crash"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.set_crash), style = MaterialTheme.typography.labelLarge)
                        Text(stringResource(R.string.set_crash_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(prefs.crashReports, null)
                }
                TextButton(onLicenses, Modifier.testTag("set_licenses")) { Text(stringResource(R.string.set_licenses)) }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun <T : Enum<T>> Choice(title: Int, tag: String, selected: T, options: List<Pair<T, Int>>, onSelect: (T) -> Unit) {
    Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(value == selected, { onSelect(value) }, { Text(stringResource(label)) }, Modifier.testTag("${tag}_${value.name}"))
        }
    }
}
