package app.map123

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.io.Writer
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** A member of the offline team as last heard (R3). Position null until they have one. */
data class TeamMember(
    val id: String,
    val name: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val fix: String = "",
    val accuracyH: Double? = null,
    val seenAt: Long = 0,
)

/** A layer a member sent, as GeoJSON, waiting for the user to import it. */
data class TeamLayer(val from: String, val name: String, val geojson: ByteArray)

/**
 * Offline team over the local network (R3): every phone listens on a TCP port and dials the others it finds (NSD) or
 * that the user types in. Newline-separated JSON: hello (with a hash of the team code: other teams are refused),
 * positions, and layers as gzipped GeoJSON. No server, no internet; the data is not encrypted, the team code only
 * keeps teams apart.
 */
class TeamHub(
    private val selfId: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: ServerSocket? = null
    private val links = ConcurrentHashMap<String, Link>()
    @Volatile private var name = ""
    @Volatile private var team = ""
    @Volatile private var lastPos: JSONObject? = null

    private val _members = MutableStateFlow<Map<String, TeamMember>>(emptyMap())
    val members: StateFlow<Map<String, TeamMember>> = _members.asStateFlow()

    private val _layers = MutableSharedFlow<TeamLayer>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val layers: SharedFlow<TeamLayer> = _layers.asSharedFlow()

    val port: Int get() = server?.localPort ?: 0
    val running: Boolean get() = server != null

    /** Opens the listening port (any free one) and accepts members; returns the port. */
    @Synchronized
    fun start(name: String, teamCode: String, port: Int = 0): Int {
        stop()
        this.name = name.trim().ifEmpty { "123Map" }.take(MAX_NAME)
        team = teamHash(teamCode)
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        server = s
        scope.launch {
            while (!s.isClosed) {
                val socket = runCatching { s.accept() }.getOrNull() ?: break
                serve(socket, dialedBySelf = false)
            }
        }
        // Keeps quiet links (no position yet) from timing out.
        scope.launch {
            while (!s.isClosed) {
                delay(PING_MS)
                links.values.forEach { it.send(JSONObject().put("t", "ping")) }
            }
        }
        return s.localPort
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        links.values.forEach { it.close() }
        links.clear()
        _members.value = emptyMap()
    }

    /** Hash of the team code that peers compare; the NSD record carries it too. */
    val teamTag: String get() = team

    /** Dials a member at [host]:[port] unless already linked to [peerId] (when known). */
    fun connect(host: String, port: Int, peerId: String? = null) {
        if (server == null || peerId == selfId || (peerId != null && links.containsKey(peerId))) return
        scope.launch {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            } catch (_: IOException) {
                runCatching { socket.close() }
                return@launch
            }
            serve(socket, dialedBySelf = true)
        }
    }

    /** Sends the current position to every member, and to those who join later. */
    fun sendPosition(lat: Double, lon: Double, fix: String, accuracyH: Double?) {
        val m = JSONObject().put("t", "pos").put("lat", lat).put("lon", lon).put("fix", fix).put("time", clock())
        accuracyH?.takeIf { it.isFinite() }?.let { m.put("acc", it) }
        lastPos = m
        links.values.forEach { it.send(m) }
    }

    /** Sends a layer (GeoJSON) to every member; returns how many got it. */
    fun sendLayer(layerName: String, geojson: ByteArray): Int {
        require(geojson.size <= MAX_LAYER_BYTES) { "layer too large" }
        val zipped = ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(geojson) } }.toByteArray()
        val m = JSONObject().put("t", "layer").put("name", layerName.take(MAX_NAME)).put("data", Base64.getEncoder().encodeToString(zipped))
        return links.values.count { it.send(m) }
    }

    private fun serve(socket: Socket, dialedBySelf: Boolean) {
        val link = Link(socket, dialedBySelf)
        scope.launch { link.run() }
    }

    private inner class Link(private val socket: Socket, private val dialedBySelf: Boolean) {
        private var writer: Writer? = null
        private var peer: String? = null

        fun send(m: JSONObject): Boolean = synchronized(this) {
            val w = writer ?: return false
            try {
                w.write(m.toString())
                w.write("\n")
                w.flush()
                true
            } catch (_: IOException) {
                close()
                false
            }
        }

        fun close() {
            runCatching { socket.close() }
        }

        fun run() {
            try {
                socket.soTimeout = READ_TIMEOUT_MS
                socket.tcpNoDelay = true
                writer = socket.getOutputStream().bufferedWriter(Charsets.UTF_8)
                send(JSONObject().put("t", "hello").put("v", PROTOCOL).put("id", selfId).put("name", name).put("team", team))
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8), 64 * 1024)
                while (true) {
                    val line = readLine(reader) ?: break
                    if (line.isBlank()) continue
                    val m = runCatching { JSONObject(line) }.getOrNull() ?: break
                    if (!handle(m)) break
                }
            } catch (_: IOException) {
            } finally {
                close()
                peer?.let { id ->
                    if (links.remove(id, this)) _members.update { it - id }
                }
            }
        }

        /** False ends the link. */
        private fun handle(m: JSONObject): Boolean {
            val id = peer
            when (m.optString("t")) {
                "hello" -> {
                    val other = m.optString("id")
                    if (m.optString("team") != team || other.isBlank() || other == selfId || id != null) return false
                    // Both phones may dial each other: keep the link dialled by the smaller id, on both sides.
                    val keepNew = dialedBySelf == (selfId < other)
                    val old = links[other]
                    if (old != null && !keepNew) return false
                    peer = other
                    links[other] = this
                    old?.close()
                    _members.update { it + (other to TeamMember(other, m.optString("name").take(MAX_NAME), seenAt = clock())) }
                    lastPos?.let(::send)
                }
                "pos" -> {
                    id ?: return false
                    val lat = m.optDouble("lat")
                    val lon = m.optDouble("lon")
                    if (lat.isNaN() || lon.isNaN() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return true
                    _members.update { all ->
                        val old = all[id] ?: return@update all
                        all + (id to old.copy(lat = lat, lon = lon, fix = m.optString("fix").take(16), accuracyH = m.optDouble("acc").takeIf { it.isFinite() }, seenAt = clock()))
                    }
                }
                "layer" -> {
                    id ?: return false
                    val data = runCatching { Base64.getDecoder().decode(m.optString("data")) }.getOrNull() ?: return true
                    val geojson = runCatching { gunzip(data) }.getOrNull() ?: return true
                    _layers.tryEmit(TeamLayer(_members.value[id]?.name ?: id, m.optString("name").take(MAX_NAME).ifBlank { "Layer" }, geojson))
                }
                "bye" -> return false
            }
            return true
        }
    }

    private fun readLine(reader: BufferedReader): String? {
        val sb = StringBuilder()
        while (true) {
            val c = reader.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString()
            if (sb.length >= MAX_LINE) throw IOException("line too long")
            sb.append(c.toChar())
        }
    }

    private fun gunzip(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(b)).use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_LAYER_BYTES) throw IOException("layer too large")
            }
        }
        return out.toByteArray()
    }

    fun close() {
        stop()
        scope.cancel()
    }

    companion object {
        const val PROTOCOL = 1
        const val MAX_LAYER_BYTES = 16 * 1024 * 1024
        private const val MAX_LINE = 24 * 1024 * 1024
        private const val MAX_NAME = 40
        private const val CONNECT_TIMEOUT_MS = 5_000
        /** Positions come every few seconds; a member silent this long is gone. */
        private const val READ_TIMEOUT_MS = 60_000
        private const val PING_MS = 20_000L

        fun teamHash(code: String): String =
            MessageDigest.getInstance("SHA-256").digest("123map-team:${code.trim().lowercase()}".toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    }
}
