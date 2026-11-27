package app.map123.feature.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseMapStylesTest {
    private val style = JSONObject(BaseMapStyles.osmRaster())

    @Test
    fun osmSourceFollowsTilePolicy() {
        val src = style.getJSONObject("sources").getJSONObject("osm")
        assertEquals("https://tile.openstreetmap.org/{z}/{x}/{y}.png", src.getJSONArray("tiles").getString(0))
        assertEquals(256, src.getInt("tileSize"))
        assertEquals(19, src.getInt("maxzoom"))
        assertTrue(src.getString("attribution").contains("© OpenStreetMap contributors"))
    }

    @Test
    fun backgroundLayerFirstSoOfflineIsNotBlackScreen() {
        val first = style.getJSONArray("layers").getJSONObject(0)
        assertEquals("background", first.getString("type"))
    }
}
