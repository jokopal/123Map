package app.map123.core.io

import app.map123.core.geo.Crs
import app.map123.core.model.GeometryType
import app.map123.core.model.Vertex
import app.map123.core.storage.WGS84_SRS_ID
import java.io.Writer
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * CSV (RFC 4180, UTF-8 with BOM so spreadsheets detect the encoding, CRLF). Points have lat/lon/height columns from
 * the vertex metadata; lines and polygons get a WKT column (lon lat order, WGS84), which GDAL reads as geometry.
 * For another target CRS, e.g. EPSG:32748, columns x_32748 and y_32748 or wkt_32748 follow (easting or longitude first).
 */
internal object CsvWriter {
    fun write(table: ExportTable, out: Writer) {
        out.write("\uFEFF")
        val wkt = table.geometryType != GeometryType.POINT
        val used = table.columns.mapTo(mutableSetOf("wkt")) { it.name.lowercase() }
        val projected = when {
            table.epsg == WGS84_SRS_ID -> emptyList()
            wkt -> listOf("wkt_${table.epsg}")
            else -> listOf("x_${table.epsg}", "y_${table.epsg}")
        }.map { uniqueIn(it, used) }
        val header = table.columns.map { it.name } + (if (wkt) listOf("WKT") else emptyList()) + projected
        out.write(header.joinToString(",") { field(it) } + "\r\n")
        for (row in table.rows) {
            val geometry = table.geometry(row)
            val cells = row.values.map { text(it) } + (if (wkt) listOf(wkt(table.geometryType, geometry)) else emptyList()) + when {
                projected.isEmpty() -> emptyList()
                wkt -> listOf(wkt(table.geometryType, geometry) { xy(table, it).joinToString(" ") })
                else -> geometry?.let { xy(table, it[0]) } ?: listOf("", "")
            }
            out.write(cells.joinToString(",") { field(it) } + "\r\n")
        }
    }

    private fun field(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    /** Text of x and y in the target CRS: 0.1 mm, or 9 decimals of a degree. */
    private fun xy(table: ExportTable, v: Vertex): List<String> {
        val decimals = if (Crs.byEpsg(table.epsg)!!.geographic) 9 else 4
        return table.xy(v).let { listOf(it.x, it.y) }.map { BigDecimal(it).setScale(decimals, RoundingMode.HALF_EVEN).toPlainString() }
    }

    fun wkt(type: GeometryType, g: List<Vertex>?, position: (Vertex) -> String = { "${plain(it.lon)} ${plain(it.lat)}" }): String {
        if (g == null) return ""
        fun coords(vs: List<Vertex>) = vs.joinToString(", ", transform = position)
        return when (type) {
            GeometryType.POINT -> "POINT (${coords(g)})"
            GeometryType.LINE -> "LINESTRING (${coords(g)})"
            GeometryType.POLYGON -> "POLYGON ((${coords(g + g.first())}))"
        }
    }
}
