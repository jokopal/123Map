package app.map123.feature.map

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorOverlayTest {
    private val raster = OverlayLayer(MapSource("r", "Foto", SourceKind.MBTILES, "/maps/r.mbtiles"))
    private val a = VectorOverlay("a", "Bidang", "/maps/a.geojson", 0xFF1E88E5.toInt(), 0.5f, true, Bounds(107.0, -7.0, 107.1, -6.9), listOf("nib", "luas"))
    private val b = VectorOverlay("b", "Jalan", "/maps/b.geojson", 0xFFE53935.toInt(), visible = false)

    private fun style(l: MapLayers) = JSONObject(LayerStyle.build(l))
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun layer(l: MapLayers, id: String) = style(l).getJSONArray("layers").objects().single { it.getString("id") == id }

    @Test fun jsonRoundTrip() {
        val l = MapLayers(overlays = listOf(raster), vectors = listOf(a, b))
        assertEquals(l, MapLayers.fromJson(l.toJson()))
    }

    @Test fun filesSavedBeforeVectorOverlaysStillLoad() {
        val old = JSONObject(MapLayers(overlays = listOf(raster)).toJson()).apply { remove("vectors") }.toString()
        assertEquals(MapLayers(overlays = listOf(raster)), MapLayers.fromJson(old))
    }

    @Test fun unreadableVectorEntryDoesNotLoseTheRest() {
        val json = JSONObject(MapLayers(overlays = listOf(raster), vectors = listOf(a)).toJson())
        json.getJSONArray("vectors").put(JSONObject().put("name", "no id"))
        assertEquals(MapLayers(overlays = listOf(raster), vectors = listOf(a)), MapLayers.fromJson(json.toString()))
    }

    @Test fun drawnAboveRasterOverlaysInListOrder() {
        val ids = style(MapLayers(overlays = listOf(raster), vectors = listOf(a, b))).getJSONArray("layers").objects().map { it.getString("id") }
        assertEquals(
            listOf("background", LayerStyle.BASEMAP_LAYER, "ov-layer-r", "vec-fill-a", "vec-line-a", "vec-point-a", "vec-fill-b", "vec-line-b", "vec-point-b"),
            ids,
        )
    }

    @Test fun sourceIsAFileUriSoTheMapLoadsItItself() {
        val spaced = a.copy(path = "/maps/peta desa.geojson")
        val source = style(MapLayers(vectors = listOf(spaced))).getJSONObject("sources").getJSONObject("vec-a")
        assertEquals("geojson", source.getString("type"))
        assertEquals("file:///maps/peta%20desa.geojson", source.getString("data"))
    }

    @Test fun paintFollowsColourOpacityAndVisibility() {
        val l = MapLayers(vectors = listOf(a, b))
        val fill = layer(l, "vec-fill-a")
        assertEquals("#1E88E5", fill.getJSONObject("paint").getString("fill-color"))
        assertEquals(0.125, fill.getJSONObject("paint").getDouble("fill-opacity"), 1e-6)
        assertEquals("visible", fill.getJSONObject("layout").getString("visibility"))
        assertEquals(0.5, layer(l, "vec-line-a").getJSONObject("paint").getDouble("line-opacity"), 1e-6)
        assertEquals("#1E88E5", layer(l, "vec-point-a").getJSONObject("paint").getString("circle-color"))
        assertEquals("none", layer(l, "vec-line-b").getJSONObject("layout").getString("visibility"))
    }

    @Test fun fillAndCircleTakeMultiGeometriesToo() {
        val l = MapLayers(vectors = listOf(a))
        assertTrue(layer(l, "vec-fill-a").getJSONArray("filter").toString().contains("MultiPolygon"))
        assertTrue(layer(l, "vec-point-a").getJSONArray("filter").toString().contains("MultiPoint"))
    }

    @Test fun onlyOrderAndFilesNeedANewStyle() {
        val l = MapLayers(vectors = listOf(a, b))
        val restyled = l.copy(vectors = l.vectors.map { it.copy(color = 1, opacity = 0.1f, visible = !it.visible, name = "x") })
        assertEquals(LayerStyle.structureKey(l), LayerStyle.structureKey(restyled))
        assertNotEquals(LayerStyle.structureKey(l), LayerStyle.structureKey(l.copy(vectors = l.vectors.reversed())))
        assertNotEquals(LayerStyle.structureKey(l), LayerStyle.structureKey(l.copy(vectors = listOf(a))))
    }

    @Test fun hitListsNameFirstThenTheFileFieldOrder() {
        val json = JsonParser.parseString(
            """{"zz":"1","luas":250.5,"remarks":"pojok","nib":"0123","name":"Bidang 7","kosong":"","nihil":null,"ok":true}""",
        ) as JsonObject
        val hit = OverlayHit.of(a, json)
        assertEquals("a", hit.overlayId)
        assertEquals("Bidang", hit.overlayName)
        assertEquals(
            listOf("name" to "Bidang 7", "remarks" to "pojok", "nib" to "0123", "luas" to "250.5", "ok" to "true", "zz" to "1"),
            hit.attributes,
        )
        assertEquals(emptyList<Pair<String, String>>(), OverlayHit.of(a, null).attributes)
    }
}
