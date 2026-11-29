package app.map123.core.raster

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Writes MBTiles 1.3 (TMS rows). Tiles with transparency or few colours are PNG (lossless), the rest WebP. */
internal class MbtilesSink(private val file: File) : Closeable {
    private val db: SQLiteDatabase = io {
        SQLiteDatabase.openOrCreateDatabase(file, null).apply {
            // The file is thrown away when anything fails, so it needs no journal.
            rawQuery("PRAGMA journal_mode=OFF", null).use { it.moveToFirst() }
            execSQL("PRAGMA synchronous=OFF")
            execSQL("PRAGMA application_id=1297105496") // "MPBX"
            execSQL("CREATE TABLE metadata (name TEXT, value TEXT)")
            execSQL("CREATE UNIQUE INDEX metadata_name ON metadata (name)")
            execSQL("CREATE TABLE tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            execSQL("CREATE UNIQUE INDEX tile_index ON tiles (zoom_level, tile_column, tile_row)")
        }
    }
    private val insert by lazy { db.compileStatement("INSERT INTO tiles VALUES (?, ?, ?, ?)") }
    private val bitmap = Bitmap.createBitmap(Mercator.TILE, Mercator.TILE, Bitmap.Config.ARGB_8888)
    private val buffer = ByteArrayOutputStream(1 shl 16)
    private var pending = 0
    private var png = 0
    private var webp = 0

    /** What most tiles are; viewers sniff each tile. */
    val format: String get() = if (webp > png) "webp" else "png"

    fun put(z: Int, x: Int, y: Int, argb: IntArray) {
        bitmap.setPixels(argb, 0, Mercator.TILE, 0, 0, Mercator.TILE, Mercator.TILE)
        buffer.reset()
        if (needsPng(argb)) {
            png++
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer)
        } else {
            webp++
            @Suppress("DEPRECATION")
            bitmap.compress(if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP, QUALITY, buffer)
        }
        io {
            if (pending++ == 0) db.beginTransaction()
            insert.bindLong(1, z.toLong())
            insert.bindLong(2, x.toLong())
            insert.bindLong(3, (1L shl z) - 1 - y)
            insert.bindBlob(4, buffer.toByteArray())
            insert.executeInsert()
            if (pending >= BATCH) commit()
        }
    }

    /** Pixels of a stored tile, or false when there is none. */
    fun get(z: Int, x: Int, y: Int, argb: IntArray): Boolean {
        val bytes = io {
            db.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level=$z AND tile_column=$x AND tile_row=${(1L shl z) - 1 - y}", null)
                .use { if (it.moveToFirst()) it.getBlob(0) else null }
        } ?: return false
        val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, OPTIONS) ?: throw IOException("stored tile does not decode")
        b.getPixels(argb, 0, Mercator.TILE, 0, 0, Mercator.TILE, Mercator.TILE)
        b.recycle()
        return true
    }

    fun finish(metadata: Map<String, String>) = io {
        commit()
        metadata.forEach { (k, v) ->
            db.insertOrThrow("metadata", null, ContentValues().apply { put("name", k); put("value", v) })
        }
    }

    private fun commit() {
        if (pending > 0) {
            db.setTransactionSuccessful()
            db.endTransaction()
            pending = 0
        }
    }

    override fun close() {
        if (pending > 0) runCatching { db.endTransaction() }
        bitmap.recycle()
        db.close()
    }

    /** Line art and flat colours compress better without loss, and stay sharp. */
    private fun needsPng(argb: IntArray): Boolean {
        val seen = IntArray(FLAT_COLOURS)
        var n = 0
        var flat = true
        var last = argb[0].inv()
        for (c in argb) {
            if (c ushr 24 != 255) return true
            if (!flat || c == last) continue
            last = c
            var i = 0
            while (i < n && seen[i] != c) i++
            if (i == n) {
                if (n == FLAT_COLOURS) flat = false else seen[n++] = c
            }
        }
        return flat
    }

    private companion object {
        const val QUALITY = 85
        const val BATCH = 64
        const val FLAT_COLOURS = 32
        val OPTIONS = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }

        /** A full disk is not the fault of the raster, so it stays an [IOException]. */
        inline fun <T> io(block: () -> T): T = try {
            block()
        } catch (e: SQLiteException) {
            throw IOException("cannot write the tiles: ${e.message}", e)
        }
    }
}
