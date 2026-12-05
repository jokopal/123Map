package app.map123

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.map123.core.designsystem.Tokens
import app.map123.core.io.ExportException
import app.map123.core.io.imports.importTemplate
import app.map123.core.model.AttributeType
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.Vertex
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.ProjectTooNewException
import app.map123.core.storage.RestoreError
import app.map123.core.storage.RestoreException
import app.map123.core.storage.TemplateStore
import app.map123.core.storage.TemplateSummary
import app.map123.feature.collect.CollectController
import app.map123.feature.collect.CollectEvent
import app.map123.feature.collect.CollectMessage
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.FeatureRef
import app.map123.feature.collect.NewLayer
import app.map123.feature.collect.TrackRecordingService
import app.map123.feature.map.MapHit
import app.map123.feature.map.OverlayHit
import app.map123.feature.map.PointIcon
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the next map tap does to an existing vertex. */
internal data class MapEdit(val ref: FeatureRef, val vertex: String, val insert: Boolean)

/** A layer being edited; null layer = a new one. */
internal data class LayerEdit(val layer: Layer?)

/** Which collection UI is showing. The saved part survives rotation and the trip to the camera app. */
@Stable
internal class CollectUi(
    panel: Boolean = false, tapMode: Boolean = false, form: FeatureRef? = null, capture: List<String>? = null, measure: MeasureState? = null,
    stake: StakeTarget? = null,
) {
    var panel by mutableStateOf(panel)
    var tapMode by mutableStateOf(tapMode)
    var form by mutableStateOf(form)

    /** Media being captured: layer, feature, field, path relative to media/. */
    var capture by mutableStateOf(capture)
    var measure by mutableStateOf(measure)
    var stake by mutableStateOf(stake)

    fun stakeOut(target: StakeTarget) {
        form = null
        search = false
        measure = null
        stake = target
    }

    var search by mutableStateOf(false)
    var mapEdit by mutableStateOf<MapEdit?>(null)
    var projects by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var export by mutableStateOf(false)
    var attributes by mutableStateOf(false)
    var layerEdit by mutableStateOf<LayerEdit?>(null)
    var confirmStopTrack by mutableStateOf(false)

    /** Overlay features whose attributes are shown. */
    var identify by mutableStateOf<List<OverlayHit>>(emptyList())

    /** Routes a map tap: pending vertex edit, then measuring, then tap mode, then the project feature under the finger, then overlay features. */
    fun onMapClick(c: CollectController, lat: Double, lon: Double, hits: List<MapHit>, overlays: List<OverlayHit> = emptyList()) {
        val edit = mapEdit
        when {
            edit != null -> {
                mapEdit = null
                if (edit.insert) c.insertVertexAfter(edit.ref, edit.vertex, lat, lon) else c.moveVertex(edit.ref, edit.vertex, lat, lon)
                form = edit.ref
            }
            measure != null -> measure = measure?.let { it.copy(points = it.points + LatLon(lat, lon)) }
            panel && tapMode -> c.addManual(lat, lon)
            c.state.value.open == null -> {
                val hit = hits.firstOrNull()
                if (hit != null) form = FeatureRef(hit.layerUuid, hit.featureUuid) else identify = overlays
            }
        }
    }

    /** The wheel hub: what is missing first (project, layer), else the panel. */
    fun onHub(state: CollectState) = when {
        state.projectUuid == null -> projects = true
        state.layers.isEmpty() -> layerEdit = LayerEdit(null)
        else -> panel = true
    }

    companion object {
        val Saver = listSaver<CollectUi, String>(
            save = { u ->
                listOf(u.panel.toString(), u.tapMode.toString(), u.form?.layer ?: "", u.form?.feature ?: "", u.measure?.encode() ?: "", u.stake?.encode() ?: "") + (u.capture ?: emptyList())
            },
            restore = { l ->
                CollectUi(
                    l[0].toBoolean(), l[1].toBoolean(),
                    if (l[2].isEmpty()) null else FeatureRef(l[2], l[3]),
                    l.drop(6).takeIf { it.size == 4 }, MeasureState.decode(l[4]), StakeTarget.decode(l[5]),
                )
            },
        )
    }
}

