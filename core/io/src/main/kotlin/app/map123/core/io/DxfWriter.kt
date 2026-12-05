package app.map123.core.io

import app.map123.core.geo.XY
import app.map123.core.model.GeometryType
import java.io.Writer
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.hypot

/**
 * DXF R12 (AC1009) in ASCII, after Autodesk's DXF reference: one file, a DXF layer per table, POINT for points
 * (z = orthometric height, 0 without one), a 2D POLYLINE for lines, tracks and polygons (closed: flag 1), and a TEXT
 * with the feature name at its first vertex. Coordinates are in the table's projected CRS, to 0.1 mm. Rows without a
 * complete geometry are skipped. R12 has indexed colours only: a layer gets one of the nine standard ones (see [aci]).
 * The file is ISO-8859-1 and declares ANSI_1252 (the same characters from 0xA0 up), see [text] for everything else.
 */
internal object DxfWriter {
    fun write(tables: List<ExportTable>, out: Writer) {
        val shapes = tables.map { t -> t.rows.map { r -> t.geometry(r)?.map(t::xy) } }
        val all = shapes.flatten().filterNotNull().flatten()
        val height = textHeight(all)
        val used = mutableSetOf("0")
        val names = tables.map { uniqueIn(layerName(it.name), used, 31) }
        val g = Groups(out)

        g.section("HEADER") {
            g.pair(9, "\$ACADVER"); g.pair(1, "AC1009")
            g.pair(9, "\$DWGCODEPAGE"); g.pair(3, "ANSI_1252")
            g.pair(9, "\$INSBASE"); g.point(XY(0.0, 0.0))
            g.pair(9, "\$EXTMIN"); g.point(XY(all.minOfOrNull { it.x } ?: 0.0, all.minOfOrNull { it.y } ?: 0.0))
            g.pair(9, "\$EXTMAX"); g.point(XY(all.maxOfOrNull { it.x } ?: 0.0, all.maxOfOrNull { it.y } ?: 0.0))
        }
        g.section("TABLES") {
            g.table("LTYPE", 1) {
                g.pair(0, "LTYPE"); g.pair(2, "CONTINUOUS"); g.pair(70, "0"); g.pair(3, "Solid line"); g.pair(72, "65"); g.pair(73, "0"); g.pair(40, "0.0")
            }
            g.table("LAYER", names.size + 1) {
                g.layer("0", 7)
                tables.forEachIndexed { i, t -> g.layer(names[i], aci((t.layer?.color ?: t.rowColors.firstOrNull() ?: 0xFFFFFF) and 0xFFFFFF)) }
            }
            g.table("STYLE", 1) {
                g.pair(0, "STYLE"); g.pair(2, "STANDARD"); g.pair(70, "0"); g.pair(40, "0.0"); g.pair(41, "1.0"); g.pair(50, "0.0")
                g.pair(71, "0"); g.pair(42, "2.5"); g.pair(3, "txt"); g.pair(4, "")
            }
        }
        g.section("BLOCKS") {}
        g.section("ENTITIES") {
            tables.forEachIndexed { ti, t ->
                val layer = names[ti]
                t.rows.forEachIndexed { ri, row ->
                    val xy = shapes[ti][ri] ?: return@forEachIndexed
                    if (t.geometryType == GeometryType.POINT) {
                        g.pair(0, "POINT"); g.pair(8, layer); g.point(xy[0], t.geometry(row)!![0].orthoHeight ?: 0.0)
                    } else {
                        g.pair(0, "POLYLINE"); g.pair(8, layer); g.pair(66, "1"); g.point(XY(0.0, 0.0))
                        g.pair(70, if (t.geometryType == GeometryType.POLYGON) "1" else "0")
                        for (p in xy) { g.pair(0, "VERTEX"); g.pair(8, layer); g.point(p) }
                        g.pair(0, "SEQEND"); g.pair(8, layer)
                    }
                    if (row.name.isNotBlank()) {
                        g.pair(0, "TEXT"); g.pair(8, layer); g.point(xy[0]); g.pair(40, plain(height)!!); g.pair(1, text(row.name))
                    }
                }
            }
        }
        g.pair(0, "EOF")
    }

