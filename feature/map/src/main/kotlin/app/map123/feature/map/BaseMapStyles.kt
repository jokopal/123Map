package app.map123.feature.map

import org.json.JSONArray
import org.json.JSONObject

object BaseMapStyles {
    /** Default camera: Indonesia. Also written into the style so a style load never resets to the world view. */
    const val DEFAULT_LAT = -2.5
    const val DEFAULT_LON = 118.0
    const val DEFAULT_ZOOM = 4.0

    fun osmRaster(): String = JSONObject()
        .put("version", 8)
        .put("center", JSONArray().put(DEFAULT_LON).put(DEFAULT_LAT))
        .put("zoom", DEFAULT_ZOOM)
        .put(
            "sources",
            JSONObject().put(
                "osm",
                JSONObject()
                    .put("type", "raster")
                    .put("tiles", JSONArray().put("https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
                    .put("tileSize", 256)
                    .put("maxzoom", 19)
                    .put("attribution", "© OpenStreetMap contributors"),
            ),
        )
        .put(
            "layers",
            JSONArray()
                .put(
                    JSONObject()
                        .put("id", "background")
                        .put("type", "background")
                        .put("paint", JSONObject().put("background-color", "#EDEAE2")),
                )
                .put(JSONObject().put("id", "osm-raster").put("type", "raster").put("source", "osm")),
        )
        .toString()
}
