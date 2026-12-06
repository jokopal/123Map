package app.map123.core.io.imports

import app.map123.core.geo.CrsRegistry
import app.map123.core.geo.HorizontalCrs
import app.map123.core.geo.Projection
import app.map123.core.io.plain
import app.map123.core.io.uniqueIn
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import java.io.InputStream
import java.math.BigDecimal
import kotlin.math.abs

private const val MB = 1024L * 1024

/** Safety limits of one import. [memoryBytes] bounds the estimated size of what is kept, so a phone does not run out of heap. */
internal class Limits(
    val maxBytes: Long = 200 * MB,
    val maxFeatures: Int = 200_000,
    val maxVertices: Int = 5_000_000,
    val memoryBytes: Long = Runtime.getRuntime().maxMemory() / 2,
    val maxZipEntries: Int = 10_000,
    val maxLayers: Int = 200,
)

/** Counts what an import keeps and stops it at the limits. */
internal class Meter(val limits: Limits) {
    private var features = 0
    private var vertices = 0
    private var memory = 0L

    fun feature() {
        if (++features > limits.maxFeatures) tooLarge("features")
        keep(200)
    }

    fun vertices(count: Int) {
        if (count < 0 || count > limits.maxVertices - vertices) tooLarge("vertices")
        vertices += count
        keep(64L * count)
    }

    /** An XML element held in memory. */
    fun node() = keep(1)

    fun text(value: String): String {
        keep(64L + 2L * value.length)
        return value
    }

    private fun keep(bytes: Long) {
        memory += bytes
        if (memory > limits.memoryBytes) tooLarge("memory")
    }
}

internal fun tooLarge(what: String): Nothing = throw ImportException(ImportError.TOO_LARGE, what)
internal fun corrupt(detail: String, cause: Throwable? = null): Nothing = throw ImportException(ImportError.CORRUPT, detail, cause = cause)

/** Warnings merged per kind and detail. */
internal class Warnings {
    private val counts = LinkedHashMap<Pair<ImportWarningKind, String>, Int>()

    fun add(kind: ImportWarningKind, count: Int = 1, detail: String = "") {
        if (count > 0) counts.merge(kind to detail, count, Int::plus)
    }

    fun toList() = counts.map { (k, n) -> ImportWarning(k.first, n, k.second) }
}

/** What a reader reports into. */
internal class ImportContext(val options: ImportOptions, val limits: Limits) {
    val meter = Meter(limits)
    val warnings = Warnings()
}

/** A feature in file coordinates: [ImportedPoint.lon] holds x and lat holds y until [LayerAssembler] converts them. */
internal class RawFeature(val name: String, val remarks: String, val geometries: List<ImportedGeometry>, val attributes: Map<String, String>)

internal class RawLayer(
    val name: String,
    /** The CRS the file states; null or [CrsWkt.None] when it states none. */
    val crs: CrsWkt.Result?,
    val features: MutableList<RawFeature>,
    /** Schema of the file; null lets the assembler build it from the attributes. */
    val fields: List<ImportedField>? = null,
    /** Kind used when no feature has a geometry. */
    val geometryType: GeometryType = GeometryType.POINT,
    /** The format says WGS84 unless stated otherwise (GeoJSON, lat/lon columns): no warning for assuming it. */
    val wgs84ByDefault: Boolean = false,
    val colors: Map<GeometryType, Int> = emptyMap(),
    /** Fields the file declares as text, even if every value looks like a number. */
    val textFields: Set<String> = emptySet(),
    /** The format holds no CRS (DXF): the user is asked even when the coordinates look like degrees. */
    val askCrs: Boolean = false,
)

/** Field names that become the feature name and remarks. */
internal object NameFields {
    private val NAME = setOf("name", "nama")
    private val REMARKS = setOf("remarks", "description")

    fun isName(field: String) = field.trim().lowercase() in NAME
    fun isRemarks(field: String) = field.trim().lowercase() in REMARKS
}

