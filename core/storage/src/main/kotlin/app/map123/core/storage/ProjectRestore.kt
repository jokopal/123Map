package app.map123.core.storage

import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import org.json.JSONException
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile

enum class RestoreError {
    /** Not a zip with a 123Map project. */
    NOT_A_PROJECT,

    /** A damaged or manipulated project. */
    CORRUPT,

    /** Entries that point outside the project. */
    UNSAFE,

    /** More than the limits allow, or than it can honestly have been packed from. */
    TOO_LARGE,
    NO_SPACE,
}

class RestoreException(val error: RestoreError, detail: String = "", cause: Throwable? = null) : IOException("$error $detail", cause)

/** [freeBytes] is what must stay free on the device; smaller limits are used by tests. */
internal data class RestoreLimits(
    val entries: Int = 100_000,
    val bytes: Long = 32L shl 30,
    val freeBytes: Long = 100L shl 20,
    /** Beyond [ratioFrom] unpacked bytes, the zip may have shrunk its content at most this much. */
    val ratio: Int = 200,
    val ratioFrom: Long = 64L shl 20,
)

/**
 * Unpacks an untrusted backup into [staging] and checks it before anything else of the app sees it. Only project.gpkg
 * and files below media/ are unpacked. The database must be a plain 123Map project: no triggers, views or virtual
 * tables, all tables and columns there, values the app can read, layer tables and columns it would have made itself.
 */
internal class ProjectRestore(private val limits: RestoreLimits, private val staging: File, private val migrate: (SQLiteDatabase) -> Unit) {
    private var unpacked = 0L

    /** Uuid and name of the project now in [staging]. */
    fun run(zip: File): Pair<String, String> = try {
        unpack(zip)
        check(File(staging, PROJECT_FILE))
    } catch (e: RestoreException) {
        throw e
    } catch (e: ProjectTooNewException) {
        throw e
    } catch (e: ZipException) {
        throw RestoreException(RestoreError.CORRUPT, "zip", e)
    } catch (e: EOFException) {
        throw RestoreException(RestoreError.CORRUPT, "zip", e)
    } catch (e: OutOfMemoryError) {
        throw RestoreException(RestoreError.TOO_LARGE, "memory", e)
    } catch (e: StackOverflowError) {
        throw RestoreException(RestoreError.CORRUPT, "nesting", e)
    } catch (e: SQLiteException) {
        throw RestoreException(RestoreError.CORRUPT, e.message.orEmpty(), e)
    } catch (e: JSONException) {
        throw RestoreException(RestoreError.CORRUPT, e.message.orEmpty(), e)
    } catch (e: RuntimeException) { // enum names, cursor types and what else a crafted database provokes
        throw RestoreException(RestoreError.CORRUPT, e.message.orEmpty(), e)
    }

    private fun fail(error: RestoreError, detail: String): Nothing = throw RestoreException(error, detail)

    // ---- zip ----

    private fun unpack(zip: File) {
        if (!zip.isFile) throw IOException("no such file: ${zip.name}")
        val magic = ByteArray(4)
        val n = zip.inputStream().use { it.read(magic) }
        if (n < 4 || magic[0] != 'P'.code.toByte() || magic[1] != 'K'.code.toByte()) fail(RestoreError.NOT_A_PROJECT, "not a zip")
        ZipFile(zip).use { z ->
            if (z.size() > limits.entries) fail(RestoreError.TOO_LARGE, "entries")
            val entries = z.entries().asSequence().filter { !it.isDirectory }.toList()
            for (e in entries) if (!safe(e.name)) fail(RestoreError.UNSAFE, e.name.take(100))
            val project = entries.singleOrNull { it.name == PROJECT_FILE } ?: fail(RestoreError.NOT_A_PROJECT, "no $PROJECT_FILE")
            extract(z, project, File(staging, PROJECT_FILE), zip.length())
            for (e in entries) if (e.name.startsWith("$MEDIA_DIR/")) extract(z, e, File(staging, e.name), zip.length())
        }
    }

    private fun safe(name: String): Boolean =
        name.length <= 1000 && name.none { it == '\\' || it.code < 32 } && name.split('/').none { it.isEmpty() || it == "." || it == ".." }

