package app.map123

import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import app.map123.core.geo.Geodesy
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.NumberType
import app.map123.core.designsystem.Tokens
import app.map123.core.designsystem.fixColor
import app.map123.core.designsystem.onFixColor
import app.map123.core.model.LatLon
import app.map123.core.model.PhotoPoint
import app.map123.feature.collect.CollectState
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What AR opens on: a point to walk to, or a line to follow (its [ArLine.id]). */
internal data class ArRequest(val target: StakeTarget? = null, val lineId: String? = null) {
    fun encode() = (lineId ?: "") + "|" + (target?.encode() ?: "")

    companion object {
        fun decode(s: String): ArRequest? {
            if (s.isEmpty()) return null
            val parts = s.split('|', limit = 2)
            return ArRequest(StakeTarget.decode(parts.getOrElse(1) { "" }), parts[0].ifEmpty { null })
        }
    }
}

/** Everything AR may draw; the scene around the phone is cut from it. */
internal data class ArSources(val state: CollectState, val photos: List<PhotoPoint> = emptyList(), val overlays: List<OverlayShapes> = emptyList())

/** The phone's orientation: rotation matrix device → east/north/up, remapped to the display; [reliable] = compass calibrated. */
internal class ArPose(val matrix: FloatArray, val reliable: Boolean)

internal interface PoseSource {
    fun available(context: Context): Boolean = true
    fun poses(context: Context, rotation: () -> Int): Flow<ArPose>
}

/** The rotation-vector sensor (gyroscope, accelerometer and compass fused by the phone), smoothed a little. */
internal object SensorPose : PoseSource {
    override fun available(context: Context) = context.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null

    override fun poses(context: Context, rotation: () -> Int): Flow<ArPose> = callbackFlow {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (manager == null || sensor == null) {
            awaitClose { }
            return@callbackFlow
        }
        val raw = FloatArray(9)
        val turned = FloatArray(9)
        val smooth = FloatArray(9)
        var first = true
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(raw, if (e.values.size > 4) e.values.copyOf(4) else e.values)
                val (x, y) = when (rotation()) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(raw, x, y, turned)
                for (i in 0 until 9) smooth[i] = if (first) turned[i] else smooth[i] * 0.8f + turned[i] * 0.2f
                first = false
                trySend(ArPose(orthonormal(smooth), e.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM))
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        awaitClose { manager.unregisterListener(listener) }
    }
}

/** Averaged rotation matrices drift from being rotations; Gram-Schmidt on the columns puts them back. */
internal fun orthonormal(m: FloatArray): FloatArray {
    fun norm(v: FloatArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).let { l -> if (l == 0f) v else FloatArray(3) { v[it] / l } }
    val x = norm(floatArrayOf(m[0], m[3], m[6]))
    val c1 = floatArrayOf(m[1], m[4], m[7])
    val d = x[0] * c1[0] + x[1] * c1[1] + x[2] * c1[2]
    val y = norm(FloatArray(3) { c1[it] - d * x[it] })
    val z = floatArrayOf(x[1] * y[2] - x[2] * y[1], x[2] * y[0] - x[0] * y[2], x[0] * y[1] - x[1] * y[0])
    return floatArrayOf(x[0], y[0], z[0], x[1], y[1], z[1], x[2], y[2], z[2])
}

/** Field of view of the back camera's 4:3 stream, degrees along its long and short side; null when unknown. */
internal fun backCameraFov(context: Context): Pair<Float, Float>? = runCatching {
    val m = context.getSystemService(CameraManager::class.java) ?: return null
    val id = m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: return null
    val c = m.getCameraCharacteristics(id)
    val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
    val f = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
    val long = max(size.width, size.height)
    val short = long * 3 / 4
    Math.toDegrees(2 * atan(long / (2.0 * f))).toFloat() to Math.toDegrees(2 * atan(short / (2.0 * f))).toFloat()
}.getOrNull()

/** Focal length in pixels of the preview filling (and cropping to) a [w] × [h] view. */
internal fun arFocal(fov: Pair<Float, Float>, w: Float, h: Float): Float {
    val (hf, vf) = if (w >= h) fov.first to fov.second else fov.second to fov.first
    return max(focalPx(hf, w), focalPx(vf, h))
}