/** Takes the first name and remarks field out of the attributes of one feature. Null and empty values count as absent. */
internal fun rawFeature(ctx: ImportContext, values: List<Pair<String, String?>>, geometries: List<ImportedGeometry>): RawFeature {
    ctx.meter.feature()
    var name = ""
    var remarks = ""
    val attributes = LinkedHashMap<String, String>()
    val nameIndex = values.indexOfFirst { NameFields.isName(it.first) }
    val remarksIndex = values.indexOfFirst { NameFields.isRemarks(it.first) }
    for ((i, pair) in values.withIndex()) {
        val v = pair.second?.replace("\u0000", "")
        if (v.isNullOrEmpty()) continue
        ctx.meter.text(v)
        when {
            i == nameIndex -> name = v
            i == remarksIndex -> remarks = v
            else -> attributes[pair.first] = v
        }
    }
    return RawFeature(name, remarks, geometries, attributes)
}

/** Turns raw layers into WGS84 layers with one geometry kind each, cleaned geometry and typed fields. */
internal class LayerAssembler(private val ctx: ImportContext) {
    private val crsLabels = LinkedHashSet<String>()

    val crs: String get() = crsLabels.joinToString(", ")

    /** Throws the first CRS problem only when every layer has one; otherwise such layers are left out with a warning. */
    fun assemble(raw: List<RawLayer>): List<ImportedLayer> {
        val out = ArrayList<ImportedLayer>()
        var firstError: ImportException? = null
        for (layer in raw) {
            if (layer.features.isEmpty()) continue
            val crs = try {
                resolveCrs(layer)
            } catch (e: ImportException) {
                // A missing CRS can be answered by the user, so it is always asked for.
                if (e.error == ImportError.CRS_NEEDED) throw e
                if (firstError == null) firstError = e
                ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, layer.features.size, "${layer.name}: ${e.detail}")
                layer.features.clear()
                continue
            }
            crsLabels += crs.label
            if (crs.datumAssumed) ctx.warnings.add(ImportWarningKind.DATUM_ASSUMED_WGS84, layer.features.size, crs.label)
            out += convert(layer, crs)
        }
        if (out.isEmpty()) throw firstError ?: ImportException(ImportError.EMPTY)
        return uniqueNames(out)
    }

    private fun uniqueNames(layers: List<ImportedLayer>): List<ImportedLayer> {
        val used = mutableSetOf<String>()
        return layers.map { it.copy(name = uniqueIn(it.name.ifBlank { "Layer" }, used)) }
    }

    private fun resolveCrs(layer: RawLayer): HorizontalCrs {
        when (val c = layer.crs) {
            is CrsWkt.Known -> return c.crs
            is CrsWkt.Unsupported -> throw ImportException(ImportError.CRS_UNSUPPORTED, c.name)
            null, CrsWkt.None -> Unit
        }
        ctx.options.epsg?.let { epsg ->
            val crs = CrsRegistry.byEpsg(epsg) ?: throw ImportException(ImportError.CRS_UNSUPPORTED, "EPSG:$epsg")
            val sample = sample(layer)
            if (sample != null && points(layer).none { crs.toWgs84(it.lon, it.lat) != null }) throw crsNeeded(sample, crs.label)
            return crs
        }
        if (layer.askCrs) sample(layer)?.let { throw crsNeeded(it, "") }
        var total = 0
        var degrees = 0
        for (p in points(layer)) {
            total++
            if (abs(p.lon) <= 180 && abs(p.lat) <= 90) degrees++
        }
        // A few wild coordinates do not make a degree file projected.
        if (degrees * 2L < total) sample(layer)?.let { throw crsNeeded(it, "") }
        if (total > 0 && !layer.wgs84ByDefault) ctx.warnings.add(ImportWarningKind.DATUM_ASSUMED_WGS84, layer.features.size, "")
        return CrsRegistry.WGS84
    }

    private fun crsNeeded(sample: ImportedPoint, detail: String) =
        ImportException(ImportError.CRS_NEEDED, detail, sampleX = sample.lon, sampleY = sample.lat)

    private fun sample(layer: RawLayer) = points(layer).firstOrNull()

    /** Every finite point of the layer. */
    private fun points(layer: RawLayer): Sequence<ImportedPoint> =
        layer.features.asSequence().flatMap { it.geometries }.flatMap { g ->
            when (g) {
                is ImportedGeometry.Points -> g.points.asSequence()
                is ImportedGeometry.Lines -> g.lines.asSequence().flatten()
                is ImportedGeometry.Polygons -> g.polygons.asSequence().flatten().flatten()
            }
        }.filter { it.lon.isFinite() && it.lat.isFinite() }

    private fun convert(layer: RawLayer, crs: HorizontalCrs): List<ImportedLayer> {
        val byKind = LinkedHashMap<GeometryType, MutableList<IndexedValue<ImportedFeature>>>()
        val without = ArrayList<Pair<GeometryType?, IndexedValue<ImportedFeature>>>()
        var outOfRange = 0
        var incomplete = 0
        for (i in layer.features.indices) {
            val f = layer.features[i]
            layer.features[i] = DONE // frees the raw coordinates while the converted ones are built
            var kept = false
            var lost: GeometryType? = null
            var bad = false
            var short = false
            for ((kind, parts) in f.geometries.groupBy { it.kind() }) {
                val merged = merge(kind, parts)
                val moved = transform(merged, crs)
                if (moved == null) {
                    bad = true
                    lost = lost ?: kind
                    continue
                }
                val clean = clean(moved) { short = true }
                if (clean == null) {
                    lost = lost ?: kind
                    continue
                }
                kept = true
                byKind.getOrPut(kind) { ArrayList() } += IndexedValue(i, ImportedFeature(f.name, f.remarks, clean, f.attributes))
            }
            if (bad) outOfRange++
            if (short) incomplete++
            if (!kept) {
                without += lost to IndexedValue(i, ImportedFeature(f.name, f.remarks, null, f.attributes))
                if (!bad && !short) ctx.warnings.add(ImportWarningKind.FEATURES_WITHOUT_GEOMETRY)
            }
        }
        layer.features.clear()
        ctx.warnings.add(ImportWarningKind.COORDINATES_OUT_OF_RANGE, outOfRange)
        ctx.warnings.add(ImportWarningKind.INCOMPLETE_GEOMETRY, incomplete)
        for ((kind, f) in without) {
            val target = kind?.takeIf { byKind.containsKey(it) } ?: byKind.keys.minOrNull() ?: kind ?: layer.geometryType
            byKind.getOrPut(target) { ArrayList() } += f
        }
        val kinds = byKind.keys.sorted()
        return kinds.map { kind ->
            val indexed = byKind.getValue(kind)
            if (without.isNotEmpty()) indexed.sortBy { it.index } // file order
            val features = indexed.map { it.value }
            val name = if (kinds.size == 1) layer.name else "${layer.name}_${kind.name.lowercase()}"
            ImportedLayer(name, kind, FieldTypes.fields(layer.fields, features, layer.textFields), features, layer.colors[kind])
        }
    }

    private fun merge(kind: GeometryType, parts: List<ImportedGeometry>): ImportedGeometry = when {
        parts.size == 1 -> parts[0]
        kind == GeometryType.POINT -> ImportedGeometry.Points(parts.flatMap { (it as ImportedGeometry.Points).points })
        kind == GeometryType.LINE -> ImportedGeometry.Lines(parts.flatMap { (it as ImportedGeometry.Lines).lines })
        else -> ImportedGeometry.Polygons(parts.flatMap { (it as ImportedGeometry.Polygons).polygons })
    }

    /** Null when any coordinate cannot be placed: a shape that silently misses a corner is worse than none. */
    private fun transform(g: ImportedGeometry, crs: HorizontalCrs): ImportedGeometry? {
        fun point(p: ImportedPoint): ImportedPoint? {
            val h = p.height?.takeIf { it.isFinite() }
            if (crs.projection == Projection.Geographic && h == p.height) {
                return p.takeIf { abs(it.lon) <= 180 && abs(it.lat) <= 90 }
            }
            val t = crs.toWgs84(p.lon, p.lat) ?: return null
            return ImportedPoint(t.lat, t.lon, h)
        }

        fun points(list: List<ImportedPoint>): List<ImportedPoint>? {
            val out = ArrayList<ImportedPoint>(list.size)
            for (p in list) out += point(p) ?: return null
            return out
        }
        return when (g) {
            is ImportedGeometry.Points -> points(g.points)?.let { ImportedGeometry.Points(it) }
            is ImportedGeometry.Lines -> ImportedGeometry.Lines(g.lines.map { points(it) ?: return null })
            is ImportedGeometry.Polygons -> ImportedGeometry.Polygons(g.polygons.map { rings -> rings.map { points(it) ?: return null } })
        }
    }

    /** Opens rings and drops parts with too few vertices, calling [onShort] for each. Null when nothing is left. */
    private fun clean(g: ImportedGeometry, onShort: () -> Unit): ImportedGeometry? = when (g) {
        is ImportedGeometry.Points -> g.takeIf { it.points.isNotEmpty() }
        is ImportedGeometry.Lines -> {
            val lines = g.lines.filter { l -> (l.size >= 2).also { if (!it && l.isNotEmpty()) onShort() } }
            if (lines.isEmpty()) null else ImportedGeometry.Lines(lines)
        }
        is ImportedGeometry.Polygons -> {
            val polygons = g.polygons.mapNotNull { rings ->
                val open = rings.map { openRing(it) }
                val outer = open.firstOrNull() ?: return@mapNotNull null
                if (outer.size < 3) {
                    if (outer.isNotEmpty()) onShort()
                    return@mapNotNull null
                }
                listOf(outer) + open.drop(1).filter { it.size >= 3 }
            }
            if (polygons.isEmpty()) null else ImportedGeometry.Polygons(polygons)
        }
    }

    private fun openRing(ring: List<ImportedPoint>): List<ImportedPoint> {
        var end = ring.size
        while (end > 1 && ring[end - 1].lat == ring[0].lat && ring[end - 1].lon == ring[0].lon) end--
        return if (end == ring.size) ring else ring.subList(0, end).toList()
    }

    private companion object {
        val DONE = RawFeature("", "", emptyList(), emptyMap())
    }
}

