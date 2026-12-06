package app.map123

import android.annotation.SuppressLint
import android.content.Context
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.SystemClock
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.transport.GnssSourceKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

enum class MockResult { OK, NOT_ALLOWED }

/** Where positions for other apps go. */
internal interface MockSink {
    fun start(): MockResult
    fun publish(p: PositionState)
    fun stop()
}

/** The phone's GPS provider, fed by 123Map; needs 123Map chosen as the mock location app in the developer options. */
internal class MockLocationPublisher(context: Context) : MockSink {
    private val lm = context.getSystemService(LocationManager::class.java)

    @Volatile private var running = false

    // Before Android 12 the provider takes the Criteria constants, whatever the newer annotation says.
    @SuppressLint("WrongConstant")
    override fun start(): MockResult {
        if (running) return MockResult.OK
        return try {
            runCatching { lm.removeTestProvider(PROVIDER) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                lm.addTestProvider(
                    PROVIDER,
                    ProviderProperties.Builder().setHasAltitudeSupport(true).setHasSpeedSupport(true).setHasBearingSupport(true)
                        .setAccuracy(ProviderProperties.ACCURACY_FINE).setPowerUsage(ProviderProperties.POWER_USAGE_LOW).build(),
                )
            } else {
                @Suppress("DEPRECATION")
                lm.addTestProvider(PROVIDER, false, true, false, false, true, true, true, Criteria.POWER_LOW, Criteria.ACCURACY_FINE)
            }
            lm.setTestProviderEnabled(PROVIDER, true)
            running = true
            MockResult.OK
        } catch (e: SecurityException) {
            MockResult.NOT_ALLOWED
        } catch (e: IllegalArgumentException) {
            MockResult.NOT_ALLOWED
        }
    }

    override fun publish(p: PositionState) {
        if (!running) return
        val location = toLocation(p) ?: return
        try {
            lm.setTestProviderLocation(PROVIDER, location)
        } catch (e: SecurityException) {
            stop() // the choice was taken back in the developer options
        } catch (e: IllegalArgumentException) {
            stop()
        }
    }

    override fun stop() {
        if (!running) return
        running = false
        runCatching { lm.setTestProviderEnabled(PROVIDER, false) }
        runCatching { lm.removeTestProvider(PROVIDER) }
    }

    companion object {
        const val PROVIDER = LocationManager.GPS_PROVIDER

        /** Android altitude is above the WGS 84 ellipsoid; accuracy is the 68 % horizontal radius. */
        internal fun toLocation(p: PositionState, now: Long = System.currentTimeMillis(), elapsed: Long = SystemClock.elapsedRealtimeNanos()): Location? {
            val lat = p.lat ?: return null
            val lon = p.lon ?: return null
            return Location(PROVIDER).apply {
                latitude = lat
                longitude = lon
                p.ellipsoidHeight?.let { altitude = it }
                accuracy = (p.accuracyH ?: p.hdop?.let { it * 5 } ?: 10.0).toFloat()
                p.accuracyV?.let { verticalAccuracyMeters = it.toFloat() }
                p.speedMps?.let { speed = it.toFloat() }
                p.courseDeg?.let { bearing = it.toFloat() }
                time = now
                elapsedRealtimeNanos = elapsed
            }
        }
    }
}

enum class MockStatus { OFF, ACTIVE, NOT_ALLOWED, INTERNAL_SOURCE }

/**
 * Runs the mock location while the setting is on and an external receiver is the source (G-07). Never for the
 * phone's own GPS: 123Map would read back its own positions.
 */
internal class MockBridge(sink: MockSink, scope: CoroutineScope, enabled: Flow<Boolean>, source: Flow<GnssSourceKind>, positions: Flow<PositionState>) {
    private val _status = MutableStateFlow(MockStatus.OFF)
    val status: StateFlow<MockStatus> = _status.asStateFlow()

    init {
        scope.launch {
            combine(enabled, source) { on, kind -> on to kind }.distinctUntilChanged().collectLatest { (on, kind) ->
                when {
                    !on -> { sink.stop(); _status.value = MockStatus.OFF }
                    kind == GnssSourceKind.INTERNAL -> { sink.stop(); _status.value = MockStatus.INTERNAL_SOURCE }
                    sink.start() != MockResult.OK -> _status.value = MockStatus.NOT_ALLOWED
                    else -> {
                        _status.value = MockStatus.ACTIVE
                        try {
                            positions.collect { if (it.hasPosition) sink.publish(it) }
                        } finally {
                            sink.stop()
                        }
                    }
                }
            }
        }
    }
}
