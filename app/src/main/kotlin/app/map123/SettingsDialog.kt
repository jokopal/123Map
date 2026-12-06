package app.map123

import android.os.Build
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.ThemeMode
import app.map123.core.designsystem.WheelSide
import app.map123.core.geo.Crs

/** Every choice applies at once. */
@Composable
fun SettingsDialog(prefs: AppPrefs, onChange: (AppPrefs) -> Unit, onLicenses: () -> Unit = {}, onPickGeoid: () -> Unit = {}, geoidFailed: Boolean = false,
    mockStatus: MockStatus = MockStatus.OFF, onDeveloperOptions: () -> Unit = {}, onClose: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.settings_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(
                    R.string.set_theme, "set_theme", prefs.theme,
                    listOf(ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark, ThemeMode.CONTRAST to R.string.theme_contrast, ThemeMode.SYSTEM to R.string.theme_system),
                ) { onChange(prefs.copy(theme = it)) }
                Choice(
                    R.string.set_wheel_side, "set_side", prefs.wheelSide,
                    listOf(WheelSide.LEFT to R.string.side_left, WheelSide.RIGHT to R.string.side_right),
                ) { onChange(prefs.copy(wheelSide = it)) }
                Choice(
                    R.string.set_units, "set_units", prefs.units,
                    listOf(Units.METRIC to R.string.units_metric, Units.IMPERIAL to R.string.units_imperial),
                ) { onChange(prefs.copy(units = it)) }
                Choice(
                    R.string.set_coords, "set_coords", prefs.coords,
                    listOf(CoordFormat.DECIMAL to R.string.coords_decimal, CoordFormat.DMS to R.string.coords_dms, CoordFormat.UTM to R.string.coords_utm, CoordFormat.CRS to R.string.coords_crs),
                ) { onChange(prefs.copy(coords = it)); if (it == CoordFormat.CRS) picking = true }
                if (prefs.coords == CoordFormat.CRS) {
                    TextButton({ picking = true }, Modifier.testTag("set_crs")) { Text(crsLabel(prefs.epsg)) }
                    if (Crs.byEpsg(prefs.epsg)?.datumAssumed == true) Text(stringResource(R.string.export_datum_note), style = MaterialTheme.typography.bodySmall)
                }
                Choice(
                    R.string.set_geoid, "set_geoid", prefs.geoid,
                    listOf(GeoidChoice.RECEIVER to R.string.geoid_receiver, GeoidChoice.EGM96 to R.string.geoid_egm96, GeoidChoice.FILE to R.string.geoid_file),
                ) { if (it == GeoidChoice.FILE && prefs.geoidName.isEmpty()) onPickGeoid() else onChange(prefs.copy(geoid = it)) }
                if (prefs.geoid == GeoidChoice.FILE) TextButton(onPickGeoid, Modifier.testTag("set_geoid_pick")) { Text(prefs.geoidName) }
                if (geoidFailed && prefs.geoid != GeoidChoice.RECEIVER) {
                    Text(stringResource(R.string.geoid_failed), Modifier.testTag("set_geoid_failed"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Choice(R.string.set_stake, "set_stake", prefs.stakeAlert, StakeAlert.entries.map { it to it.label }) { onChange(prefs.copy(stakeAlert = it)) }
                SwitchRow(R.string.set_grid, R.string.set_grid_hint, prefs.grid, "set_grid") { onChange(prefs.copy(grid = it)) }
                SwitchRow(R.string.set_mock, R.string.set_mock_hint, prefs.mockLocation, "set_mock") { onChange(prefs.copy(mockLocation = it)) }
                CameraSettings(prefs, onChange)
                when (mockStatus.takeIf { prefs.mockLocation }) {
                    MockStatus.NOT_ALLOWED -> {
                        Text(stringResource(R.string.mock_not_allowed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        TextButton(onDeveloperOptions, Modifier.testTag("set_mock_dev")) { Text(stringResource(R.string.mock_open_developer)) }
                    }
                    MockStatus.INTERNAL_SOURCE -> Text(stringResource(R.string.mock_internal), Modifier.testTag("set_mock_internal"), style = MaterialTheme.typography.bodySmall)
                    MockStatus.ACTIVE -> Text(stringResource(R.string.mock_active), style = MaterialTheme.typography.bodySmall)
                    else -> {}
                }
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
    if (picking) CrsPickerDialog(prefs.epsg, { picking = false; onChange(prefs.copy(epsg = it)) }) { picking = false }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T : Enum<T>> Choice(title: Int, tag: String, selected: T, options: List<Pair<T, Int>>, onSelect: (T) -> Unit) {
    Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(value == selected, { onSelect(value) }, { Text(stringResource(label)) }, Modifier.testTag("${tag}_${value.name}"))
        }
    }
}

@Composable
private fun SwitchRow(title: Int, hint: Int, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange).testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
        }
        Switch(on, null)
    }
}

/** The field camera (R2): the stamp and what it shows, the gallery copy, and the fallback to the phone's camera app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraSettings(prefs: AppPrefs, onChange: (AppPrefs) -> Unit) {
    SwitchRow(R.string.set_stamp, R.string.set_stamp_hint, prefs.stamp, "set_stamp") { onChange(prefs.copy(stamp = it)) }
    if (prefs.stamp) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StampField.entries.forEach { f ->
                val on = f in prefs.stampFields
                FilterChip(
                    on, { onChange(prefs.copy(stampFields = if (on) prefs.stampFields - f else prefs.stampFields + f)) },
                    { Text(stringResource(f.label)) }, Modifier.testTag("stamp_${f.name}"),
                )
            }
        }
        OutlinedTextField(
            prefs.stampNote, { onChange(prefs.copy(stampNote = it.replace('\n', ' ').take(STAMP_NOTE_MAX))) },
            Modifier.fillMaxWidth().testTag("set_stamp_note"), label = { Text(stringResource(R.string.set_stamp_note)) }, singleLine = true,
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        SwitchRow(R.string.set_gallery, R.string.set_gallery_hint, prefs.galleryCopy, "set_gallery") { onChange(prefs.copy(galleryCopy = it)) }
    }
    SwitchRow(R.string.set_system_camera, R.string.set_system_camera_hint, prefs.systemCamera, "set_system_camera") { onChange(prefs.copy(systemCamera = it)) }
}

private const val STAMP_NOTE_MAX = 80

private val StampField.label: Int
    get() = when (this) {
        StampField.HEIGHT -> R.string.stamp_f_height
        StampField.ACCURACY -> R.string.stamp_f_accuracy
        StampField.TIME -> R.string.stamp_f_time
        StampField.HEADING -> R.string.stamp_f_heading
        StampField.PROJECT -> R.string.stamp_f_project
    }
