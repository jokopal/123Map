package app.map123.spike.geopdf

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/*
 * Minimal read-only PDF object reader, just enough to reach page dictionaries and their
 * georeferencing dictionaries. Android-safe: only java.nio + java.util.zip (API 26).
 *
 * Supports: classic xref tables, xref streams (PDF 1.5, PNG predictors), object streams,
 * incremental updates (/Prev), hybrid files (/XRefStm), linearized files, and a full-scan
 * reconstruction when the xref is broken. Does NOT support encrypted files (reported).
 * Never decodes page content or image streams.
 */

sealed class PdfObj
object PdfNull : PdfObj() { override fun toString() = "null" }
data class PdfBool(val v: Boolean) : PdfObj()
data class PdfNum(val v: Double) : PdfObj()
class PdfStr(val bytes: ByteArray) : PdfObj() {
    val text: String get() = String(bytes, Charsets.ISO_8859_1)
    /** PDF "text string": UTF-16BE with BOM, UTF-8 with BOM (PDF 2.0), else PDFDocEncoding (~Latin-1). */
    val textString: String get() = when {
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        else -> text
    }
    override fun toString() = "($text)"
}
data class PdfName(val v: String) : PdfObj()
data class PdfArray(val items: List<PdfObj>) : PdfObj()
data class PdfDict(val map: Map<String, PdfObj>) : PdfObj() {
    operator fun get(k: String) = map[k]
}
data class PdfRef(val num: Int, val gen: Int) : PdfObj()
class PdfStream(val dict: PdfDict, val buf: ByteBuffer, val start: Int, val length: Int) : PdfObj()
data class PdfKeyword(val v: String) : PdfObj()

class PdfException(msg: String, cause: Throwable? = null) : Exception(msg, cause)

internal class PdfLexer(private val buf: ByteBuffer, var pos: Int, private val doc: PdfFile?) {
    private val end = buf.limit()
    private fun at(i: Int): Int = if (i < end) buf.get(i).toInt() and 0xFF else -1

    private fun isWhite(c: Int) = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
    private fun isDelim(c: Int) = c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code ||
        c == '['.code || c == ']'.code || c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code
    private fun isRegular(c: Int) = c >= 0 && !isWhite(c) && !isDelim(c)

    fun skipWs() {
        while (pos < end) {
            val c = at(pos)
            if (isWhite(c)) pos++
            else if (c == '%'.code) { while (pos < end && at(pos) != 10 && at(pos) != 13) pos++ }
            else return
        }
    }

    fun peekKeyword(kw: String): Boolean {
        skipWs()
        for (i in kw.indices) if (at(pos + i) != kw[i].code) return false
        return !isRegular(at(pos + kw.length))
    }

    fun readObject(): PdfObj {
        skipWs()
        val c = at(pos)
        return when {
            c < 0 -> throw PdfException("unexpected EOF")
            c == '/'.code -> readName()
            c == '('.code -> readLiteral()
            c == '<'.code && at(pos + 1) == '<'.code -> readDictOrStream()
            c == '<'.code -> readHex()
            c == '['.code -> {
                pos++
                val items = ArrayList<PdfObj>()
                while (true) {
                    skipWs()
                    if (at(pos) == ']'.code) { pos++; break }
                    if (at(pos) < 0) throw PdfException("unterminated array")
                    items.add(readObject())
                }
                PdfArray(items)
            }
            c == '+'.code || c == '-'.code || c == '.'.code || c in '0'.code..'9'.code -> readNumberOrRef()
            else -> {
                val s = pos
                while (isRegular(at(pos))) pos++
                if (pos == s) { pos++; return PdfKeyword(String(charArrayOf(c.toChar()))) }
                when (val kw = token(s, pos)) {
                    "true" -> PdfBool(true); "false" -> PdfBool(false); "null" -> PdfNull
                    else -> PdfKeyword(kw)
                }
            }
        }
    }

