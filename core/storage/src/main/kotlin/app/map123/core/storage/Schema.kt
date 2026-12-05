package app.map123.core.storage

import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.AttributeType

/** Current app schema version, stored in m123_project.schema_version. */
const val SCHEMA_VERSION = 4

/** GeoPackage 1.4: application_id "GPKG" and user_version 10400. */
internal const val GPKG_APPLICATION_ID = 0x47504B47
internal const val GPKG_USER_VERSION = 10400

private const val WGS84_WKT =
    "GEOGCS[\"WGS 84\",DATUM[\"WGS_1984\",SPHEROID[\"WGS 84\",6378137,298.257223563,AUTHORITY[\"EPSG\",\"7030\"]]," +
        "AUTHORITY[\"EPSG\",\"6326\"]],PRIMEM[\"Greenwich\",0,AUTHORITY[\"EPSG\",\"8901\"]]," +
        "UNIT[\"degree\",0.0174532925199433,AUTHORITY[\"EPSG\",\"9122\"]],AUTHORITY[\"EPSG\",\"4326\"]]"

/** Sync columns shared by every app row (PRD 9.4). */
internal const val META_COLUMNS =
    "created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, device_id TEXT NOT NULL, deleted BOOLEAN NOT NULL DEFAULT 0"

internal const val TRACKS_TABLE = "tracks"

/** Photo points (C-09); the m123_ prefix keeps it apart from layer tables. */
internal const val PHOTOS_TABLE = "m123_photos"

/** What GIS programs show for [PHOTOS_TABLE]. */
internal const val PHOTOS_IDENTIFIER = "Foto"

/** Names a layer table can never take. */
internal fun isReservedTableName(name: String): Boolean {
    val n = name.lowercase()
    return n.startsWith("gpkg_") || n.startsWith("m123_") || n.startsWith("sqlite_") || n.startsWith("rtree_") || n == TRACKS_TABLE
}

/** Columns every feature table has; attribute columns must not collide with them. */
internal val CORE_FEATURE_COLUMNS = setOf("fid", "uuid", "name", "remarks", "created_at", "updated_at", "device_id", "deleted", "geom")

internal fun quote(identifier: String) = "\"" + identifier.replace("\"", "\"\"") + "\""

