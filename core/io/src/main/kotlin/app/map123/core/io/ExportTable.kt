package app.map123.core.io

import app.map123.core.geo.Crs
import app.map123.core.geo.Geodesy
import app.map123.core.geo.XY
import app.map123.core.model.AttributeType
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.Layer
import app.map123.core.model.Track
import app.map123.core.model.Vertex
import app.map123.core.storage.MEDIA_DIR
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.WGS84_SRS_ID
import java.io.File
import java.math.BigDecimal
import java.time.Instant

internal enum class Kind { TEXT, REAL, INT }

/** One output column. [decimals] guides fixed-width formats (DBF). */
internal data class Column(val name: String, val kind: Kind, val decimals: Int = 4)

/** One exported feature or track: values in column order, live vertices in order, referenced media files. */
internal class ExportRow(
    val name: String,
    val remarks: String,
    val values: List<Any?>,
    val vertices: List<Vertex>,
    val media: List<MediaRef>,
)

/** A media file of the project: [path] is relative to media/ and uses '/' separators. */
internal data class MediaRef(val path: String, val file: File, val isPhoto: Boolean)

/**
 * A layer (or the tracks) flattened for writers: every format writes the same columns, so attribute values and
 * vertex metadata look the same in GeoJSON, CSV, SHP, GPX and KML.
 */
internal class ExportTable(
    val name: String,
    val geometryType: GeometryType,
    /** Layer style; null for tracks, which carry their own colour per row. */
    val layer: Layer?,
    val columns: List<Column>,
    val rows: List<ExportRow>,
    /** Track colours, parallel to [rows]; empty for layers. */
    val rowColors: List<Int> = emptyList(),
    /** CRS of [xy]; the writers of WGS84-only formats ignore it. */
    val epsg: Int = WGS84_SRS_ID,
) {
    /** Position in the target CRS; [Exporter] has checked that there is one. */
    fun xy(v: Vertex): XY =
        Crs.fromWgs84(epsg, v.lat, v.lon) ?: throw ExportException(ExportError.OUTSIDE_CRS, "EPSG:$epsg", 1)

    /**
     * Geometry vertices of a row, or null when the geometry is incomplete. A point uses its last vertex (as in the
     * GPKG); a polygon ring is returned open (a closing duplicate of the first vertex is dropped).
     */
    fun geometry(row: ExportRow): List<Vertex>? {
        var v = row.vertices
        if (geometryType == GeometryType.POLYGON && v.size > 1 && v.first().toLatLon() == v.last().toLatLon()) v = v.dropLast(1)
        val min = when (geometryType) { GeometryType.POINT -> 1; GeometryType.LINE -> 2; GeometryType.POLYGON -> 3 }
        if (v.size < min) return null
        return if (geometryType == GeometryType.POINT) listOf(v.last()) else v
    }
}

/** Vertex metadata exported per point and per GPX track point (C-07). Names fit DBF (≤ 10 chars). */
internal val VERTEX_COLUMNS = listOf(
    Column("lat", Kind.REAL, 9), Column("lon", Kind.REAL, 9),
    Column("ellips_h", Kind.REAL), Column("ortho_h", Kind.REAL), Column("geoid_sep", Kind.REAL), Column("height_src", Kind.TEXT),
    Column("antenna_h", Kind.REAL), Column("fix", Kind.TEXT), Column("acc_h", Kind.REAL), Column("acc_v", Kind.REAL),
    Column("sats", Kind.INT), Column("hdop", Kind.REAL), Column("pdop", Kind.REAL), Column("speed", Kind.REAL),
    Column("bearing", Kind.REAL), Column("time", Kind.TEXT), Column("start_time", Kind.TEXT), Column("avg_epochs", Kind.INT),
    Column("source", Kind.TEXT), Column("frame", Kind.TEXT), Column("frm_epoch", Kind.REAL),
)

internal fun vertexValues(v: Vertex): List<Any?> = listOf(
    v.lat, v.lon, v.ellipsoidHeight, v.orthoHeight, v.geoidSeparation, v.heightSource.name, v.antennaHeight, v.fixQuality.name,
    v.accuracyH, v.accuracyV, v.satellites, v.hdop, v.pdop, v.speed, v.bearing, isoTime(v.time), v.startTime?.let(::isoTime),
    v.averagedEpochs, v.source.name, v.frame, v.epoch,
)

