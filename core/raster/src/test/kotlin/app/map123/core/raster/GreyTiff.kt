package app.map123.core.raster

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal 8-bit grey GeoTIFF in EPSG:32750, for sizes that are too big to commit. */
object GreyTiff {
    fun write(file: File, w: Int, h: Int, pixel: Double, east: Double = 700000.0, north: Double = 9320000.0, value: (Int, Int) -> Int): File {
        val data = ByteArray(w * h) { value(it % w, it / w).toByte() }
        val strips = (0 until h).map { 8L + it.toLong() * w }
        file.writeBytes(header(w, h, data.size) + data + directory(w, h, strips, 8L + data.size, pixel, east, north))
        return file
    }

    /** A file whose strips all point at the same few bytes. */
    fun claim(file: File, w: Int, h: Int): File {
        file.writeBytes(header(w, h, w) + ByteArray(w) + directory(w, h, List(h) { 8L }, 8L + w, 1.0, 400000.0, 9300000.0))
        return file
    }

    private fun header(w: Int, h: Int, dataSize: Int): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put("II".toByteArray()).putShort(42).putInt(8 + dataSize).array()

    private fun directory(w: Int, h: Int, strips: List<Long>, at: Long, pixel: Double, east: Double, north: Double): ByteArray {
        val keys = listOf(1, 1, 0, 3, 1024, 0, 1, 1, 1025, 0, 1, 1, 3072, 0, 1, 32750)
        val n = 12
        val extra = at + 2 + 12 * n + 4
        val b = ByteBuffer.allocate((extra - at).toInt() + h * 8 + 24 + 48 + keys.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(n.toShort())
        fun tag(id: Int, type: Int, count: Int, value: Long) { b.putShort(id.toShort()).putShort(type.toShort()).putInt(count).putInt(value.toInt()) }
        val offsets = extra
        val counts = offsets + h * 4L
        val scale = counts + h * 4L
        tag(256, 4, 1, w.toLong()); tag(257, 4, 1, h.toLong()); tag(258, 3, 1, 8); tag(259, 3, 1, 1); tag(262, 3, 1, 1)
        tag(273, 4, h, offsets); tag(277, 3, 1, 1); tag(278, 4, 1, 1); tag(279, 4, h, counts)
        tag(33550, 12, 3, scale); tag(33922, 12, 6, scale + 24); tag(34735, 3, keys.size, scale + 72)
        b.putInt(0)
        strips.forEach { b.putInt(it.toInt()) }
        repeat(h) { b.putInt(w) }
        listOf(pixel, pixel, 0.0, 0.0, 0.0, 0.0, east, north, 0.0).forEach { b.putDouble(it) }
        keys.forEach { b.putShort(it.toShort()) }
        return b.array()
    }
}
