package app.map123.gnss.nmea

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Synthetic RTK receiver producing valid NMEA, one epoch per second. A 120 s scenario repeats:
 * 0–4 s no fix, 5–14 SINGLE, 15–29 RTK FLOAT, 30–119 RTK FIX while walking a 15 m circle, then a dropout.
 */
class SimulatedReceiver(
    private val centerLat: Double = -6.914744,
    private val centerLon: Double = 107.609810,
) {
    private data class Phase(val quality: Int, val used: Int, val hdop: Double, val sigmaLat: Double, val sigmaLon: Double, val sigmaAlt: Double, val age: String)

    private val constellations = listOf("GP" to 8, "GL" to 5, "GA" to 4, "GB" to 6) // 23 in view

    fun epoch(t: Int): List<String> {
        val s = Math.floorMod(t, CYCLE_S)
        val p = when {
            s < 5 -> Phase(0, 0, 99.99, 0.0, 0.0, 0.0, "")
            s < 15 -> Phase(1, 14, 0.9, 1.7, 1.8, 3.6, "")
            s < 30 -> Phase(5, 20, 0.7, 0.18, 0.17, 0.40, "1.0")
            else -> Phase(4, 22, 0.6, 0.008, 0.009, 0.020, "1.0")
        }
        val angle = 2 * PI * s / 60.0
        val lat = centerLat + RADIUS_M * sin(angle) / M_PER_DEG
        val lon = centerLon + RADIUS_M * cos(angle) / (M_PER_DEG * cos(Math.toRadians(centerLat)))
        val time = utc(t)
        val lines = mutableListOf<String>()
        lines += if (p.quality == 0) {
            sentence("GPGGA,$time,,,,,0,00,99.99,,,,,,")
        } else {
            sentence(
                "GNGGA,$time,${latField(lat)},${lonField(lon)},${p.quality},%02d,%.1f,712.345,M,-0.512,M,${p.age},0001".format(Locale.ROOT, p.used, p.hdop),
            )
        }
        val dops = ",%.2f,%.2f,%.2f".format(Locale.ROOT, p.hdop * 1.6, p.hdop, p.hdop * 1.3)
        if (p.quality == 0) {
            lines += sentence("GNGSA,A,1,,,,,,,,,,,,$dops")
        } else {
            // One GSA per constellation, spreading the used satellites in order.
            var remaining = p.used
            for ((talker, n) in constellations) {
                val ids = (1..minOf(n, remaining)).map { "%02d".format(Locale.ROOT, it) }
                remaining -= ids.size
                lines += sentence("${talker}GSA,A,3," + (ids + List(12 - ids.size) { "" }).joinToString(",") + dops)
            }
        }
        for ((talker, n) in constellations) lines += gsv(talker, n)
        if (p.quality != 0) {
            lines += sentence(
                "GNGST,$time,0.5,0.0,0.0,0.0,%.3f,%.3f,%.3f".format(Locale.ROOT, p.sigmaLat, p.sigmaLon, p.sigmaAlt),
            )
        }
        lines += if (p.quality == 0) {
            sentence("GNRMC,$time,V,,,,,,,281126,,,N")
        } else {
            sentence("GNRMC,$time,A,${latField(lat)},${lonField(lon)},0.85,%.1f,281126,,,R".format(Locale.ROOT, (Math.toDegrees(angle) + 90) % 360))
        }
        return lines
    }

    private fun gsv(talker: String, n: Int): List<String> {
        val total = (n + 3) / 4
        val azOffset = constellations.indexOfFirst { it.first == talker } * 90
        return (0 until total).map { msg ->
            val sats = (msg * 4 until minOf(n, msg * 4 + 4)).joinToString(",") { i ->
                "%02d,%02d,%03d,%02d".format(Locale.ROOT, i + 1, 20 + i * 7 % 60, (i * 47 + azOffset) % 360, 30 + i * 3 % 18)
            }
            sentence("${talker}GSV,$total,${msg + 1},$n,$sats")
        }
    }

    private fun sentence(body: String) = "$" + body + "*" + "%02X".format(Locale.ROOT, NmeaParser.checksum(body))

    private fun utc(t: Int): String {
        val sec = Math.floorMod(BASE_UTC_S + t, 86_400)
        return "%02d%02d%02d.00".format(Locale.ROOT, sec / 3600, sec / 60 % 60, sec % 60)
    }

    private fun latField(lat: Double) = dm(abs(lat), 2) + "," + if (lat < 0) "S" else "N"

    private fun lonField(lon: Double) = dm(abs(lon), 3) + "," + if (lon < 0) "W" else "E"

    private fun dm(v: Double, degDigits: Int): String {
        val d = v.toInt()
        val m = (v - d) * 60.0
        return "%0${degDigits}d%010.7f".format(Locale.ROOT, d, m)
    }

    companion object {
        const val CYCLE_S = 120
        private const val RADIUS_M = 15.0
        private const val M_PER_DEG = 111_320.0
        private const val BASE_UTC_S = 3 * 3600
    }
}
