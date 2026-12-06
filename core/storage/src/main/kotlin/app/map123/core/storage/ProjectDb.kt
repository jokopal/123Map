package app.map123.core.storage

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import app.map123.core.geo.Crs
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.AttributeValue
import app.map123.core.model.CoordinateSource
import app.map123.core.model.Feature
import app.map123.core.model.FixQuality
import app.map123.core.model.GeometryType
import app.map123.core.model.HeightSource
import app.map123.core.model.Layer
import app.map123.core.model.PhotoPoint
import app.map123.core.model.PointShape
import app.map123.core.model.Project
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.ProjectAttributeType
import app.map123.core.model.SyncMeta
import app.map123.core.model.Track
import app.map123.core.model.Vertex
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.UUID

private const val OWNER_FEATURE = "feature"
private const val OWNER_TRACK = "track"
private const val OWNER_PHOTO = "photo"

/** A complete feature for [ProjectDb.addFeatures]. [attributes]: field uuid to value. Vertex meta, owner and seq are assigned on insert. */
class NewFeature(val name: String, val remarks: String, val vertices: List<Vertex>, val attributes: Map<String, String>)

/**
 * One open project (a GeoPackage file). Every write is its own SQLite transaction, so a vertex is on disk
 * the moment [appendVertex] returns. Geometries are rebuilt from m123_vertices inside the same transaction.
 * Thread-safe: SQLiteDatabase serialises access.
 */
