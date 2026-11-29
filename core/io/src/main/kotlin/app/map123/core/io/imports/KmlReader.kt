package app.map123.core.io.imports

import app.map123.core.geo.CrsRegistry
import app.map123.core.model.GeometryType
import java.io.File

/**
 * KML 2.2/2.3 and KMZ. Folders become layers; style colours give the layer colour; ExtendedData gives the fields;
 * descriptions become plain-text remarks. Always WGS84.
 */
internal class KmlReader(private val ctx: ImportContext) {
    private class Group(val name: String) {
        val features = ArrayList<RawFeature>()
        val styles = LinkedHashMap<GeometryType, StyleRef>()
    }

    /** Colours of a Style, or a reference to one that may come later in the file. */
    private class StyleRef(val inline: Colors?, val url: String?)
    private class Colors(val icon: Int?, val line: Int?, val poly: Int?) {
        fun of(kind: GeometryType) = when (kind) {
            GeometryType.POINT -> icon
            GeometryType.LINE -> line
            GeometryType.POLYGON -> line ?: poly
        }
    }

    private val groups = ArrayList<Group>()
    private val styles = HashMap<String, Colors>()
    private val styleMaps = HashMap<String, StyleRef>()
    private val textFields = HashSet<String>()
    private val iconPaths = HashSet<String>()

