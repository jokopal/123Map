package app.map123.core.io.imports

import android.util.JsonReader
import android.util.JsonToken
import java.io.File

/**
 * GeoJSON (RFC 7946 and the older form with a "crs" member), read as a stream: FeatureCollection, Feature or bare
 * geometry, keys in any order, also one feature per line. Coordinates are always x, y as GDAL and QGIS write them.
 */
internal class GeoJsonReader(private val ctx: ImportContext) {
    private val features = ArrayList<RawFeature>()
    private var crs: CrsWkt.Result? = null
    private var name: String? = null

    fun read(file: File, baseName: String): List<RawLayer> {
        JsonReader(TextFiles.open(file, ctx)).use { r ->
            r.isLenient = true // NaN in properties (Python writes it), several documents in one file
            while (r.peek() == JsonToken.BEGIN_OBJECT) root(r)
        }
        return listOf(RawLayer(name?.trim().orEmpty().ifEmpty { baseName }, crs, features, wgs84ByDefault = true))
    }

    private fun root(r: JsonReader) {
        var geometry: List<ImportedGeometry>? = null
        var properties: List<Pair<String, String?>> = emptyList()
        var type: String? = null
        var coordinates: Any? = null
        var children: List<ImportedGeometry>? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "type" -> type = scalar(r)
                "name" -> name = scalar(r) ?: name
                "crs" -> crs = crs(r)
                "features" -> features(r)
                "geometry" -> geometry = geometry(r, 0)
                "properties" -> properties = properties(r)
                "coordinates" -> coordinates = coordinates(r, 0)
                "geometries" -> children = geometries(r, 0)
                else -> r.skipValue()
            }
        }
        r.endObject()
        when (type) {
            "FeatureCollection", null -> Unit
            "Feature" -> features += rawFeature(ctx, properties, geometry.orEmpty())
            else -> features += rawFeature(ctx, emptyList(), children ?: build(type, coordinates))
        }
    }

    private fun features(r: JsonReader) {
        if (r.peek() != JsonToken.BEGIN_ARRAY) return r.skipValue()
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() != JsonToken.BEGIN_OBJECT) {
                r.skipValue()
                continue
            }
            var geometry: List<ImportedGeometry> = emptyList()
            var properties: List<Pair<String, String?>> = emptyList()
            r.beginObject()
            while (r.hasNext()) {
                when (r.nextName()) {
                    "geometry" -> geometry = geometry(r, 0)
                    "properties" -> properties = properties(r)
                    else -> r.skipValue()
                }
            }
            r.endObject()
            features += rawFeature(ctx, properties, geometry)
        }
        r.endArray()
    }

    private fun geometry(r: JsonReader, depth: Int): List<ImportedGeometry> {
        if (depth > MAX_DEPTH) corrupt("nesting")
        if (r.peek() != JsonToken.BEGIN_OBJECT) {
            r.skipValue()
            return emptyList()
        }
        var type: String? = null
        var coordinates: Any? = null
        var children: List<ImportedGeometry>? = null
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "type" -> type = scalar(r)
                "coordinates" -> coordinates = coordinates(r, 0)
                "geometries" -> children = geometries(r, depth)
                else -> r.skipValue()
            }
        }
        r.endObject()
        return children ?: build(type, coordinates)
    }

    private fun geometries(r: JsonReader, depth: Int): List<ImportedGeometry> {
        if (r.peek() != JsonToken.BEGIN_ARRAY) {
            r.skipValue()
            return emptyList()
        }
        val out = ArrayList<ImportedGeometry>()
        r.beginArray()
        while (r.hasNext()) out += geometry(r, depth + 1)
        r.endArray()
        return out
    }

    /** An [ImportedPoint] for a position, otherwise a list of the same. */
    private fun coordinates(r: JsonReader, depth: Int): Any? {
        if (depth > MAX_DEPTH) corrupt("nesting")
        if (r.peek() != JsonToken.BEGIN_ARRAY) {
            r.skipValue()
            return null
        }
        r.beginArray()
        if (r.hasNext() && r.peek() != JsonToken.BEGIN_ARRAY) {
            val x = number(r)
            val y = if (r.hasNext()) number(r) else Double.NaN
            val z = if (r.hasNext()) number(r) else Double.NaN
            while (r.hasNext()) r.skipValue()
            r.endArray()
            ctx.meter.vertices(1)
            return ImportedPoint(y, x, z.takeIf { it.isFinite() })
        }
        val out = ArrayList<Any>()
        while (r.hasNext()) coordinates(r, depth + 1)?.let { out += it }
        r.endArray()
        return out
    }

    private fun number(r: JsonReader): Double = when (r.peek()) {
        JsonToken.NUMBER, JsonToken.STRING -> r.nextString().toDoubleOrNull() ?: Double.NaN
        else -> {
            r.skipValue()
            Double.NaN
        }
    }

    private fun build(type: String?, c: Any?): List<ImportedGeometry> {
        if (c == null) return emptyList()
        fun line(v: Any?): List<ImportedPoint> {
            val list = v as? List<*> ?: corrupt("coordinates")
            return list.map { it as? ImportedPoint ?: corrupt("coordinates") }
        }

        fun rings(v: Any?): List<List<ImportedPoint>> = (v as? List<*> ?: corrupt("coordinates")).map { line(it) }
        val g = when (type) {
            "Point" -> ImportedGeometry.Points(listOf(c as? ImportedPoint ?: return emptyList()))
            "MultiPoint" -> ImportedGeometry.Points(line(c))
            "LineString" -> ImportedGeometry.Lines(listOf(line(c)))
            "MultiLineString" -> ImportedGeometry.Lines(rings(c))
            "Polygon" -> ImportedGeometry.Polygons(listOf(rings(c)))
            "MultiPolygon" -> ImportedGeometry.Polygons((c as? List<*> ?: corrupt("coordinates")).map { rings(it) })
            else -> {
                ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, type.orEmpty().take(40))
                return emptyList()
            }
        }
        val empty = when (g) {
            is ImportedGeometry.Points -> g.points.isEmpty()
            is ImportedGeometry.Lines -> g.lines.all { it.isEmpty() }
            is ImportedGeometry.Polygons -> g.polygons.all { p -> p.all { it.isEmpty() } }
        }
        return if (empty) emptyList() else listOf(g)
    }

    private fun properties(r: JsonReader): List<Pair<String, String?>> {
        if (r.peek() != JsonToken.BEGIN_OBJECT) {
            r.skipValue()
            return emptyList()
        }
        val out = ArrayList<Pair<String, String?>>()
        r.beginObject()
        while (r.hasNext()) {
            val key = r.nextName().trim().ifEmpty { "field" }
            when (r.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, key)
                    r.skipValue()
                }
                JsonToken.BEGIN_ARRAY -> out += key to list(r, key)
                else -> out += key to scalar(r)
            }
        }
        r.endObject()
        return out
    }

    /** Scalars joined with ", "; a list holding objects or lists has no text form and is left out. */
    private fun list(r: JsonReader, key: String): String? {
        val items = ArrayList<String>()
        var nested = false
        r.beginArray()
        while (r.hasNext()) {
            if (r.peek() == JsonToken.BEGIN_OBJECT || r.peek() == JsonToken.BEGIN_ARRAY) {
                nested = true
                r.skipValue()
            } else {
                scalar(r)?.let { items += it }
            }
        }
        r.endArray()
        if (nested) ctx.warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, key)
        return if (nested) null else items.joinToString(", ")
    }

    private fun scalar(r: JsonReader): String? = when (r.peek()) {
        JsonToken.NUMBER -> FieldTypes.tidyNumber(r.nextString())
        JsonToken.STRING -> r.nextString()
        JsonToken.BOOLEAN -> r.nextBoolean().toString()
        else -> {
            r.skipValue()
            null
        }
    }

    private fun crs(r: JsonReader): CrsWkt.Result {
        if (r.peek() != JsonToken.BEGIN_OBJECT) {
            r.skipValue()
            return CrsWkt.None
        }
        var type: String? = null
        var properties: List<Pair<String, String?>> = emptyList()
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "type" -> type = scalar(r)
                "properties" -> properties = properties(r)
                else -> r.skipValue()
            }
        }
        r.endObject()
        fun property(key: String) = properties.firstOrNull { it.first == key }?.second
        property("name")?.let { return CrsWkt.parseName(it) }
        property("code")?.toIntOrNull()?.let { return CrsWkt.byCode(it) } // {"type":"EPSG","properties":{"code":…}}
        return if (type == null) CrsWkt.None else CrsWkt.Unsupported("crs $type")
    }

    private companion object {
        const val MAX_DEPTH = 8
    }
}