/** Lengths in AR: a phone compass does not deserve centimetres. */
internal fun arDistance(m: Double, units: Units): String =
    if (units == Units.METRIC && m < 1000) String.format(Locale.ROOT, "%.1f m", m) else formatLength(m, units)

internal fun rangeLabel(m: Int, units: Units): String = when (units) {
    Units.METRIC -> if (m < 1000) "$m m" else "${m / 1000} km"
    Units.IMPERIAL -> if (m < 1000) "${((m / 0.3048) / 5).roundToInt() * 5} ft" else String.format(Locale.ROOT, "%.1f mi", m / 1609.344)
}

internal val AR_RANGES = listOf(100, 300, 1000)

/** The live camera image alone (no capture), filling and cropping to the view. */
@Composable
internal fun ArCameraPreview(modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var view by remember { mutableStateOf<PreviewView?>(null) }
    val target = view
    if (target != null) DisposableEffect(target, lifecycle) {
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            runCatching {
                val p = future.get()
                provider = p
                val selector = ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(Size(1440, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                    .build()
                val preview = Preview.Builder().setResolutionSelector(selector).build().also { it.setSurfaceProvider(target.surfaceProvider) }
                p.unbindAll()
                p.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview)
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose { provider?.unbindAll() }
    }
    AndroidView(
        factory = { ctx -> PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }.also { view = it } },
        modifier = modifier,
    )
}

private val Plum = Color(Tokens.mapAccent)
private const val ARROW_M = 0.6
private val Paper = Color(0xF2FBF8F1)
private val Ink = Color(0xFF1F1A24)

/**
 * AR navigation (R5): the camera image with the project's points standing on the ground, its lines lying on it, and a
 * 3D arrow to the chosen point or along the chosen line. Built on the phone's own sensors, no ARCore; it gets the
 * surveyor close, the RTK stakeout does the last metres.
 */
@Composable
internal fun ArScreen(
    sources: ArSources,
    position: PositionState,
    request: ArRequest,
    onStakeout: (StakeTarget) -> Unit,
    onClose: () -> Unit,
    antennaHeight: Double = 0.0,
    pose: PoseSource = SensorPose,
    camera: @Composable (Modifier) -> Unit = { ArCameraPreview(it) },
    fov: Pair<Float, Float>? = null,
    needsCamera: Boolean = true,
) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        ArContent(sources, position, request, onStakeout, onClose, antennaHeight, pose, camera, fov, needsCamera)
    }
}