@Composable
internal fun rememberCollectUi(): CollectUi = rememberSaveable(saver = CollectUi.Saver) { CollectUi() }

/** The docked panel for the current mode, or null to show the tool wheel. */
@Composable
internal fun collectPanel(
    ui: CollectUi, c: CollectController, state: CollectState, onHere: () -> Unit = {}, position: PositionState = PositionState(),
    onGoTo: (List<LatLon>) -> Unit = {},
): (@Composable () -> Unit)? {
    val edit = ui.mapEdit
    return when {
        edit != null -> ({
            MapPrompt(stringResource(if (edit.insert) R.string.tap_new_vertex else R.string.tap_new_position)) { ui.mapEdit = null; ui.form = edit.ref }
        })
        ui.measure != null -> ui.measure?.let { m ->
            { MeasurePanel(m, { ui.measure = it }, onHere, { ui.measure = null }) }
        }
        ui.stake != null -> ui.stake?.let { t ->
            {
                val settings by c.settings.collectAsStateWithLifecycle()
                StakeoutPanel(
                    t, position, settings.antennaHeight, canRecord = state.activeLayer?.geometryType == GeometryType.POINT,
                    onRecord = c::addGnss, onShow = { onGoTo(listOf(t.place)) }, onClose = { ui.stake = null },
                )
            }
        }
        ui.panel && state.activeLayer != null -> ({
            CollectPanel(
                state, ui.tapMode,
                CollectActions(
                    onLayer = { c.setActiveLayer(it) },
                    onGnss = c::addGnss,
                    onAverage = c::startAveraging,
                    onAverageUse = { c.endAveraging(keep = true) },
                    onAverageCancel = { c.endAveraging(keep = false) },
                    onStream = { if (state.streaming) c.stopStreaming() else c.startStreaming() },
                    onTapMode = { ui.tapMode = !ui.tapMode },
                    onUndo = { c.undo() },
                    onFinish = { c.finish() },
                    onDiscard = { c.cancelOpen() },
                    onSettings = { ui.settings = true },
                    onClose = { ui.panel = false; ui.tapMode = false },
                ),
            )
        })
        else -> null
    }
}

