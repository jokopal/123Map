package app.map123.core.io

import app.map123.core.geo.Crs
import app.map123.core.model.GeometryType
import app.map123.core.storage.WGS84_SRS_ID
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Survey report as PDF (E-05): per layer a table of the features with their coordinates, height, fix, accuracy and
 * attributes. Hand-written PDF 1.4 with the standard fonts (no embedding, Windows-1252 text): small, deterministic,
 * and readable by every viewer. A4 landscape.
 */
internal object PdfReportWriter {
    private const val W = 842f
    private const val H = 595f
    private const val MARGIN = 36f
    private const val CELL = 7f // Courier size of the tables: 0.6 em per character
    private const val LINE = 9f
    private const val MAX_LINES = 4

    private class Page { val ops = StringBuilder() }

    fun write(projectName: String, tables: List<ExportTable>, epsg: Int, generatedAt: Long, zone: ZoneId, out: OutputStream) {
        val pages = ArrayList<Page>()
        var page = Page().also { pages += it }
        var y = H - MARGIN
        val crsLabel = if (epsg == WGS84_SRS_ID) "WGS 84 (EPSG:4326)" else "EPSG:$epsg ${Crs.byEpsg(epsg)?.name.orEmpty()}"
        val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(zone).format(Instant.ofEpochMilli(generatedAt))

        fun newPage() {
            page = Page().also { pages += it }
            y = H - MARGIN
        }

        fun text(x: Float, font: String, size: Float, s: String) {
            page.ops.append("BT /").append(font).append(' ').append(num(size)).append(" Tf ").append(num(x)).append(' ').append(num(y))
                .append(" Td (").append(escape(s)).append(") Tj ET\n")
        }

        fun rule(gray: Float = 0.6f) {
            page.ops.append(num(gray)).append(" G 0.5 w ").append(num(MARGIN)).append(' ').append(num(y)).append(" m ")
                .append(num(W - MARGIN)).append(' ').append(num(y)).append(" l S 0 G\n")
        }

        text(MARGIN, "F2", 16f, projectName)
        y -= 18f
        text(MARGIN, "F1", 9f, "Survey report · $stamp · $crsLabel · ${tables.sumOf { it.rows.size }} features")
        y -= 8f
        rule(0.2f)
        y -= 16f

        for (t in tables) {
            val spec = spec(t, epsg)
            val widths = spec.widths(((W - 2 * MARGIN) / (0.6f * CELL)).toInt())
            if (y < MARGIN + 60f) newPage()
            text(MARGIN, "F2", 11f, "${t.name}  (${t.rows.size})")
            y -= 14f
            fun header() {
                var x = MARGIN
                spec.headers.forEachIndexed { i, h -> text(x, "F4", CELL, fit(h, widths[i])); x += widths[i] * 0.6f * CELL }
                y -= 3f
                rule()
                y -= LINE
            }
            header()
            t.rows.forEachIndexed { r, row ->
                val cells = spec.cells(r, row).mapIndexed { i, c -> wrap(c, widths[i]) }
                val lines = cells.maxOf { it.size }
                if (y - (lines - 1) * LINE < MARGIN + 14f) {
                    newPage()
                    text(MARGIN, "F2", 9f, "${t.name} (cont.)")
                    y -= 12f
                    header()
                }
                for (l in 0 until lines) {
                    var x = MARGIN
                    cells.forEachIndexed { i, c -> c.getOrNull(l)?.let { text(x, "F3", CELL, it) }; x += widths[i] * 0.6f * CELL }
                    y -= LINE
                }
                y -= 1f
            }
            y -= 12f
        }

        pages.forEachIndexed { i, p ->
            p.ops.append("BT /F1 7 Tf ").append(num(MARGIN)).append(' ').append(num(MARGIN - 18f)).append(" Td (")
                .append(escape("123Map · $projectName · ${i + 1} / ${pages.size}")).append(") Tj ET\n")
        }
        writePdf(projectName, pages.map { it.ops.toString() }, out)
    }