@Composable
internal fun ArContent(
    sources: ArSources,
    position: PositionState,
    request: ArRequest,
    onStakeout: (StakeTarget) -> Unit,
    onClose: () -> Unit,
    antennaHeight: Double = 0.0,
    pose: PoseSource = SensorPose,
    camera: @Composable (Modifier) -> Unit = { ArCameraPreview(it) },
    fov: Pair<Float, Float>? = null,
    needsCamera: Boolean = true,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val units = LocalPrefs.current.units
    val texts = rememberStampTexts()

    var range by rememberSaveable { mutableStateOf(300) }
    var targetCode by rememberSaveable { mutableStateOf(request.target?.encode()) }
    var lineId by rememberSaveable { mutableStateOf(request.lineId) }
    var reversed by rememberSaveable { mutableStateOf(false) }
    var linesOpen by remember { mutableStateOf(false) }
    val target = targetCode?.let { StakeTarget.decode(it) }

    // The screen stays as it is while AR is open, and on.
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            activity?.requestedOrientation = before ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    var cameraAllowed by remember { mutableStateOf(!needsCamera || ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { cameraAllowed = it }
    LaunchedEffect(Unit) { if (!cameraAllowed) ask.launch(Manifest.permission.CAMERA) }

    val hasSensor = remember(pose) { pose.available(context) }
    val current by produceState<ArPose?>(null, pose) { pose.poses(context) { view.display?.rotation ?: Surface.ROTATION_0 }.collect { value = it } }
    val lensFov = remember(fov) { fov ?: backCameraFov(context) ?: (FALLBACK_HFOV to FALLBACK_VFOV) }

    val lat = position.lat
    val lon = position.lon
    val here = if (position.hasPosition && lat != null && lon != null) LatLon(lat, lon) else null
    // The scene is cut again after about 2 m of walking, not on every fix.
    val anchorKey = here?.let { Math.round(it.lat * 50_000) to Math.round(it.lon * 50_000) }
    val anchor = remember(anchorKey) { here }
    val scene = remember(sources, anchor, range, lineId) { anchor?.let { arScene(sources.state, sources.photos, sources.overlays, it, range.toDouble(), lineId) } ?: ArScene() }
    val pinsEnu = remember(scene, anchor) { anchor?.let { a -> scene.pins.map { enu(a, it.place) } }.orEmpty() }
    val linesEnu = remember(scene, anchor) { anchor?.let { a -> scene.lines.map { l -> l.path.map { enu(a, it) } } }.orEmpty() }
    val origin = if (here != null && anchor != null) enu(anchor, here) else Enu(0.0, 0.0, 0.0)
    fun local(p: Enu) = Enu(p.e - origin.e, p.n - origin.n, p.u)

    val followIndex = scene.lines.indexOfFirst { it.id == lineId }
    val followed = scene.lines.getOrNull(followIndex)
    val follow = remember(followIndex, linesEnu, reversed) { linesEnu.getOrNull(followIndex)?.let { PathFollow(it).let { f -> if (reversed) f.reversed() else f } } }
    val path = follow?.at(origin)?.let { s -> s.copy(nearest = local(s.nearest), ahead = local(s.ahead), end = local(s.end)) }
    var off by remember { mutableStateOf(false) }
    LaunchedEffect(path?.offset) { path?.let { off = offRoute(off, it.offset) } }
    val reading = target?.let { stakeReading(it, position, antennaHeight) }
    val goal: Enu? = when {
        target != null && here != null -> enu(here, target.place)
        path != null -> path.ahead
        else -> null
    }
    val arrived = (reading != null && reading.distance <= ARRIVE_M) || path?.atEnd == true
    LaunchedEffect(arrived) { if (arrived) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }

    // What can be walked to, nearest first: AR opens with this list, so nothing has to be picked on the map first.
    val nearby = remember(scene, here) {
        if (here == null) emptyList() else buildList {
            scene.pins.forEachIndexed { i, pin -> add(Nearby(pin.name, Geodesy.distance(here, pin.place), azimuthOf(local(pinsEnu[i])), pin.color, null, pin.target)) }
            scene.lines.forEachIndexed { i, line ->
                val s = PathFollow(linesEnu[i]).at(origin) ?: return@forEachIndexed
                add(Nearby(line.name, s.offset, azimuthOf(local(s.nearest)), line.color, line.id, line.nearestVertexTarget(here)))
            }
        }.sortedBy { it.distance }
    }

    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = Ink)

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF15121A)).testTag("ar_screen")) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        if (cameraAllowed) camera(Modifier.fillMaxSize())
        val m = current?.matrix
        val cam = if (m != null && w > 0 && h > 0) arFocal(lensFov, w, h).let { f -> ArCamera(m, f, f, w, h) } else null
        val reach = range * 1.2

        // Pins in view, nearest first, with their foot and head on the screen.
        data class Shown(val pin: ArPin, val distance: Double, val foot: Offset, val head: Offset)
        val shown = if (cam == null || here == null) emptyList() else scene.pins.mapIndexedNotNull { i, pin ->
            val p = local(pinsEnu[i])
            val foot = cam.project(p) ?: return@mapIndexedNotNull null
            val head = cam.project(p.copy(u = -EYE_M + PIN_M)) ?: return@mapIndexedNotNull null
            val margin = with(density) { 24.dp.toPx() }
            if (head.x < -margin || head.x > w + margin || head.y > h + margin || foot.y < -margin) null
            // The same geodesic distance as the target card, so the numbers agree.
            else Shown(pin, Geodesy.distance(here, pin.place), foot, head)
        }
        val labelled = declutter(shown, { it.head }, with(density) { 56.dp.toPx() })

        Canvas(Modifier.fillMaxSize()) {
            if (cam == null || here == null) return@Canvas
            linesEnu.forEachIndexed { i, pts ->
                val line = scene.lines[i]
                val mine = i == followIndex
                ribbon(cam, pts.map(::local), if (mine) Plum.copy(alpha = 0.85f) else Color(line.color).copy(alpha = 0.5f), reach)
            }
            if (follow != null && path != null) {
                follow.marks(path.chainage, 5.0, 60.0).forEach { (p, d) -> chevron(cam, local(p), d) }
            }
            for (s in shown.asReversed()) {
                val mine = target != null && s.pin.target.name == target.name && Geodesy.distance(s.pin.place, target.place) < 0.5
                val ink = if (mine) Plum else Color(s.pin.color)
                drawLine(Color.White, s.foot, s.head, 4.dp.toPx(), StrokeCap.Round)
                drawLine(ink, s.foot, s.head, 2.dp.toPx(), StrokeCap.Round)
                val r = (16.dp.toPx() * (30 / s.distance).toFloat()).coerceIn(7.dp.toPx(), if (mine) 18.dp.toPx() else 14.dp.toPx())
                drawCircle(ink, r, s.head)
                drawCircle(Color.White, r, s.head, style = Stroke(2.dp.toPx()))
                if (s in labelled) {
                    val text = measurer.measure("${s.pin.name} · ${arDistance(s.distance, units)}", labelStyle, maxLines = 1)
                    val pad = 4.dp.toPx()
                    val tl = Offset(s.head.x - text.size.width / 2f - pad, s.head.y - r - text.size.height - 3 * pad)
                    drawRoundRect(Paper, tl, GSize(text.size.width + 2 * pad, text.size.height + 2 * pad), CornerRadius(4.dp.toPx()))
                    drawText(text, topLeft = Offset(tl.x + pad, tl.y + pad))
                }
            }
            // The circle the phone's GNSS can find: green once you stand in it.
            if (target != null && goal != null) ring(cam, goal, (reading?.distance ?: Double.MAX_VALUE) <= INSIDE_M)
            if (goal != null) navigator(cam, goal)
        }

        // Touch targets over the pins (and what a screen reader reads).
        shown.forEach { s ->
            val half = with(density) { 24.dp.toPx() }
            val label = stringResource(R.string.ar_walk_here)
            Box(
                Modifier.offset { IntOffset((s.head.x - half).roundToInt(), (s.head.y - half).roundToInt()) }.size(48.dp)
                    .semantics { contentDescription = "${s.pin.name}, ${arDistance(s.distance, units)}" }
                    .clickable(onClickLabel = label) { targetCode = s.pin.target.encode(); lineId = null }
                    .testTag("ar_pin_${s.pin.name}"),
            )
        }

        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClose, Modifier.testTag("ar_close")) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), tint = Color.White) }
                Text(stringResource(R.string.ar_title), color = Color.White, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                Text(
                    texts.fix(position.fix), Modifier.background(fixColor(position.fix), RoundedCornerShape(5.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                    color = onFixColor(position.fix), style = MaterialTheme.typography.labelMedium,
                )
                Spacer(Modifier.size(8.dp))
            }
            val reliable = current?.reliable != false
            Text(
                stringResource(if (reliable) R.string.ar_compass_ok else R.string.ar_compass_bad),
                Modifier.padding(horizontal = 12.dp)
                    .background(Color(if (reliable) Tokens.fixRtk else Tokens.fixFloat), RoundedCornerShape(5.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp).testTag("ar_compass"),
                color = if (reliable) Color.White else Ink, style = MaterialTheme.typography.labelMedium,
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
                Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
            ) {
                AR_RANGES.forEach { r ->
                    FilterChip(
                        range == r, { range = r }, { Text(rangeLabel(r, units)) }, Modifier.testTag("ar_range_$r"),
                        colors = FilterChipDefaults.filterChipColors(containerColor = Paper, selectedContainerColor = Color(Tokens.primaryContainer)),
                    )
                }
                Box {
                    FilterChip(
                        followed != null, { linesOpen = true }, { Text(stringResource(R.string.ar_lines)) }, Modifier.testTag("ar_lines"),
                        leadingIcon = { Icon(Icons.Outlined.Route, null, Modifier.size(18.dp)) },
                        colors = FilterChipDefaults.filterChipColors(containerColor = Paper, selectedContainerColor = Color(Tokens.primaryContainer)),
                    )
                    DropdownMenu(linesOpen, { linesOpen = false }) {
                        if (scene.lines.isEmpty()) DropdownMenuItem({ Text(stringResource(R.string.ar_no_lines)) }, {}, enabled = false)
                        val near = scene.lines.indices.sortedBy { i -> linesEnu[i].let { PathFollow(it).at(origin)?.offset ?: Double.MAX_VALUE } }
                        near.forEach { i ->
                            val l = scene.lines[i]
                            DropdownMenuItem(
                                { Text(l.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                { lineId = l.id; targetCode = null; reversed = false; linesOpen = false },
                                Modifier.testTag("ar_line_${l.name}"),
                            )
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.ar_honest), Modifier.padding(horizontal = 12.dp).testTag("ar_honest"),
                color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.weight(1f))
            when {
                !cameraAllowed -> Notice(stringResource(R.string.ar_no_camera), stringResource(R.string.ar_allow_camera)) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }
                !hasSensor -> Notice(stringResource(R.string.ar_no_sensor))
            }
            Card(
                Modifier.padding(12.dp),
                when {
                    here == null -> CardState.Waiting
                    target != null -> CardState.Point(target, reading?.distance ?: 0.0, reading?.azimuth, reading?.up)
                    followed != null && path != null -> CardState.Line(followed.name, path.remaining, path.offset, off, path.atEnd, azimuthOf(path.ahead))
                    else -> CardState.Pick(nearby, rangeLabel(range, units))
                },
                cam?.azimuth, units,
                onStakeout = { target?.let(onStakeout) },
                onReverse = { reversed = !reversed },
                onStop = { targetCode = null; lineId = null },
                onGo = { item ->
                    if (item.lineId != null) { lineId = item.lineId; targetCode = null; reversed = false }
                    else { targetCode = item.target.encode(); lineId = null }
                },
                onStakeTarget = onStakeout,
            )
        }
    }
}

private fun azimuthOf(p: Enu) = (Math.toDegrees(kotlin.math.atan2(p.e, p.n)) + 360) % 360

private sealed interface CardState {
    data object Waiting : CardState
    data class Pick(val nearby: List<Nearby>, val range: String) : CardState
    data class Point(val target: StakeTarget, val distance: Double, val azimuth: Double?, val up: Double?) : CardState
    data class Line(val name: String, val remaining: Double, val offset: Double, val off: Boolean, val atEnd: Boolean, val azimuth: Double) : CardState
}

@Composable
private fun Notice(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Surface(Modifier.padding(horizontal = 12.dp).fillMaxWidth(), color = Paper, shape = RoundedCornerShape(8.dp), border = HairlineBorder) {
        Column(Modifier.padding(12.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Ink)
            if (action != null) OutlinedButton(onAction, Modifier.padding(top = 8.dp)) { Text(action) }
        }
    }
}

@Composable
private fun turnText(azimuth: Double, camera: Float?): String? {
    camera ?: return null
    val rel = relativeTurn(azimuth, camera)
    return when (turnOf(rel)) {
        Turn.AHEAD -> stringResource(R.string.ar_turn_ahead)
        Turn.RIGHT -> stringResource(R.string.ar_turn_right, abs(rel).roundToInt())
        Turn.LEFT -> stringResource(R.string.ar_turn_left, abs(rel).roundToInt())
        Turn.AROUND -> stringResource(R.string.ar_turn_around)
    }
}

@Composable
private fun Card(
    modifier: Modifier, state: CardState, camera: Float?, units: Units,
    onStakeout: () -> Unit, onReverse: () -> Unit, onStop: () -> Unit,
    onGo: (Nearby) -> Unit = {}, onStakeTarget: (StakeTarget) -> Unit = {},
) {
    val inside = state is CardState.Point && state.distance <= INSIDE_M
    val border = if (inside) BorderStroke(3.dp, Color(Tokens.fixRtk)) else HairlineBorder
    Surface(modifier.fillMaxWidth().testTag("ar_card"), color = Paper, shape = RoundedCornerShape(10.dp), border = border) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)) {
            when (state) {
                CardState.Waiting -> Text(stringResource(R.string.msg_waiting_position), Modifier.padding(end = 10.dp).testTag("ar_waiting"), color = Ink)
                is CardState.Pick -> NearbyList(state.nearby, state.range, camera, units, onGo, onStakeTarget)
                is CardState.Point -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(state.target.name, style = MaterialTheme.typography.labelLarge, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(arDistance(state.distance, units), Modifier.testTag("ar_distance"), style = NumberType.coordMedium, color = Ink)
                            // How far ahead and to which side, along the way the phone faces.
                            if (camera != null && state.azimuth != null) {
                                val (fwd, side) = aheadSide(state.distance, state.azimuth, camera)
                                Text(
                                    stringResource(if (fwd >= 0) R.string.ar_ahead else R.string.ar_behind, arDistance(abs(fwd), units)) + " · " +
                                        stringResource(if (side >= 0) R.string.ar_right_by else R.string.ar_left_by, arDistance(abs(side), units)),
                                    Modifier.testTag("ar_offsets"), style = MaterialTheme.typography.bodyLarge, color = Ink,
                                )
                            }
                            if (inside) {
                                Text(
                                    stringResource(R.string.ar_inside, arDistance(INSIDE_M, units)),
                                    Modifier.padding(vertical = 4.dp).background(Color(Tokens.fixRtk), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 8.dp, vertical = 3.dp).testTag("ar_inside"),
                                    color = Color.White, style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            val extra = listOfNotNull(
                                state.azimuth?.let { turnText(it, camera) },
                                state.up?.let { stringResource(R.string.ar_height, (if (it >= 0) "+" else "−") + arDistance(abs(it), units)) },
                            )
                            if (extra.isNotEmpty()) Text(extra.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = Ink)
                        }
                        IconButton(onStop, Modifier.testTag("ar_stop")) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close), tint = Ink) }
                    }
                    if (state.distance <= ARRIVE_M) {
                        Button(onStakeout, Modifier.padding(top = 8.dp, end = 10.dp).fillMaxWidth().testTag("ar_handover")) { Text(stringResource(R.string.ar_handover)) }
                    }
                }
                is CardState.Line -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(state.name, style = MaterialTheme.typography.labelLarge, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (state.atEnd) stringResource(R.string.ar_at_end) else stringResource(R.string.ar_remaining, arDistance(state.remaining, units)),
                            Modifier.testTag("ar_remaining"), style = NumberType.coordMedium, color = Ink,
                        )
                        val note = if (state.off) stringResource(R.string.ar_off_route, arDistance(state.offset, units)) else turnText(state.azimuth, camera)
                        if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = if (state.off) Color(Tokens.fixSingle) else Ink)
                    }
                    IconButton(onReverse, Modifier.testTag("ar_reverse")) { Icon(Icons.Outlined.SwapVert, stringResource(R.string.ar_reverse), tint = Ink) }
                    IconButton(onStop, Modifier.testTag("ar_stop")) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close), tint = Ink) }
                }
            }
        }
    }
}

