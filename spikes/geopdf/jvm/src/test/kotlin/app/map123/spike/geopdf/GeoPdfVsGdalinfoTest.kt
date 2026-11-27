package app.map123.spike.geopdf

import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSBase
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.cos.COSNumber
import org.apache.pdfbox.cos.COSObject
import org.apache.pdfbox.cos.COSString
import org.apache.pdfbox.pdmodel.PDDocument
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Spike R-2, step 2: corners from our parser vs gdalinfo (GDAL 3.11.4 + PDFium, ubuntu-full).
 * Truth files (*.gdalinfo.json) are produced by scripts/make-truth.sh.
 */
class GeoPdfVsGdalinfoTest {
    private val data = File(System.getProperty("geopdf.data") ?: "../data")
    private val tolPx = 1.0

    private class Truth(json: JSONObject) {
        val w: Int; val h: Int; val gt: DoubleArray; val neatline: List<Pt>; val wkt: String
        init {
            val s = json.getJSONArray("size"); w = s.getInt(0); h = s.getInt(1)
            val g = json.getJSONArray("geoTransform"); gt = DoubleArray(6) { g.getDouble(it) }
            val nl = json.optJSONObject("metadata")?.optJSONObject("")?.optString("NEATLINE") ?: ""
            neatline = Regex("([-0-9.eE+]+) ([-0-9.eE+]+)").findAll(nl).map { Pt(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()) }.toList()
            wkt = json.getJSONObject("coordinateSystem").getString("wkt")
        }
        fun geo(px: Double, py: Double) = Pt(gt[0] + px * gt[1] + py * gt[2], gt[3] + px * gt[4] + py * gt[5])
        /** CRS delta -> pixel delta (inverse of the GT's linear part, handles rotated GTs). */
        fun toPx(dX: Double, dY: Double): Pt {
            val det = gt[1] * gt[5] - gt[2] * gt[4]
            return Pt((gt[5] * dX - gt[2] * dY) / det, (-gt[4] * dX + gt[1] * dY) / det)
        }
    }

    data class Row(val file: String, val enc: String, val crs: String, val cornerPx: Double, val cornerM: Double, val neatPx: Double, val ms: Long, val ok: Boolean, val note: String)

    private fun pdfs(): List<File> = listOf("synthetic", "real").flatMap { d ->
        File(data, d).listFiles { f -> f.name.endsWith(".pdf") && File(f.path.removeSuffix(".pdf") + ".gdalinfo.json").exists() }?.sortedBy { it.name }?.toList() ?: emptyList()
    }

    private fun transformOf(g: GeoRef): Pair<Affine?, String> = when (g) {
        is GeoRef.OgcBp -> g.transform to (g.crs.epsg?.let { "EPSG:$it" } ?: "WKT")
        is GeoRef.Iso32000 -> {
            val proj = Tm.projector(g.crs.wkt, g.crs.epsg)
            if (proj == null) null to "unsupported-in-test"
            else Affine.fit(g.gcps.map { it.page }, g.gcps.map { proj(it.lat, it.lon) }) to (g.crs.epsg?.let { "EPSG:$it" } ?: "WKT")
        }
    }

