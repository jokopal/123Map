package app.map123.core.raster.pdf

import app.map123.core.raster.Affine
import app.map123.core.raster.Pt
import java.util.Locale
import kotlin.math.abs

/** CRS as the file describes it. */
internal data class PdfCrs(val epsg: Int?, val wkt: String?)

/** One georeferenced frame of a page. Page coordinates are PDF user space (points, y up). */
internal sealed class GeoRef {
    /** Map area. May be empty or degenerate. */
    abstract val neatline: List<Pt>
    abstract val crs: PdfCrs
    abstract val name: String?
    val area: Double get() = abs(neatline.indices.sumOf { i -> neatline[i].let { a -> neatline[(i + 1) % neatline.size].let { b -> a.x * b.y - b.x * a.y } } }) / 2

    /** ISO 32000 extension: /VP -> /Measure /GEO. [gcps] pair page points with latitude and longitude. */
    class Iso32000(override val neatline: List<Pt>, val gcps: List<Gcp>, override val crs: PdfCrs, override val name: String?) : GeoRef()

    /** OGC Best Practice (/LGIDict): [toCrs] maps page points to CRS units. */
    class OgcBp(val toCrs: Affine, override val neatline: List<Pt>, override val crs: PdfCrs, override val name: String?) : GeoRef()
}

internal data class Gcp(val page: Pt, val lat: Double, val lon: Double)

/** The visible page rectangle (CropBox within MediaBox) in user space, and what the viewer does to it. */
internal data class PageBox(val x0: Double, val y0: Double, val x1: Double, val y1: Double, val rotate: Int, val userUnit: Double) {
    val width get() = x1 - x0
    val height get() = y1 - y0
    private val turned get() = rotate == 90 || rotate == 270
    val displayWidth get() = if (turned) height else width
    val displayHeight get() = if (turned) width else height

    /** Pixel of the displayed page drawn [w] x [h] (y down) to user space. /Rotate turns the page clockwise. */
    fun fromPixels(w: Int, h: Int): Affine {
        val sx = displayWidth / w
        val sy = displayHeight / h
        return when (rotate) {
            90 -> Affine(0.0, sx, sy, 0.0, x0, y0)
            180 -> Affine(-sx, 0.0, 0.0, sy, x1, y0)
            270 -> Affine(0.0, -sx, -sy, 0.0, x1, y1)
            else -> Affine(sx, 0.0, 0.0, -sy, x0, y1)
        }
    }
}

internal class GeoPage(val box: PageBox, val frames: List<GeoRef>, val warnings: List<String>)

internal object GeoPdfReader {
    private const val MAX_FRAMES = 256
    private const val MAX_POINTS = 10_000

    /**
     * Broken PDF structure throws [PdfException]. A broken georef frame is skipped and reported in the warnings, so one
     * bad inset does not hide the main map.
     */
    fun read(pdf: PdfFile, index: Int): GeoPage = PdfFile.guarded("georef of page $index") {
        val page = pdf.page(index)
        val warnings = ArrayList<String>()
        val box = box(page, warnings)
        val frames = ArrayList<GeoRef>()
        readIso(pdf, page, frames, warnings)
        readOgc(pdf, page, box, frames, warnings)
        GeoPage(box, frames, warnings)
    }

    private fun box(page: PdfFile.Page, warnings: MutableList<String>): PageBox {
        fun norm(b: DoubleArray) = doubleArrayOf(minOf(b[0], b[2]), minOf(b[1], b[3]), maxOf(b[0], b[2]), maxOf(b[1], b[3]))
        fun empty(b: DoubleArray) = !(b[2] - b[0] > 1e-3 && b[3] - b[1] > 1e-3)
        val media = norm(page.mediaBox).let { if (empty(it)) doubleArrayOf(0.0, 0.0, 612.0, 792.0) else it }
        val crop = page.cropBox?.let { norm(it) }?.let { c ->
            doubleArrayOf(maxOf(c[0], media[0]), maxOf(c[1], media[1]), minOf(c[2], media[2]), minOf(c[3], media[3])).takeIf { !empty(it) }
        }
        val b = crop ?: media
        if (page.rotate % 90 != 0) warnings += "/Rotate ${page.rotate} is ignored"
        val unit = page.userUnit.takeIf { it.isFinite() && it > 0 && it <= 75_000 } ?: 1.0
        return PageBox(b[0], b[1], b[2], b[3], if (page.rotate % 90 == 0) page.rotate else 0, unit)
    }