/** Creates the GeoPackage core tables and the app tables of [SCHEMA_VERSION]. Run inside a transaction. */
internal fun createSchema(db: SQLiteDatabase) {
    db.execSQL(
        """CREATE TABLE gpkg_spatial_ref_sys (srs_name TEXT NOT NULL, srs_id INTEGER PRIMARY KEY, organization TEXT NOT NULL,
           organization_coordsys_id INTEGER NOT NULL, definition TEXT NOT NULL, description TEXT)""",
    )
    db.execSQL(
        "INSERT INTO gpkg_spatial_ref_sys VALUES ('Undefined cartesian SRS', -1, 'NONE', -1, 'undefined', 'undefined cartesian coordinate reference system')",
    )
    db.execSQL(
        "INSERT INTO gpkg_spatial_ref_sys VALUES ('Undefined geographic SRS', 0, 'NONE', 0, 'undefined', 'undefined geographic coordinate reference system')",
    )
    db.execSQL(
        "INSERT INTO gpkg_spatial_ref_sys VALUES ('WGS 84 geodetic', 4326, 'EPSG', 4326, ?, 'longitude/latitude coordinates in decimal degrees on the WGS 84 spheroid')",
        arrayOf(WGS84_WKT),
    )
    db.execSQL(
        """CREATE TABLE gpkg_contents (table_name TEXT NOT NULL PRIMARY KEY, data_type TEXT NOT NULL, identifier TEXT UNIQUE,
           description TEXT DEFAULT '', last_change DATETIME NOT NULL DEFAULT (strftime('%Y-%m-%dT%H:%M:%fZ','now')),
           min_x DOUBLE, min_y DOUBLE, max_x DOUBLE, max_y DOUBLE, srs_id INTEGER,
           CONSTRAINT fk_gc_r_srs_id FOREIGN KEY (srs_id) REFERENCES gpkg_spatial_ref_sys(srs_id))""",
    )
    db.execSQL(
        """CREATE TABLE gpkg_geometry_columns (table_name TEXT NOT NULL, column_name TEXT NOT NULL, geometry_type_name TEXT NOT NULL,
           srs_id INTEGER NOT NULL, z TINYINT NOT NULL, m TINYINT NOT NULL,
           CONSTRAINT pk_geom_cols PRIMARY KEY (table_name, column_name), CONSTRAINT uk_gc_table_name UNIQUE (table_name),
           CONSTRAINT fk_gc_tn FOREIGN KEY (table_name) REFERENCES gpkg_contents(table_name),
           CONSTRAINT fk_gc_srs FOREIGN KEY (srs_id) REFERENCES gpkg_spatial_ref_sys (srs_id))""",
    )

    attributesTable(
        db, "m123_project", "Project metadata (123Map)",
        """uuid TEXT NOT NULL UNIQUE, name TEXT NOT NULL, description TEXT NOT NULL DEFAULT '', template_name TEXT NOT NULL DEFAULT '',
           template_author TEXT NOT NULL DEFAULT '', display_crs TEXT NOT NULL DEFAULT 'EPSG:4326', info_json TEXT NOT NULL DEFAULT '{}',
           schema_version INTEGER NOT NULL, $META_COLUMNS""",
    )
    attributesTable(
        db, "m123_layers", "Layers and their style (123Map)",
        """uuid TEXT NOT NULL UNIQUE, table_name TEXT NOT NULL UNIQUE, name TEXT NOT NULL, grp TEXT NOT NULL DEFAULT '',
           geometry_type TEXT NOT NULL, color INTEGER NOT NULL, fill_color INTEGER NOT NULL, line_width DOUBLE NOT NULL,
           point_shape TEXT NOT NULL, png_symbol BLOB, z_index INTEGER NOT NULL DEFAULT 0, label_field_uuid TEXT,
           active BOOLEAN NOT NULL DEFAULT 1, visible BOOLEAN NOT NULL DEFAULT 1, $META_COLUMNS""",
    )
    attributesTable(
        db, "m123_fields", "Attribute fields per layer (123Map)",
        """uuid TEXT NOT NULL UNIQUE, layer_uuid TEXT NOT NULL, name TEXT NOT NULL, column_name TEXT NOT NULL, type TEXT NOT NULL,
           choices_json TEXT NOT NULL DEFAULT '[]', ord INTEGER NOT NULL, $META_COLUMNS""",
    )
    attributesTable(
        db, "m123_vertices", "Every surveyed point with its GNSS metadata; source of truth for geometries (123Map)",
        """uuid TEXT NOT NULL UNIQUE, owner_uuid TEXT NOT NULL, owner_kind TEXT NOT NULL, seq INTEGER NOT NULL,
           lat DOUBLE NOT NULL, lon DOUBLE NOT NULL, ellipsoid_height DOUBLE, geoid_separation DOUBLE, ortho_height DOUBLE,
           height_source TEXT NOT NULL, speed DOUBLE, bearing DOUBLE, time INTEGER NOT NULL, start_time INTEGER,
           accuracy_h DOUBLE, accuracy_v DOUBLE, fix_quality TEXT NOT NULL, antenna_height DOUBLE NOT NULL, satellites INTEGER,
           hdop DOUBLE, pdop DOUBLE, source TEXT NOT NULL, frame TEXT NOT NULL, epoch DOUBLE, raw_position TEXT, averaged_epochs INTEGER,
           $META_COLUMNS""",
    )
    db.execSQL("CREATE INDEX m123_vertices_owner ON m123_vertices (owner_uuid, seq)")
    attributesTable(
        db, "m123_attribute_values", "Attribute values with sync metadata, mirrored into the layer tables (123Map)",
        """uuid TEXT NOT NULL UNIQUE, feature_uuid TEXT NOT NULL, field_uuid TEXT NOT NULL, value TEXT NOT NULL, $META_COLUMNS,
           UNIQUE (feature_uuid, field_uuid)""",
    )
    projectAttributesTable(db)
    featureTable(db, TRACKS_TABLE, "Tracks", "LINESTRING", "color INTEGER NOT NULL")
    photosTable(db)
}

/** Path relative to media/; the location is a vertex of kind photo. */
private fun photosTable(db: SQLiteDatabase) {
    val taken = db.rawQuery("SELECT identifier FROM gpkg_contents WHERE identifier IS NOT NULL", null).use { c ->
        List(c.count) { c.moveToNext(); c.getString(0) }.toSet()
    }
    featureTable(db, PHOTOS_TABLE, uniqueName(PHOTOS_IDENTIFIER, taken), "POINT", "path TEXT NOT NULL")
}

