package app.map123

import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import app.map123.feature.map.VectorOverlay
import androidx.compose.runtime.mutableIntStateOf
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.compose.runtime.produceState
import app.map123.core.model.FixQuality
import kotlinx.coroutines.delay
import app.map123.feature.map.MapData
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
import app.map123.core.io.ExportError
import app.map123.core.io.ExportException
import app.map123.core.model.AttributeType
import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.Vertex
import app.map123.core.storage.ProjectDb
import app.map123.core.storage.TemplateSummary
import app.map123.feature.collect.CollectController
import app.map123.feature.collect.CollectEvent
import app.map123.feature.collect.CollectMessage
import app.map123.feature.collect.CollectState
import app.map123.feature.collect.FeatureRef
import app.map123.feature.collect.NewLayer
import app.map123.feature.collect.Snap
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

/** A coordinate found with the wheel tool, marked on the map until closed. */
internal data class FoundPin(val at: LatLon, val label: String) {
    fun encode() = "${at.lat};${at.lon};$label"

    val target get() = StakeTarget(label, at.lat, at.lon)

    companion object {
        fun decode(s: String): FoundPin? = s.split(';', limit = 3).takeIf { it.size == 3 }?.let {
            FoundPin(LatLon(it[0].toDoubleOrNull() ?: return null, it[1].toDoubleOrNull() ?: return null), it[2])
        }
    }
}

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
    var findCoordinate by mutableStateOf(false)
    var navigateTo by mutableStateOf(false)
    var pin by mutableStateOf<FoundPin?>(null)

    /** AR navigation is open on this request (R5). */
    var ar by mutableStateOf<ArRequest?>(null)

    /** The photo point whose dialog is open. */
    var photo by mutableStateOf<String?>(null)

    /** The wheel asked for a photo point. */
    var takePhoto by mutableStateOf(false)
    var mapEdit by mutableStateOf<MapEdit?>(null)
    var projects by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var export by mutableStateOf(false)
    var attributes by mutableStateOf(false)
    var layerEdit by mutableStateOf<LayerEdit?>(null)
    var confirmStopTrack by mutableStateOf(false)

    /** Overlay features whose attributes are shown. */
    var identify by mutableStateOf<List<OverlayHit>>(emptyList())

    /**
     * Routes a map tap: pending vertex edit, then measuring, then tap mode, then the project feature under the finger, then
     * overlay features. A placed vertex snaps to an existing one within [snapM] metres (C-12).
     */
    fun onMapClick(c: CollectController, lat: Double, lon: Double, hits: List<MapHit>, overlays: List<OverlayHit> = emptyList(), snapM: Double? = null) {
        val edit = mapEdit
        fun snapped(exclude: String?) = snapM?.let { Snap.target(c.state.value, lat, lon, it, exclude) } ?: LatLon(lat, lon)
        when {
            edit != null -> {
                mapEdit = null
                val at = snapped(edit.ref.feature)
                if (edit.insert) c.insertVertexAfter(edit.ref, edit.vertex, at.lat, at.lon) else c.moveVertex(edit.ref, edit.vertex, at.lat, at.lon)
                form = edit.ref
            }
            measure != null -> measure = measure?.let { it.copy(points = it.points + LatLon(lat, lon)) }
            panel && tapMode -> snapped(null).let { c.addManual(it.lat, it.lon) }
            c.state.value.open == null -> {
                val hit = hits.firstOrNull()
                when {
                    hit == null -> identify = overlays
                    hit.layerUuid == MapData.PHOTO_LAYER -> photo = hit.featureUuid
                    else -> form = FeatureRef(hit.layerUuid, hit.featureUuid)
                }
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
                listOf(
                    u.panel.toString(), u.tapMode.toString(), u.form?.layer ?: "", u.form?.feature ?: "", u.measure?.encode() ?: "", u.stake?.encode() ?: "",
                    u.projects.toString(), u.ar?.encode() ?: "", u.pin?.encode() ?: "",
                ) + (u.capture ?: emptyList())
            },
            restore = { l ->
                CollectUi(
                    l[0].toBoolean(), l[1].toBoolean(),
                    if (l[2].isEmpty()) null else FeatureRef(l[2], l[3]),
                    l.drop(9).takeIf { it.size == 4 }, MeasureState.decode(l[4]), StakeTarget.decode(l[5]),
                ).also {
                    it.projects = l[6].toBoolean()
                    it.ar = ArRequest.decode(l[7])
                    it.pin = FoundPin.decode(l[8])
                }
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
        ui.pin != null -> ui.pin?.let { p ->
            {
                val clipboard = LocalClipboardManager.current
                val prefs = LocalPrefs.current
                PinCard(
                    p.at, p.label, canSave = state.activeLayer?.geometryType == GeometryType.POINT,
                    onStakeout = { ui.pin = null; ui.stakeOut(p.target) },
                    onAr = { ui.ar = ArRequest(p.target) },
                    onSave = { c.addManual(p.at.lat, p.at.lon) },
                    onCopy = { clipboard.setText(AnnotatedString(formatPosition(p.at.lat, p.at.lon, prefs))) },
                    onClose = { ui.pin = null },
                )
            }
        }
        else -> null
    }
}

/** Dialogs, launchers and messages of the collection UI. */
@Composable
internal fun CollectHost(
    ui: CollectUi, c: CollectController, state: CollectState, work: ProjectWork, onGoTo: (List<LatLon>) -> Unit,
    position: PositionState = PositionState(),
    /** Imported vector overlays, for AR. */
    vectors: List<VectorOverlay> = emptyList(),
    mapCentre: () -> LatLon? = { null },
    message: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val say by rememberUpdatedState(message)

    LaunchedEffect(c) { c.restore() }
    // While the 123Map camera is open its own notices replace the snackbar, which the camera covers.
    var cameraNotice by remember { mutableStateOf<CameraNotice?>(null) }
    val tell: (String) -> Unit = { text -> if (ui.capture?.let { it.size == 4 && it[3].isEmpty() } == true) cameraNotice = CameraNotice(text) else say(text) }
    val texts = collectMessageTexts()
    val currentTexts by rememberUpdatedState(texts)
    LaunchedEffect(c) {
        c.events.collect { e ->
            when (e) {
                is CollectEvent.OpenForm -> ui.form = e.ref
                is CollectEvent.Message -> tell(currentTexts.getValue(e.message))
            }
        }
    }
    BackHandler(enabled = ui.mapEdit != null || ui.panel || ui.measure != null || ui.stake != null || ui.pin != null) {
        when {
            ui.mapEdit != null -> ui.mapEdit = null
            ui.measure != null -> ui.measure = null
            ui.stake != null -> ui.stake = null
            ui.pin != null -> ui.pin = null
            else -> { ui.panel = false; ui.tapMode = false }
        }
    }

    val noApp = stringResource(R.string.msg_no_app)
    val failed = stringResource(R.string.msg_export_failed)
    val saved = stringResource(R.string.msg_export_saved)

    val outside = stringResource(R.string.msg_export_outside)
    val dxfMetres = stringResource(R.string.export_dxf_metres)
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val files = work.forFolder
        work.forFolder = emptyList()
        if (tree != null && files.isNotEmpty()) scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { saveToFolder(context, tree, files) } }
            say(r.fold({ saved.format(it) }, { failed }))
        }
    }
    // Always registered: a document picked while the activity was recreated still arrives.
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) work.restore(uri) }
    val importTemplate = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) work.importTemplate(uri, LAYER_COLORS.first()) }
    LaunchedEffect(work) {
        work.events.collect { e ->
            when (e) {
                is ProjectWork.Event.Say -> say(if (e.arg == null) context.getString(e.text) else context.getString(e.text, e.arg))
                is ProjectWork.Event.Share -> runCatching { context.startActivity(shareIntent(context, e.files)) }.onFailure { say(noApp) }
                is ProjectWork.Event.ToFolder -> runCatching { pickFolder.launch(null) }.onFailure { work.forFolder = emptyList(); say(noApp) }
            }
        }
    }

    // ---- media ----
    val photoSaved = stringResource(R.string.msg_photo_saved)
    val photoFailed = stringResource(R.string.msg_photo_failed)
    val cameraFailed = stringResource(R.string.msg_camera_failed)
    val openProjectFirst = stringResource(R.string.msg_track_needs_project)
    val prefs = LocalPrefs.current
    val stampTexts = rememberStampTexts()
    var developing by remember { mutableStateOf(false) }

    /** What the stamp and EXIF of a picture for [cap] (layer, feature, field, …) record. */
    fun stampInfo(cap: List<String>, at: Vertex?, heading: Float?, time: Long): StampInfo {
        val project = c.currentDb()?.project
        val subject = if (cap[2] == PHOTO_POINT) null else {
            val layer = state.layers.firstOrNull { it.meta.uuid == cap[0] }
            val feature = state.feature(FeatureRef(cap[0], cap[1]))
            listOfNotNull(layer?.name, feature?.name?.takeIf { it.isNotBlank() }).joinToString(" / ").takeIf { it.isNotEmpty() }
        }
        return StampInfo(at, heading, time, project = project?.name, projectInfo = project?.info.orEmpty(), subject = subject)
    }

    /** [raw] becomes the field photo [file]: upright, stamped as set, geotagged, copied to the gallery. False on failure. */
    suspend fun develop(raw: File, file: File, info: StampInfo, windTag: Pair<String, String>? = null): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            FieldPhoto.finish(context, raw, file, info, if (prefs.stamp) stampLines(info, prefs, stampTexts) else null, windTag)
            if (prefs.galleryCopy) copyToGallery(context, file, galleryName(info.project, info.time))
        }.isSuccess
    }

    fun captured(ok: Boolean) {
        val cap = ui.capture ?: return
        ui.capture = null
        val (layer, feature, field, path) = cap
        val file = c.currentDb()?.let { File(mediaDir(it), path) }
        if (field == PHOTO_POINT) {
            // A picture that was written is kept, whatever the camera app answered; the stamp is added afterwards.
            if (file != null && file.length() > 0) {
                val at = state.photos.firstOrNull { it.fileName == path }?.location
                scope.launch {
                    develop(file, file, stampInfo(cap, at, null, at?.time ?: System.currentTimeMillis()))
                    say(photoSaved)
                }
            } else {
                c.discardPhoto(path)
                file?.delete()
            }
            return
        }
        if (ok && file != null && file.length() > 0) {
            if (path.startsWith("foto/")) {
                val info = stampInfo(cap, c.positionVertex(), null, System.currentTimeMillis())
                scope.launch {
                    develop(file, file, info)
                    c.setAttribute(FeatureRef(layer, feature), field, path)
                }
            } else {
                c.setAttribute(FeatureRef(layer, feature), field, path)
            }
        } else {
            file?.delete()
        }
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

    /** The phone's camera app for [target] (layer, feature, field); the stamp follows in [captured]. */
    fun systemCamera(target: List<String>) {
        val db = c.currentDb() ?: return
        val at = if (target[2] == PHOTO_POINT) c.photoVertex() ?: return else null
        val (path, file) = newMediaFile(db, "foto", "jpg")
        if (at != null) c.addPhoto(path, at)
        ui.capture = target + path
        try {
            takePhoto.launch(fileUri(context, file))
        } catch (e: ActivityNotFoundException) {
            ui.capture = null
            if (at != null) c.discardPhoto(path)
            file.delete()
            say(noApp)
        }
    }

    // The 123Map camera is open while the capture has no file yet; that survives rotation like the rest.
    var askedFor by remember { mutableStateOf<List<String>?>(null) }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val target = askedFor ?: return@rememberLauncherForActivityResult
        askedFor = null
        if (granted) ui.capture = target + "" else systemCamera(target)
    }
    fun openCamera(target: List<String>) {
        when {
            prefs.systemCamera -> systemCamera(target)
            target[2] == PHOTO_POINT && c.photoVertex() == null -> Unit
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED -> ui.capture = target + ""
            else -> {
                askedFor = target
                cameraPermission.launch(Manifest.permission.CAMERA)
            }
        }
    }

    // UBST: four winds from one point; the position is that of the first tap, the sheet opens when all four are in.
    var ubst by remember { mutableStateOf<UbstRun?>(null) }
    var openSheet by remember { mutableStateOf<String?>(null) }
    val windNames = Wind.entries.associateWith { w ->
        stringResource(when (w) { Wind.NORTH -> R.string.wind_north; Wind.EAST -> R.string.wind_east; Wind.SOUTH -> R.string.wind_south; Wind.WEST -> R.string.wind_west })
    }
    val ubstSaved = stringResource(R.string.ubst_saved)
    fun cancelUbst() {
        val run = ubst ?: return
        ubst = null
        c.currentDb()?.let { db -> File(mediaDir(db), ubstSheetPath(run.time)).parentFile?.deleteRecursively() }
    }
    openSheet?.let { path ->
        LaunchedEffect(path, state.photos) {
            state.photos.firstOrNull { it.fileName == path }?.let { ui.photo = it.meta.uuid; openSheet = null }
        }
    }

    if (ui.takePhoto) LaunchedEffect(Unit) {
        ui.takePhoto = false
        if (c.currentDb() == null) say(openProjectFirst) else openCamera(listOf("", "", PHOTO_POINT))
    }
    ui.capture?.takeIf { it.size == 4 && it[3].isEmpty() }?.let { target ->
        val magnetic by produceState<Float?>(null, context) { cameraCompass(context).collect { value = it } }
        val now by produceState(System.currentTimeMillis()) {
            while (true) {
                delay(1000)
                value = System.currentTimeMillis()
            }
        }
        val live = remember(position, now) { c.positionVertex() }
        val heading = magnetic?.let { trueBearing(it, live?.lat, live?.lon, now) }
        val pending = remember { mutableStateOf<StampInfo?>(null) }
        var last by remember { mutableStateOf<File?>(null) }
        var count by remember { mutableIntStateOf(0) }
        FieldCamera(
            lines = if (prefs.stamp) stampLines(stampInfo(target, live, heading, now), prefs, stampTexts) else emptyList(),
            fix = live?.fixQuality ?: FixQuality.NONE,
            fixLabel = stampTexts.fix(live?.fixQuality ?: FixQuality.NONE),
            busy = developing,
            notice = cameraNotice,
            last = last,
            count = count,
            onShutter = {
                val at = ubst?.at ?: c.positionVertex()
                if (target[2] == PHOTO_POINT && at == null) {
                    c.photoVertex()
                    null
                } else {
                    val time = System.currentTimeMillis()
                    pending.value = stampInfo(target, at, magnetic?.let { trueBearing(it, at?.lat, at?.lon, time) }, time)
                    File(context.cacheDir, "camera").apply { mkdirs() }.let { File(it, "raw-$time.jpg") }
                }
            },
            onTaken = { raw ->
                val info = pending.value
                val db = c.currentDb()
                if (info == null || db == null) {
                    raw.delete()
                } else {
                    developing = true
                    val run = ubst
                    if (run != null) scope.launch {
                        val wind = Wind.entries[run.step]
                        val file = File(mediaDir(db), ubstPath(run.time, wind)).apply { parentFile?.mkdirs() }
                        val detail = info.heading?.let { stampTexts.heading.format(it.roundToInt() % 360) } ?: ""
                        val ok = develop(raw, file, info, windNames.getValue(wind) to detail)
                        raw.delete()
                        if (!ok) {
                            developing = false
                            tell(photoFailed)
                            return@launch
                        }
                        if (run.step < Wind.entries.lastIndex) {
                            developing = false
                            ubst = run.copy(step = run.step + 1)
                            return@launch
                        }
                        val sheet = ubstSheetPath(run.time)
                        val made = withContext(Dispatchers.IO) {
                            runCatching {
                                val tmp = File(mediaDir(db), "$sheet.part.jpg")
                                UbstSheet.write(Wind.entries.map { File(mediaDir(db), ubstPath(run.time, it)) }, tmp)
                                FieldPhoto.finish(context, tmp, File(mediaDir(db), sheet), info.copy(heading = null, time = run.time), null)
                                tmp.delete()
                            }.isSuccess
                        }
                        developing = false
                        ubst = null
                        if (made) {
                            c.addPhoto(sheet, run.at)
                            openSheet = sheet
                            ui.capture = null
                            say(ubstSaved)
                        } else {
                            tell(photoFailed)
                        }
                    } else scope.launch {
                        val (path, file) = newMediaFile(db, "foto", "jpg")
                        val ok = develop(raw, file, info)
                        raw.delete()
                        developing = false
                        when {
                            !ok -> { file.delete(); tell(photoFailed) }
                            // Photo points come in series: the camera stays open for the next one.
                            target[2] == PHOTO_POINT -> {
                                c.addPhoto(path, info.at!!)
                                last = file
                                count++
                                tell(photoSaved)
                            }
                            else -> { c.setAttribute(FeatureRef(target[0], target[1]), target[2], path); ui.capture = null }
                        }
                    }
                }
            },
            onFailed = { starting ->
                if (starting) { ui.capture = null; say(cameraFailed) } else tell(photoFailed)
            },
            onClose = { if (!developing) { cancelUbst(); ui.capture = null } },
            onUbst = if (target[2] == PHOTO_POINT) {
                { c.photoVertex()?.let { at -> ubst = UbstRun(at, System.currentTimeMillis()) } }
            } else {
                null
            },
            guide = ubst?.let { run ->
                val wind = Wind.entries[run.step]
                UbstGuide(windNames.getValue(wind), run.step + 1, ubstTurn(wind, heading), onCancel = { if (!developing) cancelUbst() })
            },
        )
    }
    ui.photo?.let { uuid ->
        val p = state.photos.firstOrNull { it.meta.uuid == uuid }
        if (p == null) {
            LaunchedEffect(uuid) { ui.photo = null }
        } else {
            PhotoPointDialog(
                p, c.currentDb()?.let(::mediaDir),
                onSave = { c.updatePhoto(uuid, it); ui.photo = null },
                onDelete = { c.deletePhoto(uuid); ui.photo = null },
                onStakeout = { name -> ui.photo = null; ui.stakeOut(StakeTarget.of(name, p.location)) },
                onClose = { ui.photo = null },
            )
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
                        if (db != null && field.type == AttributeType.PHOTO) {
                            openCamera(listOf(ref.layer, ref.feature, field.meta.uuid))
                        } else if (db != null) {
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

    // ---- finding and navigating (R5) ----
    if (ui.findCoordinate) {
        FindCoordinateDialog(
            onGo = { at, label -> ui.findCoordinate = false; ui.pin = FoundPin(at, label); onGoTo(listOf(at)) },
            onClose = { ui.findCoordinate = false },
        )
    }
    val hereLat = position.lat
    val hereLon = position.lon
    val here = if (position.hasPosition && hereLat != null && hereLon != null) LatLon(hereLat, hereLon) else null
    if (ui.navigateTo) {
        NavigateToDialog(
            state, here, remember { mapCentre() },
            onStakeout = { ui.navigateTo = false; ui.stakeOut(it) },
            onAr = { ui.navigateTo = false; ui.ar = it },
            onClose = { ui.navigateTo = false },
        )
    }
    ui.ar?.let { request ->
        val visible = vectors.filter { it.visible }
        val overlays by produceState(emptyList<OverlayShapes>(), visible) { value = withContext(Dispatchers.IO) { visible.map(::readOverlayShapes) } }
        val settings by c.settings.collectAsStateWithLifecycle()
        ArScreen(
            ArSources(state, state.photos, overlays), position, request,
            onStakeout = { ui.ar = null; ui.stakeOut(it) }, onClose = { ui.ar = null }, antennaHeight = settings.antennaHeight,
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
            more = run {
                LaunchedEffect(Unit) { work.refreshTemplates() }
                val list by work.templateList.collectAsStateWithLifecycle()
                projectActions(
                    ui, c, work, list, pickFolder = { pickFolder.launch(null) },
                    launch = { block -> runCatching(block).onFailure { say(noApp) } },
                    restore = { restore.launch(arrayOf("*/*")) }, importTemplate = { importTemplate.launch(arrayOf("*/*")) },
                )
            },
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
                    r.onSuccess { files -> work.deliver(files, toFolder) }.onFailure { e ->
                        say(if (e is ExportException && e.error == ExportError.OUTSIDE_CRS) outside.format(e.count) else if (e is ExportException && e.error == ExportError.CRS_NOT_PROJECTED) dxfMetres else failed)
                    }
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

/** [CollectUi.capture] field of a photo point rather than an attribute. */
internal const val PHOTO_POINT = "photo-point"

internal fun stakeTarget(layer: Layer, f: Feature, v: Vertex): StakeTarget {
    val name = f.name.ifBlank { layer.name }
    return StakeTarget.of(if (f.geometryType == GeometryType.POINT) name else "$name #${f.orderedVertices().indexOfFirst { it.meta.uuid == v.meta.uuid } + 1}", v)
}

/** Duplicate, back up, restore and templates (P-01, P-05, P-07); the work itself runs in [ProjectWork]. */
private fun projectActions(ui: CollectUi, c: CollectController, work: ProjectWork, templates: List<TemplateSummary>, pickFolder: () -> Unit, launch: (() -> Unit) -> Unit, restore: () -> Unit, importTemplate: () -> Unit) =
    ProjectActions(
        templates = templates,
        onAttributes = { ui.attributes = true },
        onDuplicate = work::duplicate,
        onBackup = { uuid, toFolder -> work.backup(uuid, toFolder) },
        onRestore = { launch(restore) },
        onSaveTemplate = work::saveTemplate,
        onCreateFrom = { id, name -> c.createProject { s -> work.createFromTemplate(s, id, name) }; ui.projects = false },
        onImportTemplate = { launch(importTemplate) },
        onShareTemplate = work::shareTemplate,
        onDeleteTemplate = work::deleteTemplate,
    )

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

/** A UBST set in progress: where it is taken, its folder time, and the wind to take next. */
internal data class UbstRun(val at: Vertex, val time: Long, val step: Int = 0)
