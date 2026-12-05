package app.map123.core.storage

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import app.map123.core.model.SyncMeta
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

const val PROJECT_FILE = "project.gpkg"
const val MEDIA_DIR = "media"

/** [featureCount] and [trackCount] count live ones (P-01). */
data class ProjectSummary(
    val uuid: String,
    val name: String,
    val updatedAt: Long,
    val dir: File,
    val featureCount: Int = 0,
    val trackCount: Int = 0,
)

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
        .filter { !it.name.startsWith(".") && File(it, PROJECT_FILE).isFile }
        .mapNotNull { dir ->
            runCatching {
                SQLiteDatabase.openDatabase(File(dir, PROJECT_FILE).path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    summary(db, dir)
                }
            }.getOrNull()
        }
        .sortedByDescending { it.updatedAt }

    private fun summary(db: SQLiteDatabase, dir: File): ProjectSummary? {
        fun count(table: String) = db.rawQuery("SELECT COUNT(*) FROM ${quote(table)} WHERE deleted = 0", null).use { c -> c.moveToFirst(); c.getInt(0) }
        val tables = db.rawQuery("SELECT table_name FROM m123_layers WHERE deleted = 0", null).use { c ->
            generateSequence { if (c.moveToNext()) c.getString(0) else null }.toList()
        }
        return db.rawQuery("SELECT uuid, name, updated_at FROM m123_project LIMIT 1", null).use { c ->
            if (c.moveToFirst()) ProjectSummary(c.getString(0), c.getString(1), c.getLong(2), dir, tables.sumOf { count(it) }, count(TRACKS_TABLE)) else null
        }
    }

    /**
     * Copies a project with its media under a new uuid and name (P-01). Layers, features and everything else inside
     * keep their uuids. The original may be open and is not changed.
     */
    fun duplicate(uuid: String, newName: String): ProjectSummary {
        require(newName.isNotBlank()) { "project name must not be blank" }
        requireId(uuid)
        return open(uuid).use { duplicate(it, newName) }
    }

    /** [duplicate] of an open project: writers on the same handle wait for the copy instead of failing on a lock. */
    fun duplicate(source: ProjectDb, newName: String): ProjectSummary {
        require(newName.isNotBlank()) { "project name must not be blank" }
        return withSnapshot(source) { duplicate(it, File(source.file.parentFile, MEDIA_DIR), newName) }
    }

    /**
     * Self-contained copy of the GeoPackage of [project] (WAL folded in, journal_mode=DELETE), without media. Writers on
     * [project] wait while the file is copied. With [duplicate] and [backup] from a snapshot, the slow media copy can
     * run while the project keeps being written.
     */
    fun snapshot(project: ProjectDb, dest: File) = project.snapshotTo(dest)

    /** The media folder of a stored project. */
    fun mediaDir(uuid: String): File {
        requireId(uuid)
        return File(File(root, uuid), MEDIA_DIR)
    }

    /** [duplicate] from a [snapshot] and the media folder of the original. */
    fun duplicate(snapshot: File, media: File, newName: String): ProjectSummary {
        require(newName.isNotBlank()) { "project name must not be blank" }
        return staged { staging ->
            snapshot.copyTo(File(staging, PROJECT_FILE))
            if (media.isDirectory) media.copyRecursively(File(staging, MEDIA_DIR))
            rename(staging, newUuid(), newName.trim(), clock())
        }
    }

    private fun <T> withSnapshot(project: ProjectDb, use: (File) -> T): T {
        root.mkdirs()
        val tmp = File.createTempFile("snapshot", ".gpkg", root)
        try {
            project.snapshotTo(tmp)
            return use(tmp)
        } finally {
            for (suffix in listOf("", "-journal", "-wal", "-shm")) File(tmp.path + suffix).delete()
        }
    }

    /**
     * Restores a zip written by [backup] (P-07). When its project is still there the copy becomes a new project named
     * "… (2)". The zip is not trusted: see [ProjectRestore]. Throws [RestoreException], [ProjectTooNewException] or
     * another [IOException]; nothing is left behind then.
     */
    fun restore(zip: File): ProjectSummary = restore(zip, RestoreLimits())

    internal fun restore(zip: File, limits: RestoreLimits): ProjectSummary = staged { staging ->
        val (uuid, name) = ProjectRestore(limits, staging, ::migrate).run(zip)
        synchronized(restoreLock) {
            if (!File(root, uuid).exists()) {
                moveIn(staging, uuid)
            } else {
                val taken = list().map { it.name.lowercase() }.toSet()
                val base = name.replace(Regex(" \\(\\d{1,9}\\)$"), "").ifBlank { name }
                val free = generateSequence(2) { it + 1 }.map { "$base ($it)" }.first { it.lowercase() !in taken }
                rename(staging, newUuid(), free, null)
            }
        }
    }

    private fun newUuid() = UUID.randomUUID().toString()

    /** Gives the staged project its identity and moves it in. */
    private fun rename(staging: File, uuid: String, name: String, createdAt: Long?): ProjectSummary {
        SQLiteDatabase.openDatabase(File(staging, PROJECT_FILE).path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.update("m123_project", ContentValues().apply {
                put("uuid", uuid); put("name", name); put("device_id", deviceId)
                if (createdAt != null) { put("created_at", createdAt); put("updated_at", createdAt) }
            }, null, null)
        }
        return moveIn(staging, uuid)
    }

    private fun moveIn(staging: File, uuid: String): ProjectSummary {
        File(staging, MEDIA_DIR).mkdirs()
        for (suffix in listOf("-journal", "-wal", "-shm")) File(staging, PROJECT_FILE + suffix).delete()
        val dir = File(root, uuid)
        if (dir.exists() || !staging.renameTo(dir)) throw IOException("cannot move project into place")
        return SQLiteDatabase.openDatabase(File(dir, PROJECT_FILE).path, null, SQLiteDatabase.OPEN_READONLY).use { summary(it, dir) }
            ?: throw IOException("project row missing")
    }

    /** Runs [block] with a folder of its own inside [root] that [list] ignores and that is gone afterwards. */
    private fun <T> staged(block: (File) -> T): T {
        root.mkdirs()
        // What a killed process left behind.
        root.listFiles().orEmpty().filter { it.name.startsWith(STAGING) && System.currentTimeMillis() - it.lastModified() > STALE_MS }
            .forEach { it.deleteRecursively() }
        val staging = File(root, STAGING + newUuid())
        if (!staging.mkdir()) throw IOException("cannot create $staging")
        try {
            return block(staging)
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun requireId(uuid: String) =
        require(uuid.isNotBlank() && !uuid.startsWith(".") && !uuid.contains('/') && !uuid.contains('\\')) { "bad project id" }

    /** Deletes the project folder. The caller must have closed its [ProjectDb]. */
    fun delete(uuid: String): Boolean {
        requireId(uuid)
        return File(root, uuid).deleteRecursively()
    }

    /**
     * Writes a zip with a self-contained copy of the GeoPackage (WAL folded in, journal_mode=DELETE) plus media/.
     * The open [project] keeps working during and after the backup.
     */
    fun backup(project: ProjectDb, dest: File) = withSnapshot(project) { backup(it, File(project.file.parentFile, MEDIA_DIR), dest) }

    /** [backup] from a [snapshot] and the media folder of the project. */
    fun backup(snapshot: File, media: File, dest: File) {
        ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(PROJECT_FILE))
            snapshot.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            media.walkTopDown().filter { it.isFile }.forEach { f ->
                zip.putNextEntry(ZipEntry("$MEDIA_DIR/" + f.relativeTo(media).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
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
        if (version < 1) throw IOException("bad project schema $version")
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

    private companion object {
        const val STAGING = ".staging-"
        const val STALE_MS = 24 * 3600 * 1000L
        val restoreLock = Any()
    }
}
