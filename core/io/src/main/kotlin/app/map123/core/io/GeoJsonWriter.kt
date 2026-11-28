package app.map123.core.io

import app.map123.core.model.GeometryType
import app.map123.core.model.Vertex
import java.io.Writer
import java.util.Locale

/**
 * GeoJSON (RFC 7946): one FeatureCollection per table, WGS84 lon/lat, 2D. Lines and polygons also carry a
 * "vertices" property: the per-vertex GNSS metadata (C-07). Incomplete geometries are written as null.
 */
internal object GeoJsonWriter {
    fun write(table: ExportTable, out: Writer) {
        out.write("{\"type\":\"FeatureCollection\",\"name\":")
        out.write(json(table.name))
        out.write(",\"features\":[")
        val verticesKey = uniqueIn("vertices", table.columns.map { it.name.lowercase() }.toMutableSet())
        table.rows.forEachIndexed { i, row ->
            if (i > 0) out.write(",")
            out.write("\n{\"type\":\"Feature\",\"geometry\":")
            out.write(geometry(table.geometryType, table.geometry(row)))
            out.write(",\"properties\":{")
            out.write(table.columns.zip(row.values).joinToString(",") { (c, v) -> json(c.name) + ":" + json(v) })
            if (table.geometryType != GeometryType.POINT) {
                out.write(",${json(verticesKey)}:[")
                out.write(row.vertices.joinToString(",") { v -> vertexObject(v) })
                out.write("]")
            }
            out.write("}}")
        }
        out.write("\n]}\n")
    }

    private fun vertexObject(v: Vertex): String =
        VERTEX_COLUMNS.zip(vertexValues(v)).joinToString(",", "{", "}") { (c, value) -> json(c.name) + ":" + json(value) }

    private fun geometry(type: GeometryType, vertices: List<Vertex>?): String {
        if (vertices == null) return "null"
        fun pos(v: Vertex) = "[${plain(v.lon)},${plain(v.lat)}]"
        return when (type) {
            GeometryType.POINT -> "{\"type\":\"Point\",\"coordinates\":${pos(vertices[0])}}"
            GeometryType.LINE -> "{\"type\":\"LineString\",\"coordinates\":[${vertices.joinToString(",") { pos(it) }}]}"
            GeometryType.POLYGON -> {
                // RFC 7946: exterior rings are counterclockwise and closed.
                val ring = if (signedArea(vertices) < 0) vertices.reversed() else vertices
                "{\"type\":\"Polygon\",\"coordinates\":[[${(ring + ring.first()).joinToString(",") { pos(it) }}]]}"
            }
        }
    }

    fun json(value: Any?): String = when (value) {
        null -> "null"
        is Double -> plain(value) ?: "null"
        is Number -> value.toString()
        is Boolean -> value.toString()
        else -> buildString {
            append('"')
            for (ch in value.toString()) {
                when {
                    ch == '"' -> append("\\\"")
                    ch == '\\' -> append("\\\\")
                    ch == '\n' -> append("\\n")
                    ch == '\r' -> append("\\r")
                    ch == '\t' -> append("\\t")
                    ch < ' ' -> append(String.format(Locale.ROOT, "\\u%04x", ch.code))
                    else -> append(ch)
                }
            }
            append('"')
        }
    }
}

/** Shoelace area in degrees² (lon = x, lat = y); positive when counterclockwise. Ring given open. */
internal fun signedArea(ring: List<Vertex>): Double {
    var s = 0.0
    for (i in ring.indices) {
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        s += a.lon * b.lat - b.lon * a.lat
    }
    return s / 2
}
