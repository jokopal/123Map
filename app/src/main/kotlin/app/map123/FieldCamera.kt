package app.map123

import kotlin.math.roundToInt
import androidx.compose.material3.TextButton
import androidx.compose.runtime.produceState
import android.media.MediaActionSound
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.alpha
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import androidx.compose.foundation.layout.offset
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FlashAuto
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.map123.core.designsystem.NumberType
import app.map123.core.designsystem.fixColor
import app.map123.core.designsystem.onFixColor
import app.map123.core.model.FixQuality
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.File
import kotlin.math.atan2
import kotlin.math.hypot
import app.map123.core.designsystem.R as DR

private const val PLUM = 0xFF4A1F5E
private const val LILAC = 0xFFD7BCE8

/**
 * The 123Map field camera (R2): live preview in a corner-bracket viewfinder, the stamp as it will be burnt in, and
 * one shutter. [onShutter] answers the file the picture goes to, or null to refuse (no position for a photo point); [onTaken] gets that file once written. [busy] holds the shutter
 * while the previous picture is processed. [onFailed] tells whether the camera could not start or one picture failed.
 */
@Composable
internal fun FieldCamera(
    lines: List<String>,
    fix: FixQuality,
    fixLabel: String,
    busy: Boolean,
    /** Last word to show over the preview (saved, failed, waiting for a position); a new [CameraNotice.id] shows it again. */
    notice: CameraNotice?,
    /** The last picture taken in this session and how many there are, for the corner thumbnail. */
    last: File?,
    count: Int,
    onShutter: () -> File?,
    onTaken: (File) -> Unit,
    onFailed: (starting: Boolean) -> Unit,
    onClose: () -> Unit,
    /** Starts a UBST set (four winds from this point); null hides the button. */
    onUbst: (() -> Unit)? = null,
    /** The UBST set being taken: which wind to face and how far to turn. */
    guide: UbstGuide? = null,
) {
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val context = LocalContext.current
        val view = LocalView.current
        val lifecycle = LocalLifecycleOwner.current
        val failed by rememberUpdatedState(onFailed)
        val taken by rememberUpdatedState(onTaken)
        var flash by rememberSaveable { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
        var shooting by remember { mutableStateOf(false) }
        var preview by remember { mutableStateOf<PreviewView?>(null) }
        val scope = rememberCoroutineScope()
        val haptics = LocalHapticFeedback.current
        val flashOverlay = remember { Animatable(0f) }
        val sound = remember { MediaActionSound().apply { load(MediaActionSound.SHUTTER_CLICK) } }
        DisposableEffect(sound) { onDispose { sound.release() } }
        val selector = remember {
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(4032, 3024), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build()
        }
        val capture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setResolutionSelector(selector).build() }
        LaunchedEffect(flash) { capture.flashMode = flash }

        // The screen stays as it is while the camera is open; the picture still follows how the phone is held.
        DisposableEffect(Unit) {
            val activity = context.findActivity()
            val before = activity?.requestedOrientation
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
            view.keepScreenOn = true
            val turn = object : OrientationEventListener(context) {
                override fun onOrientationChanged(o: Int) {
                    if (o == ORIENTATION_UNKNOWN) return
                    capture.targetRotation = when (o) {
                        in 45..134 -> Surface.ROTATION_270
                        in 135..224 -> Surface.ROTATION_180
                        in 225..314 -> Surface.ROTATION_90
                        else -> Surface.ROTATION_0
                    }
                }
            }
            turn.enable()
            onDispose {
                turn.disable()
                view.keepScreenOn = false
                activity?.requestedOrientation = before ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        val target = preview
        if (target != null) DisposableEffect(target, lifecycle) {
            var provider: ProcessCameraProvider? = null
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                runCatching {
                    val p = future.get()
                    provider = p
                    val use = Preview.Builder().setResolutionSelector(selector).build().also { it.setSurfaceProvider(target.surfaceProvider) }
                    p.unbindAll()
                    p.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, use, capture)
                }.onFailure { failed(true) }
            }, ContextCompat.getMainExecutor(context))
            onDispose { provider?.unbindAll() }
        }

        fun shoot() {
            if (shooting || busy) return
            val file = onShutter() ?: return
            shooting = true
            // The picture is taken now: sound, a tap in the hand, and the screen blinks.
            sound.play(MediaActionSound.SHUTTER_CLICK)
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch {
                flashOverlay.snapTo(0.85f)
                flashOverlay.animateTo(0f, tween(260))
            }
            capture.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        shooting = false
                        taken(file)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        shooting = false
                        file.delete()
                        failed(false)
                    }
                },
            )
        }

        Box(Modifier.fillMaxSize().background(Color.Black).testTag("field_camera")) {
            AndroidView(
                factory = { ctx -> PreviewView(ctx).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }.also { preview = it } },
                modifier = Modifier.fillMaxSize(),
            )
            Viewfinder(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 120.dp))
            Box(Modifier.fillMaxSize().alpha(flashOverlay.value).background(Color.White))
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClose, Modifier.testTag("camera_close")) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close), tint = Color.White) }
                    Spacer(Modifier.weight(1f))
                    Text(
                        fixLabel, Modifier.background(fixColor(fix), RoundedCornerShape(5.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                        color = onFixColor(fix), style = MaterialTheme.typography.labelMedium,
                    )
                    Spacer(Modifier.weight(1f))
                    IconButton({ flash = nextFlash(flash) }, Modifier.testTag("camera_flash")) {
                        Icon(
                            when (flash) {
                                ImageCapture.FLASH_MODE_ON -> Icons.Outlined.FlashOn
                                ImageCapture.FLASH_MODE_AUTO -> Icons.Outlined.FlashAuto
                                else -> Icons.Outlined.FlashOff
                            },
                            stringResource(R.string.cd_flash), tint = Color.White,
                        )
                    }
                }
                Notice(notice)
                guide?.let { GuideCard(it) }
                Spacer(Modifier.weight(1f))
                StampPreview(lines)
                Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    LastPhoto(last, count, Modifier.align(Alignment.CenterStart).padding(start = 24.dp))
                    val chip = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp).background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                    when {
                        guide != null -> TextButton(guide.onCancel, chip.testTag("ubst_cancel")) { Text(stringResource(R.string.action_cancel), color = Color.White) }
                        onUbst != null -> TextButton(onUbst, chip.testTag("camera_ubst")) {
                            Text(stringResource(R.string.ubst_button), color = Color.White, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    val working = busy || shooting
                    // Dark ring behind the white button, so it shows against a bright scene.
                    Box(Modifier.size(88.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape))
                    Box(
                        Modifier
                            .size(76.dp)
                            .border(4.dp, Color.White, CircleShape)
                            .padding(8.dp)
                            .background(if (working) Color.White.copy(alpha = 0.4f) else Color.White, CircleShape)
                            .clickable(enabled = !working, role = Role.Button, onClickLabel = stringResource(R.string.cd_shutter)) { shoot() }
                            .testTag("camera_shutter"),
                        contentAlignment = Alignment.Center,
                    ) { if (working) CircularProgressIndicator(Modifier.size(32.dp), color = Color(PLUM), strokeWidth = 3.dp) }
                }
            }
        }
    }
}

