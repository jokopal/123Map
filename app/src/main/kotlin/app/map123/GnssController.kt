package app.map123

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import app.map123.core.geo.GeoidGrid
import app.map123.gnss.ntrip.NtripClient
import app.map123.gnss.ntrip.NtripConfig
import app.map123.gnss.ntrip.NtripVersion
import app.map123.gnss.ntrip.SourcetableEntry
import app.map123.gnss.transport.BLE_PREFIX
import app.map123.gnss.transport.BleGnssSource
import app.map123.gnss.transport.BluetoothGnssSource
import app.map123.gnss.transport.GnssSessionState
import app.map123.gnss.transport.GnssSourceKind
import app.map123.gnss.transport.InternalGnssSource
import app.map123.gnss.transport.PairedDevice
import app.map123.gnss.transport.RawLog
import app.map123.gnss.transport.SimulatorSource
import app.map123.gnss.transport.StreamGnssSource
import app.map123.gnss.transport.TcpGnssSource
import app.map123.gnss.transport.USB_DEFAULT_BAUD
import app.map123.gnss.transport.UsbGnssSource
import app.map123.gnss.transport.UsbReceiver
import app.map123.gnss.transport.UdpGnssSource
import app.map123.gnss.transport.parseHostPort
import app.map123.gnss.transport.parseUdpPort
import app.map123.gnss.transport.gnssSession
import kotlinx.coroutines.CoroutineScope
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

private const val PREFS = "gnss"
/** Raw receiver recordings, shared through the FileProvider. */
internal const val RAW_DIR = "raw"
private const val KEY_SOURCE = "source"

/**
 * The receivers the user can choose. The simulated RTK receiver is a development aid: it exists in debug builds
 * only, so a production phone can never record a made-up fix.
 */
internal val GNSS_SOURCES: List<GnssSourceKind> = GnssSourceKind.entries.filter { it != GnssSourceKind.SIMULATOR || BuildConfig.DEBUG }
private const val KEY_BT_ADDRESS = "bt_address"
private const val KEY_BT_NAME = "bt_name"
private const val KEY_TCP = "tcp_host_port"
private const val KEY_USB = "usb_key"
private const val KEY_USB_LABEL = "usb_label"
private const val KEY_USB_BAUD = "usb_baud"
private const val KEY_NTRIP_HOST = "ntrip_host"
private const val KEY_NTRIP_PORT = "ntrip_port"
private const val KEY_NTRIP_MOUNT = "ntrip_mount"
private const val KEY_NTRIP_USER = "ntrip_user"
private const val KEY_NTRIP_PASS = "ntrip_pass" // plain text of versions before SecretBox; moved and removed on load
private const val KEY_NTRIP_SEALED = "ntrip_pass_sealed"
private const val KEY_NTRIP_VERSION = "ntrip_version"
private const val KEY_NTRIP_TLS = "ntrip_tls"

/**
 * Owns the GNSS connection for the whole process, so rotation and the track service share one receiver. The session
 * stops 5 s after the last collector (screen or track service) is gone, and then forgets its last position.
 * Remembers the last source, receiver and NTRIP profile (G-09).
 */
class GnssController(private val app: Application, scope: CoroutineScope, private val secrets: SecretBox = SecretBox(), geoid: StateFlow<GeoidGrid?> = MutableStateFlow(null)) {
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _source = MutableStateFlow(
        prefs.getString(KEY_SOURCE, null)?.let { runCatching { GnssSourceKind.valueOf(it) }.getOrNull() }
            ?.takeIf { it in GNSS_SOURCES } ?: GnssSourceKind.INTERNAL,
    )
    val source: StateFlow<GnssSourceKind> = _source.asStateFlow()

    private val _device = MutableStateFlow(
        prefs.getString(KEY_BT_ADDRESS, null)?.let { PairedDevice(prefs.getString(KEY_BT_NAME, null) ?: it, it) },
    )
    val device: StateFlow<PairedDevice?> = _device.asStateFlow()

    private val _tcp = MutableStateFlow(prefs.getString(KEY_TCP, null))
    /** "host:port" of the TCP receiver, as typed. */
    val tcp: StateFlow<String?> = _tcp.asStateFlow()

