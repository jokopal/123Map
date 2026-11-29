package app.map123.core.io.imports

import java.io.File
import java.io.InputStream
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Text encoding of JSON and CSV files, which do not declare one. */
internal object TextFiles {
    val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    class Encoding(val charset: Charset, val bomLength: Int, val guessed: Boolean)

    /** BOM, else UTF-8 if the whole file is valid UTF-8, else Windows-1252 (a guess). */
    fun detect(file: File): Encoding {
        file.inputStream().buffered().use { input ->
            val head = ByteArray(3)
            val n = input.readUpTo(head)
            if (n >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) return Encoding(Charsets.UTF_8, 3, false)
            if (n >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) return Encoding(Charsets.UTF_16LE, 2, false)
            if (n >= 2 && head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()) return Encoding(Charsets.UTF_16BE, 2, false)
        }
        return if (file.inputStream().use { isUtf8(it) }) Encoding(Charsets.UTF_8, 0, false) else Encoding(WINDOWS_1252, 0, true)
    }

    fun open(file: File, ctx: ImportContext): Reader {
        val encoding = detect(file)
        if (encoding.guessed) ctx.warnings.add(ImportWarningKind.ENCODING_GUESSED, 1, encoding.charset.name())
        val input = file.inputStream()
        repeat(encoding.bomLength) { input.read() }
        return LimitedStream(input, ctx.limits.maxBytes).bufferedReader(encoding.charset)
    }

    /** The start of a file as text, for format detection. */
    fun head(file: File, bytes: Int = 64 * 1024): String {
        val buf = ByteArray(bytes)
        val n = file.inputStream().use { it.readUpTo(buf) }
        val (charset, skip) = when {
            n >= 2 && buf[0] == 0xFF.toByte() && buf[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
            n >= 2 && buf[0] == 0xFE.toByte() && buf[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
            n >= 3 && buf[0] == 0xEF.toByte() && buf[1] == 0xBB.toByte() && buf[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
            else -> Charsets.UTF_8 to 0
        }
        return String(buf, skip, n - skip, charset)
    }

    fun isUtf8(bytes: ByteArray): Boolean = isUtf8(bytes.inputStream())

    private fun isUtf8(input: InputStream): Boolean {
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val bytes = ByteBuffer.allocate(64 * 1024)
        val chars = CharBuffer.allocate(64 * 1024)
        while (true) {
            val n = input.read(bytes.array(), bytes.position(), bytes.remaining())
            if (n > 0) bytes.position(bytes.position() + n)
            bytes.flip()
            chars.clear()
            if (decoder.decode(bytes, chars, n < 0).isError) return false
            if (n < 0) return true
            bytes.compact()
        }
    }
}

internal fun InputStream.readUpTo(buf: ByteArray): Int {
    var n = 0
    while (n < buf.size) {
        val r = read(buf, n, buf.size - n)
        if (r < 0) break
        n += r
    }
    return n
}
