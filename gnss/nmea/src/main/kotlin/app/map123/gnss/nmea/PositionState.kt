package app.map123.gnss.nmea

import app.map123.core.model.FixQuality

/** Latest receiver solution, shared by every GNSS source. Heights in metres, WGS84. */
data class PositionState(
    val fix: FixQuality = FixQuality.NONE,
    val lat: Double? = null,
    val lon: Double? = null,
    val ellipsoidHeight: Double? = null,
    val altitudeMsl: Double? = null,
    val geoidSeparation: Double? = null,
    val accuracyH: Double? = null,
    val accuracyV: Double? = null,
    val satellitesUsed: Int? = null,
    val satellitesInView: Int? = null,
    val hdop: Double? = null,
    val pdop: Double? = null,
    val vdop: Double? = null,
    val speedMps: Double? = null,
    val courseDeg: Double? = null,
    val correctionAgeS: Double? = null,
    val satellites: List<SatelliteInfo> = emptyList(),
) {
    val hasPosition: Boolean get() = fix != FixQuality.NONE && lat != null && lon != null
}
