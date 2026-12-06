package app.map123.feature.map

import app.map123.core.model.AttributeValue
import app.map123.core.model.CoordinateSource
import app.map123.core.model.Feature
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.SyncMeta
import app.map123.core.model.Track
import app.map123.core.model.Vertex
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class MapDataTest {
    private fun meta(id: String, deleted: Boolean = false) = SyncMeta(id, 0, 0, "d", deleted)

    private fun vertex(seq: Int, lat: Double, lon: Double, deleted: Boolean = false) = Vertex(
        meta("v$seq", deleted), "f", seq, lat, lon, null, null, null, HeightSource.NONE, null, null, 0, null, null, null,
        FixQuality.MANUAL, 0.0, null, null, null, CoordinateSource.MANUAL,
    )

    private fun feature(id: String, type: GeometryType, vararg v: Vertex) = Feature(meta(id), "l", id, "", type, v.toList(), emptyList())

    private fun layer(type: GeometryType, visible: Boolean = true) =
        Layer(meta("l"), "L", geometryType = type, color = 0xFF112233.toInt(), fillColor = 0x40112233, visible = visible)

    private val triangle = arrayOf(vertex(0, -6.0, 107.0), vertex(1, -6.0, 107.1), vertex(2, -6.1, 107.1), vertex(3, 0.0, 0.0, deleted = true))

    private fun items(json: String) = JSONObject(json).getJSONArray("features").let { a -> List(a.length()) { a.getJSONObject(it) } }

    @Test fun polygonIsClosedAndCarriesIdsAndColours() {
        val json = MapData.features(listOf(layer(GeometryType.POLYGON)), mapOf("l" to listOf(feature("a", GeometryType.POLYGON, *triangle))), emptyList(), null)
        val f = items(json).single()
        assertEquals("Polygon", f.getJSONObject("geometry").getString("type"))
        val ring = f.getJSONObject("geometry").getJSONArray("coordinates").getJSONArray(0)
        assertEquals(4, ring.length()) // deleted vertex ignored, ring closed
        assertEquals(107.0, ring.getJSONArray(0).getDouble(0), 0.0)
        val p = f.getJSONObject("properties")
        assertEquals("l", p.getString("l"))
        assertEquals("a", p.getString("u"))
        assertEquals("rgba(17,34,51,1.000)", p.getString("c"))
        assertEquals("rgba(17,34,51,0.251)", p.getString("f"))
    }

    @Test fun hiddenLayersOpenFeatureAndIncompleteGeometryAreSkipped() {
        val line = layer(GeometryType.LINE)
        val short = feature("short", GeometryType.LINE, vertex(0, -6.0, 107.0))
        val whole = feature("whole", GeometryType.LINE, vertex(0, -6.0, 107.0), vertex(1, -6.0, 107.1))
        assertEquals(1, items(MapData.features(listOf(line), mapOf("l" to listOf(short, whole)), emptyList(), null)).size)
        assertEquals(MapData.EMPTY, MapData.features(listOf(line), mapOf("l" to listOf(whole)), emptyList(), hidden = "whole"))
        assertEquals(MapData.EMPTY, MapData.features(listOf(layer(GeometryType.LINE, visible = false)), mapOf("l" to listOf(whole)), emptyList(), null))
    }

    @Test fun pointsCarryTheirIconAndLabel() {
        fun props(label: String?, f: Feature) = items(
            MapData.features(listOf(layer(GeometryType.POINT).copy(labelFieldUuid = label)), mapOf("l" to listOf(f)), emptyList(), null),
        ).single().getJSONObject("properties")
        val f = feature("a", GeometryType.POINT, vertex(0, -6.0, 107.0)).copy(name = "P \"1\"", attributes = listOf(AttributeValue(meta("x"), "a", "kode", "B–7 山")))
        assertEquals("CIRCLE-ff112233", props(null, f).getString("s"))
        assertFalse(props(null, f).has("t"))
        assertEquals("P \"1\"", props(MapData.LABEL_NAME, f).getString("t"))
        assertEquals("B–7 ?", props("kode", f).getString("t")) // no glyph for 山
        assertFalse(props("gone", f).has("t"))
    }

    @Test fun tracksAreDrawnButNotTappable() {
        val t = Track(meta("t"), "T", 0xFF000000.toInt(), "", listOf(vertex(0, -6.0, 107.0), vertex(1, -6.1, 107.0)))
        val f = items(MapData.features(emptyList(), emptyMap(), listOf(t), null)).single()
        assertFalse(f.getJSONObject("properties").has("u"))
    }

    @Test fun sketchShowsVerticesShapeLiveTrackAndMean() {
        val open = feature("o", GeometryType.POLYGON, vertex(0, -6.0, 107.0), vertex(1, -6.0, 107.1))
        val json = MapData.sketch(open, layer(GeometryType.POLYGON), listOf(LatLon(0.0, 0.0), LatLon(0.0, 1.0)), 0, LatLon(1.0, 1.0), 0)
        val types = items(json).map { it.getJSONObject("geometry").getString("type") }
        assertEquals(listOf("LineString", "LineString", "Point", "Point", "Point"), types)
        assertEquals(MapData.EMPTY, MapData.sketch(null, null, emptyList(), 0, null, 0))
        val three = listOf(LatLon(0.0, 0.0), LatLon(0.0, 1.0), LatLon(1.0, 1.0))
        assertEquals(4, items(MapData.sketch(null, null, emptyList(), 0, null, 0, three)).size)
        assertTrue(MapData.sketch(null, null, emptyList(), 0, null, 0, three, measuredArea = true).contains("Polygon"))
        assertEquals(1, items(MapData.sketch(null, null, emptyList(), 0, null, 0, three.take(1), measuredArea = true)).size)
    }

    @Test fun boundsCoverVisibleDataOnly() {
        val fs = mapOf("l" to listOf(feature("a", GeometryType.POLYGON, *triangle)))
        assertEquals(Bounds(107.0, -6.1, 107.1, -6.0), MapData.bounds(listOf(layer(GeometryType.POLYGON)), fs, emptyList()))
        assertNull(MapData.bounds(listOf(layer(GeometryType.POLYGON, visible = false)), fs, emptyList()))
    }

    @Test fun photosAreOnTopAndTappable() {
        val t = Track(meta("t"), "T", 0xFF000000.toInt(), "", listOf(vertex(0, -6.0, 107.0), vertex(1, -6.1, 107.0)))
        val all = items(MapData.features(emptyList(), emptyMap(), listOf(t), null, listOf(PhotoMark("p1", LatLon(-6.05, 107.01)))))
        val p = all.last().getJSONObject("properties")
        assertEquals(MapData.PHOTO_LAYER, p.getString("l"))
        assertEquals("p1", p.getString("u"))
        assertEquals(PointIcon.PHOTO.key, p.getString("s"))
    }
}
