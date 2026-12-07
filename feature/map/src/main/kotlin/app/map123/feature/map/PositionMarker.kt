package app.map123.feature.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.ceil

/**
 * The user's position: a survey monument seen from above (the "3" of the 123Map logo) filled with the fix colour,
 * with a white nail at the measured point. When the heading is known a plum sight cone and a tip point the way the
 * phone faces; the layer turns the whole mark with the map.
 */
internal object PositionMarker {
    /** The drawing box, in dp; the monument sits in its centre. */
    const val BOX_DP = 120f
    private const val C = BOX_DP / 2
    private const val CONE_DEG = 70f
    private const val CONE_R = 56f
    private const val BRAND = 0xFF4A1F5E.toInt()

    fun key(colorArgb: Int, cone: Boolean) = "app-position-${Integer.toHexString(colorArgb)}-${if (cone) "cone" else "plain"}"

    fun bitmap(colorArgb: Int, cone: Boolean, density: Float): Bitmap {
        val px = ceil(BOX_DP * density).toInt()
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(density, density)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        if (cone) {
            p.shader = RadialGradient(C, C, CONE_R, intArrayOf(BRAND and 0x00FFFFFF or 0x8C000000.toInt(), BRAND and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            c.drawArc(RectF(C - CONE_R, C - CONE_R, C + CONE_R, C + CONE_R), -90f - CONE_DEG / 2, CONE_DEG, true, p)
            p.shader = null
            val tip = Path().apply { moveTo(C, C - 21f); lineTo(C + 5f, C - 13.5f); lineTo(C - 5f, C - 13.5f); close() }
            p.color = BRAND
            c.drawPath(tip, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.5f
            p.strokeJoin = Paint.Join.ROUND
            p.color = Color.WHITE
            c.drawPath(tip, p)
            p.style = Paint.Style.FILL
        }
        p.color = 0x2E000000
        c.drawRoundRect(RectF(C - 13f, C - 11f, C + 13f, C + 15f), 6f, 6f, p)
        val body = RectF(C - 11.5f, C - 11.5f, C + 11.5f, C + 11.5f)
        p.color = colorArgb
        c.drawRoundRect(body, 5f, 5f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = Color.WHITE
        c.drawRoundRect(body, 5f, 5f, p)
        p.style = Paint.Style.FILL
        c.drawCircle(C, C, 2.6f, p)
        return bmp
    }
}
