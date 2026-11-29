package app.map123

import android.content.SharedPreferences
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit
import app.map123.core.designsystem.WheelSide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App-wide preferences (S15). */
data class AppPrefs(val wheelSide: WheelSide = WheelSide.RIGHT, val units: Units = Units.METRIC, val crashReports: Boolean = false)

/** The preferences in force, for anything that prints lengths or coordinates. */
internal val LocalPrefs = staticCompositionLocalOf { AppPrefs() }

class AppSettings(private val store: SharedPreferences) {
    private val _prefs = MutableStateFlow(
        AppPrefs(
            wheelSide = read(KEY_SIDE, WheelSide.RIGHT), units = read(KEY_UNITS, Units.METRIC),
            crashReports = store.getBoolean(KEY_CRASH, false),
        ),
    )
    val prefs: StateFlow<AppPrefs> = _prefs

    fun save(prefs: AppPrefs) {
        store.edit {
            putString(KEY_SIDE, prefs.wheelSide.name)
            putString(KEY_UNITS, prefs.units.name)
            putBoolean(KEY_CRASH, prefs.crashReports)
        }
        _prefs.value = prefs
    }

    private inline fun <reified T : Enum<T>> read(key: String, default: T): T = enumValues<T>().firstOrNull { it.name == store.getString(key, null) } ?: default

    private companion object {
        const val KEY_SIDE = "wheel_side"
        const val KEY_UNITS = "units"
        const val KEY_CRASH = "crash_reports"
    }
}