    /**
     * The standard colour of an RGB colour: of the six hues (1 to 6) the nearest in hue, so a dark green stays green;
     * for nearly grey colours 7 (white or black), 9 (light grey) or 8 (grey) by lightness.
     */
    fun aci(rgb: Int): Int {
        val r = rgb shr 16 and 0xFF
        val g = rgb shr 8 and 0xFF
        val b = rgb and 0xFF
        val max = maxOf(r, g, b)
        val chroma = max - minOf(r, g, b)
        if (max == 0 || chroma * 4 < max) {
            return when {
                max > 216 || max < 77 -> 7
                max > 160 -> 9
                else -> 8
            }
        }
        val hue = when (max) {
            r -> 60.0 * (g - b) / chroma
            g -> 60.0 * (b - r) / chroma + 120
            else -> 60.0 * (r - g) / chroma + 240
        }.let { if (it < 0) it + 360 else it }
        // red 0°, yellow 60°, green 120°, cyan 180°, blue 240°, magenta 300°
        return ((hue + 30) / 60).toInt() % 6 + 1
    }

    /** R12 layer names: up to 31 of A-Z, 0-9, $, - and _. */
    private fun layerName(name: String): String =
        name.trim().uppercase(Locale.ROOT).map { if (it in 'A'..'Z' || it in '0'..'9' || it == '$' || it == '-' || it == '_') it else '_' }
            .joinToString("").take(31).ifEmpty { "LAYER" }

    /** Readable at the drawing's own scale: about 1/250 of its diagonal. */
    private fun textHeight(all: List<XY>): Double {
        if (all.isEmpty()) return 1.0
        val diagonal = hypot(all.maxOf { it.x } - all.minOf { it.x }, all.maxOf { it.y } - all.minOf { it.y })
        return BigDecimal(diagonal / 250).setScale(1, RoundingMode.HALF_UP).toDouble().coerceIn(0.1, 100.0)
    }

    /**
     * A TEXT value as AutoCAD's text codes want it: control characters become spaces, "^" is followed by a space,
     * a "%" next to another "%" becomes "%%%" (else "%%d" would draw a degree sign), a backslash before "U+" or "M+"
     * becomes \U+005C. ISO-8859-1 letters stay; anything else is \U+XXXX, which AutoCAD decodes and GDAL shows as
     * written. At most 200 characters.
     */
    fun text(s: String): String {
        val src = s.take(200)
        val b = StringBuilder()
        for ((i, ch) in src.withIndex()) when {
            ch.isLowSurrogate() -> Unit
            ch.isHighSurrogate() -> b.append('?')
            ch < ' ' || ch.code in 127..159 -> b.append(' ')
            ch == '%' && (src.getOrNull(i + 1) == '%' || src.getOrNull(i - 1) == '%') -> b.append("%%%")
            ch == '^' -> b.append("^ ")
            ch == '\\' && src.regionMatches(i + 1, "U+", 0, 2, ignoreCase = true) -> b.append("\\U+005C")
            ch == '\\' && src.regionMatches(i + 1, "M+", 0, 2, ignoreCase = true) -> b.append("\\U+005C")
            ch.code > 255 -> b.append(String.format(Locale.ROOT, "\\U+%04X", ch.code))
            else -> b.append(ch)
        }
        return b.toString()
    }

    private class Groups(private val out: Writer) {
        fun pair(code: Int, value: String) {
            out.write(code.toString().padStart(3))
            out.write("\r\n")
            out.write(value)
            out.write("\r\n")
        }

        fun point(p: XY, z: Double = 0.0) {
            pair(10, fixed(p.x)); pair(20, fixed(p.y)); pair(30, plain(z) ?: "0")
        }

        fun section(name: String, body: () -> Unit) {
            pair(0, "SECTION"); pair(2, name); body(); pair(0, "ENDSEC")
        }

        fun table(name: String, count: Int, body: () -> Unit) {
            pair(0, "TABLE"); pair(2, name); pair(70, count.toString()); body(); pair(0, "ENDTAB")
        }

        fun layer(name: String, color: Int) {
            pair(0, "LAYER"); pair(2, name); pair(70, "0"); pair(62, color.toString()); pair(6, "CONTINUOUS")
        }

        private fun fixed(d: Double) = BigDecimal(d).setScale(4, RoundingMode.HALF_EVEN).toPlainString()
    }
}
