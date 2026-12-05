package app.map123.core.raster

import app.map123.core.raster.pdf.AndroidPdfRenderer
import app.map123.core.raster.pdf.GeoPdfRaster
import app.map123.core.raster.pdf.PdfRendererFactory
import app.map123.core.raster.tiff.GeoTiff
import app.map123.core.raster.tiff.GeoTiffRef
import app.map123.core.raster.tiff.TiffFile
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * GeoTIFF and GeoPDF to a raster MBTiles overlay. Blocking and single-threaded: call from a worker thread.
 * Limits: output of about [MAX_OUTPUT_BYTES] (estimated, at the chosen zoom) and the free space, one stored block (tile
 * or strip) of an eighth of the heap (at most 64 MB), and 8 gigapixels of source when it is reduced without overviews.
 */
class RasterImporter internal constructor(private val crs: RasterCrs, private val pdf: PdfRendererFactory) {
    constructor(crs: RasterCrs) : this(crs, AndroidPdfRenderer)

    /** From the content, not the name. null = neither. Says nothing about georeferencing. */
    fun canRead(file: File): RasterKind? {
        val head = ByteArray(1024)
        var n = 0
        try {
            file.inputStream().use {
                while (n < head.size) {
                    val k = it.read(head, n, head.size - n)
                    if (k < 0) break
                    n += k
                }
            }
        } catch (_: IOException) {
            return null
        }
        return when {
            TiffFile.isTiff(head.copyOf(n)) -> RasterKind.GEOTIFF
            String(head, 0, n, Charsets.ISO_8859_1).contains("%PDF-") -> RasterKind.GEOPDF
            else -> null
        }
    }

    /**
     * Writes [dest] (replaced only on success) and reports [progress] 0..1. Throws [RasterException]; a failure to write,
     * such as a full disk, is an [IOException]. Exceptions from the callbacks pass through; nothing is left behind.
     */
    fun toMbtiles(
        file: File,
        name: String,
        dest: File,
        options: RasterOptions = RasterOptions(),
        progress: (Float) -> Unit,
        cancelled: () -> Boolean,
    ): RasterResult {
        val check = { if (cancelled()) throw RasterException(RasterError.CANCELLED) }
        check()
        progress(0f)
        try {
            return open(file, options).let { r -> r.source.use { write(r, name, dest, options, progress, check) } }
        } catch (e: OutOfMemoryError) {
            throw RasterException(RasterError.TOO_LARGE, "out of memory", e)
        } catch (e: StackOverflowError) {
            throw RasterException(RasterError.CORRUPT, "nested too deeply", e)
        }
    }

    private fun open(file: File, options: RasterOptions): GeoRaster = when (canRead(file)) {
        RasterKind.GEOTIFF -> {
            val tiff = GeoTiff.open(file, options.page)
            try {
                GeoTiffRef.locate(tiff, crs, options.epsg)
            } catch (e: Throwable) {
                tiff.close()
                throw e
            }
        }
        RasterKind.GEOPDF -> GeoPdfRaster.open(file, options, crs, pdf)
        null -> throw RasterException(RasterError.UNKNOWN_FORMAT, "neither TIFF nor PDF")
    }

    private fun write(r: GeoRaster, name: String, dest: File, options: RasterOptions, progress: (Float) -> Unit, check: () -> Unit): RasterResult {
        val warnings = ArrayList(r.warnings)
        val foot = Footprint.of(r, crs)
        if (foot.clipped) warnings += "part of the raster is outside the range of EPSG:${r.epsg} and is left out"
        val maxZoom = minOf(options.maxZoom?.coerceAtLeast(0) ?: foot.nativeZoom, foot.nativeZoom)
        val minZoom = minOf(foot.minZoom, maxZoom)
        requireSize(foot, maxZoom, dest)
        val part = File(dest.path + ".part")
        try {
            delete(part)
            MbtilesSink(part).use { sink ->
                val visible = Pyramid(r, foot, minZoom, maxZoom, sink, progress, check).build()
                if (!visible) throw RasterException(RasterError.NO_GEOREF, "the raster has no visible pixel inside the map")
                sink.finish(
                    mapOf(
                        "name" to name.ifBlank { "raster" }, "format" to sink.format, "type" to "overlay", "version" to "1",
                        "bounds" to "${foot.west},${foot.south},${foot.east},${foot.north}",
                        "center" to String.format(Locale.ROOT, "%f,%f,%d", (foot.west + foot.east) / 2, (foot.south + foot.north) / 2, maxZoom),
                        "minzoom" to "$minZoom", "maxzoom" to "$maxZoom",
                    ),
                )
            }
            check()
            // renameTo replaces on Android; the delete covers file systems that refuse.
            if (!part.renameTo(dest) && !(dest.delete() && part.renameTo(dest))) throw IOException("cannot rename to ${dest.name}")
        } finally {
            delete(part)
        }
        progress(1f)
        return RasterResult(foot.west, foot.south, foot.east, foot.north, minZoom, maxZoom, warnings)
    }