    /** Columns of a table in the report and how wide (characters) each may grow. */
    private class Spec(val headers: List<String>, val min: List<Int>, val grow: Int, val cells: (Int, ExportRow) -> List<String>) {
        fun widths(total: Int): List<Int> {
            val w = min.toMutableList()
            w[grow] = (total - min.sum() + min[grow]).coerceAtLeast(min[grow])
            return w
        }
    }

    private fun spec(t: ExportTable, epsg: Int): Spec {
        if (t.layer == null && t.geometryType == GeometryType.LINE) {
            // Tracks: their own columns, found by name.
            fun col(n: String) = t.columns.indexOfFirst { it.name == n }
            fun at(row: ExportRow, n: String) = text(row.values.getOrNull(col(n))).replace('T', ' ').removeSuffix("Z").take(16)
            return Spec(listOf("No", "Name", "Vertices", "Length m", "Start", "End", "Remarks"), listOf(4, 22, 9, 12, 17, 17, 20), 6) { r, row ->
                val length = row.values.getOrNull(col("length_m")) as? Double
                listOf((r + 1).toString(), row.name, at(row, "n_vertices"), length?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "", at(row, "start"), at(row, "end"), row.remarks)
            }
        }
        val tail = when (t.geometryType) {
            GeometryType.POINT -> VERTEX_COLUMNS.size
            GeometryType.LINE -> 2
            GeometryType.POLYGON -> 3
        }
        val attrs = t.columns.indices.toList().subList(4.coerceAtMost(t.columns.size), (t.columns.size - tail).coerceAtLeast(4.coerceAtMost(t.columns.size)))
        val first = t.columns.size - tail
        fun v(row: ExportRow, i: Int) = text(row.values.getOrNull(i))
        fun d(row: ExportRow, i: Int, digits: Int) = (row.values.getOrNull(i) as? Double)?.let { String.format(Locale.ROOT, "%.${digits}f", it) } ?: ""
        fun attributes(row: ExportRow) = buildString {
            if (row.remarks.isNotBlank()) append(row.remarks.trim()).append("; ")
            attrs.forEach { i -> v(row, i).takeIf { it.isNotBlank() }?.let { append(t.columns[i].name).append(": ").append(it).append("; ") } }
        }.removeSuffix("; ")
        return when (t.geometryType) {
            GeometryType.POINT -> {
                val projected = epsg != WGS84_SRS_ID
                val headers = listOf("No", "Name", "Latitude", "Longitude") + (if (projected) listOf("X", "Y") else emptyList()) +
                    listOf("Elev m", "Fix", "Acc H m", "Time", "Attributes")
                val min = listOf(4, 16, 13, 14) + (if (projected) listOf(12, 13) else emptyList()) + listOf(9, 9, 8, 17, 20)
                Spec(headers, min, headers.lastIndex) { r, row ->
                    val vtx = row.vertices.lastOrNull()
                    val xy = if (projected && vtx != null) t.xy(vtx) else null
                    listOf((r + 1).toString(), row.name, d(row, first, 8), d(row, first + 1, 8)) +
                        (if (projected) listOf(xy?.let { String.format(Locale.ROOT, "%.3f", it.x) } ?: "", xy?.let { String.format(Locale.ROOT, "%.3f", it.y) } ?: "") else emptyList()) +
                        listOf(
                            (row.values.getOrNull(first + 3) as? Double ?: row.values.getOrNull(first + 2) as? Double)?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "",
                            v(row, first + 7), d(row, first + 8, 3), v(row, first + 15).replace('T', ' ').removeSuffix("Z").take(16), attributes(row),
                        )
                }
            }
            GeometryType.LINE -> Spec(listOf("No", "Name", "Vertices", "Length m", "Attributes"), listOf(4, 22, 9, 12, 20), 4) { r, row ->
                listOf((r + 1).toString(), row.name, v(row, first), d(row, first + 1, 2), attributes(row))
            }
            GeometryType.POLYGON -> Spec(listOf("No", "Name", "Vertices", "Area m2", "Area ha", "Perimeter m", "Attributes"), listOf(4, 22, 9, 14, 10, 12, 20), 6) { r, row ->
                val area = row.values.getOrNull(first + 1) as? Double
                listOf((r + 1).toString(), row.name, v(row, first), d(row, first + 1, 2), area?.let { String.format(Locale.ROOT, "%.4f", it / 10_000) } ?: "", d(row, first + 2, 2), attributes(row))
            }
        }
    }

