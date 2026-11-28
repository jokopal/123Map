package app.map123.feature.map

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class TileFormat(val mime: String) {
    PNG("image/png"), JPEG("image/jpeg"), WEBP("image/webp"), PBF("application/x-protobuf"), UNKNOWN("");

    val isRaster get() = this == PNG || this == JPEG || this == WEBP

    companion object {
        fun fromName(name: String?): TileFormat = when (name?.lowercase()?.trim()) {
            "png" -> PNG
            "jpg", "jpeg" -> JPEG
            "webp" -> WEBP
            "pbf", "mvt" -> PBF
            else -> UNKNOWN
        }

        /** Sniffs the first bytes of a tile. */
        fun sniff(b: ByteArray): TileFormat = when {
            b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() -> PNG
            b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> JPEG
            b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> WEBP
            b.size >= 2 && b[0] == 0x1F.toByte() && b[1] == 0x8B.toByte() -> PBF // gzipped vector tile
            else -> UNKNOWN
        }

        fun extension(f: TileFormat) = when (f) { PNG -> "png"; JPEG -> "jpg"; WEBP -> "webp"; PBF -> "pbf"; UNKNOWN -> "" }
    }
}

/** What the layer panel needs to know about a tile archive before using it. */
data class ArchiveInfo(
    val name: String?,
    val format: TileFormat,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: Bounds?,
    val attribution: String?,
)

class UnsupportedArchiveException(message: String) : Exception(message)

object TileArchives {
    /** Reads an MBTiles or PMTiles file; throws [UnsupportedArchiveException] when it is neither. */
    fun inspect(file: File): Pair<SourceKind, ArchiveInfo> {
        val head = ByteArray(16).also { b -> RandomAccessFile(file, "r").use { it.read(b) } }
        return when {
            String(head, 0, 7, Charsets.US_ASCII) == "PMTiles" -> SourceKind.PMTILES to pmtiles(file)
            String(head, 0, 15, Charsets.US_ASCII) == "SQLite format 3" -> SourceKind.MBTILES to mbtiles(file)
            else -> throw UnsupportedArchiveException("not an MBTiles or PMTiles file")
        }
    }

    fun mbtiles(file: File): ArchiveInfo = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        val meta = runCatching {
            db.rawQuery("SELECT name, value FROM metadata", null).use { c ->
                buildMap { while (c.moveToNext()) put(c.getString(0).lowercase(), c.getString(1)) }
            }
        }.getOrElse { throw UnsupportedArchiveException("no MBTiles metadata table") }
        val zooms = runCatching {
            db.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c ->
                c.moveToFirst(); if (c.isNull(0)) null else c.getInt(0) to c.getInt(1)
            }
        }.getOrElse { throw UnsupportedArchiveException("no MBTiles tiles table") }
        var format = TileFormat.fromName(meta["format"])
        if (format == TileFormat.UNKNOWN) {
            format = db.rawQuery("SELECT tile_data FROM tiles LIMIT 1", null).use { c ->
                if (c.moveToFirst()) TileFormat.sniff(c.getBlob(0)) else TileFormat.UNKNOWN
            }
        }
        ArchiveInfo(
            name = meta["name"],
            format = format,
            minZoom = meta["minzoom"]?.toIntOrNull() ?: zooms?.first ?: 0,
            maxZoom = meta["maxzoom"]?.toIntOrNull() ?: zooms?.second ?: 19,
            bounds = Bounds.parseCsv(meta["bounds"]),
            attribution = meta["attribution"],
        )
    }

    /** PMTiles v3 fixed 127-byte header (little-endian). */
    fun pmtiles(file: File): ArchiveInfo {
        val h = ByteArray(PMTILES_HEADER).also { b -> RandomAccessFile(file, "r").use { it.readFully(b) } }
        return pmtilesHeader(h)
    }

    fun pmtilesHeader(h: ByteArray): ArchiveInfo {
        if (h.size < PMTILES_HEADER || String(h, 0, 7, Charsets.US_ASCII) != "PMTiles") throw UnsupportedArchiveException("not PMTiles")
        if (h[7].toInt() != 3) throw UnsupportedArchiveException("PMTiles version ${h[7]} (need 3)")
        val bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        val format = when (h[99].toInt()) {
            1 -> TileFormat.PBF
            2 -> TileFormat.PNG
            3 -> TileFormat.JPEG
            4 -> TileFormat.WEBP
            else -> TileFormat.UNKNOWN
        }
        fun e7(at: Int) = bb.getInt(at) / 1e7
        val bounds = runCatching { Bounds(e7(102), e7(106), e7(110), e7(114)) }.getOrNull()
        return ArchiveInfo(null, format, h[100].toInt() and 0xFF, h[101].toInt() and 0xFF, bounds, null)
    }

    const val PMTILES_HEADER = 127
}

/**
 * Writes a raster MBTiles 1.3 file (TMS rows). Tiles already present are kept, so an interrupted
 * download resumes where it stopped. Not thread-safe: the downloader funnels writes through one coroutine.
 */
class MbtilesWriter(val file: File) : Closeable {
    private val db: SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null).apply {
        execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)")
        execSQL("CREATE UNIQUE INDEX IF NOT EXISTS metadata_name ON metadata (name)")
        execSQL("CREATE TABLE IF NOT EXISTS tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
        execSQL("CREATE UNIQUE INDEX IF NOT EXISTS tile_index ON tiles (zoom_level, tile_column, tile_row)")
    }

    fun setMetadata(values: Map<String, String>) = tx {
        values.forEach { (k, v) -> db.insertWithOnConflict("metadata", null, ContentValues().apply { put("name", k); put("value", v) }, SQLiteDatabase.CONFLICT_REPLACE) }
    }

    fun has(t: Tile): Boolean = db.rawQuery(
        "SELECT 1 FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
        arrayOf(t.z.toString(), t.x.toString(), TileMath.tmsRow(t.z, t.y).toString()),
    ).use { it.moveToFirst() }

    fun put(batch: List<Pair<Tile, ByteArray>>) = tx {
        for ((t, data) in batch) {
            db.insertWithOnConflict(
                "tiles", null,
                ContentValues().apply {
                    put("zoom_level", t.z); put("tile_column", t.x); put("tile_row", TileMath.tmsRow(t.z, t.y)); put("tile_data", data)
                },
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    /** Tiles already stored, in XYZ numbering. */
    fun existingTiles(): Set<Tile> = db.rawQuery("SELECT zoom_level, tile_column, tile_row FROM tiles", null).use { c ->
        buildSet { while (c.moveToNext()) { val z = c.getInt(0); add(Tile(z, c.getInt(1), TileMath.tmsRow(z, c.getInt(2)))) } }
    }

    fun tileCount(): Long = db.rawQuery("SELECT COUNT(*) FROM tiles", null).use { it.moveToFirst(); it.getLong(0) }

    private fun tx(block: () -> Unit) {
        db.beginTransaction()
        try { block(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }

    override fun close() = db.close()
}
