package app.map123.core.io.imports

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** A private temporary folder, deleted on close. File names inside are always chosen by us. */
internal class TempDir : Closeable {
    val dir: File = Files.createTempDirectory(PREFIX).toFile()
    private var n = 0

    /** A new file with a number for a name. */
    fun file(extension: String) = File(dir, "${n++}.$extension")

    override fun close() {
        dir.deleteRecursively()
    }

    companion object {
        const val PREFIX = "m123import"
    }
}

/**
 * An untrusted zip: entry count and total unpacked size are limited, entry names are only compared, never used as
 * paths, and encrypted archives are recognised.
 */
internal class ZipArchive(file: File, private val limits: Limits) : Closeable {
    /** [path] uses '/' separators; [key] is for [extract]. */
    class Entry(val path: String, val key: String, val size: Long) {
        val fileName: String get() = path.substringAfterLast('/')
        val extension: String get() = fileName.substringAfterLast('.', "").lowercase()
    }

    private val zip: ZipFile
    private var unpacked = 0L
    val entries: List<Entry>

    init {
        Directory.check(file, limits)
        zip = try {
            ZipFile(file)
        } catch (e: ZipException) {
            corrupt("zip: ${e.message.orEmpty().take(100)}", e)
        }
        entries = zip.entries().asSequence().filter { !it.isDirectory }
            .map { Entry(it.name.replace('\\', '/'), it.name, it.size) }
            // Resource forks macOS adds, and hidden files.
            .filter { !it.path.startsWith("__MACOSX/") && !it.fileName.startsWith(".") && it.fileName.isNotEmpty() }
            .toList()
    }

    /** Unpacks one entry to [dest], within the total size limit. */
    fun extract(entry: Entry, dest: File) {
        val e = zip.getEntry(entry.key) ?: corrupt("zip entry")
        val crc = CRC32()
        zip.getInputStream(e).use { input ->
            dest.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    unpacked += n
                    if (unpacked > limits.maxBytes) tooLarge("unpacked bytes")
                    crc.update(buf, 0, n)
                    out.write(buf, 0, n)
                }
            }
        }
        if (e.crc >= 0 && e.crc != crc.value) corrupt("zip checksum")
    }

    override fun close() = zip.close()

    /** Looks at the central directory before ZipFile loads it, so a huge or encrypted one is refused early. */
    private object Directory {
        private const val END = 0x06054b50
        private const val HEADER = 0x02014b50
        private const val MAX_COMMENT = 65535

        fun check(file: File, limits: Limits) {
            RandomAccessFile(file, "r").use { f ->
                val tail = ByteArray(minOf(f.length(), 22L + MAX_COMMENT).toInt())
                f.seek(f.length() - tail.size)
                f.readFully(tail)
                val b = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
                val end = (tail.size - 22 downTo 0).firstOrNull { b.getInt(it) == END } ?: corrupt("zip without directory")
                val count = b.getShort(end + 10).toInt() and 0xFFFF
                val size = b.getInt(end + 12).toLong() and 0xFFFFFFFFL
                val start = f.length() - tail.size + end - size
                // 0xFFFF and 0xFFFFFFFF announce zip64, which files within our limits never need.
                if (count > limits.maxZipEntries || size > 46L * 64 * 1024 || count == 0xFFFF) tooLarge("zip entries")
                if (start < 0) corrupt("zip directory")
                val directory = ByteArray(size.toInt())
                f.seek(start)
                f.readFully(directory)
                val d = ByteBuffer.wrap(directory).order(ByteOrder.LITTLE_ENDIAN)
                var pos = 0
                var seen = 0
                while (pos + 46 <= directory.size && d.getInt(pos) == HEADER) {
                    if (++seen > limits.maxZipEntries) tooLarge("zip entries")
                    if (d.getShort(pos + 8).toInt() and 1 != 0) throw ImportException(ImportError.ENCRYPTED, "zip")
                    pos += 46 + (d.getShort(pos + 28).toInt() and 0xFFFF) + (d.getShort(pos + 30).toInt() and 0xFFFF) + (d.getShort(pos + 32).toInt() and 0xFFFF)
                }
            }
        }
    }
}
