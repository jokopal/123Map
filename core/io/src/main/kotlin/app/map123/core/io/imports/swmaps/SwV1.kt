package app.map123.core.io.imports.swmaps

import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.model.GeometryType

/** `.swmaps` projects and templates below version 100: layers are known by name, features by number. */
internal class SwV1(db: SwDb, out: SwAssembler, limits: SwLimits) : SwVersion(db, out, limits) {
    /** [layer] as declared, plus one layer per other kind of geometry found in it; all share the fields. */
    private class Entry(val layer: SwLayer, val colors: Map<GeometryType, Int?>) {
        val byGeometry = hashMapOf(layer.geometry to layer)
        val fields = HashMap<String, Int>()
        val features = HashMap<Long, MutableList<SwFeature>>()
    }

    private val byName = HashMap<String, Entry>()
    private val dropped = HashSet<Pair<String?, Long>>()

    override fun read() {
        readLayers()
        report("project_attributes", "attr", "project attributes")
        report("layers", "name", "external layers")
        report("shp_style", "layername", "styles by value")
        if (db.has("points") || db.has("polylines") || db.has("polyline_points")) readContent() // else a template
    }

    private fun readLayers() {
        db.require("data_layers", "name", "data_type")
        db.require("attribute_fields", "item_layer", "field", "data_type")
        scanDefinitions("data_layers", "name", "data_type", "point_color", "line_color") { r ->
            val name = r.text("name").orEmpty()
            val type = out.geometryType(r.text("data_type"))
            val line = SwAssembler.color(r.long("line_color"))
            val colors = mapOf(GeometryType.POINT to SwAssembler.color(r.long("point_color")), GeometryType.LINE to line, GeometryType.POLYGON to line)
            byName.putIfAbsent(name, Entry(out.addLayer(name, type, colors[type]), colors))
        }
        scanDefinitions("attribute_fields", "item_layer", "field", "data_type", "field_choices") { r ->
            val entry = byName[r.text("item_layer")]
            if (entry == null) {
                out.lost("fields without a layer")
            } else {
                val name = r.text("field").orEmpty()
                entry.fields.putIfAbsent(name, entry.layer.fields.size)
                entry.layer.fields += out.field(name, r.text("data_type"), r.text("field_choices"))
            }
        }
    }

    private fun readContent() {
        db.require("points", "id", "lat", "lon", "layer")
        db.require("polylines", "id", "layer", "closed")
        db.require("polyline_points", "line_id", "seq", "lat", "lon")
        db.require("attribute_data", "item_id", "field", "value", "item_layer")
        db.scan("points", listOf("id", "lat", "lon", "elv", "layer", "description") + SwMeta.columns, limits.features) { r ->
            feature(r, GeometryType.POINT, r.text("id"))?.let { out.addVertex(it, r) }
        }
        val lines = HashMap<Long, SwFeature?>()
        db.scan("polylines", listOf("id", "name", "layer", "description", "closed"), limits.features) { r ->
            val type = if ((r.long("closed") ?: 0L) != 0L) GeometryType.POLYGON else GeometryType.LINE
            lines[r.long("id") ?: return@scan] = feature(r, type, r.text("name"))
        }
        readVertices("polyline_points", lines)
        readValues()
        readVertices("track_points", readTracks { it.text("id") }.mapKeys { it.key.toLong() })
        readPhotos { f, r -> out.addVertex(f, r) }
    }

    /** Null, and counted, when the layer does not exist. */
    private fun feature(r: SwDb.Row, type: GeometryType, name: String?): SwFeature? {
        val id = r.long("id")
        val layerName = r.text("layer")
        val entry = byName[layerName]
        if (entry == null) {
            out.lost("features without a layer")
            id?.let { dropped += layerName to it }
            return null
        }
        val layer = entry.byGeometry.getOrPut(type) {
            out.addLayer(out.uniqueLayerName("${entry.layer.name} ($type)"), type, entry.colors[type], entry.layer.fields)
        }
        val f = out.addFeature(layer, name, r.text("description"))
        if (id != null) {
            val same = entry.features.getOrPut(id) { ArrayList(1) }
            same += f
            // Points and polylines are numbered separately but share the attribute table.
            if (same.size == 2) out.lost("features of a layer that share a number: their attributes cannot be told apart")
        }
        return f
    }

    /** A null owner was dropped and counted already. */
    private fun readVertices(table: String, owners: Map<Long, SwFeature?>) {
        db.scan(table, listOf("line_id", "seq", "lat", "lon", "elv") + SwMeta.columns, limits.vertices) { r ->
            val id = r.long("line_id")
            val f = owners[id]
            if (f != null) out.addVertex(f, r) else if (id == null || id !in owners) out.lost("vertices without a feature")
        }
    }

    private fun readValues() {
        db.scan("attribute_data", listOf("item_id", "field", "value", "item_layer"), limits.values) { r ->
            val value = r.text("value").orEmpty()
            val id = r.long("item_id")
            val layerName = r.text("item_layer")
            if (value.isEmpty() && !r.isBlob("value") || id != null && (layerName to id) in dropped) return@scan
            val entry = byName[layerName]
            val field = entry?.fields?.get(r.text("field").orEmpty())
            val features = entry?.features?.get(id).orEmpty()
            if (field == null || features.isEmpty() || value.isEmpty()) out.warn(ImportWarningKind.UNSUPPORTED_CONTENT, 1, SwAssembler.LOST_VALUES)
            else features.forEach { out.addValue(it, field, value) }
        }
    }
}
