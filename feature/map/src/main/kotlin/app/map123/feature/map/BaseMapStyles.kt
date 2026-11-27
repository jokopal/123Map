package app.map123.feature.map

import org.json.JSONArray
import org.json.JSONObject

object BaseMapStyles {
    fun osmRaster(): String = JSONObject()
        .put("version", 8)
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
