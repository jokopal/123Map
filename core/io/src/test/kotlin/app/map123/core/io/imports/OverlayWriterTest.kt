package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OverlayWriterTest : ImportTest() {
    private fun p(lat: Double, lon: Double, h: Double? = null) = ImportedPoint(lat, lon, h)
    private fun feature(g: ImportedGeometry?, attributes: Map<String, String> = emptyMap(), name: String = "") = ImportedFeature(name, "", g, attributes)

    private fun write(type: GeometryType, vararg features: ImportedFeature, fields: List<ImportedField> = emptyList()): List<JSONObject> {
        val out = File(dir, "o.geojson")
        OverlayWriter.write(ImportedLayer("Nama \"L\"", type, fields, features.toList()), out)
        val root = JSONObject(out.readText())
        assertEquals("FeatureCollection", root.getString("type"))
        assertEquals("Nama \"L\"", root.getString("name"))
        assertEquals(listOf("o.geojson"), dir.list()!!.toList())
        return root.getJSONArray("features").let { a -> List(a.length()) { a.getJSONObject(it) } }
    }

    private fun geometry(f: JSONObject): JSONObject? = if (f.isNull("geometry")) null else f.getJSONObject("geometry")
    private fun area(ring: JSONArray): Double = (0 until ring.length() - 1).sumOf { i ->
        val a = ring.getJSONArray(i)
        val b = ring.getJSONArray(i + 1)
        a.getDouble(0) * b.getDouble(1) - b.getDouble(0) * a.getDouble(1)
    }

    @Test fun pointsAndProperties() {
        val f = write(
            GeometryType.POINT,
            feature(ImportedGeometry.Points(listOf(p(-6.9147, 107.6098, 701.5))), mapOf("a" to "x\n\"y\"", "n" to "12.50", "kode" to "007", "name" to "lain", "x" to "1e400"), "P1"),
            feature(ImportedGeometry.Points(listOf(p(-6.0, 107.0), p(-7.0, 108.0)))),
            fields = listOf(ImportedField("a", AttributeType.TEXT), ImportedField("n", AttributeType.NUMERIC), ImportedField("kode", AttributeType.TEXT), ImportedField("x", AttributeType.NUMERIC)),
        )
        assertEquals("Point", geometry(f[0])!!.getString("type"))
        assertEquals("[107.6098,-6.9147,701.5]", geometry(f[0])!!.getJSONArray("coordinates").toString())
        val props = f[0].getJSONObject("properties")
        assertEquals("P1", props.getString("name"))
        assertEquals("lain", props.getString("name_2"))
        assertEquals("x\n\"y\"", props.getString("a"))
        assertEquals(12.5, props.get("n") as Double, 0.0)
        assertEquals("007", props.get("kode"))
        assertEquals("1e400", props.get("x"))
        assertEquals("MultiPoint", geometry(f[1])!!.getString("type"))
        assertFalse(f[1].getJSONObject("properties").has("a"))
    }

    @Test fun polygonsKeepHolesPartsAndRfcOrientation() {
        val clockwise = listOf(p(-6.0, 107.0), p(-6.0, 107.1), p(-6.1, 107.1), p(-6.1, 107.0))
        val hole = listOf(p(-6.02, 107.02), p(-6.03, 107.03), p(-6.02, 107.03))
        val f = write(
            GeometryType.POLYGON,
            feature(ImportedGeometry.Polygons(listOf(listOf(clockwise, hole, hole.reversed()), listOf(clockwise.reversed())))),
            feature(ImportedGeometry.Polygons(listOf(listOf(clockwise + clockwise.first())))), // already closed
        )
        val multi = geometry(f[0])!!
        assertEquals("MultiPolygon", multi.getString("type"))
        val first = multi.getJSONArray("coordinates").getJSONArray(0)
        assertEquals(3, first.length())
        assertEquals(5, first.getJSONArray(0).length())
        assertEquals(first.getJSONArray(0).get(0).toString(), first.getJSONArray(0).get(4).toString())
        assertTrue(area(first.getJSONArray(0)) > 0) // outer counterclockwise
        assertTrue(area(first.getJSONArray(1)) < 0)
        assertTrue(area(first.getJSONArray(2)) < 0)
        assertTrue(area(multi.getJSONArray("coordinates").getJSONArray(1).getJSONArray(0)) > 0)
        assertEquals("Polygon", geometry(f[1])!!.getString("type"))
        assertEquals(5, geometry(f[1])!!.getJSONArray("coordinates").getJSONArray(0).length())
    }

    @Test fun lines() {
        val a = listOf(p(-6.0, 107.0), p(-6.1, 107.1))
        val f = write(GeometryType.LINE, feature(ImportedGeometry.Lines(listOf(a))), feature(ImportedGeometry.Lines(listOf(a, a))))
        assertEquals(listOf("LineString", "MultiLineString"), f.map { geometry(it)!!.getString("type") })
    }

    @Test fun incompleteGeometriesAreLeftOutOrNull() {
        val one = listOf(p(-6.0, 107.0))
        val two = listOf(p(-6.0, 107.0), p(-6.1, 107.1))
        val ring = listOf(p(-6.0, 107.0), p(-6.0, 107.1), p(-6.1, 107.1))
        val lines = write(GeometryType.LINE, feature(ImportedGeometry.Lines(listOf(one))), feature(ImportedGeometry.Lines(listOf(emptyList(), one, two))), feature(ImportedGeometry.Lines(emptyList())))
        assertEquals(listOf(null, "LineString", null), lines.map { geometry(it)?.getString("type") })
        val polygons = write(
            GeometryType.POLYGON,
            feature(ImportedGeometry.Polygons(listOf(listOf(one)))), feature(ImportedGeometry.Polygons(listOf(listOf(two)))), feature(ImportedGeometry.Polygons(listOf(emptyList()))),
            feature(ImportedGeometry.Polygons(listOf(listOf(emptyList())))), feature(ImportedGeometry.Polygons(listOf(listOf(ring, two, emptyList()), listOf(one)))), feature(null),
            feature(ImportedGeometry.Polygons(listOf(listOf(one + one)))),
        )
        assertEquals(listOf(null, null, null, null, "Polygon", null, null), polygons.map { geometry(it)?.getString("type") })
        assertEquals(1, geometry(polygons[4])!!.getJSONArray("coordinates").length())
        val points = write(GeometryType.POINT, feature(ImportedGeometry.Points(emptyList())), feature(ImportedGeometry.Points(listOf(p(Double.NaN, 1.0)))))
        assertEquals(listOf(null, null), points.map { geometry(it) })
        val nan = write(GeometryType.LINE, feature(ImportedGeometry.Lines(listOf(two + p(Double.NaN, 1.0)))))
        assertEquals(null, geometry(nan[0]))
    }

    @Test fun whatIsWrittenReadsBack() {
        val layer = readFixture("bidang_32748.geojson").layers.single()
        val out = File(dir, "balik.geojson")
        OverlayWriter.write(layer, out)
        val back = read(out).layers.single()
        assertEquals(layer.features.map { it.name }, back.features.map { it.name })
        assertEquals(
            layer.features.map { f -> (f.geometry as ImportedGeometry.Polygons).polygons.map { p -> p.map { it.size } } },
            back.features.map { f -> (f.geometry as ImportedGeometry.Polygons).polygons.map { p -> p.map { it.size } } },
        )
        assertEquals(layer.fields, back.fields)
    }

    @Test fun replacesAnOlderFile() {
        val out = File(dir, "o.geojson").apply { writeText("lama") }
        OverlayWriter.write(ImportedLayer("B", GeometryType.POINT, emptyList(), emptyList()), out)
        assertTrue(out.readText().startsWith("{"))
    }
}
