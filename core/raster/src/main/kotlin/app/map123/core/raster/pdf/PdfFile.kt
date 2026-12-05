package app.map123.core.raster.pdf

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
 * Never decodes page content or image streams. Hostile input ends in PdfException: nesting, object,
 * string, decoded-size, xref-size and total-work limits are in the companion object.
 */

internal sealed class PdfObj
internal object PdfNull : PdfObj() { override fun toString() = "null" }
internal data class PdfBool(val v: Boolean) : PdfObj()
internal data class PdfNum(val v: Double) : PdfObj()
internal class PdfStr(val bytes: ByteArray) : PdfObj() {
    val text: String get() = String(bytes, Charsets.ISO_8859_1)
    /** PDF "text string": UTF-16BE with BOM, UTF-8 with BOM (PDF 2.0), else PDFDocEncoding (~Latin-1). */
    val textString: String get() = when {
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        else -> text
    }
    override fun toString() = "($text)"
}
internal data class PdfName(val v: String) : PdfObj()
internal data class PdfArray(val items: List<PdfObj>) : PdfObj()
internal data class PdfDict(val map: Map<String, PdfObj>) : PdfObj() {
    operator fun get(k: String) = map[k]
}
internal data class PdfRef(val num: Int, val gen: Int) : PdfObj()
internal class PdfStream(val dict: PdfDict, val buf: ByteBuffer, val start: Int, val length: Int) : PdfObj()
internal data class PdfKeyword(val v: String) : PdfObj()

internal open class PdfException(msg: String, cause: Throwable? = null) : Exception(msg, cause)

internal class PdfEncryptedException : PdfException("encrypted PDF not supported")

/** The xref offset does not point at the expected "num gen obj" header. */
internal class BadOffsetException(msg: String) : PdfException(msg)

internal class PdfLexer(private val buf: ByteBuffer, var pos: Int, private val doc: PdfFile?) {
    private val end = buf.limit()
    private fun at(i: Int): Int = if (i in 0 until end) buf.get(i).toInt() and 0xFF else -1
    private var depth = 0

    /** Objects read since the last reset: a hostile array cannot fill the heap. */
    var objects = 0

