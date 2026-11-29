package app.map123.core.io.imports

import app.map123.core.geo.CrsRegistry
import app.map123.core.model.GeometryType
import java.io.File

/**
 * GPX 1.0/1.1: waypoints, routes and tracks as layers, extension elements as fields. Files 123Map wrote go back to
 * their original layers and polygons. Per-point data of tracks other than the height is not kept.
 */
internal class GpxReader(private val ctx: ImportContext) {
    private class Group(val name: String, val type: GeometryType) {
        val features = ArrayList<RawFeature>()
    }

    /** Key: kind of element, or "layer:<name>" for own exports. */
    private val groups = LinkedHashMap<String, Group>()
    private var own = false

    fun read(file: File, baseName: String): List<RawLayer> {
        XmlStream(file, ctx).use { xml ->
            if (!xml.nextChild()) corrupt("empty XML")
            if (xml.name != "gpx") corrupt("not a GPX file")
            own = xml.attribute("creator") == "123Map"
            while (xml.nextChild()) when (xml.name) {
                "wpt" -> waypoint(xml.node())
                "rte" -> xml.node().let { line(it, "routes", listOf(it.children.filter { p -> p.name == "rtept" })) }
                "trk" -> xml.node().let { n ->
                    line(n, "tracks", n.children.filter { it.name == "trkseg" }.map { s -> s.children.filter { p -> p.name == "trkpt" } })
                }
                else -> xml.skip()
            }
        }
        val several = groups.size > 1
        return groups.values.map { g ->
            val name = if (g.name in KINDS) (if (several) "${baseName}_${g.name}" else baseName) else g.name
            RawLayer(name, CrsWkt.Known(CrsRegistry.WGS84), g.features, geometryType = g.type)
        }
    }

    private fun waypoint(n: XmlNode) {
        val ext = extensions(n)
        group(ext, "waypoints", GeometryType.POINT).features += rawFeature(ctx, values(n, ext), listOf(ImportedGeometry.Points(listOf(point(n)))))
    }

    private fun line(n: XmlNode, kind: String, segments: List<List<XmlNode>>) {
        val ext = extensions(n)
        val polygon = own && ext.any { it.first == "geometry" && it.second == GeometryType.POLYGON.name }
        val lines = segments.filter { it.isNotEmpty() }.map { s -> s.map { point(it) } }
        val geometry = when {
            lines.isEmpty() -> null
            polygon -> ImportedGeometry.Polygons(lines.map { listOf(it) })
            else -> ImportedGeometry.Lines(lines)
        }
        val values = ArrayList(values(n, ext))
        // A track has no time of its own: its first point tells when it started.
        if (!own) segments.firstOrNull { it.isNotEmpty() }?.first()?.childText("time")?.let { values += "time" to it }
        group(ext, kind, if (polygon) GeometryType.POLYGON else GeometryType.LINE).features += rawFeature(ctx, values, listOfNotNull(geometry))
    }

    private fun group(ext: List<Pair<String, String>>, kind: String, type: GeometryType): Group {
        val layer = if (own) ext.firstOrNull { it.first == "layer" }?.second?.ifBlank { null } else null
        val key = if (layer == null) kind else "layer:$type:$layer"
        if (groups.size >= ctx.limits.maxLayers && key !in groups) tooLarge("layers")
        return groups.getOrPut(key) { Group(layer ?: kind, type) }
    }

    private fun point(n: XmlNode): ImportedPoint {
        ctx.meter.vertices(1)
        return ImportedPoint(number(n.attributes["lat"]), number(n.attributes["lon"]), n.childText("ele")?.let { number(it) }?.takeIf { it.isFinite() })
    }

    private fun number(text: String?): Double = text?.trim()?.replace(',', '.')?.toDoubleOrNull() ?: Double.NaN

    private fun values(n: XmlNode, ext: List<Pair<String, String>>): List<Pair<String, String?>> {
        val out = ArrayList<Pair<String, String?>>()
        out += "name" to n.childText("name")
        out += "remarks" to n.childText("desc")
        for (tag in if (own) OWN_FIELDS else FIELDS) n.childText(tag)?.let { out += tag to it }
        ext.filterTo(out) { !own || it.first !in OWN_SKIPPED }
        return out
    }

    /** Elements with text inside <extensions>, at any depth. */
    private fun extensions(n: XmlNode): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        fun collect(x: XmlNode) {
            for (c in x.children) {
                if (c.children.isEmpty()) c.text.trim().let { if (it.isNotEmpty()) out += c.name to it } else collect(c)
            }
        }
        n.children.filter { it.name == "extensions" }.forEach { collect(it) }
        return out
    }

    private companion object {
        val KINDS = setOf("waypoints", "routes", "tracks")
        val FIELDS = listOf("time", "cmt", "sym", "type", "src", "number", "fix", "sat", "hdop", "vdop", "pdop", "geoidheight")

        /** The extensions of own exports hold everything else more exactly. */
        val OWN_FIELDS = listOf("time")
        val OWN_SKIPPED = setOf("layer", "geometry")
    }
}