internal fun isoTime(epochMs: Long): String = Instant.ofEpochMilli(epochMs).toString()

/** Decimal text without exponent; null for NaN/infinity. */
internal fun plain(d: Double): String? = if (d.isNaN() || d.isInfinite()) null else BigDecimal(d.toString()).stripTrailingZeros().toPlainString()

internal fun text(value: Any?): String = when (value) {
    null -> ""
    is Double -> plain(value) ?: ""
    else -> value.toString()
}

/** First of base, base_2, base_3… not yet used (case-insensitive). */
internal fun uniqueIn(base: String, used: MutableSet<String>, maxLength: Int = Int.MAX_VALUE): String {
    var candidate = base.take(maxLength)
    var n = 2
    while (!used.add(candidate.lowercase())) {
        val suffix = "_${n++}"
        candidate = base.take(maxLength - suffix.length) + suffix
    }
    return candidate
}

/** File-name-safe text: letters, digits, '-' and '_'. */
internal fun safeFileName(text: String, fallback: String): String =
    text.trim().map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }.joinToString("")
        .replace(Regex("_+"), "_").trim('_').take(60).ifEmpty { fallback }

/** Reads what the export needs from [db]: live layers and tracks, as far as [options] choose them. */
internal fun loadTables(db: ProjectDb, options: ExportOptions, epsg: Int): List<ExportTable> {
    val range = (options.from ?: Long.MIN_VALUE)..(options.to ?: Long.MAX_VALUE)
    val mediaRoot = File(db.file.parentFile, MEDIA_DIR)
    val tables = db.layers().filter { options.layerUuids == null || it.meta.uuid in options.layerUuids }.map { layer ->
        val fields = db.fields(layer.meta.uuid)
        val used = mutableSetOf<String>()
        val core = listOf(Column("name", Kind.TEXT), Column("remarks", Kind.TEXT), Column("uuid", Kind.TEXT), Column("created", Kind.TEXT))
        core.forEach { used += it.name }
        val attrColumns = fields.map { f -> Column(uniqueIn(f.name.ifBlank { "field" }, used), if (f.type == AttributeType.NUMERIC) Kind.REAL else Kind.TEXT) }
        val tail = when (layer.geometryType) {
            GeometryType.POINT -> VERTEX_COLUMNS
            GeometryType.LINE -> listOf(Column("n_vertices", Kind.INT), Column("length_m", Kind.REAL, 3))
            GeometryType.POLYGON -> listOf(Column("n_vertices", Kind.INT), Column("area_m2", Kind.REAL, 3), Column("perim_m", Kind.REAL, 3))
        }.map { it.copy(name = uniqueIn(it.name, used)) }
        val rows = db.features(layer.meta.uuid).filter { (it.orderedVertices().firstOrNull()?.time ?: it.meta.createdAt) in range }.map { f -> featureRow(f, fields.map { it.meta.uuid to it.type }, layer.geometryType, mediaRoot) }
        ExportTable(layer.name, layer.geometryType, layer, core + attrColumns + tail, rows, epsg = epsg)
    }
    val photos = if (options.includePhotos) photoTable(db, range, mediaRoot, tables.map { it.name } + "Tracks", epsg) else null
    if (!options.includeTracks) return tables + listOfNotNull(photos)
    val tracks = db.tracks().filter { (trackVertices(it).firstOrNull()?.time ?: it.meta.createdAt) in range }
    val trackTable = ExportTable(
        name = "Tracks",
        geometryType = GeometryType.LINE,
        layer = null,
        columns = listOf(
            Column("name", Kind.TEXT), Column("remarks", Kind.TEXT), Column("uuid", Kind.TEXT), Column("created", Kind.TEXT),
            Column("n_vertices", Kind.INT), Column("length_m", Kind.REAL, 3), Column("start", Kind.TEXT), Column("end", Kind.TEXT),
        ),
        rows = tracks.map { trackRow(it) },
        rowColors = tracks.map { it.color },
        epsg = epsg,
    )
    return tables + trackTable + listOfNotNull(photos)
}

