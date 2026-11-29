package app.map123

import android.content.SharedPreferences
import androidx.core.content.edit
import app.map123.core.designsystem.WheelSide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App-wide preferences (S15). */
data class AppPrefs(val wheelSide: WheelSide = WheelSide.RIGHT)

class AppSettings(private val store: SharedPreferences) {
    private val _prefs = MutableStateFlow(
        AppPrefs(wheelSide = WheelSide.entries.firstOrNull { it.name == store.getString(KEY_SIDE, null) } ?: WheelSide.RIGHT),
    )
    val prefs: StateFlow<AppPrefs> = _prefs

    fun save(prefs: AppPrefs) {
        store.edit { putString(KEY_SIDE, prefs.wheelSide.name) }
        _prefs.value = prefs
    }

    private companion object {
        const val KEY_SIDE = "wheel_side"
    }
}