class ProjectDb internal constructor(
    internal val db: SQLiteDatabase,
    val file: File,
    private val deviceId: String,
    private val clock: () -> Long,
) : Closeable {

    // ---- project ----

    val project: Project
        get() = db.rawQuery("SELECT * FROM m123_project LIMIT 1", null).use { c ->
            check(c.moveToFirst()) { "project row missing" }
            Project(
                meta = c.meta(),
                name = c.str("name"),
                description = c.str("description"),
                templateName = c.str("template_name"),
                templateAuthor = c.str("template_author"),
                displayCrs = c.str("display_crs"),
                info = JSONObject(c.str("info_json")).let { o -> o.keys().asSequence().associateWith { o.getString(it) } },
            )
        }

    val schemaVersion: Int
        get() = db.rawQuery("SELECT schema_version FROM m123_project LIMIT 1", null).use { c -> c.moveToFirst(); c.getInt(0) }

    fun updateProject(name: String, description: String, info: Map<String, String> = project.info) = tx {
        val cv = ContentValues().apply {
            put("name", name)
            put("description", description)
            put("info_json", JSONObject(info).toString())
            put("updated_at", clock())
        }
        db.update("m123_project", cv, null, null)
    }

    /** CRS for showing coordinates (K-02), one that [Crs] knows. Storage stays WGS84. */
    fun setDisplayCrs(epsg: Int) = tx {
        requireNotNull(Crs.byEpsg(epsg)) { "unknown CRS EPSG:$epsg" }
        db.execSQL("UPDATE m123_project SET display_crs = ?, updated_at = ?", arrayOf<Any>("EPSG:$epsg", clock()))
    }

    /** The template this project was made from (P-05). */
    internal fun setTemplate(name: String, author: String) = tx {
        db.execSQL("UPDATE m123_project SET template_name = ?, template_author = ?, updated_at = ?", arrayOf<Any>(name, author, clock()))
    }

    /** In order (P-04). */
    fun projectAttributes(): List<ProjectAttribute> =
        db.rawQuery("SELECT * FROM m123_project_attributes WHERE deleted = 0 ORDER BY ord, fid", null).use { c -> c.map { toProjectAttribute() } }

    /**
     * Makes [list], in its order, the project's attributes: known uuids are updated, new ones added (a blank uuid gets
     * one), the others soft-deleted. The uuid is the only part of meta that counts; rows that stay the same keep theirs.
     */
    fun saveProjectAttributes(list: List<ProjectAttribute>) = tx {
        val uuids = list.map { it.meta.uuid }.filter { it.isNotBlank() }
        require(uuids.size == uuids.distinct().size) { "duplicate attribute uuid" }
        val stored = db.rawQuery("SELECT * FROM m123_project_attributes", null).use { c -> c.map { toProjectAttribute() to int("ord") } }
            .associateBy { it.first.meta.uuid }
        val now = clock()
        list.forEachIndexed { order, a ->
            val old = stored[a.meta.uuid]
            val meta = when {
                old != null -> old.first.meta.copy(deleted = false)
                else -> newMeta().let { if (a.meta.uuid.isBlank()) it else it.copy(uuid = a.meta.uuid) }
            }
            val row = a.copy(meta = meta)
            if (old == null) {
                db.insertOrThrow("m123_project_attributes", null, row.toValues(order))
            } else if (row != old.first || order != old.second) {
                val changed = row.copy(meta = meta.copy(updatedAt = now, deviceId = deviceId))
                db.update("m123_project_attributes", changed.toValues(order), "uuid = ?", arrayOf(meta.uuid))
            }
        }
        for ((uuid, old) in stored) if (!old.first.meta.deleted && uuid !in uuids) {
            db.execSQL("UPDATE m123_project_attributes SET deleted = 1, updated_at = ?, device_id = ? WHERE uuid = ?", arrayOf<Any>(now, deviceId, uuid))
        }
    }

    // ---- layers ----

    fun layers(): List<Layer> =
        db.rawQuery("SELECT * FROM m123_layers WHERE deleted = 0 ORDER BY z_index, fid", null).use { c -> c.map { toLayer() } }

    fun addLayer(
        name: String,
        type: GeometryType,
        color: Int,
        fillColor: Int = color,
        group: String = "",
    ): Layer = tx {
        val taken = db.rawQuery("SELECT table_name FROM gpkg_contents", null).use { c -> c.map { getString(0) } }.toSet()
        // A reserved prefix stays reserved whatever is appended.
        val base = sanitizeIdentifier(name, "layer").let { if (isReservedTableName("${it}_")) "layer_$it" else it }
        val table = uniqueName(base, taken, ::isReservedTableName)
        featureTable(db, table, uniqueIdentifier(name), GpkgGeometry.typeName(type))
        val top = db.rawQuery("SELECT MAX(z_index) FROM m123_layers WHERE deleted = 0", null).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) + 1 else 0 }
        val layer = Layer(newMeta(), name, group, type, color, fillColor, zIndex = top)
        db.insertOrThrow("m123_layers", null, layer.toValues(table))
        layer
    }

    fun updateLayer(layer: Layer) = tx {
        val cv = layer.toValues(tableOf(layer.meta.uuid)).apply {
            remove("uuid"); remove("table_name"); remove("created_at"); put("updated_at", clock())
        }
        db.update("m123_layers", cv, "uuid = ?", arrayOf(layer.meta.uuid))
        db.execSQL("UPDATE gpkg_contents SET identifier = ? WHERE table_name = ?", arrayOf(uniqueIdentifier(layer.name, tableOf(layer.meta.uuid)), tableOf(layer.meta.uuid)))
    }

    /** Soft delete: the layer and its table stay for sync, hidden from [layers]. */
    fun deleteLayer(layerUuid: String) = tx {
        db.execSQL("UPDATE m123_layers SET deleted = 1, updated_at = ? WHERE uuid = ?", arrayOf<Any>(clock(), layerUuid))
    }

    // ---- attribute fields ----

    fun fields(layerUuid: String): List<AttributeField> =
        db.rawQuery("SELECT * FROM m123_fields WHERE layer_uuid = ? AND deleted = 0 ORDER BY ord, fid", arrayOf(layerUuid)).use { c ->
            c.map { toField() }
        }

    fun addField(layerUuid: String, name: String, type: AttributeType, choices: List<String> = emptyList()): AttributeField = tx {
        val table = tableOf(layerUuid)
        val existing = db.rawQuery("PRAGMA table_info(${quote(table)})", null).use { c -> c.map { getString(1) } }.toSet()
        val column = uniqueName(sanitizeIdentifier(name, "field"), existing + CORE_FEATURE_COLUMNS)
        db.execSQL("ALTER TABLE ${quote(table)} ADD COLUMN ${quote(column)} ${mirrorType(type.name)}")
        val order = db.rawQuery("SELECT COALESCE(MAX(ord), -1) + 1 FROM m123_fields WHERE layer_uuid = ?", arrayOf(layerUuid)).use { c ->
            c.moveToFirst(); c.getInt(0)
        }
        val field = AttributeField(newMeta(), layerUuid, name, type, choices, order)
        db.insertOrThrow("m123_fields", null, ContentValues().apply {
            put("uuid", field.meta.uuid); put("layer_uuid", layerUuid); put("name", name); put("column_name", column)
            put("type", type.name); put("choices_json", JSONArray(choices).toString()); put("ord", order); putMeta(field.meta)
        })
        field
    }

    /**
     * Changes name, choices and order of a field; its type and layer are fixed. The column in the layer table keeps its
     * name until the project is exported ([writeCleanCopy]).
     */
    fun updateField(field: AttributeField) = tx {
        val old = db.rawQuery("SELECT * FROM m123_fields WHERE uuid = ? AND deleted = 0", arrayOf(field.meta.uuid)).use { c ->
            require(c.moveToFirst()) { "unknown field ${field.meta.uuid}" }
            c.toField()
        }
        require(field.layerUuid == old.layerUuid) { "field ${field.meta.uuid} belongs to another layer" }
        require(field.type == old.type) { "a field keeps its type" }
        db.update("m123_fields", ContentValues().apply {
            put("name", field.name); put("choices_json", JSONArray(field.choices).toString()); put("ord", field.order)
            put("updated_at", clock()); put("device_id", deviceId)
        }, "uuid = ?", arrayOf(field.meta.uuid))
        touch(tableOf(field.layerUuid))
    }

    /** Soft delete: the values stay for sync, but the field is gone from [fields] and from exports. */
    fun deleteField(layerUuid: String, fieldUuid: String) = tx {
        val now = clock()
        val n = db.update("m123_fields", ContentValues().apply {
            put("deleted", 1); put("updated_at", now); put("device_id", deviceId)
        }, "uuid = ? AND layer_uuid = ? AND deleted = 0", arrayOf(fieldUuid, layerUuid))
        require(n == 1) { "unknown field $fieldUuid" }
        db.execSQL(
            "UPDATE m123_layers SET label_field_uuid = NULL, updated_at = ?, device_id = ? WHERE uuid = ? AND label_field_uuid = ?",
            arrayOf<Any>(now, deviceId, layerUuid, fieldUuid),
        )
        touch(tableOf(layerUuid))
    }

    // ---- features ----

    fun newFeature(layerUuid: String, name: String = "", remarks: String = ""): Feature = tx {
        val layer = layer(layerUuid)
        val meta = newMeta()
        db.insertOrThrow(quote(tableOf(layerUuid)), null, ContentValues().apply {
            put("uuid", meta.uuid); put("name", name); put("remarks", remarks); putMeta(meta)
        })
        touch(tableOf(layerUuid))
        Feature(meta, layerUuid, name, remarks, layer.geometryType, emptyList(), emptyList())
    }

    /**
     * Inserts many complete features in one transaction (all or none), as [newFeature], [appendVertex] and
     * [setAttribute] would, without their per-vertex geometry rewrite. Returns the number of features.
     */
    fun addFeatures(layerUuid: String, features: Sequence<NewFeature>): Int = tx {
        val type = layer(layerUuid).geometryType
        val table = tableOf(layerUuid)
        val columns = db.rawQuery("SELECT uuid, column_name, type FROM m123_fields WHERE layer_uuid = ?", arrayOf(layerUuid)).use { c ->
            c.map { getString(0) to (getString(1) to AttributeType.valueOf(getString(2))) }
        }.toMap()
        var count = 0
        for (f in features) {
            val meta = newMeta()
            val row = ContentValues().apply {
                put("uuid", meta.uuid); put("name", f.name); put("remarks", f.remarks); putMeta(meta)
                GpkgGeometry.encode(type, f.vertices.map { it.toLatLon() })?.let { put("geom", it) }
            }
            for ((fieldUuid, value) in f.attributes) {
                val (column, attrType) = requireNotNull(columns[fieldUuid]) { "unknown field $fieldUuid" }
                row.putMirror(column, attrType, value)
                val valueMeta = newMeta()
                db.insertOrThrow("m123_attribute_values", null, ContentValues().apply {
                    put("uuid", valueMeta.uuid); put("feature_uuid", meta.uuid); put("field_uuid", fieldUuid); put("value", value); putMeta(valueMeta)
                })
            }
            db.insertOrThrow(quote(table), null, row)
            f.vertices.forEachIndexed { seq, v ->
                db.insertOrThrow("m123_vertices", null, v.copy(meta = newMeta(), featureUuid = meta.uuid, seq = seq).toValues(OWNER_FEATURE))
            }
            count++
        }
        touch(table)
        count
    }

    /** Runs [block] in one transaction: if it throws, every change it made is undone. Other writers wait meanwhile. */
    fun <T> transaction(block: () -> T): T = tx(block)

    fun features(layerUuid: String): List<Feature> {
        val layer = layer(layerUuid)
        val table = tableOf(layerUuid)
        val vertices = db.rawQuery(
            """SELECT v.* FROM m123_vertices v JOIN ${quote(table)} f ON f.uuid = v.owner_uuid
               WHERE v.owner_kind = ? AND v.deleted = 0 AND f.deleted = 0 ORDER BY v.owner_uuid, v.seq""",
            arrayOf(OWNER_FEATURE),
        ).use { c -> c.map { toVertex() } }.groupBy { it.featureUuid }
        val values = db.rawQuery(
            """SELECT a.* FROM m123_attribute_values a JOIN ${quote(table)} f ON f.uuid = a.feature_uuid
               WHERE a.deleted = 0 AND f.deleted = 0""",
            null,
        ).use { c -> c.map { toAttributeValue() } }.groupBy { it.featureUuid }
        return db.rawQuery("SELECT * FROM ${quote(table)} WHERE deleted = 0 ORDER BY fid", null).use { c ->
            c.map {
                val meta = meta()
                Feature(meta, layerUuid, str("name"), str("remarks"), layer.geometryType, vertices[meta.uuid].orEmpty(), values[meta.uuid].orEmpty())
            }
        }
    }

    fun feature(layerUuid: String, featureUuid: String): Feature? = features(layerUuid).firstOrNull { it.meta.uuid == featureUuid }

    fun updateFeature(layerUuid: String, featureUuid: String, name: String, remarks: String) = tx {
        db.update(quote(tableOf(layerUuid)), ContentValues().apply {
            put("name", name); put("remarks", remarks); put("updated_at", clock())
        }, "uuid = ?", arrayOf(featureUuid))
        touch(tableOf(layerUuid))
    }

    fun deleteFeature(layerUuid: String, featureUuid: String) = tx {
        db.execSQL("UPDATE ${quote(tableOf(layerUuid))} SET deleted = 1, updated_at = ? WHERE uuid = ?", arrayOf<Any>(clock(), featureUuid))
        touch(tableOf(layerUuid))
    }

    /**
     * Appends a vertex and rewrites the feature geometry, in one transaction. [vertex] supplies the position and
     * GNSS metadata; its meta, owner and seq are assigned here. Returns the stored vertex.
     */
    fun appendVertex(layerUuid: String, featureUuid: String, vertex: Vertex): Vertex = tx {
        val stored = insertVertex(featureUuid, OWNER_FEATURE, vertex)
        rewriteFeatureGeometry(layerUuid, featureUuid)
        stored
    }

    /** Soft-deletes one vertex (e.g. undo last point) and rewrites the geometry. */
    fun deleteVertex(layerUuid: String, featureUuid: String, vertexUuid: String) = tx {
        db.execSQL("UPDATE m123_vertices SET deleted = 1, updated_at = ? WHERE uuid = ?", arrayOf<Any>(clock(), vertexUuid))
        rewriteFeatureGeometry(layerUuid, featureUuid)
    }

    /** Live vertices of one feature, in order. */
    fun vertices(featureUuid: String): List<Vertex> = ownerVertices(featureUuid, OWNER_FEATURE)

    /**
     * Inserts a vertex so it becomes live vertex number [index] (0-based; index == count appends), then rewrites the
     * geometry. Later vertices, soft-deleted ones included, move up one seq so every seq stays unique.
     */
    fun insertVertex(layerUuid: String, featureUuid: String, index: Int, vertex: Vertex): Vertex = tx {
        val live = ownerVertices(featureUuid, OWNER_FEATURE)
        require(index in 0..live.size) { "index $index outside 0..${live.size}" }
        val stored = if (index == live.size) {
            insertVertex(featureUuid, OWNER_FEATURE, vertex)
        } else {
            val seq = live[index].seq
            db.execSQL(
                "UPDATE m123_vertices SET seq = seq + 1, updated_at = ?, device_id = ? WHERE owner_uuid = ? AND seq >= ?",
                arrayOf<Any>(clock(), deviceId, featureUuid, seq),
            )
            vertex.copy(meta = newMeta(), featureUuid = featureUuid, seq = seq).also {
                db.insertOrThrow("m123_vertices", null, it.toValues(OWNER_FEATURE))
            }
        }
        rewriteFeatureGeometry(layerUuid, featureUuid)
        stored
    }

    /**
     * Replaces the position and metadata of a vertex (e.g. moved on the map), keeping its uuid, owner and order,
     * then rewrites the geometry. Returns the stored vertex.
     */
    fun updateVertex(layerUuid: String, featureUuid: String, vertexUuid: String, vertex: Vertex): Vertex = tx {
        val old = db.rawQuery("SELECT * FROM m123_vertices WHERE uuid = ?", arrayOf(vertexUuid)).use { c ->
            require(c.moveToFirst()) { "unknown vertex $vertexUuid" }
            c.toVertex()
        }
        require(old.featureUuid == featureUuid) { "vertex $vertexUuid does not belong to $featureUuid" }
        val stored = vertex.copy(meta = old.meta.copy(updatedAt = clock(), deviceId = deviceId), featureUuid = featureUuid, seq = old.seq)
        db.update("m123_vertices", stored.toValues(OWNER_FEATURE).apply { remove("uuid"); remove("created_at") }, "uuid = ?", arrayOf(vertexUuid))
        rewriteFeatureGeometry(layerUuid, featureUuid)
        stored
    }

    /** Undoes [deleteVertex]: the vertex is live again at its old position in the order. */
    fun restoreVertex(layerUuid: String, featureUuid: String, vertexUuid: String) = tx {
        db.execSQL(
            "UPDATE m123_vertices SET deleted = 0, updated_at = ?, device_id = ? WHERE uuid = ? AND owner_uuid = ?",
            arrayOf<Any>(clock(), deviceId, vertexUuid, featureUuid),
        )
        rewriteFeatureGeometry(layerUuid, featureUuid)
    }

    /** Undoes [deleteFeature]. */
    fun restoreFeature(layerUuid: String, featureUuid: String) = tx {
        db.execSQL(
            "UPDATE ${quote(tableOf(layerUuid))} SET deleted = 0, updated_at = ?, device_id = ? WHERE uuid = ?",
            arrayOf<Any>(clock(), deviceId, featureUuid),
        )
        touch(tableOf(layerUuid))
    }

    /** Sets an attribute value and mirrors it into the layer table column, in one transaction. */
    fun setAttribute(layerUuid: String, featureUuid: String, fieldUuid: String, value: String) = tx {
        val now = clock()
        val updated = db.update("m123_attribute_values", ContentValues().apply {
            put("value", value); put("updated_at", now); put("device_id", deviceId); put("deleted", 0)
        }, "feature_uuid = ? AND field_uuid = ?", arrayOf(featureUuid, fieldUuid))
        if (updated == 0) {
            db.insertOrThrow("m123_attribute_values", null, ContentValues().apply {
                put("uuid", UUID.randomUUID().toString()); put("feature_uuid", featureUuid); put("field_uuid", fieldUuid)
                put("value", value); putMeta(SyncMeta(UUID.randomUUID().toString(), now, now, deviceId))
            })
        }
        val (column, type) = db.rawQuery("SELECT column_name, type FROM m123_fields WHERE uuid = ?", arrayOf(fieldUuid)).use { c ->
            require(c.moveToFirst()) { "unknown field $fieldUuid" }
            c.getString(0) to AttributeType.valueOf(c.getString(1))
        }
        val cv = ContentValues().apply {
            putMirror(column, type, value)
            put("updated_at", now)
        }
        db.update(quote(tableOf(layerUuid)), cv, "uuid = ?", arrayOf(featureUuid))
        touch(tableOf(layerUuid))
    }

    // ---- tracks ----

    fun startTrack(name: String, color: Int, remarks: String = ""): Track = tx {
        val meta = newMeta()
        db.insertOrThrow(TRACKS_TABLE, null, ContentValues().apply {
            put("uuid", meta.uuid); put("name", name); put("remarks", remarks); put("color", color); putMeta(meta)
        })
        touch(TRACKS_TABLE)
        Track(meta, name, color, remarks, emptyList())
    }

    fun appendTrackVertex(trackUuid: String, vertex: Vertex): Vertex = tx {
        val stored = insertVertex(trackUuid, OWNER_TRACK, vertex)
        val points = ownerVertices(trackUuid, OWNER_TRACK).map { it.toLatLon() }
        db.update(TRACKS_TABLE, ContentValues().apply {
            val g = GpkgGeometry.encode(GeometryType.LINE, points)
            if (g != null) put("geom", g) else putNull("geom")
            put("updated_at", clock())
        }, "uuid = ?", arrayOf(trackUuid))
        touch(TRACKS_TABLE)
        stored
    }

    fun tracks(): List<Track> {
        val vertices = db.rawQuery(
            "SELECT * FROM m123_vertices WHERE owner_kind = ? AND deleted = 0 ORDER BY owner_uuid, seq",
            arrayOf(OWNER_TRACK),
        ).use { c -> c.map { toVertex() } }.groupBy { it.featureUuid }
        return db.rawQuery("SELECT * FROM $TRACKS_TABLE WHERE deleted = 0 ORDER BY fid", null).use { c ->
            c.map { val m = meta(); Track(m, str("name"), int("color"), str("remarks"), vertices[m.uuid].orEmpty()) }
        }
    }

    fun deleteTrack(trackUuid: String) = tx {
        db.execSQL("UPDATE $TRACKS_TABLE SET deleted = 1, updated_at = ? WHERE uuid = ?", arrayOf<Any>(clock(), trackUuid))
    }

    // ---- photo points (C-09) ----

    /** Live photo points in the order taken, newest last. */
    fun photos(): List<PhotoPoint> {
        val vertices = db.rawQuery(
            "SELECT * FROM m123_vertices WHERE owner_kind = ? AND deleted = 0 ORDER BY owner_uuid, seq",
            arrayOf(OWNER_PHOTO),
        ).use { c -> c.map { toVertex() } }.groupBy { it.featureUuid }
        return db.rawQuery("SELECT * FROM $PHOTOS_TABLE WHERE deleted = 0 ORDER BY fid", null).use { c ->
            c.map { val m = meta(); vertices[m.uuid]?.last()?.let { PhotoPoint(m, str("path"), str("remarks"), it) } }
        }.filterNotNull()
    }

    /**
     * Records a photo taken at [vertex]. [path] is relative to media/ and must stay inside it; the file itself is the
     * caller's. Returns the stored photo point.
     */
    fun addPhoto(path: String, remarks: String, vertex: Vertex): PhotoPoint = tx {
        require(isSafeMediaPath(path)) { "bad media path" }
        require(vertex.lat in -90.0..90.0 && vertex.lon in -180.0..180.0) { "position out of range" }
        val meta = newMeta()
        db.insertOrThrow(PHOTOS_TABLE, null, ContentValues().apply {
            put("uuid", meta.uuid); put("name", path.substringAfterLast('/')); put("remarks", remarks); put("path", path); putMeta(meta)
            GpkgGeometry.encode(GeometryType.POINT, listOf(vertex.toLatLon()))?.let { put("geom", it) }
        })
        val stored = insertVertex(meta.uuid, OWNER_PHOTO, vertex)
        touch(PHOTOS_TABLE)
        PhotoPoint(meta, path, remarks, stored)
    }

    fun updatePhoto(uuid: String, remarks: String) = tx {
        val n = db.update(PHOTOS_TABLE, ContentValues().apply {
            put("remarks", remarks); put("updated_at", clock()); put("device_id", deviceId)
        }, "uuid = ?", arrayOf(uuid))
        require(n == 1) { "unknown photo $uuid" }
        touch(PHOTOS_TABLE)
    }

    /** Soft delete: the file stays, and [restorePhoto] brings the point back. */
    fun deletePhoto(uuid: String) = setPhotoDeleted(uuid, true)

    fun restorePhoto(uuid: String) = setPhotoDeleted(uuid, false)

    private fun setPhotoDeleted(uuid: String, deleted: Boolean) = tx {
        db.execSQL(
            "UPDATE $PHOTOS_TABLE SET deleted = ?, updated_at = ?, device_id = ? WHERE uuid = ?",
            arrayOf<Any>(if (deleted) 1 else 0, clock(), deviceId, uuid),
        )
        touch(PHOTOS_TABLE)
    }

    // ---- maintenance ----

    /** Folds the WAL into the main file so the .gpkg alone is complete. */
    fun checkpoint() {
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
    }

    /** Runs [block] holding the write lock: other writers wait, readers continue. */
    internal fun <T> withWriteLock(block: () -> T): T = tx(block)

    /**
     * Copies the file to [dest] as a self-contained GeoPackage (WAL folded in, journal_mode=DELETE).
     * This project keeps working during and after the copy.
     */
    internal fun snapshotTo(dest: File) {
        checkpoint()
        // Writers wait while we copy; whatever reached the WAL after the checkpoint is copied alongside.
        withWriteLock {
            file.copyTo(dest, overwrite = true)
            val wal = File(file.path + "-wal")
            if (wal.exists() && wal.length() > 0) wal.copyTo(File(dest.path + "-wal"), overwrite = true)
        }
        SQLiteDatabase.openDatabase(dest.path, null, SQLiteDatabase.OPEN_READWRITE).use { copy ->
            copy.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
        }
    }

    /**
     * Writes a clean GeoPackage copy for export (E-01): soft-deleted rows are removed, as are layers not in
     * [layerUuids] (null keeps every live layer) and, unless [includeTracks], all tracks. With [from] or [to] (epoch
     * milliseconds, inclusive) only features and tracks whose first vertex lies in that range stay; one without vertices
     * counts by its creation time. Attribute columns follow the current fields. The geometries are written in [epsg];
     * m123_vertices always stays WGS84. A position outside the range of that CRS is an [IllegalArgumentException].
     * Photo points follow the time range, unless [includePhotos] is false. The file is vacuumed.
     */
    fun writeCleanCopy(
        dest: File, layerUuids: Set<String>? = null, includeTracks: Boolean = true,
        from: Long? = null, to: Long? = null, epsg: Int = WGS84_SRS_ID, includePhotos: Boolean = true,
    ) {
        requireNotNull(Crs.byEpsg(epsg)) { "unknown CRS EPSG:$epsg" }
        dest.delete()
        snapshotTo(dest)
        try {
            SQLiteDatabase.openDatabase(dest.path, null, SQLiteDatabase.OPEN_READWRITE).use { copy ->
                copy.beginTransaction()
                try {
                    if (from != null || to != null) pruneByTime(copy, from ?: Long.MIN_VALUE, to ?: Long.MAX_VALUE)
                    pruneCopy(copy, layerUuids, includeTracks, includePhotos)
                    tidyColumns(copy)
                    if (epsg != WGS84_SRS_ID) reproject(copy, epsg)
                    copy.setTransactionSuccessful()
                } finally {
                    copy.endTransaction()
                }
                copy.execSQL("VACUUM")
            }
        } catch (e: Exception) {
            dest.delete()
            throw e
        } finally {
            for (suffix in listOf("-journal", "-wal", "-shm")) File(dest.path + suffix).delete()
        }
    }

    /** Marks what lies outside the range as deleted, for [pruneCopy] to remove. */
    private fun pruneByTime(copy: SQLiteDatabase, from: Long, to: Long) {
        val tables = copy.rawQuery("SELECT table_name FROM m123_layers", null).use { c -> c.map { getString(0) to OWNER_FEATURE } } + (TRACKS_TABLE to OWNER_TRACK) + (PHOTOS_TABLE to OWNER_PHOTO)
        for ((table, kind) in tables) {
            val t = quote(table)
            copy.execSQL(
                """UPDATE $t SET deleted = 1 WHERE deleted = 0 AND COALESCE((SELECT time FROM m123_vertices m123_v WHERE m123_v.owner_uuid = $t.uuid
                   AND m123_v.owner_kind = ? AND m123_v.deleted = 0 ORDER BY m123_v.seq LIMIT 1), created_at) NOT BETWEEN ? AND ?""",
                arrayOf<Any>(kind, from, to),
            )
        }
    }

    /** Gives the attribute columns the current names and order of the fields and drops those of deleted fields. */
    private fun tidyColumns(copy: SQLiteDatabase) {
        val layers = copy.rawQuery("SELECT uuid, table_name, geometry_type FROM m123_layers", null).use { c ->
            c.map { Triple(getString(0), getString(1), GeometryType.valueOf(getString(2))) }
        }
        for ((uuid, table, type) in layers) {
            class F(val uuid: String, val name: String, val column: String, val type: String)
            val fields = copy.rawQuery("SELECT uuid, name, column_name, type FROM m123_fields WHERE layer_uuid = ? ORDER BY ord, fid", arrayOf(uuid)).use { c ->
                c.map { F(getString(0), getString(1), getString(2), getString(3)) }
            }
            val names = ArrayList<String>()
            for (f in fields) names += uniqueName(sanitizeIdentifier(f.name, "field"), CORE_FEATURE_COLUMNS + names)
            val actual = copy.rawQuery("PRAGMA table_info(${quote(table)})", null).use { c -> c.map { getString(1) } }.filter { it !in CORE_FEATURE_COLUMNS }
            if (actual == names && fields.map { it.column } == names) continue
            copy.execSQL("ALTER TABLE ${quote(table)} RENAME TO m123_old")
            val columns = fields.indices.joinToString(", ") { "${quote(names[it])} ${mirrorType(fields[it].type)}" }
            createFeatureTable(copy, table, GpkgGeometry.typeName(type), columns.ifEmpty { null })
            val core = CORE_FEATURE_COLUMNS.joinToString(", ")
            copy.execSQL(
                "INSERT INTO ${quote(table)} (${(listOf(core) + names.map(::quote)).joinToString(", ")}) " +
                    "SELECT ${(listOf(core) + fields.map { quote(it.column) }).joinToString(", ")} FROM m123_old",
            )
            copy.execSQL("DROP TABLE m123_old")
            fields.forEachIndexed { i, f -> copy.execSQL("UPDATE m123_fields SET column_name = ? WHERE uuid = ?", arrayOf(names[i], f.uuid)) }
        }
    }

    /** Rewrites all geometries from m123_vertices in [epsg] and registers that CRS (K-04). */
    private fun reproject(copy: SQLiteDatabase, epsg: Int) {
        val crs = Crs.byEpsg(epsg)!!
        val note = "Converted from WGS 84 (EPSG:4326) to EPSG:$epsg by 123Map" + if (crs.datumAssumed) "; datum taken as WGS 84, no datum or epoch transformation" else ""
        copy.execSQL("INSERT OR REPLACE INTO gpkg_spatial_ref_sys VALUES (?, ?, 'EPSG', ?, ?, ?)", arrayOf<Any>(crs.name, epsg, epsg, Crs.wkt(epsg), note))
        val tables = copy.rawQuery("SELECT table_name, geometry_type FROM m123_layers", null).use { c ->
            c.map { Triple(getString(0), GeometryType.valueOf(getString(1)), OWNER_FEATURE) }
        } + Triple(TRACKS_TABLE, GeometryType.LINE, OWNER_TRACK) + Triple(PHOTOS_TABLE, GeometryType.POINT, OWNER_PHOTO)
        for ((table, type, kind) in tables) {
            val uuids = copy.rawQuery("SELECT uuid FROM ${quote(table)} WHERE geom IS NOT NULL", null).use { c -> c.map { getString(0) } }
            for (uuid in uuids) {
                val points = copy.rawQuery(
                    "SELECT lat, lon FROM m123_vertices WHERE owner_uuid = ? AND owner_kind = ? AND deleted = 0 ORDER BY seq", arrayOf(uuid, kind),
                ).use { c ->
                    c.map { requireNotNull(Crs.fromWgs84(epsg, getDouble(0), getDouble(1))) { "position outside EPSG:$epsg" } }
                }
                val geom: ByteArray? = GpkgGeometry.encodeXY(type, points, epsg)
                copy.update(quote(table), ContentValues().apply { if (geom != null) put("geom", geom) else putNull("geom") }, "uuid = ?", arrayOf(uuid))
            }
            copy.execSQL("UPDATE gpkg_contents SET srs_id = ?, description = ? WHERE table_name = ?", arrayOf<Any>(epsg, note, table))
            copy.execSQL("UPDATE gpkg_geometry_columns SET srs_id = ? WHERE table_name = ?", arrayOf<Any>(epsg, table))
        }
    }

    private fun pruneCopy(copy: SQLiteDatabase, layerUuids: Set<String>?, includeTracks: Boolean, includePhotos: Boolean) {
        val layers = copy.rawQuery("SELECT uuid, table_name, deleted FROM m123_layers", null).use { c ->
            c.map { Triple(getString(0), getString(1), getInt(2) != 0) }
        }
        for ((uuid, table, deleted) in layers) {
            val t = quote(table)
            if (deleted || (layerUuids != null && uuid !in layerUuids)) {
                copy.execSQL("DELETE FROM m123_vertices WHERE owner_kind = ? AND owner_uuid IN (SELECT uuid FROM $t)", arrayOf(OWNER_FEATURE))
                copy.execSQL("DELETE FROM m123_attribute_values WHERE feature_uuid IN (SELECT uuid FROM $t)")
                copy.execSQL("DROP TABLE $t")
                copy.execSQL("DELETE FROM gpkg_geometry_columns WHERE table_name = ?", arrayOf(table))
                copy.execSQL("DELETE FROM gpkg_contents WHERE table_name = ?", arrayOf(table))
                copy.execSQL("DELETE FROM m123_fields WHERE layer_uuid = ?", arrayOf(uuid))
                copy.execSQL("DELETE FROM m123_layers WHERE uuid = ?", arrayOf(uuid))
            } else {
                copy.execSQL("DELETE FROM m123_vertices WHERE owner_kind = ? AND owner_uuid IN (SELECT uuid FROM $t WHERE deleted = 1)", arrayOf(OWNER_FEATURE))
                copy.execSQL("DELETE FROM m123_attribute_values WHERE feature_uuid IN (SELECT uuid FROM $t WHERE deleted = 1)")
                copy.execSQL("DELETE FROM $t WHERE deleted = 1")
            }
        }
        val trackFilter = if (includeTracks) " WHERE deleted = 1" else ""
        copy.execSQL("DELETE FROM m123_vertices WHERE owner_kind = ? AND owner_uuid IN (SELECT uuid FROM $TRACKS_TABLE$trackFilter)", arrayOf(OWNER_TRACK))
        copy.execSQL("DELETE FROM $TRACKS_TABLE$trackFilter")
        val photoFilter = if (includePhotos) " WHERE deleted = 1" else ""
        copy.execSQL("DELETE FROM m123_vertices WHERE owner_kind = ? AND owner_uuid IN (SELECT uuid FROM $PHOTOS_TABLE$photoFilter)", arrayOf(OWNER_PHOTO))
        copy.execSQL("DELETE FROM $PHOTOS_TABLE$photoFilter")
        copy.execSQL("DELETE FROM m123_attribute_values WHERE field_uuid IN (SELECT uuid FROM m123_fields WHERE deleted = 1)")
        for (table in listOf("m123_vertices", "m123_attribute_values", "m123_fields", "m123_project_attributes")) {
            copy.execSQL("DELETE FROM $table WHERE deleted = 1")
        }
    }

    override fun close() {
        if (db.isOpen) {
            runCatching { checkpoint() }
            db.close()
        }
    }

    // ---- internals ----

    private fun <T> tx(block: () -> T): T {
        db.beginTransaction()
        try {
            val r = block()
            db.setTransactionSuccessful()
            return r
        } finally {
            db.endTransaction()
        }
    }

    private fun newMeta() = SyncMeta.new(deviceId, clock())

    private fun layer(layerUuid: String): Layer =
        db.rawQuery("SELECT * FROM m123_layers WHERE uuid = ?", arrayOf(layerUuid)).use { c ->
            require(c.moveToFirst()) { "unknown layer $layerUuid" }
            c.toLayer()
        }

    private fun tableOf(layerUuid: String): String =
        db.rawQuery("SELECT table_name FROM m123_layers WHERE uuid = ?", arrayOf(layerUuid)).use { c ->
            require(c.moveToFirst()) { "unknown layer $layerUuid" }
            c.getString(0)
        }

    /** gpkg_contents.identifier is UNIQUE: suffix duplicates of the human name. */
    private fun uniqueIdentifier(name: String, ownTable: String? = null): String {
        // rawQuery cannot bind null, so the "exclude own table" filter is only added when there is one.
        val (sql, args) = if (ownTable == null) {
            "SELECT identifier FROM gpkg_contents WHERE identifier IS NOT NULL" to null
        } else {
            "SELECT identifier FROM gpkg_contents WHERE identifier IS NOT NULL AND table_name <> ?" to arrayOf(ownTable)
        }
        val taken = db.rawQuery(sql, args).use { c -> c.map { getString(0) } }.toSet()
        return uniqueName(name.ifBlank { "Layer" }, taken)
    }

    private fun touch(table: String) {
        db.execSQL("UPDATE gpkg_contents SET last_change = strftime('%Y-%m-%dT%H:%M:%fZ','now') WHERE table_name = ?", arrayOf(table))
    }

    private fun insertVertex(owner: String, kind: String, v: Vertex): Vertex {
        val seq = db.rawQuery("SELECT COALESCE(MAX(seq), -1) + 1 FROM m123_vertices WHERE owner_uuid = ?", arrayOf(owner)).use { c ->
            c.moveToFirst(); c.getInt(0)
        }
        val stored = v.copy(meta = newMeta(), featureUuid = owner, seq = seq)
        db.insertOrThrow("m123_vertices", null, stored.toValues(kind))
        return stored
    }

    private fun ownerVertices(owner: String, kind: String): List<Vertex> =
        db.rawQuery(
            "SELECT * FROM m123_vertices WHERE owner_uuid = ? AND owner_kind = ? AND deleted = 0 ORDER BY seq",
            arrayOf(owner, kind),
        ).use { c -> c.map { toVertex() } }

    private fun rewriteFeatureGeometry(layerUuid: String, featureUuid: String) {
        val type = layer(layerUuid).geometryType
        val geom = GpkgGeometry.encode(type, ownerVertices(featureUuid, OWNER_FEATURE).map { it.toLatLon() })
        db.update(quote(tableOf(layerUuid)), ContentValues().apply {
            if (geom != null) put("geom", geom) else putNull("geom")
            put("updated_at", clock())
        }, "uuid = ?", arrayOf(featureUuid))
        touch(tableOf(layerUuid))
    }
}

