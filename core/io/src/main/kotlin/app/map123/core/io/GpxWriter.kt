package app.map123.core.io

import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.Vertex
import java.io.Writer

/**
 * GPX 1.1: points become wpt, lines, polygons (closed ring) and tracks become trk with one trkseg. Standard
 * elements carry ele (orthometric height), time, geoidheight, fix, sat, hdop, pdop; everything else (exact fix
 * type, accuracies, antenna height, attributes) goes into extensions in the 123Map namespace. Rows without a
 * complete geometry are skipped (GPX has no empty geometry).
 */
internal object GpxWriter {
    const val NS = "urn:123map:gpx:1"

    fun write(projectName: String, tables: List<ExportTable>, out: Writer) {
        out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        out.write(
            "<gpx version=\"1.1\" creator=\"123Map\" xmlns=\"http://www.topografix.com/GPX/1/1\" " +
                "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xmlns:m123=\"$NS\" " +
                "xsi:schemaLocation=\"http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd\">\n",
        )
        out.write("<metadata><name>${xml(projectName)}</name></metadata>\n")
        // GPX orders all wpt before all trk.
        for (t in tables.filter { it.geometryType == GeometryType.POINT }) {
            for (row in t.rows) {
                val v = t.geometry(row)?.single() ?: continue
                out.write("<wpt lat=\"${plain(v.lat)}\" lon=\"${plain(v.lon)}\">")
                out.standard(v, name = row.name, desc = row.remarks, type = t.name)
                out.write("<extensions>")
                out.extension("layer", t.name)
                out.rowExtensions(t, row, skip = setOf("name", "remarks", "lat", "lon"))
                out.write("</extensions></wpt>\n")
            }
        }
        for (t in tables.filter { it.geometryType != GeometryType.POINT }) {
            for (row in t.rows) {
                val g = t.geometry(row) ?: continue
                val points = if (t.geometryType == GeometryType.POLYGON) g + g.first() else g
                out.write("<trk><name>${xml(row.name)}</name>")
                if (row.remarks.isNotEmpty()) out.write("<desc>${xml(row.remarks)}</desc>")
                out.write("<type>${xml(t.name)}</type><extensions>")
                out.extension("layer", t.name)
                out.extension("geometry", t.geometryType.name)
                out.rowExtensions(t, row, skip = setOf("name", "remarks"))
                out.write("</extensions><trkseg>\n")
                for (v in points) {
                    out.write("<trkpt lat=\"${plain(v.lat)}\" lon=\"${plain(v.lon)}\">")
                    out.standard(v, name = null, desc = null, type = null)
                    out.write("<extensions>")
                    VERTEX_COLUMNS.zip(vertexValues(v)).forEach { (c, value) -> if (c.name != "lat" && c.name != "lon") out.extension(c.name, value) }
                    out.write("</extensions></trkpt>\n")
                }
                out.write("</trkseg></trk>\n")
            }
        }
        out.write("</gpx>\n")
    }

    private fun Writer.standard(v: Vertex, name: String?, desc: String?, type: String?) {
        // Element order follows the GPX 1.1 schema (wptType).
        v.orthoHeight?.let { write("<ele>${plain(it)}</ele>") }
        write("<time>${isoTime(v.time)}</time>")
        v.geoidSeparation?.let { write("<geoidheight>${plain(it)}</geoidheight>") }
        if (name != null) write("<name>${xml(name)}</name>")
        if (!desc.isNullOrEmpty()) write("<desc>${xml(desc)}</desc>")
        write("<src>${xml(v.source.name)}</src>")
        if (type != null) write("<type>${xml(type)}</type>")
        gpxFix(v.fixQuality)?.let { write("<fix>$it</fix>") }
        v.satellites?.let { write("<sat>$it</sat>") }
        v.hdop?.let { write("<hdop>${plain(it)}</hdop>") }
        v.pdop?.let { write("<pdop>${plain(it)}</pdop>") }
    }

    private fun Writer.rowExtensions(t: ExportTable, row: ExportRow, skip: Set<String>) {
        t.columns.zip(row.values).forEach { (c, value) -> if (c.name !in skip) extension(c.name, value) }
    }

    private fun Writer.extension(name: String, value: Any?) {
        if (value == null) return
        val tag = "m123:" + xmlName(name)
        write("<$tag>${xml(text(value))}</$tag>")
    }

    /** GPX fixType has no RTK values: RTK float/fixed are differential ("dgps"); the exact type is in extensions. */
    private fun gpxFix(q: FixQuality): String? = when (q) {
        FixQuality.NONE -> "none"
        FixQuality.SINGLE -> "3d"
        FixQuality.DGPS, FixQuality.RTK_FIX, FixQuality.RTK_FLOAT -> "dgps"
        FixQuality.PPS -> "pps"
        FixQuality.ESTIMATED, FixQuality.MANUAL, FixQuality.SIMULATION -> null
    }
}
