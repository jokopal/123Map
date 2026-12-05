package app.map123.core.io.imports

import app.map123.core.io.plain
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.CoordinateSource
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.core.model.SyncMeta
import app.map123.core.model.Vertex
import app.map123.core.storage.NewFeature
import app.map123.core.storage.ProjectDb
import java.io.File
import kotlin.math.abs

/** Turns imported layers into ordinary, editable layers of a project (I-06). */
object ProjectImporter {
    /** Field that takes heights of the file: what they refer to is unknown, so they are not vertex heights. */
    const val ELEVATION_FIELD = "elev_file"

    /** Fill of layers made in the app. */
    internal const val FILL_ALPHA = 0x40000000

    /** Replaced by ProjectDb. */
    private val NO_META = SyncMeta("", 0, 0, "")

    /**
     * Adds the layers with the given indices of [result] to [db], all in one transaction or none. Multipart
     * features are split, holes dropped, incomplete geometries kept as far as they go. Returns the warnings of this
     * step only, not those of [result]. Run off the main thread; other writers of the project wait meanwhile.
     *
     * [media] is the file [result] was read from: of a SW Maps archive, the photos, audio and video the chosen layers
     * use are copied to media/swmaps/ and the values point there. Values whose file the archive holds but that could not
     * be copied, or all of them without [media], count as MEDIA_MISSING. Other formats bring no media.
     */
    fun import(
        db: ProjectDb,
        result: ImportResult,
        layers: Set<Int> = result.layers.indices.toSet(),
        defaultColor: Int,
        media: File? = null,
    ): List<ImportWarning> = import(db, result, layers, defaultColor, media, MediaLimits())

    internal fun import(db: ProjectDb, result: ImportResult, layers: Set<Int>, defaultColor: Int, media: File?, limits: MediaLimits): List<ImportWarning> {
        val warnings = Warnings()
        val chosen = result.layers.filterIndexed { i, _ -> i in layers }
        val copied = MediaImport.copy(db, chosen, result, media, limits, warnings)
        try {
            db.transaction { chosen.forEach { layer(db, remap(it, copied.paths), defaultColor, warnings) } }
        } catch (e: Throwable) {
            copied.files.forEach { it.delete() }
            throw e
        }
        return warnings.toList()
    }

    /** Media values that now have a file of the project. */
    private fun remap(layer: ImportedLayer, paths: Map<String, String>): ImportedLayer {
        val keys = layer.fields.filter { it.type.isMedia }.map { it.name }.toSet()
        if (paths.isEmpty() || keys.isEmpty()) return layer
        return layer.copy(
            features = layer.features.map { f ->
                if (keys.none { paths.containsKey(f.attributes[it]) }) f else f.copy(attributes = f.attributes.mapValues { (k, v) -> if (k in keys) paths[v] ?: v else v })
            },
        )
    }

    private fun layer(db: ProjectDb, source: ImportedLayer, defaultColor: Int, warnings: Warnings) {
        val color = (source.color ?: defaultColor) or 0xFF000000.toInt()
        val name = source.name.ifBlank { "Layer" }
        val id = db.addLayer(name, source.geometryType, color, fillColor = (color and 0x00FFFFFF) or FILL_ALPHA).meta.uuid
        val fields = LinkedHashMap<String, AttributeField>()
        for (f in source.fields) if (f.name !in fields) fields[f.name] = db.addField(id, f.name.ifBlank { "field" }, f.type, f.choices)
        val elevation = fields.values.firstOrNull { it.name.equals(ELEVATION_FIELD, ignoreCase = true) }
            ?: if (source.features.any { hasHeight(it) }) db.addField(id, ELEVATION_FIELD, AttributeType.NUMERIC) else null
        val now = System.currentTimeMillis()
        db.addFeatures(id, source.features.asSequence().flatMap { features(it, fields, elevation, now, warnings) })
    }

    private fun features(
        f: ImportedFeature, fields: Map<String, AttributeField>, elevation: AttributeField?, now: Long, warnings: Warnings,
    ): List<NewFeature> {
        val parts = parts(f, warnings)
        if (parts.size > 1) warnings.add(ImportWarningKind.PARTS_SPLIT)
        val values = HashMap<String, String>()
        for ((key, value) in f.attributes) if (value.isNotEmpty()) fields[key]?.let { values[it.meta.uuid] = value }
        var heightsLost = false
        val out = parts.map { part ->
            val points = part.filter { it.lat.isFinite() && it.lon.isFinite() && abs(it.lat) <= 90 && abs(it.lon) <= 180 }
            warnings.add(ImportWarningKind.COORDINATES_OUT_OF_RANGE, part.size - points.size)
            val heights = points.mapNotNull { p -> p.height?.takeIf { it.isFinite() } }
            val shared = heights.firstOrNull()?.takeIf { h -> heights.size == points.size && heights.all { it == h } }
            if (heights.isNotEmpty() && shared == null) heightsLost = true
            val all = if (shared != null && elevation != null && elevation.meta.uuid !in values) {
                values + (elevation.meta.uuid to plain(shared).orEmpty())
            } else {
                values
            }
            NewFeature(f.name, f.remarks, points.map { vertex(it, now) }, all)
        }
        if (heightsLost) warnings.add(ImportWarningKind.UNSUPPORTED_CONTENT, 1, ELEVATION_FIELD)
        return out
    }

    /** Vertices per project feature; one empty part for a feature without any. */
    private fun parts(f: ImportedFeature, warnings: Warnings): List<List<ImportedPoint>> {
        val parts: List<List<ImportedPoint>> = when (val g = f.geometry) {
            null -> emptyList()
            is ImportedGeometry.Points -> g.points.map { listOf(it) }
            is ImportedGeometry.Lines -> g.lines
            is ImportedGeometry.Polygons -> {
                if (g.polygons.any { it.size > 1 }) warnings.add(ImportWarningKind.HOLES_DROPPED)
                g.polygons.mapNotNull { it.firstOrNull() }
            }
        }
        return parts.filter { it.isNotEmpty() }.ifEmpty { listOf(emptyList()) }
    }

    private fun hasHeight(f: ImportedFeature): Boolean {
        fun any(points: List<ImportedPoint>) = points.any { it.height != null }
        return when (val g = f.geometry) {
            null -> false
            is ImportedGeometry.Points -> any(g.points)
            is ImportedGeometry.Lines -> g.lines.any { any(it) }
            is ImportedGeometry.Polygons -> g.polygons.any { p -> p.firstOrNull()?.let { any(it) } == true }
        }
    }

    private fun vertex(p: ImportedPoint, now: Long) = Vertex(
        meta = NO_META, featureUuid = "", seq = -1, lat = p.lat, lon = p.lon,
        ellipsoidHeight = null, geoidSeparation = null, orthoHeight = null, heightSource = HeightSource.NONE,
        speed = null, bearing = null, time = now, startTime = null, accuracyH = null, accuracyV = null,
        fixQuality = FixQuality.MANUAL, antennaHeight = 0.0, satellites = null, hdop = null, pdop = null,
        source = CoordinateSource.MANUAL,
    )
}
