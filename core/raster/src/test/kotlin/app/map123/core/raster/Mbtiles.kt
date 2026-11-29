package app.map123.core.raster

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.Closeable
import java.io.File
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/** Reads an MBTiles file back, the way a viewer does. */
class Mbtiles(file: File) : Closeable {
    private val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)

    val metadata: Map<String, String> = db.rawQuery("SELECT name, value FROM metadata", null).use { c ->
        buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
    }

    /** XYZ numbering. */
    val tiles: List<Triple<Int, Int, Int>> = db.rawQuery("SELECT zoom_level, tile_column, tile_row FROM tiles", null).use { c ->
        buildList { while (c.moveToNext()) add(Triple(c.getInt(0), c.getInt(1), (1 shl c.getInt(0)) - 1 - c.getInt(2))) }
    }

    fun bytes(z: Int, x: Int, y: Int): ByteArray? = db.rawQuery(
        "SELECT tile_data FROM tiles WHERE zoom_level=$z AND tile_column=$x AND tile_row=${(1 shl z) - 1 - y}", null,
    ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }

    private var last: Pair<Triple<Int, Int, Int>, Bitmap>? = null

    fun bitmap(z: Int, x: Int, y: Int): Bitmap? {
        last?.let { if (it.first == Triple(z, x, y)) return it.second }
        val b = bytes(z, x, y) ?: return null
        return BitmapFactory.decodeByteArray(b, 0, b.size).also { last = Triple(z, x, y) to it }
    }

    /** Position in pixels of the whole map at zoom [z]. */
    fun pixel(lat: Double, lon: Double, z: Int): Pt2 {
        val n = 256.0 * (1 shl z)
        return Pt2((lon + 180) / 360 * n, (1 - ln(tan(PI / 4 + Math.toRadians(lat) / 2)) / PI) / 2 * n)
    }

    /** Colour of the pixel under the position, 0 where there is no tile. */
    fun colourAt(lat: Double, lon: Double, z: Int): Int {
        val p = pixel(lat, lon, z)
        val x = floor(p.x).toInt()
        val y = floor(p.y).toInt()
        return bitmap(z, x shr 8, y shr 8)?.getPixel(x and 255, y and 255) ?: 0
    }

    override fun close() = db.close()

    data class Pt2(val x: Double, val y: Double)
}

/** What TileArchives.mbtiles and MapLayersRepository.importArchive of feature:map require of an overlay. */
fun Mbtiles.requireImportable(r: RasterResult) {
    check(metadata["format"] in setOf("png", "webp", "jpg")) { "format ${metadata["format"]}" }
    check(metadata["minzoom"]!!.toInt() == r.minZoom && metadata["maxzoom"]!!.toInt() == r.maxZoom)
    check(tiles.minOf { it.first } == r.minZoom && tiles.maxOf { it.first } == r.maxZoom)
    val (w, s, e, n) = metadata["bounds"]!!.split(',').map { it.trim().toDouble() }
    check(w <= e && s <= n && listOf(w, s, e, n) == listOf(r.west, r.south, r.east, r.north)) { "bounds ${metadata["bounds"]} vs $r" }
    check(!metadata["name"].isNullOrBlank())
}