/** Dialogs, launchers and messages of the collection UI. */
@Composable
internal fun CollectHost(
    ui: CollectUi, c: CollectController, state: CollectState, templates: TemplateStore, onGoTo: (List<LatLon>) -> Unit, message: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val say by rememberUpdatedState(message)

    LaunchedEffect(c) { c.restore() }
    val texts = collectMessageTexts()
    val currentTexts by rememberUpdatedState(texts)
    LaunchedEffect(c) {
        c.events.collect { e ->
            when (e) {
                is CollectEvent.OpenForm -> ui.form = e.ref
                is CollectEvent.Message -> say(currentTexts.getValue(e.message))
            }
        }
    }
    BackHandler(enabled = ui.mapEdit != null || ui.panel || ui.measure != null || ui.stake != null) {
        when {
            ui.mapEdit != null -> ui.mapEdit = null
            ui.measure != null -> ui.measure = null
            ui.stake != null -> ui.stake = null
            else -> { ui.panel = false; ui.tapMode = false }
        }
    }

    val noApp = stringResource(R.string.msg_no_app)
    val failed = stringResource(R.string.msg_export_failed)
    val saved = stringResource(R.string.msg_export_saved)

    val outside = stringResource(R.string.msg_export_outside)
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { saveToFolder(context, tree) } }
            say(r.fold({ saved.format(it) }, { failed }))
        }
    }

    // ---- media ----
    fun captured(ok: Boolean) {
        val cap = ui.capture ?: return
        ui.capture = null
        val (layer, feature, field, path) = cap
        val file = c.currentDb()?.let { File(mediaDir(it), path) }
        if (ok && file != null && file.length() > 0) c.setAttribute(FeatureRef(layer, feature), field, path) else file?.delete()
    }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { captured(it) }
    val takeVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { captured(it) }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val cap = ui.capture
        val db = c.currentDb()
        if (uri == null || cap == null || db == null) {
            ui.capture = null
            return@rememberLauncherForActivityResult
        }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(context.contentResolver.getType(uri)) ?: "m4a"
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val (path, file) = newMediaFile(db, "audio", ext)
                    context.contentResolver.openInputStream(uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } }
                    path
                }
            }
            ui.capture = ok.getOrNull()?.let { cap.dropLast(1) + it }
            captured(ok.isSuccess)
        }
    }

    ui.form?.let { ref ->
        val layer = state.layers.firstOrNull { it.meta.uuid == ref.layer }
        val feature = state.feature(ref)
        if (layer != null && feature != null) {
            FeatureForm(
                layer, state.fields[ref.layer].orEmpty(), feature, c.currentDb()?.let(::mediaDir),
                FeatureFormActions(
                    onSave = { name, remarks, values -> c.saveForm(ref, name, remarks, values); ui.form = null },
                    onClose = { ui.form = null },
                    onDelete = { ui.form = null; c.deleteFeature(ref) },
                    onCapture = { field ->
                        val db = c.currentDb()
                        if (db != null) {
                            val (folder, ext) = when (field.type) {
                                AttributeType.PHOTO -> "foto" to "jpg"
                                AttributeType.VIDEO -> "video" to "mp4"
                                else -> "audio" to "m4a"
                            }
                            val (path, file) = newMediaFile(db, folder, ext)
                            ui.capture = listOf(ref.layer, ref.feature, field.meta.uuid, path)
                            try {
                                when (field.type) {
                                    AttributeType.PHOTO -> takePhoto.launch(fileUri(context, file))
                                    AttributeType.VIDEO -> takeVideo.launch(fileUri(context, file))
                                    else -> pickAudio.launch("audio/*")
                                }
                            } catch (e: ActivityNotFoundException) {
                                ui.capture = null
                                say(noApp)
                            }
                        }
                    },
                    onRemoveMedia = { field -> c.setAttribute(ref, field.meta.uuid, "") },
                    onMoveVertex = { v -> ui.form = null; ui.mapEdit = MapEdit(ref, v.meta.uuid, insert = false) },
                    onInsertAfter = { v -> ui.form = null; ui.mapEdit = MapEdit(ref, v.meta.uuid, insert = true) },
                    onDeleteVertex = { v -> c.deleteVertex(ref, v.meta.uuid) },
                    onStakeout = { v -> ui.stakeOut(stakeTarget(layer, feature, v)) },
                ),
            )
        }
    }

    if (ui.identify.isNotEmpty()) OverlayInfoDialog(ui.identify) { ui.identify = emptyList() }

    if (ui.search) {
        FeatureSearchScreen(
            state,
            onOpen = { ui.search = false; ui.form = it },
            onGoTo = { ui.search = false; onGoTo(it) },
            onStakeout = { ui.stakeOut(it) },
            onClose = { ui.search = false },
        )
    }

    // ---- projects, layers, settings ----
    if (ui.projects) {
        LaunchedEffect(Unit) { c.refreshProjects() }
        val defaults = defaultLayers()
        ProjectsScreen(
            state.projects, state.projectUuid,
            onOpen = { c.openProject(it); ui.projects = false },
            onCreate = { name, layers -> c.createProject(name, if (layers) defaults else emptyList()); ui.projects = false },
            onRename = { c.renameProject(it) },
            onDelete = { c.deleteProject(it) },
            onClose = { ui.projects = false },
            more = rememberProjectActions(ui, c, templates, pickFolder = { pickFolder.launch(null) }, say = { say(it) }),
        )
    }
    if (ui.attributes) {
        ProjectAttributesDialog(state.attributes, onSave = { c.saveAttributes(it); ui.attributes = false }, onDismiss = { ui.attributes = false })
    }
    // A new project from a template asks for its required attributes, once.
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.projectUuid) {
        if (state.projectUuid != null && state.projectUuid != asked) {
            asked = state.projectUuid
            if (state.attributes.any { it.required && it.value.isBlank() }) ui.attributes = true
        }
    }
    var symbolPicked by remember { mutableStateOf<((ByteArray) -> Unit)?>(null) }
    val badImage = stringResource(R.string.msg_not_an_image)
    val pickSymbol = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val use = symbolPicked
        symbolPicked = null
        if (uri != null && use != null) scope.launch {
            val symbol = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readAtMost(MAX_SYMBOL_BYTES) } }.getOrNull()?.let(PointIcon::symbolFrom)
            }
            if (symbol != null) use(symbol) else say(badImage)
        }
    }
    ui.layerEdit?.let { e ->
        LayerEditor(
            e.layer, e.layer?.let { state.fields[it.meta.uuid] }.orEmpty(),
            onCreate = { c.addLayer(it); ui.layerEdit = null },
            onUpdate = { l, f -> c.updateLayer(l, f); ui.layerEdit = null },
            onDelete = { e.layer?.let { c.deleteLayer(it.meta.uuid) }; ui.layerEdit = null },
            onDismiss = { ui.layerEdit = null },
            onPickSymbol = { use ->
                symbolPicked = use
                runCatching { pickSymbol.launch("image/*") }.onFailure { symbolPicked = null; say(noApp) }
            },
        )
    }
    if (ui.settings) {
        val settings by c.settings.collectAsStateWithLifecycle()
        CollectSettingsDialog(settings, onSave = { c.updateSettings(it); ui.settings = false }, onDismiss = { ui.settings = false })
    }

    // ---- export ----
    if (ui.export) {
        ExportDialog(
            state.layers, hasTracks = state.tracks.isNotEmpty() || state.liveTrack.isNotEmpty(), defaultEpsg = LocalPrefs.current.epsg,
            onExport = { format, options, toFolder ->
                ui.export = false
                val db = c.currentDb()
                if (db != null) scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { exportProject(context, db, format, options) } }
                    r.onSuccess { files ->
                        runCatching { if (toFolder) pickFolder.launch(null) else context.startActivity(shareIntent(context, files)) }
                            .onFailure { say(noApp) }
                    }.onFailure { say((it as? ExportException)?.let { e -> outside.format(e.count) } ?: failed) }
                }
            },
            onDismiss = { ui.export = false },
        )
    }
    if (ui.confirmStopTrack) {
        AlertDialog(
            onDismissRequest = { ui.confirmStopTrack = false },
            title = { Text(stringResource(R.string.track_stop_confirm)) },
            confirmButton = {
                TextButton(onClick = { ui.confirmStopTrack = false; TrackRecordingService.stop(context) }, modifier = Modifier.testTag("track_stop_ok")) {
                    Text(stringResource(R.string.track_stop_action))
                }
            },
            dismissButton = { TextButton(onClick = { ui.confirmStopTrack = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private const val MAX_SYMBOL_BYTES = 8 shl 20

internal fun stakeTarget(layer: Layer, f: Feature, v: Vertex): StakeTarget {
    val name = f.name.ifBlank { layer.name }
    return StakeTarget.of(if (f.geometryType == GeometryType.POINT) name else "$name #${f.orderedVertices().indexOfFirst { it.meta.uuid == v.meta.uuid } + 1}", v)
}

/** Duplicate, back up, restore and templates (P-01, P-05, P-07). */
@Composable
private fun rememberProjectActions(ui: CollectUi, c: CollectController, templates: TemplateStore, pickFolder: () -> Unit, say: (String) -> Unit): ProjectActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(emptyList<TemplateSummary>()) }
    suspend fun refresh() { list = withContext(Dispatchers.IO) { templates.list() } }
    LaunchedEffect(Unit) { refresh() }
    val failed = stringResource(R.string.msg_project_failed)
    val notAProject = stringResource(R.string.msg_not_a_backup)
    val damaged = stringResource(R.string.msg_backup_damaged)
    val tooNew = stringResource(R.string.msg_project_too_new)
    val notATemplate = stringResource(R.string.msg_not_a_template)
    val restored = stringResource(R.string.msg_restored)
    val duplicated = stringResource(R.string.msg_duplicated)
    val templateSaved = stringResource(R.string.msg_template_saved)
    val noApp = stringResource(R.string.msg_no_app)
    val color = LAYER_COLORS.first()

    /** The document as a file in the cache. */
    suspend fun <T> withCopy(uri: Uri, use: suspend (File, String) -> T): T {
        val dir = File(context.cacheDir, "restore")
        val tmp = withContext(Dispatchers.IO) {
            dir.mkdirs()
            File.createTempFile("in", null, dir).also { f ->
                try {
                    ContentDocuments(context.contentResolver).open(uri).use { i -> f.outputStream().use { i.copyTo(it) } }
                } catch (e: Throwable) {
                    f.delete()
                    throw e
                }
            }
        }
        try {
            return use(tmp, safeName(ContentDocuments(context.contentResolver).info(uri)))
        } finally {
            tmp.delete()
        }
    }

    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching { withCopy(uri) { f, _ -> c.onStore { s, _ -> s.restore(f) }.getOrThrow() } }
            say(
                r.fold({ restored.format(it.name) }) { e ->
                    when {
                        e is ProjectTooNewException -> tooNew
                        e is RestoreException && e.error == RestoreError.NOT_A_PROJECT -> notAProject
                        e is RestoreException && e.error != RestoreError.NO_SPACE -> damaged
                        else -> failed
                    }
                },
            )
        }
    }
    val importTemplate = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val r = runCatching { withCopy(uri) { f, name -> withContext(Dispatchers.IO) { templates.importTemplate(f, name, color) } } }
            refresh()
            say(r.fold({ templateSaved.format(it.summary.name) }, { notATemplate }))
        }
    }
    fun launch(block: () -> Unit) = runCatching(block).onFailure { say(noApp) }
    return ProjectActions(
        templates = list,
        onAttributes = { ui.attributes = true },
        onDuplicate = { uuid, name -> scope.launch { say(c.onStore { s, _ -> s.duplicate(uuid, name) }.fold({ duplicated.format(it.name) }, { failed })) } },
        onBackup = { uuid, toFolder ->
            scope.launch {
                c.onStore { s, open ->
                    val dir = exportDir(context)
                    dir.deleteRecursively()
                    dir.mkdirs()
                    fun zip(db: ProjectDb) = File(dir, backupName(db.project.name)).also { s.backup(db, it) }
                    if (open != null && open.project.meta.uuid == uuid) zip(open) else s.open(uuid).use(::zip)
                }.onSuccess { f -> launch { if (toFolder) pickFolder() else context.startActivity(shareIntent(context, listOf(f))) } }
                    .onFailure { say(failed) }
            }
        },
        onRestore = { launch { restore.launch(arrayOf("*/*")) } },
        onSaveTemplate = { uuid, name ->
            scope.launch {
                val r = c.onStore { s, open -> if (open != null && open.project.meta.uuid == uuid) templates.save(open, name, "") else s.open(uuid).use { templates.save(it, name, "") } }
                refresh()
                say(r.fold({ templateSaved.format(it.name) }, { failed }))
            }
        },
        onCreateFrom = { id, name -> c.createProject { s -> templates.create(s, id, name) }; ui.projects = false },
        onImportTemplate = { launch { importTemplate.launch(arrayOf("*/*")) } },
        onShareTemplate = { id ->
            scope.launch {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val dir = exportDir(context)
                        dir.deleteRecursively()
                        dir.mkdirs()
                        File(dir, safeFile(templates.read(id).name) + ".m123t.json").also { templates.export(id, it) }
                    }
                }.onSuccess { f -> launch { context.startActivity(shareIntent(context, listOf(f))) } }.onFailure { say(failed) }
            }
        },
        onDeleteTemplate = { id -> scope.launch { withContext(Dispatchers.IO) { templates.delete(id) }; refresh() } },
    )
}

