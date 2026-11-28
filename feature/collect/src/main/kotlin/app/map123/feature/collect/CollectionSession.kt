package app.map123.feature.collect

import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.Vertex
import app.map123.core.storage.ProjectDb

/**
 * Collection and editing on one open project (C-01..C-06). Every call writes through [ProjectDb] at once (one
 * transaction each, so nothing waits for a "save"), and records how to reverse itself for [undo].
 *
 * Points are created complete by [addPoint]. Lines and polygons are built with [startFeature], [addVertex] (GNSS,
 * streamed or tapped) and [finishFeature] or [cancelFeature]. Only one line/polygon is open at a time.
 * Call from one thread (e.g. the main thread or one coroutine).
 */
class CollectionSession(
    private val db: ProjectDb,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private sealed interface Undo {
        data class RemoveFeature(val layer: String, val feature: String, val wasOpen: Boolean) : Undo
        data class RestoreFeature(val layer: String, val feature: String, val reopen: Boolean) : Undo
        data class RemoveVertex(val layer: String, val feature: String, val vertex: String) : Undo
        data class RestoreVertex(val layer: String, val feature: String, val vertex: String) : Undo
        data class PutVertexBack(val layer: String, val feature: String, val old: Vertex) : Undo
        data class Reopen(val layer: String, val feature: String) : Undo
        data class Attribute(val layer: String, val feature: String, val field: String, val old: String) : Undo
    }

    private val history = ArrayDeque<Undo>()
    private var open: Pair<String, String>? = null // layer uuid, feature uuid
    private var openCache: Feature? = null

    /**
     * The line/polygon being collected, with its current vertices (name and attributes as when it was opened);
     * null when none is open.
     */
    val openFeature: Feature?
        get() {
            val (layer, feature) = open ?: return null
            val f = openCache?.takeIf { it.meta.uuid == feature } ?: db.feature(layer, feature).also { openCache = it } ?: return null
            return f.copy(vertices = db.vertices(feature))
        }

    val canUndo: Boolean get() = history.isNotEmpty()

    /** Creates a point feature at [vertex] (C-01, C-02 result, or C-04 tap). */
    fun addPoint(layerUuid: String, vertex: Vertex, name: String = ""): Feature {
        require(geometryOf(layerUuid) == GeometryType.POINT) { "layer $layerUuid is not a point layer" }
        val f = db.newFeature(layerUuid, name)
        val stored = db.appendVertex(layerUuid, f.meta.uuid, vertex)
        push(Undo.RemoveFeature(layerUuid, f.meta.uuid, wasOpen = false))
        return f.copy(vertices = listOf(stored))
    }

    /** Opens a new line or polygon in [layerUuid]; vertices follow with [addVertex]. */
    fun startFeature(layerUuid: String, name: String = ""): Feature {
        check(open == null) { "finish or cancel the open feature first" }
        require(geometryOf(layerUuid) != GeometryType.POINT) { "use addPoint for point layers" }
        val f = db.newFeature(layerUuid, name)
        open = layerUuid to f.meta.uuid
        openCache = f
        push(Undo.RemoveFeature(layerUuid, f.meta.uuid, wasOpen = true))
        return f
    }

    /** Appends a vertex to the open feature (C-03 manual, streamed, or C-04 tapped). */
    fun addVertex(vertex: Vertex): Vertex {
        val (layer, feature) = checkNotNull(open) { "no open feature" }
        val stored = db.appendVertex(layer, feature, vertex)
        push(Undo.RemoveVertex(layer, feature, stored.meta.uuid))
        return stored
    }

    /** Closes the open feature and returns it; check [Feature.isGeometryComplete] before showing the form. */
    fun finishFeature(): Feature {
        val (layer, feature) = checkNotNull(open) { "no open feature" }
        open = null
        push(Undo.Reopen(layer, feature))
        return checkNotNull(db.feature(layer, feature))
    }

    /** Discards the open feature (soft delete, undoable). */
    fun cancelFeature() {
        val (layer, feature) = checkNotNull(open) { "no open feature" }
        db.deleteFeature(layer, feature)
        open = null
        push(Undo.RestoreFeature(layer, feature, reopen = true))
    }

    // ---- editing existing features (C-06) ----

    /** Moves a vertex to a map position. The moved vertex becomes manual: its GNSS metadata no longer applies. */
    fun moveVertex(layerUuid: String, featureUuid: String, vertexUuid: String, lat: Double, lon: Double): Vertex {
        val old = db.vertices(featureUuid).first { it.meta.uuid == vertexUuid }
        val stored = db.updateVertex(layerUuid, featureUuid, vertexUuid, Vertices.manual(lat, lon, clock()))
        push(Undo.PutVertexBack(layerUuid, featureUuid, old))
        return stored
    }

    /** Inserts a vertex so it becomes live vertex number [index] of the feature. */
    fun insertVertex(layerUuid: String, featureUuid: String, index: Int, vertex: Vertex): Vertex {
        val stored = db.insertVertex(layerUuid, featureUuid, index, vertex)
        push(Undo.RemoveVertex(layerUuid, featureUuid, stored.meta.uuid))
        return stored
    }

    fun deleteVertex(layerUuid: String, featureUuid: String, vertexUuid: String) {
        db.deleteVertex(layerUuid, featureUuid, vertexUuid)
        push(Undo.RestoreVertex(layerUuid, featureUuid, vertexUuid))
    }

    fun deleteFeature(layerUuid: String, featureUuid: String) {
        val wasOpen = open == (layerUuid to featureUuid)
        db.deleteFeature(layerUuid, featureUuid)
        if (wasOpen) open = null
        push(Undo.RestoreFeature(layerUuid, featureUuid, reopen = wasOpen))
    }

    fun setAttribute(layerUuid: String, featureUuid: String, fieldUuid: String, value: String) {
        val old = db.feature(layerUuid, featureUuid)?.attributes?.firstOrNull { it.fieldUuid == fieldUuid }?.value ?: ""
        db.setAttribute(layerUuid, featureUuid, fieldUuid, value)
        push(Undo.Attribute(layerUuid, featureUuid, fieldUuid, old))
    }

    /** Reverses the most recent action; false when there is nothing to undo. */
    fun undo(): Boolean {
        val action = history.removeLastOrNull() ?: return false
        when (action) {
            is Undo.RemoveFeature -> {
                db.deleteFeature(action.layer, action.feature)
                if (action.wasOpen && open == (action.layer to action.feature)) open = null
            }
            is Undo.RestoreFeature -> {
                db.restoreFeature(action.layer, action.feature)
                if (action.reopen && open == null) open = action.layer to action.feature
            }
            is Undo.RemoveVertex -> db.deleteVertex(action.layer, action.feature, action.vertex)
            is Undo.RestoreVertex -> db.restoreVertex(action.layer, action.feature, action.vertex)
            is Undo.PutVertexBack -> db.updateVertex(action.layer, action.feature, action.old.meta.uuid, action.old)
            is Undo.Reopen -> if (open == null) open = action.layer to action.feature
            is Undo.Attribute -> db.setAttribute(action.layer, action.feature, action.field, action.old)
        }
        return true
    }

    private fun push(action: Undo) {
        history.addLast(action)
        if (history.size > MAX_UNDO) history.removeFirst()
    }

    private fun geometryOf(layerUuid: String): GeometryType =
        requireNotNull(db.layers().firstOrNull { it.meta.uuid == layerUuid }) { "unknown layer $layerUuid" }.geometryType

    private companion object {
        const val MAX_UNDO = 50
    }
}
