package app.map123.core.io.imports

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import app.map123.core.io.plain
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import org.json.JSONArray
import java.io.File
import java.io.RandomAccessFile

/**
 * GeoPackage feature tables. The file is copied first and the copy opened read-only. Only real tables are read:
 * a view or virtual table of an untrusted file could hide any query. 123Map's own projects give back their field
 * names, choices and colours, without soft-deleted rows.
 */
internal class GeoPackageReader(private val ctx: ImportContext) {
    private class Column(val name: String, val sqlType: String)
    private class OwnLayer(val color: Int, val name: String, val deleted: Boolean, val fields: Map<String, ImportedField>)

    private val wkb = WkbReader(ctx)
    private var mediaColumns: Set<String> = emptySet()

    fun read(file: File): List<RawLayer> = TempDir().use { tmp ->
        val copy = tmp.file("db")
        file.copyTo(copy)
        // A WAL database cannot be opened read-only without its -wal; its main file alone reads as a rollback one.
        RandomAccessFile(copy, "rw").use { f ->
            for (pos in longArrayOf(18, 19)) if (f.length() > pos) {
                f.seek(pos)
                if (f.read() == 2) {
                    f.seek(pos)
                    f.write(1)
                }
            }
        }
        val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        // The default error handler would delete the file; the exception is all that is needed.
        SQLiteDatabase.openDatabase(copy.path, null, flags) { }.use { db ->
            runCatching { db.rawQuery("PRAGMA trusted_schema=OFF", null).use { it.moveToFirst() } }
            layers(db)
        }
    }

