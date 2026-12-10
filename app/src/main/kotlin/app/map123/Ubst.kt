package app.map123

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import app.map123.core.designsystem.R as DR
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * UBST: one point photographed towards the four winds (Utara, Timur, Selatan, Barat), so the situation around it is
 * complete. Taken clockwise; each picture carries its wind as a tag along the top, and a 2×2 sheet of the four
 * becomes the photo point (the one file exports carry). The four pictures stay next to the sheet.
 */
internal enum class Wind(val azimuth: Double, val file: String) {
    NORTH(0.0, "U"), EAST(90.0, "T"), SOUTH(180.0, "S"), WEST(270.0, "B");
}

/** Folder of the four-wind photo points under media/: ubst/<time>/{U,T,S,B}.jpg and the sheet ubst.jpg. */
internal const val UBST_DIR = "ubst"
internal const val UBST_SHEET = "ubst.jpg"

internal fun isUbst(fileName: String) = fileName.startsWith("$UBST_DIR/") && fileName.endsWith("/$UBST_SHEET")

/** media/-relative path of one wind's picture of a set. */
internal fun ubstPath(time: Long, wind: Wind) = "$UBST_DIR/$time/${wind.file}.jpg"

internal fun ubstSheetPath(time: Long) = "$UBST_DIR/$time/$UBST_SHEET"

/** The pictures of a set next to its [sheet] (media/-relative), in the order they were taken. */
internal fun ubstPictures(sheet: String): List<Pair<Wind, String>> = Wind.entries.map { it to sheet.substringBeforeLast('/') + "/${it.file}.jpg" }

/** Within this many degrees the camera faces the wind well enough. */
internal const val UBST_TOLERANCE = 15.0

/** Degrees to turn right (negative: left) from [heading] to [wind]; null without a compass. */
internal fun ubstTurn(wind: Wind, heading: Float?): Double? = heading?.let { relativeTurn(wind.azimuth, it) }

internal fun ubstAligned(turn: Double?) = turn != null && abs(turn) <= UBST_TOLERANCE

/** Draws the wind tag along the top of a field photo: the wind in large letters, the camera's bearing beside it. */
internal object WindTagRenderer {
    private const val BAND = 0xB8000000.toInt()
    private const val PLUM = 0xFF4A1F5E.toInt()

    /** Height of the band on a picture of these sizes, in pixels. */
    fun bandHeight(width: Int, height: Int): Int = (min(width, height) / 9f).roundToInt()

    fun draw(context: Context, bitmap: Bitmap, label: String, detail: String) {
        val band = bandHeight(bitmap.width, bitmap.height).toFloat()
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), band, Paint().apply { color = BAND })
        val ui = ResourcesCompat.getFont(context, DR.font.atkinson_next) ?: Typeface.DEFAULT
        val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(ui, Typeface.BOLD)
            textSize = band * 0.58f
            textAlign = Paint.Align.CENTER
        }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = ui
            textSize = band * 0.26f
            textAlign = Paint.Align.RIGHT
        }
        // The wind's letter on a plum tile at the left, the word centred, the bearing at the right.
        val pad = band * 0.16f
        val tile = band - 2 * pad
        canvas.drawRoundRect(pad, pad, pad + tile, pad + tile, tile * 0.18f, tile * 0.18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PLUM })
        val letter = Paint(big).apply { textSize = tile * 0.62f }
        canvas.drawText(label.take(1), pad + tile / 2, pad + tile / 2 - (letter.descent() + letter.ascent()) / 2, letter)
        canvas.drawText(label, bitmap.width / 2f, band / 2 - (big.descent() + big.ascent()) / 2, big)
        canvas.drawText(detail, bitmap.width - pad * 1.5f, band / 2 - (small.descent() + small.ascent()) / 2, small)
    }
}

/** The 2×2 sheet of a set: the pictures in taking order, each scaled to [tileWidth], with a thin gap. */
internal object UbstSheet {
    fun write(pictures: List<File>, dest: File, tileWidth: Int = 1600) {
        if (pictures.size != 4) throw IOException("a sheet needs four pictures")
        val tiles = pictures.map { decode(it, tileWidth) }
        try {
            val tileHeight = tiles.maxOf { (it.height * tileWidth.toFloat() / it.width).roundToInt() }
            val gap = max(2, tileWidth / 200)
            val sheet = Bitmap.createBitmap(2 * tileWidth + gap, 2 * tileHeight + gap, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            canvas.drawColor(Color.BLACK)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            tiles.forEachIndexed { i, t ->
                val x = (i % 2) * (tileWidth + gap)
                val y = (i / 2) * (tileHeight + gap)
                val h = (t.height * tileWidth.toFloat() / t.width).roundToInt()
                canvas.drawBitmap(t, null, Rect(x, y + (tileHeight - h) / 2, x + tileWidth, y + (tileHeight - h) / 2 + h), paint)
            }
            dest.parentFile?.mkdirs()
            dest.outputStream().use { if (!sheet.compress(Bitmap.CompressFormat.JPEG, 90, it)) throw IOException("JPEG not written") }
            sheet.recycle()
        } finally {
            tiles.forEach { it.recycle() }
        }
    }

    private fun decode(f: File, width: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0) throw IOException("not a picture: ${f.name}")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: throw IOException("cannot decode ${f.name}")
    }
}