/** A relative path below media/ that cannot leave it: no empty, "." or ".." parts, no backslash or control characters. */
internal fun isSafeMediaPath(path: String): Boolean =
    path.isNotBlank() && path.length <= 1000 && path.none { it == '\\' || it.code < 32 } &&
        path.split('/').none { it.isBlank() || it == "." || it == ".." }

private fun projectAttributesTable(db: SQLiteDatabase) = attributesTable(
    db, "m123_project_attributes", "Project attributes (123Map)",
    """uuid TEXT NOT NULL UNIQUE, name TEXT NOT NULL, value TEXT NOT NULL, type TEXT NOT NULL, choices_json TEXT NOT NULL DEFAULT '[]',
       required BOOLEAN NOT NULL DEFAULT 0, max_length INTEGER NOT NULL DEFAULT 0, ord INTEGER NOT NULL, $META_COLUMNS""",
)

private fun attributesTable(db: SQLiteDatabase, name: String, description: String, columns: String) {
    db.execSQL("CREATE TABLE ${quote(name)} (fid INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, $columns)")
    db.execSQL(
        "INSERT INTO gpkg_contents (table_name, data_type, identifier, description) VALUES (?, 'attributes', ?, ?)",
        arrayOf(name, name, description),
    )
}

/** A GeoPackage feature table with the core feature columns, plus [extraColumns]. */
internal fun featureTable(db: SQLiteDatabase, table: String, identifier: String, geometryType: String, extraColumns: String? = null) {
    createFeatureTable(db, table, geometryType, extraColumns)
    db.execSQL(
        "INSERT INTO gpkg_contents (table_name, data_type, identifier, srs_id) VALUES (?, 'features', ?, $WGS84_SRS_ID)",
        arrayOf(table, identifier),
    )
    db.execSQL(
        "INSERT INTO gpkg_geometry_columns VALUES (?, 'geom', ?, $WGS84_SRS_ID, 0, 0)",
        arrayOf(table, geometryType),
    )
}

/** The table alone, without its GeoPackage registration. */
internal fun createFeatureTable(db: SQLiteDatabase, table: String, geometryType: String, extraColumns: String?) {
    val extra = extraColumns?.let { ", $it" } ?: ""
    db.execSQL(
        """CREATE TABLE ${quote(table)} (fid INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, uuid TEXT NOT NULL UNIQUE,
           name TEXT NOT NULL DEFAULT '', remarks TEXT NOT NULL DEFAULT '', $META_COLUMNS, geom $geometryType$extra)""",
    )
}

/** Type of the column that mirrors an attribute. */
internal fun mirrorType(type: String) = if (type == AttributeType.NUMERIC.name) "DOUBLE" else "TEXT"

/** Ordered migrations: index i upgrades version i+1 to i+2. */
internal val MIGRATIONS: List<(SQLiteDatabase) -> Unit> = listOf(
    // 1 -> 2: averaged epoch count per vertex (C-02).
    { db -> db.execSQL("ALTER TABLE m123_vertices ADD COLUMN averaged_epochs INTEGER") },
    // 2 -> 3: project attributes (P-04).
    { db -> projectAttributesTable(db) },
    // 3 -> 4: photo points (C-09).
    { db -> photosTable(db) },
)

/**
 * SQL identifier from free text: letters, digits, underscore; never empty, never starting with a digit.
 * Non-ASCII letters (e.g. accented names) are kept, since SQLite and QGIS accept them in quoted identifiers.
 */
internal fun sanitizeIdentifier(text: String, fallback: String): String {
    val cleaned = text.trim().map { if (it.isLetterOrDigit() || it == '_') it else '_' }.joinToString("")
        .replace(Regex("_+"), "_").trim('_').take(48)
    val base = cleaned.ifEmpty { fallback }
    return if (base.first().isDigit()) "${fallback}_$base" else base
}

/** First of base, base_2, base_3… not in [taken] (case-insensitive, as SQLite compares identifiers). */
internal fun uniqueName(base: String, taken: Set<String>, reserved: (String) -> Boolean = { false }): String {
    val lower = taken.map { it.lowercase() }.toSet()
    var candidate = base
    var n = 2
    while (candidate.lowercase() in lower || reserved(candidate)) candidate = "${base}_${n++}"
    return candidate
}
