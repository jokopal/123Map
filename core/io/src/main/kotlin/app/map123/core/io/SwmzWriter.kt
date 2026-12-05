package app.map123.core.io

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.AttributeType
import app.map123.core.model.FixQuality
import app.map123.core.model.Vertex
import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A SW Maps project archive (E-02) as SwMapsLib's SwmzWriter and SwMapsV2Writer write one (BSD-3, see
 * core/io/NOTICE-SwMapsLib.txt): `Projects/<name>.swm2`, a version 2 database (user_version 115) with SwMapsV2Writer's
 * tables, and the media files under `Photos/`, named in the values by file name only. Nothing beyond what SwMapsLib
 * publishes is written: project_info holds only template_name and template_author, layer_style and external_layers stay
 * empty, and numbers 123Map does not have are 0 as SwMapsLib writes them. elv is the ellipsoidal height and ortho_ht the
 * orthometric one, as SwMapsLib.Conversions uses them. Names that must be unique (layers, tracks, project attributes,
 * media files) get "_2" and so on.
 */
internal object SwmzWriter {
    const val VERSION = 115

    /** SwMapsV2Writer.CreateTables, verbatim. */
    private val SCHEMA = listOf(
        "CREATE TABLE project_info(attr TEXT UNIQUE, value TEXT);",
        "CREATE TABLE project_attributes(attr TEXT UNIQUE NOT NULL,value TEXT,data_type TEXT,field_choices TEXT,required_field INTEGER,field_length INTEGER);",
        "CREATE TABLE external_layers(uuid TEXT UNIQUE NOT NULL,name TEXT,source_type TEXT,full_path TEXT,z_index NUMBER,active NUMBER,wms_layer_name TEXT,gpkg_layers TEXT,cache NUMBER);",
        "CREATE TABLE feature_layers(uuid TEXT UNIQUE NOT NULL,name TEXT UNIQUE NOT NULL,group_name TEXT,geom_type TEXT,point_symbol TEXT,color INTEGER," +
            "fill_color INTEGER,line_width INTEGER,label_field_id TEXT,active INTEGER,drawn INTEGER,png_symbol BLOB,z_index INTEGER)",
        "CREATE TABLE attribute_fields(uuid TEXT UNIQUE NOT NULL,layer_id TEXT,field_name TEXT,data_type TEXT,field_choices TEXT);",
        "CREATE TABLE attribute_values(item_id TEXT,field_id TEXT,data_type TEXT,value TEXT);",
        "CREATE TABLE features(uuid TEXT UNIQUE NOT NULL,layer_id TEXT,name TEXT,remarks TEXT)",
        "CREATE TABLE points(uuid TEXT UNIQUE NOT NULL,fid TEXT,seq NUMBER,lat NUMBER,lon NUMBER,elv  NUMBER,ortho_ht  NUMBER,time NUMBER,start_time NUMBER," +
            "instrument_ht NUMBER,fix_quality NUMBER,speed NUMBER,snap_id TEXT,bearing NUMBER,accuracy_h NUMBER,accuracy_v NUMBER,pos_data TEXT,additional_data TEXT)",
        "CREATE TABLE photos(uuid TEXT UNIQUE NOT NULL,remarks TEXT,photo_path TEXT)",
        "CREATE TABLE layer_style(layer_id TEXT,table_name TEXT,field TEXT,value TEXT,point_shape TEXT,color INTEGER,fill_color INTEGER,line_width INTEGER,label_field TEXT)",
        "CREATE TABLE tracks(uuid TEXT UNIQUE NOT NULL,name TEXT UNIQUE NOT NULL,color TEXT,description TEXT);",
        "CREATE INDEX IF NOT EXISTS points_fid_index on points(fid);",
        "CREATE INDEX IF NOT EXISTS points_uuid_index on points(uuid);",
        "CREATE INDEX IF NOT EXISTS field_layerid_index on attribute_fields(layer_id);",
        "CREATE INDEX IF NOT EXISTS attrvalue_fid_index on attribute_values(item_id);",
        "CREATE INDEX IF NOT EXISTS feature_id_index on features(uuid);",
        "CREATE INDEX IF NOT EXISTS feature_layerid_index on features(layer_id);",
    )

    private const val CHECKLIST_SEPARATOR = ", "

