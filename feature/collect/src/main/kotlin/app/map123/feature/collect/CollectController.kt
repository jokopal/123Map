package app.map123.feature.collect

import app.map123.core.model.PhotoPoint
import android.content.SharedPreferences
import android.util.Log
import app.map123.core.model.AttributeField
import app.map123.core.model.AttributeType
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.ProjectAttribute
import app.map123.core.model.Track
import app.map123.core.model.Vertex
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectStore
import app.map123.core.storage.ProjectSummary
import app.map123.core.storage.ProjectTooNewException
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FeatureRef(val layer: String, val feature: String)

data class NewField(val name: String, val type: AttributeType, val choices: List<String> = emptyList())

/** Changes to the fields of an existing layer. */
data class FieldEdits(val added: List<NewField> = emptyList(), val changed: List<AttributeField> = emptyList(), val deleted: List<String> = emptyList())

data class NewLayer(val name: String, val type: GeometryType, val color: Int, val fields: List<NewField> = emptyList())

enum class CollectMessage { NO_POSITION, FIX_TOO_LOW, INCOMPLETE_GEOMETRY, SAVE_FAILED, PROJECT_TOO_NEW, TRACK_RECORDING, FINISH_FIRST }

sealed interface CollectEvent {
    /** A feature was just completed: show its attribute form (C-05). */
    data class OpenForm(val ref: FeatureRef) : CollectEvent

    data class Message(val message: CollectMessage) : CollectEvent
}

/** What became of an import into the open project. */
sealed interface ImportOutcome<out T> {
    data class Done<T>(val value: T) : ImportOutcome<T>

    data class Refused(val message: CollectMessage) : ImportOutcome<Nothing>

    data object NoProject : ImportOutcome<Nothing>
}

data class CollectState(
    val projectUuid: String? = null,
    val projectName: String = "",
    val layers: List<Layer> = emptyList(),
    val fields: Map<String, List<AttributeField>> = emptyMap(),
    val features: Map<String, List<Feature>> = emptyMap(),
    val tracks: List<Track> = emptyList(),
    val activeLayerUuid: String? = null,
    /** The line or polygon being collected. */
    val open: Feature? = null,
    val canUndo: Boolean = false,
    val averaging: AveragingProgress? = null,
    val streaming: Boolean = false,
    /** Track being recorded right now, in order. */
    val liveTrack: List<LatLon> = emptyList(),
    val projects: List<ProjectSummary> = emptyList(),
    /** Filled in once per project (P-04). */
    val attributes: List<ProjectAttribute> = emptyList(),
    /** Geotagged photos of the project (C-09). */
    val photos: List<PhotoPoint> = emptyList(),
) {
    val activeLayer: Layer? get() = layers.firstOrNull { it.meta.uuid == activeLayerUuid }

    fun feature(ref: FeatureRef): Feature? =
        open?.takeIf { it.meta.uuid == ref.feature } ?: features[ref.layer]?.firstOrNull { it.meta.uuid == ref.feature }
}

/**
 * The open project and everything the collection UI does to it. Database work runs on [dispatcher], which must be
 * single-threaded, so writes keep the order in which the user made them; [state] is updated after each write.
 * Lives as long as the process, so an open line survives rotation.
 */
