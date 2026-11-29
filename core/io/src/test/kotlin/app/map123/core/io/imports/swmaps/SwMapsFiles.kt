package app.map123.core.io.imports.swmaps

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds SW Maps databases for tests with the table definitions published in SwMapsLib (BSD-3, see core/io/NOTICE-SwMapsLib.txt).
 * None of these files was written by the SW Maps app.
 */
internal object SwMapsFiles {
    /** SwMapsV2Writer, user_version 115. */
    val V2 = listOf(
        "CREATE TABLE project_info(attr TEXT UNIQUE, value TEXT)",
        "CREATE TABLE project_attributes(attr TEXT UNIQUE NOT NULL,value TEXT,data_type TEXT,field_choices TEXT,required_field INTEGER,field_length INTEGER)",
        "CREATE TABLE external_layers(uuid TEXT UNIQUE NOT NULL,name TEXT,source_type TEXT,full_path TEXT,z_index NUMBER,active NUMBER,wms_layer_name TEXT,gpkg_layers TEXT,cache NUMBER)",
        "CREATE TABLE feature_layers(uuid TEXT UNIQUE NOT NULL,name TEXT UNIQUE NOT NULL,group_name TEXT,geom_type TEXT,point_symbol TEXT,color INTEGER,fill_color INTEGER,line_width INTEGER,label_field_id TEXT,active INTEGER,drawn INTEGER,png_symbol BLOB,z_index INTEGER)",
        "CREATE TABLE attribute_fields(uuid TEXT UNIQUE NOT NULL,layer_id TEXT,field_name TEXT,data_type TEXT,field_choices TEXT)",
        "CREATE TABLE attribute_values(item_id TEXT,field_id TEXT,data_type TEXT,value TEXT)",
        "CREATE TABLE features(uuid TEXT UNIQUE NOT NULL,layer_id TEXT,name TEXT,remarks TEXT)",
        "CREATE TABLE points(uuid TEXT UNIQUE NOT NULL,fid TEXT,seq NUMBER,lat NUMBER,lon NUMBER,elv  NUMBER,ortho_ht  NUMBER,time NUMBER,start_time NUMBER,instrument_ht NUMBER,fix_quality NUMBER,speed NUMBER,snap_id TEXT,bearing NUMBER,accuracy_h NUMBER,accuracy_v NUMBER,pos_data TEXT,additional_data TEXT)",
        "CREATE TABLE photos(uuid TEXT UNIQUE NOT NULL,remarks TEXT,photo_path TEXT)",
        "CREATE TABLE layer_style(layer_id TEXT,table_name TEXT,field TEXT,value TEXT,point_shape TEXT,color INTEGER,fill_color INTEGER,line_width INTEGER,label_field TEXT)",
        "CREATE TABLE tracks(uuid TEXT UNIQUE NOT NULL,name TEXT UNIQUE NOT NULL,color TEXT,description TEXT)",
        "CREATE INDEX points_fid_index on points(fid)",
        "CREATE INDEX attrvalue_fid_index on attribute_values(item_id)",
    )

    /** The columns of the user_version 102 sample in SwMapsLibTests: fewer than version 115, no UNIQUE constraints. */
    val V2_102 = listOf(
        "CREATE TABLE project_info(attr TEXT,value TEXT)",
        "CREATE TABLE project_attributes(attr TEXT,value TEXT)",
        "CREATE TABLE feature_layers(uuid TEXT,name TEXT,geom_type TEXT,point_symbol TEXT,color INTEGER,fill_color INTEGER,line_width INTEGER,label_field_id TEXT,active INTEGER,drawn INTEGER)",
        "CREATE TABLE attribute_fields(uuid TEXT,layer_id TEXT,field_name TEXT,data_type TEXT,field_choices TEXT)",
        "CREATE TABLE attribute_values(item_id TEXT,field_id TEXT,data_type TEXT,value TEXT)",
        "CREATE TABLE features(uuid TEXT,layer_id TEXT,name TEXT,remarks TEXT)",
        "CREATE TABLE points(uuid TEXT,fid TEXT,seq NUMBER,lat NUMBER,lon NUMBER,elv  NUMBER,time NUMBER,start_time NUMBER,instrument_ht NUMBER,fix_quality NUMBER,snap_id TEXT)",
        "CREATE TABLE photos(uuid TEXT,remarks TEXT,photo_path TEXT)",
        "CREATE TABLE tracks(uuid TEXT,name TEXT,color TEXT,description TEXT)",
    )

