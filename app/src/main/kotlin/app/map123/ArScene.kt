package app.map123

import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.core.model.PhotoPoint
import app.map123.core.designsystem.Tokens
import app.map123.feature.collect.CollectState
import app.map123.feature.map.VectorOverlay
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.hypot

/** Something to walk to, standing on the ground in AR. */
internal data class ArPin(val id: String, val name: String, val place: LatLon, val color: Int, val target: StakeTarget)

/** A line lying on the ground in AR; [closed] = a polygon's outline. */
internal data class ArLine(val id: String, val name: String, val points: List<LatLon>, val color: Int, val closed: Boolean) {
    /** The vertices in walking order; an outline comes back to its start. */
    val path: List<LatLon> get() = if (closed && points.size > 2) points + points.first() else points

    fun nearestVertexTarget(here: LatLon?): StakeTarget {
        val i = nearestVertex(points, here)
        return StakeTarget(if (points.size > 1) "$name #${i + 1}" else name, points[i].lat, points[i].lon)
    }
}

internal data class ArScene(val pins: List<ArPin> = emptyList(), val lines: List<ArLine> = emptyList())

/** What AR can show of one imported vector overlay. */
internal data class OverlayShapes(
    val id: String,
    val name: String,
    val color: Int,
    val points: List<Pair<String, LatLon>> = emptyList(),
    val lines: List<Pair<List<LatLon>, Boolean>> = emptyList(),
)

/** Index of the vertex nearest to [here]; the first one when the position is unknown. */
internal fun nearestVertex(points: List<LatLon>, here: LatLon?): Int {
    if (here == null || points.isEmpty()) return 0
    return points.indices.minBy { val p = enu(here, points[it]); hypot(p.e, p.n) }
}

/**
 * The pins and lines around [here] within [rangeM] (plus a margin, so walking does not make things pop in at the
 * edge): visible project layers, tracks, photo points and visible overlays. Pins are nearest first, at most
 * [MAX_PINS]. The line [keep] (being followed) stays whatever its distance.
 */
internal fun arScene(
    state: CollectState,
    photos: List<PhotoPoint>,
    overlays: List<OverlayShapes>,
    here: LatLon,
    rangeM: Double,
    keep: String? = null,
): ArScene {
    val reach = rangeM * 1.2
    val pins = ArrayList<Pair<Double, ArPin>>()
    val lines = ArrayList<ArLine>()
    fun distance(p: LatLon) = enu(here, p).let { hypot(it.e, it.n) }
    fun pin(id: String, name: String, place: LatLon, color: Int, target: StakeTarget) {
        val d = distance(place)
        if (d <= reach) pins += d to ArPin(id, name, place, color, target)
    }
    fun line(l: ArLine) {
        if (l.points.size < 2) return
        val near = l.id == keep || PathFollow(l.path.map { enu(here, it) }).at()?.let { it.offset <= reach } ?: (distance(l.points[0]) <= reach)
        if (near) lines += l
    }

    for (layer in state.layers) {
        if (!layer.visible) continue
        for (f in state.features[layer.meta.uuid].orEmpty()) {
            if (f.meta.deleted) continue
            val vs = f.orderedVertices()
            val name = f.name.ifEmpty { layer.name }
            when (f.geometryType) {
                GeometryType.POINT -> vs.firstOrNull()?.let { v -> pin("f:${f.meta.uuid}", name, LatLon(v.lat, v.lon), layer.color, stakeTarget(layer, f, v)) }
                GeometryType.LINE, GeometryType.POLYGON ->
                    line(ArLine("f:${f.meta.uuid}", name, vs.map { LatLon(it.lat, it.lon) }, layer.color, f.geometryType == GeometryType.POLYGON))
            }
        }
    }
    for (t in state.tracks) {
        if (t.meta.deleted) continue
        line(ArLine("t:${t.meta.uuid}", t.name, t.vertices.filter { !it.meta.deleted }.sortedBy { it.seq }.map { LatLon(it.lat, it.lon) }, t.color, false))
    }
    for (p in photos) {
        if (p.meta.deleted) continue
        val name = p.remarks.ifBlank { p.fileName.substringBeforeLast('.') }
        pin("p:${p.meta.uuid}", name, LatLon(p.location.lat, p.location.lon), Tokens.topBar.toInt(), StakeTarget.of(name, p.location))
    }
    for (o in overlays) {
        o.points.forEachIndexed { i, (name, at) -> pin("o:${o.id}:p$i", name.ifEmpty { o.name }, at, o.color, StakeTarget(name.ifEmpty { o.name }, at.lat, at.lon)) }
        o.lines.forEachIndexed { i, (pts, closed) -> line(ArLine("o:${o.id}:l$i", o.name, pts, o.color, closed)) }
    }
    return ArScene(pins.sortedBy { it.first }.take(MAX_PINS).map { it.second }, lines)
}

/** Reads the WGS84 GeoJSON of an overlay; a file that cannot be read shows nothing rather than failing AR. */
internal fun readOverlayShapes(v: VectorOverlay): OverlayShapes {
    val empty = OverlayShapes(v.id, v.name, v.color)
    return runCatching {
        val root = JSONObject(File(v.path).readText())
        val features = root.optJSONArray("features") ?: JSONArray().put(root)
        val points = ArrayList<Pair<String, LatLon>>()
        val lines = ArrayList<Pair<List<LatLon>, Boolean>>()
        for (i in 0 until features.length()) {
            val f = features.optJSONObject(i) ?: continue
            val g = f.optJSONObject("geometry") ?: continue
            val name = f.optJSONObject("properties")?.optString("name").orEmpty().takeIf { it != "null" }.orEmpty()
            val c = g.optJSONArray("coordinates") ?: continue
            fun pt(a: JSONArray) = LatLon(a.getDouble(1), a.getDouble(0))
            fun ring(a: JSONArray) = (0 until a.length()).map { pt(a.getJSONArray(it)) }
            fun outline(polygon: JSONArray) = ring(polygon.getJSONArray(0)).let { r -> if (r.size > 1 && r.first() == r.last()) r.dropLast(1) else r }
            when (g.optString("type")) {
                "Point" -> points += name to pt(c)
                "MultiPoint" -> for (j in 0 until c.length()) points += name to pt(c.getJSONArray(j))
                "LineString" -> lines += ring(c) to false
                "MultiLineString" -> for (j in 0 until c.length()) lines += ring(c.getJSONArray(j)) to false
                "Polygon" -> lines += outline(c) to true
                "MultiPolygon" -> for (j in 0 until c.length()) lines += outline(c.getJSONArray(j)) to true
            }
        }
        empty.copy(points = points, lines = lines)
    }.getOrDefault(empty)
}