class CollectController(
    private val store: ProjectStore,
    private val positions: Flow<PositionState>,
    private val latest: () -> PositionState,
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(CollectState())
    val state: StateFlow<CollectState> = _state.asStateFlow()

    private val _settings = MutableStateFlow(CollectSettings.load(prefs))
    val settings: StateFlow<CollectSettings> = _settings.asStateFlow()

    private val _events = Channel<CollectEvent>(Channel.BUFFERED)
    val events: Flow<CollectEvent> = _events.receiveAsFlow()

    private val lock = Any()
    private var handle: ProjectDb? = null
    private var session: CollectionSession? = null

    // Touched on the main thread and on [dispatcher].
    @Volatile private var averager: PointAverager? = null
    @Volatile private var averagingJob: Job? = null
    @Volatile private var streamJob: Job? = null

    init {
        scope.launch {
            var recording: String? = null
            var count = 0
            TrackRecordingService.state.collect { s ->
                val here = s.last
                val uuid = s.trackUuid
                if (s.recording && uuid != null) {
                    if (uuid != recording) {
                        recording = uuid
                        count = s.vertices
                        work { db -> loadLiveTrack(db, uuid) }
                    } else if (s.vertices > count && here != null) {
                        count = s.vertices
                        work { _ -> _state.update { it.copy(liveTrack = it.liveTrack + here) } }
                    }
                } else if (recording != null) {
                    recording = null
                    work { db -> _state.update { it.copy(tracks = db.tracks(), liveTrack = emptyList()) } }
                }
            }
        }
    }

    // ---- projects ----

    /** The open project, opening the last used one if needed. Blocking; for the track service and [restore]. */
    fun currentDb(): ProjectDb? = synchronized(lock) {
        handle ?: prefs.getString(KEY_PROJECT, null)?.let { uuid ->
            runCatching { store.open(uuid) }
                .onFailure { Log.w(TAG, "last project not opened", it) }
                .getOrNull()?.also { handle = it; session = CollectionSession(it, clock) }
        }
    }

    /** Opens the last used project at app start. */
    fun restore() = background { if (currentDb() != null) reload() }

    fun refreshProjects() = background { _state.update { it.copy(projects = store.list()) } }

    fun createProject(name: String, layers: List<NewLayer> = emptyList()) =
        createProject { s -> s.create(name).also { db -> layers.forEach { db.add(it) } } }

    /** Opens the project that [make] creates, e.g. from a template. */
    fun createProject(make: (ProjectStore) -> ProjectDb) = background {
        if (!canSwitch()) return@background
        use(make(store))
        _state.update { it.copy(projects = store.list()) }
    }

    /** Work on stored projects (duplicate, back up, restore, templates), in order with all writes; the list is refreshed. */
    suspend fun <T> onStore(block: (ProjectStore, open: ProjectDb?) -> T): Result<T> = withContext(dispatcher) {
        runCatching { block(store, handle) }
            .onFailure { if (it is CancellationException) throw it; Log.e(TAG, "project work failed", it) }
            .also { _state.update { s -> s.copy(projects = store.list()) } }
    }

    fun saveAttributes(list: List<ProjectAttribute>) = work { db ->
        db.saveProjectAttributes(list)
        reload()
    }

    fun openProject(uuid: String) = background {
        if (uuid == _state.value.projectUuid || !canSwitch()) return@background
        use(store.open(uuid))
    }

    fun renameProject(name: String) = work { db ->
        db.updateProject(name.trim(), db.project.description)
        _state.update { it.copy(projectName = db.project.name, projects = store.list()) }
    }

    fun deleteProject(uuid: String) = background {
        if (uuid == _state.value.projectUuid) {
            if (!canSwitch()) return@background
            use(null)
        }
        store.delete(uuid)
        _state.update { it.copy(projects = store.list()) }
    }

    private fun canSwitch(): Boolean = blocker()?.let { tell(it); false } ?: true

    /** Why the project cannot be switched or imported into right now. */
    private fun blocker(): CollectMessage? = when {
        TrackRecordingService.state.value.recording -> CollectMessage.TRACK_RECORDING
        session?.openFeature != null -> CollectMessage.FINISH_FIRST
        else -> null
    }

    private fun use(db: ProjectDb?) {
        stopJobs()
        synchronized(lock) {
            handle?.close()
            handle = db
            session = db?.let { CollectionSession(it, clock) }
        }
        prefs.edit().putString(KEY_PROJECT, db?.project?.meta?.uuid).apply()
        _state.value = CollectState(projects = _state.value.projects)
        if (db != null) reload()
    }

    // ---- layers ----

    fun addLayer(layer: NewLayer) = work { db ->
        val added = db.add(layer)
        reload()
        if (session?.openFeature == null) activate(added.meta.uuid)
    }

    fun updateLayer(layer: Layer, edits: FieldEdits = FieldEdits()) = work { db ->
        db.transaction {
            db.updateLayer(layer)
            edits.changed.forEach { db.updateField(it) }
            edits.added.forEach { db.addField(layer.meta.uuid, it.name, it.type, it.choices) }
            edits.deleted.forEach { db.deleteField(layer.meta.uuid, it) }
        }
        reload()
    }

    /**
     * Runs [write] (which must be all or nothing) on the open project, in order with all other writes, and reloads.
     * The refusal is returned rather than sent as an event: the import dialog that covers the screen shows it.
     */
    suspend fun <T> importLayers(write: (ProjectDb) -> T): ImportOutcome<T> = withContext(dispatcher) {
        val db = handle ?: return@withContext ImportOutcome.NoProject
        blocker()?.let { return@withContext ImportOutcome.Refused(it) }
        try {
            val result = write(db)
            reload()
            ImportOutcome.Done(result)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "import failed", e)
            ImportOutcome.Refused(CollectMessage.SAVE_FAILED)
        }
    }

    /** Moves a layer one step towards the top of the map ([up]) or the bottom. */
    fun moveLayer(uuid: String, up: Boolean) = work { db ->
        val order = db.layers().toMutableList() // bottom to top
        val from = order.indexOfFirst { it.meta.uuid == uuid }
        val to = if (up) from + 1 else from - 1
        if (from < 0 || to !in order.indices) return@work
        order.add(to, order.removeAt(from))
        db.transaction { order.forEachIndexed { i, l -> if (l.zIndex != i) db.updateLayer(l.copy(zIndex = i)) } }
        reload()
    }

    fun deleteLayer(uuid: String) = work { db ->
        if (session?.openFeature?.layerUuid == uuid) return@work tell(CollectMessage.FINISH_FIRST)
        db.deleteLayer(uuid)
        reload()
    }

    fun setActiveLayer(uuid: String) = work { _ ->
        if (session?.openFeature != null && uuid != _state.value.activeLayerUuid) return@work tell(CollectMessage.FINISH_FIRST)
        activate(uuid)
    }

    private fun activate(uuid: String) {
        stopJobs()
        prefs.edit().putString(KEY_LAYER, uuid).apply()
        _state.update { it.copy(activeLayerUuid = uuid) }
    }

    fun updateSettings(settings: CollectSettings) {
        settings.save(prefs)
        _settings.value = settings
    }

    // ---- collecting ----

    /** Point or vertex at the current GNSS position (C-01, C-03). */
    fun addGnss() {
        val p = latest()
        when {
            !p.hasPosition -> tell(CollectMessage.NO_POSITION)
            !p.fix.isAtLeast(_settings.value.minFix) -> tell(CollectMessage.FIX_TOO_LOW)
            else -> place(Vertices.fromGnss(p, _settings.value.gnssContext(), clock()))
        }
    }

    /** Point or vertex tapped on the map (C-04). */
    fun addManual(lat: Double, lon: Double) = place(Vertices.manual(lat, lon, clock()))

    /** A vertex for the active layer: a new point, or the next vertex of the open line/polygon (opened if needed). */
    private fun place(vertex: Vertex) = work { _ ->
        val s = session ?: return@work
        val layer = _state.value.activeLayer ?: return@work
        if (layer.geometryType == GeometryType.POINT) {
            val f = s.addPoint(layer.meta.uuid, vertex)
            reloadLayer(layer.meta.uuid)
            _events.trySend(CollectEvent.OpenForm(FeatureRef(layer.meta.uuid, f.meta.uuid)))
        } else {
            if (s.openFeature == null) s.startFeature(layer.meta.uuid)
            s.addVertex(vertex)
            refreshOpen()
        }
    }

    // ---- photo points (C-09) ----

    /**
     * Where a photo taken now belongs; null (and said) without a position. Taken when the camera opens: while the
     * camera app is in front, 123Map may lose its receiver connection or be stopped.
     */
    fun photoVertex(): Vertex? = positionVertex() ?: run {
        tell(CollectMessage.NO_POSITION)
        null
    }

    /** The current position as a vertex (antenna height applied), or null without a fix; tells nobody. */
    fun positionVertex(): Vertex? {
        val p = latest()
        return if (p.hasPosition) Vertices.fromGnss(p, _settings.value.gnssContext(), clock()) else null
    }

    /** Written before the camera opens, so the point survives 123Map being stopped meanwhile; see [discardPhoto]. */
    fun addPhoto(path: String, vertex: Vertex) = work { db ->
        db.addPhoto(path, "", vertex)
        reloadPhotos(db)
    }

    /** The camera was cancelled: the point written by [addPhoto] for media/[path] goes. */
    fun discardPhoto(path: String) = work { db ->
        db.photos().filter { it.fileName == path }.forEach { db.deletePhoto(it.meta.uuid) }
        reloadPhotos(db)
    }

    fun updatePhoto(uuid: String, remarks: String) = work { db -> db.updatePhoto(uuid, remarks); reloadPhotos(db) }

    fun deletePhoto(uuid: String) = work { db -> db.deletePhoto(uuid); reloadPhotos(db) }

    private fun reloadPhotos(db: ProjectDb) = _state.update { it.copy(photos = db.photos()) }

    /** Averages epochs (C-02) and places the mean when the target is reached. */
    fun startAveraging() {
        if (averagingJob?.isActive == true || _state.value.activeLayer == null) return
        val set = _settings.value
        val avg = PointAverager(AveragingTarget.Epochs(set.averageEpochs), set.gnssContext(), set.minFix)
        averager = avg
        _state.update { it.copy(averaging = avg.progress()) }
        averagingJob = scope.launch {
            positions.first { p ->
                avg.add(p, clock())
                _state.update { it.copy(averaging = avg.progress()) }
                avg.done
            }
            if (averager === avg) endAveraging(keep = true)
        }
    }

    /** Stops averaging; [keep] places what was averaged so far. */
    fun endAveraging(keep: Boolean) {
        val avg = averager ?: return
        averager = null
        averagingJob?.cancel()
        averagingJob = null
        _state.update { it.copy(averaging = null) }
        if (!keep) return
        val v = avg.result()
        if (v != null) place(v) else tell(CollectMessage.NO_POSITION)
    }

    /** Adds vertices automatically by distance and/or time (C-03). Opens a feature when none is open. */
    fun startStreaming() = work { _ ->
        val s = session ?: return@work
        val layer = _state.value.activeLayer ?: return@work
        if (layer.geometryType == GeometryType.POINT || _state.value.streaming) return@work
        if (s.openFeature == null) s.startFeature(layer.meta.uuid)
        refreshOpen()
        val target = _state.value.open?.meta?.uuid ?: return@work
        val set = _settings.value
        val filter = StreamingFilter(set.streamDistanceM, set.streamIntervalMs, set.minFix)
        _state.update { it.copy(streaming = true) }
        streamJob = scope.launch {
            positions.collect { p ->
                if (!filter.offer(p, clock())) return@collect
                val v = Vertices.fromGnss(p, set.gnssContext(), clock())
                work { _ ->
                    // A vertex still queued after "finish" must not open a new feature.
                    if (_state.value.streaming && session?.openFeature?.meta?.uuid == target) {
                        session?.addVertex(v)
                        refreshOpen()
                    }
                }
            }
        }
    }

    fun stopStreaming() {
        streamJob?.cancel()
        streamJob = null
        _state.update { it.copy(streaming = false) }
    }

    fun finish() = work { _ ->
        val s = session ?: return@work
        val f = s.openFeature ?: return@work
        if (!f.isGeometryComplete()) return@work tell(CollectMessage.INCOMPLETE_GEOMETRY)
        stopJobs()
        s.finishFeature()
        refreshOpen()
        reloadLayer(f.layerUuid)
        _events.trySend(CollectEvent.OpenForm(FeatureRef(f.layerUuid, f.meta.uuid)))
    }

    fun cancelOpen() = work { _ ->
        val layer = session?.openFeature?.layerUuid ?: return@work
        stopJobs()
        session?.cancelFeature()
        refreshOpen()
        reloadLayer(layer) // an undone "finish" left it in the layer list
    }

    fun undo() = work { _ ->
        stopJobs()
        session?.undo()
        reload()
    }

    // ---- editing (C-06) ----

    fun moveVertex(ref: FeatureRef, vertexUuid: String, lat: Double, lon: Double) = edit(ref) { s, _ ->
        s.moveVertex(ref.layer, ref.feature, vertexUuid, lat, lon)
    }

    fun insertVertexAfter(ref: FeatureRef, vertexUuid: String, lat: Double, lon: Double) = edit(ref) { s, db ->
        val index = db.vertices(ref.feature).indexOfFirst { it.meta.uuid == vertexUuid }
        if (index >= 0) s.insertVertex(ref.layer, ref.feature, index + 1, Vertices.manual(lat, lon, clock()))
    }

    fun deleteVertex(ref: FeatureRef, vertexUuid: String) = edit(ref) { s, db ->
        val f = db.feature(ref.layer, ref.feature) ?: return@edit
        val left = f.copy(vertices = f.vertices.filter { it.meta.uuid != vertexUuid })
        if (!left.isGeometryComplete()) return@edit tell(CollectMessage.INCOMPLETE_GEOMETRY)
        s.deleteVertex(ref.layer, ref.feature, vertexUuid)
    }

    fun deleteFeature(ref: FeatureRef) = edit(ref) { s, _ -> s.deleteFeature(ref.layer, ref.feature) }

    /** Saves the attribute form; only changed values are written. */
    fun saveForm(ref: FeatureRef, name: String, remarks: String, values: Map<String, String>) = work { db ->
        val f = db.feature(ref.layer, ref.feature) ?: return@work
        if (f.name != name || f.remarks != remarks) db.updateFeature(ref.layer, ref.feature, name, remarks)
        val old = f.attributes.associate { it.fieldUuid to it.value }
        for ((field, value) in values) if (value != (old[field] ?: "")) session?.setAttribute(ref.layer, ref.feature, field, value)
        reloadLayer(ref.layer)
    }

    /** Written at once, so a photo is not lost if the process dies while the form is open. */
    fun setAttribute(ref: FeatureRef, fieldUuid: String, value: String) =
        edit(ref) { s, _ -> s.setAttribute(ref.layer, ref.feature, fieldUuid, value) }

    private fun edit(ref: FeatureRef, block: (CollectionSession, ProjectDb) -> Unit) = work { db ->
        session?.let { block(it, db) }
        refreshOpen()
        reloadLayer(ref.layer)
    }

    // ---- internals ----

    private fun stopJobs() {
        streamJob?.cancel()
        streamJob = null
        averager = null
        averagingJob?.cancel()
        averagingJob = null
        _state.update { it.copy(streaming = false, averaging = null) }
    }

    private fun ProjectDb.add(l: NewLayer): Layer {
        val added = addLayer(l.name, l.type, l.color, fillColor = (l.color and 0x00FFFFFF) or FILL_ALPHA)
        l.fields.forEach { addField(added.meta.uuid, it.name, it.type, it.choices) }
        return added
    }

    private fun refreshOpen() {
        _state.update { it.copy(open = session?.openFeature, canUndo = session?.canUndo == true) }
    }

    private fun reloadLayer(uuid: String) {
        val features = handle?.features(uuid) ?: return
        _state.update { it.copy(features = it.features + (uuid to features), canUndo = session?.canUndo == true) }
    }

    private fun reload() {
        val db = handle ?: return
        val project = db.project
        val layers = db.layers()
        val fields = layers.associate { it.meta.uuid to db.fields(it.meta.uuid) }
        val features = layers.associate { it.meta.uuid to db.features(it.meta.uuid) }
        // The track being recorded is drawn from liveTrack.
        val recording = TrackRecordingService.state.value.trackUuid
        val tracks = db.tracks().filter { it.meta.uuid != recording }
        val wanted = listOf(_state.value.activeLayerUuid, prefs.getString(KEY_LAYER, null))
        val active = wanted.firstOrNull { w -> w != null && layers.any { it.meta.uuid == w } } ?: layers.firstOrNull()?.meta?.uuid
        _state.update {
            it.copy(
                projectUuid = project.meta.uuid, projectName = project.name, layers = layers, fields = fields, features = features,
                tracks = tracks, activeLayerUuid = active, attributes = db.projectAttributes(), photos = db.photos(),
            )
        }
        refreshOpen()
    }

    private fun loadLiveTrack(db: ProjectDb, uuid: String) {
        val tracks = db.tracks()
        val live = tracks.firstOrNull { it.meta.uuid == uuid }?.vertices.orEmpty().map { it.toLatLon() }
        _state.update { it.copy(tracks = tracks.filter { t -> t.meta.uuid != uuid }, liveTrack = live) }
    }

    private fun tell(message: CollectMessage) {
        _events.trySend(CollectEvent.Message(message))
    }

    /** Runs [block] with the open project; nothing happens when no project is open. */
    private fun work(block: (ProjectDb) -> Unit): Job = background { handle?.let(block) }

    private fun background(block: () -> Unit): Job = scope.launch(dispatcher) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProjectTooNewException) {
            tell(CollectMessage.PROJECT_TOO_NEW)
        } catch (e: Exception) {
            Log.e(TAG, "collection write failed", e)
            tell(CollectMessage.SAVE_FAILED)
        }
    }

    private companion object {
        const val TAG = "Collect"
        const val KEY_PROJECT = "project"
        const val KEY_LAYER = "active_layer"
        const val FILL_ALPHA = 0x40000000
    }
}
