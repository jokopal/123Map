package app.map123.core.io.imports

import java.io.File

internal object FormatDetector {
    fun detect(file: File, displayName: String, limits: Limits): ImportFormat? {
        if (!file.isFile) return null
        val extension = displayName.substringAfterLast('.', "").lowercase().trim()
        val text = TextFiles.head(file).trimStart('﻿', ' ', '\t', '\r', '\n')
        if (text.startsWith("{")) return json(text, extension)
        return null
    }

    private fun json(text: String, extension: String): ImportFormat? =
        if (JSON_TYPE.containsMatchIn(text) || extension in ImportFormat.GEOJSON.extensions) ImportFormat.GEOJSON else null

    private val JSON_TYPE = Regex(
        "\"type\"\\s*:\\s*\"(FeatureCollection|Feature|Point|MultiPoint|LineString|MultiLineString|Polygon|MultiPolygon|GeometryCollection)\"",
    )
}
