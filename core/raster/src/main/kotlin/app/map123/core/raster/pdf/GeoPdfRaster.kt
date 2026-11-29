package app.map123.core.raster.pdf

import app.map123.core.raster.Affine
import app.map123.core.raster.BlockCache
import app.map123.core.raster.CrsNames
import app.map123.core.raster.GeoRaster
import app.map123.core.raster.LevelSize
import app.map123.core.raster.Memory
import app.map123.core.raster.Pt
import app.map123.core.raster.RasterCrs
import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.raster.RasterOptions
import app.map123.core.raster.RasterSource
import app.map123.core.raster.corrupt
import app.map123.core.raster.guarded
import java.io.File
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

/** A georeferenced PDF page: the largest map frame, clipped to its neatline, drawn at 300 dpi. */
internal object GeoPdfRaster {
    private const val DPI = 300.0
    private const val MAX_SIDE = 16384

    /** Control point error in points that is still invisible (a pixel at 300 dpi). */
    private const val EXACT = 0.25

    fun open(file: File, options: RasterOptions, crs: RasterCrs, renderers: PdfRendererFactory): GeoRaster {
        val page = read(file, options.page)
        val warnings = ArrayList(page.warnings)
        val (frame, place) = choose(page, crs, options.epsg, warnings)
        val box = page.box
        val scale = minOf(DPI / 72 * box.userUnit, MAX_SIDE / maxOf(box.displayWidth, box.displayHeight))
        val w = (box.displayWidth * scale).roundToInt().coerceIn(1, MAX_SIDE)
        val h = (box.displayHeight * scale).roundToInt().coerceIn(1, MAX_SIDE)
        val toPage = box.fromPixels(w, h)
        val clip = clip(frame, toPage, w, h, warnings)
        val source = PdfRaster(renderers.open(file, options.page), w, h, clip?.polygon)
        return GeoRaster(source, toPage.then(place.toCrs), place.epsg, warnings, clip?.bounds ?: doubleArrayOf(0.0, 0.0, w.toDouble(), h.toDouble()))
    }

    fun read(file: File, page: Int): GeoPage = try {
        PdfFile.open(file).use { pdf ->
            if (page < 0 || page >= maxOf(1, pdf.pageCount())) corrupt("page $page of ${pdf.pageCount()}")
            GeoPdfReader.read(pdf, page)
        }
    } catch (e: PdfEncryptedException) {
        throw RasterException(RasterError.ENCRYPTED, "", e)
    } catch (e: PdfException) {
        corrupt("PDF: ${e.message}", e)
    }

    class Place(val toCrs: Affine, val epsg: Int, val warning: String? = null)

    /** The largest frame. Frames of the same size (one map in two encodings) are alternatives; smaller ones are reported. */
    fun choose(page: GeoPage, crs: RasterCrs, epsg: Int?, warnings: MutableList<String>): Pair<GeoRef, Place> {
        if (page.frames.isEmpty()) throw RasterException(RasterError.NO_GEOREF, page.warnings.joinToString("; "))
        val largest = page.frames.maxOf { it.area }
        val (main, insets) = page.frames.partition { it.area >= largest * 0.98 }
        var failure: RasterException? = null
        // The CTM of OGC BP is exact, so it is tried first.
        for (f in main.sortedBy { if (it is GeoRef.OgcBp) 0 else 1 }) {
            try {
                val place = if (f is GeoRef.OgcBp) place(f, crs, epsg) else place(f as GeoRef.Iso32000, crs, epsg)
                place.warning?.let { warnings += it }
                insets.forEach { warnings += "map frame \"${it.name ?: "without name"}\" is smaller and not imported" }
                return f to place
            } catch (e: RasterException) {
                // Of two failures the one that a CRS choice can solve helps more.
                if (failure == null || e.error == RasterError.CRS_NEEDED) failure = e
            }
        }
        throw failure!!
    }

