package app.map123

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.designsystem.fixColor
import app.map123.core.geo.ScaleBar
import app.map123.feature.map.BaseMapStyles
import app.map123.feature.map.CameraInfo
import app.map123.feature.map.MapCommands
import app.map123.feature.map.MapScreen
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.transport.GnssSourceKind
import app.map123.gnss.transport.InternalGnssSource
import app.map123.gnss.transport.SimulatorSource
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private const val MY_LOCATION_ZOOM = 17.0

private val LOCATION_PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun hasLocationPermission(context: Context) = LOCATION_PERMISSIONS.any {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The top bar is dark teal, so the status bar needs light icons.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            MapTheme {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                val snackbar = remember { SnackbarHostState() }
                var commands by remember { mutableStateOf<MapCommands?>(null) }
                var camera by remember { mutableStateOf<CameraInfo?>(null) }

                // GNSS: source choice survives rotation; the phone source exists only with permission.
                var sourceKind by rememberSaveable { mutableStateOf(GnssSourceKind.INTERNAL) }
                var permitted by remember { mutableStateOf(hasLocationPermission(context)) }
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { result -> permitted = result.values.any { it } }
                LaunchedEffect(Unit) { if (!permitted) permissionLauncher.launch(LOCATION_PERMISSIONS) }
                val source = remember(sourceKind, permitted) {
                    when (sourceKind) {
                        GnssSourceKind.SIMULATOR -> SimulatorSource()
                        GnssSourceKind.INTERNAL -> if (permitted) InternalGnssSource(context.applicationContext) else null
                    }
                }
                // Lifecycle-aware: the GPS stops while the app is in the background.
                val position by remember(source) { source?.states ?: flowOf(PositionState()) }
                    .collectAsStateWithLifecycle(PositionState())

                LaunchedEffect(position, commands) {
                    val lat = position.lat
                    val lon = position.lon
                    if (position.hasPosition && lat != null && lon != null) {
                        commands?.showPosition(lat, lon, fixColor(position.fix).toArgb())
                    } else {
                        commands?.hidePosition()
                    }
                }

                val density = LocalDensity.current
                val maxScalePx = with(density) { 100.dp.roundToPx() }
                // derivedStateOf: camera moves every frame, but the scale bar only recomposes when its spec changes.
                val scale by remember(density) {
                    derivedStateOf { camera?.let { ScaleBar.compute(it.metersPerDp / density.density, maxScalePx) } }
                }
                val waitingText = stringResource(R.string.msg_waiting_position)
                val permissionText = stringResource(R.string.msg_location_permission)
                // Lambdas read state when tapped; taps before the map is ready (commands == null) are ignored.
                val actions = remember {
                    MapActions(
                        zoomIn = { commands?.zoomIn() },
                        zoomOut = { commands?.zoomOut() },
                        resetNorth = { commands?.resetNorth() },
                        zoomToData = {
                            commands?.flyTo(BaseMapStyles.DEFAULT_LAT, BaseMapStyles.DEFAULT_LON, BaseMapStyles.DEFAULT_ZOOM)
                        },
                        myLocation = {
                            val p = position
                            val lat = p.lat
                            val lon = p.lon
                            when {
                                p.hasPosition && lat != null && lon != null -> commands?.centerOn(lat, lon, MY_LOCATION_ZOOM)
                                sourceKind == GnssSourceKind.INTERNAL && !permitted -> {
                                    permissionLauncher.launch(LOCATION_PERMISSIONS)
                                    scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(permissionText) }
                                }
                                else -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(waitingText) }
                            }
                        },
                    )
                }
                MainScreen(
                    gnss = position.toBadge(external = source?.isExternalReceiver == true),
                    scale = scale,
                    actions = actions,
                    gnssSource = sourceKind,
                    onGnssSourceChange = { sourceKind = it },
                    snackbar = snackbar,
                ) {
                    MapScreen(onReady = { commands = it }, onCameraChanged = { camera = it })
                }
            }
        }
    }
}

internal fun PositionState.toBadge(external: Boolean) = GnssBadgeState(
    fix = fix,
    accuracyH = accuracyH,
    accuracyV = accuracyV,
    satellites = satellitesUsed,
    satellitesInView = satellitesInView,
    receiverConnected = external,
    ntripConnected = false,
)