internal fun safeFile(name: String): String = name.map { if (it.isLetterOrDigit() || it in " -_.") it else '_' }.joinToString("").trim(' ', '.').take(60).ifEmpty { "123map" }

internal fun backupName(project: String, now: Date = Date()): String = safeFile(project) + SimpleDateFormat("_yyyyMMdd_HHmm", Locale.ROOT).format(now) + ".zip"

/** Null when there is more than [limit]: not a symbol. */
private fun java.io.InputStream.readAtMost(limit: Int): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        if (out.size() + n > limit) return null
        out.write(buffer, 0, n)
    }
}

/** REC button: asks to stop while recording, otherwise starts (after permissions) in the open project. */
@Composable
internal fun rememberTrackToggle(ui: CollectUi, c: CollectController, hasLocation: () -> Boolean, askLocation: () -> Unit, message: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val needsProject = stringResource(R.string.msg_track_needs_project)
    val needsLocation = stringResource(R.string.msg_location_permission)
    val trackName = stringResource(R.string.track_default_name)
    fun start() {
        val s = c.settings.value
        val name = trackName + " " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
        TrackRecordingService.start(context, name, Tokens.trackLine.toInt(), s.streamDistanceM, s.streamIntervalMs, s.minFix)
    }
    // Denied notifications do not stop the recording; Android just hides its notification.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { start() }
    return remember(ui, c, needsProject, needsLocation, trackName) {
        {
            when {
                TrackRecordingService.state.value.recording -> ui.confirmStopTrack = true
                c.state.value.projectUuid == null -> { message(needsProject); ui.projects = true }
                // Android 14 refuses a location service without this, even for an external receiver.
                !hasLocation() -> { message(needsLocation); askLocation() }
                Build.VERSION.SDK_INT >= 33 && !grantedNotifications(context) -> notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                else -> start()
            }
        }
    }
}

