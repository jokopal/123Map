package app.map123.feature.map

import app.map123.core.model.LatLon
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapGridTest {
    private object Degrees : GridCrs {
        override val geographic = true
        override fun forward(lat: Double, lon: Double) = doubleArrayOf(lon, lat)
        override fun inverse(x: Double, y: Double) = LatLon(y, x)
    }

    /** A flat projection, 100 km per degree: enough to check the metre labels. */
    private object Metres : GridCrs {
        override val geographic = false
        override fun forward(lat: Double, lon: Double) = doubleArrayOf(500_000 + (lon - 107) * 100_000, 10_000_000 + lat * 100_000)
        override fun inverse(x: Double, y: Double) = LatLon((y - 10_000_000) / 100_000, 107 + (x - 500_000) / 100_000)
    }

    private fun labels(json: String): List<String> {
        val f = JSONObject(json).getJSONArray("features")
        return (0 until f.length()).map { f.getJSONObject(it).getJSONObject("properties") }.filter { it.has("t") }.map { it.getString("t") }
    }

    @Test fun stepsAreRound() {
        assertEquals(200.0, MapGrid.step(1000.0, false), 1e-9)
        assertEquals(1.0, MapGrid.step(4.0, false), 1e-9)
        assertEquals(0.5, MapGrid.step(2.4, false), 1e-9)
        assertEquals(1.0 / 60, MapGrid.step(0.07, true), 1e-12) // 1'
        assertEquals(20.0, MapGrid.step(80.0, true), 1e-9)
    }

    @Test fun metreGridHasWholeNumbers() {
        val json = MapGrid.geoJson(Bounds(107.0, -6.91, 107.01, -6.90), 16.0, Metres)
        val l = labels(json)
        assertTrue(l.isNotEmpty())
        assertTrue(l.contains("500200"))
        assertTrue(l.all { it.matches(Regex("\\d+")) })
    }

    @Test fun degreeGridSaysTheHemisphere() {
        val l = labels(MapGrid.geoJson(Bounds(107.0, -7.0, 107.5, -6.5), 10.0, Degrees))
        assertTrue(l.contains("107°10'E"))
        assertTrue(l.contains("6°50'S"))
        assertEquals("0°", MapGrid.label(0.0, 1.0, true, east = true))
        assertEquals("6°30'15\"S", MapGrid.label(-6.504166666, 5.0 / 3600, true, east = false))
    }

    @Test fun nothingWhenTooFarOutOrOutOfReach() {
        assertEquals(MapData.EMPTY, MapGrid.geoJson(Bounds(100.0, -10.0, 110.0, 0.0), 2.0, Degrees))
        val nowhere = object : GridCrs by Metres {
            override fun forward(lat: Double, lon: Double): DoubleArray? = null
        }
        assertEquals(MapData.EMPTY, MapGrid.geoJson(Bounds(107.0, -6.91, 107.01, -6.90), 16.0, nowhere))
    }
}
