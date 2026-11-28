package app.map123.feature.collect

import app.map123.core.geo.Geodesy
import app.map123.core.model.FixQuality
import app.map123.core.model.LatLon
import app.map123.gnss.nmea.PositionState

/**
 * Decides which epochs become vertices while streaming a line/polygon (C-03) or recording a track (C-08): the first
 * good epoch, then each one at least [minDistanceM] metres or [minIntervalMs] ms after the last accepted one
 * (whichever is set and reached first). Epochs without a position or below [minFix] are skipped. Not thread-safe.
 */
class StreamingFilter(
    val minDistanceM: Double? = null,
    val minIntervalMs: Long? = null,
    val minFix: FixQuality = FixQuality.NONE,
) {
    init {
        require(minDistanceM != null || minIntervalMs != null) { "set a distance or a time interval" }
        require(minDistanceM == null || minDistanceM >= 0) { "distance must be >= 0" }
        require(minIntervalMs == null || minIntervalMs >= 0) { "interval must be >= 0" }
    }

    private var last: LatLon? = null
    private var lastTime = 0L
    private var lastEpoch = 0L

    fun offer(state: PositionState, timeMs: Long): Boolean {
        if (!state.hasPosition || !state.fix.isAtLeast(minFix)) return false
        if (state.epoch != 0L && state.epoch == lastEpoch) return false
        val here = LatLon(state.lat!!, state.lon!!)
        val prev = last
        val accept = prev == null ||
            (minDistanceM != null && Geodesy.distance(prev, here) >= minDistanceM) ||
            (minIntervalMs != null && timeMs - lastTime >= minIntervalMs)
        if (accept) {
            last = here
            lastTime = timeMs
            lastEpoch = state.epoch
        }
        return accept
    }

    /** Continues after an existing vertex (e.g. a resumed track) instead of accepting the next epoch outright. */
    fun seed(lastPoint: LatLon, timeMs: Long) {
        last = lastPoint
        lastTime = timeMs
    }

    fun reset() {
        last = null
        lastTime = 0L
        lastEpoch = 0L
    }
}