// ---- row mapping ----

private inline fun <T> Cursor.map(row: Cursor.() -> T): List<T> {
    val out = ArrayList<T>(count)
    while (moveToNext()) out += row()
    return out
}

private fun Cursor.idx(col: String) = getColumnIndexOrThrow(col)
private fun Cursor.str(col: String): String = getString(idx(col)) ?: ""
private fun Cursor.strOrNull(col: String): String? = idx(col).let { if (isNull(it)) null else getString(it) }
private fun Cursor.int(col: String): Int = getInt(idx(col))
private fun Cursor.intOrNull(col: String): Int? = idx(col).let { if (isNull(it)) null else getInt(it) }
private fun Cursor.long(col: String): Long = getLong(idx(col))
private fun Cursor.longOrNull(col: String): Long? = idx(col).let { if (isNull(it)) null else getLong(it) }
private fun Cursor.double(col: String): Double = getDouble(idx(col))
private fun Cursor.doubleOrNull(col: String): Double? = idx(col).let { if (isNull(it)) null else getDouble(it) }
private fun Cursor.bool(col: String): Boolean = getInt(idx(col)) != 0

private fun Cursor.meta() = SyncMeta(str("uuid"), long("created_at"), long("updated_at"), str("device_id"), bool("deleted"))

private fun ContentValues.putMeta(m: SyncMeta) {
    put("created_at", m.createdAt); put("updated_at", m.updatedAt); put("device_id", m.deviceId); put("deleted", if (m.deleted) 1 else 0)
}

