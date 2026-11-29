package app.map123.core.raster

import java.io.Closeable

internal data class LevelSize(val width: Int, val height: Int)

/** Pixels of an open raster. Level 0 is native; the others are smaller versions of the same area. Not thread-safe. */
internal interface RasterSource : Closeable {
    val levels: List<LevelSize>
    /** Fills [out] (row by row, straight ARGB) with a window that must lie inside the level. */
    fun read(level: Int, x: Int, y: Int, w: Int, h: Int, out: IntArray)
}

/** A source with its position: [toCrs] maps level-0 pixel corners to the CRS [epsg]. */
internal class GeoRaster(
    val source: RasterSource,
    val toCrs: Affine,
    val epsg: Int,
    val warnings: List<String>,
    /** x0, y0, x1, y1 in level-0 pixels outside which everything is transparent. */
    val valid: DoubleArray = source.levels[0].let { doubleArrayOf(0.0, 0.0, it.width.toDouble(), it.height.toDouble()) },
)

/** Decoded blocks, least recently used dropped first, bounded by bytes. null marks an absent (sparse) block. */
internal class BlockCache<V : Any>(private val maxBytes: Long, private val bytesOf: (V) -> Long) {
    private val map = LinkedHashMap<Long, Any>(64, 0.75f, true)
    private var bytes = 0L

    fun get(key: Long, load: () -> V?): V? {
        map[key]?.let { @Suppress("UNCHECKED_CAST") return if (it === ABSENT) null else it as V }
        val v = load()
        map[key] = v ?: ABSENT
        bytes += size(v)
        val it = map.entries.iterator()
        while (bytes > maxBytes && map.size > 1 && it.hasNext()) {
            val e = it.next()
            @Suppress("UNCHECKED_CAST")
            bytes -= size(if (e.value === ABSENT) null else e.value as V)
            it.remove()
        }
        return v
    }

    private fun size(v: V?): Long = if (v == null) 64 else bytesOf(v) + 64

    private object ABSENT
}

/** Memory limits from the heap: a quarter for decoded blocks, and no single block above half of that. */
internal object Memory {
    val cacheBytes: Long = (Runtime.getRuntime().maxMemory() / 4).coerceIn(16L shl 20, 128L shl 20)
    val maxBlockBytes: Long = cacheBytes / 2
}