    private fun delete(part: File) = listOf("", "-journal", "-wal", "-shm").forEach { File(part.path + it).delete() }

    private fun requireSize(foot: Footprint, zoom: Int, dest: File) {
        fun estimate(z: Int) = foot.tiles(z).count * TILE_BYTES * 4 / 3
        val bytes = estimate(zoom)
        val free = dest.absoluteFile.parentFile?.usableSpace?.takeIf { it > 0 } ?: Long.MAX_VALUE
        val limit = minOf(MAX_OUTPUT_BYTES, free)
        if (bytes <= limit) return
        val fits = (zoom downTo 0).firstOrNull { estimate(it) <= limit } ?: 0
        throw RasterException(RasterError.TOO_LARGE, "about ${bytes shr 20} MB at zoom $zoom, limit ${limit shr 20} MB; zoom $fits fits")
    }

    private inner class Pyramid(
        r: GeoRaster,
        foot: Footprint,
        minZoom: Int,
        private val maxZoom: Int,
        private val sink: MbtilesSink,
        private val progress: (Float) -> Unit,
        private val check: () -> Unit,
    ) {
        private val warper = Warper(r, crs, foot, maxZoom, check)
        private val out = IntArray(Mercator.TILE * Mercator.TILE)
        private val rects = generateSequence(foot.tiles(maxZoom)) { it.parent() }.take(maxZoom - minZoom + 1).toList()

        // A tile made from stored children costs about a quarter of a warped one.
        private val work = rects[0].count * 4 + rects.drop(1).sumOf { it.count }
        private var done = 0L

        /** False when no tile has a visible pixel. */
        fun build(): Boolean {
            var any = false
            each(rects[0], 4) { x, y ->
                if (warper.tile(x, y, out)) {
                    sink.put(maxZoom, x, y, out)
                    any = true
                }
            }
            val child = IntArray(out.size)
            for (i in 1 until rects.size) {
                each(rects[i], 1) { x, y -> if (average(maxZoom - i, x, y, child)) sink.put(maxZoom - i, x, y, out) }
            }
            return any
        }

        private inline fun each(rect: TileRect, cost: Int, use: (Int, Int) -> Unit) {
            for (y in rect.y0..rect.y1) for (x in rect.x0..rect.x1) {
                check()
                use(x, y)
                done += cost
                progress((done.toFloat() / work).coerceAtMost(0.999f))
            }
        }

        /** Four children of the zoom below, halved by area average. */
        private fun average(z: Int, x: Int, y: Int, child: IntArray): Boolean {
            val t = Mercator.TILE
            var any = false
            out.fill(0)
            for (cy in 0..1) for (cx in 0..1) {
                if (!sink.get(z + 1, 2 * x + cx, 2 * y + cy, child)) continue
                any = true
                for (j in 0 until t / 2) for (i in 0 until t / 2) {
                    val at = 2 * j * t + 2 * i
                    var a = 0L
                    var r = 0L
                    var g = 0L
                    var b = 0L
                    for (k in 0..3) {
                        val c = child[at + (k and 1) + (k shr 1) * t]
                        val alpha = (c ushr 24).toLong()
                        a += alpha
                        r += (c ushr 16 and 255) * alpha
                        g += (c ushr 8 and 255) * alpha
                        b += (c and 255) * alpha
                    }
                    out[(cy * t / 2 + j) * t + cx * t / 2 + i] = Warper.average(a, r, g, b, 4)
                }
            }
            return any
        }
    }

    companion object {
        /** Estimated output above which an import is refused: 2 GB, about 67 000 tiles of 256 px at the largest zoom. */
        const val MAX_OUTPUT_BYTES = 2L shl 30
        private const val TILE_BYTES = 24_000L
    }
}
