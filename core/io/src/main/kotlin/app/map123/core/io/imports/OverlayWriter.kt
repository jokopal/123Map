package app.map123.core.io.imports

import app.map123.core.io.GeoJsonWriter
import app.map123.core.io.plain
import app.map123.core.io.uniqueIn
import app.map123.core.model.AttributeType
import java.io.File
import java.io.IOException
import java.io.Writer

/** Writes an imported layer as GeoJSON (RFC 7946, WGS84) for display as an overlay: holes and multiparts stay whole. */
object OverlayWriter {
    /** Parts that are no valid geometry (lines under 2, rings under 3 vertices) are left out; nothing left gives null. */
    fun write(layer: ImportedLayer, out: File) {
        val tmp = File(out.path + ".tmp")
        try {
            tmp.bufferedWriter().use { w -> write(layer, w) }
            if (!tmp.renameTo(out)) {
                out.delete()
                if (!tmp.renameTo(out)) throw IOException("cannot write $out")
            }
        } finally {
            tmp.delete()
        }
    }

    private fun write(layer: ImportedLayer, w: Writer) {
        val numeric = layer.fields.filter { it.type == AttributeType.NUMERIC }.map { it.name }.toSet()
        w.write("{\"type\":\"FeatureCollection\",\"name\":${GeoJsonWriter.json(layer.name)},\"features\":[")
        layer.features.forEachIndexed { i, f ->
            w.write(if (i > 0) ",\n" else "\n")
            w.write("{\"type\":\"Feature\",\"geometry\":")
            geometry(f.geometry, w)
            w.write(",\"properties\":{")
            val values = ArrayList<Pair<String, Any>>()
            if (f.name.isNotEmpty()) values += "name" to f.name
            if (f.remarks.isNotEmpty()) values += "remarks" to f.remarks
            for ((key, value) in f.attributes) {
                val number = if (key in numeric && FieldTypes.isNumber(value, strict = false)) value.trim().toDouble() else null
                values += key to (number ?: value)
            }
            val used = mutableSetOf<String>()
            w.write(values.joinToString(",") { (k, v) -> GeoJsonWriter.json(uniqueIn(k, used)) + ":" + GeoJsonWriter.json(v) })
            w.write("}}")
        }
        w.write("\n]}\n")
    }

    private fun geometry(g: ImportedGeometry?, w: Writer) {
        when (g) {
            null -> w.write("null")
            is ImportedGeometry.Points -> parts(w, "Point", g.points.filter { finite(it) }) { position(w, it) }
            is ImportedGeometry.Lines -> parts(w, "LineString", g.lines.filter { l -> l.size >= 2 && l.all { finite(it) } }) { positions(w, it) }
            is ImportedGeometry.Polygons -> {
                val polygons = g.polygons.map { rings -> rings.map { open(it) } }
                    .filter { it.isNotEmpty() && valid(it[0]) }
                    .map { rings ->
                        val holes = rings.drop(1).filter { valid(it) }.map { oriented(it, counterclockwise = false) }
                        listOf(oriented(rings[0], counterclockwise = true)) + holes
                    }
                parts(w, "Polygon", polygons) { rings -> list(w, rings) { positions(w, it + it.first()) } }
            }
        }
    }

    private fun finite(p: ImportedPoint) = p.lat.isFinite() && p.lon.isFinite()

    private fun valid(ring: List<ImportedPoint>) = ring.size >= 3 && ring.all { finite(it) }

    private fun open(ring: List<ImportedPoint>): List<ImportedPoint> {
        var end = ring.size
        while (end > 1 && ring[end - 1].lat == ring[0].lat && ring[end - 1].lon == ring[0].lon) end--
        return if (end == ring.size) ring else ring.subList(0, end)
    }

    private fun oriented(ring: List<ImportedPoint>, counterclockwise: Boolean) =
        if ((Rings.signedArea(ring) >= 0) == counterclockwise) ring else ring.asReversed()

    private fun <T> parts(w: Writer, type: String, items: List<T>, write: (T) -> Unit) {
        if (items.isEmpty()) return w.write("null")
        w.write("{\"type\":\"${if (items.size > 1) "Multi" else ""}$type\",\"coordinates\":")
        if (items.size > 1) list(w, items, write) else write(items[0])
        w.write("}")
    }

    private fun <T> list(w: Writer, items: List<T>, write: (T) -> Unit) {
        w.write("[")
        items.forEachIndexed { i, item ->
            if (i > 0) w.write(",")
            write(item)
        }
        w.write("]")
    }

    private fun positions(w: Writer, points: List<ImportedPoint>) = list(w, points) { position(w, it) }

    private fun position(w: Writer, p: ImportedPoint) {
        w.write("[${plain(p.lon)},${plain(p.lat)}")
        p.height?.let { plain(it) }?.let { w.write(",$it") }
        w.write("]")
    }
}
