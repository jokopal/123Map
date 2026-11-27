package app.map123.core.geo

import app.map123.core.model.LatLon
import org.junit.Test
import kotlin.test.assertEquals

class GeodesyTest {
    @Test fun oneDegreeAlongEquator() =
        assertEquals(111319.49079327357, Geodesy.distance(LatLon(0.0, 0.0), LatLon(0.0, 1.0)), 1e-6)
    @Test fun oneDegreeAlongMeridianFromEquator() =
        assertEquals(110574.0, Geodesy.distance(LatLon(0.0, 0.0), LatLon(1.0, 0.0)), 1.0)
    @Test fun azimuthNorthAndEast() {
        assertEquals(0.0, Geodesy.azimuth(LatLon(0.0, 0.0), LatLon(1.0, 0.0)), 1e-9)
        assertEquals(90.0, Geodesy.azimuth(LatLon(0.0, 0.0), LatLon(0.0, 1.0)), 1e-9)
        assertEquals(270.0, Geodesy.azimuth(LatLon(0.0, 1.0), LatLon(0.0, 0.0)), 1e-9)
    }
    @Test fun oneByOneDegreeSquareArea() {
        val sq = listOf(LatLon(0.0, 0.0), LatLon(0.0, 1.0), LatLon(1.0, 1.0), LatLon(1.0, 0.0))
        assertEquals(1.2309e10, Geodesy.area(sq), 1.2309e10 * 0.005)
        assertEquals(Geodesy.area(sq), Geodesy.area(sq.reversed()), 1e-3) // arah putaran tak berpengaruh
    }
    @Test fun closedLengthAddsReturnSegment() {
        val pts = listOf(LatLon(0.0, 0.0), LatLon(0.0, 1.0))
        assertEquals(2 * 111319.49079327357, Geodesy.length(pts, closed = true), 1e-6)
    }
    @Test fun degenerateInputsReturnZero() {           // Review Focus 4
        assertEquals(0.0, Geodesy.length(emptyList()), 0.0)
        assertEquals(0.0, Geodesy.length(listOf(LatLon(1.0, 1.0))), 0.0)
        assertEquals(0.0, Geodesy.area(listOf(LatLon(0.0, 0.0), LatLon(0.0, 1.0))), 0.0)
        assertEquals(0.0, Geodesy.area(List(3) { LatLon(-6.2, 106.8) }), 1e-6)
        assertEquals(0.0, Geodesy.azimuth(LatLon(-6.2, 106.8), LatLon(-6.2, 106.8)), 0.0)
    }
}
