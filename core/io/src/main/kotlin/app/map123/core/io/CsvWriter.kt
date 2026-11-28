package app.map123.core.io

import app.map123.core.model.GeometryType
import app.map123.core.model.Vertex
import java.io.Writer

/**
 * CSV (RFC 4180, UTF-8 with BOM so spreadsheets detect the encoding, CRLF). Points have lat/lon/height columns from
 * the vertex metadata; lines and polygons get a WKT column (lon lat order, WGS84), which GDAL reads as geometry.
 */
internal object CsvWriter {
    fun write(table: ExportTable, out: Writer) {
        out.write("\uFEFF")
        val wkt = table.geometryType != GeometryType.POINT
        val header = table.columns.map { it.name } + if (wkt) listOf("WKT") else emptyList()
        out.write(header.joinToString(",") { field(it) } + "\r\n")
        for (row in table.rows) {
            val cells = row.values.map { text(it) } + if (wkt) listOf(wkt(table.geometryType, table.geometry(row))) else emptyList()
            out.write(cells.joinToString(",") { field(it) } + "\r\n")
        }
    }

    private fun field(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun wkt(type: GeometryType, g: List<Vertex>?): String {
        if (g == null) return ""
        fun coords(vs: List<Vertex>) = vs.joinToString(", ") { "${plain(it.lon)} ${plain(it.lat)}" }
        return when (type) {
            GeometryType.POINT -> "POINT (${coords(g)})"
            GeometryType.LINE -> "LINESTRING (${coords(g)})"
            GeometryType.POLYGON -> "POLYGON ((${coords(g + g.first())}))"
        }
    }
}