internal fun ImportedGeometry.kind(): GeometryType = when (this) {
    is ImportedGeometry.Points -> GeometryType.POINT
    is ImportedGeometry.Lines -> GeometryType.LINE
    is ImportedGeometry.Polygons -> GeometryType.POLYGON
}

/** Attribute types from values: a column is NUMERIC only if every value is a number a double keeps exactly. */
internal object FieldTypes {
    private val PLAIN = Regex("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)([eE][+-]?\\d{1,3})?")
    private const val MAX_DIGITS = 15

    fun fields(declared: List<ImportedField>?, features: List<ImportedFeature>, text: Set<String>): List<ImportedField> {
        val numeric = LinkedHashMap<String, Boolean>()
        for (f in features) for ((key, value) in f.attributes) {
            numeric[key] = (numeric[key] ?: (key !in text)) && isNumber(value, strict = declared == null)
        }
        if (declared == null) return numeric.map { (name, n) -> ImportedField(name, if (n) AttributeType.NUMERIC else AttributeType.TEXT) }
        return declared.map { if (it.type == AttributeType.NUMERIC && numeric[it.name] == false) it.copy(type = AttributeType.TEXT) else it }
    }

    /** [strict]: leading zeros mean a code ("001"), not a number. */
    fun isNumber(text: String, strict: Boolean): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 40 || !PLAIN.matches(t)) return false
        val whole = t.trimStart('+', '-').takeWhile { it.isDigit() }
        if (strict && whole.length > 1 && whole[0] == '0') return false
        return whole.length <= MAX_DIGITS && t.toDouble().isFinite()
    }

    /** Number text without exponent or trailing zeros; [text] itself when it is not a number a double keeps. */
    fun tidyNumber(text: String): String {
        val t = text.trim()
        if (!isNumber(t, strict = false)) return t
        return if (t.any { it == 'e' || it == 'E' }) {
            plain(t.toDouble()) ?: t
        } else {
            val d = BigDecimal(t.removePrefix("+"))
            if (d.signum() == 0) "0" else d.stripTrailingZeros().toPlainString()
        }
    }
}

/** Stops with TOO_LARGE once more than [limit] bytes were read. */
internal class LimitedStream(private val source: InputStream, private val limit: Long) : InputStream() {
    private var count = 0L

    override fun read(): Int = source.read().also { if (it >= 0) add(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = source.read(b, off, len).also { if (it > 0) add(it) }
    override fun close() = source.close()

    private fun add(n: Int) {
        count += n
        if (count > limit) tooLarge("bytes")
    }
}
