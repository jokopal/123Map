package app.map123.core.io.imports.swmaps

import app.map123.core.io.imports.ImportWarningKind
import app.map123.core.io.imports.ImportedProjectAttribute
import app.map123.core.model.AttributeType
import app.map123.core.model.GeometryType
import app.map123.core.model.ProjectAttributeType

/** Parts both versions have in common: tracks, photo points and what cannot be imported. */
internal abstract class SwVersion(protected val db: SwDb, protected val out: SwAssembler, protected val limits: SwLimits) {
    abstract fun read()

    protected fun scanDefinitions(table: String, vararg columns: String, onRow: (SwDb.Row) -> Unit) =
        db.scan(table, columns.toList(), limits.definitions, onRow)

    /** Reports the names in a table whose content has no place in the import model. */
    protected fun report(table: String, nameColumn: String, what: String) {
        val names = ArrayList<String>()
        scanDefinitions(table, nameColumn) { names += it.text(nameColumn).orEmpty() }
        out.lost(names, what)
    }

    /** Projects have no place for them, so they are reported as well; templates take them. */
    protected fun readProjectAttributes() {
        report("project_attributes", "attr", PROJECT_ATTRIBUTES)
        scanDefinitions("project_attributes", "attr", "data_type", "field_choices", "required_field", "field_length") { r ->
            val name = r.text("attr")?.trim().orEmpty()
            if (name.isNotEmpty()) {
                val type = ProjectAttributeType.entries.find { it.name == r.text("data_type")?.trim()?.uppercase() } ?: ProjectAttributeType.TEXT
                out.projectAttributes += ImportedProjectAttribute(
                    name, type, r.text("field_choices").orEmpty().split("||").filter { it.isNotEmpty() },
                    r.long("required_field") == 1L, (r.long("field_length") ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                )
            }
        }
    }

    protected fun readTracks(key: (SwDb.Row) -> String?): Map<String, SwFeature> {
        class Track(val key: String?, val name: String?, val remarks: String?, val color: Int?)
        val tracks = ArrayList<Track>()
        db.scan("tracks", listOf("id", "uuid", "name", "color", "description"), limits.features) { r ->
            tracks += Track(key(r), r.text("name"), r.text("description"), SwAssembler.color(r.long("color")))
        }
        if (tracks.isEmpty()) return emptyMap()
        val colors = tracks.mapTo(HashSet()) { it.color }
        if (colors.size > 1) out.warn(ImportWarningKind.UNSUPPORTED_CONTENT, tracks.size, "track colours")
        val layer = out.addLayer(out.uniqueLayerName("Tracks"), GeometryType.LINE, colors.singleOrNull())
        val byKey = HashMap<String, SwFeature>()
        for (t in tracks) {
            val f = out.addFeature(layer, t.name, t.remarks)
            t.key?.let { byKey.putIfAbsent(it, f) }
        }
        return byKey
    }

    /** SwMapsLib's reader and writer disagree on the version 1 columns; both are accepted. */
    protected fun readPhotos(onPhoto: (SwFeature, SwDb.Row) -> Unit) {
        var layer: SwLayer? = null
        db.scan("photos", listOf("uuid", "remarks", "description", "photo_path", "filename", "lat", "lon", "elv"), limits.features) { r ->
            val l = layer ?: out.addLayer(
                out.uniqueLayerName("Photo points"), GeometryType.POINT, null, mutableListOf(SwField("photo", AttributeType.PHOTO, emptyList())),
            ).also { layer = it }
            val f = out.addFeature(l, "", r.text("remarks") ?: r.text("description"))
            (r.text("photo_path") ?: r.text("filename"))?.takeIf { it.isNotBlank() }?.let { out.addValue(f, 0, it) }
            onPhoto(f, r)
        }
    }
}

/** Start of the warning about project attributes. */
internal const val PROJECT_ATTRIBUTES = "project attributes"

/** `.swm2` projects and templates of version 100 and later. */
internal class SwV2(db: SwDb, out: SwAssembler, limits: SwLimits) : SwVersion(db, out, limits) {
    private val byUuid = HashMap<String, SwLayer>()
    private val byName = HashMap<String, SwLayer>()
    private val fields = HashMap<String, Pair<SwLayer, Int>>()

