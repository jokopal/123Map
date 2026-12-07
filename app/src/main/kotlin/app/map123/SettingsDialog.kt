package app.map123

import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.map123.core.designsystem.ThemeMode
import app.map123.core.designsystem.WheelSide
import app.map123.core.geo.Crs

/**
 * App settings (S15) on one full screen: sections of hairline cards, one row per setting. A choice shows its value
 * and opens its options in place; two-way choices are segmented buttons.
 */
@Composable
fun SettingsDialog(prefs: AppPrefs, onChange: (AppPrefs) -> Unit, onLicenses: () -> Unit = {}, onPickGeoid: () -> Unit = {}, geoidFailed: Boolean = false,
    mockStatus: MockStatus = MockStatus.OFF, onDeveloperOptions: () -> Unit = {},
    language: AppLanguage = AppLanguage.ENGLISH, onLanguage: (AppLanguage) -> Unit = {}, onCheckUpdate: () -> Unit = {}, onClose: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val toggle: (String) -> Unit = { tag -> open = if (open == tag) null else tag }
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize()) {
                ScreenTopBar(stringResource(R.string.settings_title), onClose, "set_close")
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
                ) {
                    Section(R.string.sec_display) {
                        ChoiceRow(R.string.set_language, "set_language", language, open == "set_language", toggle, AppLanguage.entries.map { it to it.label }) {
                            if (it != language) onLanguage(it)
                        }
                        Divider()
                        ChoiceRow(
                            R.string.set_theme, "set_theme", prefs.theme, open == "set_theme", toggle,
                            listOf(ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark, ThemeMode.CONTRAST to R.string.theme_contrast, ThemeMode.SYSTEM to R.string.theme_system),
                        ) { onChange(prefs.copy(theme = it)) }
                        Divider()
                        SegmentedRow(R.string.set_wheel_side, "set_side", prefs.wheelSide, listOf(WheelSide.LEFT to R.string.side_left, WheelSide.RIGHT to R.string.side_right)) {
                            onChange(prefs.copy(wheelSide = it))
                        }
                        Divider()
                        SwitchRow(R.string.set_grid, R.string.set_grid_hint, prefs.grid, "set_grid") { onChange(prefs.copy(grid = it)) }
                        Divider()
                        SwitchRow(R.string.set_rulers, R.string.set_rulers_hint, prefs.rulers, "set_rulers") { onChange(prefs.copy(rulers = it)) }
                        Divider()
                        SwitchRow(R.string.set_guides, R.string.set_guides_hint, prefs.guides && prefs.rulers, "set_guides", enabled = prefs.rulers) {
                            onChange(prefs.copy(guides = it))
                        }
                    }
                    Section(R.string.sec_coords) {
                        ChoiceRow(
                            R.string.set_coords, "set_coords", prefs.coords, open == "set_coords", toggle,
                            listOf(CoordFormat.DECIMAL to R.string.coords_decimal, CoordFormat.DMS to R.string.coords_dms, CoordFormat.UTM to R.string.coords_utm, CoordFormat.CRS to R.string.coords_crs),
                        ) { onChange(prefs.copy(coords = it)); if (it == CoordFormat.CRS) picking = true }
                        if (prefs.coords == CoordFormat.CRS) {
                            NavRow(R.string.set_crs, crsLabel(prefs.epsg), "set_crs") { picking = true }
                            if (Crs.byEpsg(prefs.epsg)?.datumAssumed == true) Hint(stringResource(R.string.export_datum_note))
                        }
                        Divider()
                        SegmentedRow(R.string.set_units, "set_units", prefs.units, listOf(Units.METRIC to R.string.units_metric, Units.IMPERIAL to R.string.units_imperial)) {
                            onChange(prefs.copy(units = it))
                        }
                        Divider()
                        ChoiceRow(
                            R.string.set_geoid, "set_geoid", prefs.geoid, open == "set_geoid", toggle,
                            listOf(GeoidChoice.RECEIVER to R.string.geoid_receiver, GeoidChoice.EGM96 to R.string.geoid_egm96, GeoidChoice.FILE to R.string.geoid_file),
                        ) { if (it == GeoidChoice.FILE && prefs.geoidName.isEmpty()) onPickGeoid() else onChange(prefs.copy(geoid = it)) }
                        if (prefs.geoid == GeoidChoice.FILE) NavRow(R.string.geoid_file, prefs.geoidName, "set_geoid_pick", onPickGeoid)
                        if (geoidFailed && prefs.geoid != GeoidChoice.RECEIVER) {
                            Hint(stringResource(R.string.geoid_failed), Modifier.testTag("set_geoid_failed"), error = true)
                        }
                    }
                    Section(R.string.sec_survey) {
                        ChoiceRow(R.string.set_stake, "set_stake", prefs.stakeAlert, open == "set_stake", toggle, StakeAlert.entries.map { it to it.label }) {
                            onChange(prefs.copy(stakeAlert = it))
                        }
                        Divider()
                        SwitchRow(R.string.set_mock, R.string.set_mock_hint, prefs.mockLocation, "set_mock") { onChange(prefs.copy(mockLocation = it)) }
                        when (mockStatus.takeIf { prefs.mockLocation }) {
                            MockStatus.NOT_ALLOWED -> {
                                Hint(stringResource(R.string.mock_not_allowed), error = true)
                                TextButton(onDeveloperOptions, Modifier.testTag("set_mock_dev")) { Text(stringResource(R.string.mock_open_developer)) }
                            }
                            MockStatus.INTERNAL_SOURCE -> Hint(stringResource(R.string.mock_internal), Modifier.testTag("set_mock_internal"))
                            MockStatus.ACTIVE -> Hint(stringResource(R.string.mock_active))
                            else -> {}
                        }
                    }
                    Section(R.string.sec_camera) { CameraSettings(prefs, onChange) }
                    Section(R.string.sec_other) {
                        SwitchRow(R.string.set_crash, R.string.set_crash_hint, prefs.crashReports, "set_crash") { onChange(prefs.copy(crashReports = it)) }
                        Divider()
                        SwitchRow(R.string.set_update, R.string.set_update_hint, prefs.updateCheck, "set_update") { onChange(prefs.copy(updateCheck = it)) }
                        NavRow(R.string.set_update_now, stringResource(R.string.about_version, BuildConfig.VERSION_NAME), "set_update_now", onCheckUpdate)
                        Divider()
                        NavRow(R.string.set_licenses, null, "set_licenses", onLicenses)
                    }
                }
            }
        }
        if (picking) CrsPickerDialog(prefs.epsg, { picking = false; onChange(prefs.copy(epsg = it)) }) { picking = false }
    }
}

