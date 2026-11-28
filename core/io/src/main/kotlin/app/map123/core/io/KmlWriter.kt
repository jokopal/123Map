package app.map123.core.io

import app.map123.core.model.GeometryType
import app.map123.core.model.Vertex
import java.io.Writer

/**
 * KML 2.2: one Folder per table, one shared Style per layer from the layer colours (tracks: one style per track),
 * attribute values and vertex metadata in ExtendedData. With [mediaHref] (KMZ), photos are shown in the
 * description. Coordinates are 2D (clamped to ground); heights stay in ExtendedData. Rows without a complete
 * geometry are skipped.
 */
internal object KmlWriter {
    fun write(projectName: String, tables: List<ExportTable>, out: Writer, mediaHref: ((MediaRef) -> String)? = null) {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.write("<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n")
        out.write("<name>${xml(projectName)}</name>\n")
        tables.forEachIndexed { ti, t ->
            val layer = t.layer
            if (layer != null) out.write(style("s$ti", layer.color, layer.fillColor, layer.lineWidth))
            else t.rowColors.forEachIndexed { ri, c -> out.write(style("s${ti}_$ri", c, c, 3f)) }
        }
        tables.forEachIndexed { ti, t ->
            out.write("<Folder><name>${xml(t.name)}</name>\n")
            t.rows.forEachIndexed { ri, row ->
                val g = t.geometry(row) ?: return@forEachIndexed
                out.write("<Placemark><name>${xml(row.name)}</name>")
                description(row, mediaHref)?.let { out.write("<description>${cdata(it)}</description>") }
                out.write("<styleUrl>#${if (t.layer != null) "s$ti" else "s${ti}_$ri"}</styleUrl>")
                out.write("<ExtendedData>")
                t.columns.zip(row.values).forEach { (c, v) ->
                    if (v != null && c.name != "name") out.write("<Data name=\"${xml(c.name)}\"><value>${xml(text(v))}</value></Data>")
                }
                out.write("</ExtendedData>")
                out.write(geometry(t.geometryType, g))
                out.write("</Placemark>\n")
            }
            out.write("</Folder>\n")
        }
        out.write("</Document></kml>\n")
    }

    private fun description(row: ExportRow, mediaHref: ((MediaRef) -> String)?): String? {
        val parts = ArrayList<String>()
        if (row.remarks.isNotEmpty()) parts += xml(row.remarks)
        if (mediaHref != null) row.media.filter { it.isPhoto }.forEach { parts += "<img src=\"${xml(mediaHref(it))}\" width=\"400\"/>" }
        return if (parts.isEmpty()) null else parts.joinToString("<br/>")
    }

    private fun cdata(s: String) = "<![CDATA[" + s.replace("]]>", "]]]]><![CDATA[>") + "]]>"

    private fun style(id: String, color: Int, fill: Int, width: Float) =
        "<Style id=\"$id\"><IconStyle><color>${kmlColor(color)}</color></IconStyle>" +
            "<LineStyle><color>${kmlColor(color)}</color><width>${plain(width.toDouble())}</width></LineStyle>" +
            "<PolyStyle><color>${kmlColor(fill)}</color></PolyStyle></Style>\n"

    /** Android ARGB to KML aabbggrr. */
    fun kmlColor(argb: Int): String {
        val a = (argb ushr 24) and 0xFF
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return String.format(java.util.Locale.ROOT, "%02x%02x%02x%02x", a, b, g, r)
    }

    private fun geometry(type: GeometryType, g: List<Vertex>): String {
        fun coords(vs: List<Vertex>) = vs.joinToString(" ") { "${plain(it.lon)},${plain(it.lat)}" }
        return when (type) {
            GeometryType.POINT -> "<Point><coordinates>${coords(g)}</coordinates></Point>"
            GeometryType.LINE -> "<LineString><tessellate>1</tessellate><coordinates>${coords(g)}</coordinates></LineString>"
            GeometryType.POLYGON -> {
                val ring = if (signedArea(g) < 0) g.reversed() else g // KML: counterclockwise outer ring
                "<Polygon><tessellate>1</tessellate><outerBoundaryIs><LinearRing><coordinates>${coords(ring + ring.first())}" +
                    "</coordinates></LinearRing></outerBoundaryIs></Polygon>"
            }
        }
    }
}
