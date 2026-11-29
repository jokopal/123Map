package app.map123.feature.collect

import android.content.SharedPreferences
import app.map123.core.model.FixQuality

/** How the user records: applies to every point, vertex and track until changed. */
data class CollectSettings(
    /** Pole height, subtracted from GNSS heights. */
    val antennaHeight: Double = 0.0,
    val minFix: FixQuality = FixQuality.SINGLE,
    val averageEpochs: Int = 30,
    /** Streaming and track rule: a vertex every so many metres and/or ms, whichever comes first. */
    val streamDistanceM: Double? = 5.0,
    val streamIntervalMs: Long? = null,
) {
    init {
        require(averageEpochs in 1..MAX_EPOCHS) { "averageEpochs" }
        require(streamDistanceM != null || streamIntervalMs != null) { "set a distance or a time interval" }
    }

    fun gnssContext() = GnssContext(antennaHeight = antennaHeight)

    fun save(prefs: SharedPreferences) {
        prefs.edit()
            .putString("antenna_height", antennaHeight.toString())
            .putString("min_fix", minFix.name)
            .putInt("average_epochs", averageEpochs)
            .putString("stream_distance", streamDistanceM?.toString())
            .putLong("stream_interval", streamIntervalMs ?: -1L)
            .apply()
    }

    companion object {
        const val MAX_EPOCHS = 3600

        fun load(prefs: SharedPreferences): CollectSettings = runCatching {
            if (!prefs.contains("average_epochs")) return CollectSettings()
            CollectSettings(
                antennaHeight = prefs.getString("antenna_height", null)?.toDoubleOrNull() ?: 0.0,
                minFix = FixQuality.valueOf(prefs.getString("min_fix", FixQuality.SINGLE.name)!!),
                averageEpochs = prefs.getInt("average_epochs", 30),
                streamDistanceM = prefs.getString("stream_distance", null)?.toDoubleOrNull(),
                streamIntervalMs = prefs.getLong("stream_interval", -1L).takeIf { it >= 0 },
            )
        }.getOrDefault(CollectSettings())
    }
}