/** Attribute value as kept in the layer table: numbers as DOUBLE, NULL when the text is not one. */
private fun ContentValues.putMirror(column: String, type: AttributeType, value: String) {
    if (type == AttributeType.NUMERIC) {
        val n = value.trim().replace(',', '.').toDoubleOrNull()
        if (n != null) put(column, n) else putNull(column)
    } else {
        put(column, value)
    }
}

private fun Cursor.toLayer() = Layer(
    meta = meta(),
    name = str("name"),
    group = str("grp"),
    geometryType = GeometryType.valueOf(str("geometry_type")),
    color = int("color"),
    fillColor = int("fill_color"),
    lineWidth = double("line_width").toFloat(),
    pointShape = PointShape.valueOf(str("point_shape")),
    pngSymbol = idx("png_symbol").let { if (isNull(it)) null else getBlob(it) },
    zIndex = int("z_index"),
    labelFieldUuid = strOrNull("label_field_uuid"),
    active = bool("active"),
    visible = bool("visible"),
)

private fun Layer.toValues(table: String) = ContentValues().apply {
    put("uuid", meta.uuid); put("table_name", table); put("name", name); put("grp", group); put("geometry_type", geometryType.name)
    put("color", color); put("fill_color", fillColor); put("line_width", lineWidth.toDouble()); put("point_shape", pointShape.name)
    if (pngSymbol != null) put("png_symbol", pngSymbol) else putNull("png_symbol")
    put("z_index", zIndex); put("label_field_uuid", labelFieldUuid); put("active", if (active) 1 else 0); put("visible", if (visible) 1 else 0)
    putMeta(meta)
}

