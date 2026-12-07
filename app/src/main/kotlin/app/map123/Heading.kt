package app.map123

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Compass reading against magnetic north; [reliable] = false when the phone asks for calibration. */
data class Compass(val degrees: Float, val reliable: Boolean)

/** Where the top of the screen points. Emits nothing on phones without the sensor. */
internal fun compass(context: Context, rotation: () -> Int): Flow<Compass> = callbackFlow {
    val manager = context.getSystemService(SensorManager::class.java)
    val sensor = manager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    if (manager == null || sensor == null) {
        awaitClose { }
        return@callbackFlow
    }
    val raw = FloatArray(9)
    val turned = FloatArray(9)
    val angles = FloatArray(3)
    var smooth: Float? = null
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
            SensorManager.getOrientation(turned, angles)
            val degrees = Math.toDegrees(angles[0].toDouble()).toFloat()
            smooth = smoothAngle(smooth, degrees, 0.25f)
            trySend(Compass(smooth!!, e.accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM))
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }
    manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
    awaitClose { manager.unregisterListener(listener) }
}

/** Low-pass filter that goes the short way round; [weight] of the new value. Result in [0, 360). */
internal fun smoothAngle(old: Float?, new: Float, weight: Float): Float {
    if (old == null) return (new % 360 + 360) % 360
    val a = Math.toRadians(old.toDouble())
    val b = Math.toRadians(new.toDouble())
    val s = sin(a) * (1 - weight) + sin(b) * weight
    val c = cos(a) * (1 - weight) + cos(b) * weight
    val d = Math.toDegrees(atan2(s, c)).toFloat()
    return (d + 360) % 360
}

/** Direction of travel while walking, otherwise the compass corrected to true north; null when neither is known. */
internal fun heading(position: PositionState, compass: Compass?, now: Long = System.currentTimeMillis()): Float? {
    val course = position.courseDeg
    if (course != null && (position.speedMps ?: 0.0) >= MOVING_MPS) return course.toFloat()
    val magnetic = compass?.degrees ?: return null
    val lat = position.lat
    val lon = position.lon
    val declination = if (lat == null || lon == null) 0f else Declination.at(lat, lon, now)
    return (magnetic + declination + 360) % 360
}

private const val MOVING_MPS = 0.8

/** A magnetic bearing turned to true north at [lat], [lon]; result in [0, 360). */
internal fun trueBearing(magnetic: Float, lat: Double?, lon: Double?, now: Long = System.currentTimeMillis()): Float {
    val declination = if (lat == null || lon == null) 0f else Declination.at(lat, lon, now)
    return (magnetic + declination + 360) % 360
}

/** The magnetic declination changes slowly: computed again after about 0.01° (1 km) or a day, not on every compass event. */
private object Declination {
    private var key: Triple<Long, Long, Long>? = null
    private var value = 0f

    @Synchronized
    fun at(lat: Double, lon: Double, now: Long): Float {
        val k = Triple(Math.round(lat * 100), Math.round(lon * 100), now / 86_400_000L)
        if (k != key) {
            value = GeomagneticField(lat.toFloat(), lon.toFloat(), 0f, now).declination
            key = k
        }
        return value
    }
}

/** The compass while [active] and the screen is visible; the sensor is off otherwise (battery). */
@Composable
internal fun rememberCompass(active: Boolean = true): Compass? {
    val context = LocalContext.current
    val view = LocalView.current
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val on = active && state.isAtLeast(Lifecycle.State.STARTED)
    val reading by produceState<Compass?>(null, context, view, on) {
        value = null
        if (on) compass(context) { view.display?.rotation ?: Surface.ROTATION_0 }.collect { value = it }
    }
    return reading
}
