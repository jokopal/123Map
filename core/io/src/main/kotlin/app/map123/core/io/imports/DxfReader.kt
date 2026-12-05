package app.map123.core.io.imports

import app.map123.core.model.GeometryType
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan

/**
 * ASCII DXF, after Autodesk's DXF reference, any version: POINT, LINE, LWPOLYLINE and POLYLINE (closed ones become
 * polygons, bulges arcs), CIRCLE (a polygon), ARC (a line), TEXT and MTEXT (points named by their text) and INSERT,
 * whose block is drawn once more at each insert, one level deep, with its ATTRIB values as attributes. A layer per DXF
 * layer, in its colour. Anything else, nested inserts, paper space and entities not parallel to the ground are left
 * out with a warning. DXF names no CRS, so the user is always asked ([RawLayer.askCrs]). A z of 0 counts as no height.
 * Binary DXF gives VERSION_UNSUPPORTED.
 */
internal class DxfReader(private val ctx: ImportContext) {
    private class Shape(val layer: String, val entity: String, val name: String, val geometry: ImportedGeometry)

    private class Block(val name: String, val x: Double, val y: Double, val z: Double) {
        val shapes = ArrayList<Shape>()
        var nested = 0
    }

    private var base = "Layer"
    private var charset: Charset = TextFiles.WINDOWS_1252
    private val layerColors = HashMap<String, Int>()
    private val blocks = HashMap<String, Block>()
    private val layers = LinkedHashMap<String, RawLayer>()
    private val skipped = LinkedHashMap<String, Int>()