    private fun named(c: PdfCrs, warnings: MutableList<String>): Int? = c.epsg ?: c.wkt?.let { CrsNames.epsg(it, warnings) }

    private fun describe(c: PdfCrs) = c.epsg?.let { "EPSG:$it" } ?: c.wkt?.substringAfter('"')?.substringBefore('"')?.take(80) ?: "the file names no CRS"

    private fun place(f: GeoRef.OgcBp, crs: RasterCrs, chosen: Int?): Place {
        val notes = ArrayList<String>()
        val epsg = chosen ?: named(f.crs, notes) ?: throw RasterException(RasterError.CRS_NEEDED, describe(f.crs))
        if (!crs.knows(epsg)) throw RasterException(RasterError.CRS_UNSUPPORTED, "EPSG:$epsg")
        return Place(f.toCrs, epsg, notes.firstOrNull())
    }

    /**
     * Control points are latitude and longitude, so a frame can be placed in any CRS where they form an affine grid: the
     * named one, or when that is unknown a WGS84 UTM zone, EPSG:4326 or 3857 that fits to a pixel.
     */
    private fun place(f: GeoRef.Iso32000, crs: RasterCrs, chosen: Int?): Place {
        val notes = ArrayList<String>()
        val epsg = chosen ?: named(f.crs, notes)
        if (epsg != null && crs.knows(epsg)) {
            val (toCrs, error) = fit(f, crs, epsg) ?: throw RasterException(RasterError.NO_GEOREF, "the control points do not define a position in EPSG:$epsg")
            if (error > 1) notes += String.format(Locale.ROOT, "the control points differ from EPSG:%d by up to %.1f points on the page", epsg, error)
            return Place(toCrs, epsg, notes.takeIf { it.isNotEmpty() }?.joinToString("; "))
        }
        if (chosen != null) throw RasterException(RasterError.CRS_UNSUPPORTED, "EPSG:$chosen")
        val zone = floor((f.gcps.sumOf { it.lon } / f.gcps.size + 180) / 6).toInt() + 1
        val utm = (if (f.gcps.sumOf { it.lat } < 0) 32700 else 32600) + zone
        // Three points fit every CRS exactly, so they prove nothing.
        val best = if (f.gcps.size < 4) null else listOf(utm, utm - 1, utm + 1, 4326, 3857).filter { crs.knows(it) }
            .mapNotNull { c -> fit(f, crs, c)?.let { Triple(c, it.first, it.second) } }.minByOrNull { it.third }
        if (best != null && best.third <= EXACT) {
            return Place(best.second, best.first, "the CRS of the file (${describe(f.crs)}) is not known; its control points fit EPSG:${best.first}, with their datum taken as WGS84")
        }
        throw RasterException(if (f.crs.epsg == null && f.crs.wkt == null) RasterError.CRS_NEEDED else RasterError.CRS_UNSUPPORTED, describe(f.crs))
    }

    /** Page to CRS, and the largest control point error in page points. */
    private fun fit(f: GeoRef.Iso32000, crs: RasterCrs, epsg: Int): Pair<Affine, Double>? {
        val page = f.gcps.map { it.page }
        val model = f.gcps.map { g -> crs.fromWgs84(epsg, g.lat, g.lon)?.let { Pt(it[0], it[1]) } ?: return null }
        val toCrs = Affine.fit(page, model) ?: return null
        return (toCrs to toCrs.inverse().residual(model, page)).takeIf { it.second.isFinite() }
    }

    private class Clip(val polygon: List<Pt>, val bounds: DoubleArray)