    private inline fun <T> nested(block: () -> T): T {
        if (++depth > PdfFile.MAX_NESTING) throw PdfException("array/dictionary nesting deeper than ${PdfFile.MAX_NESTING} at offset $pos")
        try { return block() } finally { depth-- }
    }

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
        if (++objects > PdfFile.MAX_OBJECTS) throw PdfException("object with more than ${PdfFile.MAX_OBJECTS} parts at offset $pos")
        skipWs()
        val c = at(pos)
        return when {
            c < 0 -> throw PdfException("unexpected EOF")
            c == '/'.code -> readName()
            c == '('.code -> readLiteral()
            c == '<'.code && at(pos + 1) == '<'.code -> nested { readDictOrStream() }
            c == '<'.code -> readHex()
            c == '['.code -> nested {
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
                while (isRegular(at(pos)) && pos - s < PdfFile.MAX_TOKEN) pos++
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
        while (isRegular(at(pos)) && sb.length < PdfFile.MAX_TOKEN) {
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
            val h = hex(c)
            if (h < 0) continue
            if (hi < 0) hi = h else { out.write(hi * 16 + h); hi = -1; requireString(out) }
        }
        if (hi >= 0) out.write(hi * 16)
        requireString(out)
        return PdfStr(out.toByteArray())
    }

    private fun readLiteral(): PdfStr {
        pos++
        val out = ByteArrayOutputStream()
        var depth = 1
        while (true) {
            val c = at(pos++)
            if (c < 0) break
            requireString(out)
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

    private fun requireString(out: ByteArrayOutputStream) {
        if (out.size() > PdfFile.MAX_STRING) throw PdfException("string longer than ${PdfFile.MAX_STRING} bytes at offset $pos")
    }

    private fun readNumberOrRef(): PdfObj {
        val s = pos
        pos++
        while (pos - s < PdfFile.MAX_TOKEN && (at(pos) in '0'.code..'9'.code || at(pos) == '.'.code || at(pos) == '-'.code)) pos++
        val t = token(s, pos)
        val d = t.toDoubleOrNull() ?: 0.0
        // "n g R" lookahead
        if (t.all { it in '0'..'9' }) {
            val save = pos
            skipWs()
            val gs = pos
            while (pos - gs < PdfFile.MAX_TOKEN && at(pos) in '0'.code..'9'.code) pos++
            if (pos > gs) {
                val g = token(gs, pos).toIntOrNull()
                val n = t.toIntOrNull()
                skipWs()
                if (g != null && n != null && at(pos) == 'R'.code && !isRegular(at(pos + 1))) { pos++; return PdfRef(n, g) }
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
            // An indirect /Length may be missing, cyclic or wrong: fall back to scanning for "endstream".
            val lenObj = dict["Length"]?.let { l -> if (l is PdfRef) (try { doc?.resolve(l) } catch (_: PdfException) { null }) else l }
            var len = ((lenObj as? PdfNum)?.v)?.takeIf { it >= 0 && it <= end }?.toInt() ?: -1
            if (len < 0 || start.toLong() + len > end || !endstreamNear(start + len)) {
                len = (doc?.findEndstream(buf, start) ?: scanEndstream(buf, start)) - start
            }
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

}

private val ENDSTREAM = "endstream".toByteArray(Charsets.ISO_8859_1)

/** Position of the first "endstream" keyword at or after [from], or -1. */
internal fun indexOfEndstream(buf: ByteBuffer, from: Int): Int {
    val end = buf.limit()
    var i = maxOf(0, from)
    while (i + ENDSTREAM.size <= end) {
        var ok = true
        for (j in ENDSTREAM.indices) if (buf.get(i + j) != ENDSTREAM[j]) { ok = false; break }
        if (ok) return i
        i++
    }
    return -1
}

/** End of stream data (before the EOL that precedes "endstream"), or PdfException. */
internal fun scanEndstream(buf: ByteBuffer, from: Int, kw: Int = indexOfEndstream(buf, from)): Int {
    if (kw < 0) throw PdfException("endstream not found after offset $from")
    var e = kw
    if (e > from && buf.get(e - 1).toInt() == 10) e--
    if (e > from && buf.get(e - 1).toInt() == 13) e--
    return e
}


internal class PdfFile private constructor(private val buf: ByteBuffer, private val onClose: () -> Unit) : Closeable {
    private sealed class XEntry {
        class Offset(val off: Int) : XEntry()
        class InStream(val stm: Int, val idx: Int) : XEntry()

        /** Deleted by an update: hides definitions of older sections. */
        object Free : XEntry()
    }

    private val xref = HashMap<Int, XEntry>()
    private val cache = HashMap<Int, PdfObj>()
    private val objStmCache = HashMap<Int, Pair<ByteBuffer, IntArray>>() // decoded data, [num0,off0,num1,off1,...] (offsets absolute)
    private val objStmLoading = HashSet<Int>()
    private val loading = HashSet<Int>()
    private var lookupDepth = 0
    private var decodedTotal = 0L
    private var work = 0L
    private var parseEnd = 0
    private var endstreamMemoFrom = -1
    private var endstreamMemoAt = -2
    lateinit var trailer: PdfDict
        private set
    /** true when the xref was unusable and objects were found by scanning the whole file. */
    var reconstructed = false
        private set

    /**
     * Caps on decoded (inflated) bytes: zip-bomb guard. The floor lets small files hold large, well-compressed object
     * streams (deflate reaches 1000:1) and is itself small enough for any heap.
     */
    private val maxStreamOut: Int = minOf(MAX_STREAM_OUT_ABS, maxOf(8L shl 20, 8L * buf.limit())).toInt()
    private val maxTotalOut: Long = minOf(MAX_TOTAL_OUT_ABS, maxOf(32L shl 20, 16L * buf.limit()))

    /** Bytes lexed over the life of the file; honest files stay far below. Keeps repeated scans from turning quadratic. */
    private val maxWork: Long = 16L * buf.limit() + (64L shl 20)

    init {
        try {
            readXrefChain(findStartXref())
            if (trailer["Encrypt"] == null && dict(dict(trailer["Root"])?.get("Pages")) == null) throw PdfException("no page tree")
        } catch (e: PdfEncryptedException) {
            throw e
        } catch (e: Exception) {
            reconstruct()
        }
        if (trailer["Encrypt"] != null) throw PdfEncryptedException()
    }

    companion object {
        const val MAX_NESTING = 64          // arrays/dicts; real files stay far below
        const val MAX_OBJECTS = 300_000     // parts of one direct object
        const val MAX_STRING = 4 shl 20
        const val MAX_TOKEN = 1024
        const val MAX_XREF = 500_000        // objects in the file
        const val MAX_CACHED = 4096
        const val MAX_LOOKUP_DEPTH = 12     // nested indirect-object loads (refs inside /Length, ObjStm, ...)
        const val MAX_STREAM_OUT_ABS = 32L shl 20
        const val MAX_TOTAL_OUT_ABS = 96L shl 20

        fun open(f: File): PdfFile {
            val raf = try { RandomAccessFile(f, "r") } catch (e: java.io.IOException) { throw PdfException("cannot open ${f.name}: ${e.message}", e) }
            try {
                val ch = raf.channel
                if (ch.size() > Int.MAX_VALUE) throw PdfException("file > 2 GB")
                val mb = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size())
                return guarded("open ${f.name}") { PdfFile(mb) { raf.close() } }
            } catch (e: Throwable) {
                raf.close()
                if (e is java.io.IOException) throw PdfException("cannot read ${f.name}: ${e.message}", e)
                throw e
            }
        }

        fun of(bytes: ByteArray) = guarded("open") { PdfFile(ByteBuffer.wrap(bytes)) {} }

        /** Any RuntimeException from malformed input becomes a PdfException with context. Errors are prevented by the limits, not caught. */
        internal inline fun <T> guarded(ctx: String, block: () -> T): T = try {
            block()
        } catch (e: PdfException) {
            throw e
        } catch (e: RuntimeException) {
            throw PdfException("malformed PDF ($ctx): ${e.javaClass.simpleName}: ${e.message}", e)
        }
    }

    override fun close() = onClose()

    private fun int(o: PdfObj?, what: String): Int {
        val v = (o as? PdfNum)?.v ?: throw PdfException("$what: number expected, got $o")
        if (v < Int.MIN_VALUE || v > Int.MAX_VALUE || v != Math.floor(v)) throw PdfException("$what: bad integer $v")
        return v.toInt()
    }

    private fun findStartXref(): Int {
        val n = buf.limit()
        val from = maxOf(0, n - 2048)
        val pat = "startxref".toByteArray(Charsets.ISO_8859_1)
        var i = n - pat.size
        while (i >= from) {
            var ok = true
            for (j in pat.indices) if (buf.get(i + j) != pat[j]) { ok = false; break }
            if (ok) return int(PdfLexer(buf, i + pat.size, null).readObject(), "startxref")
            i--
        }
        throw PdfException("startxref not found")
    }

    private fun spend(bytes: Int) {
        work += maxOf(0, bytes)
        if (work > maxWork) throw PdfException("gave up after reading $work bytes of a ${buf.limit()} byte file")
    }

    private fun put(num: Int, e: XEntry) {
        if (xref.size >= MAX_XREF) throw PdfException("more than $MAX_XREF objects")
        xref[num] = e
    }

    private fun readXrefChain(first: Int) {
        var off: Int? = first
        val seen = HashSet<Int>()
        var main: PdfDict? = null
        while (off != null && seen.add(off)) {
            // Free entries count only after /XRefStm of the same section: hybrid files list hidden objects as free.
            val free = ArrayList<Int>()
            val t = readXrefSection(off, free)
            if (main == null) main = t
            (t["XRefStm"] as? PdfNum)?.let { readXrefSection(int(it, "/XRefStm"), free) }
            for (n in free) if (n !in xref) put(n, XEntry.Free)
            off = (t["Prev"] as? PdfNum)?.let { int(it, "/Prev") }
        }
        trailer = main ?: throw PdfException("no trailer")
    }

    /** Reads one xref section (table or stream) and returns its trailer dictionary. */
    private fun readXrefSection(off: Int, free: MutableList<Int>): PdfDict {
        if (off !in 0 until buf.limit()) throw PdfException("xref offset $off outside file")
        val lx = PdfLexer(buf, off, this)
        if (lx.peekKeyword("xref")) {
            lx.pos += 4
            while (true) {
                lx.skipWs()
                if (lx.peekKeyword("trailer")) { lx.pos += 7; break }
                val start = int(lx.readObject(), "xref subsection start")
                val count = int(lx.readObject(), "xref subsection count")
                if (start < 0 || count < 0 || count > (buf.limit() - lx.pos) / 18) throw PdfException("bad xref subsection $start $count")
                for (k in 0 until count) {
                    lx.objects = 0
                    val from = lx.pos
                    val o = (lx.readObject() as? PdfNum)?.v ?: throw PdfException("bad xref entry")
                    lx.readObject() // generation
                    val type = (lx.readObject() as? PdfKeyword)?.v ?: throw PdfException("bad xref entry type")
                    val num = start + k
                    spend(lx.pos - from)
                    if (type == "f") { if (free.size < MAX_XREF) free += num }
                    else if (type == "n" && num !in xref && o > 0 && o < buf.limit()) put(num, XEntry.Offset(o.toInt()))
                }
            }
            return lx.readObject() as? PdfDict ?: throw PdfException("trailer dictionary expected")
        }
        val st = parseIndirectAt(off).second as? PdfStream ?: throw PdfException("xref stream expected at $off")
        if ((st.dict["Type"] as? PdfName)?.v != "XRef") throw PdfException("not an XRef stream")
        val data = decode(st)
        val wArr = (st.dict["W"] as? PdfArray)?.items ?: throw PdfException("/W missing")
        if (wArr.size != 3) throw PdfException("/W must have 3 entries, has ${wArr.size}")
        val w = wArr.map { int(it, "/W") }
        if (w.any { it !in 0..8 } || w.sum() == 0) throw PdfException("bad /W $w")
        val entryLen = w.sum()
        val size = int(st.dict["Size"], "/Size")
        val index = (st.dict["Index"] as? PdfArray)?.items?.map { int(it, "/Index") } ?: listOf(0, size)
        var p = 0
        fun field(width: Int, def: Long): Long {
            if (width == 0) return def
            var v = 0L
            repeat(width) { v = (v shl 8) or (data[p++].toLong() and 0xFF) }
            return v
        }
        var i = 0
        while (i + 1 < index.size) {
            val start = index[i]
            val count = minOf(index[i + 1], (data.size - p) / entryLen)
            if (start < 0 || count < 0) throw PdfException("bad /Index")
            for (k in 0 until count) {
                val type = field(w[0], 1); val f2 = field(w[1], 0); val f3 = field(w[2], 0)
                val num = start + k
                if (num in xref) continue
                when (type) {
                    0L -> if (free.size < MAX_XREF) free += num
                    1L -> if (f2 in 1 until buf.limit()) put(num, XEntry.Offset(f2.toInt()))
                    2L -> if (f2 in 0..Int.MAX_VALUE && f3 in 0..Int.MAX_VALUE) put(num, XEntry.InStream(f2.toInt(), f3.toInt()))
                }
            }
            i += 2
        }
        return st.dict
    }

    /** Header problems throw [BadOffsetException]; a broken object body throws a plain [PdfException]. */
    private fun parseIndirectAt(off: Int, b: ByteBuffer = buf, expect: Int? = null): Pair<Int, PdfObj> {
        if (off !in 0 until b.limit()) throw BadOffsetException("object offset $off outside file")
        val lx = PdfLexer(b, off, this)
        try {
            return parseIndirect(lx, off, expect)
        } finally {
            parseEnd = lx.pos
            spend(lx.pos - off)
        }
    }

    private fun parseIndirect(lx: PdfLexer, off: Int, expect: Int?): Pair<Int, PdfObj> {
        val num = try {
            val n = (lx.readObject() as? PdfNum)?.v
            val g = lx.readObject() as? PdfNum
            if (n == null || g == null || n != Math.floor(n) || n < 0 || n > Int.MAX_VALUE || lx.readObject() != PdfKeyword("obj")) null else n.toInt()
        } catch (_: PdfException) { null } ?: throw BadOffsetException("'num gen obj' expected at $off")
        if (expect != null && num != expect) throw BadOffsetException("xref says object $expect is at $off, found object $num")
        return num to lx.readObject()
    }

    /** "endstream" search with a one-entry memo, so a full-file scan over many unterminated streams stays linear. */
    internal fun findEndstream(b: ByteBuffer, from: Int): Int {
        if (b !== buf) return scanEndstream(b, from)
        val kw = if (endstreamMemoFrom in 0..from && (endstreamMemoAt == -1 || from <= endstreamMemoAt)) endstreamMemoAt
        else indexOfEndstream(b, from).also {
            endstreamMemoFrom = from
            endstreamMemoAt = it
            spend((if (it < 0) b.limit() else it) - from)
        }
        return scanEndstream(b, from, kw)
    }

    /**
     * Full-file scan. Runs at most once per file: when the xref is unusable, or lazily on the first bad offset.
     * The definition furthest in the file wins, whether it is direct or inside an object stream.
     */
    private fun reconstruct() {
        if (reconstructed) throw PdfException("reconstruction already attempted")
        reconstructed = true
        xref.clear()
        cache.clear()
        objStmCache.clear()
        decodedTotal = 0
        val n = buf.limit()
        val definedAt = HashMap<Int, Int>()
        val objStms = ArrayList<Pair<Int, Int>>() // number, offset
        var root: PdfDict? = null
        var encrypted = false
        var catalog: Int? = null
        fun trailer(d: PdfDict) {
            if (d["Root"] == null) return
            root = d
            if (d["Encrypt"] != null && d["Encrypt"] != PdfNull) encrypted = true
        }
        var i = 0
        while (i < n - 4) {
            val c = buf.get(i).toInt()
            if (c == 'o'.code && buf.get(i + 1) == 'b'.code.toByte() && buf.get(i + 2) == 'j'.code.toByte()) {
                val s = headerStart(i)
                try {
                    val (num, obj) = parseIndirectAt(s)
                    put(num, XEntry.Offset(s))
                    definedAt[num] = s
                    if (obj is PdfDict && (obj["Type"] as? PdfName)?.v == "Catalog") catalog = num
                    if (obj is PdfStream) {
                        when ((obj.dict["Type"] as? PdfName)?.v) {
                            "ObjStm" -> objStms += num to s
                            "XRef" -> trailer(obj.dict)
                        }
                    }
                    // A complete object is skipped whole, so "obj" inside its stream data is not taken for one.
                    if (PdfLexer(buf, parseEnd, null).let { obj is PdfStream && it.peekKeyword("endstream") || it.peekKeyword("endobj") }) {
                        i = parseEnd
                        continue
                    }
                } catch (_: PdfException) {
                    if (work > maxWork || xref.size >= MAX_XREF) throw PdfException("cannot reconstruct: too much data")
                }
            } else if (c == 't'.code && buf.get(i + 1) == 'r'.code.toByte() && PdfLexer(buf, i, null).peekKeyword("trailer")) {
                val lx = PdfLexer(buf, i + 7, this)
                try {
                    (lx.readObject() as? PdfDict)?.let { trailer(it) }
                } catch (_: PdfException) {
                }
                spend(lx.pos - i)
            }
            i++
        }
        cache.clear()
        for ((s, at) in objStms) {
            if (definedAt[s] != at) continue
            val idx = try { objStm(s).second } catch (_: PdfException) { continue } // a broken ObjStm must not sink the rest
            for (k in 0 until idx.size / 2) {
                val num = idx[2 * k]
                if (num != s && at > (definedAt[num] ?: -1)) {
                    put(num, XEntry.InStream(s, k))
                    definedAt[num] = at
                }
            }
        }
        cache.clear()
        if (encrypted) throw PdfEncryptedException()
        val t = root?.map?.toMutableMap() ?: HashMap()
        if (t["Root"] == null && catalog != null) t["Root"] = PdfRef(catalog!!, 0)
        if (t["Root"] == null) throw PdfException("cannot reconstruct: no catalog")
        trailer = PdfDict(t)
    }

    /** Start of "num gen " before the "obj" at [obj]. */
    private fun headerStart(obj: Int): Int {
        var j = obj - 1
        val min = maxOf(0, obj - 64)
        fun back(test: (Int) -> Boolean) { while (j > min && test(buf.get(j).toInt())) j-- }
        repeat(2) {
            back { it == 32 || it == 10 || it == 13 || it == 9 }
            back { it in '0'.code..'9'.code }
        }
        return if (buf.get(j).toInt() in '0'.code..'9'.code) j else j + 1
    }

    private fun objStm(num: Int): Pair<ByteBuffer, IntArray> {
        objStmCache[num]?.let { return it }
        if (!objStmLoading.add(num)) throw PdfException("object stream $num refers to itself")
        try {
            val st = getObject(num) as? PdfStream ?: throw PdfException("object stream $num missing")
            val bytes = decode(st)
            val n = int(st.dict["N"], "ObjStm $num /N")
            val first = int(st.dict["First"], "ObjStm $num /First")
            // each header pair needs at least 4 bytes ("1 0 "), so /N is bounded by the data size
            if (n < 0 || n > bytes.size / 4 + 1 || first !in 0..bytes.size) {
                throw PdfException("ObjStm $num: bad /N $n or /First $first for ${bytes.size} decoded bytes")
            }
            val data = ByteBuffer.wrap(bytes)
            val lx = PdfLexer(data, 0, this)
            val idx = IntArray(2 * n)
            for (k in 0 until n) {
                lx.objects = 0
                idx[2 * k] = int(lx.readObject(), "ObjStm $num header")
                idx[2 * k + 1] = first + int(lx.readObject(), "ObjStm $num header")
            }
            val r = data to idx
            // Decoded bytes are bounded by the file-wide cap.
            objStmCache[num] = r
            return r
        } finally {
            objStmLoading.remove(num)
        }
    }

    fun getObject(num: Int): PdfObj = guarded("object $num") {
        val hit = cache[num]
        if (hit != null) hit else {
            if (lookupDepth >= MAX_LOOKUP_DEPTH) throw PdfException("indirect object chain deeper than $MAX_LOOKUP_DEPTH")
            if (!loading.add(num)) throw PdfException("object $num refers to itself while loading")
            lookupDepth++
            try {
                val obj = try {
                    load(num)
                } catch (e: BadOffsetException) {
                    // Offsets can be wrong although the xref itself parsed (junk before %PDF, bad editors):
                    // rebuild once by scanning the file, then retry. Broken object *bodies* are not retried.
                    if (reconstructed) throw PdfException(e.message ?: "bad offset", e)
                    reconstruct()
                    load(num)
                }
                if (cache.size >= MAX_CACHED) cache.clear()
                cache[num] = obj
                obj
            } finally {
                lookupDepth--
                loading.remove(num)
            }
        }
    }

    private fun load(num: Int): PdfObj = when (val e = xref[num]) {
        null, XEntry.Free -> PdfNull
        is XEntry.Offset -> parseIndirectAt(e.off, expect = num).second
        is XEntry.InStream -> {
            val (data, idx) = objStm(e.stm)
            if (e.idx * 2 + 1 >= idx.size || idx[2 * e.idx + 1] !in 0 until data.limit()) PdfNull
            else PdfLexer(data, idx[2 * e.idx + 1], this).readObject()
        }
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
    }?.takeIf { !it.isNaN() && !it.isInfinite() }

    fun nums(o: PdfObj?): DoubleArray? {
        val a = resolve(o) as? PdfArray ?: return null
        val out = DoubleArray(a.items.size)
        for (i in out.indices) out[i] = num(a.items[i]) ?: return null
        return out
    }

    fun decode(st: PdfStream): ByteArray {
        if (st.length < 0 || st.start < 0 || st.start.toLong() + st.length > st.buf.limit()) throw PdfException("stream outside file")
        if (st.length > maxStreamOut) throw PdfException("stream of ${st.length} bytes")
        spend(st.length)
        val raw = ByteArray(st.length)
        for (i in raw.indices) raw[i] = st.buf.get(st.start + i)
        if (st.dict["F"] != null) throw PdfException("stream in another file")
        val filters = when (val f = resolve(st.dict["Filter"])) {
            is PdfName -> listOf(f.v)
            is PdfArray -> f.items.map { (resolve(it) as? PdfName)?.v ?: throw PdfException("bad /Filter entry") }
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
        decodedTotal += data.size
        if (decodedTotal > maxTotalOut) throw PdfException("decoded stream data exceeds ${maxTotalOut shr 20} MiB for this file")
        return data
    }

    private fun inflate(input: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(input)
        val out = ByteArrayOutputStream(minOf(input.size.toLong() * 4, maxStreamOut.toLong()).toInt().coerceAtLeast(32))
        val chunk = ByteArray(65536)
        try {
            while (!inf.finished()) {
                val n = inf.inflate(chunk)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                if (out.size().toLong() + n > maxStreamOut) throw PdfException("inflated stream exceeds ${maxStreamOut shr 20} MiB (zip bomb?)")
                out.write(chunk, 0, n)
            }
        } catch (_: DataFormatException) { /* keep what was decoded (truncated streams are common) */ }
        finally { inf.end() }
        return out.toByteArray()
    }

    private fun predict(data: ByteArray, p: PdfDict?): ByteArray {
        val pred = num(p?.get("Predictor"))?.toInt() ?: 1
        if (pred < 10) return data // TIFF predictor 2 is never used for xref/objstm in practice
        val colors = num(p?.get("Colors"))?.toLong() ?: 1L
        val bpc = num(p?.get("BitsPerComponent"))?.toLong() ?: 8L
        val cols = num(p?.get("Columns"))?.toLong() ?: 1L
        val rowL = (colors * bpc * cols + 7) / 8
        if (colors !in 1..32 || bpc !in 1..16 || rowL < 1 || rowL > data.size) {
            throw PdfException("bad predictor parameters (Colors $colors, BitsPerComponent $bpc, Columns $cols)")
        }
        val row = rowL.toInt()
        val bpp = maxOf(1, (colors * bpc / 8).toInt())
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

    fun pageCount(): Int = guarded("page count") { num(dict(dict(trailer["Root"])?.get("Pages"))?.get("Count"))?.toInt() ?: 0 }

    fun page(index: Int): Page = guarded("page $index") { findPage(index) }

    private fun findPage(index: Int): Page {
        val root = dict(trailer["Root"]) ?: throw PdfException("no catalog")
        var node = dict(root["Pages"]) ?: throw PdfException("no page tree")
        var mb: DoubleArray? = null
        var cb: DoubleArray? = null
        var rot: Int? = null
        var remaining = index
        var guard = 0
        while (guard++ < 64) {
            nums(node["MediaBox"])?.takeIf { it.size == 4 }?.let { mb = it }
            nums(node["CropBox"])?.takeIf { it.size == 4 }?.let { cb = it }
            num(node["Rotate"])?.let { rot = it.toInt() }
            if ((node["Type"] as? PdfName)?.v == "Page" || node["Kids"] == null) {
                return Page(node, mb ?: doubleArrayOf(0.0, 0.0, 612.0, 792.0), cb, ((rot ?: 0) % 360 + 360) % 360, num(node["UserUnit"]) ?: 1.0)
            }
            val kids = resolve(node["Kids"]) as? PdfArray ?: throw PdfException("/Kids is not an array")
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
