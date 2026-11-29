package app.map123

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.Locale

/** What another app says about a document. Untrusted: for display and format guessing only, never a path. */
data class DocumentInfo(val name: String, val size: Long?, val mime: String?)

interface DocumentSource {
    fun info(uri: Uri): DocumentInfo

    fun open(uri: Uri): InputStream
}

internal class ContentDocuments(private val resolver: ContentResolver) : DocumentSource {
    override fun info(uri: Uri): DocumentInfo {
        var name: String? = null
        var size: Long? = null
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(c::getString)
                    size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let(c::getLong)
                }
            }
        }
        return DocumentInfo(name ?: uri.lastPathSegment ?: "", size, runCatching { resolver.getType(uri) }.getOrNull())
    }

    override fun open(uri: Uri): InputStream = resolver.openInputStream(uri) ?: throw FileNotFoundException("$uri")
}

private const val MAX_NAME = 80

private val MIME_EXTENSIONS = mapOf(
    "application/vnd.google-earth.kml+xml" to "kml",
    "application/vnd.google-earth.kmz" to "kmz",
    "application/gpx+xml" to "gpx",
    "application/gpx" to "gpx",
    "application/geo+json" to "geojson",
    "application/vnd.geo+json" to "geojson",
    "application/json" to "json",
    "application/geopackage+sqlite3" to "gpkg",
    "application/zip" to "zip",
    "text/csv" to "csv",
    "text/comma-separated-values" to "csv",
)

internal fun extensionOf(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

/** A name safe to show and to take an extension from: one path segment, no control or direction characters. */
internal fun safeName(info: DocumentInfo): String {
    val last = info.name.substringAfterLast('/').substringAfterLast('\\')
    val clean = last.filter { Character.getType(it) != Character.CONTROL.toInt() && Character.getType(it) != Character.FORMAT.toInt() }
        .trim().trimStart('.').ifEmpty { "file" }
    val short = if (clean.length <= MAX_NAME) clean else clean.take(MAX_NAME - 12) + "…" + clean.takeLast(10)
    val known = MIME_EXTENSIONS[info.mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)]
    return if (extensionOf(short).isEmpty() && known != null) "$short.$known" else short
}

/** Documents another app opened with or shared to 123Map; null when the intent is something else. */
internal fun importUris(intent: Intent?): List<Uri>? {
    if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    // Extras come from another app and may not even unparcel.
    return runCatching {
        when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            else -> null
        }
    }.getOrDefault(emptyList())
}