    private fun clip(frame: GeoRef, toPage: Affine, w: Int, h: Int, warnings: MutableList<String>): Clip? {
        val toPixels = toPage.inverse()
        val polygon = frame.neatline.map { toPixels.apply(it) }
        if (polygon.size < 3 || frame.area <= 1e-6 || polygon.any { !it.x.isFinite() || !it.y.isFinite() }) {
            warnings += "the map frame has no outline; the whole page is imported"
            return null
        }
        val x0 = polygon.minOf { it.x }.coerceIn(0.0, w.toDouble())
        val x1 = polygon.maxOf { it.x }.coerceIn(0.0, w.toDouble())
        val y0 = polygon.minOf { it.y }.coerceIn(0.0, h.toDouble())
        val y1 = polygon.maxOf { it.y }.coerceIn(0.0, h.toDouble())
        if (x1 - x0 < 1 || y1 - y0 < 1) throw RasterException(RasterError.NO_GEOREF, "the map frame is outside the visible page")
        return Clip(polygon, doubleArrayOf(x0, y0, x1, y1))
    }
}

/** A rendered page; every level is drawn by the renderer, in blocks. Pixels whose centre is outside [clip] are transparent. */
internal class PdfRaster(private val renderer: PdfPageRenderer, width: Int, height: Int, private val clip: List<Pt>?) : RasterSource {
    override val levels: List<LevelSize> = buildList {
        var s = LevelSize(width, height)
        add(s)
        while (maxOf(s.width, s.height) > BLOCK) {
            s = LevelSize((s.width + 1) / 2, (s.height + 1) / 2)
            add(s)
        }
    }
    private val cache = BlockCache<IntArray>(Memory.cacheBytes) { it.size * 4L }

    override fun read(level: Int, x: Int, y: Int, w: Int, h: Int, out: IntArray) {
        val size = levels[level]
        for (by in y / BLOCK..(y + h - 1) / BLOCK) for (bx in x / BLOCK..(x + w - 1) / BLOCK) {
            val bw = minOf(BLOCK, size.width - bx * BLOCK)
            val bh = minOf(BLOCK, size.height - by * BLOCK)
            val block = cache.get((level.toLong() shl 40) or (by.toLong() shl 20) or bx.toLong()) { draw(size, bx * BLOCK, by * BLOCK, bw, bh) }!!
            val x0 = maxOf(x, bx * BLOCK)
            val n = minOf(x + w, bx * BLOCK + bw) - x0
            for (py in maxOf(y, by * BLOCK) until minOf(y + h, by * BLOCK + bh)) {
                System.arraycopy(block, (py - by * BLOCK) * bw + x0 - bx * BLOCK, out, (py - y) * w + x0 - x, n)
            }
        }
    }

    private fun draw(size: LevelSize, x: Int, y: Int, w: Int, h: Int): IntArray {
        val px = IntArray(w * h)
        guarded("PDF page") {
            try {
                renderer.render(size.width / renderer.width, size.height / renderer.height, x, y, w, h, px)
            } catch (e: IllegalStateException) {
                corrupt("PDF page: ${e.message}", e)
            }
        }
        clip?.let { mask(px, it, levels[0].width.toDouble() / size.width, levels[0].height.toDouble() / size.height, x, y, w, h) }
        return px
    }

    /** Even-odd scanline fill at pixel centres. [sx], [sy] = native pixels per pixel of this level. */
    private fun mask(px: IntArray, polygon: List<Pt>, sx: Double, sy: Double, x: Int, y: Int, w: Int, h: Int) {
        val cross = DoubleArray(polygon.size)
        for (j in 0 until h) {
            val cy = (y + j + 0.5) * sy
            var n = 0
            for (i in polygon.indices) {
                val a = polygon[i]
                val b = polygon[(i + 1) % polygon.size]
                if ((a.y <= cy) != (b.y <= cy)) cross[n++] = a.x + (cy - a.y) / (b.y - a.y) * (b.x - a.x)
            }
            cross.sort(0, n)
            var k = 0
            for (i in 0 until w) {
                val cx = (x + i + 0.5) * sx
                while (k < n && cross[k] <= cx) k++
                if (k and 1 == 0) px[j * w + i] = 0
            }
        }
    }

    override fun close() = renderer.close()

    private companion object {
        const val BLOCK = 512
    }
}
