package app.map123.core.io.imports

import app.map123.core.io.uniqueIn
import app.map123.core.model.AttributeType
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/** dBASE III/IV and FoxPro attribute tables of shapefiles. Memo, timestamp and other binary fields are not read. */
internal class DbfReader(file: File, cpg: String?, private val ctx: ImportContext) : Closeable {
    class Row(val deleted: Boolean, val values: List<Pair<String, String?>>)

    private class Field(val name: String, val type: Char, val offset: Int, val length: Int)

    private val input = DataInputStream(BufferedInputStream(file.inputStream(), 64 * 1024))
    private val fields: List<Field>
    private val record: ByteArray
    private var left: Int
    private val declared: Charset?
    private val fallback: Charset
    private val guessing: Boolean
    private var guessReported = false

    /** Schema without the fields that become name and remarks. */
    val importedFields: List<ImportedField>

    init {
        try {
            if (file.length() < 33) corrupt("dbf header")
            val head = ByteArray(32)
            input.readFully(head)
            val h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            left = h.getInt(4)
            val headerLength = h.getShort(8).toInt() and 0xFFFF
            val recordLength = h.getShort(10).toInt() and 0xFFFF
            if (left < 0 || headerLength < 33 || recordLength < 1 || headerLength + left.toLong() * recordLength > file.length()) corrupt("dbf size")
            val rest = ByteArray(headerLength - 32)
            input.readFully(rest)

            declared = cpg?.let { charset(it) }
            val byLanguage = LANGUAGE[head[29].toInt() and 0xFF]?.let { runCatching { Charset.forName(it) }.getOrNull() }
            fallback = declared ?: byLanguage ?: TextFiles.WINDOWS_1252
            guessing = declared == null && byLanguage == null

            val all = ArrayList<Field>()
            val used = mutableSetOf<String>()
            var offset = 1
            var pos = 0
            while (pos + 32 <= rest.size && rest[pos] != 0x0D.toByte()) {
                val nameBytes = rest.copyOfRange(pos, pos + 11).takeWhile { it != 0.toByte() }.toByteArray()
                val length = rest[pos + 16].toInt() and 0xFF
                val type = rest[pos + 11].toInt().toChar()
                // A Clipper text field keeps the high byte of its length in the decimals byte.
                val width = if (type == 'C') length + 256 * (rest[pos + 17].toInt() and 0xFF) else length
                all += Field(uniqueIn(decode(nameBytes).trim().ifEmpty { "field" }, used), type, offset, width)
                offset += width
                pos += 32
            }
            if (offset > recordLength) corrupt("dbf fields")
            for (f in all) if (!readable(f) && f.type != '0') ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, f.name)
            fields = all.filter { readable(it) }
            record = ByteArray(recordLength)
            var name = false
            var remarks = false
            importedFields = fields.filter { f ->
                // The first of each becomes the feature name or remarks (see rawFeature).
                when {
                    !name && NameFields.isName(f.name) -> { name = true; false }
                    !remarks && NameFields.isRemarks(f.name) -> { remarks = true; false }
                    else -> true
                }
            }.map { ImportedField(it.name, if (it.type in NUMBERS) AttributeType.NUMERIC else AttributeType.TEXT) }
        } catch (t: Throwable) {
            input.close()
            throw t
        }
    }

    private fun readable(f: Field) = when (f.type) {
        'C', 'N', 'F', 'D', 'L' -> true
        'I' -> f.length == 4
        'B' -> f.length == 8
        else -> false
    }

    /** Null after the last row. */
    fun next(): Row? {
        if (left == 0) return null
        left--
        input.readFully(record)
        if (record[0] == '*'.code.toByte()) return Row(true, emptyList())
        return Row(false, fields.map { it.name to value(it) })
    }

    private fun value(f: Field): String? {
        val bytes = record.copyOfRange(f.offset, f.offset + f.length)
        return when (f.type) {
            'I' -> ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt().toString()
            'B' -> ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getDouble().takeIf { it.isFinite() }?.let { FieldTypes.tidyNumber(it.toString()) }
            else -> {
                val text = decode(bytes).trim { it <= ' ' } // NUL padding too, unlike trim()
                when (f.type) {
                    'N', 'F' -> number(text)
                    'D' -> if (DATE.matches(text)) "${text.take(4)}-${text.substring(4, 6)}-${text.drop(6)}" else text.takeIf { it.any { c -> c in '1'..'9' } }
                    'L' -> when (text) { "T", "t", "Y", "y" -> "true"; "F", "f", "N", "n" -> "false"; else -> null }
                    else -> text
                }
            }
        }
    }

    /** Stars mark a number too wide for its field. */
    private fun number(text: String): String? {
        if (text.isEmpty() || text.contains('*')) return null
        val dot = text.replace(',', '.')
        return if (FieldTypes.isNumber(dot, strict = false)) FieldTypes.tidyNumber(dot) else text
    }

    private fun decode(bytes: ByteArray): String {
        if (bytes.all { it >= 0 }) return String(bytes, Charsets.US_ASCII)
        if (declared != null) return String(bytes, declared).trimEnd('\uFFFD') // cut inside a character
        if (guessing && !guessReported) {
            guessReported = true
            ctx.warnings.add(ImportWarningKind.ENCODING_GUESSED)
        }
        return String(bytes, if (TextFiles.isUtf8(bytes)) Charsets.UTF_8 else fallback)
    }

    override fun close() = input.close()

    private companion object {
        val NUMBERS = setOf('N', 'F', 'I', 'B')
        val DATE = Regex("\\d{8}")

        /** dBASE language driver ids for the code pages in common use. */
        val LANGUAGE = mapOf(0x01 to "IBM437", 0x02 to "IBM850", 0x03 to "windows-1252", 0x57 to "windows-1252", 0xC8 to "windows-1250", 0xC9 to "windows-1251")

        /** The .cpg text: "UTF-8", "65001", "1252", "ANSI 1252", "ISO 8859-1", "88591"… */
        fun charset(text: String): Charset? {
            val t = text.trim().uppercase()
            val digits = t.filter { it.isDigit() }
            val name = when {
                digits == "65001" || t.replace("-", "") == "UTF8" -> "UTF-8"
                t.contains("8859") -> "ISO-8859-" + digits.substringAfter("8859").ifEmpty { "1" }
                digits.length == 4 && digits.startsWith("125") -> "windows-$digits"
                digits == "437" || digits == "850" || digits == "852" || digits == "866" -> "IBM$digits"
                else -> t
            }
            return runCatching { Charset.forName(name) }.getOrNull()
        }
    }
}