    private fun fit(s: String, width: Int) = if (s.length <= width - 1) s else s.take((width - 2).coerceAtLeast(1)) + "~"

    /** Greedy word wrap into lines of at most width-1 characters (one space between columns), [MAX_LINES] at most. */
    private fun wrap(s: String, width: Int): List<String> {
        val max = (width - 1).coerceAtLeast(1)
        val clean = s.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= max) return listOf(clean)
        val lines = ArrayList<String>()
        var rest = clean
        while (rest.isNotEmpty() && lines.size < MAX_LINES) {
            if (rest.length <= max) { lines += rest; rest = ""; break }
            val cut = rest.lastIndexOf(' ', max).takeIf { it > max / 3 } ?: max
            lines += rest.substring(0, cut).trimEnd()
            rest = rest.substring(cut).trimStart()
        }
        if (rest.isNotEmpty()) lines[lines.lastIndex] = fit(lines.last() + " " + rest, width)
        return lines
    }

    private fun num(f: Float): String = if (f == f.toInt().toFloat()) f.toInt().toString() else String.format(Locale.ROOT, "%.2f", f)

    private val WIN_ANSI: Charset = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)

    /** Windows-1252 bytes as a PDF literal string; characters outside it become '?'. */
    private fun escape(s: String): String {
        val enc = WIN_ANSI.newEncoder().onUnmappableCharacter(CodingErrorAction.REPLACE).onMalformedInput(CodingErrorAction.REPLACE).replaceWith(byteArrayOf('?'.code.toByte()))
        val bytes = enc.encode(java.nio.CharBuffer.wrap(s.filter { it >= ' ' }))
        val sb = StringBuilder()
        while (bytes.hasRemaining()) {
            val b = bytes.get().toInt() and 0xFF
            when {
                b == '('.code || b == ')'.code || b == '\\'.code -> sb.append('\\').append(b.toChar())
                b < 0x80 -> sb.append(b.toChar())
                else -> sb.append('\\').append(Integer.toOctalString(b).padStart(3, '0'))
            }
        }
        return sb.toString()
    }

    private fun writePdf(title: String, contents: List<String>, out: OutputStream) {
        val buf = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        fun obj(body: String) {
            offsets += buf.size()
            buf.write("${offsets.size} 0 obj\n$body\nendobj\n".toByteArray(Charsets.ISO_8859_1))
        }
        buf.write("%PDF-1.4\n%âãÏÓ\n".toByteArray(Charsets.ISO_8859_1))
        val fonts = listOf("Helvetica", "Helvetica-Bold", "Courier", "Courier-Bold")
        val firstPage = 3 + fonts.size + 1 // catalog, pages, info, fonts, then page/content pairs
        val kids = contents.indices.joinToString(" ") { "${firstPage + 2 * it} 0 R" }
        obj("<< /Type /Catalog /Pages 2 0 R >>")
        obj("<< /Type /Pages /Kids [$kids] /Count ${contents.size} >>")
        obj("<< /Title (${escape(title)}) /Producer (123Map) >>")
        fonts.forEach { obj("<< /Type /Font /Subtype /Type1 /BaseFont /$it /Encoding /WinAnsiEncoding >>") }
        val fontRes = fonts.indices.joinToString(" ") { "/F${it + 1} ${4 + it} 0 R" }
        contents.forEachIndexed { i, c ->
            val page = firstPage + 2 * i
            obj("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${num(W)} ${num(H)}] /Resources << /Font << $fontRes >> >> /Contents ${page + 1} 0 R >>")
            val bytes = c.toByteArray(Charsets.ISO_8859_1)
            offsets += buf.size()
            buf.write("${offsets.size} 0 obj\n<< /Length ${bytes.size} >>\nstream\n".toByteArray(Charsets.ISO_8859_1))
            buf.write(bytes)
            buf.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
        }
        val xref = buf.size()
        val sb = StringBuilder("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { sb.append(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        sb.append("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R /Info 3 0 R >>\nstartxref\n$xref\n%%EOF\n")
        buf.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        buf.writeTo(out)
    }
}
