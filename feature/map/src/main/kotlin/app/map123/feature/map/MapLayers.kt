package app.map123.feature.map

import org.json.JSONArray
import org.json.JSONObject

enum class SourceKind { OSM, NONE, XYZ, WMS, WMTS, MBTILES, PMTILES;

    val isOnline get() = this == OSM || this == XYZ || this == WMS || this == WMTS
    val isFile get() = this == MBTILES || this == PMTILES

    /** Bulk download is only offered for user-added sources (OSM tile policy forbids it, D-4). */
    val canDownload get() = this == XYZ || this == WMS || this == WMTS
}

/** A tile source: an online template or an absolute path to an MBTiles/PMTiles file. */
data class MapSource(
    val id: String,
    val name: String,
    val kind: SourceKind,
    val url: String = "",
    val attribution: String = "",
    val minZoom: Int = 0,
    val maxZoom: Int = 19,
    val tileSize: Int = 256,
    val bounds: Bounds? = null,
)

/** Raster overlay drawn above the basemap. */
data class OverlayLayer(val source: MapSource, val opacity: Float = 1f, val visible: Boolean = true)

/**
 * What the map shows: one basemap picked from [sources] (built-ins + user sources) and overlays,
 * drawn in list order (last = top). [vectors] lie above all raster overlays.
 */
data class MapLayers(
    val userSources: List<MapSource> = emptyList(),
    val basemapId: String = OSM_ID,
    val overlays: List<OverlayLayer> = emptyList(),
    val vectors: List<VectorOverlay> = emptyList(),
) {
    val sources: List<MapSource> get() = BUILT_IN + userSources
    val basemap: MapSource get() = sources.firstOrNull { it.id == basemapId } ?: BUILT_IN.first()

    fun toJson(): String = JSONObject()
        .put("version", 1)
        .put("basemap", basemapId)
        .put("sources", JSONArray().apply { userSources.forEach { put(it.toJson()) } })
        .put(
            "overlays",
            JSONArray().apply {
                overlays.forEach { put(JSONObject().put("source", it.source.toJson()).put("opacity", it.opacity.toDouble()).put("visible", it.visible)) }
            },
        )
        .put("vectors", JSONArray().apply { vectors.forEach { put(it.toJson()) } })
        .toString(2)

    companion object {
        const val OSM_ID = "osm"
        const val NONE_ID = "none"
        val OSM = MapSource(
            OSM_ID, "OpenStreetMap", SourceKind.OSM, "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
            "© OpenStreetMap contributors", maxZoom = 19,
        )
        val NONE = MapSource(NONE_ID, "", SourceKind.NONE)
        val BUILT_IN = listOf(OSM, NONE)

        fun fromJson(text: String): MapLayers {
            val o = JSONObject(text)
            val sources = o.optJSONArray("sources")?.let { a -> (0 until a.length()).map { sourceFromJson(a.getJSONObject(it)) } }.orEmpty()
            val overlays = o.optJSONArray("overlays")?.let { a ->
                (0 until a.length()).map {
                    val ov = a.getJSONObject(it)
                    OverlayLayer(sourceFromJson(ov.getJSONObject("source")), ov.optDouble("opacity", 1.0).toFloat(), ov.optBoolean("visible", true))
                }
            }.orEmpty()
            // Absent in files written before vector overlays; one unreadable entry must not lose the rest.
            val vectors = o.optJSONArray("vectors")?.let { a ->
                (0 until a.length()).mapNotNull { runCatching { VectorOverlay.fromJson(a.getJSONObject(it)) }.getOrNull() }
            }.orEmpty()
            return MapLayers(sources, o.optString("basemap", OSM_ID), overlays, vectors)
        }

        private fun MapSource.toJson() = JSONObject()
            .put("id", id).put("name", name).put("kind", kind.name).put("url", url).put("attribution", attribution)
            .put("minZoom", minZoom).put("maxZoom", maxZoom).put("tileSize", tileSize)
            .apply { bounds?.let { put("bounds", it.toCsv()) } }

        private fun sourceFromJson(o: JSONObject) = MapSource(
            id = o.getString("id"),
            name = o.optString("name"),
            kind = SourceKind.valueOf(o.getString("kind")),
            url = o.optString("url"),
            attribution = o.optString("attribution"),
            minZoom = o.optInt("minZoom", 0),
            maxZoom = o.optInt("maxZoom", 19),
            tileSize = o.optInt("tileSize", 256),
            bounds = Bounds.parseCsv(o.optString("bounds", "")),
        )
    }
}