private fun grantedNotifications(context: Context) =
    Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED

@Composable
private fun defaultLayers(): List<NewLayer> = listOf(
    NewLayer(stringResource(R.string.default_layer_points), GeometryType.POINT, LAYER_COLORS[0]),
    NewLayer(stringResource(R.string.default_layer_lines), GeometryType.LINE, LAYER_COLORS[5]),
    NewLayer(stringResource(R.string.default_layer_areas), GeometryType.POLYGON, LAYER_COLORS[3]),
)

@Composable
private fun collectMessageTexts(): Map<CollectMessage, String> = CollectMessage.entries.associateWith { stringResource(collectMessageText(it)) }

@StringRes
internal fun collectMessageText(message: CollectMessage): Int = when (message) {
    CollectMessage.NO_POSITION -> R.string.msg_waiting_position
    CollectMessage.FIX_TOO_LOW -> R.string.msg_fix_too_low
    CollectMessage.INCOMPLETE_GEOMETRY -> R.string.msg_incomplete
    CollectMessage.SAVE_FAILED -> R.string.msg_save_failed
    CollectMessage.PROJECT_TOO_NEW -> R.string.msg_project_too_new
    CollectMessage.TRACK_RECORDING -> R.string.msg_track_recording
    CollectMessage.FINISH_FIRST -> R.string.msg_finish_first
}
