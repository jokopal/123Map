package app.map123

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.exifinterface.media.ExifInterface
import app.map123.core.geo.CoordinateFormat
import app.map123.core.model.FixQuality
import app.map123.core.model.Vertex
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import app.map123.core.designsystem.R as DR

/** What a field-photo stamp may show besides the coordinates (R2). */
enum class StampField { HEIGHT, ACCURACY, TIME, HEADING, PROJECT }

/** The stamp's words in the user's language. */
internal data class StampTexts(
    val noPosition: String,
    /** "%1$s m MSL": takes the metres. */
    val heightMsl: String,
    val heightEllipsoid: String,
    /** "Camera %1$s°": takes whole degrees. */
    val heading: String,
    /** "Project %1$s". */
    val project: String,
    val fix: (FixQuality) -> String,
)

/** Everything a stamp and the EXIF record, fixed when the shutter was pressed. */
internal data class StampInfo(
    /** Where the photo was taken; null without a GNSS position. */
    val at: Vertex?,
    /** Where the camera looked, degrees from true north. */
    val heading: Float?,
    val time: Long,
    val zone: ZoneId = ZoneId.systemDefault(),
    val project: String? = null,
    /** The project's own attributes (client, contract and so on). */
    val projectInfo: Map<String, String> = emptyMap(),
    /** What the photo belongs to, such as "Patok / BM-12". */
    val subject: String? = null,
)

private const val SEP = "  ·  "

private fun metres3(v: Double) = String.format(Locale.ROOT, "%.3f", v)

/** As in the GNSS header: centimetres below 1 m, decimetres above. */
private fun accuracy(v: Double) = if (v < 1.0) String.format(Locale.ROOT, "%.3f m", v) else String.format(Locale.ROOT, "%.1f m", v)

private val STAMP_TIME = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss", Locale.ROOT)

/**
 * The stamp, line by line: the position as the user prints coordinates (with decimal degrees under any other
 * format), height and accuracy, time and camera direction, project and subject, then the user's own note.
 */
internal fun stampLines(info: StampInfo, prefs: AppPrefs, t: StampTexts): List<String> {
    val f = prefs.stampFields
    val lines = mutableListOf<String>()
    val v = info.at
    if (v == null) {
        lines += t.noPosition
    } else {
        val primary = formatPosition(v.lat, v.lon, prefs)
        lines += primary
        val decimal = "${CoordinateFormat.decimal(v.lat, 8)}, ${CoordinateFormat.decimal(v.lon, 8)}"
        if (primary != decimal) lines += decimal
        val parts = mutableListOf<String>()
        if (StampField.HEIGHT in f) {
            (v.orthoHeight?.let { t.heightMsl.format(metres3(it)) } ?: v.ellipsoidHeight?.let { t.heightEllipsoid.format(metres3(it)) })?.let(parts::add)
        }
        if (StampField.ACCURACY in f) {
            parts += t.fix(v.fixQuality)
            v.accuracyH?.let { parts += "H ${accuracy(it)}" }
            v.accuracyV?.let { parts += "V ${accuracy(it)}" }
        }
        if (parts.isNotEmpty()) lines += parts.joinToString(SEP)
    }
    val moment = mutableListOf<String>()
    if (StampField.TIME in f) {
        val at = Instant.ofEpochMilli(info.time).atZone(info.zone)
        val offset = at.offset.takeIf { it != ZoneOffset.UTC }?.id ?: ""
        moment += "${STAMP_TIME.format(at)} UTC$offset"
    }
    if (StampField.HEADING in f) info.heading?.let { moment += t.heading.format(it.roundToInt() % 360) }
    if (moment.isNotEmpty()) lines += moment.joinToString(SEP)
    if (StampField.PROJECT in f) {
        listOfNotNull(info.project?.takeIf { it.isNotBlank() }?.let { t.project.format(it) }, info.subject?.takeIf { it.isNotBlank() })
            .takeIf { it.isNotEmpty() }?.let { lines += it.joinToString(SEP) }
        info.projectInfo.filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }.takeIf { it.isNotEmpty() }
            ?.let { m -> lines += m.entries.joinToString(SEP) { "${it.key}: ${it.value}" } }
    }
    prefs.stampNote.trim().takeIf { it.isNotEmpty() }?.let { lines += it }
    return lines
}

/** Draws the stamp: a dark band along the bottom with the 123Map mark on a plum tile and the lines in mono type. */
internal object StampRenderer {
    private const val PLUM = 0xFF4A1F5E.toInt()
    private const val LILAC = 0xFFD7BCE8.toInt()
    private const val BAND = 0xB8000000.toInt()

    /** Height of the band [draw] would paint on a [width] x [height] picture, in pixels. */
    fun bandHeight(width: Int, height: Int, lines: Int): Int = Layout(width, height).band(lines).roundToInt()

