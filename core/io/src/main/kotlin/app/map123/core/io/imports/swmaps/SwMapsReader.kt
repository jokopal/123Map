package app.map123.core.io.imports.swmaps

import android.database.sqlite.SQLiteBlobTooBigException
import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportException
import app.map123.core.io.imports.ImportFormat
import app.map123.core.io.imports.ImportResult
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Safety limits; smaller ones are used by tests. */
internal data class SwLimits(
    /** A database. */
    val bytes: Long = 200_000_000,
    /** A whole `.swmz`: mostly photos, which stay packed. */
    val archiveBytes: Long = 2_000_000_000,
    val features: Int = 200_000,
    val vertices: Int = 5_000_000,
    val values: Int = 5_000_000,
    /** Layers, fields, project attributes and the like, each. */
    val definitions: Int = 20_000,
    val zipEntries: Int = 100_000,
)

/**
 * SW Maps projects (`.swmz`, a zip with a SQLite database and media; `.swmaps`, the bare version 1 database) and templates (`.swmt`).
 * The format is known only from SwMapsLib, see core/io/NOTICE-SwMapsLib.txt.
 */
object SwMapsReader {
    /** Newest database version SwMapsLib writes. */
    private const val NEWEST_V2 = 115

    /** SwMapsLib: versions below 100 have the first layout. */
    private const val FIRST_V2 = 100

    private val FUTURE_DB = Regex("(^|/)Projects/[^/]+\\.swm\\d+$", RegexOption.IGNORE_CASE)
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray()

    /** Decides by content; false for anything unreadable. */
    fun canRead(file: File): Boolean = canRead(file, SwLimits())

    internal fun canRead(file: File, limits: SwLimits): Boolean = runCatching {
        when (sniff(file)) {
            Kind.ZIP -> ZipFile(file).use { zip ->
                zip.size() <= limits.zipEntries && zip.entries().asSequence().any { isDatabase(it) || FUTURE_DB.containsMatchIn(it.path()) }
            }
            Kind.SQLITE -> file.length() <= limits.bytes && withCopy({ FileInputStream(file) }, limits) { layoutOf(it) != null }
            Kind.OTHER -> false
        }
    }.getOrDefault(false)

    fun read(file: File, displayName: String): ImportResult = read(file, displayName, SwLimits())

    internal fun read(file: File, displayName: String, limits: SwLimits): ImportResult = try {
        val kind = sniff(file)
        if (file.length() > (if (kind == Kind.ZIP) limits.archiveBytes else limits.bytes)) throw ImportException(ImportError.TOO_LARGE, "${file.length()}")
        when (kind) {
            Kind.ZIP -> readZip(file, limits)
            Kind.SQLITE -> withCopy({ FileInputStream(file) }, limits) { readDb(it, SwAssembler(limits), limits, hasSwExtension(displayName)) }
            Kind.OTHER -> throw ImportException(ImportError.UNKNOWN_FORMAT)
        }
    } catch (e: ImportException) {
        throw e
    } catch (e: SQLiteBlobTooBigException) {
        throw ImportException(ImportError.TOO_LARGE, "row", cause = e)
    } catch (e: OutOfMemoryError) {
        throw ImportException(ImportError.TOO_LARGE, "memory", cause = e)
    } catch (e: Exception) { // SQLite, zip and I/O errors, and whatever a crafted file provokes
        throw ImportException(ImportError.CORRUPT, e.message.orEmpty(), cause = e)
    }

    private enum class Kind { ZIP, SQLITE, OTHER }

    private fun head(file: File, size: Int): ByteArray = FileInputStream(file).use { input ->
        val buffer = ByteArray(size)
        var n = 0
        while (n < size) {
            val r = input.read(buffer, n, size - n)
            if (r < 0) break
            n += r
        }
        buffer.copyOf(n)
    }

    private fun sniff(file: File): Kind {
        val h = head(file, 72)
        return when {
            h.size >= 4 && h[0] == 'P'.code.toByte() && h[1] == 'K'.code.toByte() && h[2] in 3..8 && h[3] in 4..8 -> Kind.ZIP
            // A GeoPackage says so in its header; no need to copy it to find out.
            h.size >= 72 && h.copyOf(16).contentEquals(SQLITE_MAGIC) && String(h, 68, 2, Charsets.US_ASCII) != "GP" -> Kind.SQLITE
            else -> Kind.OTHER
        }
    }