    private fun token(s: Int, e: Int): String {
        val b = ByteArray(e - s); for (i in b.indices) b[i] = buf.get(s + i)
        return String(b, Charsets.ISO_8859_1)
    }

    private fun readName(): PdfName {
        pos++
        val sb = StringBuilder()
        while (isRegular(at(pos))) {
            val c = at(pos)
            if (c == '#'.code && hex(at(pos + 1)) >= 0 && hex(at(pos + 2)) >= 0) {
                sb.append((hex(at(pos + 1)) * 16 + hex(at(pos + 2))).toChar()); pos += 3
            } else { sb.append(c.toChar()); pos++ }
        }
        return PdfName(sb.toString())
    }

    private fun hex(c: Int) = when (c) {
        in '0'.code..'9'.code -> c - '0'.code
        in 'a'.code..'f'.code -> c - 'a'.code + 10
        in 'A'.code..'F'.code -> c - 'A'.code + 10
        else -> -1
    }

    private fun readHex(): PdfStr {
        pos++
        val out = ByteArrayOutputStream()
        var hi = -1
        while (true) {
            val c = at(pos++)
            if (c < 0 || c == '>'.code) break
            val h = hex(c); if (h < 0) continue
            if (hi < 0) hi = h else { out.write(hi * 16 + h); hi = -1 }
        }
        if (hi >= 0) out.write(hi * 16)
        return PdfStr(out.toByteArray())
    }

    private fun readLiteral(): PdfStr {
        pos++
        val out = ByteArrayOutputStream()
        var depth = 1
        while (true) {
            val c = at(pos++)
            if (c < 0) break
            when (c) {
                '('.code -> { depth++; out.write(c) }
                ')'.code -> { depth--; if (depth == 0) break; out.write(c) }
                '\\'.code -> {
                    val n = at(pos++)
                    when (n) {
                        'n'.code -> out.write(10); 'r'.code -> out.write(13); 't'.code -> out.write(9)
                        'b'.code -> out.write(8); 'f'.code -> out.write(12)
                        13 -> if (at(pos) == 10) pos++
                        10 -> {}
                        in '0'.code..'7'.code -> {
                            var v = n - '0'.code
                            repeat(2) { if (at(pos) in '0'.code..'7'.code) v = v * 8 + (at(pos++) - '0'.code) }
                            out.write(v and 0xFF)
                        }
                        else -> if (n >= 0) out.write(n)
                    }
                }
                else -> out.write(c)
            }
        }
        return PdfStr(out.toByteArray())
    }

    private fun readNumberOrRef(): PdfObj {
        val s = pos
        pos++
        while (at(pos) in '0'.code..'9'.code || at(pos) == '.'.code || at(pos) == '-'.code) pos++
        val t = token(s, pos)
        val d = t.toDoubleOrNull() ?: 0.0
        // "n g R" lookahead
        if (t.all { it in '0'..'9' }) {
            val save = pos
            skipWs()
            val gs = pos
            while (at(pos) in '0'.code..'9'.code) pos++
            if (pos > gs) {
                val g = token(gs, pos).toInt()
                skipWs()
                if (at(pos) == 'R'.code && !isRegular(at(pos + 1))) { pos++; return PdfRef(t.toInt(), g) }
            }
            pos = save
        }
        return PdfNum(d)
    }

    private fun readDictOrStream(): PdfObj {
        pos += 2
        val m = LinkedHashMap<String, PdfObj>()
        while (true) {
            skipWs()
            val c = at(pos)
            if (c == '>'.code && at(pos + 1) == '>'.code) { pos += 2; break }
            if (c < 0) throw PdfException("unterminated dict")
            val k = readObject()
            if (k !is PdfName) continue // tolerate junk
            m[k.v] = readObject()
        }
        val dict = PdfDict(m)
        val save = pos
        skipWs()
        if (peekKeyword("stream")) {
            pos += 6
            if (at(pos) == 13) pos++
            if (at(pos) == 10) pos++
            val start = pos
            var len = ((dict["Length"]?.let { doc?.resolve(it) ?: it }) as? PdfNum)?.v?.toInt() ?: -1
            if (len < 0 || start + len > end || !endstreamNear(start + len)) len = findEndstream(start) - start
            pos = start + len
            return PdfStream(dict, buf, start, len)
        }
        pos = save
        return dict
    }