    fun draw(context: Context, bitmap: Bitmap, lines: List<String>) {
        if (lines.isEmpty()) return
        val l = Layout(bitmap.width, bitmap.height)
        val canvas = Canvas(bitmap)
        val top = bitmap.height - l.band(lines.size)
        canvas.drawRect(0f, top, bitmap.width.toFloat(), bitmap.height.toFloat(), Paint().apply { color = BAND })
        canvas.drawRect(0f, top, bitmap.width.toFloat(), top + max(1f, l.text / 10), Paint().apply { color = LILAC })

        // Mark on its tile (never bare on a photo), the wordmark under it.
        val tileLeft = l.pad
        val tileTop = top + l.pad
        canvas.drawRoundRect(RectF(tileLeft, tileTop, tileLeft + l.tile, tileTop + l.tile), l.tile * 0.18f, l.tile * 0.18f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PLUM })
        ContextCompat.getDrawable(context, DR.drawable.ic_123map_mark)?.mutate()?.let { mark ->
            val inset = (l.tile * 0.16f).roundToInt()
            mark.setTint(Color.WHITE)
            mark.setBounds(tileLeft.roundToInt() + inset, tileTop.roundToInt() + inset, (tileLeft + l.tile).roundToInt() - inset, (tileTop + l.tile).roundToInt() - inset)
            mark.draw(canvas)
        }
        val ui = ResourcesCompat.getFont(context, DR.font.atkinson_next) ?: Typeface.DEFAULT
        val word = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(ui, Typeface.BOLD)
            textSize = l.text * 0.92f
        }
        val wordX = tileLeft + (l.tile - word.measureText(WORDMARK)) / 2
        canvas.drawText(WORDMARK, max(l.pad / 2, wordX), tileTop + l.tile + l.line * 0.95f, word)

        val mono = ResourcesCompat.getFont(context, DR.font.atkinson_mono) ?: Typeface.MONOSPACE
        val body = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = mono
            textSize = l.text
        }
        val lead = TextPaint(body).apply {
            typeface = Typeface.create(mono, Typeface.BOLD)
            textSize = l.text * LEAD
        }
        val x = l.pad * 2 + l.tile
        val room = bitmap.width - x - l.pad
        var baseline = top + l.pad + l.line * LEAD * 0.8f
        lines.forEachIndexed { i, line ->
            val paint = if (i == 0) lead else body
            canvas.drawText(TextUtils.ellipsize(line, paint, room, TextUtils.TruncateAt.END).toString(), x, baseline, paint)
            baseline += if (i == 0) l.line * LEAD else l.line
        }
    }

    private const val WORDMARK = "123Map"
    private const val LEAD = 1.18f

    /** Sizes follow the picture's short side, so the stamp reads the same on any camera. */
    private class Layout(width: Int, height: Int) {
        val text = max(12f, min(width, height) / 46f)
        val line = text * 1.38f
        val pad = text * 0.85f
        val tile = line * 2.4f

        fun band(lines: Int): Float = max(line * LEAD + (lines - 1) * line, tile + line * 1.2f) + pad * 2
    }
}

/** Turns a camera JPEG into the field photo: upright, stamped, and geotagged in its EXIF. */
internal object FieldPhoto {
    /** Pictures are decoded at most this large (16 MP); bigger sensors are halved. */
    private const val MAX_PIXELS = 16_000_000L
    private const val QUALITY = 92

    private val CAMERA_TAGS = listOf(
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
        ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
    )

    /**
     * Writes [dest] from [src] (they may be the same file): turned upright, [lines] stamped when not null, the camera
     * settings kept, and the position, height, accuracy, direction and time of [info] in its EXIF. [windTag] (label,
     * detail) puts a UBST wind band along the top.
     */
    fun finish(context: Context, src: File, dest: File, info: StampInfo, lines: List<String>?, windTag: Pair<String, String>? = null) {
        val old = ExifInterface(src.path)
        val camera = CAMERA_TAGS.mapNotNull { tag -> old.getAttribute(tag)?.let { tag to it } }
        val picture = upright(decode(src), old.rotationDegrees, old.isFlipped)
        try {
            windTag?.let { (label, detail) -> WindTagRenderer.draw(context, picture, label, detail) }
            if (lines != null) StampRenderer.draw(context, picture, lines)
            val part = File(dest.parentFile, dest.name + ".part")
            part.outputStream().use { if (!picture.compress(Bitmap.CompressFormat.JPEG, QUALITY, it)) throw IOException("JPEG not written") }
            ExifInterface(part.path).apply {
                camera.forEach { (tag, value) -> setAttribute(tag, value) }
                writeTags(this, info)
                saveAttributes()
            }
            if (!part.renameTo(dest)) {
                part.delete()
                throw IOException("cannot replace ${dest.name}")
            }
        } finally {
            picture.recycle()
        }
    }

