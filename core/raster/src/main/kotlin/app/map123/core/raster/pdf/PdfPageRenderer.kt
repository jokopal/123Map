package app.map123.core.raster.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import app.map123.core.raster.RasterError
import app.map123.core.raster.RasterException
import app.map123.core.raster.corrupt
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Draws parts of one PDF page. Tests use a fake: PdfRenderer exists on devices only. */
internal interface PdfPageRenderer : Closeable {
    /** Size that the whole displayed page (cropped, rotated) takes at scale 1. */
    val width: Double
    val height: Double

    /** Draws the page scaled by [sx], [sy] with its top-left corner at (-[x], -[y]), on white, into [w] x [h] ARGB pixels. */
    fun render(sx: Double, sy: Double, x: Int, y: Int, w: Int, h: Int, out: IntArray)
}

internal fun interface PdfRendererFactory {
    fun open(file: File, page: Int): PdfPageRenderer
}

/**
 * The platform renderer. It reports the page size in whole points, and PDFium draws the page into that whole-point box
 * (GetDisplayMatrix of an FX_RECT), so positions are fractions of it. Not verified on a device: gates G1, G2.
 */
internal object AndroidPdfRenderer : PdfRendererFactory {
    override fun open(file: File, page: Int): PdfPageRenderer {
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        var renderer: PdfRenderer? = null
        try {
            renderer = PdfRenderer(fd)
            if (page !in 0 until renderer.pageCount) corrupt("page $page of ${renderer.pageCount}")
            return Page(fd, renderer, renderer.openPage(page))
        } catch (e: Throwable) {
            runCatching { renderer?.close() }
            runCatching { fd.close() }
            when (e) {
                is SecurityException -> throw RasterException(RasterError.ENCRYPTED, "the PDF needs a password", e)
                is IOException, is IllegalStateException -> corrupt("PDF: ${e.message}", e)
                else -> throw e
            }
        }
    }

    private class Page(private val fd: ParcelFileDescriptor, private val renderer: PdfRenderer, private val page: PdfRenderer.Page) : PdfPageRenderer {
        override val width = page.width.toDouble()
        override val height = page.height.toDouble()
        private var bitmap: Bitmap? = null

        override fun render(sx: Double, sy: Double, x: Int, y: Int, w: Int, h: Int, out: IntArray) {
            val b = bitmap?.takeIf { it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap?.recycle(); bitmap = it }
            b.eraseColor(Color.WHITE)
            val m = Matrix().apply {
                setScale(sx.toFloat(), sy.toFloat())
                postTranslate(-x.toFloat(), -y.toFloat())
            }
            page.render(b, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            b.getPixels(out, 0, w, 0, 0, w, h)
        }

        override fun close() {
            bitmap?.recycle()
            runCatching { page.close() }
            runCatching { renderer.close() }
            runCatching { fd.close() }
        }
    }
}
