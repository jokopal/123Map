package app.map123

import android.content.SharedPreferences
import androidx.core.content.edit

/** Antenna height per receiver (G-09): each receiver usually stays on its own pole. */
class ReceiverProfiles(private val store: SharedPreferences) {
    /** Null for a receiver not used before: the height in force then stays. */
    fun antennaHeight(receiver: String): Double? = store.getString(KEY + receiver, null)?.toDoubleOrNull()

    fun saveAntennaHeight(receiver: String, metres: Double) = store.edit { putString(KEY + receiver, metres.toString()) }

    private companion object {
        const val KEY = "antenna:"
    }
}
