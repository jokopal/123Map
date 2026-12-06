package app.map123.core.io.imports.swmaps

import app.map123.core.io.imports.ImportError
import app.map123.core.io.imports.ImportException
import app.map123.core.io.imports.ImportFormat
import app.map123.core.io.imports.ImportResult
import app.map123.core.io.imports.ImportWarning
import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedFeature
import app.map123.core.io.imports.ImportedField
import app.map123.core.io.imports.ImportedGeometry
import app.map123.core.io.imports.ImportedLayer
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.io.imports.ImportedProjectAttribute
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import java.time.Instant

internal class SwField(val name: String, val type: AttributeType, val choices: List<String>)

/** [point] is null when the coordinates are unusable. [meta]: metadata column → text as in the file. */
internal class SwVertex(val seq: Double, val point: ImportedPoint?, val meta: Map<String, String>)

internal class SwFeature(val layer: SwLayer, val name: String, val remarks: String) {
    val vertices = ArrayList<SwVertex>(1)

    /** Index in [SwLayer.fields] → text. */
    val values = HashMap<Int, String>(4)
}

internal class SwLayer(val name: String, val geometry: GeometryType, val color: Int?, val fields: MutableList<SwField>) {
    val features = ArrayList<SwFeature>()
}

/** What SW Maps stores with a vertex; the import model has no place for it except ordinary attributes of a point. */
internal enum class SwMeta(val type: AttributeType) {
    FIX_QUALITY(AttributeType.TEXT), ACCURACY_H(AttributeType.NUMERIC), ACCURACY_V(AttributeType.NUMERIC), TIME(AttributeType.TEXT),
    START_TIME(AttributeType.TEXT), INSTRUMENT_HT(AttributeType.NUMERIC), ORTHO_HT(AttributeType.NUMERIC), SPEED(AttributeType.NUMERIC),
    BEARING(AttributeType.NUMERIC), SNAP_ID(AttributeType.TEXT), POS_DATA(AttributeType.TEXT), ADDITIONAL_DATA(AttributeType.TEXT);

    val column = name.lowercase()

    /** Null when there is nothing to show: a time of 0 is not 1970. */
    fun format(raw: String): String? = when (this) {
        FIX_QUALITY -> raw.toIntOrNull()?.let { FIX_NAMES.getOrNull(it) }?.let { "$raw ($it)" } ?: raw
        TIME, START_TIME -> if (isZero(raw)) null else raw.toLongOrNull()?.let { Instant.ofEpochMilli(it).toString() } ?: raw
        else -> raw
    }

    companion object {
        val columns = entries.map { it.column }

        /** NmeaFixQuality in SwMapsLib.Conversions. */
        private val FIX_NAMES = listOf("none", "Single", "DGPS", "PPP", "RTK Fix", "RTK Float", "Estimated", "Manual", "Simulation", "SBAS")

        fun isZero(raw: String) = raw.toDoubleOrNull() == 0.0

        fun of(row: SwDb.Row): Map<String, String> {
            val found = LinkedHashMap<String, String>()
            for (c in columns) row.text(c)?.takeIf { it.isNotBlank() }?.let { found[c] = it }
            return found
        }
    }
}

/** Collects layers and warnings of either version and turns them into the import model. */
/** [mediaNames]: files in Photos/ of the archive; media values naming one of them are not missing. */
internal class SwAssembler(private val limits: SwLimits, private val mediaNames: Set<String> = emptySet()) {
    private val usedMedia = HashSet<String>()
    private val layers = ArrayList<SwLayer>()
    private val warnings = LinkedHashMap<Pair<ImportWarningKind, String>, Int>()
    private var features = 0
    private var vertices = 0
    private var lostMetaVertices = 0
    private val lostMetaColumns = sortedSetOf<String>()
    val projectAttributes = ArrayList<ImportedProjectAttribute>()
    var templateName = ""
    var templateAuthor = ""

