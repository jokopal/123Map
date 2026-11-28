package app.map123.feature.map

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Builds MapLibre style JSON from [MapLayers] and turns user URL templates into tile URLs. */
object LayerStyle {
    const val BASEMAP_SOURCE = "basemap"
    const val BASEMAP_LAYER = "basemap-raster"
    private const val BACKGROUND = "#EDEAE2"
    private val SUBDOMAINS = listOf("a", "b", "c")

    fun overlaySourceId(o: OverlayLayer) = "ov-${o.source.id}"
    fun overlayLayerId(o: OverlayLayer) = "ov-layer-${o.source.id}"

    fun build(layers: MapLayers, includeCamera: Boolean = true): String {
        val sources = JSONObject()
        val styleLayers = JSONArray().put(
            JSONObject().put("id", "background").put("type", "background").put("paint", JSONObject().put("background-color", BACKGROUND)),
        )
        val base = layers.basemap
        if (base.kind != SourceKind.NONE) {
            sources.put(BASEMAP_SOURCE, sourceJson(base))
            styleLayers.put(JSONObject().put("id", BASEMAP_LAYER).put("type", "raster").put("source", BASEMAP_SOURCE))
        }
        for (o in layers.overlays) {
            sources.put(overlaySourceId(o), sourceJson(o.source))
            styleLayers.put(
                JSONObject().put("id", overlayLayerId(o)).put("type", "raster").put("source", overlaySourceId(o))
                    .put("paint", JSONObject().put("raster-opacity", o.opacity.toDouble()))
                    .put("layout", JSONObject().put("visibility", if (o.visible) "visible" else "none")),
            )
        }
        return JSONObject().put("version", 8).apply {
            if (includeCamera) {
                put("center", JSONArray().put(BaseMapStyles.DEFAULT_LON).put(BaseMapStyles.DEFAULT_LAT))
                put("zoom", BaseMapStyles.DEFAULT_ZOOM)
            }
        }.put("sources", sources).put("layers", styleLayers).toString()
    }

    /** Changes to this key need a style rebuild; anything else (opacity, visibility) is applied at runtime. */
    fun structureKey(layers: MapLayers): String =
        (listOf(layers.basemap) + layers.overlays.map { it.source }).joinToString("|") { "${it.id}:${it.kind}:${it.url}" }

    fun attribution(layers: MapLayers): String =
        (listOf(layers.basemap.attribution) + layers.overlays.filter { it.visible }.map { it.source.attribution })
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" · ")

    private fun sourceJson(s: MapSource): JSONObject {
        val o = JSONObject().put("type", "raster").put("tileSize", s.tileSize)
        when (s.kind) {
            SourceKind.MBTILES -> return o.put("url", "mbtiles://${s.url}")
            SourceKind.PMTILES -> return o.put("url", "pmtiles://file://${s.url}")
            SourceKind.NONE -> error("no source for NONE")
            else -> Unit
        }
        val template = onlineTemplate(s)
        o.put("tiles", JSONArray(expandSubdomains(template.replace("{-y}", "{y}"))))
        if (template.contains("{-y}")) o.put("scheme", "tms")
        o.put("minzoom", s.minZoom).put("maxzoom", s.maxZoom)
        if (s.attribution.isNotBlank()) o.put("attribution", s.attribution)
        s.bounds?.let { o.put("bounds", JSONArray().put(it.west).put(it.south).put(it.east).put(it.north)) }
        return o
    }

    /** The template in MapLibre's own placeholders ({z}{x}{y}, {-y}, {s}, {bbox-epsg-3857}). */
    fun onlineTemplate(s: MapSource): String = when (s.kind) {
        SourceKind.WMS -> wmsTemplate(s.url, s.tileSize)
        SourceKind.WMTS -> wmtsTemplate(s.url)
        else -> s.url
    }

    fun expandSubdomains(template: String): List<String> =
        if (template.contains("{s}")) SUBDOMAINS.map { template.replace("{s}", it) } else listOf(template)

    /** Concrete URL of one tile, for the downloader. */
    fun tileUrl(s: MapSource, t: Tile): String {
        val template = expandSubdomains(onlineTemplate(s)).let { it[(t.x + t.y) % it.size] }
        val bbox = TileMath.tileBboxMercator(t.z, t.x, t.y).joinToString(",") { String.format(Locale.ROOT, "%.6f", it) }
        return template
            .replace("{z}", t.z.toString())
            .replace("{x}", t.x.toString())
            .replace("{-y}", TileMath.tmsRow(t.z, t.y).toString())
            .replace("{y}", t.y.toString())
            .replace("{bbox-epsg-3857}", bbox)
    }

    /** WMS GetMap: keeps what the user typed (LAYERS, STYLES, FORMAT…) and fills in what MapLibre needs. */
    fun wmsTemplate(url: String, tileSize: Int = 256): String {
        val (base, query) = url.split('?', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val params = query.split('&').filter { it.isNotBlank() }.toMutableList()
        fun has(key: String) = params.any { it.substringBefore('=').equals(key, ignoreCase = true) }
        val version = params.firstOrNull { it.substringBefore('=').equals("VERSION", true) }?.substringAfter('=') ?: "1.1.1"
        val defaults = listOf(
            "SERVICE" to "WMS", "REQUEST" to "GetMap", "VERSION" to version, "STYLES" to "", "FORMAT" to "image/png",
            "TRANSPARENT" to "true", "WIDTH" to "$tileSize", "HEIGHT" to "$tileSize",
            (if (version.startsWith("1.3")) "CRS" else "SRS") to "EPSG:3857", "BBOX" to "{bbox-epsg-3857}",
        )
        for ((k, v) in defaults) if (!has(k)) params += "$k=$v"
        return "$base?${params.joinToString("&")}"
    }

    /** WMTS GoogleMapsCompatible: TileMatrix = z, TileRow = y, TileCol = x. */
    fun wmtsTemplate(url: String): String = url
        .replace(Regex("\\{TileMatrix}", RegexOption.IGNORE_CASE), "{z}")
        .replace(Regex("\\{TileRow}", RegexOption.IGNORE_CASE), "{y}")
        .replace(Regex("\\{TileCol}", RegexOption.IGNORE_CASE), "{x}")
}
