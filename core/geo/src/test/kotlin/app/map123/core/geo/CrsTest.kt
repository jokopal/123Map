package app.map123.core.geo

import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CrsTest {
    private data class Ref(val epsg: Int, val name: String, val x: Double, val y: Double, val lon: Double, val lat: Double)

    /** Written by scripts/make_import_fixtures.py: codes and names from proj.db, coordinates by cs2cs. */
    private val reference = File("../io/src/test/resources/imports/crs_reference.csv").readLines().drop(1).filter { it.isNotBlank() }.map { line ->
        val m = Regex("""(\d+),"([^"]*)",([^,]+),([^,]+),([^,]+),([^,]+)""").matchEntire(line)!!.groupValues
        Ref(m[1].toInt(), m[2], m[3].toDouble(), m[4].toDouble(), m[5].toDouble(), m[6].toDouble())
    }

    @Test fun forwardMatchesProjForEveryCode() {
        assertTrue(reference.size > 800)
        for (r in reference) {
            val xy = assertNotNull(Crs.fromWgs84(r.epsg, r.lat, r.lon), "$r")
            assertEquals(r.x, xy.x, 1e-6, "$r") // the reference is rounded to a micrometre
            assertEquals(r.y, xy.y, 1e-6, "$r")
            assertEquals(r.name, Crs.byEpsg(r.epsg)!!.name)
        }
    }

    @Test fun inverseMatchesProjForEveryCode() {
        for (r in reference) {
            val p = assertNotNull(Crs.toWgs84(r.epsg, r.x, r.y), "$r")
            assertEquals(r.lat, p.lat, 2e-11, "$r")
            assertEquals(r.lon, p.lon, 2e-11 / Math.cos(Math.toRadians(r.lat)), "$r")
        }
    }

    @Test fun roundTripIsBelowAMicrometre() {
        for (def in Crs.all) {
            val lon0 = if (def.geographic || def.epsg == 3857) 105.0 else (CrsRegistry.byEpsg(def.epsg)!!.projection as Projection.TransverseMercator).lon0
            for (lat in listOf(-79.9, -11.25, -6.9147, -1e-9, 0.0, 3.6, 83.9)) for (d in listOf(-9.9, -3.0, 0.0, 1e-9, 4.5)) {
                val lon = if (lon0 + d > 180) lon0 + d - 360 else lon0 + d
                val xy = assertNotNull(Crs.fromWgs84(def.epsg, lat, lon), "$def $lat $lon")
                val p = assertNotNull(Crs.toWgs84(def.epsg, xy.x, xy.y), "$def $xy")
                assertTrue(abs(p.lat - lat) < 1e-11, "$def $lat ${p.lat}")
                assertTrue(abs(p.lon - lon) < 1e-11 / Math.cos(Math.toRadians(lat)), "$def $lon ${p.lon}")
            }
        }
    }

    @Test fun zoneAcrossTheDateLine() {
        val xy = Crs.fromWgs84(32660, 10.0, -179.5)!! // zone 60 is 174°E–180°; central meridian 177°E
        assertTrue(xy.x > 800_000)
        assertEquals(-179.5, Crs.toWgs84(32660, xy.x, xy.y)!!.lon, 1e-10)
    }

    @Test fun outOfRangeOrUnknownIsNull() {
        assertNull(Crs.fromWgs84(32748, -6.9, 120.0))
        assertNull(Crs.fromWgs84(32748, -85.0, 105.0))
        assertNull(Crs.fromWgs84(32748, Double.NaN, 105.0))
        assertNull(Crs.fromWgs84(32748, -6.9, Double.POSITIVE_INFINITY))
        assertNull(Crs.fromWgs84(4326, 90.1, 0.0))
        assertNull(Crs.fromWgs84(4326, 0.0, 180.1))
        assertNull(Crs.fromWgs84(3857, 86.0, 0.0))
        assertNull(Crs.fromWgs84(3857, 90.0, 0.0))
        assertNull(Crs.fromWgs84(23888, -6.9, 107.6)) // ID74
        assertNull(Crs.toWgs84(23888, 500000.0, 9e6))
        assertNull(Crs.toWgs84(32748, 1e12, 9e6))
        assertNull(Crs.byEpsg(23888))
    }

    @Test fun geographicIsLonLat() {
        for (code in listOf(4326, 4755, 9470)) {
            assertEquals(XY(107.6, -6.9), Crs.fromWgs84(code, -6.9, 107.6))
            assertTrue(Crs.byEpsg(code)!!.geographic)
        }
        assertEquals(false, Crs.byEpsg(32748)!!.geographic)
        assertEquals(listOf(false, true, true, false), listOf(4326, 4755, 9489, 3857).map { Crs.byEpsg(it)!!.datumAssumed })
    }

    @Test fun listOffersIndonesianZones() {
        val codes = Crs.all.map { it.epsg }
        assertEquals(codes.distinct(), codes)
        assertEquals(4326, codes.first())
        assertEquals(
            (listOf(4326, 3857, 9470, 4755) + (32646..32654) + (32746..32754) + (9476..9482) + (9487..9494) + (23866..23872) + (23877..23884) + (23830..23845)).toSet(),
            codes.toSet(),
        )
    }

    @Test fun utmZones() {
        assertEquals(32748, Crs.utmZoneFor(-6.9147, 107.6098)) // Bandung
        assertEquals(32646, Crs.utmZoneFor(5.55, 95.32)) // Banda Aceh
        assertEquals(32754, Crs.utmZoneFor(-8.49, 140.4)) // Merauke
        assertEquals(32648, Crs.utmZoneFor(0.0, 108.0 - 1e-9))
        assertEquals(32649, Crs.utmZoneFor(0.0, 108.0))
        assertEquals(32749, Crs.utmZoneFor(-1e-12, 108.0))
        assertEquals(32601, Crs.utmZoneFor(10.0, 180.0))
        assertEquals(32601, Crs.utmZoneFor(10.0, -180.0))
        assertEquals(32660, Crs.utmZoneFor(10.0, -180.0 - 1e-9))
        assertEquals(32632, Crs.utmZoneFor(60.4, 5.3)) // Bergen
        assertEquals(32633, Crs.utmZoneFor(78.2, 15.6)) // Longyearbyen
        assertFailsWith<IllegalArgumentException> { Crs.utmZoneFor(Double.NaN, 0.0) }
        for (zone in 1..60) assertNotNull(Crs.byEpsg(Crs.utmZoneFor(-5.0, zone * 6.0 - 183)))
    }

    /** Both WKT forms hold the registered parameters; scripts/verify-export.sh lets GDAL identify every one. */
    @Test fun wktOfEveryCodeForGdal() {
        val dir = File("build/crs-wkt").apply { deleteRecursively(); mkdirs() }
        for (code in reference.map { it.epsg }.distinct()) {
            val wkt = Crs.wkt(code)
            assertTrue(wkt.endsWith("AUTHORITY[\"EPSG\",\"$code\"]]"), wkt)
            for (s in listOf(wkt, Crs.esriWkt(code))) {
                assertEquals(s.count { it == '[' }, s.count { it == ']' }, s)
                assertEquals(0, s.count { it == '"' } % 2, s)
                assertTrue(s.all { it.code in 32..126 }, s)
            }
            File(dir, "$code.wkt").writeText(wkt)
            File(dir, "$code.prj").writeText(Crs.esriWkt(code))
        }
        assertFailsWith<IllegalArgumentException> { Crs.wkt(23888) }
        assertFailsWith<IllegalArgumentException> { Crs.esriWkt(1) }
    }
}
