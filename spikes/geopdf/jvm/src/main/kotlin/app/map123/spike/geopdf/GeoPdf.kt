package app.map123.spike.geopdf

import java.io.File
import kotlin.math.abs

/** A point in PDF user space (points, y up), as written in the file. */
data class Pt(val x: Double, val y: Double)

/** CRS as found in the file. The app resolves it with PROJ (GDAL/OSR from spike R-1). */
data class CrsInfo(val epsg: Int?, val wkt: String?, val description: String? = null)

sealed class GeoRef {
    /** Map area polygon in page user space. */
    abstract val neatline: List<Pt>
    abstract val crs: CrsInfo

    /**
     * Adobe ISO 32000 extension: /VP -> /Viewport (/BBox) -> /Measure /Subtype /GEO.
     * [gcps] pair page points with geographic (lat, lon) in the GCS's datum. To get CRS
     * coordinates, project lat/lon with PROJ, then fit an affine transform ([Affine.fit]).
     */
    data class Iso32000(
        val bbox: DoubleArray,
        override val neatline: List<Pt>,
        val gcps: List<Gcp>,
        override val crs: CrsInfo,
    ) : GeoRef()

    /** OGC Best Practice (TerraGo "LGIDict"): /CTM maps page user space straight to CRS units. */
    data class OgcBp(
        val ctm: Affine?,
        val registration: List<Pair<Pt, Pt>>, // page point -> CRS point (used when /CTM is absent)
        override val neatline: List<Pt>,
        val projection: Map<String, String>,
        override val crs: CrsInfo,
    ) : GeoRef() {
        /** page -> CRS. Uses /CTM, else an affine fit through /Registration. */
        val transform: Affine
            get() = ctm ?: Affine.fit(registration.map { it.first }, registration.map { it.second })
    }
}

data class Gcp(val page: Pt, val lat: Double, val lon: Double)

/** x' = a*x + c*y + e ; y' = b*x + d*y + f  (PDF matrix order). */
data class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun apply(p: Pt) = Pt(a * p.x + c * p.y + e, b * p.x + d * p.y + f)

    companion object {
        /** Least-squares affine fit (>= 3 points). Exact for 3 points or a truly affine set. */
        fun fit(src: List<Pt>, dst: List<Pt>): Affine {
            require(src.size >= 3 && src.size == dst.size) { "need >= 3 point pairs" }
            // centre for numerical stability
            val sx = src.sumOf { it.x } / src.size; val sy = src.sumOf { it.y } / src.size
            val dx = dst.sumOf { it.x } / dst.size; val dy = dst.sumOf { it.y } / dst.size
            var sxx = 0.0; var sxy = 0.0; var syy = 0.0
            var xX = 0.0; var yX = 0.0; var xY = 0.0; var yY = 0.0
            for (i in src.indices) {
                val x = src[i].x - sx; val y = src[i].y - sy
                val X = dst[i].x - dx; val Y = dst[i].y - dy
                sxx += x * x; sxy += x * y; syy += y * y
                xX += x * X; yX += y * X; xY += x * Y; yY += y * Y
            }
            val det = sxx * syy - sxy * sxy
            require(Math.abs(det) > 1e-12) { "degenerate control points" }
            val a = (xX * syy - yX * sxy) / det
            val c = (yX * sxx - xX * sxy) / det
            val b = (xY * syy - yY * sxy) / det
            val d = (yY * sxx - xY * sxy) / det
            return Affine(a, b, c, d, dx - a * sx - c * sy, dy - b * sx - d * sy)
        }
    }
}

