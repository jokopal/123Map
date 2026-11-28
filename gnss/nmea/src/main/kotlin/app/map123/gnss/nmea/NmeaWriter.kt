package app.map123.gnss.nmea

import app.map123.core.model.FixQuality
import java.util.Locale
import kotlin.math.abs

object NmeaWriter {
    /** GGA for NTRIP casters (VRS needs the rover position). Null until there is a position. */
    fun gga(state: PositionState, utcMillis: Long = System.currentTimeMillis()): String? {
        val lat = state.lat ?: return null
        val lon = state.lon ?: return null
        if (!state.hasPosition) return null
        val sec = Math.floorMod(utcMillis / 1000, 86_400L)
        val time = "%02d%02d%02d.00".format(Locale.ROOT, sec / 3600, sec / 60 % 60, sec % 60)
        val alt = state.altitudeMsl ?: state.ellipsoidHeight ?: 0.0
        val sep = state.geoidSeparation?.let { "%.3f".format(Locale.ROOT, it) } ?: ""
        val body = "GPGGA,$time,${dm(abs(lat), 2)},${if (lat < 0) "S" else "N"},${dm(abs(lon), 3)},${if (lon < 0) "W" else "E"}," +
            "${quality(state.fix)},%02d,%.1f,%.3f,M,$sep,M,,".format(
                Locale.ROOT,
                (state.satellitesUsed ?: 0).coerceIn(0, 99),
                state.hdop ?: 1.0,
                alt,
            )
        return sentence(body)
    }

    fun sentence(body: String) = "$" + body + "*" + "%02X".format(Locale.ROOT, NmeaParser.checksum(body))

    private fun quality(fix: FixQuality): Int = when (fix) {
        FixQuality.SINGLE -> 1
        FixQuality.DGPS -> 2
        FixQuality.PPS -> 3
        FixQuality.RTK_FIX -> 4
        FixQuality.RTK_FLOAT -> 5
        FixQuality.ESTIMATED -> 6
        FixQuality.MANUAL -> 7
        FixQuality.SIMULATION -> 8
        FixQuality.NONE -> 0
    }

    private fun dm(v: Double, degDigits: Int): String {
        val d = v.toInt()
        return "%0${degDigits}d%010.7f".format(Locale.ROOT, d, (v - d) * 60.0)
    }
}

/**
 * Splits a receiver byte stream into NMEA sentences. Binary bytes (RTCM, UBX) between sentences
 * are skipped, and a sentence interrupted by binary data is dropped instead of being glued together.
 */
class NmeaLineSplitter {
    private val sb = StringBuilder()

    fun feed(bytes: ByteArray, length: Int = bytes.size): List<String> {
        val out = mutableListOf<String>()
        for (i in 0 until length) {
            val c = bytes[i].toInt() and 0xFF
            when {
                c == '$'.code -> { sb.setLength(0); sb.append('$') }
                c == '\n'.code || c == '\r'.code -> { if (sb.length > 6) out += sb.toString(); sb.setLength(0) }
                c in 0x20..0x7E -> if (sb.isNotEmpty()) {
                    sb.append(c.toChar())
                    if (sb.length > MAX_SENTENCE) sb.setLength(0)
                }
                else -> sb.setLength(0)
            }
        }
        return out
    }

    private companion object {
        const val MAX_SENTENCE = 128
    }
}