    fun write(db: ProjectDb, options: ExportOptions, name: String, dest: File) {
        val range = (options.from ?: Long.MIN_VALUE)..(options.to ?: Long.MAX_VALUE)
        val media = Media(File(db.file.parentFile, MEDIA_DIR))
        val temp = File.createTempFile("swmz", ".swm2")
        try {
            // No android_metadata table: the file holds SwMapsLib's tables only.
            val flags = SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
            SQLiteDatabase.openDatabase(temp.path, null, flags).use { out ->
                out.version = VERSION
                out.beginTransaction()
                try {
                    SCHEMA.forEach(out::execSQL)
                    content(db, options, range, media, out)
                    out.setTransactionSuccessful()
                } finally {
                    out.endTransaction()
                }
            }
            ZipOutputStream(dest.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry("Projects/$name.swm2"))
                temp.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                if (options.includeMedia) {
                    for ((zipName, file) in media.files) {
                        zip.putNextEntry(ZipEntry("Photos/$zipName"))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        } finally {
            for (suffix in listOf("", "-journal", "-wal", "-shm")) File(temp.path + suffix).delete()
        }
    }

    private fun content(db: ProjectDb, options: ExportOptions, range: LongRange, media: Media, out: SQLiteDatabase) {
        val project = db.project
        if (project.templateName.isNotEmpty()) out.row("project_info", "attr" to "template_name", "value" to project.templateName)
        if (project.templateAuthor.isNotEmpty()) out.row("project_info", "attr" to "template_author", "value" to project.templateAuthor)
        val attrNames = mutableSetOf<String>()
        for (a in db.projectAttributes()) {
            out.row(
                "project_attributes", "attr" to uniqueIn(a.name.ifBlank { "attribute" }, attrNames), "value" to a.value, "data_type" to a.type.name,
                "field_choices" to a.choices.joinToString("||"), "required_field" to if (a.required) 1 else 0, "field_length" to a.maxLength,
            )
        }
        val layers = db.layers().filter { options.layerUuids == null || it.meta.uuid in options.layerUuids }
        val layerNames = mutableSetOf<String>()
        // Media files first, in the order they are used, so that values without a file never take the name of one.
        val features = layers.associate { l -> l.meta.uuid to db.features(l.meta.uuid).filter { (it.orderedVertices().firstOrNull()?.time ?: it.meta.createdAt) in range } }
        val fields = layers.associate { l -> l.meta.uuid to db.fields(l.meta.uuid) }
        val photos = if (options.includePhotos) db.photos().filter { it.location.time in range } else emptyList()
        for (l in layers) {
            val mediaFields = fields.getValue(l.meta.uuid).filter { it.type.isMedia }.map { it.meta.uuid }.toSet()
            for (f in features.getValue(l.meta.uuid)) for (a in f.attributes) if (a.fieldUuid in mediaFields) media.reserve(a.value)
        }
        photos.forEach { media.reserve(it.fileName) }

        for (l in layers) {
            out.row(
                "feature_layers", "uuid" to l.meta.uuid, "name" to uniqueIn(l.name.ifBlank { "Layer" }, layerNames), "group_name" to l.group,
                "geom_type" to l.geometryType.name, "point_symbol" to l.pointShape.name, "color" to l.color, "fill_color" to l.fillColor,
                "line_width" to l.lineWidth, "label_field_id" to l.labelFieldUuid, "active" to if (l.active) 1 else 0, "drawn" to if (l.visible) 1 else 0,
                "png_symbol" to l.pngSymbol, "z_index" to l.zIndex,
            )
        }
        for (l in layers) for (f in fields.getValue(l.meta.uuid)) {
            out.row("attribute_fields", "uuid" to f.meta.uuid, "layer_id" to l.meta.uuid, "field_name" to f.name, "data_type" to f.type.name, "field_choices" to f.choices.joinToString("||"))
        }
        for (l in layers) for (f in features.getValue(l.meta.uuid)) {
            out.row("features", "uuid" to f.meta.uuid, "layer_id" to l.meta.uuid, "name" to f.name, "remarks" to f.remarks)
            f.orderedVertices().forEachIndexed { seq, v -> out.point(v, f.meta.uuid, seq) }
        }
        for (l in layers) {
            val byUuid = fields.getValue(l.meta.uuid).associateBy { it.meta.uuid }
            for (f in features.getValue(l.meta.uuid)) for (a in f.attributes) {
                val field = byUuid[a.fieldUuid] ?: continue
                val value = value(field.type, a.value, media) ?: continue
                out.row("attribute_values", "item_id" to f.meta.uuid, "field_id" to field.meta.uuid, "data_type" to field.type.name, "value" to value)
            }
        }
        for (p in photos) {
            out.row("photos", "uuid" to p.meta.uuid, "remarks" to p.remarks, "photo_path" to media.name(p.fileName))
            out.point(p.location, p.meta.uuid, 0)
        }
        if (options.includeTracks) {
            val trackNames = mutableSetOf<String>()
            for (t in db.tracks()) {
                val vertices = t.vertices.filter { !it.meta.deleted }.sortedBy { it.seq }
                if ((vertices.firstOrNull()?.time ?: t.meta.createdAt) !in range) continue
                out.row("tracks", "uuid" to t.meta.uuid, "name" to uniqueIn(t.name.ifBlank { "Track" }, trackNames), "color" to t.color, "description" to t.remarks)
                vertices.forEachIndexed { seq, v -> out.point(v, t.meta.uuid, seq) }
            }
        }
    }

    /** As SW Maps keeps it: media by file name, ticked options separated by "||", numbers with a decimal point. */
    private fun value(type: AttributeType, raw: String, media: Media): String? {
        if (raw.isEmpty()) return null
        return when {
            type.isMedia -> media.name(raw)
            type == AttributeType.CHECKLIST -> raw.split(CHECKLIST_SEPARATOR).filter { it.isNotEmpty() }.joinToString("||")
            type == AttributeType.NUMERIC -> raw.trim().replace(',', '.').toDoubleOrNull()?.let { plain(it) } ?: raw
            else -> raw
        }
    }

    private fun SQLiteDatabase.point(v: Vertex, owner: String, seq: Int) = row(
        "points", "uuid" to v.meta.uuid, "fid" to owner, "seq" to seq, "lat" to v.lat, "lon" to v.lon,
        "elv" to (v.ellipsoidHeight ?: 0.0), "ortho_ht" to (v.orthoHeight ?: 0.0), "time" to v.time, "start_time" to (v.startTime ?: 0L),
        "instrument_ht" to v.antennaHeight, "fix_quality" to nmea(v.fixQuality), "speed" to (v.speed ?: 0.0), "snap_id" to null,
        "bearing" to (v.bearing ?: 0.0), "accuracy_h" to (v.accuracyH ?: 0.0), "accuracy_v" to (v.accuracyV ?: 0.0), "pos_data" to null,
        "additional_data" to null,
    )

    /** The NMEA GGA quality indicator, which SwMapsLib's fix_quality holds. */
    private fun nmea(q: FixQuality) = when (q) {
        FixQuality.NONE -> 0
        FixQuality.SINGLE -> 1
        FixQuality.DGPS -> 2
        FixQuality.PPS -> 3
        FixQuality.RTK_FIX -> 4
        FixQuality.RTK_FLOAT -> 5
        FixQuality.ESTIMATED -> 6
        FixQuality.MANUAL -> 7
        FixQuality.SIMULATION -> 8
    }

    private fun SQLiteDatabase.row(table: String, vararg values: Pair<String, Any?>) {
        val cv = ContentValues()
        for ((k, v) in values) when (v) {
            null -> cv.putNull(k)
            is String -> cv.put(k, v)
            is Int -> cv.put(k, v)
            is Long -> cv.put(k, v)
            is Double -> cv.put(k, v)
            is Float -> cv.put(k, v)
            is ByteArray -> cv.put(k, v)
            else -> error("$k: ${v::class}")
        }
        insertOrThrow(table, null, cv)
    }

    /** Media values → file names in Photos/, unique; files that exist come with the archive. */
    private class Media(private val root: File) {
        private val names = HashMap<String, String>()
        private val used = HashSet<String>()
        val files = LinkedHashMap<String, File>()

        /** Gives a value its name; one with a file is reserved before any without. */
        fun reserve(value: String) {
            if (value.isEmpty() || value in names) return
            val ref = resolveMedia(root, value, isPhoto = false) ?: return
            names[value] = unique(ref.path.substringAfterLast('/')).also { files[it] = ref.file }
        }

        fun name(value: String): String = names.getOrPut(value) { unique(value.replace('\\', '/').substringAfterLast('/').ifBlank { "media" }) }

        private fun unique(fileName: String): String {
            val dot = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
            var candidate = fileName
            var n = 2
            while (!used.add(candidate.lowercase())) candidate = "${fileName.substring(0, dot)}_${n++}${fileName.substring(dot)}"
            return candidate
        }
    }
}