    private val _usb = MutableStateFlow(prefs.getString(KEY_USB, null)?.let { UsbReceiver.fromKey(it, prefs.getString(KEY_USB_LABEL, null)) })
    val usb: StateFlow<UsbReceiver?> = _usb.asStateFlow()

    private val _usbBaud = MutableStateFlow(prefs.getInt(KEY_USB_BAUD, USB_DEFAULT_BAUD))
    val usbBaud: StateFlow<Int> = _usbBaud.asStateFlow()

    // Before the profile: loading the password may set it.
    private val _passwordNotice = MutableStateFlow<Int?>(null)

    /** Something to tell about the NTRIP password: it could not be opened (new phone, Keystore reset), or not be kept. */
    val passwordNotice: StateFlow<Int?> = _passwordNotice.asStateFlow()

    private val _ntripProfile = MutableStateFlow(loadNtrip())
    val ntripProfile: StateFlow<NtripConfig?> = _ntripProfile.asStateFlow()

    private val _ntripEnabled = MutableStateFlow(false)
    val ntripEnabled: StateFlow<Boolean> = _ntripEnabled.asStateFlow()

    // Known without the screen too: the track service may be restarted on its own.
    private val locationPermitted = MutableStateFlow(hasLocationPermission(app))
    private val bluetoothPermitted = MutableStateFlow(hasBluetoothPermission(app))

    private data class Selection(val kind: GnssSourceKind, val device: PairedDevice?, val tcp: String?, val usb: UsbReceiver?, val baud: Int)

