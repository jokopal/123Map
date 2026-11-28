package app.map123

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.GnssStatusBar
import app.map123.core.designsystem.MapControlButton
import app.map123.core.designsystem.MapTopBar
import app.map123.core.designsystem.ScaleBarView
import app.map123.core.designsystem.Tokens
import app.map123.core.geo.ScaleBarSpec
import app.map123.gnss.transport.GnssSourceKind
import kotlinx.coroutines.launch

/** Map actions that work today; anything else on the screen shows "coming soon". */
data class MapActions(
    val zoomIn: () -> Unit = {},
    val zoomOut: () -> Unit = {},
    val resetNorth: () -> Unit = {},
    val zoomToData: () -> Unit = {},
    val myLocation: () -> Unit = {},
)

private val Gap = 12.dp

@Composable
fun MainScreen(
    gnss: GnssBadgeState,
    scale: ScaleBarSpec?,
    actions: MapActions,
    gnssSource: GnssSourceKind = GnssSourceKind.INTERNAL,
    onGnssSourceChange: (GnssSourceKind) -> Unit = {},
    bluetoothName: String? = null,
    tcpAddress: String? = null,
    usbName: String? = null,
    onNtrip: () -> Unit = {},
    onGnssClick: (() -> Unit)? = null,
    onLayers: (() -> Unit)? = null,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    mapContent: @Composable () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val comingSoonText = stringResource(R.string.coming_soon)
    // One message at a time: repeated taps do not queue a pile of snackbars.
    val comingSoon: () -> Unit = {
        if (snackbar.currentSnackbarData == null) scope.launch { snackbar.showSnackbar(comingSoonText) }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            MapTopBar(
                title = stringResource(R.string.app_name),
                subtitle = stringResource(R.string.no_project),
                onLayers = onLayers ?: comingSoon,
                onRecord = comingSoon,
                onMenu = { menuOpen = true },
                menu = {
                    GnssSourceMenu(
                        expanded = menuOpen,
                        selected = gnssSource,
                        bluetoothName = bluetoothName,
                        tcpAddress = tcpAddress,
                        usbName = usbName,
                        onSelect = { menuOpen = false; onGnssSourceChange(it) },
                        onNtrip = { menuOpen = false; onNtrip() },
                        onDismiss = { menuOpen = false },
                    )
                },
            )
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            ) {
                GnssStatusBar(state = gnss, onClick = onGnssClick ?: comingSoon, modifier = Modifier.fillMaxWidth())
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    mapContent()
                    MapOverlay(scale, actions, comingSoon)
                }
            }
        }
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = 96.dp),
        )
    }
}

@Composable
private fun MapOverlay(scale: ScaleBarSpec?, actions: MapActions, comingSoon: () -> Unit) {
    // Bottom padding leaves the attribution row free.
    BoxWithConstraints(Modifier.fillMaxSize().padding(start = Gap, end = Gap, top = Gap, bottom = 28.dp)) {
        // Short map areas (landscape phones): lay the tool stacks out horizontally so they never collide.
        val compact = maxHeight < 340.dp

        Stack(vertical = !compact, Modifier.align(Alignment.TopStart)) {
            MapControlButton(Icons.Outlined.MyLocation, stringResource(R.string.cd_my_location), actions.myLocation)
            MapControlButton(Icons.Outlined.Search, stringResource(R.string.cd_search), comingSoon)
            MapControlButton(Icons.Outlined.AddAPhoto, stringResource(R.string.cd_geo_photo), comingSoon)
        }

        Row(
            Modifier.align(Alignment.BottomStart),
            horizontalArrangement = Arrangement.spacedBy(Gap),
            verticalAlignment = Alignment.Bottom,
        ) {
            Stack(vertical = !compact) {
                MapControlButton(Icons.Outlined.Straighten, stringResource(R.string.cd_measure_distance), comingSoon)
                MapControlButton(Icons.Outlined.SquareFoot, stringResource(R.string.cd_measure_area), comingSoon)
            }
            ScaleBarView(scale)
        }

        Row(
            Modifier.align(Alignment.BottomEnd),
            horizontalArrangement = Arrangement.spacedBy(Gap),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (compact) EditFab(comingSoon)
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Gap)) {
                if (!compact) EditFab(comingSoon)
                MapControlButton(Icons.Outlined.Add, stringResource(R.string.cd_zoom_in), actions.zoomIn)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MapControlButton(Icons.Outlined.Explore, stringResource(R.string.cd_north), actions.resetNorth)
                    MapControlButton(Icons.Outlined.ZoomOutMap, stringResource(R.string.cd_zoom_data), actions.zoomToData)
                    MapControlButton(Icons.Outlined.Remove, stringResource(R.string.cd_zoom_out), actions.zoomOut)
                }
            }
        }
    }
}

@Composable
private fun GnssSourceMenu(
    expanded: Boolean,
    selected: GnssSourceKind,
    bluetoothName: String?,
    tcpAddress: String?,
    usbName: String?,
    onSelect: (GnssSourceKind) -> Unit,
    onNtrip: () -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.menu_gnss_source),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        GnssSourceKind.entries.forEach { kind ->
            DropdownMenuItem(
                text = {
                    val label = stringResource(
                        when (kind) {
                            GnssSourceKind.INTERNAL -> R.string.gnss_source_internal
                            GnssSourceKind.BLUETOOTH -> R.string.gnss_source_bluetooth
                            GnssSourceKind.USB -> R.string.gnss_source_usb
                            GnssSourceKind.TCP -> R.string.gnss_source_tcp
                            GnssSourceKind.SIMULATOR -> R.string.gnss_source_simulator
                        },
                    )
                    val detail = when (kind) {
                        GnssSourceKind.BLUETOOTH -> bluetoothName
                        GnssSourceKind.USB -> usbName
                        GnssSourceKind.TCP -> tcpAddress
                        else -> null
                    }
                    Text(if (detail != null) "$label: $detail" else label)
                },
                leadingIcon = { RadioButton(selected = kind == selected, onClick = null) },
                onClick = { onSelect(kind) },
            )
        }
        HorizontalDivider()
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_ntrip)) }, onClick = onNtrip)
    }
}

@Composable
private fun EditFab(onClick: () -> Unit) {
    FloatingActionButton(
        onClick = onClick,
        shape = CircleShape,
        containerColor = Color(Tokens.primary),
        contentColor = Color(Tokens.onPrimary),
        modifier = Modifier.size(56.dp),
    ) {
        Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.cd_edit))
    }
}

@Composable
private fun Stack(vertical: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (vertical) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Gap)) { content() }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(Gap)) { content() }
    }
}
