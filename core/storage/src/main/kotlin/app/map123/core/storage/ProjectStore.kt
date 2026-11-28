package app.map123.core.storage

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.SyncMeta
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

const val PROJECT_FILE = "project.gpkg"
const val MEDIA_DIR = "media"

data class ProjectSummary(val uuid: String, val name: String, val updatedAt: Long, val dir: File)

/** Thrown when a project file was written by a newer 123Map than this one. */
class ProjectTooNewException(version: Int) : IOException("project schema $version is newer than $SCHEMA_VERSION")

/**
 * Projects live under [root]/<uuid>/ (app-private storage): project.gpkg + media/.
 * Only Android's SQLite opens the active file; GDAL/OGR may touch copies only.
 */
class ProjectStore(private val root: File, private val deviceId: String, private val clock: () -> Long = System::currentTimeMillis) {

    fun create(name: String, description: String = ""): ProjectDb {
        require(name.isNotBlank()) { "project name must not be blank" }
        val meta = SyncMeta.new(deviceId, clock())
        val dir = File(root, meta.uuid)
        check(dir.mkdirs()) { "cannot create $dir" }
        File(dir, MEDIA_DIR).mkdirs()
        val db = openFile(File(dir, PROJECT_FILE), create = true)
        try {
            db.beginTransaction()
            try {
                createSchema(db)
                db.insertOrThrow("m123_project", null, ContentValues().apply {
                    put("uuid", meta.uuid); put("name", name.trim()); put("description", description)
                    put("schema_version", SCHEMA_VERSION)
                    put("created_at", meta.createdAt); put("updated_at", meta.updatedAt); put("device_id", deviceId); put("deleted", 0)
                })
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } catch (e: Exception) {
            db.close()
            dir.deleteRecursively()
            throw e
        }
        return ProjectDb(db, File(dir, PROJECT_FILE), deviceId, clock)
    }

    /** Opens a project, running pending migrations. */
    fun open(uuid: String): ProjectDb {
        val file = File(File(root, uuid), PROJECT_FILE)
        if (!file.exists()) throw IOException("project $uuid not found")
        val db = openFile(file, create = false)
        try {
            migrate(db)
        } catch (e: Exception) {
            db.close()
            throw e
        }
        return ProjectDb(db, file, deviceId, clock)
    }

    /** All projects, newest first. Unreadable folders are skipped rather than failing the list. */
    fun list(): List<ProjectSummary> = root.listFiles().orEmpty()
        .filter { File(it, PROJECT_FILE).isFile }
        .mapNotNull { dir ->
            runCatching {
                SQLiteDatabase.openDatabase(File(dir, PROJECT_FILE).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT uuid, name, updated_at FROM m123_project LIMIT 1", null).use { c ->
                        if (c.moveToFirst()) ProjectSummary(c.getString(0), c.getString(1), c.getLong(2), dir) else null
                    }
                }
            }.getOrNull()
        }
        .sortedByDescending { it.updatedAt }

    /** Deletes the project folder. The caller must have closed its [ProjectDb]. */
    fun delete(uuid: String): Boolean {
        require(uuid.isNotBlank() && !uuid.contains('/') && !uuid.contains('\\') && uuid != "." && uuid != "..") { "bad project id" }
        return File(root, uuid).deleteRecursively()
    }

    /**
     * Writes a zip with a self-contained copy of the GeoPackage (WAL folded in, journal_mode=DELETE) plus media/.
     * The open [project] keeps working during and after the backup.
     */
    fun backup(project: ProjectDb, dest: File) {
        val dir = project.file.parentFile!!
        val tmp = File.createTempFile("backup", ".gpkg", dest.absoluteFile.parentFile)
        try {
            project.checkpoint()
            // Writers wait while we copy; whatever reached the WAL after the checkpoint is copied alongside.
            project.withWriteLock {
                project.file.copyTo(tmp, overwrite = true)
                val wal = File(project.file.path + "-wal")
                if (wal.exists() && wal.length() > 0) wal.copyTo(File(tmp.path + "-wal"), overwrite = true)
            }
            SQLiteDatabase.openDatabase(tmp.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
            }
            ZipOutputStream(dest.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(PROJECT_FILE))
                tmp.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                val media = File(dir, MEDIA_DIR)
                media.walkTopDown().filter { it.isFile }.forEach { f ->
                    zip.putNextEntry(ZipEntry("$MEDIA_DIR/" + f.relativeTo(media).invariantSeparatorsPath))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        } finally {
            for (suffix in listOf("", "-journal", "-wal", "-shm")) File(tmp.path + suffix).delete()
        }
    }

    private fun openFile(file: File, create: Boolean): SQLiteDatabase {
        val flags = SQLiteDatabase.OPEN_READWRITE or (if (create) SQLiteDatabase.CREATE_IF_NECESSARY else 0)
        val db = SQLiteDatabase.openDatabase(file.path, null, flags)
        db.enableWriteAheadLogging()
        db.setForeignKeyConstraintsEnabled(true)
        db.execSQL("PRAGMA synchronous=FULL")
        if (create) {
            db.execSQL("PRAGMA application_id=$GPKG_APPLICATION_ID")
            db.version = GPKG_USER_VERSION
        }
        return db
    }

    private fun migrate(db: SQLiteDatabase) {
        val version = db.rawQuery("SELECT schema_version FROM m123_project LIMIT 1", null).use { c ->
            if (!c.moveToFirst()) throw IOException("not a 123Map project")
            c.getInt(0)
        }
        if (version > SCHEMA_VERSION) throw ProjectTooNewException(version)
        for (v in version until SCHEMA_VERSION) {
            db.beginTransaction()
            try {
                MIGRATIONS[v - 1](db)
                db.execSQL("UPDATE m123_project SET schema_version = ?", arrayOf(v + 1))
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