    fun readKmz(file: File, baseName: String): List<RawLayer> = ZipArchive(file, ctx.limits).use { zip ->
        val documents = zip.entries.filter { it.extension == "kml" }
        val main = documents.minWithOrNull(compareBy({ e -> e.path.count { it == '/' } }, { it.fileName.lowercase() != "doc.kml" }))
            ?: corrupt("KMZ without KML")
        ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, documents.size - 1, "KML")
        TempDir().use { tmp ->
            val kml = tmp.file("kml")
            zip.extract(main, kml)
            val layers = read(kml, baseName)
            // Photos and sounds are not imported yet; icons of styles are not the user's media.
            val media = zip.entries.count { it.extension in MEDIA && it.path.removePrefix("./") !in iconPaths }
            ctx.warnings.add(ImportWarningKind.MEDIA_MISSING, media)
            layers
        }
    }

    fun read(file: File, baseName: String): List<RawLayer> {
        XmlStream(file, ctx).use { xml ->
            if (!xml.nextChild()) corrupt("empty XML")
            // A bare Document, Folder or Placemark without <kml> is accepted.
            if (xml.name == "kml") container(xml, null) else element(xml, null)
            while (xml.nextChild()) xml.skip()
        }
        val merged = if (groups.size > MAX_FOLDERS) {
            listOf(Group(baseName).also { all -> groups.forEach { g -> all.features += g.features; g.styles.forEach { (k, v) -> all.styles.putIfAbsent(k, v) } } })
        } else {
            groups
        }
        return merged.map { g ->
            val colors = g.styles.mapNotNull { (kind, ref) -> resolve(ref, 0)?.of(kind)?.let { kind to it } }.toMap()
            RawLayer(g.name.ifBlank { baseName }, CrsWkt.Known(CrsRegistry.WGS84), g.features, colors = colors, textFields = textFields)
        }
    }

    /** Children of the current element; placemarks found directly in it form one group. */
    private fun container(xml: XmlStream, name: String?) {
        val scope = Scope(name)
        while (xml.nextChild()) element(xml, scope)
    }

    private class Scope(var name: String?, var group: Group? = null)

    private fun element(xml: XmlStream, scope: Scope?) {
        when (xml.name) {
            "Document", "Folder" -> container(xml, null)
            "name" -> xml.text().let { if (scope != null && scope.name == null) scope.name = it }
            "Placemark" -> {
                val s = scope ?: Scope(null)
                val group = s.group ?: Group(s.name.orEmpty()).also { s.group = it; groups += it }
                placemark(xml.node(), group)
            }
            "Style" -> xml.node().let { n -> n.attributes["id"]?.let { styles[it] = colors(n) } }
            "StyleMap" -> xml.node().let { n -> n.attributes["id"]?.let { id -> styleMap(n)?.let { styleMaps[id] = it } } }
            "Schema" -> xml.node().children.filter { it.name == "SimpleField" }.forEach { f ->
                if (f.attributes["type"] == "string") f.attributes["name"]?.let { textFields += it.trim() }
            }
            "NetworkLink", "GroundOverlay", "ScreenOverlay", "PhotoOverlay", "Tour" -> {
                ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, xml.name)
                xml.skip()
            }
            else -> xml.skip()
        }
    }

    private fun placemark(n: XmlNode, group: Group) {
        val geometries = ArrayList<ImportedGeometry>()
        var style: StyleRef? = null
        val values = ArrayList<Pair<String, String?>>()
        n.childText("name")?.let { values += "name" to it }
        for (c in n.children) when (c.name) {
            "ExtendedData" -> extendedData(c, values)
            "Style" -> style = StyleRef(colors(c), null)
            "StyleMap" -> style = styleMap(c)
            "styleUrl" -> if (style == null) style = StyleRef(null, c.text.trim())
            "TimeStamp" -> c.childText("when")?.let { values += "time" to it }
            "TimeSpan" -> {
                c.childText("begin")?.let { values += "begin" to it }
                c.childText("end")?.let { values += "end" to it }
            }
            else -> geometry(c, geometries)
        }
        // Own exports repeat the remarks as a field, unescaped: that one wins over the HTML description.
        if (values.none { (k, v) -> k == "remarks" && !v.isNullOrEmpty() }) {
            n.childText("description")?.let { values += "remarks" to HtmlText.plain(it) }
        }
        val feature = rawFeature(ctx, values.distinct(), geometries)
        group.features += feature
        if (style != null) geometries.forEach { g -> group.styles.putIfAbsent(g.kind(), style) }
    }

    private fun extendedData(n: XmlNode, out: MutableList<Pair<String, String?>>) {
        for (c in n.children) when (c.name) {
            "Data" -> c.attributes["name"]?.let { out += it.trim().ifEmpty { "field" } to c.childText("value") }
            "SchemaData" -> c.children.forEach { d ->
                if (d.name == "SimpleData") d.attributes["name"]?.let { out += it.trim().ifEmpty { "field" } to d.text.trim() }
            }
            else -> if (c.children.isEmpty()) out += c.name to c.text.trim()
        }
    }

    private fun geometry(n: XmlNode, out: MutableList<ImportedGeometry>) {
        when (n.name) {
            "Point" -> coordinates(n).let { if (it.isNotEmpty()) out += ImportedGeometry.Points(it.take(1)) }
            "LineString", "LinearRing" -> coordinates(n).let { if (it.isNotEmpty()) out += ImportedGeometry.Lines(listOf(it)) }
            "Polygon" -> {
                val outer = n.children.filter { it.name == "outerBoundaryIs" }.flatMap { it.children }.firstOrNull { it.name == "LinearRing" }
                val inner = n.children.filter { it.name == "innerBoundaryIs" }.flatMap { it.children }.filter { it.name == "LinearRing" }
                val rings = listOfNotNull(outer).plus(if (outer != null) inner else emptyList()).map { ring(it, n) }
                if (rings.isNotEmpty() && rings[0].isNotEmpty()) out += ImportedGeometry.Polygons(listOf(rings))
            }
            "MultiGeometry" -> n.children.forEach { geometry(it, out) }
            "Track" -> track(n).let { if (it.isNotEmpty()) out += ImportedGeometry.Lines(listOf(it)) }
            "MultiTrack" -> n.children.filter { it.name == "Track" }.map { track(it) }.filter { it.isNotEmpty() }
                .let { if (it.isNotEmpty()) out += ImportedGeometry.Lines(it) }
            "Model" -> ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "Model")
        }
    }

    private fun ring(ring: XmlNode, polygon: XmlNode) = coordinates(ring, polygon.childText("altitudeMode"))

    private fun coordinates(n: XmlNode, mode: String? = n.childText("altitudeMode")): List<ImportedPoint> {
        val points = KmlCoordinates.parse(n.child("coordinates")?.text.orEmpty(), ctx.meter)
        return heights(points, mode)
    }

    private fun track(n: XmlNode): List<ImportedPoint> {
        val points = n.children.filter { it.name == "coord" }.flatMap { c ->
            KmlCoordinates.parse(c.text.trim().split(Regex("\\s+")).joinToString(","), ctx.meter)
        }
        return heights(points, n.childText("altitudeMode"))
    }

    /** Unless the file says the altitude is meant, all-zero altitudes are only the usual filler. */
    private fun heights(points: List<ImportedPoint>, mode: String?): List<ImportedPoint> =
        if (mode != "absolute" && points.any { it.height != null } && points.all { it.height == null || it.height == 0.0 }) {
            points.map { it.copy(height = null) }
        } else {
            points
        }

    // ---- styles ----

    private fun colors(style: XmlNode): Colors {
        style.child("IconStyle")?.child("Icon")?.childText("href")?.let { iconPaths += it.removePrefix("./") }
        fun color(tag: String) = style.child(tag)?.childText("color")?.let { argb(it) }
        return Colors(color("IconStyle"), color("LineStyle"), color("PolyStyle"))
    }

    private fun styleMap(n: XmlNode): StyleRef? {
        val pairs = n.children.filter { it.name == "Pair" }
        val normal = pairs.firstOrNull { it.childText("key") == "normal" } ?: pairs.firstOrNull() ?: return null
        return StyleRef(normal.child("Style")?.let { colors(it) }, normal.childText("styleUrl"))
    }

    private fun resolve(ref: StyleRef, depth: Int): Colors? {
        ref.inline?.let { return it }
        val id = ref.url?.substringAfterLast('#')?.trim() ?: return null
        styles[id]?.let { return it }
        val next = styleMaps[id]
        return if (next != null && depth < 5) resolve(next, depth + 1) else null
    }

    /** aabbggrr to ARGB. */
    private fun argb(text: String): Int? {
        val v = text.removePrefix("#").takeIf { it.length == 8 }?.toLongOrNull(16)?.toInt() ?: return null
        return (v and 0xFF00FF00.toInt()) or ((v and 0xFF) shl 16) or ((v ushr 16) and 0xFF)
    }

    private companion object {
        const val MAX_FOLDERS = 50
        val MEDIA = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "mp3", "m4a", "wav", "amr", "ogg", "aac", "mp4", "3gp", "mov", "avi")
    }
}

/** KML coordinate text: "lon,lat[,alt]" tuples; blanks around commas are tolerated. */
internal object KmlCoordinates {
    fun parse(text: String, meter: Meter): List<ImportedPoint> {
        val out = ArrayList<ImportedPoint>()
        var i = 0
        val tuple = DoubleArray(3)
        while (true) {
            var n = 0
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) return out
            while (true) {
                val start = i
                while (i < text.length && text[i] != ',' && !text[i].isWhitespace()) i++
                if (n < 3) tuple[n] = text.substring(start, i).toDoubleOrNull() ?: Double.NaN
                n++
                // A comma, possibly between blanks, continues the tuple.
                var j = i
                while (j < text.length && text[j].isWhitespace()) j++
                if (j < text.length && text[j] == ',') {
                    j++
                    while (j < text.length && text[j].isWhitespace()) j++
                    i = j
                } else {
                    break
                }
            }
            meter.vertices(1)
            out += ImportedPoint(
                lat = if (n >= 2) tuple[1] else Double.NaN,
                lon = tuple[0],
                height = if (n >= 3) tuple[2].takeIf { it.isFinite() } else null,
            )
        }
    }
}