    private fun extract(zip: ZipFile, entry: ZipEntry, dest: File, packed: Long) {
        // safe() already refuses such names; this is the last line of defence.
        if (!dest.canonicalPath.startsWith(staging.canonicalPath + File.separator)) fail(RestoreError.UNSAFE, entry.name.take(100))
        val parent = dest.parentFile!!
        if (dest.exists() || !(parent.isDirectory || parent.mkdirs())) fail(RestoreError.CORRUPT, "entry twice: ${entry.name.take(100)}")
        val space = staging.usableSpace
        val start = unpacked
        zip.getInputStream(entry).use { input ->
            dest.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    unpacked += n
                    if (unpacked > limits.bytes) fail(RestoreError.TOO_LARGE, "unpacked bytes")
                    if (unpacked > limits.ratioFrom && unpacked / limits.ratio > packed) fail(RestoreError.TOO_LARGE, "compression")
                    if (space - (unpacked - start) < limits.freeBytes) fail(RestoreError.NO_SPACE, "$space")
                    out.write(buffer, 0, n)
                }
            }
        }
    }

    // ---- database ----

    private fun check(file: File): Pair<String, String> {
        val magic = ByteArray(16)
        val n = file.inputStream().use { it.read(magic) }
        if (n < 16 || !magic.contentEquals("SQLite format 3\u0000".toByteArray())) fail(RestoreError.NOT_A_PROJECT, "not a database")
        // The default handler would delete a damaged file and go on with an empty one.
        val keep = DatabaseErrorHandler { }
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE, keep).use { db ->
            if (db.rawQuery("PRAGMA quick_check(1)", null).use { it.moveToFirst() && it.getString(0) != "ok" }) fail(RestoreError.CORRUPT, "quick_check")
            val extra = strings(db, "SELECT name FROM sqlite_master WHERE type IN ('trigger', 'view') OR (type = 'table' AND COALESCE(rootpage, 0) = 0)")
            if (extra.isNotEmpty()) fail(RestoreError.CORRUPT, "unexpected ${extra.first()}")
            val tables = strings(db, "SELECT name FROM sqlite_master WHERE type = 'table'").toSet()
            if ("m123_project" !in tables) fail(RestoreError.NOT_A_PROJECT, "no m123_project")
            if (count(db, "SELECT COUNT(*) FROM m123_project") != 1) fail(RestoreError.NOT_A_PROJECT, "project rows")
            val version = count(db, "SELECT schema_version FROM m123_project")
            if (version < 1) fail(RestoreError.NOT_A_PROJECT, "schema $version")
            migrate(db)
            columns(db)
            return content(db, file)
        }
    }

    /** Every table and column the app relies on, taken from a fresh schema. */
    private fun columns(db: SQLiteDatabase) {
        SQLiteDatabase.create(null).use { fresh ->
            createSchema(fresh)
            for (table in strings(fresh, "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'")) {
                val missing = columnsOf(fresh, table) - columnsOf(db, table)
                if (missing.isNotEmpty()) fail(RestoreError.CORRUPT, "$table without ${missing.first()}")
            }
        }
    }

    private fun content(db: SQLiteDatabase, file: File): Pair<String, String> {
        val p = ProjectDb(db, file, "") { 0 }
        val project = p.project
        if (!UUID.matches(project.meta.uuid)) fail(RestoreError.CORRUPT, "project uuid")
        if (project.name.isBlank()) fail(RestoreError.CORRUPT, "project name")
        p.projectAttributes()
        p.photos()
        if (strings(db, "SELECT path FROM $PHOTOS_TABLE").any { !isSafeMediaPath(it) }) fail(RestoreError.CORRUPT, "photo path")
        p.layers() // reads geometry type, point shape and icon
        val layers = pairs(db, "SELECT uuid, table_name FROM m123_layers")
        if (layers.map { it.second.lowercase() }.distinct().size != layers.size) fail(RestoreError.CORRUPT, "layers share a table")
        for ((uuid, table) in layers) {
            if (isReservedTableName(table)) fail(RestoreError.CORRUPT, "layer table $table")
            val columns = columnsOf(db, table)
            if (!columns.containsAll(CORE_FEATURE_COLUMNS)) fail(RestoreError.CORRUPT, "layer table $table")
            p.fields(uuid) // reads type and choices
            for (column in strings(db, "SELECT column_name FROM m123_fields WHERE layer_uuid = ?", uuid)) {
                if (column !in columns || column.lowercase() in CORE_FEATURE_COLUMNS) fail(RestoreError.CORRUPT, "column $column")
            }
        }
        fun names(values: List<Enum<*>>) = values.joinToString { "'${it.name}'" }
        val good = "typeof(lat) IN ('real', 'integer') AND typeof(lon) IN ('real', 'integer') AND lat BETWEEN -90 AND 90 AND lon BETWEEN -180 AND 180 " +
            "AND owner_kind IN ('feature', 'track', 'photo') AND height_source IN (${names(HeightSource.entries)}) " +
            "AND fix_quality IN (${names(FixQuality.entries)}) AND source IN (${names(CoordinateSource.entries)})"
        if (count(db, "SELECT COUNT(*) FROM m123_vertices WHERE NOT COALESCE($good, 0)") > 0) fail(RestoreError.CORRUPT, "vertices")
        // An export in another CRS is not a backup: its geometries would not match the vertices.
        if (count(db, "SELECT COUNT(*) FROM gpkg_geometry_columns WHERE srs_id <> $WGS84_SRS_ID") > 0) fail(RestoreError.CORRUPT, "CRS")
        return project.meta.uuid to project.name
    }

    private fun strings(db: SQLiteDatabase, sql: String, vararg args: String): List<String> =
        db.rawQuery(sql, args).use { c -> List(c.count) { c.moveToNext(); c.getString(0).orEmpty() } }

    private fun pairs(db: SQLiteDatabase, sql: String): List<Pair<String, String>> =
        db.rawQuery(sql, null).use { c -> List(c.count) { c.moveToNext(); c.getString(0).orEmpty() to c.getString(1).orEmpty() } }

    private fun count(db: SQLiteDatabase, sql: String): Int = db.rawQuery(sql, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    private fun columnsOf(db: SQLiteDatabase, table: String): Set<String> =
        db.rawQuery("PRAGMA table_info(${quote(table)})", null).use { c -> List(c.count) { c.moveToNext(); c.getString(1) } }.toSet()

    private companion object {
        val UUID = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
    }
}