    private fun endstreamNear(p: Int): Boolean {
        val l = PdfLexer(buf, p, null)
        return l.peekKeyword("endstream")
    }

    private fun findEndstream(from: Int): Int {
        val pat = "endstream".toByteArray(Charsets.ISO_8859_1)
        var i = from
        while (i + pat.size <= end) {
            var ok = true
            for (j in pat.indices) if (buf.get(i + j) != pat[j]) { ok = false; break }
            if (ok) {
                var e = i
                if (e > from && at(e - 1) == 10) e--
                if (e > from && at(e - 1) == 13) e--
                return e
            }
            i++
        }
        throw PdfException("endstream not found")
    }
}

class PdfFile private constructor(private val buf: ByteBuffer, private val onClose: () -> Unit) : Closeable {
    private sealed class XEntry {
        class Offset(val off: Int) : XEntry()
        class InStream(val stm: Int, val idx: Int) : XEntry()
    }

    private val xref = HashMap<Int, XEntry>()
    private val cache = HashMap<Int, PdfObj>()
    private val objStmCache = HashMap<Int, Pair<ByteBuffer, IntArray>>() // decoded data, [num0,off0,num1,off1,...] (offsets absolute)
    lateinit var trailer: PdfDict
        private set
    /** true when the xref was unusable and objects were found by scanning the whole file. */
    var reconstructed = false
        private set

    init {
        try {
            readXrefChain(findStartXref())
            if (trailer["Root"] == null) throw PdfException("no /Root")
        } catch (e: Exception) {
            reconstruct()
        }
        if (trailer["Encrypt"] != null) throw PdfException("encrypted PDF not supported")
    }