    @OptIn(ExperimentalCoroutinesApi::class)
    val session: StateFlow<GnssSessionState> = combine(
        combine(_source, _device, _tcp, _usb, _usbBaud, ::Selection),
        locationPermitted,
        bluetoothPermitted,
        combine(_ntripEnabled, _ntripProfile) { on, profile -> if (on) profile else null },
    ) { sel, location, bluetooth, ntrip ->
        val source = when (sel.kind) {
            GnssSourceKind.INTERNAL -> if (location) InternalGnssSource(app) else null
            GnssSourceKind.BLUETOOTH -> when {
                !bluetooth || sel.device == null -> null
                sel.device.address.startsWith(BLE_PREFIX) -> BleGnssSource(app, sel.device.address)
                else -> BluetoothGnssSource(app, sel.device.address)
            }
            GnssSourceKind.USB -> sel.usb?.let { UsbGnssSource(app, it, sel.baud) }
            GnssSourceKind.TCP -> sel.tcp?.let { t -> parseUdpPort(t)?.let(::UdpGnssSource) ?: parseHostPort(t)?.let { (h, p) -> TcpGnssSource(h, p) } }
            GnssSourceKind.SIMULATOR -> SimulatorSource()
        }
        (source as? StreamGnssSource)?.rawLog = rawLog
        source to ntrip
    }.flatMapLatest { (source, ntrip) -> gnssSession(source, ntrip) }
        .combine(geoid) { s, grid -> s.copy(position = s.position.withGeoid(grid)) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), GnssSessionState())

    /** Raw bytes of the external receiver, recorded on request (G-08). */
    val rawLog = RawLog()

    /** Starts a new raw recording in files/raw/; the file name carries the time and the receiver kind. */
    fun startRawLog() {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        runCatching { rawLog.start(File(File(app.filesDir, RAW_DIR), "123map_${stamp}_${_source.value.name.lowercase()}.log")) }
    }

    fun stopRawLog() {
        rawLog.stop()
    }

    fun setPermissions(location: Boolean, bluetooth: Boolean) {
        locationPermitted.value = location
        bluetoothPermitted.value = bluetooth
    }

    fun selectSource(kind: GnssSourceKind) {
        if (kind !in GNSS_SOURCES) return
        _source.value = kind
        prefs.edit { putString(KEY_SOURCE, kind.name) }
    }

    fun selectDevice(device: PairedDevice) {
        _device.value = device
        prefs.edit { putString(KEY_BT_ADDRESS, device.address); putString(KEY_BT_NAME, device.name) }
        selectSource(GnssSourceKind.BLUETOOTH)
    }

    fun selectUsb(receiver: UsbReceiver, baud: Int) {
        _usb.value = receiver
        _usbBaud.value = baud
        prefs.edit { putString(KEY_USB, receiver.key); putString(KEY_USB_LABEL, receiver.label); putInt(KEY_USB_BAUD, baud); putInt("$KEY_USB_BAUD:${receiver.key}", baud) }
        selectSource(GnssSourceKind.USB)
    }

    /** The speed last used with [receiver]. */
    fun baudFor(receiver: UsbReceiver): Int = prefs.getInt("$KEY_USB_BAUD:${receiver.key}", _usbBaud.value)

    fun selectTcp(hostPort: String) {
        _tcp.value = hostPort.trim()
        prefs.edit { putString(KEY_TCP, hostPort.trim()) }
        selectSource(GnssSourceKind.TCP)
    }

    fun connectNtrip(config: NtripConfig) {
        _ntripProfile.value = config
        prefs.edit {
            putString(KEY_NTRIP_HOST, config.host)
            putInt(KEY_NTRIP_PORT, config.port)
            putString(KEY_NTRIP_MOUNT, config.mountpoint)
            putString(KEY_NTRIP_USER, config.username)
            storePassword(config.password)
            putString(KEY_NTRIP_VERSION, config.version.name)
            putBoolean(KEY_NTRIP_TLS, config.tls)
        }
        _ntripEnabled.value = true
    }

    fun disconnectNtrip() {
        _ntripEnabled.value = false
    }

    suspend fun fetchMountpoints(config: NtripConfig): List<SourcetableEntry> = NtripClient(config).fetchSourcetable()

    /** Sealed by the Keystore, never plain: without a working Keystore it is used this session only, and the user is told. */
    private fun SharedPreferences.Editor.storePassword(password: String) {
        val sealed = secrets.seal(password)
        if (sealed != null) putString(KEY_NTRIP_SEALED, sealed) else remove(KEY_NTRIP_SEALED)
        remove(KEY_NTRIP_PASS)
        if (sealed == null && password.isNotEmpty()) _passwordNotice.value = R.string.msg_ntrip_password_not_kept
    }

    fun passwordNoticeSeen() {
        _passwordNotice.value = null
    }

    private fun loadPassword(): String {
        val plain = prefs.getString(KEY_NTRIP_PASS, null)
        if (plain != null) {
            prefs.edit { storePassword(plain) }
            return plain
        }
        val sealed = prefs.getString(KEY_NTRIP_SEALED, null) ?: return ""
        return secrets.open(sealed) ?: "".also {
            prefs.edit { remove(KEY_NTRIP_SEALED) }
            _passwordNotice.value = R.string.msg_ntrip_password_lost
        }
    }

    /** Names the receiver in use, for settings kept per receiver (G-09). */
    val receiverKey: StateFlow<String> = combine(_source, _device, _tcp, _usb) { kind, bt, tcp, usb -> receiverKeyOf(kind, bt, tcp, usb) }
        .stateIn(scope, SharingStarted.Eagerly, receiverKeyOf(_source.value, _device.value, _tcp.value, _usb.value))

    private fun receiverKeyOf(kind: GnssSourceKind, bt: PairedDevice?, tcp: String?, usb: UsbReceiver?) = when (kind) {
        GnssSourceKind.BLUETOOTH -> "BLUETOOTH:${bt?.address}"
        GnssSourceKind.USB -> "USB:${usb?.key}"
        GnssSourceKind.TCP -> "TCP:$tcp"
        else -> kind.name
    }

    private fun loadNtrip(): NtripConfig? {
        val host = prefs.getString(KEY_NTRIP_HOST, null) ?: return null
        return NtripConfig(
            host = host,
            port = prefs.getInt(KEY_NTRIP_PORT, 2101),
            mountpoint = prefs.getString(KEY_NTRIP_MOUNT, "") ?: "",
            username = prefs.getString(KEY_NTRIP_USER, "") ?: "",
            password = loadPassword(),
            version = runCatching { NtripVersion.valueOf(prefs.getString(KEY_NTRIP_VERSION, "V2")!!) }.getOrDefault(NtripVersion.V2),
            tls = prefs.getBoolean(KEY_NTRIP_TLS, false),
        )
    }
}
