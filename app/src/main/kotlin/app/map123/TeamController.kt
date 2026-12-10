package app.map123

import android.content.SharedPreferences
import androidx.core.content.edit
import app.map123.core.model.FixQuality
import app.map123.gnss.transport.GnssSessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * The offline team (R3) for the whole process: joins with a name and team code, finds members through [TeamNsd],
 * and sends the position every [POSITION_MS] while joined (that keeps the GNSS session running).
 */
class TeamController(
    private val prefs: SharedPreferences,
    private val hub: TeamHub,
    private val nsd: TeamNsd?,
    private val session: StateFlow<GnssSessionState>,
    private val scope: CoroutineScope,
) {
    val members = hub.members
    val layers = hub.layers

    private val _joined = MutableStateFlow(false)
    val joined: StateFlow<Boolean> = _joined.asStateFlow()

    val name: String get() = prefs.getString(KEY_NAME, null) ?: android.os.Build.MODEL.orEmpty()
    val code: String get() = prefs.getString(KEY_CODE, null).orEmpty()
    val port: Int get() = hub.port

    private var sending: Job? = null

    fun join(name: String, code: String): Boolean {
        prefs.edit { putString(KEY_NAME, name.trim()); putString(KEY_CODE, code.trim()) }
        val port = runCatching { hub.start(name, code) }.getOrElse { return false }
        nsd?.start(port)
        _joined.value = true
        sending?.cancel()
        sending = scope.launch {
            while (true) {
                val p = session.value.position
                val lat = p.lat
                val lon = p.lon
                if (lat != null && lon != null && p.fix != FixQuality.NONE) hub.sendPosition(lat, lon, p.fix.name, p.accuracyH)
                delay(POSITION_MS)
            }
        }
        return true
    }

    fun leave() {
        sending?.cancel()
        sending = null
        nsd?.stop()
        hub.stop()
        _joined.value = false
    }

    fun connect(hostPort: String): Boolean {
        val i = hostPort.trim().lastIndexOf(':')
        val host = hostPort.trim().substring(0, i.coerceAtLeast(0)).trim()
        val port = hostPort.trim().substring(i + 1).toIntOrNull()
        if (i <= 0 || host.isEmpty() || port == null || port !in 1..65535) return false
        hub.connect(host, port)
        return true
    }

    fun sendLayer(name: String, geojson: ByteArray): Int = hub.sendLayer(name, geojson)

    /** IPv4 addresses of this phone on Wi-Fi or its hotspot, for joining by hand. */
    fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().map { it.hostAddress.orEmpty() }.filter { it.isNotEmpty() }
    }.getOrDefault(emptyList())

    private companion object {
        const val KEY_NAME = "team_name"
        const val KEY_CODE = "team_code"
        const val POSITION_MS = 3_000L
    }
}