data class GeoPage(
    val mediaBox: DoubleArray,
    val cropBox: DoubleArray?,
    val rotate: Int,
    val userUnit: Double,
    val georefs: List<GeoRef>,
    /** Georef frames that were present but malformed, with the reason they were skipped. */
    val warnings: List<String> = emptyList(),
) {
    /** Main map frame per encoding = largest area (GDAL picks the largest /VP BBox too). Others are insets. */
    val iso: GeoRef.Iso32000? get() = georefs.filterIsInstance<GeoRef.Iso32000>().maxByOrNull { area(it.neatline) }
    val ogc: GeoRef.OgcBp? get() = georefs.filterIsInstance<GeoRef.OgcBp>().maxByOrNull { area(it.neatline) }

    private fun area(p: List<Pt>): Double {
        var s = 0.0
        for (i in p.indices) { val a = p[i]; val b = p[(i + 1) % p.size]; s += a.x * b.y - b.x * a.y }
        return Math.abs(s) / 2
    }
}

object GeoPdfReader {
    /**
     * Malformed PDF structure -> [PdfException]. A malformed georef *frame* (bad /GPTS, too few points, ...)
     * is skipped and reported in [GeoPage.warnings], so one broken inset does not hide the main map.
     */
    fun read(file: File, pageIndex: Int = 0): GeoPage = PdfFile.open(file).use { read(it, pageIndex) }

    fun read(pdf: PdfFile, pageIndex: Int = 0): GeoPage = PdfFile.guarded("georef of page $pageIndex") {
        val page = pdf.page(pageIndex)
        val out = ArrayList<GeoRef>()
        val warn = ArrayList<String>()
        readIso(pdf, page, out, warn)
        readOgc(pdf, page, out, warn)
        GeoPage(page.mediaBox, page.cropBox, page.rotate, page.userUnit, out, warn)
    }

