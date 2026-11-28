package app.map123.gnss.nmea

import app.map123.core.model.FixQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NmeaWriterTest {
    @Test fun ggaRoundTripsThroughParser() {
        val state = PositionState(FixQuality.RTK_FLOAT, -6.914744, 107.60981, altitudeMsl = 712.3, geoidSeparation = -0.5, satellitesUsed = 20, hdop = 0.7)
        val line = NmeaWriter.gga(state, utcMillis = 3_723_000)!!
        val g = NmeaParser.parse(line) as Gga
        assertEquals(5, g.quality)
        assertEquals(-6.914744, g.lat!!, 1e-7)
        assertEquals(107.60981, g.lon!!, 1e-7)
        assertEquals(20, g.satellitesUsed)
        assertEquals(712.3, g.altitudeMsl!!, 1e-9)
        assertEquals(true, line.startsWith("\$GPGGA,010203.00,"))
    }

    @Test fun noGgaWithoutPosition() = assertNull(NmeaWriter.gga(PositionState()))

    @Test fun splitterSkipsBinaryAndPartialSentences() {
        val gga = NmeaWriter.gga(PositionState(FixQuality.SINGLE, 1.0, 2.0))!!
        val rtcm = byteArrayOf(0xD3.toByte(), 0x00, 0x13, 0x3E, 0x24 /* '$' inside binary */, 0x10, 0x7F, 0x00)
        val stream = "garbage\r\n".toByteArray() + rtcm + "$gga\r\n\$GPGSA,A,3".toByteArray() + byteArrayOf(0x00) + ",1\r\n".toByteArray()
        val s = NmeaLineSplitter()
        // Feed in awkward pieces to cover sentences split across reads.
        val lines = stream.toList().chunked(5).flatMap { s.feed(it.toByteArray()) }
        assertEquals(listOf(gga), lines)
    }
}