    private fun readIso(pdf: PdfFile, page: PdfFile.Page, out: MutableList<GeoRef>, warn: MutableList<String>) {
        val vps = pdf.resolve(page.dict["VP"]) as? PdfArray ?: return
        for ((i, v) in vps.items.take(MAX_FRAMES).withIndex()) {
            val vp = pdf.dict(v) ?: continue
            val measure = pdf.dict(vp["Measure"]) ?: continue
            if ((pdf.resolve(measure["Subtype"]) as? PdfName)?.v != "GEO") continue
            val bbox = pdf.nums(vp["BBox"])?.takeIf { it.size == 4 }
            if (bbox == null) { warn += "frame $i: /BBox is missing or not 4 numbers"; continue }
            // The unit square is anchored to BBox as written: (0,0) -> (b0,b1), (1,1) -> (b2,b3). Esri writes
            // [x1 yTop x2 yBottom], and only that order gives a north-up map (GDAL does the same).
            fun unit(u: Double, w: Double) = Pt(bbox[0] + u * (bbox[2] - bbox[0]), bbox[1] + w * (bbox[3] - bbox[1]))
            val gpts = pdf.nums(measure["GPTS"])
            if (gpts == null) { warn += "frame $i: /GPTS is missing or not numeric"; continue }
            val bounds = pdf.nums(measure["Bounds"]) ?: doubleArrayOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 0.0)
            // /LPTS may lie slightly outside 0..1 (USGS); without it GPTS correspond to /Bounds.
            val lpts = pdf.nums(measure["LPTS"]) ?: bounds
            val n = minOf(gpts.size, lpts.size) / 2
            if (n !in 3..MAX_POINTS) { warn += "frame $i: $n control points"; continue }
            if ((0 until n).any { abs(gpts[2 * it]) > 90 || abs(gpts[2 * it + 1]) > 360 }) { warn += "frame $i: /GPTS outside the latitude and longitude range"; continue }
            val gcps = List(n) { Gcp(unit(lpts[2 * it], lpts[2 * it + 1]), gpts[2 * it], gpts[2 * it + 1]) }
            val gcs = pdf.dict(measure["GCS"])
            val crs = PdfCrs(pdf.num(gcs?.get("EPSG"))?.toInt(), (pdf.resolve(gcs?.get("WKT")) as? PdfStr)?.text)
            val neat = List(minOf(bounds.size / 2, MAX_POINTS)) { unit(bounds[2 * it], bounds[2 * it + 1]) }
            out += GeoRef.Iso32000(neat, gcps, crs, (pdf.resolve(vp["Name"]) as? PdfStr)?.textString)
        }
    }

    private fun readOgc(pdf: PdfFile, page: PdfFile.Page, box: PageBox, out: MutableList<GeoRef>, warn: MutableList<String>) {
        val dicts = when (val lgi = pdf.resolve(page.dict["LGIDict"])) {
            null -> return
            is PdfArray -> lgi.items.take(MAX_FRAMES).mapNotNull { pdf.dict(it) }
            else -> listOfNotNull(pdf.dict(lgi))
        }
        for ((i, d) in dicts.withIndex()) {
            val ctm = pdf.nums(d["CTM"])?.takeIf { it.size == 6 }?.let { Affine(it[0], it[1], it[2], it[3], it[4], it[5]) }
            val points = (pdf.resolve(d["Registration"]) as? PdfArray)?.items?.take(MAX_POINTS)?.mapNotNull { r ->
                pdf.nums(r)?.takeIf { it.size >= 4 }?.let { Pt(it[0], it[1]) to Pt(it[2], it[3]) }
            }.orEmpty()
            val toCrs = ctm?.takeIf { it.isUsable } ?: Affine.fit(points.map { it.first }, points.map { it.second })
            if (toCrs == null) { warn += "LGIDict $i: no usable /CTM or /Registration"; continue }
            val nl = pdf.nums(d["Neatline"])
            // An absent neatline means the whole page; an empty one is reported by the caller.
            val neat = if (nl == null) listOf(Pt(box.x0, box.y0), Pt(box.x0, box.y1), Pt(box.x1, box.y1), Pt(box.x1, box.y0))
            else List(minOf(nl.size / 2, MAX_POINTS)) { Pt(nl[2 * it], nl[2 * it + 1]) }
            val projection = LinkedHashMap<String, String>()
            pdf.dict(d["Projection"])?.map?.forEach { (k, v) ->
                when (val r = pdf.resolve(v)) {
                    is PdfStr -> projection[k] = r.text
                    is PdfName -> projection[k] = r.v
                    is PdfNum -> projection[k] = r.v.toString()
                    else -> Unit
                }
            }
            out += GeoRef.OgcBp(toCrs, neat, PdfCrs(ogcEpsg(projection), projection["WKT"]), (pdf.resolve(d["Description"]) as? PdfStr)?.textString)
        }
    }

    /** The common OGC BP projection codes. Others need a PROJ string built from the parameters: not supported. */
    fun ogcEpsg(p: Map<String, String>): Int? {
        val datum = p["Datum"]?.uppercase(Locale.ROOT)
        val wgs = datum == null || datum.startsWith("WGE") || datum == "WGS84"
        val nad83 = datum != null && datum.startsWith("NAR")
        val nad27 = datum != null && datum.startsWith("NAS")
        return when (p["ProjectionType"]?.uppercase(Locale.ROOT)) {
            "GEOGRAPHIC", "GEODETIC" -> if (wgs) 4326 else if (nad83) 4269 else if (nad27) 4267 else null
            "UT" -> {
                val zone = p["Zone"]?.trim()?.toDoubleOrNull()?.toInt()?.takeIf { it in 1..60 } ?: return null
                val south = p["Hemisphere"]?.uppercase(Locale.ROOT) == "S"
                if (wgs) (if (south) 32700 else 32600) + zone else if (nad83 && !south) 26900 + zone else if (nad27 && !south) 26700 + zone else null
            }
            else -> null
        }
    }
}