    private fun hasSwExtension(name: String) = name.substringAfterLast('.', "").lowercase() in ImportFormat.SWMAPS.extensions

    private fun ZipEntry.path() = name.replace('\\', '/')

    private fun isDatabase(e: ZipEntry): Boolean {
        val n = e.path().lowercase()
        return !e.isDirectory && (n.endsWith(".swm2") || n.endsWith(".swmaps"))
    }

    private fun readZip(file: File, limits: SwLimits): ImportResult {
        val h = head(file, 8)
        if (h.size == 8 && h[2] == 3.toByte() && h[6].toInt() and 1 != 0) throw ImportException(ImportError.ENCRYPTED)
        return ZipFile(file).use { zip ->
            if (zip.size() > limits.zipEntries) throw ImportException(ImportError.TOO_LARGE, "zip: ${zip.size()}")
            val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
            // Version 2 wins over version 1, the folder SW Maps uses over any other.
            val databases = entries.filter(::isDatabase).sortedBy { e ->
                val n = "/" + e.path().lowercase()
                (if (n.endsWith(".swm2")) 0 else 2) + (if ("/projects/" in n || "/mapprojects/" in n) 0 else 1)
            }
            val db = databases.firstOrNull()
                ?: throw ImportException(if (entries.any { FUTURE_DB.containsMatchIn(it.path()) }) ImportError.VERSION_UNSUPPORTED else ImportError.UNKNOWN_FORMAT)
            // Only direct entries of Photos/, as SwMapsLib's SwmzWriter writes them, count as media.
            val media = entries.map { it.path() }.filter { it.startsWith("Photos/", ignoreCase = true) && '/' !in it.substring(7) }.mapTo(HashSet()) { it.substring(7) }
            val out = SwAssembler(limits, media)
            out.lost(databases.drop(1).map { it.path() }, "other projects in the archive")
            val sideFiles = setOf("${db.path()}-wal", "${db.path()}-journal")
            out.lost(entries.filter { it.path() in sideFiles && it.size != 0L }.map { it.path() }, "unsaved changes")
            out.lost(
                entries.map { it.path() }.filter { it !in sideFiles && !it.startsWith("Photos/", ignoreCase = true) } - databases.map { it.path() }.toSet(),
                "files in the archive",
            )
            withCopy({ zip.getInputStream(db) }, limits) { readDb(it, out, limits, swMaps = true) }
        }
    }

    private enum class Layout { V1, V2 }

    private fun layoutOf(db: SwDb): Layout? = when {
        !db.has("attribute_fields") -> null
        db.has("feature_layers") -> Layout.V2
        db.has("data_layers") -> Layout.V1
        else -> null
    }

    private fun readDb(db: SwDb, out: SwAssembler, limits: SwLimits, swMaps: Boolean): ImportResult {
        val layout = layoutOf(db)
        when {
            layout == null && db.version > NEWEST_V2 && swMaps -> throw ImportException(ImportError.VERSION_UNSUPPORTED, "${db.version}")
            layout == Layout.V1 && db.version >= FIRST_V2 -> throw ImportException(ImportError.VERSION_UNSUPPORTED, "${db.version}")
            layout == Layout.V2 -> {
                // The reference library sets no upper limit either; tables or columns it does not know are not read.
                if (db.version > NEWEST_V2) out.lost("newer file version ${db.version}")
                SwV2(db, out, limits).read()
            }
            layout == Layout.V1 -> SwV1(db, out, limits).read()
            else -> throw ImportException(ImportError.UNKNOWN_FORMAT)
        }
        return out.result()
    }

    /** Runs [block] on a private copy that is deleted afterwards. Nothing in the file influences where the copy goes. */
    private fun <T> withCopy(open: () -> InputStream, limits: SwLimits, block: (SwDb) -> T): T {
        val copy = File.createTempFile("swmaps", ".db")
        try {
            var total = 0L
            open().use { input ->
                copy.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > limits.bytes) throw ImportException(ImportError.TOO_LARGE, "database")
                        output.write(buffer, 0, n)
                    }
                }
            }
            if (!head(copy, 16).contentEquals(SQLITE_MAGIC)) throw ImportException(ImportError.CORRUPT, "SQLite")
            return SwDb.open(copy).use(block)
        } finally {
            for (suffix in listOf("", "-journal", "-wal", "-shm")) File(copy.path + suffix).delete()
        }
    }
}
