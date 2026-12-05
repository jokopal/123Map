package app.map123.core.io.imports

import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Safety limits of the media one import copies. [keepFree] bytes of storage are left for everything else. */
internal data class MediaLimits(
    val files: Int = 10_000,
    val fileBytes: Long = 1L shl 30,
    val totalBytes: Long = 8L shl 30,
    val keepFree: Long = 64L shl 20,
    val zipEntries: Int = 100_000,
)

/** [paths]: media value as read → path below media/; [files]: what was written, for removal if the import fails. */
internal class CopiedMedia(val paths: Map<String, String>, val files: List<File>) {
    companion object {
        val NONE = CopiedMedia(emptyMap(), emptyList())
    }
}

/**
 * Copies the photos, audio and video a SW Maps archive (`Photos/<name>`, see SwMapsLib's SwmzWriter) holds for the
 * chosen layers into media/swmaps/ of the project. The archive is untrusted: entry names are only compared with the
 * values, never used as paths; files get a safe name of their own that overwrites nothing; sizes are counted while
 * copying, not taken from the archive.
 */
internal object MediaImport {
    const val FOLDER = "swmaps"
    private const val PHOTOS = "Photos/"
    private const val MAX_NAME_BYTES = 200

    fun copy(db: ProjectDb, layers: List<ImportedLayer>, result: ImportResult, archive: File?, limits: MediaLimits, warnings: Warnings): CopiedMedia {
        if (result.format != ImportFormat.SWMAPS) return CopiedMedia.NONE
        val wanted = LinkedHashMap<String, Int>() // value → number of uses
        for (l in layers) {
            val keys = l.fields.filter { it.type.isMedia }.map { it.name }.toSet()
            if (keys.isEmpty()) continue
            for (f in l.features) for (k in keys) f.attributes[k]?.takeIf { it in result.mediaNames }?.let { wanted.merge(it, 1, Int::plus) }
        }
        if (wanted.isEmpty()) return CopiedMedia.NONE
        val paths = HashMap<String, String>()
        val files = ArrayList<File>()
        if (archive != null) {
            try {
                copyFrom(archive, wanted.keys, File(File(db.file.parentFile, MEDIA_DIR), FOLDER), limits, paths, files)
            } catch (_: Exception) {
                // An unreadable or changed archive: what was copied stays, the rest is reported missing.
            }
        }
        warnings.add(ImportWarningKind.MEDIA_MISSING, wanted.filterKeys { it !in paths }.values.sum())
        return CopiedMedia(paths, files)
    }

    private fun copyFrom(archive: File, wanted: Set<String>, dir: File, limits: MediaLimits, paths: MutableMap<String, String>, files: MutableList<File>) {
        ZipFile(archive).use { zip ->
            if (zip.size() > limits.zipEntries) return
            val entries = HashMap<String, ZipEntry>()
            for (e in zip.entries()) {
                if (e.isDirectory) continue
                val path = e.name.replace('\\', '/')
                if (!path.startsWith(PHOTOS, ignoreCase = true)) continue
                val name = path.substring(PHOTOS.length)
                if ('/' in name || name !in wanted) continue
                entries.putIfAbsent(name, e)
            }
            var total = 0L
            var count = 0
            for (name in wanted) {
                val entry = entries[name] ?: continue
                val safe = safeName(name) ?: continue
                if (count >= limits.files) break
                dir.mkdirs()
                if (dir.usableSpace < limits.keepFree) break
                val dest = reserve(dir, safe) ?: continue
                val budget = minOf(limits.fileBytes, limits.totalBytes - total, dir.usableSpace - limits.keepFree)
                val written = try {
                    write(zip, entry, dest, budget)
                } catch (e: Exception) {
                    dest.delete()
                    throw e
                }
                if (written < 0) {
                    dest.delete()
                    continue
                }
                total += written
                count++
                files += dest
                paths[name] = "$FOLDER/${dest.name}"
            }
        }
    }

    /** Bytes written, or -1 when the entry is larger than [budget] (the part written is then deleted by the caller). */
    private fun write(zip: ZipFile, entry: ZipEntry, dest: File, budget: Long): Long {
        if (budget <= 0) return -1
        var n = 0L
        zip.getInputStream(entry).use { input ->
            dest.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val r = input.read(buffer)
                    if (r < 0) break
                    n += r
                    if (n > budget) return -1
                    out.write(buffer, 0, r)
                }
            }
        }
        return n
    }

    /** A new file of that name or, when taken, name_2, name_3 and so on; created here, so no one else gets it. */
    private fun reserve(dir: File, name: String): File? {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val stem = name.substring(0, dot)
        val ext = name.substring(dot)
        for (i in 1..1000) {
            val f = File(dir, if (i == 1) name else "${stem}_$i$ext")
            if (f.createNewFile()) return f
        }
        return File(dir, "${UUID.randomUUID()}$ext").takeIf { it.createNewFile() }
    }

    /**
     * A file name that is valid on any file system and stays inside the folder: control characters and \ / : * ? " < > |
     * become "_", at most [MAX_NAME_BYTES] bytes of UTF-8 with the extension kept. Null for nothing usable.
     */
    internal fun safeName(raw: String): String? {
        val clean = raw.map { if (it < ' ' || it.code == 127 || it in "\\/:*?\"<>|") '_' else it }.joinToString("").trim().trimEnd('.')
        if (clean.isEmpty() || clean.all { it == '.' }) return null
        val dot = clean.lastIndexOf('.').takeIf { it > 0 && clean.length - it <= 10 } ?: clean.length
        val ext = clean.substring(dot)
        var stem = clean.substring(0, dot)
        while (stem.isNotEmpty() && (stem + ext).toByteArray().size > MAX_NAME_BYTES) stem = stem.dropLast(if (stem.length > 1 && stem.last().isLowSurrogate()) 2 else 1)
        return (stem.trim().ifEmpty { "media" } + ext)
    }
}