/** Shortest ground distance from the phone to the segment [a]–[b]. */
private fun segmentDistance(a: Enu, b: Enu): Double {
    val de = b.e - a.e
    val dn = b.n - a.n
    val l2 = de * de + dn * dn
    val t = if (l2 == 0.0) 0.0 else ((-a.e * de - a.n * dn) / l2).coerceIn(0.0, 1.0)
    return hypot(a.e + de * t, a.n + dn * t)
}

/** A band [RIBBON_M] wide lying on the ground along [pts]; segments beyond [reach] are skipped. */
private fun DrawScope.ribbon(cam: ArCamera, pts: List<Enu>, color: Color, reach: Double) {
    val half = RIBBON_M / 2
    for (i in 1 until pts.size) {
        val a = pts[i - 1]
        val b = pts[i]
        val len = hypot(b.e - a.e, b.n - a.n)
        if (len == 0.0 || segmentDistance(a, b) > reach) continue
        val ne = -(b.n - a.n) / len * half
        val nn = (b.e - a.e) / len * half
        val left = cam.projectSegment(Enu(a.e + ne, a.n + nn, a.u), Enu(b.e + ne, b.n + nn, b.u)) ?: continue
        val right = cam.projectSegment(Enu(a.e - ne, a.n - nn, a.u), Enu(b.e - ne, b.n - nn, b.u)) ?: continue
        val p = Path().apply {
            moveTo(left.first.x, left.first.y); lineTo(left.second.x, left.second.y)
            lineTo(right.second.x, right.second.y); lineTo(right.first.x, right.first.y); close()
        }
        drawPath(p, color)
        // Far away the band is a sliver: a line of fixed width keeps it visible.
        val mid = cam.projectSegment(a, b) ?: continue
        drawLine(Color.White.copy(alpha = 0.7f), mid.first, mid.second, 4.dp.toPx(), StrokeCap.Round)
        drawLine(color.copy(alpha = 1f), mid.first, mid.second, 2.dp.toPx(), StrokeCap.Round)
    }
}

