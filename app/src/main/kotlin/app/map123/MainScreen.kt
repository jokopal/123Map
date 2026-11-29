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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.min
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
import app.map123.core.designsystem.ControlAction
import app.map123.core.designsystem.HairlineBorder
import app.map123.core.designsystem.MapControlButton
import app.map123.core.designsystem.MapControlGroup
import app.map123.core.designsystem.ToolWheel
import app.map123.core.designsystem.WheelItem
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
    /** Credits of the visible map sources; shown on the baseline strip. Null = OSM default. */
    attribution: String? = null,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    projectName: String? = null,
    /** Status line while a track is being recorded; null otherwise. */
    recording: String? = null,
    onRecord: (() -> Unit)? = null,
    onHub: (() -> Unit)? = null,
    onProjects: () -> Unit = {},
    onExport: () -> Unit = {},
    onCollectSettings: () -> Unit = {},
    /** Docked below the map in place of the tool wheel (collecting data). */
    panel: (@Composable () -> Unit)? = null,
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
                subtitle = recording ?: projectName ?: stringResource(R.string.no_project),
                recording = recording != null,
                onLayers = onLayers ?: comingSoon,
                onRecord = onRecord ?: comingSoon,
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
                        onProjects = { menuOpen = false; onProjects() },
                        onExport = { menuOpen = false; onExport() },
                        onCollectSettings = { menuOpen = false; onCollectSettings() },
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
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    mapContent()
                    MapOverlay(
                        gnss = gnss,
                        onGnssClick = onGnssClick ?: comingSoon,
                        scale = scale,
                        attribution = attribution ?: stringResource(app.map123.feature.map.R.string.osm_attribution),
                        actions = actions,
                        comingSoon = comingSoon,
                        onHub = onHub ?: comingSoon,
                        showWheel = panel == null,
                    )
                }
                panel?.invoke()
            }
        }
        SnackbarHost(
            snackbar,
            Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom = 140.dp),
        )
    }
}

private val BaselineHeight = 24.dp
private val SideColumn = 48.dp

/**
 * Floating layer over the map:
 *  - GNSS status card on top,
 *  - baseline strip at the bottom (attribution left, scale right),
 *  - half tool wheel standing on the baseline, primary record/edit in its hub,
 *  - my location bottom-left, navigation cards bottom-right.
 */
@Composable
private fun MapOverlay(
    gnss: GnssBadgeState,
    onGnssClick: () -> Unit,
    scale: ScaleBarSpec?,
    attribution: String,
    actions: MapActions,
    comingSoon: () -> Unit,
    onHub: () -> Unit,
    showWheel: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Short map areas (landscape phones): navigation cards go side by side.
        val compact = maxHeight < 340.dp
        val cardShape = RoundedCornerShape(14.dp)
        GnssStatusBar(
            state = gnss,
            onClick = onGnssClick,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .widthIn(max = 560.dp) // landscape/tablet: an instrument card, not a banner
                .fillMaxWidth()
                .clip(cardShape)
                .border(HairlineBorder, cardShape),
        )

        val sideRoom = (if (compact) SideColumn * 2 + 8.dp else SideColumn) + Gap * 2
        val radius = min(min(112.dp, (maxWidth - sideRoom * 2) / 2), maxHeight * 0.42f)
        if (showWheel) ToolWheel(
            items = listOf(
                WheelItem(Icons.Outlined.Straighten, stringResource(R.string.cd_measure_distance), comingSoon),
                WheelItem(Icons.Outlined.SquareFoot, stringResource(R.string.cd_measure_area), comingSoon),
                WheelItem(Icons.Outlined.AddAPhoto, stringResource(R.string.cd_geo_photo), comingSoon),
                WheelItem(Icons.Outlined.Search, stringResource(R.string.cd_search), comingSoon),
            ),
            hubIcon = Icons.Outlined.Edit,
            hubContentDescription = stringResource(R.string.cd_edit),
            onHub = onHub,
            radius = radius,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = BaselineHeight),
        )

        MapControlButton(
            Icons.Outlined.MyLocation,
            stringResource(R.string.cd_my_location),
            actions.myLocation,
            Modifier.align(Alignment.BottomStart).padding(start = Gap, bottom = BaselineHeight + Gap),
        )

        val navigation = listOf(
            ControlAction(Icons.Outlined.Explore, stringResource(R.string.cd_north), actions.resetNorth),
            ControlAction(Icons.Outlined.ZoomOutMap, stringResource(R.string.cd_zoom_data), actions.zoomToData),
        )
        val zoom = listOf(
            ControlAction(Icons.Outlined.Add, stringResource(R.string.cd_zoom_in), actions.zoomIn),
            ControlAction(Icons.Outlined.Remove, stringResource(R.string.cd_zoom_out), actions.zoomOut),
        )
        val navModifier = Modifier.align(Alignment.BottomEnd).padding(end = Gap, bottom = BaselineHeight + Gap)
        if (compact) {
            Row(navModifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                MapControlGroup(navigation)
                MapControlGroup(zoom)
            }
        } else {
            Column(navModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MapControlGroup(navigation)
                MapControlGroup(zoom)
            }
        }

        BaselineStrip(attribution, scale, Modifier.align(Alignment.BottomCenter))
    }
}

/** Thin strip closing the map: source credits (tile policy) and the scale bar. */
@Composable
private fun BaselineStrip(attribution: String, scale: ScaleBarSpec?, modifier: Modifier = Modifier) {
    val line = Color(Tokens.hairline)
    Row(
        modifier
            .fillMaxWidth()
            .height(BaselineHeight)
            .background(Color(Tokens.glass))
            .drawBehind { drawLine(line, Offset(0f, 0f), Offset(size.width, 0f), 1f) }
            .padding(horizontal = 8.dp)
            .testTag("baseline_strip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            attribution,
            modifier = Modifier.weight(1f),
            color = Color(Tokens.onSurfaceVariant),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        ScaleBarView(scale, Modifier.padding(start = 8.dp))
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
    onProjects: () -> Unit,
    onExport: () -> Unit,
    onCollectSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_projects)) }, onClick = onProjects)
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_export)) }, onClick = onExport)
        ImportMenuItem(onDismiss)
        DropdownMenuItem(text = { Text(stringResource(R.string.collect_settings)) }, onClick = onCollectSettings)
        HorizontalDivider()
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
