package app.map123.core.raster.tiff

import app.map123.core.raster.corrupt
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/** Bounds-checked random access with a few cached pages, so tag arrays of any length are read without loading them. */
internal class ByteSource(file: File) : Closeable {
    private val raf = RandomAccessFile(file, "r")
    val length: Long = raf.length()
    var bigEndian = false

    private val pages = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > MAX_PAGES
    }

    fun u8(pos: Long): Int {
        if (pos < 0 || pos >= length) corrupt("offset $pos is outside the file ($length bytes)")
        val n = pos / PAGE
        val page = pages[n] ?: run {
            val b = ByteArray(minOf(PAGE, length - n * PAGE).toInt())
            raf.seek(n * PAGE)
            raf.readFully(b)
            pages[n] = b
            b
        }
        return page[(pos - n * PAGE).toInt()].toInt() and 255
    }

    fun u16(pos: Long): Int = if (bigEndian) (u8(pos) shl 8) or u8(pos + 1) else u8(pos) or (u8(pos + 1) shl 8)
    fun u32(pos: Long): Long = if (bigEndian) (u16(pos).toLong() shl 16) or u16(pos + 2).toLong() else u16(pos).toLong() or (u16(pos + 2).toLong() shl 16)
    fun u64(pos: Long): Long = if (bigEndian) (u32(pos) shl 32) or u32(pos + 4) else u32(pos) or (u32(pos + 4) shl 32)

    fun bytes(pos: Long, count: Int): ByteArray {
        if (pos < 0 || count < 0 || pos > length - count) corrupt("$count bytes at $pos are outside the file ($length bytes)")
        val b = ByteArray(count)
        raf.seek(pos)
        raf.readFully(b)
        return b
    }

    override fun close() = raf.close()

    private companion object {
        const val PAGE = 16384L
        const val MAX_PAGES = 16
    }
}