    fun warn(kind: ImportWarningKind, count: Int = 1, detail: String = "") {
        if (count > 0) warnings.merge(kind to detail, count, Int::plus)
    }

    fun lost(detail: String) = warn(ImportWarningKind.UNSUPPORTED_CONTENT, 1, detail)

    /** Content that is in the file but not in the result. */
    fun lost(names: List<String>, what: String) =
        warn(ImportWarningKind.UNSUPPORTED_CONTENT, names.size, "$what: ${names.joinToString().take(300)}")

    fun addLayer(name: String, geometry: GeometryType, color: Int?, fields: MutableList<SwField> = ArrayList()): SwLayer =
        SwLayer(name, geometry, color, fields).also { layers += it }

    fun addFeature(layer: SwLayer, name: String?, remarks: String?): SwFeature {
        if (++features > limits.features) throw ImportException(ImportError.TOO_LARGE, "features: > ${limits.features}")
        return SwFeature(layer, name.orEmpty(), remarks.orEmpty()).also { layer.features += it }
    }

    fun addVertex(feature: SwFeature, row: SwDb.Row) {
        if (++vertices > limits.vertices) throw ImportException(ImportError.TOO_LARGE, "vertices: > ${limits.vertices}")
        val lat = row.number("lat")
        val lon = row.number("lon")
        val usable = lat != null && lon != null && lat in -90.0..90.0 && lon in -180.0..180.0
        var meta = SwMeta.of(row)
        if (feature.layer.geometry != GeometryType.POINT) {
            loseMeta(meta)
            meta = emptyMap()
        }
        feature.vertices += SwVertex(row.number("seq") ?: Double.NEGATIVE_INFINITY, if (usable) ImportedPoint(lat!!, lon!!, row.number("elv")) else null, meta)
    }

    private fun loseMeta(meta: Map<String, String>) {
        val real = meta.filterValues { !SwMeta.isZero(it) }.keys
        if (real.isNotEmpty()) {
            lostMetaVertices++
            lostMetaColumns += real
        }
    }

    /** The first non-empty value of a field counts; another, different one is reported. */
    fun addValue(feature: SwFeature, field: Int, value: String) {
        val old = feature.values.putIfAbsent(field, value)
        if (old != null && old != value) lost(LOST_VALUES)
    }

    /** A field as the file defines it, with the choices split. */
    fun field(name: String?, type: String?, choices: String?): SwField {
        val known = type?.trim()?.uppercase().orEmpty()
        val parsed = AttributeType.entries.find { it.name == known }
        if (parsed == null && known.isNotEmpty()) lost("field type read as text: $type")
        val list = choices.orEmpty().split("||").filter { it.isNotEmpty() }
        // 123Map separates ticked options by a comma, so such options could not be told apart.
        if (parsed == AttributeType.CHECKLIST && list.any { ',' in it }) {
            lost("checklist with commas in its options read as text: ${name.orEmpty()}")
            return SwField(name.orEmpty(), AttributeType.TEXT, emptyList())
        }
        return SwField(name.orEmpty(), parsed ?: AttributeType.TEXT, list)
    }

    fun geometryType(text: String?): GeometryType {
        val known = text?.trim()?.uppercase().orEmpty()
        val parsed = GeometryType.entries.find { it.name == known }
        if (parsed == null && known.isNotEmpty()) lost("layer type read as point: $text")
        return parsed ?: GeometryType.POINT
    }

    fun result(): ImportResult {
        if (layers.isEmpty()) throw ImportException(ImportError.EMPTY)
        val built = layers.map(::build)
        if (lostMetaVertices > 0) {
            warn(ImportWarningKind.UNSUPPORTED_CONTENT, lostMetaVertices, "vertex data of lines and polygons: ${lostMetaColumns.joinToString()}")
        }
        return ImportResult(
            ImportFormat.SWMAPS, built, "WGS84 (EPSG:4326)", warnings.map { (k, n) -> ImportWarning(k.first, n, k.second) },
            projectAttributes, templateName, templateAuthor,
            mediaNames = usedMedia,
        )
    }

