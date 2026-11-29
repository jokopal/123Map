package app.map123.feature.collect

import app.map123.core.geo.Geodesy
import app.map123.core.model.LatLon
import app.map123.core.model.Track
import app.map123.core.model.Vertex
import app.map123.core.storage.ProjectDb
import app.map123.gnss.nmea.PositionState

/**
 * Track recording logic (C-08): epochs pass through [filter] and accepted ones are appended to the track, each in
 * its own transaction. Used by [TrackRecordingService]; also usable directly. Not thread-safe.
 */
class TrackRecorder(
    private val db: ProjectDb,
    private val filter: StreamingFilter,
    private val ctx: GnssContext,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    var track: Track? = null
        private set
    var vertexCount: Int = 0
        private set
    /** Recorded length in metres. */
    var lengthM: Double = 0.0
        private set
    var last: LatLon? = null
        private set

    fun start(name: String, color: Int): Track {
        check(track == null) { "already recording" }
        filter.reset()
        vertexCount = 0
        lengthM = 0.0
        last = null
        return db.startTrack(name, color).also { track = it }
    }

    /** Continues an existing track, e.g. after the service was restarted. */
    fun resume(trackUuid: String): Track {
        check(track == null) { "already recording" }
        val t = requireNotNull(db.tracks().firstOrNull { it.meta.uuid == trackUuid }) { "unknown track $trackUuid" }
        val points = t.vertices.map { it.toLatLon() }
        vertexCount = points.size
        lengthM = Geodesy.length(points)
        last = points.lastOrNull()
        filter.reset()
        t.vertices.lastOrNull()?.let { filter.seed(it.toLatLon(), it.time) }
        return t.copy(vertices = emptyList()).also { track = it }
    }

    /** Offers one epoch; returns the stored vertex when the filter accepted it. */
    fun offer(state: PositionState): Vertex? {
        val t = track ?: return null
        val now = clock()
        if (!filter.offer(state, now)) return null
        val stored = db.appendTrackVertex(t.meta.uuid, Vertices.fromGnss(state, ctx, now))
        val here = stored.toLatLon()
        last?.let { lengthM += Geodesy.distance(it, here) }
        last = here
        vertexCount++
        return stored
    }

    fun stop() {
        track = null
    }
}