private fun Cursor.toField() = AttributeField(
    meta = meta(),
    layerUuid = str("layer_uuid"),
    name = str("name"),
    type = AttributeType.valueOf(str("type")),
    choices = JSONArray(str("choices_json")).let { a -> List(a.length()) { a.getString(it) } },
    order = int("ord"),
)

private fun Cursor.toProjectAttribute() = ProjectAttribute(
    meta = meta(),
    name = str("name"),
    value = str("value"),
    type = ProjectAttributeType.valueOf(str("type")),
    choices = JSONArray(str("choices_json")).let { a -> List(a.length()) { a.getString(it) } },
    required = bool("required"),
    maxLength = int("max_length"),
)

private fun ProjectAttribute.toValues(order: Int) = ContentValues().apply {
    put("uuid", meta.uuid); put("name", name); put("value", value); put("type", type.name); put("choices_json", JSONArray(choices).toString())
    put("required", if (required) 1 else 0); put("max_length", maxLength); put("ord", order); putMeta(meta)
}

private fun Cursor.toAttributeValue() = AttributeValue(meta(), str("feature_uuid"), str("field_uuid"), str("value"))

private fun Cursor.toVertex() = Vertex(
    meta = meta(),
    featureUuid = str("owner_uuid"),
    seq = int("seq"),
    lat = double("lat"),
    lon = double("lon"),
    ellipsoidHeight = doubleOrNull("ellipsoid_height"),
    geoidSeparation = doubleOrNull("geoid_separation"),
    orthoHeight = doubleOrNull("ortho_height"),
    heightSource = HeightSource.valueOf(str("height_source")),
    speed = doubleOrNull("speed"),
    bearing = doubleOrNull("bearing"),
    time = long("time"),
    startTime = longOrNull("start_time"),
    accuracyH = doubleOrNull("accuracy_h"),
    accuracyV = doubleOrNull("accuracy_v"),
    fixQuality = FixQuality.valueOf(str("fix_quality")),
    antennaHeight = double("antenna_height"),
    satellites = intOrNull("satellites"),
    hdop = doubleOrNull("hdop"),
    pdop = doubleOrNull("pdop"),
    source = CoordinateSource.valueOf(str("source")),
    frame = str("frame"),
    epoch = doubleOrNull("epoch"),
    rawPosition = strOrNull("raw_position"),
    averagedEpochs = intOrNull("averaged_epochs"),
)

private fun Vertex.toValues(kind: String) = ContentValues().apply {
    put("uuid", meta.uuid); put("owner_uuid", featureUuid); put("owner_kind", kind); put("seq", seq)
    put("lat", lat); put("lon", lon); put("ellipsoid_height", ellipsoidHeight); put("geoid_separation", geoidSeparation)
    put("ortho_height", orthoHeight); put("height_source", heightSource.name); put("speed", speed); put("bearing", bearing)
    put("time", time); put("start_time", startTime); put("accuracy_h", accuracyH); put("accuracy_v", accuracyV)
    put("fix_quality", fixQuality.name); put("antenna_height", antennaHeight); put("satellites", satellites)
    put("hdop", hdop); put("pdop", pdop); put("source", source.name); put("frame", frame); put("epoch", epoch)
    put("raw_position", rawPosition); put("averaged_epochs", averagedEpochs)
    putMeta(meta)
}
