package app.map123.core.io.imports

import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.ProjectAttributeType

/** Formats the import button and "open with" accept (I-03, I-05). */
enum class ImportFormat(val extensions: List<String>) {
    KML(listOf("kml")),
    KMZ(listOf("kmz")),
    SHAPEFILE(listOf("shp", "zip")),
    GEOJSON(listOf("geojson", "json")),
    GPX(listOf("gpx")),
    GEOPACKAGE(listOf("gpkg")),
    CSV(listOf("csv", "txt")),
    SWMAPS(listOf("swmz", "swmaps", "swmt")),

    /** ASCII DXF of CAD programs; it names no CRS, so one is always asked for. */
    DXF(listOf("dxf")),

    /** FlatGeobuf (I-08). */
    FLATGEOBUF(listOf("fgb")),

    /** MapInfo Interchange Format: a zip of .mif + .mid, or a lone .mif (I-08). Binary .tab is not read. */
    MAPINFO(listOf("mif")),
}

/** WGS84 degrees; [height] in metres as written in the file, meaning unknown. */
data class ImportedPoint(val lat: Double, val lon: Double, val height: Double? = null)

sealed interface ImportedGeometry {
    /** A multi geometry keeps its parts together: one file feature = one [ImportedFeature]. */
    data class Points(val points: List<ImportedPoint>) : ImportedGeometry
    data class Lines(val lines: List<List<ImportedPoint>>) : ImportedGeometry

    /** Per polygon: outer ring first, then holes. Rings are open: the closing point is not repeated. */
    data class Polygons(val polygons: List<List<List<ImportedPoint>>>) : ImportedGeometry
}

data class ImportedField(val name: String, val type: AttributeType, val choices: List<String> = emptyList())

/** [geometry] is null for a feature without one. [attributes]: field name → text; absent = empty. */
data class ImportedFeature(
    val name: String,
    val remarks: String,
    val geometry: ImportedGeometry?,
    val attributes: Map<String, String> = emptyMap(),
)

/** One geometry kind per layer; a mixed file gives several layers. [color] is ARGB when the file has a style. */
data class ImportedLayer(
    val name: String,
    val geometryType: GeometryType,
    val fields: List<ImportedField>,
    val features: List<ImportedFeature>,
    val color: Int? = null,
)

/** Something the user should know although the import worked. [count] = number of features or values concerned. */
enum class ImportWarningKind {
    FEATURES_WITHOUT_GEOMETRY, COORDINATES_OUT_OF_RANGE, HOLES_DROPPED, PARTS_SPLIT, ENCODING_GUESSED, MEDIA_MISSING,
    UNSUPPORTED_CONTENT, DATUM_ASSUMED_WGS84, INCOMPLETE_GEOMETRY,
}

data class ImportWarning(val kind: ImportWarningKind, val count: Int = 1, val detail: String = "")

/** Definition of a project attribute (P-04). */
data class ImportedProjectAttribute(
    val name: String,
    val type: ProjectAttributeType,
    val choices: List<String> = emptyList(),
    val required: Boolean = false,
    val maxLength: Int = 0,
)

/**
 * [crs] is what the file declared or the user chose, for display. [projectAttributes], [templateName] and
 * [templateAuthor] come from SW Maps files and serve templates only ([importTemplate]). [mediaNames]: media values
 * whose file the archive holds (SW Maps), which [ProjectImporter.import] copies when given the archive.
 */
data class ImportResult(
    val format: ImportFormat,
    val layers: List<ImportedLayer>,
    val crs: String,
    val warnings: List<ImportWarning>,
    val projectAttributes: List<ImportedProjectAttribute> = emptyList(),
    val templateName: String = "",
    val templateAuthor: String = "",
    val mediaNames: Set<String> = emptySet(),
)

/** Columns of a CSV, 0-based, as chosen by the user or detected. */
data class CsvColumns(val x: Int, val y: Int, val height: Int? = null)

/** [epsg]: CRS picked by the user when the file has none (I-07); null = use the file's own. */
data class ImportOptions(val epsg: Int? = null, val csvColumns: CsvColumns? = null)

enum class ImportError {
    UNKNOWN_FORMAT, CORRUPT, EMPTY, TOO_LARGE, ENCRYPTED,

    /** The file names no CRS and its coordinates are not degrees: ask the user (see [ImportException.sampleX]). */
    CRS_NEEDED,

    /** The file's CRS is not one we can convert without PROJ; [ImportException.detail] names it. */
    CRS_UNSUPPORTED,

    /** CSV without recognisable coordinate columns; [ImportException.detail] is the header, one column per line. */
    CSV_COLUMNS_NEEDED,

    /** Valid SW Maps or other file, but of a newer or unknown version. */
    VERSION_UNSUPPORTED,
}

class ImportException(
    val error: ImportError,
    val detail: String = "",
    val sampleX: Double? = null,
    val sampleY: Double? = null,
    cause: Throwable? = null,
) : Exception("$error $detail", cause)