    fun read(file: File, baseName: String): List<RawLayer> {
        base = baseName
        val head = ByteArray(BINARY.length)
        if (file.inputStream().use { it.readUpTo(head) } == head.size && String(head, Charsets.ISO_8859_1) == BINARY) {
            throw ImportException(ImportError.VERSION_UNSUPPORTED, "binary DXF")
        }
        Groups(LimitedStream(file.inputStream(), ctx.limits.maxBytes)).use { g ->
            var sections = 0
            while (true) {
                if (!g.next()) corrupt(if (sections == 0) "not a DXF file" else "no EOF: truncated")
                if (g.code == 999) continue
                if (g.code != 0) corrupt("group ${g.code} outside a section, line ${g.line}")
                when (g.value.trim()) {
                    "SECTION" -> {
                        sections++
                        if (!g.next() || g.code != 2) corrupt("section without a name, line ${g.line}")
                        when (g.value.trim()) {
                            "HEADER" -> header(g)
                            "TABLES" -> tables(g)
                            "BLOCKS" -> blocks(g)
                            "ENTITIES" -> entities(g, null)
                            else -> while (inSection(g)) Unit
                        }
                    }
                    "EOF" -> break
                    else -> corrupt("${g.value.take(40)} outside a section, line ${g.line}")
                }
            }
        }
        for ((what, n) in skipped) ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, n, what)
        return layers.values.toList()
    }

    private fun skip(what: String, n: Int = 1) {
        if (n <= 0) return
        if (skipped.size < 100 || what in skipped) skipped.merge(what, n, Int::plus) else skipped.merge("other", n, Int::plus)
    }

    /** Next pair of the section; false at its ENDSEC. */
    private fun inSection(g: Groups): Boolean {
        if (!g.next()) corrupt("no ENDSEC: truncated")
        return !(g.code == 0 && g.value.trim() == "ENDSEC")
    }

    private fun header(g: Groups) {
        var variable = ""
        var version = ""
        var codepage = ""
        while (inSection(g)) when (g.code) {
            9 -> variable = g.value.trim()
            1 -> if (variable == "\$ACADVER") version = g.value.trim()
            3 -> if (variable == "\$DWGCODEPAGE") codepage = g.value.trim()
        }
        // AutoCAD 2007 (AC1021) and later write UTF-8; before, the code page of the header.
        val release = version.removePrefix("AC").toIntOrNull() ?: 0
        charset = if (release >= 1021) Charsets.UTF_8 else codepage(codepage)
    }

    private fun codepage(name: String): Charset {
        if (name.isEmpty()) return TextFiles.WINDOWS_1252
        val n = name.uppercase().removePrefix("ANSI_").toIntOrNull()
        val java = when (n) {
            874 -> "x-windows-874"
            932 -> "Shift_JIS"
            936 -> "GBK"
            949 -> "EUC-KR"
            950 -> "Big5"
            in 1250..1258 -> "windows-$n"
            else -> null
        }
        val charset = java?.let { runCatching { Charset.forName(it) }.getOrNull() }
        if (charset == null) ctx.warnings.add(ImportWarningKind.ENCODING_GUESSED, 1, TextFiles.WINDOWS_1252.name())
        return charset ?: TextFiles.WINDOWS_1252
    }

    private fun text(raw: String): String = if (charset == Charsets.ISO_8859_1) raw else String(raw.toByteArray(Charsets.ISO_8859_1), charset)

    private fun tables(g: Groups) {
        var inLayer = false
        var name: String? = null
        var color: Int? = null
        fun flush() {
            val n = name
            val c = color
            if (inLayer && n != null && c != null && layerColors.size < MAX_TABLE) layerColors[ctx.meter.text(n.uppercase())] = c
        }
        while (inSection(g)) {
            if (g.code == 0) {
                flush()
                inLayer = g.value.trim() == "LAYER"
                name = null
                color = null
            } else if (inLayer) {
                when (g.code) {
                    2 -> name = text(g.value).trim()
                    62 -> color = g.value.trim().toIntOrNull()
                }
            }
        }
        flush()
    }

    private fun blocks(g: Groups) {
        while (true) {
            if (!g.next()) corrupt("no ENDSEC: truncated")
            if (g.code != 0) continue
            when (val type = g.value.trim()) {
                "ENDSEC" -> return
                "BLOCK" -> {
                    val head = entity(g, type)
                    val block = Block(head.name, head.x.orZero(), head.y.orZero(), head.z.orZero())
                    if (head.name.isNotEmpty()) {
                        if (blocks.size >= MAX_TABLE && head.name !in blocks) tooLarge("blocks")
                        blocks[ctx.meter.text(head.name)] = block
                    }
                    entities(g, block)
                }
                else -> entity(g, type)
            }
        }
    }

    /** Entities until ENDSEC, or until ENDBLK when they belong to [block]. */
    private fun entities(g: Groups, block: Block?) {
        var polyline: Entity? = null
        var insert: Entity? = null
        val attribs = LinkedHashMap<String, String>()
        fun finish() {
            polyline?.let { polyline(it, block) }
            polyline = null
            insert?.let { insert(it, attribs, block) }
            insert = null
            attribs.clear()
        }
        while (true) {
            if (!g.next()) corrupt("no ENDSEC: truncated")
            if (g.code != 0) continue
            val type = g.value.trim()
            if (type == "ENDSEC") {
                finish()
                if (block != null) g.back() // a block without ENDBLK
                return
            }
            val e = entity(g, type)
            when (type) {
                "ENDBLK" -> if (block != null) {
                    finish()
                    return
                }
                "VERTEX" -> polyline?.let { p ->
                    // 16: frame point of a spline fit, not on the line
                    if (e.flags and 16 == 0) {
                        ctx.meter.vertices(1)
                        p.vx.add(e.x)
                        p.vy.add(e.y)
                        p.vz.add(e.z)
                        p.vb.add(e.bulge)
                    }
                }
                "ATTRIB" -> if (insert != null && attribs.size < MAX_ATTRIBS && e.name.isNotEmpty()) {
                    attribs[ctx.meter.text(e.name)] = ctx.meter.text(DxfText.decode(e.text.toString(), false))
                }
                "SEQEND" -> finish()
                else -> {
                    finish()
                    when {
                        e.paper -> skip("paper space")
                        type == "POLYLINE" -> polyline = e
                        type == "INSERT" -> insert = e
                        type in SILENT -> Unit
                        type in PLANAR && !flat(e) -> skip("extrusion")
                        else -> shape(e)?.let { add(it, block) } ?: skip(type)
                    }
                }
            }
        }
    }

    private fun add(s: Shape, block: Block?) {
        if (block != null) {
            ctx.meter.node()
            block.shapes += s
        } else {
            feature(s.layer, s.name, s.entity, s.geometry, emptyMap())
        }
    }

    private fun feature(layer: String, name: String, entity: String, geometry: ImportedGeometry, extra: Map<String, String>) {
        val key = layer.uppercase()
        val raw = layers[key] ?: run {
            if (layers.size >= ctx.limits.maxLayers) tooLarge("layers")
            val color = layerColors[key]?.let { aciColor(it) }
            val colors = if (color == null) emptyMap() else GeometryType.entries.associateWith { color }
            RawLayer(if (key == "0" || key.isBlank()) base else ctx.meter.text(layer), CrsWkt.None, ArrayList(), colors = colors, askCrs = true)
                .also { layers[key] = it }
        }
        val values = ArrayList<Pair<String, String?>>()
        values += "name" to name
        for ((k, v) in extra) values += k to v
        values += "entity" to entity
        raw.features += rawFeature(ctx, values, listOf(geometry))
    }

    /** The block once more at the insert: scaled, turned and moved; entities on layer 0 take the layer of the insert. */
    private fun insert(e: Entity, attribs: Map<String, String>, block: Block?) {
        if (block != null) {
            block.nested++
            return
        }
        val b = blocks[e.name] ?: return skip("unknown block")
        if (!flat(e)) return skip("extrusion")
        if (e.cols > 1 || e.rows > 1) skip("INSERT array")
        skip("nested INSERT", b.nested)
        val c = cos(Math.toRadians(e.rotation))
        val s = sin(Math.toRadians(e.rotation))
        val mirror = e.nz < 0
        val ix = e.x.orZero()
        val iy = e.y.orZero()
        val iz = e.z.orZero()
        fun move(p: ImportedPoint): ImportedPoint {
            val x = (p.lon - b.x) * e.sx
            val y = (p.lat - b.y) * e.sy
            val rx = x * c - y * s + ix
            return point(if (mirror) -rx else rx, x * s + y * c + iy, ((p.height ?: 0.0) - b.z) * e.sz + iz)
        }
        val extra = LinkedHashMap(attribs).apply { put("block", b.name) }
        for (shape in b.shapes) {
            val g = when (val geometry = shape.geometry) {
                is ImportedGeometry.Points -> ImportedGeometry.Points(geometry.points.map(::move))
                is ImportedGeometry.Lines -> ImportedGeometry.Lines(geometry.lines.map { it.map(::move) })
                is ImportedGeometry.Polygons -> ImportedGeometry.Polygons(geometry.polygons.map { r -> r.map { it.map(::move) } })
            }
            ctx.meter.vertices(count(g))
            feature(if (shape.layer.uppercase() == "0") e.layer else shape.layer, shape.name, shape.entity, g, extra)
        }
    }

    private fun polyline(e: Entity, block: Block?) {
        // 16: polygon mesh, 64: polyface mesh
        if (e.flags and (16 or 64) != 0) return skip("POLYLINE mesh")
        val is3d = e.flags and 8 != 0
        if (!is3d && !flat(e)) return skip("extrusion")
        val closed = e.flags and 1 != 0
        val pts = if (is3d) {
            (0 until e.vx.size).map { point(e.vx[it], e.vy[it], e.vz[it]) }
        } else {
            path(e, e.vx, e.vy, e.vb, closed, e.z.orZero())
        }
        add(Shape(e.layer, "POLYLINE", "", lineOrPolygon(pts, closed)), block)
    }

    private fun shape(e: Entity): Shape? {
        val g = when (e.type) {
            "POINT" -> ImportedGeometry.Points(listOf(point(e.x, e.y, e.z)))
            "LINE" -> ImportedGeometry.Lines(listOf(listOf(point(e.x, e.y, e.z), point(e.x2, e.y2, e.z2))))
            "MTEXT" -> ImportedGeometry.Points(listOf(point(e.x, e.y, e.z)))
            "LWPOLYLINE" -> (e.flags and 1 != 0).let { closed -> lineOrPolygon(path(e, e.vx, e.vy, e.vb, closed, e.elevation), closed) }
            "CIRCLE" -> ImportedGeometry.Polygons(listOf(listOf(arc(e, 0.0, 2 * PI, closed = true))))
            "ARC" -> ImportedGeometry.Lines(listOf(arc(e, Math.toRadians(e.a1), Math.toRadians(sweep(e.a1, e.a2)), closed = false)))
            // Aligned text is placed by its second point.
            "TEXT" -> if ((e.halign != 0 || e.valign != 0) && e.x2.isFinite()) {
                ImportedGeometry.Points(listOf(ocs(e, e.x2, e.y2, e.z2)))
            } else {
                ImportedGeometry.Points(listOf(ocs(e, e.x, e.y, e.z)))
            }
            else -> return null
        }
        if (e.type != "LWPOLYLINE") ctx.meter.vertices(count(g))
        val name = when (e.type) {
            "TEXT" -> DxfText.decode(e.text.toString(), mtext = false)
            "MTEXT" -> DxfText.decode(e.chunks.toString() + e.text, mtext = true)
            else -> ""
        }
        return Shape(e.layer, e.type, name, g)
    }

    private fun sweep(a1: Double, a2: Double): Double {
        val d = ((a2 - a1) % 360 + 360) % 360
        return if (d == 0.0 || !d.isFinite()) 360.0 else d
    }

    /** Points of a circle or arc in the entity's plane; [closed] leaves out the end, which is the start. */
    private fun arc(e: Entity, start: Double, sweep: Double, closed: Boolean): List<ImportedPoint> {
        val n = ceil(abs(sweep) / STEP).toInt().coerceIn(2, 72)
        val r = e.radius
        return (0 until if (closed) n else n + 1).map { k ->
            val a = start + sweep * k / n
            ocs(e, e.x + r * cos(a), e.y + r * sin(a), e.z)
        }
    }

    /** Vertices of a 2D polyline in its plane, with its bulges drawn as arcs. */
    private fun path(e: Entity, xs: Doubles, ys: Doubles, bulges: Doubles, closed: Boolean, z: Double): List<ImportedPoint> {
        val out = ArrayList<ImportedPoint>(xs.size)
        val n = xs.size
        var added = 0
        for (i in 0 until n) {
            out += ocs(e, xs[i], ys[i], z)
            val next = if (i + 1 < n) i + 1 else if (closed && n >= 2) 0 else continue // two vertices and two bulges: a circle
            val before = out.size
            bulge(xs[i], ys[i], xs[next], ys[next], bulges[i]) { x, y -> out += ocs(e, x, y, z) }
            added += out.size - before
        }
        ctx.meter.vertices(added)
        return out
    }

    /** The points between two vertices joined by an arc of bulge [b] = tan(sweep / 4), counter-clockwise when positive. */
    private inline fun bulge(x1: Double, y1: Double, x2: Double, y2: Double, b: Double, emit: (Double, Double) -> Unit) {
        if (b == 0.0 || !b.isFinite()) return
        val chord = hypot(x2 - x1, y2 - y1)
        if (chord == 0.0 || !chord.isFinite()) return
        val theta = 4 * atan(b)
        val h = chord / 2 / tan(theta / 2) // from the middle of the chord to the centre, to the left
        val cx = (x1 + x2) / 2 - (y2 - y1) / chord * h
        val cy = (y1 + y2) / 2 + (x2 - x1) / chord * h
        val r = hypot(x1 - cx, y1 - cy)
        if (!r.isFinite()) return
        val a0 = atan2(y1 - cy, x1 - cx)
        val n = ceil(abs(theta) / STEP).toInt().coerceIn(1, 72)
        for (k in 1 until n) {
            val a = a0 + theta * k / n
            emit(cx + r * cos(a), cy + r * sin(a))
        }
    }

    private fun lineOrPolygon(pts: List<ImportedPoint>, closed: Boolean): ImportedGeometry =
        if (closed) ImportedGeometry.Polygons(listOf(listOf(pts))) else ImportedGeometry.Lines(listOf(pts))

    /** Parallel to the ground: the entity's own plane is the drawing's, seen from above or (mirrored) from below. */
    private fun flat(e: Entity) = abs(e.nx) < 1e-9 && abs(e.ny) < 1e-9 && e.nz != 0.0

    /** A point of the entity's plane in drawing coordinates: seen from below, x is mirrored. */
    private fun ocs(e: Entity, x: Double, y: Double, z: Double) = point(if (e.nz < 0) -x else x, y, z)

    private fun point(x: Double, y: Double, z: Double) = ImportedPoint(y, x, z.takeIf { it != 0.0 && it.isFinite() })

    private fun count(g: ImportedGeometry): Int = when (g) {
        is ImportedGeometry.Points -> g.points.size
        is ImportedGeometry.Lines -> g.lines.sumOf { it.size }
        is ImportedGeometry.Polygons -> g.polygons.sumOf { p -> p.sumOf { it.size } }
    }

    private fun Double.orZero() = if (isFinite()) this else 0.0

    /** The pairs of one entity, up to the next 0 pair. */
    private fun entity(g: Groups, type: String): Entity {
        val e = Entity(type)
        val lw = type == "LWPOLYLINE"
        while (true) {
            if (!g.next()) corrupt("truncated in $type")
            if (g.code == 0) {
                g.back()
                return e
            }
            val v = g.value
            when (g.code) {
                1 -> if (e.text.length < MAX_TEXT) e.text.append(text(v).take(MAX_TEXT - e.text.length))
                3 -> if (e.chunks.length < MAX_TEXT) e.chunks.append(text(v).take(MAX_TEXT - e.chunks.length))
                2 -> e.name = text(v).trim().take(MAX_NAME)
                8 -> e.layer = text(v).trim().take(MAX_NAME)
                10 -> if (lw) {
                    ctx.meter.vertices(1)
                    e.vx.add(num(v))
                    e.vy.add(Double.NaN)
                    e.vb.add(0.0)
                } else {
                    e.x = num(v)
                }
                20 -> if (lw) e.vy.setLast(num(v)) else e.y = num(v)
                30 -> e.z = num(v)
                11 -> e.x2 = num(v)
                21 -> e.y2 = num(v)
                31 -> e.z2 = num(v)
                38 -> e.elevation = num(v)
                40 -> e.radius = num(v)
                41 -> e.sx = num(v)
                42 -> when {
                    lw -> e.vb.setLast(num(v))
                    type == "VERTEX" -> e.bulge = num(v)
                    else -> e.sy = num(v)
                }
                43 -> e.sz = num(v)
                50 -> {
                    e.a1 = num(v)
                    e.rotation = num(v).orZero()
                }
                51 -> e.a2 = num(v)
                67 -> e.paper = int(v) == 1
                70 -> {
                    e.flags = int(v)
                    e.cols = int(v)
                }
                71 -> e.rows = int(v)
                72 -> e.halign = int(v)
                73 -> e.valign = int(v)
                210 -> e.nx = num(v)
                220 -> e.ny = num(v)
                230 -> e.nz = num(v)
            }
        }
    }

    private fun num(v: String) = v.trim().toDoubleOrNull() ?: Double.NaN

    private fun int(v: String) = v.trim().toIntOrNull() ?: 0

    private class Entity(val type: String) {
        var layer = "0"
        var name = ""
        var x = Double.NaN
        var y = Double.NaN
        var z = 0.0
        var x2 = Double.NaN
        var y2 = Double.NaN
        var z2 = 0.0
        var nx = 0.0
        var ny = 0.0
        var nz = 1.0
        var elevation = 0.0
        var radius = Double.NaN
        var a1 = 0.0
        var a2 = 360.0
        var rotation = 0.0
        var sx = 1.0
        var sy = 1.0
        var sz = 1.0
        var bulge = 0.0
        var flags = 0
        var cols = 1
        var rows = 1
        var halign = 0
        var valign = 0
        var paper = false
        val text = StringBuilder()
        val chunks = StringBuilder()
        val vx = Doubles()
        val vy = Doubles()
        val vz = Doubles()
        val vb = Doubles()
    }

    private class Doubles {
        private var a = DoubleArray(4)
        var size = 0
            private set

        fun add(d: Double) {
            if (size == a.size) a = a.copyOf(a.size * 2)
            a[size++] = d
        }

        fun setLast(d: Double) {
            if (size > 0) a[size - 1] = d
        }

        operator fun get(i: Int) = a[i]
    }

    /** Group code and value pairs, one line each. Values are kept as bytes (ISO-8859-1) until [text] decodes them. */
    private class Groups(private val input: InputStream) : Closeable {
        var code = 0
            private set
        var value = ""
            private set
        var line = 0
            private set
        private var again = false
        private val buf = ByteArray(MAX_LINE)
        private val chunk = ByteArray(64 * 1024)
        private var pos = 0
        private var limit = 0

        fun next(): Boolean {
            if (again) {
                again = false
                return true
            }
            val c = readLine() ?: return false
            value = readLine() ?: corrupt("truncated after line $line")
            code = (if (line == 2) c.removePrefix(BOM) else c).trim().toIntOrNull() ?: corrupt("group code on line ${line - 1}")
            return true
        }

        /** Gives the last pair once more. */
        fun back() {
            again = true
        }

        private fun byte(): Int {
            if (pos == limit) {
                limit = input.read(chunk)
                pos = 0
                if (limit <= 0) {
                    limit = 0
                    return -1
                }
            }
            return chunk[pos++].toInt() and 0xFF
        }

        private fun readLine(): String? {
            var n = 0
            var b = byte()
            if (b < 0) return null
            while (b >= 0 && b != '\n'.code) {
                if (n == buf.size) corrupt("line ${line + 1} too long")
                buf[n++] = b.toByte()
                b = byte()
            }
            line++
            if (n > 0 && buf[n - 1] == '\r'.code.toByte()) n--
            return String(buf, 0, n, Charsets.ISO_8859_1)
        }

        override fun close() = input.close()
    }

    companion object {
        private const val BINARY = "AutoCAD Binary DXF"
        private const val BOM = "ï»¿"
        private const val MAX_LINE = 64 * 1024
        private const val MAX_TEXT = 10_000
        private const val MAX_NAME = 255
        private const val MAX_TABLE = 10_000
        private const val MAX_ATTRIBS = 100

        /** 5°: a circle has 72 sides. */
        private const val STEP = PI / 36

        /** Entities that are not drawn by themselves. */
        private val SILENT = setOf("ATTDEF", "BLOCK", "VIEWPORT")

        /** Entities drawn in a plane of their own (OCS). */
        private val PLANAR = setOf("LWPOLYLINE", "CIRCLE", "ARC", "TEXT")

        /** The DXF content check of [FormatDetector]: optional 999 comments, then 0 SECTION. */
        internal val START = Regex("^(?:999[ \\t]*\\r?\\n[^\\n]*\\n[ \\t]*)*0[ \\t]*\\r?\\n[ \\t]*SECTION[ \\t]*\\r?\\n")

        internal fun isBinary(head: ByteArray, n: Int) = n >= BINARY.length && String(head, 0, BINARY.length, Charsets.ISO_8859_1) == BINARY

        /**
         * ARGB of an AutoCAD Color Index. 1 to 9 are the standard colours, 7 (white on a dark screen) is black here as on
         * paper; 10 to 249 follow the index's scheme of 24 hues at five values, full or half saturated, and 250 to 255
         * are greys: close to AutoCAD's own, not exact. 0, 256 and others (by block, by layer) have none.
         */
        fun aciColor(index: Int): Int? {
            val i = abs(index)
            val rgb = when (i) {
                1 -> 0xFF0000
                2 -> 0xFFFF00
                3 -> 0x00FF00
                4 -> 0x00FFFF
                5 -> 0x0000FF
                6 -> 0xFF00FF
                7 -> 0x000000
                8 -> 0x808080
                9 -> 0xC0C0C0
                in 10..249 -> hsv((i / 10 - 1) * 15.0, if (i % 2 == 0) 1.0 else 0.5, VALUES[i % 10 / 2])
                in 250..255 -> (51 + (i - 250) * 204 / 5).let { (it shl 16) or (it shl 8) or it }
                else -> return null
            }
            return rgb or (0xFF shl 24)
        }

        private val VALUES = doubleArrayOf(1.0, 0.65, 0.5, 0.3, 0.15)

        private fun hsv(h: Double, s: Double, v: Double): Int {
            val c = v * s
            val x = c * (1 - abs(h / 60 % 2 - 1))
            val m = v - c
            val (r, g, b) = when ((h / 60).toInt()) {
                0 -> Triple(c, x, 0.0)
                1 -> Triple(x, c, 0.0)
                2 -> Triple(0.0, c, x)
                3 -> Triple(0.0, x, c)
                4 -> Triple(x, 0.0, c)
                else -> Triple(c, 0.0, x)
            }
            fun byte(d: Double) = ((d + m) * 255 + 0.5).toInt().coerceIn(0, 255)
            return (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
        }
    }
}

