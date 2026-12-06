package app.map123.feature.map

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.model.PointShape
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** How the points of a layer look (P-02). [png] wins over the shape when it can be decoded. */
class PointIcon private constructor(val key: String, private val shape: PointShape, private val color: Int, private val png: ByteArray?) {
    fun bitmap(density: Float): Bitmap {
        val px = (SIZE_DP * density).toInt().coerceAtLeast(8)
        png?.let { bytes ->
            // A shared template may carry a huge image: never decode it at full size.
            val image = runCatching { decodeAtMost(bytes, (PNG_DP * density).toInt().coerceAtLeast(8)) }.getOrNull()
            if (image != null) {
                val scale = PNG_DP * density / max(image.width, image.height)
                return Bitmap.createScaledBitmap(image, (image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1), true)
            }
        }
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val c = px / 2f
        val r = c - 2.5f * density
        val path = Path().apply {
            when (shape) {
                PointShape.CIRCLE, PointShape.CIRCLE_FILL -> addCircle(c, c, r, Path.Direction.CW)
                PointShape.SQUARE -> (r * 0.88f).let { h -> addRect(c - h, c - h, c + h, c + h, Path.Direction.CW) }
                PointShape.TRIANGLE -> {
                    // Centred on its centroid, so the point is where the triangle balances.
                    moveTo(c, c - r); lineTo(c + r * 0.866f, c + r / 2); lineTo(c - r * 0.866f, c + r / 2); close()
                }
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND }
        fun stroke(width: Float, ink: Int) = canvas.drawPath(path, paint.apply { style = Paint.Style.STROKE; strokeWidth = width * density; this.color = ink })
        stroke(5f, Color.WHITE) // casing, so the symbol shows on any map
        if (shape != PointShape.CIRCLE) canvas.drawPath(path, paint.apply { style = Paint.Style.FILL; this.color = this@PointIcon.color })
        stroke(2.4f, color)
        if (shape == PointShape.CIRCLE) canvas.drawCircle(c, c, 1.4f * density, paint.apply { style = Paint.Style.FILL; this.color = this@PointIcon.color })
        return out
    }

    companion object {
        /** Decoded with the largest power-of-two reduction that keeps the longest side at least [px]. */
        internal fun decodeAtMost(bytes: ByteArray, px: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val side = max(bounds.outWidth, bounds.outHeight)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (side / (sample * 2) >= px) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }

        private const val SIZE_DP = 20f

        /** Photo points (C-09): an orange square, unlike any layer default. */
        val PHOTO_COLOR = 0xFFE8770E.toInt()
        val PHOTO = PointIcon("photo", PointShape.SQUARE, PHOTO_COLOR, null)
        private const val PNG_DP = 28f

        /** Longest side of a stored symbol. */
        const val MAX_PNG_PX = 96

        fun of(layer: Layer): PointIcon {
            val png = layer.pngSymbol
            val key = if (png != null) "png-${layer.meta.uuid}-${png.contentHashCode()}" else "${layer.pointShape.name}-${Integer.toHexString(layer.color)}"
            return PointIcon(key, layer.pointShape, layer.color, png)
        }

        fun of(layers: List<Layer>): List<PointIcon> = layers.filter { it.geometryType == GeometryType.POINT }.map(::of).distinctBy { it.key }

        /** An image file scaled down to a stored symbol; null when it is not an image. */
        fun symbolFrom(bytes: ByteArray): ByteArray? = runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PNG_PX) sample *= 2
            val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val scale = (MAX_PNG_PX.toFloat() / max(image.width, image.height)).coerceAtMost(1f)
            val small = Bitmap.createScaledBitmap(image, (image.width * scale).toInt().coerceAtLeast(1), (image.height * scale).toInt().coerceAtLeast(1), true)
            ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }.getOrNull()
    }
}
