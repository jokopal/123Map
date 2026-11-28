package app.map123.core.model

data class Vertex(
    val meta: SyncMeta,
    val featureUuid: String,
    val seq: Int,
    val lat: Double,
    val lon: Double,
    val ellipsoidHeight: Double?,
    val geoidSeparation: Double?,
    val orthoHeight: Double?,
    val heightSource: HeightSource,
    val speed: Double?,
    val bearing: Double?,
    /** Epoch milliseconds UTC; for GNSS vertices the GNSS fix time when available, else wall clock. */
    val time: Long,
    /** Epoch milliseconds UTC (wall clock). */
    val startTime: Long?,
    val accuracyH: Double?,
    val accuracyV: Double?,
    val fixQuality: FixQuality,
    val antennaHeight: Double,
    val satellites: Int?,
    val hdop: Double?,
    val pdop: Double?,
    val source: CoordinateSource,
    val frame: String = "WGS84",
    val epoch: Double? = null,
    val rawPosition: String? = null,
    /** Number of epochs averaged into this vertex (C-02); null for a single-epoch or manual vertex. */
    val averagedEpochs: Int? = null,
) {
    fun toLatLon(): LatLon = LatLon(lat, lon)
}
