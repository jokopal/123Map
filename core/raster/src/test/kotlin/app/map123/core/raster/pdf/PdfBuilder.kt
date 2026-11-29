package app.map123.core.raster.pdf

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

/** Small PDFs written by hand. */
object PdfBuilder {
    fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    fun stream(dict: String, body: ByteArray) = b("<< $dict /Length ${body.size} >>\nstream\n") + body + b("\nendstream")

    fun deflate(vararg parts: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        for (p in parts) {
            d.setInput(p)
            while (!d.needsInput()) out.write(buf, 0, d.deflate(buf))
        }
        d.finish()
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    val catalog = mapOf(1 to b("<< /Type /Catalog /Pages 2 0 R >>"), 2 to b("<< /Type /Pages /Kids [3 0 R] /Count 1 >>"))

    fun page(vp: String, more: String = "/MediaBox [0 0 100 100]") = 3 to b("<< /Type /Page /Parent 2 0 R $more /VP $vp >>")

    fun viewport(bbox: String, gpts: String, crs: String = "/EPSG 4326", lpts: String = "0 1 0 0 1 0 1 1", more: String = "", measure: String = "") =
        "<< /Type /Viewport /BBox [$bbox] $more /Measure << /Type /Measure /Subtype /GEO /GPTS [$gpts] /LPTS [$lpts] /GCS << /Type /PROJCS $crs >> $measure >> >>"

    const val GPTS = "-6.8 107.5 -6.9 107.5 -6.9 107.6 -6.8 107.6"
    val goodVp = "[" + viewport("0 0 100 100", GPTS) + "]"

    /** With an uncompressed xref stream. [inStream]: object -> (ObjStm, index). The data always uses W [1 4 2]. */
    fun build(objs: Map<Int, ByteArray>, inStream: Map<Int, Pair<Int, Int>> = emptyMap(), wDict: String = "[1 4 2]", trailer: String = "", startxref: Int? = null): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(b("%PDF-1.7\n"))
        val off = HashMap<Int, Int>()
        for ((n, body) in objs.toSortedMap()) {
            off[n] = out.size()
            out.write(b("$n 0 obj\n"))
            out.write(body)
            out.write(b("\nendobj\n"))
        }
        val x = maxOf(objs.keys.maxOrNull() ?: 0, inStream.keys.maxOrNull() ?: 0) + 1
        off[x] = out.size()
        val rows = ByteArrayOutputStream()
        fun row(t: Int, f2: Int, f3: Int) {
            rows.write(t)
            for (k in 3 downTo 0) rows.write((f2 shr (8 * k)) and 0xFF)
            rows.write((f3 shr 8) and 0xFF)
            rows.write(f3 and 0xFF)
        }
        for (n in 0..x) {
            val s = inStream[n]
            if (s != null) row(2, s.first, s.second) else if (off[n] != null) row(1, off[n]!!, 0) else row(0, 0, 0)
        }
        out.write(b("$x 0 obj\n"))
        out.write(stream("/Type /XRef /Size ${x + 1} /W $wDict /Root 1 0 R $trailer", rows.toByteArray()))
        out.write(b("\nendobj\nstartxref\n${startxref ?: off[x]}\n%%EOF\n"))
        return out.toByteArray()
    }

    /** Objects with a classic xref table. */
    fun classic(objs: Map<Int, ByteArray>, trailer: String = "/Root 1 0 R"): ByteArray = update(b("%PDF-1.4\n"), objs, trailer, prev = null)

    /** Appends an incremental update: changed objects, and entries for [freed] ones. */
    fun update(base: ByteArray, objs: Map<Int, ByteArray>, trailer: String = "/Root 1 0 R", prev: Int? = startxref(base), freed: List<Int> = emptyList(), xrefStm: Int? = null): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(base)
        val off = HashMap<Int, Int>()
        for ((n, body) in objs.toSortedMap()) {
            off[n] = out.size()
            out.write(b("$n 0 obj\n"))
            out.write(body)
            out.write(b("\nendobj\n"))
        }
        val at = out.size()
        out.write(b("xref\n"))
        if (prev == null) out.write(b("0 1\n0000000000 65535 f \n"))
        for (n in (objs.keys + freed).sorted()) {
            out.write(b("$n 1\n" + (if (n in freed) "0000000000 00001 f \n" else "%010d 00000 n \n".format(off[n]))))
        }
        out.write(b("trailer\n<< /Size 20 $trailer ${prev?.let { "/Prev $it" } ?: ""} ${xrefStm?.let { "/XRefStm $it" } ?: ""} >>\nstartxref\n$at\n%%EOF\n"))
        return out.toByteArray()
    }

    fun startxref(pdf: ByteArray) = Regex("startxref\\s+(\\d+)").findAll(String(pdf, Charsets.ISO_8859_1)).last().groupValues[1].toInt()

    fun breakStartxref(pdf: ByteArray): ByteArray {
        val s = String(pdf, Charsets.ISO_8859_1)
        val i = s.lastIndexOf("startxref")
        return b(s.substring(0, i) + "startxref\n999999999\n%%EOF\n")
    }

    fun file(pdf: ByteArray): File = File.createTempFile("test", ".pdf").apply { writeBytes(pdf); deleteOnExit() }
}
