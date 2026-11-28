package app.map123.feature.collect

import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.gnss.nmea.PositionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class VerticesTest {
    private val fix = PositionState(
        fix = FixQuality.RTK_FIX, lat = -6.9147, lon = 107.6098, ellipsoidHeight = 712.0, altitudeMsl = 686.9,
        geoidSeparation = 25.1, accuracyH = 0.012, accuracyV = 0.02, satellitesUsed = 22, hdop = 0.6, pdop = 1.1,
        speedMps = 0.2, courseDeg = 45.0,
    )

    @Test fun gnssVertexCarriesMetadataAndRemovesAntennaHeight() {
        val v = Vertices.fromGnss(fix, GnssContext(antennaHeight = 1.8, frame = "SRGI2013", epoch = 2012.0), time = 1000L)
        assertEquals(-6.9147, v.lat, 0.0)
        assertEquals(107.6098, v.lon, 0.0)
        assertEquals(710.2, v.ellipsoidHeight!!, 1e-9)
        assertEquals(685.1, v.orthoHeight!!, 1e-9)
        assertEquals(25.1, v.geoidSeparation!!, 0.0)
        assertEquals(HeightSource.RECEIVER, v.heightSource)
        assertEquals(1.8, v.antennaHeight, 0.0)
        assertEquals(CoordinateSource.GNSS, v.source)
        assertEquals(FixQuality.RTK_FIX, v.fixQuality)
        assertEquals(22, v.satellites)
        assertEquals(0.6, v.hdop!!, 0.0)
        assertEquals(1.1, v.pdop!!, 0.0)
        assertEquals(0.012, v.accuracyH!!, 0.0)
        assertEquals(0.2, v.speed!!, 0.0)
        assertEquals(45.0, v.bearing!!, 0.0)
        assertEquals(1000L, v.time)
        assertEquals("SRGI2013", v.frame)
        assertEquals(2012.0, v.epoch!!, 0.0)
        assertNull(v.averagedEpochs)
    }

    @Test fun missingHeightsStayNull() {
        val v = Vertices.fromGnss(fix.copy(ellipsoidHeight = null, altitudeMsl = null), GnssContext(antennaHeight = 2.0), 0)
        assertNull(v.ellipsoidHeight)
        assertNull(v.orthoHeight)
        assertEquals(HeightSource.NONE, v.heightSource)
    }

    @Test fun noPositionIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { Vertices.fromGnss(PositionState(), GnssContext(), 0) }
    }

    @Test fun manualVertexHasNoGnssMetadata() {
        val v = Vertices.manual(-6.9, 107.6, 5L)
        assertEquals(CoordinateSource.MANUAL, v.source)
        assertEquals(FixQuality.MANUAL, v.fixQuality)
        assertNull(v.accuracyH)
        assertNull(v.satellites)
        assertNull(v.ellipsoidHeight)
        assertEquals(HeightSource.NONE, v.heightSource)
        assertEquals(0.0, v.antennaHeight, 0.0)
    }
}