/** What the camera shows while a UBST set is taken. [turn]: degrees to the right (negative left), null without a compass. */
internal data class UbstGuide(val wind: String, val step: Int, val turn: Double?, val onCancel: () -> Unit)

@Composable
private fun GuideCard(g: UbstGuide) {
    val aligned = ubstAligned(g.turn)
    val turn = g.turn
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp)
            .background(if (aligned) Color(0xE02E7D32) else Color(0xCC000000), RoundedCornerShape(12.dp)).padding(12.dp).testTag("ubst_guide"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.ubst_face, g.wind, g.step), color = Color.White, style = MaterialTheme.typography.titleLarge)
        Text(
            when {
                turn == null -> stringResource(R.string.ubst_no_compass)
                aligned -> stringResource(R.string.ubst_aligned)
                turn > 0 -> stringResource(R.string.ubst_turn_right, turn.roundToInt())
                else -> stringResource(R.string.ubst_turn_left, (-turn).roundToInt())
            },
            color = Color.White, style = MaterialTheme.typography.bodyLarge,
        )
    }
}

/** A word over the camera preview; [id] tells two equal words apart. */
internal data class CameraNotice(val text: String, val id: Long = System.nanoTime())

/** Shows [notice] for a moment under the top bar. */
@Composable
private fun Notice(notice: CameraNotice?) {
    var shown by remember { mutableStateOf<CameraNotice?>(null) }
    LaunchedEffect(notice?.id) {
        shown = notice
        delay(2500)
        shown = null
    }
    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
        shown?.let {
            Text(
                it.text, Modifier.background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 8.dp).testTag("camera_notice"),
                color = Color.White, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** The picture just taken, small, with the number taken so far. */
@Composable
private fun LastPhoto(file: File?, count: Int, modifier: Modifier) {
    if (file == null) return
    val bitmap by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { thumbnail(file) } }
    Box(modifier.size(56.dp).testTag("camera_last")) {
        bitmap?.let {
            Image(
                it.asImageBitmap(), null, Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).border(2.dp, Color.White, RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
            )
        }
        if (count > 1) {
            Text(
                count.toString(), Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp).background(Color(PLUM), CircleShape).padding(horizontal = 6.dp, vertical = 1.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

private fun nextFlash(mode: Int) = when (mode) {
    ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
    else -> ImageCapture.FLASH_MODE_OFF
}

/** The stamp as the photo will carry it, live. */
@Composable
private fun StampPreview(lines: List<String>) {
    Row(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.72f)).padding(10.dp).testTag("stamp_preview"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(40.dp).background(Color(PLUM), RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
                Icon(painterResource(DR.drawable.ic_123map_mark), null, Modifier.size(28.dp), tint = Color.White)
            }
            Text("123Map", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            lines.forEachIndexed { i, line ->
                Text(
                    // The photo is wider than the screen: a line that fits there may need two here.
                    line, color = Color.White, style = NumberType.coordSmall, fontWeight = if (i == 0) FontWeight.Bold else null,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Corner brackets, the brand's frame for anything being measured or aimed at. */
@Composable
private fun Viewfinder(modifier: Modifier) {
    Canvas(modifier) {
        val arm = size.minDimension * 0.12f
        val stroke = 2.dp.toPx()
        val c = Color(LILAC)
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawLine(c, Offset(x, y), Offset(x + dx * arm, y), stroke, StrokeCap.Square)
            drawLine(c, Offset(x, y), Offset(x, y + dy * arm), stroke, StrokeCap.Square)
        }
        corner(0f, 0f, 1f, 1f)
        corner(size.width, 0f, -1f, 1f)
        corner(0f, size.height, 1f, -1f)
        corner(size.width, size.height, -1f, -1f)
        val mid = Offset(size.width / 2, size.height / 2)
        drawLine(c, mid.copy(x = mid.x - arm / 3), mid.copy(x = mid.x + arm / 3), stroke / 2)
        drawLine(c, mid.copy(y = mid.y - arm / 3), mid.copy(y = mid.y + arm / 3), stroke / 2)
    }
}

/**
 * Magnetic direction the back camera looks in, whatever way the phone is held upright; with the phone lying flat,
 * where its top points. Emits nothing on phones without the sensor.
 */
internal fun cameraCompass(context: Context): Flow<Float> = callbackFlow {
    val manager = context.getSystemService(SensorManager::class.java)
    val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    if (manager == null || sensor == null) {
        awaitClose { }
        return@callbackFlow
    }
    val r = FloatArray(9)
    var smooth: Float? = null
    val listener = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            SensorManager.getRotationMatrixFromVector(r, if (e.values.size > 4) e.values.copyOf(4) else e.values)
            smooth = smoothAngle(smooth, cameraAzimuth(r), 0.25f)
            trySend(smooth!!)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
    awaitClose { manager.unregisterListener(listener) }
}

/**
 * Azimuth (degrees, east of north) of the back camera's axis, the phone's -Z, from a rotation matrix of device to
 * world (X east, Y north, Z up). Near flat that axis points at the ground, so the phone's top (+Y) is used instead.
 */
internal fun cameraAzimuth(r: FloatArray): Float {
    val east = -r[2]
    val north = -r[5]
    val (x, y) = if (hypot(east, north) >= 0.35f) east to north else r[1] to r[4]
    return ((Math.toDegrees(atan2(x, y).toDouble()).toFloat()) + 360) % 360
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The stamp's words from the resources. */
@Composable
internal fun rememberStampTexts(): StampTexts {
    val none = stringResource(R.string.stamp_no_position)
    val msl = stringResource(R.string.live_height_msl)
    val ellipsoid = stringResource(R.string.live_height_ellipsoid)
    val heading = stringResource(R.string.stamp_heading)
    val project = stringResource(R.string.stamp_project)
    val rtk = stringResource(DR.string.gnss_fix_rtk)
    val float = stringResource(DR.string.gnss_fix_float)
    val dgps = stringResource(DR.string.gnss_fix_dgps)
    val single = stringResource(DR.string.gnss_fix_single)
    val noFix = stringResource(DR.string.gnss_none)
    return remember(none, msl, ellipsoid, heading, project, rtk, float, dgps, single, noFix) {
        StampTexts(none, msl, ellipsoid, heading, project) { fix ->
            when (fix) {
                FixQuality.RTK_FIX -> rtk
                FixQuality.RTK_FLOAT -> float
                FixQuality.DGPS, FixQuality.PPS -> dgps
                FixQuality.SINGLE, FixQuality.ESTIMATED -> single
                else -> noFix
            }
        }
    }
}