    companion object {
        fun open(f: File): PdfFile {
            val raf = RandomAccessFile(f, "r")
            val ch = raf.channel
            if (ch.size() > Int.MAX_VALUE) { raf.close(); throw PdfException("file > 2 GB") }
            val mb = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size())
            return PdfFile(mb) { raf.close() }
        }
        fun of(bytes: ByteArray) = PdfFile(ByteBuffer.wrap(bytes)) {}
    }

    override fun close() = onClose()

    private fun findStartXref(): Int {
        val n = buf.limit()
        val from = maxOf(0, n - 2048)
        val pat = "startxref".toByteArray(Charsets.ISO_8859_1)
        var i = n - pat.size
        while (i >= from) {
            var ok = true
            for (j in pat.indices) if (buf.get(i + j) != pat[j]) { ok = false; break }
            if (ok) {
                val l = PdfLexer(buf, i + pat.size, null)
                return ((l.readObject() as PdfNum).v).toInt()
            }
            i--
        }
        throw PdfException("startxref not found")
    }

    private fun readXrefChain(first: Int) {
        var off: Int? = first
        val seen = HashSet<Int>()
        var main: PdfDict? = null
        while (off != null && seen.add(off)) {
            val t = readXrefSection(off)
            if (main == null) main = t
            (t["XRefStm"] as? PdfNum)?.let { readXrefSection(it.v.toInt()) }
            off = (t["Prev"] as? PdfNum)?.v?.toInt()
        }
        trailer = main ?: throw PdfException("no trailer")
        // Linearized files: the first-page trailer may lack nothing, but merge /Root from later ones just in case.
    }

    /** Reads one xref section (table or stream) and returns its trailer dictionary. */
    private fun readXrefSection(off: Int): PdfDict {
        val lx = PdfLexer(buf, off, this)
        if (lx.peekKeyword("xref")) {
            lx.pos += 4
            while (true) {
                lx.skipWs()
                if (lx.peekKeyword("trailer")) { lx.pos += 7; break }
                val start = (lx.readObject() as PdfNum).v.toInt()
                val count = (lx.readObject() as PdfNum).v.toInt()
                for (k in 0 until count) {
                    val o = (lx.readObject() as PdfNum).v.toLong()
                    lx.readObject() // generation
                    val type = (lx.readObject() as PdfKeyword).v
                    val num = start + k
                    if (type == "n" && num !in xref && o > 0) xref[num] = XEntry.Offset(o.toInt())
                }
            }
            return lx.readObject() as PdfDict
        }
        val obj = parseIndirectAt(off).second
        val st = obj as? PdfStream ?: throw PdfException("xref stream expected at $off")
        if ((st.dict["Type"] as? PdfName)?.v != "XRef") throw PdfException("not an XRef stream")
        val data = decode(st)
        val w = (st.dict["W"] as PdfArray).items.map { (it as PdfNum).v.toInt() }
        val size = (st.dict["Size"] as PdfNum).v.toInt()
        val index = (st.dict["Index"] as? PdfArray)?.items?.map { (it as PdfNum).v.toInt() } ?: listOf(0, size)
        var p = 0
        fun field(width: Int, def: Long): Long {
            if (width == 0) return def
            var v = 0L
            repeat(width) { v = (v shl 8) or (data[p++].toLong() and 0xFF) }
            return v
        }
        var i = 0
        while (i + 1 < index.size) {
            val start = index[i]; val count = index[i + 1]
            for (k in 0 until count) {
                if (p + w.sum() > data.size) break
                val type = field(w[0], 1); val f2 = field(w[1], 0); val f3 = field(w[2], 0)
                val num = start + k
                if (num in xref) continue
                when (type) {
                    1L -> xref[num] = XEntry.Offset(f2.toInt())
                    2L -> xref[num] = XEntry.InStream(f2.toInt(), f3.toInt())
                }
            }
            i += 2
        }
        return st.dict
    }

    private fun parseIndirectAt(off: Int, b: ByteBuffer = buf): Pair<Int, PdfObj> {
        val lx = PdfLexer(b, off, this)
        val num = (lx.readObject() as PdfNum).v.toInt()
        lx.readObject() // gen
        val kw = lx.readObject()
        if (kw != PdfKeyword("obj")) throw PdfException("'obj' expected at $off")
        return num to lx.readObject()
    }

    /** Full-file scan used when the xref is broken. */
    private fun reconstruct() {
        reconstructed = true
        xref.clear(); cache.clear()
        val n = buf.limit()
        var lastTrailer: PdfDict? = null
        var catalog: Int? = null
        var i = 0
        val objStms = ArrayList<Int>()
        while (i < n - 4) {
            val c = buf.get(i).toInt()
            if (c == 'o'.code && buf.get(i + 1) == 'b'.code.toByte() && buf.get(i + 2) == 'j'.code.toByte()) {
                // walk back over "num gen "
                var j = i - 1
                while (j > 0 && buf.get(j) == ' '.code.toByte()) j--
                while (j > 0 && buf.get(j) in '0'.code.toByte()..'9'.code.toByte()) j--
                while (j > 0 && buf.get(j) == ' '.code.toByte()) j--
                while (j > 0 && buf.get(j) in '0'.code.toByte()..'9'.code.toByte()) j--
                val s = j + 1
                try {
                    val (num, obj) = parseIndirectAt(s)
                    xref[num] = XEntry.Offset(s) // later definitions win
                    if (obj is PdfDict && (obj["Type"] as? PdfName)?.v == "Catalog") catalog = num
                    if (obj is PdfStream) {
                        when ((obj.dict["Type"] as? PdfName)?.v) {
                            "ObjStm" -> objStms.add(num)
                            "XRef" -> if (obj.dict["Root"] != null) lastTrailer = obj.dict
                        }
                    }
                } catch (_: Exception) { }
            } else if (c == 't'.code && PdfLexer(buf, i, null).peekKeyword("trailer")) {
                try { lastTrailer = PdfLexer(buf, i + 7, this).readObject() as PdfDict } catch (_: Exception) { }
            }
            i++
        }
        for (s in objStms) {
            val (_, idx) = objStm(s)
            for (k in 0 until idx.size / 2) {
                val num = idx[2 * k]
                if (num !in xref) xref[num] = XEntry.InStream(s, k)
            }
        }
        cache.clear()
        val t = lastTrailer?.map?.toMutableMap() ?: HashMap()
        if (t["Root"] == null && catalog != null) t["Root"] = PdfRef(catalog!!, 0)
        if (t["Root"] == null) throw PdfException("cannot reconstruct: no catalog")
        trailer = PdfDict(t)
    }

    private fun objStm(num: Int): Pair<ByteBuffer, IntArray> = objStmCache.getOrPut(num) {
        val st = getObject(num) as? PdfStream ?: throw PdfException("object stream $num missing")
        val data = ByteBuffer.wrap(decode(st))
        val n = (st.dict["N"] as PdfNum).v.toInt()
        val first = (st.dict["First"] as PdfNum).v.toInt()
        val lx = PdfLexer(data, 0, this)
        val idx = IntArray(2 * n)
        for (k in 0 until n) {
            idx[2 * k] = (lx.readObject() as PdfNum).v.toInt()
            idx[2 * k + 1] = first + (lx.readObject() as PdfNum).v.toInt()
        }
        data to idx
    }

    fun getObject(num: Int): PdfObj {
        cache[num]?.let { return it }
        val obj = when (val e = xref[num]) {
            null -> PdfNull
            is XEntry.Offset -> parseIndirectAt(e.off).second
            is XEntry.InStream -> {
                val (data, idx) = objStm(e.stm)
                if (e.idx * 2 + 1 >= idx.size) PdfNull
                else PdfLexer(data, idx[2 * e.idx + 1], this).readObject()
            }
        }
        cache[num] = obj
        return obj
    }

    fun resolve(o: PdfObj?): PdfObj? {
        var x = o
        var guard = 0
        while (x is PdfRef && guard++ < 32) x = getObject(x.num)
        return x
    }

    fun dict(o: PdfObj?): PdfDict? = when (val r = resolve(o)) {
        is PdfDict -> r
        is PdfStream -> r.dict
        else -> null
    }

    /** Numbers may legally be written as strings by some producers (TerraGo, GDAL OGC_BP). */
    fun num(o: PdfObj?): Double? = when (val r = resolve(o)) {
        is PdfNum -> r.v
        is PdfStr -> r.text.trim().toDoubleOrNull()
        else -> null
    }

    fun nums(o: PdfObj?): DoubleArray? {
        val a = resolve(o) as? PdfArray ?: return null
        val out = DoubleArray(a.items.size)
        for (i in out.indices) out[i] = num(a.items[i]) ?: return null
        return out
    }

    fun decode(st: PdfStream): ByteArray {
        val raw = ByteArray(st.length)
        for (i in raw.indices) raw[i] = st.buf.get(st.start + i)
        val filters = when (val f = resolve(st.dict["Filter"])) {
            is PdfName -> listOf(f.v)
            is PdfArray -> f.items.map { (resolve(it) as PdfName).v }
            else -> emptyList()
        }
        val parms = when (val p = resolve(st.dict["DecodeParms"])) {
            is PdfDict -> listOf(p)
            is PdfArray -> p.items.map { resolve(it) as? PdfDict }
            else -> emptyList()
        }
        var data = raw
        filters.forEachIndexed { i, f ->
            data = when (f) {
                "FlateDecode", "Fl" -> predict(inflate(data), parms.getOrNull(i))
                "ASCIIHexDecode", "AHx" -> (PdfLexer(ByteBuffer.wrap(("<" + String(data, Charsets.ISO_8859_1)).toByteArray(Charsets.ISO_8859_1)), 0, null).readObject() as PdfStr).bytes
                else -> throw PdfException("unsupported filter $f")
            }
        }
        return data
    }

    private fun inflate(input: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(input)
        val out = ByteArrayOutputStream(input.size * 4)
        val chunk = ByteArray(65536)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(chunk)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                out.write(chunk, 0, n)
            }
        } catch (_: DataFormatException) { /* keep what was decoded (truncated streams are common) */ }
        finally { inf.end() }
        return out.toByteArray()
    }

    private fun predict(data: ByteArray, p: PdfDict?): ByteArray {
        val pred = num(p?.get("Predictor"))?.toInt() ?: 1
        if (pred < 10) return data // TIFF predictor 2 is never used for xref/objstm in practice
        val colors = num(p?.get("Colors"))?.toInt() ?: 1
        val bpc = num(p?.get("BitsPerComponent"))?.toInt() ?: 8
        val cols = num(p?.get("Columns"))?.toInt() ?: 1
        val bpp = maxOf(1, colors * bpc / 8)
        val row = (colors * bpc * cols + 7) / 8
        val out = ByteArrayOutputStream(data.size)
        val prev = ByteArray(row)
        val cur = ByteArray(row)
        var p0 = 0
        while (p0 + 1 + row <= data.size) {
            val type = data[p0].toInt()
            System.arraycopy(data, p0 + 1, cur, 0, row)
            for (i in 0 until row) {
                val a = if (i >= bpp) cur[i - bpp].toInt() and 0xFF else 0
                val b = prev[i].toInt() and 0xFF
                val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                val x = cur[i].toInt() and 0xFF
                cur[i] = when (type) {
                    1 -> x + a
                    2 -> x + b
                    3 -> x + (a + b) / 2
                    4 -> {
                        val pp = a + b - c
                        val pa = Math.abs(pp - a); val pb = Math.abs(pp - b); val pc = Math.abs(pp - c)
                        x + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                    }
                    else -> x
                }.toByte()
            }
            out.write(cur, 0, row)
            System.arraycopy(cur, 0, prev, 0, row)
            p0 += 1 + row
        }
        return out.toByteArray()
    }

    // ---- page tree ----
    class Page(val dict: PdfDict, val mediaBox: DoubleArray, val cropBox: DoubleArray?, val rotate: Int, val userUnit: Double)

    fun pageCount(): Int = num(dict(dict(trailer["Root"])?.get("Pages"))?.get("Count"))?.toInt() ?: 0

    fun page(index: Int): Page {
        val root = dict(trailer["Root"]) ?: throw PdfException("no catalog")
        var node = dict(root["Pages"]) ?: throw PdfException("no page tree")
        var mb: DoubleArray? = null; var cb: DoubleArray? = null; var rot: Int? = null
        var remaining = index
        var guard = 0
        while (guard++ < 64) {
            nums(node["MediaBox"])?.let { mb = it }
            nums(node["CropBox"])?.let { cb = it }
            num(node["Rotate"])?.let { rot = it.toInt() }
            if ((node["Type"] as? PdfName)?.v == "Page" || node["Kids"] == null) {
                return Page(node, mb ?: doubleArrayOf(0.0, 0.0, 612.0, 792.0), cb, ((rot ?: 0) % 360 + 360) % 360, num(node["UserUnit"]) ?: 1.0)
            }
            val kids = resolve(node["Kids"]) as PdfArray
            var next: PdfDict? = null
            for (k in kids.items) {
                val kd = dict(k) ?: continue
                val cnt = if ((kd["Type"] as? PdfName)?.v == "Pages") num(kd["Count"])?.toInt() ?: 1 else 1
                if (remaining < cnt) { next = kd; break }
                remaining -= cnt
            }
            node = next ?: throw PdfException("page $index not found")
        }
        throw PdfException("page tree too deep")
    }
}