/** A titled group of settings on one hairline card. */
@Composable
private fun Section(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Text(
        stringResource(title), Modifier.padding(start = 4.dp, top = 20.dp, bottom = 6.dp),
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    )
    OutlinedCard(Modifier.fillMaxWidth()) { Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), content = content) }
}

@Composable
private fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    Text(
        text, modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Title with the chosen value under it; tapping opens the options as radio rows tagged `<tag>_<VALUE>`. */
@Composable
private fun <T : Enum<T>> ChoiceRow(
    @StringRes title: Int, tag: String, selected: T, expanded: Boolean, onToggle: (String) -> Unit, options: List<Pair<T, Int>>, onSelect: (T) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onToggle(tag) }.testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            options.firstOrNull { it.first == selected }?.let {
                Text(stringResource(it.second), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
    }
    if (expanded) {
        Column(Modifier.padding(bottom = 8.dp)) {
            options.forEach { (value, label) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(value == selected, role = Role.RadioButton) { onSelect(value); onToggle(tag) }
                        .testTag("${tag}_${value.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(value == selected, null)
                    Text(stringResource(label), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** A two-way choice as segmented buttons beside its title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T : Enum<T>> SegmentedRow(@StringRes title: Int, tag: String, selected: T, options: List<Pair<T, Int>>, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), Modifier.weight(1f).padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow {
            options.forEachIndexed { i, (value, label) ->
                SegmentedButton(
                    value == selected, { onSelect(value) }, SegmentedButtonDefaults.itemShape(i, options.size),
                    Modifier.testTag("${tag}_${value.name}"),
                ) { Text(stringResource(label)) }
            }
        }
    }
}

@Composable
private fun SwitchRow(@StringRes title: Int, @StringRes hint: Int, on: Boolean, tag: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, enabled, Role.Switch, onChange).padding(vertical = 10.dp).testTag(tag)
            .alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null, enabled = enabled)
    }
}

/** Opens something else: another screen, a picker. */
@Composable
private fun NavRow(@StringRes title: Int, value: String?, tag: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            value?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary) }
        }
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
    }
}

/** The field camera (R2): the stamp and what it shows, the gallery copy, and the fallback to the phone's camera app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CameraSettings(prefs: AppPrefs, onChange: (AppPrefs) -> Unit) {
    SwitchRow(R.string.set_stamp, R.string.set_stamp_hint, prefs.stamp, "set_stamp") { onChange(prefs.copy(stamp = it)) }
    if (prefs.stamp) {
        Text(stringResource(R.string.set_stamp_fields), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Modifier.fillMaxWidth().padding(bottom = 12.dp).testTag("set_stamp_note"), label = { Text(stringResource(R.string.set_stamp_note)) }, singleLine = true,
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        Divider()
        SwitchRow(R.string.set_gallery, R.string.set_gallery_hint, prefs.galleryCopy, "set_gallery") { onChange(prefs.copy(galleryCopy = it)) }
    }
    Divider()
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
