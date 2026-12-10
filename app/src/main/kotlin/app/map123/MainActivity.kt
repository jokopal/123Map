package app.map123

import app.map123.feature.map.TeamMark
import app.map123.core.io.Exporter
import app.map123.core.io.ExportFormat
import app.map123.core.io.ExportOptions
import androidx.compose.runtime.produceState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import java.io.File
import kotlin.math.roundToInt
import androidx.core.content.edit
import android.net.Uri
import android.content.ClipData
import android.content.ClipboardManager
import app.map123.feature.map.MapGrid
import app.map123.feature.map.PhotoMark
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.designsystem.paletteFor
import app.map123.core.designsystem.fixColor
import app.map123.core.designsystem.Tokens
import app.map123.core.geo.ScaleBar
import app.map123.core.io.imports.ImportedPoint
import app.map123.core.model.LatLon
import app.map123.feature.collect.TrackRecordingService
import app.map123.feature.map.BaseMapStyles
import app.map123.feature.map.Bounds
import app.map123.feature.map.DownloadForbiddenException
import app.map123.feature.map.DownloadStatus
import app.map123.feature.map.LayerStyle
import app.map123.feature.map.MapSource
import app.map123.feature.map.CameraInfo
import app.map123.feature.map.MapCommands
import app.map123.feature.map.MapData
import app.map123.feature.map.AreaDownloadService
import app.map123.feature.map.MapScreen
import app.map123.feature.map.PointIcon
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.ntrip.NtripFailure
import app.map123.gnss.ntrip.NtripStatus
import app.map123.gnss.transport.BluetoothGnssSource
import app.map123.gnss.transport.GnssSessionState
import app.map123.gnss.transport.GnssSourceKind
import app.map123.gnss.transport.UsbGnssSource
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private const val MY_LOCATION_ZOOM = 17.0
private const val FIRST_FIX_ZOOM = 16.0
private const val KEY_NORTH_FOLLOW = "north_follow"

/** Snapping reach (C-12): a little wider than the 14 dp touch box, so a finger on a corner catches it. */
private const val SNAP_DP = 16.0

/** A team member not heard for this long is drawn grey. */
private const val TEAM_STALE_MS = 30_000L

/** Sources whose bytes [app.map123.gnss.transport.RawLog] can record. */
private val RAW_SOURCES = setOf(GnssSourceKind.BLUETOOTH, GnssSourceKind.USB, GnssSourceKind.TCP)

private val LOCATION_PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

internal fun hasLocationPermission(context: Context) = LOCATION_PERMISSIONS.any { granted(context, it) }

/** Android 12+ needs BLUETOOTH_CONNECT at runtime; older versions grant Bluetooth at install. */
internal fun hasBluetoothPermission(context: Context) =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || granted(context, Manifest.permission.BLUETOOTH_CONNECT)

