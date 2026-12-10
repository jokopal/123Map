package app.map123

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.io.File
import kotlin.math.roundToInt

/** Folder of the 360° photo points under media/ (R5b): the folder is the mark, no extra column. */
internal const val PHOTO_360_DIR = "foto360"

internal fun isPhoto360(fileName: String) = fileName.startsWith("$PHOTO_360_DIR/")

/** An equirectangular panorama is twice as wide as high; a little slack for cameras that crop a few rows. */
internal fun looksEquirectangular(width: Int, height: Int) = height > 0 && width.toFloat() / height in 1.9f..2.1f

/** Decoded for the viewer: at most [maxWidth] pixels wide, enough to pan without running out of memory. */
internal fun panorama(file: File, maxWidth: Int = 4096): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxWidth) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

/** Where the panorama's left edge starts for a horizontal [offset] (pixels of the scaled image), wrapped into one turn. */
internal fun wrapOffset(offset: Float, scaledWidth: Float): Float = if (scaledWidth <= 0f) 0f else ((offset % scaledWidth) + scaledWidth) % scaledWidth

/**
 * Pan viewer of a 360° photo: drag turns around (the image wraps without a seam), pinch zooms 1–4×, the vertical
 * position follows the drag within the picture.
 */
@Composable
internal fun Panorama360(bitmap: Bitmap, modifier: Modifier = Modifier) {
    val image: ImageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    var yaw by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableFloatStateOf(0.5f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    Canvas(
        modifier.testTag("photo_360").pointerInput(bitmap) {
            detectTransformGestures { _, pan, z, _ ->
                zoom = (zoom * z).coerceIn(1f, 4f)
                yaw -= pan.x
                val scaledH = size.height * zoom
                if (scaledH > size.height) pitch = (pitch - pan.y / (scaledH - size.height)).coerceIn(0f, 1f)
            }
        },
    ) {
        val h = size.height * zoom
        val w = h * image.width / image.height
        val top = -(h - size.height) * pitch
        val start = -wrapOffset(yaw, w)
        clipRect {
            var x = start
            while (x < size.width) {
                drawImage(
                    image, dstOffset = IntOffset(x.roundToInt(), top.roundToInt()), dstSize = IntSize(w.roundToInt() + 1, h.roundToInt()),
                    filterQuality = FilterQuality.Medium,
                )
                x += w
            }
        }
    }
}
