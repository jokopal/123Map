package app.map123.core.io.imports

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import org.xmlpull.v1.XmlPullParserFactory
import java.io.Closeable
import java.io.File
import java.io.PushbackReader
import java.io.Reader
import java.nio.charset.Charset

/** A parsed element with everything below it. Names are without prefix. */
internal class XmlNode(val name: String, val prefix: String, val attributes: Map<String, String>) {
    val children = ArrayList<XmlNode>()
    var text: String = ""

    fun child(name: String) = children.firstOrNull { it.name == name }
    fun childText(name: String): String? = child(name)?.text?.trim()?.ifEmpty { null }
}

/**
 * Pull parser for untrusted XML: a DOCTYPE is refused (no entity expansion, no external files), depth is limited,
 * undeclared prefixes and unknown entities are tolerated.
 */
internal class XmlStream(file: File, private val ctx: ImportContext) : Closeable {
    private val reader: Reader = open(file, ctx)
    private val parser: XmlPullParser = XmlPullParserFactory.newInstance().newPullParser().apply { setInput(reader) }

    /** Local name of the current start tag. */
    val name: String get() = parser.name.substringAfter(':')

    fun attribute(key: String): String? = (0 until parser.attributeCount).firstOrNull { parser.getAttributeName(it).substringAfter(':') == key }
        ?.let { parser.getAttributeValue(it) }

    /** Moves to the next start tag (true) or past the end tag of the current level (false, also at the end of the document). */
    fun nextChild(): Boolean {
        while (true) {
            when (next()) {
                XmlPullParser.START_TAG -> return true
                XmlPullParser.END_TAG, XmlPullParser.END_DOCUMENT -> return false
            }
        }
    }

    /** Skips the current element, which must be at its start tag. */
    fun skip() {
        val depth = parser.depth
        while (true) {
            if (next() == XmlPullParser.END_TAG && parser.depth == depth) return
        }
    }

    /** Text of the current element and its descendants. */
    fun text(): String = node().let { n ->
        val sb = StringBuilder()
        fun collect(x: XmlNode) {
            sb.append(x.text)
            x.children.forEach { collect(it) }
        }
        collect(n)
        sb.toString().trim()
    }

    /** Reads the current element into memory. */
    fun node(): XmlNode {
        val stack = ArrayList<Pair<XmlNode, StringBuilder>>()
        stack += start() to StringBuilder()
        while (true) {
            when (next()) {
                XmlPullParser.START_TAG -> {
                    ctx.meter.node()
                    val n = start()
                    stack.last().first.children += n
                    stack += n to StringBuilder()
                }
                XmlPullParser.END_TAG -> {
                    val (n, sb) = stack.removeAt(stack.size - 1)
                    n.text = sb.toString()
                    if (stack.isEmpty()) return n
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> stack.last().second.append(parser.text.orEmpty())
                XmlPullParser.ENTITY_REF -> stack.last().second.append(entity())
            }
        }
    }

    private fun entity(): String = parser.text ?: HtmlText.entity(parser.name.orEmpty()) ?: "&${parser.name};"

    private fun start(): XmlNode {
        val raw = parser.name
        val attributes = if (parser.attributeCount == 0) emptyMap() else {
            (0 until parser.attributeCount).associate { parser.getAttributeName(it).substringAfter(':') to parser.getAttributeValue(it) }
        }
        return XmlNode(raw.substringAfter(':'), raw.substringBefore(':', ""), attributes)
    }

    private fun next(): Int {
        val event = try {
            parser.nextToken()
        } catch (e: XmlPullParserException) {
            corrupt("XML: ${e.message.orEmpty().take(150)}", e)
        }
        when (event) {
            XmlPullParser.DOCDECL -> corrupt("XML with DOCTYPE")
            XmlPullParser.START_TAG -> if (parser.depth > MAX_DEPTH) corrupt("XML nesting")
            XmlPullParser.END_DOCUMENT -> if (parser.depth > 0) corrupt("XML ends early")
        }
        return event
    }

    override fun close() = reader.close()

    companion object {
        private const val MAX_DEPTH = 100
        private val DECLARED = Regex("^\\s*<\\?xml[^>]*encoding\\s*=\\s*[\"']([A-Za-z0-9._:-]+)[\"']")

        private fun open(file: File, ctx: ImportContext): Reader {
            val detected = TextFiles.detect(file)
            val declared = DECLARED.find(TextFiles.head(file, 1024))?.groupValues?.get(1)
                ?.let { runCatching { Charset.forName(it) }.getOrNull() }
                ?.takeIf { it != Charsets.UTF_8 && !it.name().startsWith("UTF-16") }
            val charset = if (detected.bomLength == 0 && declared != null) declared else detected.charset
            if (charset == detected.charset && detected.guessed && declared == null) {
                ctx.warnings.add(ImportWarningKind.ENCODING_GUESSED, 1, charset.name())
            }
            val input = file.inputStream()
            repeat(detected.bomLength) { input.read() }
            val r = PushbackReader(LimitedStream(input, ctx.limits.maxBytes).bufferedReader(charset))
            // Text before the XML declaration is a fault many hand-edited files have.
            while (true) {
                val c = r.read()
                if (c < 0) break
                if (!c.toChar().isWhitespace() && c != 0xFEFF) {
                    r.unread(c)
                    break
                }
            }
            return r
        }
    }
}

internal object HtmlText {
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0", "deg" to "°", "copy" to "©")
    private val BREAKS = setOf("br", "p", "div", "tr", "li", "table", "h1", "h2", "h3", "h4", "ul", "ol")

    /** The character an entity stands for, without & and ;. */
    fun entity(name: String): String? = NAMED[name] ?: if (name.startsWith("#")) {
        val code = if (name.startsWith("#x") || name.startsWith("#X")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
        code?.takeIf { it in 1..0x10FFFF && it !in 0xD800..0xDFFF }?.let { String(Character.toChars(it)) }
    } else {
        null
    }

    /** Plain text of an HTML fragment: tags removed, line breaks kept, entities decoded. */
    fun plain(html: String): String {
        val sb = StringBuilder(html.length)
        var i = 0
        while (i < html.length) {
            val ch = html[i]
            if (ch == '<' && i + 1 < html.length && (html[i + 1].isLetter() || html[i + 1] == '/' || html[i + 1] == '!')) {
                val end = html.indexOf('>', i)
                if (end < 0) {
                    sb.append(html, i, html.length)
                    break
                }
                val tag = html.substring(i + 1, minOf(end, i + 20)).trimStart('/').takeWhile { it.isLetterOrDigit() }.lowercase()
                if (tag in BREAKS) sb.append('\n') else if (tag == "td" || tag == "th") sb.append(' ')
                i = end + 1
            } else if (ch == '&') {
                val end = html.indexOf(';', i).takeIf { it in i + 2..i + 10 }
                val decoded = end?.let { entity(html.substring(i + 1, it)) }
                if (decoded != null) {
                    sb.append(if (decoded == "\u00A0") " " else decoded)
                    i = end + 1
                } else {
                    sb.append(ch)
                    i++
                }
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.lineSequence().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.joinToString("\n")
    }
}