/** A white chevron on the ground at [p], pointing along [d]. */
private fun DrawScope.chevron(cam: ArCamera, p: Enu, d: Enu) {
    val s = 0.35
    val v = Enu(d.n, -d.e, 0.0)
    fun at(u: Double, w: Double) = cam.project(Enu(p.e + d.e * u + v.e * w, p.n + d.n * u + v.n * w, p.u))
    val tip = at(s, 0.0) ?: return
    val l = at(-s, -s) ?: return
    val r = at(-s, s) ?: return
    val path = Path().apply { moveTo(l.x, l.y); lineTo(tip.x, tip.y); lineTo(r.x, r.y) }
    drawPath(path, Color.White, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
}

/** The navigator: a raised arrow on the ground 4 m ahead of the camera, turned toward [goal], and a dashed line to it. */
private fun DrawScope.ring(cam: ArCamera, centre: Enu, inside: Boolean) {
    val steps = 48
    val pts = (0..steps).map { i ->
        val a = 2 * Math.PI * i / steps
        Enu(centre.e + INSIDE_M * kotlin.math.cos(a), centre.n + INSIDE_M * kotlin.math.sin(a), -EYE_M)
    }
    val ink = if (inside) Color(Tokens.fixRtk) else Color.White
    val width = (if (inside) 5 else 3).dp.toPx()
    // One stroked path (a new piece where the near plane cuts it), so the circle reads as a line, not a chain.
    val path = Path()
    var last: Offset? = null
    pts.zipWithNext { a, b ->
        val (p, q) = cam.projectSegment(a, b) ?: run { last = null; return@zipWithNext }
        if (last != p) path.moveTo(p.x, p.y)
        path.lineTo(q.x, q.y)
        last = q
    }
    drawPath(path, Color(0xFF2A1036).copy(alpha = 0.6f), style = Stroke(width + 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(path, ink, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.navigator(cam: ArCamera, goal: Enu) {
    val r = cam.pose
    var fe = -r[2].toDouble()
    var fn = -r[5].toDouble()
    if (hypot(fe, fn) < 0.35) { fe = r[1].toDouble(); fn = r[4].toDouble() }
    val fl = hypot(fe, fn).takeIf { it > 0 } ?: return
    val c = Enu(fe / fl * 4, fn / fl * 4, -EYE_M)
    var ue = goal.e - c.e
    var un = goal.n - c.n
    val ul = hypot(ue, un)
    if (ul < 0.01) return
    ue /= ul; un /= ul
    val ve = un
    val vn = -ue
    val shape = listOf(1.0 to 0.0, -0.6 to 0.7, -0.15 to 0.0, -0.6 to -0.7)
    fun outline(lift: Double): Path? {
        val p = Path()
        shape.forEachIndexed { i, (u, v) ->
            val o = cam.project(Enu(c.e + (ue * u + ve * v) * ARROW_M, c.n + (un * u + vn * v) * ARROW_M, c.u + lift)) ?: return null
            if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
        }
        p.close()
        return p
    }
    if (hypot(goal.e, goal.n) > 4.5) {
        cam.projectSegment(Enu(c.e + ue * ARROW_M, c.n + un * ARROW_M, c.u), goal.copy(u = -EYE_M))?.let { (a, b) ->
            drawLine(Color.White.copy(alpha = 0.9f), a, b, 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 8.dp.toPx())))
        }
    }
    outline(0.0)?.let { drawPath(it, Color(0xFF2A1036)) }
    outline(0.18)?.let {
        drawPath(it, Plum)
        drawPath(it, Color.White, style = Stroke(2.dp.toPx()))
    }
    // Off the screen: an arrow at the edge on the side to turn to.
    val seen = cam.project(goal.copy(u = -EYE_M))
    if (seen == null || seen.x < 0 || seen.x > size.width || seen.y < 0 || seen.y > size.height) {
        val rel = relativeTurn(azimuthOf(goal), cam.azimuth)
        val right = rel > 0
        val x = if (right) size.width - 14.dp.toPx() else 14.dp.toPx()
        val y = size.height / 2
        val k = 14.dp.toPx() * if (right) 1 else -1
        val tri = Path().apply { moveTo(x + k * 0.6f, y); lineTo(x - k * 0.6f, y - abs(k)); lineTo(x - k * 0.6f, y + abs(k)); close() }
        drawPath(tri, Plum)
        drawPath(tri, Color.White, style = Stroke(2.dp.toPx()))
    }
}

/** A place in the AR list: a marker to walk to, or a line ([lineId]) to follow; [target] is where stakeout goes. */
internal data class Nearby(val name: String, val distance: Double, val azimuth: Double, val color: Int, val lineId: String?, val target: StakeTarget)

/** The destinations around the phone, nearest first, each with Navigate (in AR) and Stakeout; it folds away to free the view. */
@Composable
private fun NearbyList(items: List<Nearby>, range: String, camera: Float?, units: Units, onGo: (Nearby) -> Unit, onStake: (StakeTarget) -> Unit) {
    var open by rememberSaveable { mutableStateOf(true) }
    Column(Modifier.testTag("ar_list")) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open = !open }.testTag("ar_list_toggle"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ar_nearby, items.size), style = MaterialTheme.typography.labelLarge, color = Ink)
                Text(stringResource(R.string.ar_hint_pick), style = MaterialTheme.typography.bodySmall, color = Ink.copy(alpha = 0.75f))
            }
            Icon(
                if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess,
                stringResource(if (open) R.string.ar_list_hide else R.string.ar_list_show), Modifier.padding(horizontal = 10.dp), tint = Ink,
            )
        }
        if (!open) return@Column
        if (items.isEmpty()) {
            Text(stringResource(R.string.ar_nothing_near, range), Modifier.padding(top = 6.dp, end = 10.dp).testTag("ar_empty"), style = MaterialTheme.typography.bodyMedium, color = Ink)
            return@Column
        }
        Column(Modifier.heightIn(max = 216.dp).verticalScroll(rememberScrollState())) {
            items.forEach { item ->
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("ar_item_${item.name}"), verticalAlignment = Alignment.CenterVertically) {
                    if (item.lineId != null) Icon(Icons.Outlined.Route, null, Modifier.size(18.dp), tint = Color(item.color))
                    else Box(Modifier.padding(4.dp).size(10.dp).background(Color(item.color), CircleShape))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Text(item.name, style = MaterialTheme.typography.labelLarge, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(arDistance(item.distance, units), turnText(item.azimuth, camera)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton({ onStake(item.target) }, Modifier.testTag("ar_item_stake_${item.name}")) { Text(stringResource(R.string.nav_stake)) }
                    FilledTonalButton({ onGo(item) }, Modifier.padding(end = 6.dp).testTag("ar_item_go_${item.name}")) {
                        Text(stringResource(if (item.lineId != null) R.string.ar_follow_short else R.string.ar_go))
                    }
                }
            }
        }
    }
}