/** AutoCAD's text codes, read back into plain text for a feature name. */
internal object DxfText {
    private const val MAX = 1000

    fun decode(s: String, mtext: Boolean): String {
        val b = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && s.regionMatches(i + 1, "U+", 0, 2, ignoreCase = true) && hex(s, i + 3, 4) != null -> {
                    b.append(hex(s, i + 3, 4)!!.toChar())
                    i += 7
                }
                c == '\\' && s.regionMatches(i + 1, "M+", 0, 2, ignoreCase = true) && i + 8 <= s.length -> {
                    b.append('?') // a double-byte character of an Asian code page
                    i += 8
                }
                c == '%' && s.startsWith("%%", i) && i + 2 < s.length -> i += percent(s, i, b)
                c == '^' && i + 1 < s.length -> {
                    b.append(if (s[i + 1] == ' ') '^' else ' ') // "^ " is a caret, ^J and the like control characters
                    i += 2
                }
                mtext && c == '\\' && i + 1 < s.length -> i += mtextCode(s, i, b)
                mtext && (c == '{' || c == '}') -> i++
                else -> {
                    b.append(if (c < ' ') ' ' else c)
                    i++
                }
            }
        }
        return b.toString().replace(SPACES, " ").trim().take(MAX)
    }

    private val SPACES = Regex("\\s+")

    private fun hex(s: String, from: Int, n: Int): Int? = if (from + n <= s.length) s.substring(from, from + n).toIntOrNull(16) else null

    /** %%d degree, %%p plus-minus, %%c diameter, %%% percent, %%nnn a character code; %%u, %%o, %%k toggle styles. */
    private fun percent(s: String, i: Int, b: StringBuilder): Int {
        val code = s[i + 2]
        when (code.lowercaseChar()) {
            '%' -> b.append('%')
            'd' -> b.append('°')
            'p' -> b.append('±')
            'c' -> b.append('⌀')
            'u', 'o', 'k' -> Unit
            else -> {
                val digits = if (i + 5 <= s.length) s.substring(i + 2, i + 5) else ""
                if (digits.length == 3 && digits.all { it.isDigit() }) {
                    b.append(digits.toInt().toChar())
                    return 5
                }
                b.append('%')
                return 1
            }
        }
        return 3
    }

    /** One MTEXT code at [i]; returns its length. */
    private fun mtextCode(s: String, i: Int, b: StringBuilder): Int {
        val c = s[i + 1]
        fun toSemicolon() = s.indexOf(';', i + 2).let { if (it < 0) s.length - i else it + 1 - i }
        return when (c) {
            'P', 'N', '~' -> {
                b.append(' ')
                2
            }
            '\\', '{', '}' -> {
                b.append(c)
                2
            }
            'L', 'l', 'O', 'o', 'K', 'k' -> 2
            'S' -> {
                val n = toSemicolon()
                b.append(s.substring(i + 2, (i + n).coerceAtMost(s.length)).removeSuffix(";").replace('^', '/').replace('#', '/'))
                n
            }
            'f', 'F', 'H', 'W', 'Q', 'T', 'A', 'C', 'c', 'p' -> toSemicolon()
            else -> {
                b.append(c)
                2
            }
        }
    }
}