/** Colour of photo points in KML. */
private const val PHOTO_COLOR = 0xFFD81B60.toInt()

/** Null when no photo point is chosen. */
private fun photoTable(db: ProjectDb, range: LongRange, mediaRoot: File, taken: List<String>, epsg: Int): ExportTable? {
    val photos = db.photos().filter { it.location.time in range }
    if (photos.isEmpty()) return null
    val name = uniqueIn("Foto", taken.mapTo(mutableSetOf()) { it.lowercase() })
    val columns = listOf(Column("name", Kind.TEXT), Column("remarks", Kind.TEXT), Column("uuid", Kind.TEXT), Column("created", Kind.TEXT), Column("photo", Kind.TEXT)) + VERTEX_COLUMNS
    val rows = photos.map { p ->
        val label = p.fileName.substringAfterLast('/')
        val values = listOf(label, p.remarks, p.meta.uuid, isoTime(p.meta.createdAt), p.fileName) + vertexValues(p.location)
        ExportRow(label, p.remarks, values, listOf(p.location), listOfNotNull(resolveMedia(mediaRoot, p.fileName, isPhoto = true)))
    }
    return ExportTable(name, GeometryType.POINT, null, columns, rows, rows.map { PHOTO_COLOR }, epsg)
}

private fun featureRow(f: Feature, fields: List<Pair<String, AttributeType>>, type: GeometryType, mediaRoot: File): ExportRow {
    val vertices = f.orderedVertices()
    val byField = f.attributes.associate { it.fieldUuid to it.value }
    val media = ArrayList<MediaRef>()
    val attrs = fields.map { (uuid, attrType) ->
        val raw = byField[uuid]
        when {
            raw == null -> null
            attrType == AttributeType.NUMERIC -> raw.trim().replace(',', '.').toDoubleOrNull()
            attrType.isMedia -> {
                resolveMedia(mediaRoot, raw, attrType == AttributeType.PHOTO)?.let { media += it }
                raw
            }
            else -> raw
        }
    }
    val points = vertices.map { it.toLatLon() }
    val tail: List<Any?> = when (type) {
        GeometryType.POINT -> vertices.lastOrNull()?.let(::vertexValues) ?: List(VERTEX_COLUMNS.size) { null }
        GeometryType.LINE -> listOf(vertices.size, if (points.size >= 2) Geodesy.length(points) else null)
        GeometryType.POLYGON -> listOf(
            vertices.size,
            if (points.size >= 3) Geodesy.area(points) else null,
            if (points.size >= 3) Geodesy.length(points, closed = true) else null,
        )
    }
    val core = listOf(f.name, f.remarks, f.meta.uuid, isoTime(f.meta.createdAt))
    return ExportRow(f.name, f.remarks, core + attrs + tail, vertices, media)
}

private fun trackVertices(t: Track) = t.vertices.filter { !it.meta.deleted }.sortedBy { it.seq }

private fun trackRow(t: Track): ExportRow {
    val v = trackVertices(t)
    val length = if (v.size >= 2) Geodesy.length(v.map { it.toLatLon() }) else null
    val values = listOf(
        t.name, t.remarks, t.meta.uuid, isoTime(t.meta.createdAt), v.size, length,
        v.firstOrNull()?.let { isoTime(it.time) }, v.lastOrNull()?.let { isoTime(it.time) },
    )
    return ExportRow(t.name, t.remarks, values, v, emptyList())
}

/** Media attribute values are paths relative to the project media/ folder (a leading "media/" is tolerated). */
internal fun resolveMedia(root: File, value: String, isPhoto: Boolean): MediaRef? {
    val rel = value.trim().replace('\\', '/').removePrefix("/").removePrefix("$MEDIA_DIR/")
    if (rel.isEmpty()) return null
    val file = File(root, rel)
    val inside = runCatching { file.canonicalPath.startsWith(root.canonicalPath + File.separator) }.getOrDefault(false)
    return if (inside && file.isFile) MediaRef(rel, file, isPhoto) else null
}
