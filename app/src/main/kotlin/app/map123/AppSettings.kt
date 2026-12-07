package app.map123

import android.content.SharedPreferences
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit
import app.map123.core.designsystem.ThemeMode
import app.map123.core.designsystem.WheelSide
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App-wide preferences (S15). */
data class AppPrefs(
    val wheelSide: WheelSide = WheelSide.RIGHT,
    val units: Units = Units.METRIC,
    val crashReports: Boolean = false,
    val coords: CoordFormat = CoordFormat.DECIMAL,
    /** For [CoordFormat.CRS], and the first choice when exporting. */
    val epsg: Int = 4326,
    val geoid: GeoidChoice = GeoidChoice.RECEIVER,
    /** The local geoid file, empty when there is none. */
    val geoidName: String = "",
    val stakeAlert: StakeAlert = StakeAlert.M_1,
    val theme: ThemeMode = ThemeMode.LIGHT,
    /** Coordinate grid on the map (M-08). */
    val grid: Boolean = false,
    /** The external receiver's position given to other apps as the phone's GPS (G-07). */
    val mockLocation: Boolean = false,
    /** Coordinates, time, project and the 123Map mark burnt into field photos (R2). */
    val stamp: Boolean = true,
    /** What the stamp shows besides the coordinates. */
    val stampFields: Set<StampField> = StampField.entries.toSet(),
    /** Extra line on the stamp, such as the company or the surveyor. */
    val stampNote: String = "",
    /** A copy of every field photo in the phone's gallery, Pictures/123Map (Android 10 and later). */
    val galleryCopy: Boolean = true,
    /** The phone's own camera app instead of the 123Map camera; the stamp is added afterwards. */
    val systemCamera: Boolean = false,
    /** Map-scale rulers under the header and on the wheel's side. */
    val rulers: Boolean = true,
    /** Guide lines dragged out of the rulers (only with [rulers]). */
    val guides: Boolean = true,
    /** Look once a day for a newer release on GitHub. */
    val updateCheck: Boolean = true,
)

/** The preferences in force, for anything that prints lengths or coordinates. */
internal val LocalPrefs = staticCompositionLocalOf { AppPrefs() }

class AppSettings(private val store: SharedPreferences) {
    private val _prefs = MutableStateFlow(
        AppPrefs(
            wheelSide = read(KEY_SIDE, WheelSide.RIGHT), units = read(KEY_UNITS, Units.METRIC),
            crashReports = store.getBoolean(KEY_CRASH, false),
            coords = read(KEY_COORDS, CoordFormat.DECIMAL), epsg = store.getInt(KEY_EPSG, 4326),
            geoid = read(KEY_GEOID, GeoidChoice.RECEIVER), geoidName = store.getString(KEY_GEOID_NAME, null).orEmpty(),
            stakeAlert = read(KEY_STAKE, StakeAlert.M_1),
            theme = read(KEY_THEME, ThemeMode.LIGHT),
            grid = store.getBoolean(KEY_GRID, false), mockLocation = store.getBoolean(KEY_MOCK, false),
            stamp = store.getBoolean(KEY_STAMP, true),
            stampFields = store.getStringSet(KEY_STAMP_FIELDS, null)?.let { s -> StampField.entries.filter { it.name in s }.toSet() }
                ?: StampField.entries.toSet(),
            stampNote = store.getString(KEY_STAMP_NOTE, null).orEmpty(),
            galleryCopy = store.getBoolean(KEY_GALLERY, true), systemCamera = store.getBoolean(KEY_SYSTEM_CAMERA, false),
            rulers = store.getBoolean(KEY_RULERS, true), guides = store.getBoolean(KEY_GUIDES, true),
            updateCheck = store.getBoolean(KEY_UPDATE, true),
        ),
    )
    val prefs: StateFlow<AppPrefs> = _prefs

    fun save(prefs: AppPrefs) {
        store.edit {
            putString(KEY_SIDE, prefs.wheelSide.name)
            putString(KEY_UNITS, prefs.units.name)
            putBoolean(KEY_CRASH, prefs.crashReports)
            putString(KEY_COORDS, prefs.coords.name)
            putInt(KEY_EPSG, prefs.epsg)
            putString(KEY_GEOID, prefs.geoid.name)
            putString(KEY_GEOID_NAME, prefs.geoidName)
            putString(KEY_STAKE, prefs.stakeAlert.name)
            putString(KEY_THEME, prefs.theme.name)
            putBoolean(KEY_GRID, prefs.grid)
            putBoolean(KEY_MOCK, prefs.mockLocation)
            putBoolean(KEY_STAMP, prefs.stamp)
            putStringSet(KEY_STAMP_FIELDS, prefs.stampFields.map { it.name }.toSet())
            putString(KEY_STAMP_NOTE, prefs.stampNote)
            putBoolean(KEY_GALLERY, prefs.galleryCopy)
            putBoolean(KEY_SYSTEM_CAMERA, prefs.systemCamera)
            putBoolean(KEY_RULERS, prefs.rulers)
            putBoolean(KEY_GUIDES, prefs.guides)
            putBoolean(KEY_UPDATE, prefs.updateCheck)
        }
        _prefs.value = prefs
    }

    private inline fun <reified T : Enum<T>> read(key: String, default: T): T = enumValues<T>().firstOrNull { it.name == store.getString(key, null) } ?: default

    private companion object {
        const val KEY_SIDE = "wheel_side"
        const val KEY_UNITS = "units"
        const val KEY_CRASH = "crash_reports"
        const val KEY_COORDS = "coords"
        const val KEY_EPSG = "epsg"
        const val KEY_GEOID = "geoid"
        const val KEY_GEOID_NAME = "geoid_name"
        const val KEY_STAKE = "stake_alert"
        const val KEY_THEME = "theme"
        const val KEY_GRID = "grid"
        const val KEY_MOCK = "mock_location"
        const val KEY_STAMP = "stamp"
        const val KEY_STAMP_FIELDS = "stamp_fields"
        const val KEY_STAMP_NOTE = "stamp_note"
        const val KEY_RULERS = "rulers"
        const val KEY_GUIDES = "guides"
        const val KEY_UPDATE = "update_check"
        const val KEY_GALLERY = "gallery_copy"
        const val KEY_SYSTEM_CAMERA = "system_camera"
    }
}