    private fun readIso(pdf: PdfFile, page: PdfFile.Page, out: MutableList<GeoRef>, warn: MutableList<String>) {
        val vps = pdf.resolve(page.dict["VP"]) as? PdfArray ?: return
        for ((vi, v) in vps.items.withIndex()) {
            val vp = pdf.dict(v) ?: continue
            val measure = pdf.dict(vp["Measure"]) ?: continue
            if ((pdf.resolve(measure["Subtype"]) as? PdfName)?.v != "GEO") continue
            val bbox = pdf.nums(vp["BBox"])?.takeIf { it.size == 4 } ?: run { warn += "VP[$vi]: /BBox missing or not 4 numbers"; null } ?: continue
            // The unit square is anchored to BBox *as written*: (0,0) -> (b0,b1), (1,1) -> (b2,b3).
            // Do NOT normalise the rectangle: Esri ArcGIS writes [x1 yTop x2 yBottom] and only the
            // as-written order gives a north-up map (same as GDAL's ParseVP/ParseMeasure).
            val (x0, y0, x1) = Triple(bbox[0], bbox[1], bbox[2]); val y1 = bbox[3]
            fun unit(u: Double, w: Double) = Pt(x0 + u * (x1 - x0), y0 + w * (y1 - y0))
            val gpts = pdf.nums(measure["GPTS"]) ?: run { warn += "VP[$vi]: /GPTS missing or has a non-numeric entry"; null } ?: continue
            val bounds = pdf.nums(measure["Bounds"]) ?: doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 0.0)
            // /LPTS is optional; when absent the GPTS correspond to /Bounds.
            val lpts = pdf.nums(measure["LPTS"]) ?: bounds
            val n = minOf(gpts.size, lpts.size) / 2
            if (n < 3) { warn += "VP[$vi]: need >= 3 control points, have $n"; continue }
            if ((0 until n).any { abs(gpts[2 * it]) > 90.0 || abs(gpts[2 * it + 1]) > 360.0 }) { warn += "VP[$vi]: /GPTS outside lat/lon range"; continue }
            val gcps = (0 until n).map { i -> Gcp(unit(lpts[2 * i], lpts[2 * i + 1]), gpts[2 * i], gpts[2 * i + 1]) }
            val gcs = pdf.dict(measure["GCS"])
            val crs = CrsInfo(
                epsg = pdf.num(gcs?.get("EPSG"))?.toInt(),
                wkt = (pdf.resolve(gcs?.get("WKT")) as? PdfStr)?.text,
                description = (pdf.resolve(vp["Name"]) as? PdfStr)?.textString,
            )
            val neat = (0 until bounds.size / 2).map { unit(bounds[2 * it], bounds[2 * it + 1]) }
            out.add(GeoRef.Iso32000(doubleArrayOf(x0, y0, x1, y1), neat, gcps, crs))
        }
    }

    private fun readOgc(pdf: PdfFile, page: PdfFile.Page, out: MutableList<GeoRef>, warn: MutableList<String>) {
        val lgi = pdf.resolve(page.dict["LGIDict"]) ?: return
        val dicts = when (lgi) {
            is PdfArray -> lgi.items.mapNotNull { pdf.dict(it) }
            else -> listOfNotNull(pdf.dict(lgi))
        }
        for (d in dicts) {
            val ctm = pdf.nums(d["CTM"])?.takeIf { it.size == 6 }?.let { Affine(it[0], it[1], it[2], it[3], it[4], it[5]) }
            val reg = (pdf.resolve(d["Registration"]) as? PdfArray)?.items?.mapNotNull { r ->
                val v = pdf.nums(r)?.takeIf { it.size >= 4 } ?: return@mapNotNull null
                Pt(v[0], v[1]) to Pt(v[2], v[3])
            } ?: emptyList()
            if (ctm == null && reg.size < 3) { warn += "LGIDict: no /CTM and fewer than 3 /Registration points"; continue }
            if (ctm == null && runCatching { Affine.fit(reg.map { it.first }, reg.map { it.second }) }.isFailure) {
                warn += "LGIDict: /Registration points are degenerate"; continue
            }
            val nl = pdf.nums(d["Neatline"])
            val neat = if (nl != null && nl.size >= 6) (0 until nl.size / 2).map { Pt(nl[2 * it], nl[2 * it + 1]) }
            else page.mediaBox.let { listOf(Pt(it[0], it[1]), Pt(it[0], it[3]), Pt(it[2], it[3]), Pt(it[2], it[1])) }
            val projD = pdf.dict(d["Projection"])
            val proj = LinkedHashMap<String, String>()
            projD?.map?.forEach { (k, v) ->
                when (val r = pdf.resolve(v)) {
                    is PdfStr -> proj[k] = r.text; is PdfName -> proj[k] = r.v; is PdfNum -> proj[k] = r.v.toString()
                    is PdfDict -> proj[k] = r.map.toString() // e.g. custom /Datum dictionaries
                    else -> {}
                }
            }
            val crs = CrsInfo(epsg = ogcEpsg(proj), wkt = proj["WKT"], description = (pdf.resolve(d["Description"]) as? PdfStr)?.textString)
            out.add(GeoRef.OgcBp(ctm, reg, neat, proj, crs))
        }
    }

    /**
     * Maps the common OGC-BP projection codes to EPSG. Anything else needs a PROJ string built
     * from the /Projection parameters (not done in the spike; documented as a known limitation).
     */
    fun ogcEpsg(p: Map<String, String>): Int? {
        val datum = p["Datum"]?.uppercase()
        val wgs = datum == null || datum.startsWith("WGE") || datum == "WGS84"
        val nad83 = datum != null && datum.startsWith("NAR")
        val nad27 = datum != null && datum.startsWith("NAS")
        return when (p["ProjectionType"]?.uppercase()) {
            "GEOGRAPHIC", "GEODETIC" -> when { wgs -> 4326; nad83 -> 4269; nad27 -> 4267; else -> null }
            "UT" -> {
                val z = p["Zone"]?.toDoubleOrNull()?.toInt() ?: return null
                val south = p["Hemisphere"]?.uppercase() == "S"
                when {
                    wgs -> (if (south) 32700 else 32600) + z
                    nad83 && !south -> 26900 + z
                    nad27 && !south -> 26700 + z
                    else -> null
                }
            }
            else -> null
        }
    }
}