    fun uniqueLayerName(wanted: String): String = unique(wanted, layers.mapTo(HashSet()) { it.name.lowercase() })

    private fun build(layer: SwLayer): ImportedLayer {
        val used = HashSet<String>()
        val fields = layer.fields.mapTo(ArrayList()) { ImportedField(unique(it.name.trim().ifEmpty { "field" }, used), it.type, it.choices) }
        val ordered = layer.features.map { f -> f.vertices.sortedBy { it.seq } }
        val metaNames = LinkedHashMap<SwMeta, String>()
        if (layer.geometry == GeometryType.POINT) {
            for (m in SwMeta.entries) {
                // 0 is what SwMapsLib writes for "nothing"; a column that is 0 everywhere is left out.
                if (ordered.any { v -> v.firstOrNull()?.meta?.get(m.column)?.let { !SwMeta.isZero(it) } == true }) {
                    val name = unique(m.column, used)
                    metaNames[m] = name
                    fields += ImportedField(name, m.type)
                }
            }
        }
        val features = layer.features.mapIndexed { i, f ->
            val attributes = LinkedHashMap<String, String>()
            for ((index, raw) in f.values.toSortedMap()) value(layer.fields[index].type, raw)?.let { attributes[fields[index].name] = it }
            val vertices = ordered[i]
            for ((m, name) in metaNames) vertices.firstOrNull()?.meta?.get(m.column)?.let(m::format)?.let { attributes[name] = it }
            vertices.drop(1).forEach { loseMeta(it.meta) }
            ImportedFeature(f.name, f.remarks, geometry(layer.geometry, vertices), attributes)
        }
        return ImportedLayer(layer.name, layer.geometry, fields, features, layer.color)
    }

    private fun value(type: AttributeType, raw: String): String? = when {
        type.isMedia -> baseName(raw)?.also { if (it in mediaNames) usedMedia += it else warn(ImportWarningKind.MEDIA_MISSING) }
        type == AttributeType.CHECKLIST -> raw.split("||").filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }
        else -> raw
    }

    /** A file name only: the value must not be able to point outside the media folder. */
    private fun baseName(path: String): String? =
        path.substringAfterLast('/').substringAfterLast('\\').replace("\u0000", "").trim().takeIf { it.isNotEmpty() && it != "." && it != ".." }

    private fun geometry(type: GeometryType, vertices: List<SwVertex>): ImportedGeometry? {
        if (vertices.isEmpty()) {
            warn(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY)
            return null
        }
        val points = vertices.mapNotNull { it.point }
        // A shape with a vertex missing looks right but is wrong: better none.
        if (points.size < vertices.size) {
            warn(ImportWarningKind.COORDINATES_OUT_OF_RANGE)
            return null
        }
        return when (type) {
            GeometryType.POINT -> ImportedGeometry.Points(points)
            GeometryType.LINE -> {
                if (points.size < 2) warn(ImportWarningKind.INCOMPLETE_GEOMETRY)
                ImportedGeometry.Lines(listOf(points))
            }
            GeometryType.POLYGON -> {
                val closed = points.size > 1 && points.first().let { a -> points.last().let { b -> a.lat == b.lat && a.lon == b.lon } }
                val ring = if (closed) points.dropLast(1) else points
                if (ring.size < 3) warn(ImportWarningKind.INCOMPLETE_GEOMETRY)
                ImportedGeometry.Polygons(listOf(listOf(ring)))
            }
        }
    }

    companion object {
        const val LOST_VALUES = "attribute values without a field or feature, or given twice"

        fun color(argb: Long?): Int? = argb?.toInt()?.takeIf { it != 0 }

        private fun unique(wanted: String, used: MutableSet<String>): String {
            var name = wanted
            var n = 2
            while (!used.add(name.lowercase())) name = "${wanted}_${n++}"
            return name
        }
    }
}
