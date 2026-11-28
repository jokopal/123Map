package app.map123.gnss.nmea

import kotlin.math.floor

sealed interface NmeaSentence {
    val talker: String
}

data class Gga(
    override val talker: String,
    val quality: Int,
    val lat: Double?,
    val lon: Double?,
    val satellitesUsed: Int?,
    val hdop: Double?,
    val altitudeMsl: Double?,
    val geoidSeparation: Double?,
    val correctionAgeS: Double?,
) : NmeaSentence

data class Rmc(
    override val talker: String,
    val valid: Boolean,
    val lat: Double?,
    val lon: Double?,
    val speedKnots: Double?,
    val courseDeg: Double?,
) : NmeaSentence

data class Gsa(
    override val talker: String,
    val fixType: Int?,
    val pdop: Double?,
    val hdop: Double?,
    val vdop: Double?,
    val usedIds: List<Int> = emptyList(),
    /** NMEA 4.10 system ID (field 18), null on older receivers. */
    val systemId: Int? = null,
) : NmeaSentence

data class Gsv(override val talker: String, val satellitesInView: Int?, val satellites: List<GsvSat> = emptyList()) : NmeaSentence

data class GsvSat(val id: Int, val elevationDeg: Int?, val azimuthDeg: Int?, val snrDbHz: Int?)

data class Gst(override val talker: String, val latSigma: Double?, val lonSigma: Double?, val altSigma: Double?) : NmeaSentence

/** Tolerant NMEA 0183 parser: bad checksums are rejected, malformed fields become null, nothing throws. */
object NmeaParser {
    fun parse(raw: String): NmeaSentence? {
        val line = raw.trim()
        if (line.length < 7 || line[0] != '$') return null
        val star = line.lastIndexOf('*')
        val body = if (star >= 0) {
            if (star + 3 > line.length) return null
            val expected = line.substring(star + 1, star + 3).toIntOrNull(16) ?: return null
            line.substring(1, star).also { if (checksum(it) != expected) return null }
        } else {
            line.substring(1)
        }
        val f = body.split(',')
        val head = f[0]
        if (head.length != 5 || head[0] == 'P') return null
        val talker = head.substring(0, 2)
        return when (head.substring(2)) {
            "GGA" -> Gga(
                talker = talker,
                quality = f.int(6) ?: 0,
                lat = coordinate(f.getOrNull(2), f.getOrNull(3), isLat = true),
                lon = coordinate(f.getOrNull(4), f.getOrNull(5), isLat = false),
                satellitesUsed = f.int(7),
                hdop = f.double(8),
                altitudeMsl = f.double(9),
                geoidSeparation = f.double(11),
                correctionAgeS = f.double(13),
            )
            "RMC" -> Rmc(
                talker = talker,
                valid = f.getOrNull(2) == "A",
                lat = coordinate(f.getOrNull(3), f.getOrNull(4), isLat = true),
                lon = coordinate(f.getOrNull(5), f.getOrNull(6), isLat = false),
                speedKnots = f.double(7),
                courseDeg = f.double(8),
            )
            "GSA" -> Gsa(talker, f.int(2), f.double(15), f.double(16), f.double(17), (3..14).mapNotNull { f.int(it) }, f.int(18))
            "GSV" -> Gsv(talker, f.int(3), gsvSatellites(f))
            "GST" -> Gst(talker, f.double(6), f.double(7), f.double(8))
            else -> null
        }
    }

    /** Satellite blocks of 4 fields after field 3; a trailing odd field is the NMEA 4.10 signal ID. */
    private fun gsvSatellites(f: List<String>): List<GsvSat> {
        val rest = f.drop(4).let { if (it.size % 4 == 1) it.dropLast(1) else it }
        return rest.chunked(4).mapNotNull { b ->
            val id = b.int(0) ?: return@mapNotNull null
            GsvSat(id, b.int(1)?.takeIf { it in -90..90 }, b.int(2)?.takeIf { it in 0..359 }, b.int(3)?.takeIf { it in 0..99 })
        }
    }

    /** XOR of all characters between '$' and '*'. */
    fun checksum(body: String): Int = body.fold(0) { acc, c -> acc xor c.code }

    /** NMEA ddmm.mmmm / dddmm.mmmm plus hemisphere to signed decimal degrees; null when out of range. */
    internal fun coordinate(value: String?, hemisphere: String?, isLat: Boolean): Double? {
        val v = value?.takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: return null
        if (!v.isFinite() || v < 0) return null
        val degrees = floor(v / 100.0)
        val minutes = v - degrees * 100.0
        if (minutes >= 60.0) return null
        val abs = degrees + minutes / 60.0
        val sign = when (hemisphere) {
            "N", "E" -> 1.0
            "S", "W" -> -1.0
            else -> return null
        }
        if ((isLat && hemisphere !in setOf("N", "S")) || (!isLat && hemisphere !in setOf("E", "W"))) return null
        if (abs > if (isLat) 90.0 else 180.0) return null
        return sign * abs
    }

    private fun List<String>.double(i: Int): Double? =
        getOrNull(i)?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun List<String>.int(i: Int): Int? = getOrNull(i)?.takeIf { it.isNotEmpty() }?.toIntOrNull()
}
