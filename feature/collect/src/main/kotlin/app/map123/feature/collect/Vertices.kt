package app.map123.feature.collect

import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import app.map123.gnss.nmea.PositionState

/**
 * Survey settings that apply to every GNSS vertex: pole/antenna height (G-06) and the reference frame/epoch of the
 * correction source (K-05). Coordinates are stored as the receiver sends them; [frame] only tags them.
 */
data class GnssContext(
    val antennaHeight: Double = 0.0,
    val frame: String = "WGS84",
    val epoch: Double? = null,
)

/** Builds unsaved [Vertex] values; storage assigns uuid, owner and seq when the vertex is written. */
object Vertices {
    private val UNSAVED = SyncMeta("", 0, 0, "")

    /**
     * GNSS vertex from the current receiver solution (C-01, C-07). Heights are reduced to the ground mark by the
     * antenna height; [time] is the epoch time in epoch ms (wall clock when the receiver gives no date).
     */
    fun fromGnss(p: PositionState, ctx: GnssContext, time: Long): Vertex {
        require(p.hasPosition) { "no GNSS position" }
        val ortho = p.altitudeMsl?.minus(ctx.antennaHeight)
        return Vertex(
            meta = UNSAVED,
            featureUuid = "",
            seq = -1,
            lat = p.lat!!,
            lon = p.lon!!,
            ellipsoidHeight = p.ellipsoidHeight?.minus(ctx.antennaHeight),
            geoidSeparation = p.geoidSeparation,
            orthoHeight = ortho,
            heightSource = if (ortho == null) HeightSource.NONE else if (p.geoidName != null) HeightSource.APP_GEOID else HeightSource.RECEIVER,
            speed = p.speedMps,
            bearing = p.courseDeg,
            time = time,
            startTime = null,
            accuracyH = p.accuracyH,
            accuracyV = p.accuracyV,
            fixQuality = p.fix,
            antennaHeight = ctx.antennaHeight,
            satellites = p.satellitesUsed,
            hdop = p.hdop,
            pdop = p.pdop,
            source = CoordinateSource.GNSS,
            frame = ctx.frame,
            epoch = ctx.epoch,
        )
    }

    /** Vertex placed by tapping the map (C-04): marked manual, with no GNSS metadata and no height. */
    fun manual(lat: Double, lon: Double, time: Long): Vertex = Vertex(
        meta = UNSAVED,
        featureUuid = "",
        seq = -1,
        lat = lat,
        lon = lon,
        ellipsoidHeight = null,
        geoidSeparation = null,
        orthoHeight = null,
        heightSource = HeightSource.NONE,
        speed = null,
        bearing = null,
        time = time,
        startTime = null,
        accuracyH = null,
        accuracyV = null,
        fixQuality = FixQuality.MANUAL,
        antennaHeight = 0.0,
        satellites = null,
        hdop = null,
        pdop = null,
        source = CoordinateSource.MANUAL,
    )
}
