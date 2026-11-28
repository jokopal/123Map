package app.map123.gnss.nmea

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

class NmeaParserTest {
    private fun nmea(body: String) = "$" + body + "*" + "%02X".format(Locale.ROOT, NmeaParser.checksum(body))

    @Test fun classicGga() {
        val g = NmeaParser.parse("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47") as Gga
        assertEquals("GP", g.talker)
        assertEquals(48.1173, g.lat!!, 1e-6)
        assertEquals(11.516667, g.lon!!, 1e-6)
        assertEquals(1, g.quality)
        assertEquals(8, g.satellitesUsed)
        assertEquals(0.9, g.hdop!!, 0.0)
        assertEquals(545.4, g.altitudeMsl!!, 0.0)
        assertEquals(46.9, g.geoidSeparation!!, 0.0)
        assertNull(g.correctionAgeS)
    }

    @Test fun badChecksumRejected() =
        assertNull(NmeaParser.parse("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*48"))

    @Test fun missingChecksumAccepted() =
        assertTrue(NmeaParser.parse("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,") is Gga)

    @Test fun southWestAreNegative() {
        val g = NmeaParser.parse(nmea("GNGGA,030000.00,0654.8846,S,10736.5886,W,4,22,0.6,712.3,M,-0.5,M,1.0,0001")) as Gga
        assertTrue(g.lat!! < 0 && g.lon!! < 0)
        assertEquals(-6.914743, g.lat!!, 1e-6)
        assertEquals(1.0, g.correctionAgeS!!, 0.0)
    }

    @Test fun invalidCoordinatesBecomeNull() {
        assertNull(NmeaParser.coordinate("4860.000", "N", isLat = true)) // 60 minutes
        assertNull(NmeaParser.coordinate("9100.000", "N", isLat = true))
        assertNull(NmeaParser.coordinate("4807.038", "E", isLat = true))
        assertNull(NmeaParser.coordinate("", "N", isLat = true))
        assertNull(NmeaParser.coordinate("abc", "N", isLat = true))
    }

    @Test fun gstGsaGsvRmc() {
        val gst = NmeaParser.parse(nmea("GNGST,030000.00,0.5,0.0,0.0,0.0,0.008,0.009,0.020")) as Gst
        assertEquals(0.009, gst.lonSigma!!, 0.0)
        val gsa = NmeaParser.parse(nmea("GNGSA,A,3,01,02,03,,,,,,,,,,1.6,1.0,1.3")) as Gsa
        assertEquals(1.6, gsa.pdop!!, 0.0); assertEquals(1.3, gsa.vdop!!, 0.0)
        val gsv = NmeaParser.parse(nmea("GLGSV,2,1,05,01,20,000,30")) as Gsv
        assertEquals("GL", gsv.talker); assertEquals(5, gsv.satellitesInView)
        val rmc = NmeaParser.parse(nmea("GNRMC,030000.00,A,0654.8846,S,10736.5886,E,1.0,90.0,281126,,,R")) as Rmc
        assertTrue(rmc.valid); assertEquals(90.0, rmc.courseDeg!!, 0.0)
    }

    @Test fun malformedInputNeverThrows() {
        listOf("", "$", "\$GPGGA", "hello", "\$GPGGA,,,,", "\$GPGGA*", "\$GPGGA*ZZ", "\$PUBX,00,1*00", "\$GPXYZ,1,2").forEach {
            NmeaParser.parse(it)
        }
        val rnd = Random(42)
        val alphabet = "\$GPNARMCSVT,.*0123456789ABCDEF-"
        repeat(5000) {
            val s = buildString { repeat(rnd.nextInt(0, 90)) { append(alphabet[rnd.nextInt(alphabet.length)]) } }
            NmeaParser.parse(s)
            NmeaParser.parse(nmea(s.removePrefix("$")))
        }
    }
}
