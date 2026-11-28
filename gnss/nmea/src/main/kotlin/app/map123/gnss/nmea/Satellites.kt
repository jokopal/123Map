package app.map123.gnss.nmea

enum class Constellation {
    GPS, GLONASS, GALILEO, BEIDOU, QZSS, NAVIC, SBAS, UNKNOWN;

    companion object {
        fun fromTalker(talker: String): Constellation = when (talker) {
            "GP" -> GPS
            "GL" -> GLONASS
            "GA" -> GALILEO
            "GB", "BD" -> BEIDOU
            "GQ", "QZ" -> QZSS
            "GI" -> NAVIC
            else -> UNKNOWN
        }

        /** NMEA 4.10 GSA/GSV system ID. */
        fun fromSystemId(id: Int?): Constellation? = when (id) {
            1 -> GPS
            2 -> GLONASS
            3 -> GALILEO
            4 -> BEIDOU
            5 -> QZSS
            6 -> NAVIC
            else -> null
        }
    }
}

/** One satellite as seen by the receiver: for the skyplot and signal bars. */
data class SatelliteInfo(
    val constellation: Constellation,
    val id: Int,
    val elevationDeg: Int?,
    val azimuthDeg: Int?,
    val snrDbHz: Int?,
    val usedInFix: Boolean,
)
