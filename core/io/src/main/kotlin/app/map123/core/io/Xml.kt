package app.map123.core.io

/** Escapes text for XML element content and attribute values; drops characters XML 1.0 forbids. */
internal fun xml(text: String): String = buildString(text.length) {
    for (ch in text) {
        when {
            ch == '&' -> append("&amp;")
            ch == '<' -> append("&lt;")
            ch == '>' -> append("&gt;")
            ch == '"' -> append("&quot;")
            ch == '\'' -> append("&apos;")
            ch < ' ' && ch != '\n' && ch != '\r' && ch != '\t' -> Unit
            else -> append(ch)
        }
    }
}

/** An XML NCName from free text (for GPX extension elements): letters, digits, '_', '-', '.'; never starting with a digit. */
internal fun xmlName(text: String): String {
    val cleaned = text.map { if (it.isLetterOrDigit() || it == '_' || it == '-' || it == '.') it else '_' }.joinToString("")
    val base = cleaned.ifEmpty { "field" }
    return if (base.first().isLetter() || base.first() == '_') base else "_$base"
}
