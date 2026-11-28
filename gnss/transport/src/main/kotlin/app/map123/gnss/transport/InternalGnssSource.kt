package app.map123.gnss.transport

import android.annotation.SuppressLint
import android.content.Context
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.Constellation
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.nmea.SatelliteInfo
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.roundToInt

private const val UPDATE_MS = 1000L
private const val STALE_MS = 5000L

/**
 * The phone's own GNSS through LocationManager + GnssStatus (no Play Services).
 * Emits an empty state instead of crashing when the provider is missing or permission is revoked.
 */
class InternalGnssSource(private val context: Context) : GnssSource {
    override val isExternalReceiver = false

    @SuppressLint("MissingPermission") // the caller only builds this source after the permission is granted
    override val states: Flow<PositionState> = callbackFlow {
        val lm = context.getSystemService(LocationManager::class.java)
        var state = PositionState()
        var lastFixElapsedMs = 0L
        trySend(state)

        // Every method overridden: Android 8–10 have no default methods here (AbstractMethodError otherwise).
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                lastFixElapsedMs = SystemClock.elapsedRealtime()
                state = state.withLocation(location)
                trySend(state)
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) {
                state = state.withoutFix()
                trySend(state)
            }
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        val statusCallback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var used = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                state = state.copy(satellitesInView = status.satelliteCount, satellitesUsed = used, satellites = status.toSatellites())
                if (SystemClock.elapsedRealtime() - lastFixElapsedMs > STALE_MS) state = state.withoutFix()
                trySend(state)
            }
        }

        val started = try {
            if (lm != null && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, UPDATE_MS, 0f, listener, Looper.getMainLooper())
                lm.registerGnssStatusCallback(statusCallback, Handler(Looper.getMainLooper()))
                true
            } else {
                false
            }
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false // no GPS provider on this device
        }

        awaitClose {
            if (started && lm != null) {
                lm.removeUpdates(listener)
                lm.unregisterGnssStatusCallback(statusCallback)
            }
        }
    }
}

/** Android's Location.getAltitude() is height above the WGS84 ellipsoid; MSL only when the platform provides it. */
internal fun PositionState.withLocation(loc: Location): PositionState = copy(
    fix = FixQuality.SINGLE,
    lat = loc.latitude,
    lon = loc.longitude,
    ellipsoidHeight = if (loc.hasAltitude()) loc.altitude else null,
    altitudeMsl = if (Build.VERSION.SDK_INT >= 34 && loc.hasMslAltitude()) loc.mslAltitudeMeters else null,
    geoidSeparation = null,
    accuracyH = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
    accuracyV = if (loc.hasVerticalAccuracy()) loc.verticalAccuracyMeters.toDouble() else null,
    speedMps = if (loc.hasSpeed()) loc.speed.toDouble() else null,
    courseDeg = if (loc.hasBearing()) loc.bearing.toDouble() else null,
    correctionAgeS = null,
    epoch = epoch + 1,
)

internal fun PositionState.withoutFix(): PositionState =
    copy(fix = FixQuality.NONE, lat = null, lon = null, accuracyH = null, accuracyV = null, speedMps = null, courseDeg = null)

/** Android reports one entry per signal (L1/L5); merge them per satellite, keeping the strongest. */
internal fun GnssStatus.toSatellites(): List<SatelliteInfo> {
    val bySat = LinkedHashMap<Pair<Constellation, Int>, SatelliteInfo>()
    for (i in 0 until satelliteCount) {
        val c = when (getConstellationType(i)) {
            GnssStatus.CONSTELLATION_GPS -> Constellation.GPS
            GnssStatus.CONSTELLATION_GLONASS -> Constellation.GLONASS
            GnssStatus.CONSTELLATION_GALILEO -> Constellation.GALILEO
            GnssStatus.CONSTELLATION_BEIDOU -> Constellation.BEIDOU
            GnssStatus.CONSTELLATION_QZSS -> Constellation.QZSS
            GnssStatus.CONSTELLATION_IRNSS -> Constellation.NAVIC
            GnssStatus.CONSTELLATION_SBAS -> Constellation.SBAS
            else -> Constellation.UNKNOWN
        }
        val sat = SatelliteInfo(
            constellation = c,
            id = getSvid(i),
            elevationDeg = if (hasAlmanacData(i) || hasEphemerisData(i) || getElevationDegrees(i) != 0f) getElevationDegrees(i).roundToInt() else null,
            azimuthDeg = if (hasAlmanacData(i) || hasEphemerisData(i) || getAzimuthDegrees(i) != 0f) getAzimuthDegrees(i).roundToInt().mod(360) else null,
            snrDbHz = getCn0DbHz(i).takeIf { it > 0f }?.roundToInt(),
            usedInFix = usedInFix(i),
        )
        val key = c to sat.id
        val old = bySat[key]
        bySat[key] = if (old == null) sat else old.copy(
            snrDbHz = maxOf(old.snrDbHz ?: -1, sat.snrDbHz ?: -1).takeIf { it >= 0 },
            usedInFix = old.usedInFix || sat.usedInFix,
        )
    }
    return bySat.values.toList()
}