    /** SwMapsV1Writer, user_version 20. */
    val V1 = listOf(
        "CREATE TABLE tracks (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, color INTEGER, description TEXT)",
        "CREATE TABLE track_points (line_id INTEGER, seq INTEGER, lat NUMBER, lon NUMBER, elv NUMBER, time NUMBER)",
        "CREATE TABLE shp_style (layername TEXT,field TEXT,value TEXT,point_shape TEXT,point_color INTEGER,line_color INTEGER,polygon_color INTEGER,line_width INTEGER,label_field TEXT)",
        "CREATE TABLE project_info (id INTEGER PRIMARY KEY AUTOINCREMENT, attr TEXT, value TEXT)",
        "CREATE TABLE project_attributes (id INTEGER PRIMARY KEY AUTOINCREMENT, attr TEXT, value TEXT)",
        "CREATE TABLE polylines (id INTEGER PRIMARY KEY AUTOINCREMENT,uuid TEXT,name TEXT,layer TEXT,description TEXT,closed INTEGER)",
        "CREATE TABLE polyline_points (line_id INTEGER,seq INTEGER,lat NUMBER,lon NUMBER,elv NUMBER,time NUMBER,start_time NUMBER)",
        "CREATE TABLE points (id INTEGER PRIMARY KEY AUTOINCREMENT,uuid TEXT,lat NUMBER,lon NUMBER,elv NUMBER,layer TEXT,description TEXT,time NUMBER,start_time NUMBER)",
        "CREATE TABLE photos (id INTEGER PRIMARY KEY AUTOINCREMENT,lat NUMBER,lon NUMBER,elv NUMBER,description TEXT,filename TEXT)",
        "CREATE TABLE layers (name TEXT,srcType TEXT,filename TEXT,z_index NUMBER,active NUMBER,path TEXT,cache NUMBER,sw_origin NUMBER)",
        "CREATE TABLE data_layers (name TEXT,data_type TEXT,point_shape TEXT,point_color INTEGER,line_color INTEGER,polygon_color INTEGER,line_width INTEGER,active INTEGER,drawn INTEGER,label_field TEXT)",
        "CREATE TABLE attribute_fields (item_layer TEXT, field TEXT, data_type TEXT, field_choices TEXT)",
        "CREATE TABLE attribute_data (item_id INTEGER, field TEXT, data_type TEXT, value TEXT, item_layer TEXT)",
        "CREATE TABLE android_metadata (locale TEXT)",
    )

    fun db(file: File, version: Int, schema: List<String>, fill: SQLiteDatabase.() -> Unit = {}): File {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
            db.beginTransaction()
            schema.forEach { db.execSQL(it) }
            db.fill()
            db.setTransactionSuccessful()
            db.endTransaction()
            db.version = version
        }
        return file
    }

    fun SQLiteDatabase.row(table: String, vararg values: Pair<String, Any?>) {
        val cv = ContentValues()
        for ((k, v) in values) when (v) {
            null -> cv.putNull(k)
            is String -> cv.put(k, v)
            is Int -> cv.put(k, v)
            is Long -> cv.put(k, v)
            is Double -> cv.put(k, v)
            else -> error(v)
        }
        insertOrThrow(table, null, cv)
    }

    private var pointId = 0

    fun SQLiteDatabase.point(fid: String?, seq: Int?, lat: Any?, lon: Any?, elv: Any? = 0, vararg more: Pair<String, Any?>) =
        row("points", "uuid" to "pt${pointId++}", "fid" to fid, "seq" to seq, "lat" to lat, "lon" to lon, "elv" to elv, *more)

    fun SQLiteDatabase.layer2(uuid: String, name: String, geom: String?, color: Int = -8323328) =
        row("feature_layers", "uuid" to uuid, "name" to name, "geom_type" to geom, "color" to color)

    fun SQLiteDatabase.field2(uuid: String, layer: String, name: String?, type: String?, choices: String? = "") =
        row("attribute_fields", "uuid" to uuid, "layer_id" to layer, "field_name" to name, "data_type" to type, "field_choices" to choices)

    fun SQLiteDatabase.feature2(uuid: String, layer: String, name: String? = "", remarks: String? = "") =
        row("features", "uuid" to uuid, "layer_id" to layer, "name" to name, "remarks" to remarks)

    fun SQLiteDatabase.value2(feature: String, field: String, value: String?, type: String = "TEXT") =
        row("attribute_values", "item_id" to feature, "field_id" to field, "data_type" to type, "value" to value)

    fun zip(file: File, vararg entries: Pair<String, ByteArray>): File {
        ZipOutputStream(file.outputStream()).use { z ->
            for ((name, bytes) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return file
    }
}
