package app.map123.core.io.imports

import app.map123.core.io.imports.swmaps.SwMapsReader
import java.io.File

internal object FormatDetector {
    fun detect(file: File, displayName: String, limits: Limits): ImportFormat? {
        if (!file.isFile) return null
        val extension = displayName.substringAfterLast('.', "").lowercase().trim()
        val head = ByteArray(100)
        val n = file.inputStream().use { it.readUpTo(head) }
        if (isZip(head, n)) return zip(file, extension, limits)
        // The .shx shares the magic number of the .shp.
        if (n >= 4 && head[0].toInt() == 0 && head[1].toInt() == 0 && head[2].toInt() == 0x27 && head[3].toInt() == 0x0A && extension != "shx") return ImportFormat.SHAPEFILE
        if (DxfReader.isBinary(head, n)) return ImportFormat.DXF
        if (FlatGeobufReader.isFlatGeobuf(head, n)) return ImportFormat.FLATGEOBUF
        if (n >= 16 && String(head, 0, 16, Charsets.ISO_8859_1) == "SQLite format 3\u0000") return sqlite(file, String(head, 68, 4, Charsets.ISO_8859_1), extension)
        val text = TextFiles.head(file).trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (text.startsWith("{")) return json(text, extension)
        if (text.startsWith("<")) return xml(text, extension)
        if (extension in ImportFormat.SWMAPS.extensions) return ImportFormat.SWMAPS
        if (MifReader.looksLikeMif(text)) return ImportFormat.MAPINFO
        if (DxfReader.START.containsMatchIn(text) || extension in ImportFormat.DXF.extensions) return ImportFormat.DXF
        if (text.any { it < ' ' && !it.isWhitespace() }) return null
        return if (extension in CSV_EXTENSIONS || CsvReader.looksLikeCsv(text)) ImportFormat.CSV else null
    }

    /** GeoPackages carry "GPKG" (1.2 on), "GP10" or "GP11" as application id; SW Maps databases do not. */
    private fun sqlite(file: File, applicationId: String, extension: String): ImportFormat? = when {
        applicationId.startsWith("GP") || extension in ImportFormat.GEOPACKAGE.extensions -> ImportFormat.GEOPACKAGE
        extension in ImportFormat.SWMAPS.extensions || SwMapsReader.canRead(file) -> ImportFormat.SWMAPS
        else -> null
    }

    private fun zip(file: File, extension: String, limits: Limits): ImportFormat? {
        if (extension in ImportFormat.SWMAPS.extensions) return ImportFormat.SWMAPS
        val extensions = ZipArchive(file, limits).use { z -> z.entries.map { it.extension } }
        return when {
            extension == "kmz" && "kml" in extensions -> ImportFormat.KMZ
            "shp" in extensions -> ImportFormat.SHAPEFILE
            "mif" in extensions -> ImportFormat.MAPINFO
            "kml" in extensions -> ImportFormat.KMZ
            "swmaps" in extensions || SwMapsReader.canRead(file) -> ImportFormat.SWMAPS
            else -> null
        }
    }

    fun isZip(file: File): Boolean {
        val head = ByteArray(4)
        return isZip(head, file.inputStream().use { it.readUpTo(head) })
    }

    private fun isZip(head: ByteArray, n: Int) =
        n >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && (head[2].toInt() == 3 || head[2].toInt() == 5)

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

    private val CSV_EXTENSIONS = ImportFormat.CSV.extensions + "tsv"

    /** First element, after declarations and comments. */
    private val ROOT = Regex("<(?![?!])(?:[A-Za-z0-9_.-]+:)?([A-Za-z0-9_.-]+)")
    private val KML_ROOTS = setOf("kml", "document", "folder", "placemark")

    private val JSON_TYPE = Regex(
        "\"type\"\\s*:\\s*\"(FeatureCollection|Feature|Point|MultiPoint|LineString|MultiLineString|Polygon|MultiPolygon|GeometryCollection)\"",
    )
}
