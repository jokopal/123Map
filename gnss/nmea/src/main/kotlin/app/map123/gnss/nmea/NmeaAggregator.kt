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
    private val satEpoch = LinkedHashMap<Pair<Constellation, Int>, SatelliteInfo>()
    private val usedEpoch = HashSet<Pair<Constellation?, Int>>()

    fun feed(line: String): PositionState {
        when (val s = NmeaParser.parse(line)) {
            is Gga -> onGga(s)
            is Rmc -> state = state.copy(
                speedMps = if (s.valid) s.speedKnots?.times(KNOTS_TO_MPS) else null,
                courseDeg = if (s.valid) s.courseDeg else null,
            )
            is Gsa -> {
                state = state.copy(pdop = s.pdop, hdop = s.hdop ?: state.hdop, vdop = s.vdop)
                // GNGSA without a system ID cannot say which constellation: match by satellite ID only.
                val c = Constellation.fromSystemId(s.systemId) ?: Constellation.fromTalker(s.talker).takeIf { it != Constellation.UNKNOWN }
                s.usedIds.forEach { usedEpoch += c to it }
            }
            is Gsv -> {
                s.satellitesInView?.let { gsvEpoch[s.talker] = max(gsvEpoch[s.talker] ?: 0, it) }
                val c = Constellation.fromTalker(s.talker)
                s.satellites.forEach { g ->
                    val key = c to g.id
                    val old = satEpoch[key]
                    // Several signals (L1/L5) per satellite: keep the strongest.
                    if (old == null || (g.snrDbHz ?: -1) > (old.snrDbHz ?: -1)) {
                        satEpoch[key] = SatelliteInfo(c, g.id, g.elevationDeg ?: old?.elevationDeg, g.azimuthDeg ?: old?.azimuthDeg, g.snrDbHz, false)
                    }
                }
            }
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
        val satellites = if (satEpoch.isEmpty()) {
            state.satellites
        } else {
            satEpoch.values.map { it.copy(usedInFix = (it.constellation to it.id) in usedEpoch || (null to it.id) in usedEpoch) }
        }
        satEpoch.clear()
        usedEpoch.clear()
        state = state.copy(
            fix = if (has) fix else FixQuality.NONE,
            lat = if (has) s.lat else null,
            lon = if (has) s.lon else null,
            altitudeMsl = if (has) s.altitudeMsl else null,
            geoidSeparation = if (has) s.geoidSeparation else null,
            ellipsoidHeight = if (has && s.altitudeMsl != null && s.geoidSeparation != null) s.altitudeMsl + s.geoidSeparation else null,
            satellitesUsed = s.satellitesUsed,
            satellitesInView = inView,
            satellites = satellites,
            hdop = s.hdop ?: state.hdop,
            correctionAgeS = s.correctionAgeS,
            accuracyH = if (has) state.accuracyH else null,
            accuracyV = if (has) state.accuracyV else null,
            epoch = state.epoch + 1,
        )
    }
}
