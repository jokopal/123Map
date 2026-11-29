package app.map123.feature.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerStyleTest {
    private val xyz = MapSource("u1", "Citra", SourceKind.XYZ, "https://{s}.example.org/t/{z}/{x}/{y}.jpg", "© Contoh", maxZoom = 18)
    private val mb = MapSource("f1", "Peta desa", SourceKind.MBTILES, "/data/maps/a.mbtiles")
    private val pm = MapSource("f2", "Foto udara", SourceKind.PMTILES, "/data/maps/b.pmtiles", "© Desa")

    private fun style(l: MapLayers) = JSONObject(LayerStyle.build(l))

    @Test fun tileMath() {
        assertEquals(0, TileMath.lonToX(-180.0, 3))
        assertEquals(7, TileMath.lonToX(180.0, 3))
        assertEquals(TileMath.latToY(85.0511, 3), 0)
        // Jakarta at z=10: tile 815/527 (checked against tile.openstreetmap.org numbering).
        assertEquals(815, TileMath.lonToX(106.8, 10))
        assertEquals(529, TileMath.latToY(-6.2, 10))
        val b = TileMath.tileBounds(10, 815, 529)
        assertTrue(b.west <= 106.8 && 106.8 <= b.east && b.south <= -6.2 && -6.2 <= b.north)
        assertEquals(1023, TileMath.tmsRow(10, 0))
        val r = TileMath.ranges(Bounds(106.7, -6.3, 106.9, -6.1), 10, 12)
        assertEquals(listOf(10, 11, 12), r.map { it.z })
        assertEquals(r.sumOf { it.tiles().count().toLong() }, TileMath.count(r))
        val m = TileMath.tileBboxMercator(0, 0, 0)
        assertEquals(-20037508.34, m[0], 0.01)
        assertEquals(20037508.34, m[3], 0.01)
    }

    @Test fun defaultIsOsmUnderBackground() {
        val s = style(MapLayers())
        assertEquals("background", s.getJSONArray("layers").getJSONObject(0).getString("id"))
        assertEquals(LayerStyle.BASEMAP_LAYER, s.getJSONArray("layers").getJSONObject(1).getString("id"))
        assertEquals("© OpenStreetMap contributors", LayerStyle.attribution(MapLayers()))
    }

    @Test fun noneLeavesOnlyBackground() {
        val s = style(MapLayers(basemapId = MapLayers.NONE_ID))
        assertEquals(1, s.getJSONArray("layers").length())
        assertEquals("", LayerStyle.attribution(MapLayers(basemapId = MapLayers.NONE_ID)))
    }

    @Test fun xyzSubdomainsAndTms() {
        val s = style(MapLayers(listOf(xyz), basemapId = "u1")).getJSONObject("sources").getJSONObject(LayerStyle.BASEMAP_SOURCE)
        val tiles = s.getJSONArray("tiles")
        assertEquals(3, tiles.length())
        assertEquals("https://a.example.org/t/{z}/{x}/{y}.jpg", tiles.getString(0))
        assertEquals(18, s.getInt("maxzoom"))
        assertFalse(s.has("scheme"))
        val tms = xyz.copy(url = "https://ex.org/{z}/{x}/{-y}.png")
        val t = style(MapLayers(listOf(tms), basemapId = "u1")).getJSONObject("sources").getJSONObject(LayerStyle.BASEMAP_SOURCE)
        assertEquals("tms", t.getString("scheme"))
        assertEquals("https://ex.org/{z}/{x}/{y}.png", t.getJSONArray("tiles").getString(0))
        assertEquals("https://ex.org/3/2/2.png", LayerStyle.tileUrl(tms, Tile(3, 2, 5)))
    }

    @Test fun filesUseMapLibreSchemes() {
        val l = MapLayers(listOf(mb), basemapId = "f1", overlays = listOf(OverlayLayer(pm, 0.4f, visible = false)))
        val s = style(l)
        assertEquals("mbtiles:///data/maps/a.mbtiles", s.getJSONObject("sources").getJSONObject(LayerStyle.BASEMAP_SOURCE).getString("url"))
        val ov = s.getJSONObject("sources").getJSONObject("ov-f2")
        assertEquals("pmtiles://file:///data/maps/b.pmtiles", ov.getString("url"))
        val layer = s.getJSONArray("layers").getJSONObject(2)
        assertEquals(0.4, layer.getJSONObject("paint").getDouble("raster-opacity"), 1e-6)
        assertEquals("none", layer.getJSONObject("layout").getString("visibility"))
        assertEquals("", LayerStyle.attribution(l)) // hidden overlay does not credit
    }

    @Test fun overlaysDrawInListOrder() {
        val l = MapLayers(overlays = listOf(OverlayLayer(mb), OverlayLayer(pm)))
        val ids = style(l).getJSONArray("layers").let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
        assertEquals(listOf("background", LayerStyle.BASEMAP_LAYER, "ov-layer-f1", "ov-layer-f2"), ids)
        assertEquals("© OpenStreetMap contributors · © Desa", LayerStyle.attribution(l))
    }

    @Test fun structureKeyIgnoresOpacityButNotOrder() {
        val a = MapLayers(overlays = listOf(OverlayLayer(mb), OverlayLayer(pm)))
        assertEquals(LayerStyle.structureKey(a), LayerStyle.structureKey(a.copy(overlays = a.overlays.map { it.copy(opacity = 0.2f, visible = false) })))
        assertNotEquals(LayerStyle.structureKey(a), LayerStyle.structureKey(a.copy(overlays = a.overlays.reversed())))
        assertNotEquals(LayerStyle.structureKey(a), LayerStyle.structureKey(a.copy(basemapId = MapLayers.NONE_ID)))
    }

    @Test fun wmsGetsWhatMapLibreNeeds() {
        val t = LayerStyle.wmsTemplate("https://geo.example.go.id/wms?LAYERS=batas&format=image/jpeg")
        assertTrue(t, t.startsWith("https://geo.example.go.id/wms?LAYERS=batas&format=image/jpeg&"))
        assertTrue(t.contains("SRS=EPSG:3857"))
        assertTrue(t.contains("BBOX={bbox-epsg-3857}"))
        assertFalse("user format kept, not duplicated", t.contains("FORMAT=image/png"))
        assertTrue(LayerStyle.wmsTemplate("https://x/wms?VERSION=1.3.0&LAYERS=a").contains("CRS=EPSG:3857"))
        val wms = MapSource("w", "WMS", SourceKind.WMS, "https://x/wms?LAYERS=a")
        val url = LayerStyle.tileUrl(wms, Tile(0, 0, 0))
        assertTrue(url, url.contains("BBOX=-20037508.342789,-20037508.342789,20037508.342789,20037508.342789"))
    }

    @Test fun wmtsPlaceholdersBecomeXyz() {
        assertEquals(
            "https://x/wmts/layer/GoogleMapsCompatible/{z}/{y}/{x}.png",
            LayerStyle.wmtsTemplate("https://x/wmts/layer/GoogleMapsCompatible/{TileMatrix}/{TileRow}/{TileCol}.png"),
        )
        assertEquals("a?TileMatrix={z}&TileRow={y}&TileCol={x}", LayerStyle.wmtsTemplate("a?TileMatrix={tilematrix}&TileRow={TILEROW}&TileCol={TileCol}"))
    }

    @Test fun jsonRoundTrip() {
        val l = MapLayers(listOf(xyz, mb.copy(bounds = Bounds(106.0, -7.0, 107.0, -6.0))), "f1", listOf(OverlayLayer(pm, 0.5f, false)))
        assertEquals(l, MapLayers.fromJson(l.toJson()))
        assertEquals(MapLayers.OSM, MapLayers(basemapId = "gone").basemap)
    }

    @Test fun osmMayNotBeBulkDownloaded() {
        assertTrue(TileDownloader.isOsmTileServer(MapLayers.OSM))
        assertTrue(TileDownloader.isOsmTileServer(xyz.copy(url = "https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png")))
        assertFalse(TileDownloader.isOsmTileServer(xyz))
        assertThrows(IllegalArgumentException::class.java) { Bounds(10.0, 0.0, 5.0, 1.0) }
    }

    @Test fun everyLabelRangeIsBundled() {
        assertEquals(LayerStyle.GLYPHS, JSONObject(LayerStyle.build(MapLayers())).getString("glyphs"))
        for (range in listOf("0-255", "256-511", "8192-8447")) {
            val file = java.io.File("src/main/assets/" + LayerStyle.GLYPHS.removePrefix("asset://").replace("{fontstack}", "map").replace("{range}", range))
            assertTrue("$file", file.length() > 1000)
        }
    }
}