    @Test
    fun cornersMatchGdalinfo() {
        val files = pdfs()
        assertTrue("no test PDFs with truth under $data (run scripts)", files.isNotEmpty())
        val rows = ArrayList<Row>()
        for (f in files) {
            val truth = Truth(JSONObject(File(f.path.removeSuffix(".pdf") + ".gdalinfo.json").readText()))
            val t0 = System.nanoTime()
            val page = try { GeoPdfReader.read(f) } catch (e: Exception) {
                rows += Row(f.name, "-", "-", Double.NaN, Double.NaN, Double.NaN, 0, false, "parse error: ${e.message}"); continue
            }
            val ms = (System.nanoTime() - t0) / 1_000_000
            if (page.georefs.isEmpty()) { rows += Row(f.name, "none", "-", Double.NaN, Double.NaN, Double.NaN, ms, false, "no georef found"); continue }
            val mb = page.mediaBox
            fun pageOf(px: Double, py: Double) = Pt(mb[0] + px / truth.w * (mb[2] - mb[0]), mb[3] - py / truth.h * (mb[3] - mb[1]))
            val primary = listOfNotNull(page.iso, page.ogc)
            for (g in page.georefs - primary.toSet()) {
                rows += Row(f.name, if (g is GeoRef.Iso32000) "ISO32000 (inset)" else "OGC_BP (inset)", g.crs.description ?: "-",
                    Double.NaN, Double.NaN, Double.NaN, ms, true, "inset frame '${g.crs.description}': parsed, not compared (gdalinfo only reports the main frame)")
            }
            for (g in primary) {
                val enc = if (g is GeoRef.Iso32000) "ISO32000" else "OGC_BP"
                val (tr, crs) = transformOf(g)
                if (tr == null) { rows += Row(f.name, enc, crs, Double.NaN, Double.NaN, Double.NaN, ms, false, "no projection"); continue }
                var maxPx = 0.0; var maxM = 0.0
                for ((px, py) in listOf(0.0 to 0.0, truth.w.toDouble() to 0.0, 0.0 to truth.h.toDouble(), truth.w.toDouble() to truth.h.toDouble())) {
                    val a = tr.apply(pageOf(px, py)); val b = truth.geo(px, py)
                    val d = truth.toPx(a.x - b.x, a.y - b.y)
                    maxPx = max(maxPx, max(abs(d.x), abs(d.y))); maxM = max(maxM, hypot(a.x - b.x, a.y - b.y))
                }
                // neatline: each gdalinfo NEATLINE vertex vs nearest parser neatline vertex
                val ours = g.neatline.map { tr.apply(it) }
                var neat = 0.0
                for (v in truth.neatline) {
                    val best = ours.minOf { o -> val d = truth.toPx(o.x - v.x, o.y - v.y); max(abs(d.x), abs(d.y)) }
                    neat = max(neat, best)
                }
                val epsgOk = g.crs.epsg == null || truth.wkt.trimEnd().removeSuffix("]").trimEnd().endsWith("ID[\"EPSG\",${g.crs.epsg}]")
                val ok = maxPx <= tolPx && neat <= tolPx && epsgOk
                rows += Row(f.name, enc, crs, maxPx, maxM, neat, ms, ok, if (epsgOk) "" else "EPSG mismatch vs gdalinfo")
            }
        }
        val sb = StringBuilder("| File | Encoding | CRS | max corner Δ (px) | max corner Δ (m/°) | neatline Δ (px) | parse ms | result | note |\n|---|---|---|---|---|---|---|---|---|\n")
        for (r in rows) sb.append("| ${r.file} | ${r.enc} | ${r.crs} | ${fmt(r.cornerPx)} | ${fmt(r.cornerM)} | ${fmt(r.neatPx)} | ${r.ms} | ${if (r.ok) "PASS" else "FAIL"} | ${r.note} |\n")
        println(sb)
        File("build").mkdirs(); File("build/geopdf-results.md").writeText(sb.toString())
        val bad = rows.filter { !it.ok }
        if (bad.isNotEmpty()) fail("failing: " + bad.joinToString { "${it.file}/${it.enc}: ${it.note}" })
        // R-1b: both mandatory variants must be present and pass
        assertTrue(rows.any { it.file == "iso.pdf" && it.enc == "ISO32000" && it.ok })
        assertTrue(rows.any { it.file == "ogc.pdf" && it.enc == "OGC_BP" && it.ok })
    }

    private fun fmt(d: Double) = if (d.isNaN()) "-" else if (d < 1e-3) String.format("%.1e", d) else String.format("%.4f", d)

    // ---------------------------------------------------------------------------------------
    // Cross-check with Apache PDFBox 2.0.32 (JVM proxy for PdfBox-Android, which ports 2.0.x and
    // keeps the COS API under com.tom_roush.pdfbox.cos). Raw georef arrays must be identical.
    // ---------------------------------------------------------------------------------------
    @Test
    fun pdfboxReadsSameRawValues() {
        val report = StringBuilder()
        for (f in pdfs()) {
            val ours = GeoPdfReader.read(f)
            val t0 = System.nanoTime()
            PDDocument.load(f).use { doc ->
                val pg = doc.getPage(0).cosObject
                val vp = (pg.getDictionaryObject(COSName.getPDFName("VP")) as? COSArray)?.let { deref(it.get(0)) as? COSDictionary }
                val measure = vp?.getDictionaryObject(COSName.getPDFName("Measure")) as? COSDictionary
                val gpts = (measure?.getDictionaryObject(COSName.getPDFName("GPTS")) as? COSArray)?.let { nums(it) }
                val lgi = pg.getDictionaryObject(COSName.getPDFName("LGIDict")).let { if (it is COSArray) deref(it.get(0)) else it } as? COSDictionary
                val ctm = (lgi?.getDictionaryObject(COSName.getPDFName("CTM")) as? COSArray)?.let { nums(it) }
                val ms = (System.nanoTime() - t0) / 1_000_000
                ours.iso?.let { iso ->
                    val mine = iso.gcps.flatMap { listOf(it.lat, it.lon) }
                    assertTrue("${f.name}: GPTS differ", gpts != null && gpts.size >= mine.size && mine.indices.all { abs(mine[it] - gpts[it]) < 1e-12 })
                }
                ours.ogc?.ctm?.let { c ->
                    val mine = listOf(c.a, c.b, c.c, c.d, c.e, c.f)
                    assertTrue("${f.name}: CTM differ", ctm != null && mine.indices.all { abs(mine[it] - ctm[it]) < 1e-9 })
                }
                report.append("${f.name}: PDFBox ok (load+lookup $ms ms)\n")
            }
        }
        println(report)
    }

    private fun deref(b: COSBase?): COSBase? = if (b is COSObject) b.getObject() else b
    private fun nums(a: COSArray): List<Double> = (0 until a.size()).map {
        when (val x = deref(a.get(it))) {
            is COSNumber -> x.doubleValue()
            is COSString -> x.string.trim().toDouble() // CTM entries are strings in OGC_BP files
            else -> Double.NaN
        }
    }
}
