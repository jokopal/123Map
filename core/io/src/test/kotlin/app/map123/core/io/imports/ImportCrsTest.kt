package app.map123.core.io.imports

import app.map123.core.geo.CrsRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ImportCrsTest {
    private data class Ref(val epsg: Int, val name: String, val x: Double, val y: Double, val lon: Double, val lat: Double)

    /** Written by scripts/make_import_fixtures.py: codes and names from proj.db, coordinates by cs2cs. */
    private val reference = Fixtures.text("crs_reference.csv").lines().drop(1).filter { it.isNotBlank() }.map { line ->
        val m = Regex("""(\d+),"([^"]*)",([^,]+),([^,]+),([^,]+),([^,]+)""").matchEntire(line)!!.groupValues
        Ref(m[1].toInt(), m[2], m[3].toDouble(), m[4].toDouble(), m[5].toDouble(), m[6].toDouble())
    }

    @Test fun everySupportedCodeMatchesProj() {
        assertTrue(reference.size > 800)
        for (r in reference) {
            val p = ImportCrs.toWgs84(r.epsg, r.x, r.y)
            assertNotNull("$r", p)
            // 1e-11 degree is 1 micrometre, the rounding of the reference. Longitude degrees shrink towards the poles.
            assertEquals("$r", r.lat, p!!.lat, 2e-11)
            assertEquals("$r", r.lon, p.lon, 2e-11 / Math.cos(Math.toRadians(r.lat)))
        }
    }

    @Test fun registryHoldsExactlyTheVerifiedCodesWithTheirEpsgNames() {
        val names = reference.associate { it.epsg to it.name }
        for (code in 1..33000) {
            val crs = CrsRegistry.byEpsg(code)
            assertEquals("EPSG:$code", names[code], crs?.name)
        }
    }

    @Test fun choicesOfferIndonesianZones() {
        val codes = ImportCrs.choices.map { it.epsg }
        assertEquals(codes.distinct(), codes)
        val expected = listOf(4326, 3857, 9470, 4755) + (32646..32654) + (32746..32754) + (9476..9482) + (9487..9494) +
            (23866..23872) + (23877..23884) + (23830..23845)
        assertEquals(expected.toSet(), codes.toSet())
        assertEquals(4326, codes.first())
        assertEquals("WGS 84 / UTM zone 48S", ImportCrs.choices.first { it.epsg == 32748 }.name)
    }

    @Test fun outOfRangeAndUnknownGiveNull() {
        assertNull(ImportCrs.toWgs84(4326, 181.0, 0.0))
        assertNull(ImportCrs.toWgs84(4326, 0.0, 90.1))
        assertNull(ImportCrs.toWgs84(4326, Double.NaN, 0.0))
        assertNull(ImportCrs.toWgs84(32748, Double.POSITIVE_INFINITY, 0.0))
        assertNull(ImportCrs.toWgs84(32748, 107.6, -6.9)) // degrees given as metres: south of the UTM area
        assertNull(ImportCrs.toWgs84(32748, 1e12, 9e6))
        assertNull(ImportCrs.toWgs84(23834, 9e6, 1.5e6))
        assertNull(ImportCrs.toWgs84(3857, 3e7, 0.0))
        assertNull(ImportCrs.toWgs84(23888, 500000.0, 9e6)) // ID74
    }

    @Test fun datumOtherThanWgs84IsFlagged() {
        assertFalse(CrsRegistry.byEpsg(32748)!!.datumAssumed)
        assertFalse(CrsRegistry.byEpsg(3857)!!.datumAssumed)
        assertTrue(CrsRegistry.byEpsg(9489)!!.datumAssumed)
        assertTrue(CrsRegistry.byEpsg(23834)!!.datumAssumed)
        assertTrue(CrsRegistry.byEpsg(4755)!!.datumAssumed)
    }

    @Test fun wktOfEveryStyleIsRecognised() {
        val wkt = JSONObject(Fixtures.text("wkt.json"))
        for (code in listOf(4326, 4755, 9470, 32748, 9489, 23834, 23878, 3857)) for (style in listOf("wkt_esri", "wkt1", "wkt2")) {
            val parsed = CrsWkt.parse(wkt.getString("$code:$style"))
            assertTrue("$code:$style $parsed", parsed is CrsWkt.Known)
            assertEquals("$code:$style", code, (parsed as CrsWkt.Known).crs.epsg)
        }
    }

    @Test fun wktParametersCountWhenTheCodeIsStripped() {
        val wkt = JSONObject(Fixtures.text("wkt.json"))
        for (code in listOf(4326, 4755, 9470, 32748, 9489, 23834, 3857)) for (style in listOf("wkt1", "wkt2")) {
            val bare = wkt.getString("$code:$style").replace(Regex(""",\s*(AUTHORITY|ID)\["EPSG","?\d+"?]"""), "")
            assertFalse(bare.contains("\"EPSG\""))
            assertEquals("$code:$style", code, (CrsWkt.parse(bare) as CrsWkt.Known).crs.epsg)
        }
    }

    @Test fun wktOfOtherDatumsAndProjectionsIsUnsupported() {
        val wkt = JSONObject(Fixtures.text("wkt.json"))
        for (code in listOf(23888, 4238, 2000, 2263)) for (style in listOf("wkt_esri", "wkt1", "wkt2")) {
            val parsed = CrsWkt.parse(wkt.getString("$code:$style"))
            assertTrue("$code:$style $parsed", parsed is CrsWkt.Unsupported)
            assertTrue((parsed as CrsWkt.Unsupported).name.isNotBlank())
        }
        val esri = wkt.getString("4326:wkt_esri")
        assertTrue(CrsWkt.parse(esri.replace("298.257223563]]", "298.257223563],TOWGS84[-24,-15,5,0,0,0,0]]")) is CrsWkt.Unsupported)
        val feet = wkt.getString("32748:wkt_esri").replace(Regex("""UNIT\["Meter",\s*1.0]"""), "UNIT[\"Foot_US\",0.3048006096012192]")
        assertTrue(feet.contains("Foot_US"))
        assertTrue(CrsWkt.parse(feet) is CrsWkt.Unsupported)
    }

    /** A zone EPSG does not list (custom local TM on WGS84) is computed from its parameters. */
    @Test fun customTransverseMercatorWorksFromParameters() {
        val base = JSONObject(Fixtures.text("wkt.json")).getString("32748:wkt_esri")
        val custom = base.replace("\"False_Easting\",500000.0", "\"False_Easting\",600000.0").replace("WGS_1984_UTM_Zone_48S", "Lokal")
        val crs = (CrsWkt.parse(custom) as CrsWkt.Known).crs
        assertNull(crs.epsg)
        assertEquals("Lokal", crs.name)
        val p = crs.toWgs84(888404.624328204, 9234889.54893421)!!
        assertEquals(107.6098, p.lon, 1e-9)
        assertEquals(-6.9147, p.lat, 1e-9)
    }

    @Test fun brokenWktIsNoCrs() {
        for (t in listOf("", "   ", "undefined", "LOCAL_CS[\"Engineering\",UNIT[\"m\",1]]", "\u0000\u0001", "ENGCRS[\"x\"]")) {
            assertTrue(t, CrsWkt.parse(t) is CrsWkt.None)
        }
        assertFalse(CrsWkt.parse("PROJCS[\"a\",".repeat(5000)) is CrsWkt.Known)
        assertFalse(CrsWkt.parse("GEOGCS[\"GCS_WGS_1984") is CrsWkt.Known)
    }

    @Test fun crsNamesFromOtherFormats() {
        assertEquals(32748, (CrsWkt.parseName("urn:ogc:def:crs:EPSG::32748") as CrsWkt.Known).crs.epsg)
        assertEquals(32748, (CrsWkt.parseName("EPSG:32748") as CrsWkt.Known).crs.epsg)
        assertEquals(9489, (CrsWkt.parseName("http://www.opengis.net/def/crs/EPSG/0/9489") as CrsWkt.Known).crs.epsg)
        assertEquals(4326, (CrsWkt.parseName("urn:ogc:def:crs:OGC:1.3:CRS84") as CrsWkt.Known).crs.epsg)
        assertEquals("EPSG:23888", (CrsWkt.parseName("urn:ogc:def:crs:EPSG::23888") as CrsWkt.Unsupported).name)
        assertTrue(CrsWkt.parseName("") is CrsWkt.None)
    }
}
