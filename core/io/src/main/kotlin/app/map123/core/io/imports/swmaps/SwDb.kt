package app.map123.core.io.imports.swmaps

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportException
import java.io.File
import java.io.RandomAccessFile
import java.math.BigDecimal

/**
 * Read-only access to an untrusted SQLite file. Only real tables are read (a view or virtual table could run anything), with constant
 * names, and only after the b-trees were checked: a crafted file can otherwise make a plain table scan endless.
 */
internal class SwDb private constructor(private val db: SQLiteDatabase) : AutoCloseable {
    val version: Int = db.version

    private val tables: Set<String> = HashSet<String>().also { found ->
        db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND rootpage > 0 AND sql NOT LIKE 'CREATE VIRTUAL%' LIMIT 10000", null).use { c ->
            while (c.moveToNext()) found += c.getString(0).lowercase()
        }
    }

    fun has(table: String): Boolean = table in tables

    /** Generated columns are not listed by table_info, so they are never evaluated. */
    fun columns(table: String): Set<String> = db.rawQuery("PRAGMA table_info($table)", null).use { c ->
        HashSet<String>().also { found -> while (c.moveToNext()) found += c.getString(1).lowercase() }
    }

    fun require(table: String, vararg columns: String) {
        val missing = if (has(table)) columns.toSet() - columns(table) else setOf("*")
        if (missing.isNotEmpty()) throw ImportException(ImportError.CORRUPT, "$table: ${missing.joinToString()}")
    }

    fun countNotNull(table: String, column: String): Int {
        if (column !in columns(table)) return 0
        return db.rawQuery("SELECT count(*) FROM $table WHERE $column IS NOT NULL", null).use { it.moveToFirst(); it.getInt(0) }
    }

    /** Rows in rowid order; a missing table has none, a missing column reads as NULL. Fails with TOO_LARGE beyond [limit] rows. */
    fun scan(table: String, columns: List<String>, limit: Int, onRow: (Row) -> Unit) {
        if (!has(table)) return
        val present = columns(table)
        val names = columns.filter { it in present }
        val row = Row(names.withIndex().associate { (i, n) -> n to i + 1 })
        val select = "SELECT " + (listOf("rowid") + names).joinToString() + " FROM $table WHERE rowid > ? ORDER BY rowid LIMIT $PAGE"
        var last = Long.MIN_VALUE
        var count = 0
        while (true) {
            var got = 0
            db.rawQuery(select.replace("> ?", "> $last"), null).use { c ->
                row.cursor = c
                while (c.moveToNext()) {
                    if (++count > limit) throw ImportException(ImportError.TOO_LARGE, "$table: > $limit")
                    val id = c.getLong(0)
                    if (id <= last) throw ImportException(ImportError.CORRUPT, "$table: rowid")
                    last = id
                    got++
                    row.id = id
                    onRow(row)
                }
            }
            if (got < PAGE) return
        }
    }

    /** The current row of a [scan]; not valid after the callback. */
    class Row(private val index: Map<String, Int>) {
        lateinit var cursor: Cursor
        var id = 0L

        private fun type(i: Int) = cursor.getType(i)

        /** Numbers keep all digits: Android's own getString on REAL rounds to six. */
        fun text(column: String): String? {
            val i = index[column] ?: return null
            return when (type(i)) {
                Cursor.FIELD_TYPE_STRING -> cursor.getString(i)
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i).toString()
                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i).let { if (it.isFinite()) BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() else null }
                else -> null
            }
        }

        /** Null when absent or not a number; text is never read up to its first bad character. */
        fun number(column: String): Double? {
            val i = index[column] ?: return null
            val v = when (type(i)) {
                Cursor.FIELD_TYPE_STRING -> cursor.getString(i).trim().toDoubleOrNull()
                Cursor.FIELD_TYPE_INTEGER, Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                else -> null
            }
            return v?.takeIf { it.isFinite() }
        }

        fun long(column: String): Long? {
            val i = index[column] ?: return null
            return when (type(i)) {
                Cursor.FIELD_TYPE_STRING -> cursor.getString(i).trim().let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() }
                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i).toLong()
                else -> null
            }
        }

        fun isBlob(column: String): Boolean = index[column]?.let { type(it) == Cursor.FIELD_TYPE_BLOB } ?: false
    }

    private fun checkStructure() {
        for (p in listOf("trusted_schema = OFF", "ignore_check_constraints = ON", "cell_size_check = ON")) db.rawQuery("PRAGMA $p", null).use { it.moveToFirst() }
        db.rawQuery("PRAGMA quick_check(100)", null).use { c ->
            while (c.moveToNext()) {
                val message = c.getString(0)
                // Wrong value types or unexpected NULLs do not make a file unreadable.
                if (message != "ok" && !VALUE_COMPLAINT.containsMatchIn(message)) throw ImportException(ImportError.CORRUPT, message)
            }
        }
    }

    override fun close() = db.close()

    companion object {
        private const val PAGE = 2000
        private val VALUE_COMPLAINT = Regex("^(NULL|NUMERIC|TEXT|non-\\w+) value in |^CHECK constraint failed")

        /** SQLite reads the missing end of a file that stops inside its last page as zeros, without an error. */
        private fun checkLength(file: File) = RandomAccessFile(file, "r").use { f ->
            f.seek(16)
            val pageSize = f.readUnsignedShort().let { if (it == 1) 65536 else it }
            f.seek(28)
            val pages = f.readInt().toLong() and 0xFFFFFFFFL // 0 when written by a very old SQLite
            if (pageSize < 512 || f.length() % pageSize != 0L || f.length() < pages * pageSize) throw ImportException(ImportError.CORRUPT, "truncated")
        }

        /** [copy] must be a private copy: it is changed (journal mode). */
        fun open(copy: File): SwDb {
            checkLength(copy)
            // A WAL database cannot be opened read-only without its side files; without a WAL the main file is complete as of its last checkpoint.
            RandomAccessFile(copy, "rw").use { f ->
                f.seek(18)
                if (f.read() == 2) { f.seek(18); f.write(1); f.write(1) }
            }
            val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            val db = SQLiteDatabase.openDatabase(copy.path, null, flags) { /* never delete or repair */ }
            try {
                return SwDb(db).apply { checkStructure() }
            } catch (e: Throwable) {
                db.close()
                throw e
            }
        }
    }
}