    private fun decode(src: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("not a picture: ${src.name}")
        var sample = 1
        while (bounds.outWidth.toLong() / sample * (bounds.outHeight.toLong() / sample) > MAX_PIXELS) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(src.path, options) ?: throw IOException("cannot decode ${src.name}")
    }

    /** The pixels as the viewer should see them; EXIF orientation is reset to normal afterwards. */
    private fun upright(bitmap: Bitmap, degrees: Int, flipped: Boolean): Bitmap {
        if (degrees == 0 && !flipped) return bitmap
        val m = Matrix()
        if (flipped) m.postScale(-1f, 1f)
        m.postRotate(degrees.toFloat())
        val r = RectF(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        m.mapRect(r)
        m.postTranslate(-r.left, -r.top)
        val out = Bitmap.createBitmap(r.width().roundToInt(), r.height().roundToInt(), Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(bitmap, m, Paint(Paint.FILTER_BITMAP_FLAG))
        bitmap.recycle()
        return out
    }

    private val EXIF_TIME = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)
    private val GPS_DATE = DateTimeFormatter.ofPattern("yyyy:MM:dd", Locale.ROOT)

    private fun rational(v: Double, scale: Int) = "${Math.round(v * scale)}/$scale"

    /** Degrees, minutes and seconds to 0.0001″ (3 mm): ExifInterface.setLatLong rounds to 0.001″. */
    internal fun dms(value: Double): String {
        val a = abs(value)
        val d = floor(a)
        val minutes = (a - d) * 60
        val m = floor(minutes)
        val s = (minutes - m) * 60
        return "${d.toLong()}/1,${m.toLong()}/1,${Math.round(s * 10_000)}/10000"
    }

    private fun writeTags(exif: ExifInterface, info: StampInfo) {
        val local = Instant.ofEpochMilli(info.time).atZone(info.zone)
        val utc = local.withZoneSameInstant(ZoneOffset.UTC)
        val time = EXIF_TIME.format(local)
        val offset = local.offset.id.let { if (it == "Z") "+00:00" else it }
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, time)
        exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, time)
        exif.setAttribute(ExifInterface.TAG_DATETIME, time)
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, offset)
        exif.setAttribute(ExifInterface.TAG_OFFSET_TIME, offset)
        exif.setAttribute(ExifInterface.TAG_SOFTWARE, "123Map")
        listOfNotNull(info.project, info.subject).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
            ?.let { exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, it.joinToString(" / ")) }
        val v = info.at ?: return
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, dms(v.lat))
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, if (v.lat < 0) "S" else "N")
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, dms(v.lon))
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, if (v.lon < 0) "W" else "E")
        exif.setAttribute(ExifInterface.TAG_GPS_MAP_DATUM, "WGS-84")
        (v.orthoHeight ?: v.ellipsoidHeight)?.let { h ->
            exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, rational(abs(h), 1000))
            exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, if (h < 0) "1" else "0")
        }
        v.accuracyH?.let { exif.setAttribute(ExifInterface.TAG_GPS_H_POSITIONING_ERROR, rational(it, 1000)) }
        v.hdop?.let { exif.setAttribute(ExifInterface.TAG_GPS_DOP, rational(it, 100)) }
        v.satellites?.let { exif.setAttribute(ExifInterface.TAG_GPS_SATELLITES, it.toString()) }
        exif.setAttribute(ExifInterface.TAG_GPS_DATESTAMP, GPS_DATE.format(utc))
        exif.setAttribute(ExifInterface.TAG_GPS_TIMESTAMP, "${utc.hour}/1,${utc.minute}/1,${utc.second}/1")
        info.heading?.let {
            exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION, rational(it.toDouble(), 100))
            exif.setAttribute(ExifInterface.TAG_GPS_IMG_DIRECTION_REF, "T")
        }
    }
}

/** Copies a field photo to Pictures/123Map so the gallery and chat apps see it; false where that is not possible. */
internal fun copyToGallery(context: Context, file: File, name: String): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/123Map")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = runCatching { resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) }.getOrNull() ?: return false
    return runCatching {
        resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    }.getOrElse {
        resolver.delete(uri, null, null)
        false
    }
}

/** A file name for the gallery: project and time, nothing a file system refuses. */
internal fun galleryName(project: String?, time: Long): String {
    val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.ROOT).format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))
    val safe = project?.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_")?.trim('_')?.take(40)?.takeIf { it.isNotEmpty() }
    return listOfNotNull("123Map", safe, stamp).joinToString("_") + ".jpg"
}