    private fun layers(db: SQLiteDatabase): List<RawLayer> {
        val tables = db.rawQuery("SELECT name, sql FROM sqlite_master WHERE type = 'table'", null).use { c ->
            c.rows { getString(0) to getString(1).orEmpty() }
        }.filterNot { it.second.trimStart().startsWith("CREATE VIRTUAL", ignoreCase = true) }.associate { it.first.lowercase() to it.first }
        for (t in listOf("gpkg_contents", "gpkg_geometry_columns", "gpkg_spatial_ref_sys")) if (t !in tables) corrupt("$t missing")
        val own = ownLayers(db, tables.keys)
        val contents = db.rawQuery("SELECT table_name, data_type, identifier FROM gpkg_contents", null).use { c ->
            c.rows { Triple(getString(0).orEmpty(), getString(1).orEmpty(), getString(2).orEmpty()) }
        }
        val out = ArrayList<RawLayer>()
        for ((name, kind, identifier) in contents) {
            val table = tables[name.lowercase()]
            val mine = own?.get(name)
            when {
                kind == "attributes" && (own != null || table == null) -> Unit
                kind != "features" || table == null -> ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "$name ($kind)")
                mine?.deleted == true -> Unit
                else -> {
                    if (out.size >= ctx.limits.maxLayers) tooLarge("layers")
                    layer(db, table, identifier.ifBlank { name }, mine, ownFile = own != null)?.let { out += it }
                }
            }
        }
        return out
    }

    private fun layer(db: SQLiteDatabase, table: String, name: String, own: OwnLayer?, ownFile: Boolean): RawLayer? {
        val (geometryColumn, typeName, srsId) = db.rawQuery(
            "SELECT column_name, geometry_type_name, srs_id FROM gpkg_geometry_columns WHERE table_name = ? COLLATE NOCASE", arrayOf(table),
        ).use { c -> c.rows { Triple(getString(0).orEmpty(), getString(1).orEmpty().uppercase(), getInt(2)) } }.firstOrNull() ?: corrupt("$name without geometry column")
        val all = db.rawQuery("PRAGMA table_info(${quote(table)})", null).use { c ->
            c.rows { Triple(getString(1), getString(2).orEmpty().uppercase(), getInt(5)) }
        }
        val geometry = all.firstOrNull { it.first.equals(geometryColumn, ignoreCase = true) }?.first ?: corrupt("$name without geometry column")
        val internal = if (ownFile) OWN_COLUMNS else emptySet()
        val columns = all.filter { (n, _, pk) -> n != geometry && pk == 0 && n !in internal && !(ownFile && own == null && n == "color") }
            .map { Column(it.first, it.second) }
            .filter { c -> (!c.sqlType.contains("BLOB") && c.sqlType !in GEOMETRY_TYPES).also { if (!it) ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, c.name) } }
        val fields = fields(columns, own)
        val features = features(db, table, geometry, columns, own, hasDeleted = ownFile && all.any { it.first == "deleted" })
        val kind = when {
            typeName.contains("LINE") || typeName.contains("CURVE") -> GeometryType.LINE
            typeName.contains("POLYGON") || typeName.contains("SURFACE") -> GeometryType.POLYGON
            else -> GeometryType.POINT
        }
        return RawLayer(
            own?.name ?: name, crs(db, srsId), features, fields, kind,
            colors = own?.let { o -> GeometryType.entries.associateWith { o.color } }.orEmpty(),
        )
    }

    /** Schema without the columns that become the feature name and remarks (see [rawFeature]). */
    private fun fields(columns: List<Column>, own: OwnLayer?): List<ImportedField> {
        var name = false
        var remarks = false
        return columns.filter { c ->
            when {
                !name && NameFields.isName(c.name) -> { name = true; false }
                !remarks && NameFields.isRemarks(c.name) -> { remarks = true; false }
                else -> true
            }
        }.map { c -> own?.fields?.get(c.name) ?: ImportedField(c.name, if (numeric(c.sqlType)) AttributeType.NUMERIC else AttributeType.TEXT) }
    }

    private fun numeric(type: String) = type.substringBefore('(') in NUMERIC_TYPES

    private fun features(
        db: SQLiteDatabase, table: String, geometry: String, columns: List<Column>, own: OwnLayer?, hasDeleted: Boolean,
    ): MutableList<RawFeature> {
        // Every row must fit a cursor window (2 MB): big geometries are fetched in pieces, long texts are cut.
        val maxText = (MAX_ROW_TEXT / maxOf(1, columns.size)).coerceIn(20, 50_000)
        val g = quote(geometry)
        val select = buildString {
            append("SELECT _rowid_, CASE WHEN typeof($g) = 'blob' THEN length($g) ELSE 0 END, CASE WHEN typeof($g) = 'blob' AND length($g) <= $MAX_INLINE THEN $g END")
            for (c in columns) quote(c.name).let { q -> append(", CASE typeof($q) WHEN 'blob' THEN NULL WHEN 'text' THEN substr($q, 1, ${maxText + 1}) ELSE $q END") }
            append(" FROM ${quote(table)} WHERE _rowid_ > ?")
            if (hasDeleted) append(" AND deleted = 0")
            append(" ORDER BY _rowid_ LIMIT $PAGE")
        }
        val out = ArrayList<RawFeature>()
        var last = Long.MIN_VALUE
        while (true) {
            var rows = 0
            db.rawQuery(select, arrayOf(last.toString())).use { c ->
                while (c.moveToNext()) {
                    rows++
                    val id = c.getLong(0)
                    if (id <= last) corrupt("row order")
                    last = id
                    val length = c.getInt(1)
                    val blob = if (length > MAX_INLINE) bigBlob(db, table, g, id, length) else c.getBlob(2)
                    val geometries = if (blob == null || length == 0) emptyList() else wkb.readGpkg(blob)
                    val values = columns.mapIndexed { i, col -> (own?.fields?.get(col.name)?.name ?: col.name) to value(c, i + 3, maxText, col.name, own) }
                    out += rawFeature(ctx, values, geometries)
                }
            }
            if (rows < PAGE) return out
        }
    }

    private fun value(c: Cursor, i: Int, maxText: Int, column: String, own: OwnLayer?): String? = when (c.getType(i)) {
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i).toString()
        Cursor.FIELD_TYPE_FLOAT -> plain(c.getDouble(i))
        Cursor.FIELD_TYPE_STRING -> c.getString(i).let { s ->
            if (column in mediaColumns && s.isNotBlank()) ctx.warnings.add(ImportWarningKind.MEDIA_MISSING)
            if (s.codePointCount(0, s.length) <= maxText) s else {
                ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, "$column > $maxText")
                s.substring(0, s.offsetByCodePoints(0, maxText))
            }
        }
        else -> null
    }

    private fun bigBlob(db: SQLiteDatabase, table: String, g: String, id: Long, length: Int): ByteArray {
        if (length > ctx.limits.maxBytes) tooLarge("geometry")
        val out = ByteArray(length)
        var pos = 0
        while (pos < length) {
            val piece = db.rawQuery("SELECT substr($g, ${pos + 1}, $PIECE) FROM ${quote(table)} WHERE _rowid_ = $id", null).use { c ->
                if (c.moveToFirst()) c.getBlob(0) else null
            }
            if (piece == null || piece.isEmpty() || pos + piece.size > length) corrupt("geometry blob")
            piece.copyInto(out, pos)
            pos += piece.size
        }
        return out
    }

    private fun crs(db: SQLiteDatabase, srsId: Int): CrsWkt.Result {
        if (srsId <= 0) return CrsWkt.None
        val row = db.rawQuery("SELECT organization, organization_coordsys_id, substr(definition, 1, 100000) FROM gpkg_spatial_ref_sys WHERE srs_id = ?", arrayOf(srsId.toString()))
            .use { c -> c.rows { Triple(getString(0).orEmpty(), getInt(1), getString(2).orEmpty()) } }.firstOrNull() ?: return CrsWkt.byCode(srsId)
        val (organization, code, definition) = row
        if (organization.equals("EPSG", ignoreCase = true)) {
            return CrsWkt.byCode(code).let { if (it is CrsWkt.Unsupported) CrsWkt.Unsupported("EPSG:$code") else it }
        }
        return CrsWkt.parse(definition).let { if (it == CrsWkt.None && organization.isNotBlank() && !organization.equals("NONE", true)) CrsWkt.Unsupported("$organization:$code") else it }
    }

    // ---- 123Map projects ----

    /** Table name to layer for a 123Map project; null for any other file. */
    private fun ownLayers(db: SQLiteDatabase, tables: Set<String>): Map<String, OwnLayer>? {
        if ("m123_layers" !in tables || "m123_fields" !in tables) return null
        val fields = db.rawQuery("SELECT layer_uuid, column_name, name, type, choices_json FROM m123_fields WHERE deleted = 0", null).use { c ->
            c.rows {
                val type = runCatching { AttributeType.valueOf(getString(3).orEmpty()) }.getOrDefault(AttributeType.TEXT)
                val choices = runCatching { JSONArray(getString(4).orEmpty()).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())
                val column = getString(1).orEmpty()
                if (type.isMedia) mediaColumns = mediaColumns + column
                getString(0).orEmpty() to (column to ImportedField(getString(2).orEmpty().ifBlank { column }, if (type.isMedia) AttributeType.TEXT else type, choices))
            }
        }.groupBy({ it.first }, { it.second })
        return db.rawQuery("SELECT uuid, table_name, name, color, deleted FROM m123_layers", null).use { c ->
            c.rows { getString(1).orEmpty() to OwnLayer(getInt(3), getString(2).orEmpty(), getInt(4) != 0, fields[getString(0).orEmpty()].orEmpty().toMap()) }
        }.toMap()
    }

    private inline fun <T> Cursor.rows(row: Cursor.() -> T): List<T> {
        val out = ArrayList<T>()
        while (moveToNext()) {
            if (out.size >= MAX_META) tooLarge("tables")
            out += row()
        }
        return out
    }

    private fun quote(identifier: String) = "\"" + identifier.replace("\"", "\"\"") + "\""

    private companion object {
        const val PAGE = 500
        const val MAX_INLINE = 400_000
        const val PIECE = 1_000_000
        const val MAX_ROW_TEXT = 300_000
        const val MAX_META = 10_000
        val OWN_COLUMNS = setOf("uuid", "created_at", "updated_at", "device_id", "deleted")
        val NUMERIC_TYPES = setOf("BOOLEAN", "TINYINT", "SMALLINT", "MEDIUMINT", "INT", "INTEGER", "FLOAT", "DOUBLE", "REAL", "NUMERIC", "BIGINT", "DECIMAL")
        val GEOMETRY_TYPES = setOf(
            "GEOMETRY", "POINT", "LINESTRING", "POLYGON", "MULTIPOINT", "MULTILINESTRING", "MULTIPOLYGON", "GEOMETRYCOLLECTION", "GEOMCOLLECTION",
        )
    }
}