class MainActivity : ComponentActivity() {
    /** A receiver the user just plugged in (Android offered 123Map and granted access). */
    private val usbAttached = MutableStateFlow<UsbDevice?>(null)

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as App
        AppLocale.sync(this)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        // Before the first frame, so a dark start does not flash white.
        Tokens.palette = paletteFor(app.settings.prefs.value.theme, systemDark)
        barsFor(Tokens.palette.dark)
        // After rotation or a process restart the same intent comes again; it was handled the first time.
        if (savedInstanceState == null) {
            onUsbIntent(intent)
            onImportIntent(intent)
        }
        setContent {
            val prefs by app.settings.prefs.collectAsStateWithLifecycle()
            MapTheme(prefs.theme) {
                val dark = Tokens.palette.dark
                LaunchedEffect(dark) { barsFor(dark) }
                CompositionLocalProvider(LocalImport provides ::openImport, LocalPrefs provides prefs) { MainRoute(usbAttached) }
            }
        }
    }

    /** The header is paper: dark icons on light paper, light icons on dark. */
    private fun barsFor(dark: Boolean) = enableEdgeToEdge(
        statusBarStyle = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
    )

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        onUsbIntent(intent)
        onImportIntent(intent)
    }

    /** Several documents at once: the parts of one shapefile. */
    private val pickDocuments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) (application as App).imports.start(uris)
    }

    private fun openImport() {
        try {
            pickDocuments.launch(arrayOf("*/*"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.msg_no_app, Toast.LENGTH_LONG).show()
        }
    }

    private fun onImportIntent(intent: Intent?) {
        importUris(intent)?.let { (application as App).imports.start(it) }
    }

    private fun onUsbIntent(intent: Intent?) {
        if (intent?.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return
        usbAttached.value = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    }
}

@Composable
private fun MainRoute(usbAttached: MutableStateFlow<UsbDevice?>) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val vm = app.gnss
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var commands by remember { mutableStateOf<MapCommands?>(null) }
    var camera by remember { mutableStateOf<CameraInfo?>(null) }
    // The grid follows the view when it comes to rest, not every frame.
    var restingView by remember { mutableStateOf<CameraInfo?>(null) }

    val session by vm.session.collectAsStateWithLifecycle() // lifecycle-aware: GNSS stops in background
    val sourceKind by vm.source.collectAsStateWithLifecycle()
    val device by vm.device.collectAsStateWithLifecycle()
    val tcp by vm.tcp.collectAsStateWithLifecycle()
    val usb by vm.usb.collectAsStateWithLifecycle()
    val usbBaud by vm.usbBaud.collectAsStateWithLifecycle()
    val ntripProfile by vm.ntripProfile.collectAsStateWithLifecycle()
    val ntripEnabled by vm.ntripEnabled.collectAsStateWithLifecycle()
    val position = session.position

    val collect = app.collect
    val collected by collect.state.collectAsStateWithLifecycle()
    val track by TrackRecordingService.state.collectAsStateWithLifecycle()
    val ui = rememberCollectUi()

    val prefs = LocalPrefs.current
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showTeam by rememberSaveable { mutableStateOf(false) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    var crash by remember { mutableStateOf(app.crashReports.pending()) }
    var showBtPicker by remember { mutableStateOf(false) }
    var showNtrip by remember { mutableStateOf(false) }
    var showTcp by remember { mutableStateOf(false) }
    var showUsb by remember { mutableStateOf(false) }
    var showDetail by rememberSaveable { mutableStateOf(false) }

    val layersRepo = app.mapLayers
    val layers by layersRepo.layers.collectAsStateWithLifecycle()
    val download by layersRepo.download.collectAsStateWithLifecycle()
    var showLayers by rememberSaveable { mutableStateOf(false) }
    var showOnline by remember { mutableStateOf(false) }
    var downloadTarget by remember { mutableStateOf<DownloadTarget?>(null) }
    val imports = app.imports
    val importState by imports.state.collectAsStateWithLifecycle()
    val openImport = LocalImport.current
    var preview by remember { mutableStateOf<ImportedPoint?>(null) }

    fun message(text: String) = scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(text) }

    // A newer release on GitHub: looked for once a day, and from the settings on demand.
    val language = remember { AppLocale.stored(context) }
    val updates = remember { UpdateChecker(context.getSharedPreferences("app", Context.MODE_PRIVATE)) }
    var update by remember { mutableStateOf<Release?>(null) }
    LaunchedEffect(prefs.updateCheck) {
        if (prefs.updateCheck && !isRobolectric()) (updates.check(manual = false) as? UpdateResult.Available)?.let { update = it.release }
    }
    val upToDate = stringResource(R.string.update_none, BuildConfig.VERSION_NAME)
    val updateFailed = stringResource(R.string.update_failed)
    val checkUpdate: () -> Unit = {
        scope.launch {
            when (val r = updates.check(manual = true)) {
                is UpdateResult.Available -> update = r.release
                UpdateResult.Failed -> message(updateFailed)
                else -> message(upToDate)
            }
        }
    }
    update?.let { r ->
        UpdateDialog(
            r, BuildConfig.VERSION_NAME,
            onDownload = {
                update = null
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.apk ?: r.page))) }.onFailure { message(context.getString(R.string.msg_no_app)) }
            },
            onSkip = { updates.skip(r); update = null },
            onLater = { update = null },
        )
    }

    val btPermissionText = stringResource(R.string.msg_bluetooth_permission)
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.setPermissions(hasLocationPermission(context), hasBluetoothPermission(context))
    }
    val bluetoothLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.setPermissions(hasLocationPermission(context), hasBluetoothPermission(context))
        if (ok) showBtPicker = true else message(btPermissionText)
    }
    // Re-check on every resume: the user may change permissions in system settings.
    LifecycleResumeEffect(Unit) {
        vm.setPermissions(hasLocationPermission(context), hasBluetoothPermission(context))
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) { if (!hasLocationPermission(context)) locationLauncher.launch(LOCATION_PERMISSIONS) }
    // Each receiver keeps its antenna height (G-09); a change is always announced.
    val receiver by vm.receiverKey.collectAsStateWithLifecycle()
    LaunchedEffect(receiver) {
        val height = app.receiverProfiles.antennaHeight(receiver)
        if (height != null && height != collect.settings.value.antennaHeight) {
            collect.updateSettings(collect.settings.value.copy(antennaHeight = height))
            message(context.getString(R.string.msg_antenna_profile, height))
        }
    }
    val settings by collect.settings.collectAsStateWithLifecycle()
    LaunchedEffect(settings.antennaHeight) { app.receiverProfiles.saveAntennaHeight(vm.receiverKey.value, settings.antennaHeight) }
    // Plugged-in receiver: switch to it right away, keeping the last baud rate.
    val attached by usbAttached.collectAsStateWithLifecycle()
    LaunchedEffect(attached) {
        attached?.let { val r = with(UsbGnssSource) { it.toReceiver() }; vm.selectUsb(r, vm.baudFor(r)) }
        usbAttached.value = null
    }

    // The compass turns the position mark's sight cone, and the map in follow mode. Off in the background and under
    // AR / stakeout, which read their own.
    val compass = rememberCompass(active = ui.ar == null && ui.stake == null)
    // 2° steps: sensor noise does not redraw the map.
    val facing = heading(position, compass)?.let { (it / 2f).roundToInt() * 2f }
    val appPrefs = remember { context.getSharedPreferences("app", Context.MODE_PRIVATE) }
    var followCompass by remember { mutableStateOf(appPrefs.getBoolean(KEY_NORTH_FOLLOW, false)) }
    LaunchedEffect(followCompass) { appPrefs.edit { putBoolean(KEY_NORTH_FOLLOW, followCompass) } }
    LaunchedEffect(followCompass, facing, commands) { if (followCompass && facing != null) commands?.rotateTo(facing.toDouble()) }

    // Position mark: the fix colour, facing where the phone points.
    LaunchedEffect(position, commands, facing) {
        val lat = position.lat
        val lon = position.lon
        if (position.hasPosition && lat != null && lon != null) {
            commands?.showPosition(lat, lon, fixColor(position.fix).toArgb(), facing)
        } else {
            commands?.hidePosition()
        }
    }
    // Centre once on the first fix of each source, so the user is not left looking at the whole country.
    var centeredFor by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(position.hasPosition, sourceKind, commands) {
        val lat = position.lat
        val lon = position.lon
        if (position.hasPosition && lat != null && lon != null && centeredFor != sourceKind.name) {
            commands?.let { it.centerOn(lat, lon, FIRST_FIX_ZOOM); centeredFor = sourceKind.name }
        }
    }

    // NTRIP problems surface once per new error.
    val ntripMessages = ntripMessageTexts()
    LaunchedEffect(session.ntrip) {
        (session.ntrip as? NtripStatus.Error)?.let { message(ntripMessages(it)) }
    }

    val density = LocalDensity.current
    val maxScalePx = with(density) { 100.dp.roundToPx() }
    // derivedStateOf: camera moves every frame, but the scale bar only recomposes when its spec changes.
    val scale by remember(density) {
        derivedStateOf { camera?.let { ScaleBar.compute(it.metersPerDp / density.density, maxScalePx) } }
    }
    val waitingText = stringResource(R.string.msg_waiting_position)
    val permissionText = stringResource(R.string.msg_location_permission)
    val needsReceiverText = stringResource(R.string.msg_ntrip_needs_receiver)
    // Lambdas read state when tapped; taps before the map is ready (commands == null) are ignored.
    val actions = remember {
        MapActions(
            zoomIn = { commands?.zoomIn() },
            zoomOut = { commands?.zoomOut() },
            ar = { ui.ar = ArRequest(ui.stake ?: ui.pin?.target) },
            resetNorth = {
                when (northTap(followCompass, camera?.bearing ?: 0.0)) {
                    NorthTap.NORTH_UP -> { followCompass = false; commands?.resetNorth() }
                    NorthTap.FOLLOW -> followCompass = true
                }
            },
            bearing = { camera?.bearing?.toFloat() ?: 0f },
            zoomToData = {
                val s = collect.state.value
                val b = MapData.bounds(s.layers, s.features, s.tracks)
                if (b != null) commands?.fitBounds(b) else commands?.flyTo(BaseMapStyles.DEFAULT_LAT, BaseMapStyles.DEFAULT_LON, BaseMapStyles.DEFAULT_ZOOM)
            },
            myLocation = {
                val p = vm.session.value.position
                val lat = p.lat
                val lon = p.lon
                when {
                    p.hasPosition && lat != null && lon != null -> commands?.centerOn(lat, lon, MY_LOCATION_ZOOM)
                    vm.source.value == GnssSourceKind.INTERNAL && !hasLocationPermission(context) -> {
                        locationLauncher.launch(LOCATION_PERMISSIONS)
                        message(permissionText)
                    }
                    else -> message(waitingText)
                }
            },
        )
    }

    // Rebuilt only when the drawn parts change: finished features rarely, the sketch with every vertex.
    val openUuid = collected.open?.meta?.uuid
    val drawn = remember(collected.layers, collected.features, collected.tracks, openUuid, collected.photos) {
        MapData.features(collected.layers, collected.features, collected.tracks, openUuid, collected.photos.map { PhotoMark(it.meta.uuid, it.location.toLatLon()) })
    }
    val icons = remember(collected.layers) { PointIcon.of(collected.layers) + PointIcon.PHOTO }
    val grid = remember(prefs.grid, prefs.coords, prefs.epsg, restingView) {
        val view = restingView
        val b = view?.bounds
        if (!prefs.grid || view == null || b == null) MapData.EMPTY
        else runCatching { MapGrid.geoJson(b, view.zoom, gridCrsFor(prefs, (b.south + b.north) / 2, (b.west + b.east) / 2)) }.getOrDefault(MapData.EMPTY)
    }
    val averaging = collected.averaging
    val meanLat = averaging?.meanLat
    val meanLon = averaging?.meanLon
    val openLayer = collected.layers.firstOrNull { it.meta.uuid == collected.open?.layerUuid }
    // A line from here to the stakeout target; redrawn with every position.
    val stake = ui.stake.takeIf { ui.measure == null }
    val here = position.lat?.let { la -> position.lon?.let { lo -> LatLon(la, lo) } }.takeIf { stake != null && position.hasPosition }
    val measured = stake?.let { listOfNotNull(here, it.place) } ?: ui.measure?.points.orEmpty()
    val pin = ui.pin?.at
    val sketch = remember(collected.open, openLayer, collected.liveTrack, meanLat, meanLon, measured, ui.measure?.area, pin) {
        MapData.sketch(
            collected.open, openLayer, collected.liveTrack, Tokens.trackLine.toInt(),
            if (meanLat != null && meanLon != null) LatLon(meanLat, meanLon) else null, Tokens.mapAccent.toInt(),
            measured, ui.measure?.area == true, pin,
        )
    }
    val toggleTrack = rememberTrackToggle(
        ui, collect, hasLocation = { hasLocationPermission(context) }, askLocation = { locationLauncher.launch(LOCATION_PERMISSIONS) },
        message = { message(it) },
    )
    val measureHere: () -> Unit = {
        val p = vm.session.value.position
        val lat = p.lat
        val lon = p.lon
        if (p.hasPosition && lat != null && lon != null) ui.measure = ui.measure?.let { it.copy(points = it.points + LatLon(lat, lon)) } else message(waitingText)
    }
    val needsProject = stringResource(R.string.msg_export_needs_project)
    val heightMsl = stringResource(R.string.live_height_msl)
    val plateMsl = stringResource(R.string.plate_height_msl)
    val plateEllipsoid = stringResource(R.string.plate_height_ellipsoid)
    val positionCopied = stringResource(R.string.msg_position_copied)
    val heightEllipsoid = stringResource(R.string.live_height_ellipsoid)

    MainScreen(
        gnss = session.toBadge().copy(position = session.position.plate(prefs, plateMsl, plateEllipsoid)),
        scale = scale,
        actions = remember(followCompass) { actions.copy(followCompass = followCompass) },
        gnssSource = sourceKind,
        onGnssSourceChange = { kind ->
            when {
                kind == GnssSourceKind.TCP -> showTcp = true
                kind == GnssSourceKind.USB -> showUsb = true
                kind != GnssSourceKind.BLUETOOTH -> vm.selectSource(kind)
                hasBluetoothPermission(context) -> showBtPicker = true
                else -> bluetoothLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
            }
        },
        bluetoothName = device?.name,
        tcpAddress = tcp,
        usbName = usb?.label,
        onNtrip = {
            if (vm.source.value == GnssSourceKind.INTERNAL) message(needsReceiverText)
            showNtrip = true
        },
        onGnssClick = { showDetail = true },
        onCopyPosition = {
            session.position.liveLine(prefs, heightMsl, heightEllipsoid)?.let { text ->
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("123Map", text))
                // Android 13 and later confirm a copy themselves.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) message(positionCopied)
            }
        },
        onLayers = { showLayers = true },
        attribution = LayerStyle.attribution(layers),
        snackbar = snackbar,
        projectName = collected.projectName.takeIf { collected.projectUuid != null },
        recording = if (track.recording) stringResource(R.string.track_recording_status, track.vertices, formatLength(track.lengthM, prefs.units)) else null,
        onRecord = toggleTrack,
        onHub = { ui.onHub(collect.state.value) },
        onSearch = { if (collect.state.value.projectUuid == null) ui.projects = true else ui.search = true },
        onFindCoordinate = { ui.findCoordinate = true },
        onNavigateTo = { if (collect.state.value.projectUuid == null) ui.projects = true else ui.navigateTo = true },
        onMeasure = { ui.measure = MeasureState(it) },
        onPhoto = { ui.takePhoto = true },
        onProjects = { ui.projects = true },
        onExport = { if (collect.state.value.projectUuid == null) message(needsProject) else ui.export = true },
        onCollectSettings = { ui.settings = true },
        onSettings = { showSettings = true },
        onTeam = { showTeam = true },
        wheelSide = prefs.wheelSide,
        metresPerDp = camera?.metersPerDp,
        units = prefs.units,
        rulers = prefs.rulers,
        guidesOn = prefs.guides && prefs.rulers,
        panel = importPanel(imports, importState) { preview = it } ?: collectPanel(ui, collect, collected, measureHere, position) { goTo(commands, it) },
    ) {
        MapScreen(
            layers = layers,
            data = MapData(drawn, sketch, icons, grid),
            showAttribution = false,
            onReady = { commands = it },
            onCameraChanged = { camera = it; if (!it.moving) restingView = it },
            // While the CRS panel covers the collect panel, taps must not add vertices.
            onMapClick = { lat, lon, hits, overlays -> if (importState !is ImportState.NeedCrs) ui.onMapClick(collect, lat, lon, hits, overlays, camera?.metersPerDp?.times(SNAP_DP)) },
        )
    }

    val geoidBad = stringResource(R.string.msg_geoid_bad)
    val pickGeoid = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    val documents = ContentDocuments(context.contentResolver)
                    app.geoids.import(documents.open(uri), safeName(documents.info(uri)))
                }.getOrNull()
            }
            if (name == null) message(geoidBad) else app.settings.prefs.value.let { p ->
                app.settings.save(p.copy(geoid = GeoidChoice.FILE, geoidName = name))
            }
        }
    }
    val geoidFailed by app.geoids.failed.collectAsStateWithLifecycle()
    val passwordNotice by app.gnss.passwordNotice.collectAsStateWithLifecycle()
    LaunchedEffect(passwordNotice) { passwordNotice?.let { message(context.getString(it)); app.gnss.passwordNoticeSeen() } }
    val mockStatus by app.mock.status.collectAsStateWithLifecycle()
    // Back from the developer options: the choice may have been made.
    LifecycleResumeEffect(app.mock) {
        app.mock.retry()
        onPauseOrDispose {}
    }
    LaunchedEffect(showSettings) { if (showSettings) app.mock.retry() }
    if (showSettings) SettingsDialog(prefs, { app.settings.save(it) }, geoidFailed = geoidFailed, mockStatus = mockStatus,
        language = language, onLanguage = { l -> context.findActivity()?.let { AppLocale.set(it, l) } }, onCheckUpdate = checkUpdate,
        onDeveloperOptions = { runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }.onFailure { message(context.getString(R.string.msg_no_app)) } }, onLicenses = { showSettings = false; showLicenses = true }, onPickGeoid = { runCatching { pickGeoid.launch(arrayOf("*/*")) } }) { showSettings = false }
    if (showLicenses) LicensesDialog { showLicenses = false }
    crash?.let { report ->
        val noApp = stringResource(R.string.msg_no_app)
        CrashDialog(
            report,
            onShare = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                runCatching { context.startActivity(Intent.createChooser(send, null)) }.onFailure { message(noApp) }
                app.crashReports.shared()
                crash = null
            },
            onDelete = { app.crashReports.delete(); crash = null },
        )
    }
    if (showLayers) {
        val notReady = stringResource(R.string.msg_map_not_ready)
        val busy = stringResource(R.string.download_busy)
        LayerPanel(
            layers = layers,
            download = download,
            dataSection = {
                DataLayersSection(
                    collected,
                    onVisible = { l, v -> collect.updateLayer(l.copy(visible = v)) },
                    onEdit = { ui.layerEdit = LayerEdit(it) },
                    onAdd = { ui.layerEdit = LayerEdit(null) },
                    onMove = { l, up -> collect.moveLayer(l.meta.uuid, up) },
                    onZoom = { l ->
                        MapData.bounds(listOf(l.copy(visible = true)), collected.features, emptyList())?.let { showLayers = false; commands?.fitBounds(it) }
                    },
                )
            },
            actions = LayerPanelActions(
                onClose = { showLayers = false },
                onSelectBasemap = layersRepo::selectBasemap,
                onRemoveSource = layersRepo::removeSource,
                onDownload = { source ->
                    val c = commands
                    val area = c?.visibleBounds()
                    when {
                        c == null || area == null -> message(notReady)
                        download?.status == DownloadStatus.RUNNING -> message(busy)
                        else -> downloadTarget = DownloadTarget(source, area, c.zoom().toInt())
                    }
                },
                onZoomTo = { b -> commands?.fitBounds(b); showLayers = false },
                onOverlayVisible = layersRepo::setVisible,
                onOverlayOpacity = layersRepo::setOpacity,
                onOverlayColor = layersRepo::setColor,
                onMoveOverlay = layersRepo::moveOverlay,
                onRemoveOverlay = layersRepo::removeOverlay,
                onImport = openImport,
                onAddOnline = { showOnline = true },
                onCancelDownload = layersRepo::cancelDownload,
                onResumeDownload = { download?.let { layersRepo.startDownload(it.request); AreaDownloadService.start(context) } },
                onDismissDownload = layersRepo::dismissDownload,
            ),
        )
    }
    CollectHost(
        ui, collect, collected, app.projectWork, onGoTo = { points -> goTo(commands, points) }, position = session.position, vectors = layers.vectors,
        mapCentre = { camera?.bounds?.let { b -> LatLon((b.south + b.north) / 2, (b.west + b.east) / 2) } },
    ) { message(it) }
    ImportHost(
        imports, importState, collected.projectName.takeIf { collected.projectUuid != null }, preview, commands,
        onMapNeeded = { showLayers = false }, message = { message(it) },
    )

    if (showOnline) {
        OnlineSourceDialog(onAdd = { s, overlay -> layersRepo.addSource(s, overlay); showOnline = false }, onDismiss = { showOnline = false })
    }
    downloadTarget?.let { t ->
        val forbidden = stringResource(R.string.download_forbidden)
        DownloadAreaDialog(
            source = t.source,
            area = t.area,
            currentZoom = t.zoom,
            onStart = { request ->
                downloadTarget = null
                try {
                    layersRepo.startDownload(request)
                    AreaDownloadService.start(context)
                } catch (e: DownloadForbiddenException) {
                    message(forbidden)
                }
            },
            onDismiss = { downloadTarget = null },
        )
    }

    if (showDetail) {
        val label = stringResource(
            when (sourceKind) {
                GnssSourceKind.INTERNAL -> R.string.gnss_source_internal
                GnssSourceKind.BLUETOOTH -> R.string.gnss_source_bluetooth
                GnssSourceKind.USB -> R.string.gnss_source_usb
                GnssSourceKind.TCP -> R.string.gnss_source_tcp
                GnssSourceKind.SIMULATOR -> R.string.gnss_source_simulator
            },
        )
        val detail = when (sourceKind) {
            GnssSourceKind.BLUETOOTH -> device?.name
            GnssSourceKind.USB -> usb?.label
            GnssSourceKind.TCP -> tcp
            else -> null
        }
        val rawLog by vm.rawLog.state.collectAsStateWithLifecycle()
        GnssDetailScreen(
            session, if (detail != null) "$label: $detail" else label,
            // Raw bytes exist for external receivers only; a running recording stays visible whatever the source.
            rawLog = rawLog.takeIf { it.recording || sourceKind in RAW_SOURCES },
            onRawLog = { action ->
                when (action) {
                    RawLogAction.START -> vm.startRawLog()
                    RawLogAction.STOP -> vm.stopRawLog()
                    RawLogAction.SHARE -> rawLog.file?.let { runCatching { context.startActivity(shareIntent(context, listOf(it))) } }
                }
            },
        ) {
            showDetail = false
        }
    }
    if (showUsb) {
        val denied = stringResource(R.string.msg_usb_denied)
        val unplugged = stringResource(R.string.msg_usb_unplugged)
        UsbReceiverDialog(
            receivers = remember { UsbGnssSource.pluggedReceivers(context) },
            selected = usb,
            baud = usbBaud,
            onPick = { r, baud ->
                showUsb = false
                val asked = requestUsbPermission(context, r) { ok -> if (ok) vm.selectUsb(r, baud) else message(denied) }
                if (!asked) message(unplugged)
            },
            onDismiss = { showUsb = false },
        )
    }
    // ---- Offline team (R3) ----
    val team = app.team
    val teamJoined by team.joined.collectAsStateWithLifecycle()
    val teamMembers by team.members.collectAsStateWithLifecycle()
    val teamNow by produceState(System.currentTimeMillis(), teamJoined) { while (teamJoined) { value = System.currentTimeMillis(); kotlinx.coroutines.delay(2_000) } }
    LaunchedEffect(teamMembers, teamNow, commands) {
        commands?.showTeam(teamMembers.values.mapNotNull { m -> if (m.lat != null && m.lon != null) TeamMark(m.name, m.lat, m.lon, stale = teamNow - m.seenAt > TEAM_STALE_MS) else null })
    }
    var incoming by remember { mutableStateOf<TeamLayer?>(null) }
    LaunchedEffect(team) { team.layers.collect { incoming = it } }
    val teamSent = stringResource(R.string.team_sent)
    val teamFailed = stringResource(R.string.team_send_failed)
    val noPosition = stringResource(R.string.team_no_position)
    if (showTeam) {
        TeamDialog(
            joined = teamJoined, initialName = team.name, initialCode = team.code,
            members = teamMembers.values.sortedBy { it.name.lowercase() }.map { TeamRow(it.name, teamDetail(it, teamNow, session.position.lat, session.position.lon, noPosition)) },
            addresses = if (teamJoined) team.addresses().map { "$it:${team.port}" } else emptyList(),
            layers = collected.layers.map { it.meta.uuid to it.name },
            onJoin = { n, c -> if (!team.join(n, c)) message(teamFailed) },
            onLeave = { team.leave() },
            onConnect = { team.connect(it) },
            onSendLayer = { uuid ->
                val db = collect.currentDb()
                val layer = collected.layers.firstOrNull { it.meta.uuid == uuid }
                if (db != null && layer != null) scope.launch {
                    val sent = withContext(Dispatchers.IO) {
                        runCatching {
                            val dir = newExportDir(context.cacheDir)
                            val file = Exporter.export(db, ExportFormat.GEOJSON, ExportOptions(layerUuids = setOf(uuid), includeTracks = false, includePhotos = false), dir).first()
                            team.sendLayer(layer.name, file.readBytes())
                        }.getOrNull()
                    }
                    message(if (sent != null && sent > 0) teamSent.format(layer.name, sent) else teamFailed)
                }
            },
            onDismiss = { showTeam = false },
        )
    }
    incoming?.let { got ->
        AlertDialog(
            onDismissRequest = { incoming = null },
            title = { Text(stringResource(R.string.team_received_title)) },
            text = { Text(stringResource(R.string.team_received, got.from, got.name, (got.geojson.size + 1023) / 1024)) },
            confirmButton = {
                TextButton({
                    incoming = null
                    scope.launch {
                        val uri = withContext(Dispatchers.IO) {
                            runCatching {
                                val f = File(newExportDir(context.cacheDir), "${got.name.filter { it.isLetterOrDigit() || it == ' ' || it == '_' || it == '-' }.trim().ifEmpty { "layer" }}.geojson")
                                f.writeBytes(got.geojson)
                                fileUri(context, f)
                            }.getOrNull()
                        }
                        if (uri != null) app.imports.start(listOf(uri))
                    }
                }) { Text(stringResource(R.string.team_import)) }
            },
            dismissButton = { TextButton({ incoming = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (showTcp) {
        TcpReceiverDialog(tcp, onConnect = { vm.selectTcp(it); showTcp = false }, onDismiss = { showTcp = false })
    }
    if (showBtPicker) {
        BluetoothPicker(
            selected = device?.address,
            onPick = { vm.selectDevice(it); showBtPicker = false },
            onOpenSettings = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); showBtPicker = false },
            onDismiss = { showBtPicker = false },
        )
    }
    if (showNtrip) {
        NtripDialog(
            initial = ntripProfile,
            connected = ntripEnabled,
            onConnect = { vm.connectNtrip(it); showNtrip = false },
            onDisconnect = { vm.disconnectNtrip(); showNtrip = false },
            onDismiss = { showNtrip = false },
            fetchMountpoints = vm::fetchMountpoints,
        )
    }
}

@Composable
private fun ntripMessageTexts(): (NtripStatus.Error) -> String {
    val unauthorized = stringResource(R.string.msg_ntrip_unauthorized)
    val mount = stringResource(R.string.msg_ntrip_mount)
    val network = stringResource(R.string.msg_ntrip_network)
    val dropped = stringResource(R.string.msg_ntrip_dropped)
    return { e ->
        when (e.reason) {
            NtripFailure.UNAUTHORIZED -> unauthorized
            NtripFailure.MOUNTPOINT_NOT_FOUND -> mount
            NtripFailure.NETWORK -> network.format(e.retryInS)
            NtripFailure.STREAM_ENDED, NtripFailure.PROTOCOL -> dropped.format(e.retryInS)
        }
    }
}

internal fun PositionState.toBadge(external: Boolean) = GnssSessionState(this, receiverConnected = external).toBadge()

internal fun GnssSessionState.toBadge() = GnssBadgeState(
    fix = position.fix,
    accuracyH = position.accuracyH,
    accuracyV = position.accuracyV,
    satellites = position.satellitesUsed,
    satellitesInView = position.satellitesInView,
    receiverConnected = receiverConnected,
    ntripConnected = ntrip is NtripStatus.Connected,
    correctionAgeS = position.correctionAgeS,
)

private data class DownloadTarget(val source: MapSource, val area: Bounds, val zoom: Int)

/** Shows one place, or frames several. */
private fun goTo(commands: MapCommands?, points: List<LatLon>) {
    when (points.size) {
        0 -> Unit
        1 -> commands?.centerOn(points[0].lat, points[0].lon, MY_LOCATION_ZOOM)
        else -> commands?.fitBounds(Bounds(points.minOf { it.lon }, points.minOf { it.lat }, points.maxOf { it.lon }, points.maxOf { it.lat }))
    }
}
