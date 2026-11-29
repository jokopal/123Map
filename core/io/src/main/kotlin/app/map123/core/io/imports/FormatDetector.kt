package app.map123.core.io.imports

import java.io.File

internal object FormatDetector {
    fun detect(file: File, displayName: String, limits: Limits): ImportFormat? {
        if (!file.isFile) return null
        val extension = displayName.substringAfterLast('.', "").lowercase().trim()
        val head = ByteArray(16)
        val n = file.inputStream().use { it.readUpTo(head) }
        if (n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() in setOf(3, 5)) return zip(file, extension, limits)
        val text = TextFiles.head(file).trimStart('﻿', ' ', '\t', '\r', '\n')
        if (text.startsWith("{")) return json(text, extension)
        if (text.startsWith("<")) return xml(text, extension)
        return null
    }

    private fun zip(file: File, extension: String, limits: Limits): ImportFormat? {
        if (extension == "swmz") return ImportFormat.SWMAPS
        val extensions = ZipArchive(file, limits).use { z -> z.entries.map { it.extension } }
        return if ("kml" in extensions) ImportFormat.KMZ else null
    }

    private fun xml(text: String, extension: String): ImportFormat? {
        val root = ROOT.find(text)?.groupValues?.get(1)?.lowercase()
        return when {
            root in KML_ROOTS -> ImportFormat.KML
            root == "gpx" -> ImportFormat.GPX
            extension in ImportFormat.KML.extensions -> ImportFormat.KML
            extension in ImportFormat.GPX.extensions -> ImportFormat.GPX
            else -> null
        }
    }

    private fun json(text: String, extension: String): ImportFormat? =
        if (JSON_TYPE.containsMatchIn(text) || extension in ImportFormat.GEOJSON.extensions) ImportFormat.GEOJSON else null

    /** First element, after declarations and comments. */
    private val ROOT = Regex("<(?![?!])(?:[A-Za-z0-9_.-]+:)?([A-Za-z0-9_.-]+)")
    private val KML_ROOTS = setOf("kml", "document", "folder", "placemark")

    private val JSON_TYPE = Regex(
        "\"type\"\\s*:\\s*\"(FeatureCollection|Feature|Point|MultiPoint|LineString|MultiLineString|Polygon|MultiPolygon|GeometryCollection)\"",
    )
}