    override fun read() {
        readLayers()
        readProjectAttributes()
        scanDefinitions("template_info", "attr", "value") { r ->
            when (r.text("attr")) {
                "template_name" -> out.templateName = r.text("value").orEmpty()
                "template_author" -> out.templateAuthor = r.text("value").orEmpty()
            }
        }
        report("external_layers", "name", "external layers")
        report("layer_style", "layer_id", "styles by value")
        if (db.has("features") || db.has("points") || db.has("attribute_values")) readContent() // else a template
    }

    private fun readLayers() {
        db.require("feature_layers", "uuid", "name", "geom_type")
        db.require("attribute_fields", "uuid", "layer_id", "field_name", "data_type")
        var grouped = 0
        scanDefinitions("feature_layers", "uuid", "name", "geom_type", "color", "group_name") { r ->
            val name = r.text("name").orEmpty()
            val layer = out.addLayer(name, out.geometryType(r.text("geom_type")), SwAssembler.color(r.long("color")))
            r.text("uuid")?.let { byUuid.putIfAbsent(it, layer) }
            byName.putIfAbsent(name, layer)
            if (!r.text("group_name").isNullOrBlank()) grouped++
        }
        out.warn(ImportWarningKind.UNSUPPORTED_CONTENT, grouped, "layer groups")
        out.warn(ImportWarningKind.UNSUPPORTED_CONTENT, db.countNotNull("feature_layers", "png_symbol"), "icons")
        scanDefinitions("attribute_fields", "uuid", "layer_id", "field_name", "data_type", "field_choices") { r ->
            val uuid = r.text("uuid") ?: return@scanDefinitions
            if (uuid in fields) return@scanDefinitions
            val owner = r.text("layer_id")
            // Templates and projects converted by SwMapsLib hold the layer's name here.
            val layer = byUuid[owner] ?: byName[owner]
            if (layer == null) {
                out.lost("fields without a layer")
                return@scanDefinitions
            }
            fields[uuid] = layer to layer.fields.size
            layer.fields += out.field(r.text("field_name"), r.text("data_type"), r.text("field_choices"))
        }
    }

    private fun readContent() {
        db.require("features", "uuid", "layer_id")
        db.require("points", "fid", "seq", "lat", "lon")
        db.require("attribute_values", "item_id", "field_id", "value")
        val owners = HashMap<String, SwFeature>()
        val dropped = HashSet<String>()
        db.scan("features", listOf("uuid", "layer_id", "name", "remarks"), limits.features) { r ->
            val uuid = r.text("uuid")
            val layer = byUuid[r.text("layer_id")] ?: byName[r.text("layer_id")]
            if (layer == null) {
                out.lost("features without a layer")
                uuid?.let { dropped += it }
            } else {
                val f = out.addFeature(layer, r.text("name"), r.text("remarks"))
                uuid?.let { owners.putIfAbsent(it, f) }
            }
        }
        val featureIds = HashMap(owners)
        for ((k, f) in readTracks { it.text("uuid") }) owners.putIfAbsent(k, f)
        readPhotos { f, r -> r.text("uuid")?.let { owners.putIfAbsent(it, f) } }
        db.scan("points", listOf("fid", "seq", "lat", "lon", "elv") + SwMeta.columns, limits.vertices) { r ->
            val fid = r.text("fid")
            val f = owners[fid]
            if (f != null) out.addVertex(f, r) else if (fid !in dropped) out.lost("vertices without a feature")
        }
        db.scan("attribute_values", listOf("item_id", "field_id", "value"), limits.values) { r ->
            val value = r.text("value").orEmpty()
            val item = r.text("item_id")
            if (value.isEmpty() && !r.isBlob("value") || item in dropped) return@scan
            val f = featureIds[item]
            val field = fields[r.text("field_id")]
            if (f == null || field == null || field.first !== f.layer || value.isEmpty()) out.lost(SwAssembler.LOST_VALUES) else out.addValue(f, field.second, value)
        }
    }
}
