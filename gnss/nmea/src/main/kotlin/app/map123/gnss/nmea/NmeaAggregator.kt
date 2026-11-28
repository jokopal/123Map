package app.map123.gnss.nmea

import app.map123.core.model.FixQuality
import kotlin.math.hypot
import kotlin.math.max

private const val KNOTS_TO_MPS = 0.514444

/** Folds an NMEA stream into one [PositionState]. Not thread-safe: feed from a single coroutine. */
class NmeaAggregator {
    var state: PositionState = PositionState()
        private set

    // Satellites in view per talker for the epoch in progress; max per talker covers NMEA 4.10 multi-signal GSV.
    private val gsvEpoch = HashMap<String, Int>()

    fun feed(line: String): PositionState {
        when (val s = NmeaParser.parse(line)) {
            is Gga -> onGga(s)
            is Rmc -> state = state.copy(
                speedMps = if (s.valid) s.speedKnots?.times(KNOTS_TO_MPS) else null,
                courseDeg = if (s.valid) s.courseDeg else null,
            )
            is Gsa -> state = state.copy(pdop = s.pdop, hdop = s.hdop ?: state.hdop, vdop = s.vdop)
            is Gsv -> s.satellitesInView?.let { gsvEpoch[s.talker] = max(gsvEpoch[s.talker] ?: 0, it) }
            is Gst -> state = state.copy(
                accuracyH = if (s.latSigma != null && s.lonSigma != null) hypot(s.latSigma, s.lonSigma) else null,
                accuracyV = s.altSigma,
            )
            null -> Unit
        }
        return state
    }

    private fun onGga(s: Gga) {
        val fix = FixQuality.fromGga(s.quality)
        val has = fix != FixQuality.NONE && s.lat != null && s.lon != null
        val inView = if (gsvEpoch.isEmpty()) state.satellitesInView else gsvEpoch.values.sum().also { gsvEpoch.clear() }
        state = state.copy(
            fix = if (has) fix else FixQuality.NONE,
            lat = if (has) s.lat else null,
            lon = if (has) s.lon else null,
            altitudeMsl = if (has) s.altitudeMsl else null,
            geoidSeparation = if (has) s.geoidSeparation else null,
            ellipsoidHeight = if (has && s.altitudeMsl != null && s.geoidSeparation != null) s.altitudeMsl + s.geoidSeparation else null,
            satellitesUsed = s.satellitesUsed,
            satellitesInView = inView,
            hdop = s.hdop ?: state.hdop,
            correctionAgeS = s.correctionAgeS,
            accuracyH = if (has) state.accuracyH else null,
            accuracyV = if (has) state.accuracyV else null,
        )
    }
}
