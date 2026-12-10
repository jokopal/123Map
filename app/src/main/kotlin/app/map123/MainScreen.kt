package app.map123

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.PinDrop
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.width
import app.map123.core.designsystem.hairline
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.outlined.ImportExport
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SquareFoot
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.FieldBookHeader
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.ProjectTab
import app.map123.core.designsystem.RotaryWheel
import app.map123.core.designsystem.WheelSide
import app.map123.core.designsystem.WheelTool
import app.map123.core.designsystem.ControlAction
import app.map123.core.designsystem.MapControlGroup
import app.map123.core.designsystem.ScaleBarView
import app.map123.core.designsystem.Tokens
import app.map123.core.geo.ScaleBarSpec
import app.map123.gnss.transport.GnssSourceKind
import kotlinx.coroutines.launch

/** Map actions that work today; anything else on the screen shows "coming soon". */
data class MapActions(
    val zoomIn: () -> Unit = {},
    val zoomOut: () -> Unit = {},
    /** The north button: back to north-up, or start following the compass ([northTap]). */
    val resetNorth: () -> Unit = {},
    val zoomToData: () -> Unit = {},
    val myLocation: () -> Unit = {},
    /** Opens AR navigation (R5). */
    val ar: () -> Unit = {},
    /** The map's bearing now (read while drawing the needle, so turning the map does not recompose the screen). */
    val bearing: () -> Float = { 0f },
    /** The map turns with the phone's compass. */
    val followCompass: Boolean = false,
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
    /** The live position line was tapped: copy it. */
    onCopyPosition: (() -> Unit)? = null,
    onLayers: (() -> Unit)? = null,
    /** Credits of the visible map sources; shown on the baseline strip. Null = OSM default. */
    attribution: String? = null,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    projectName: String? = null,
    /** Status line while a track is being recorded; null otherwise. */
    recording: String? = null,
    onRecord: (() -> Unit)? = null,
    onHub: (() -> Unit)? = null,
    onSearch: (() -> Unit)? = null,
    onFindCoordinate: (() -> Unit)? = null,
    onNavigateTo: (() -> Unit)? = null,
    /** Takes a photo point at the current position (C-09). */
    onPhoto: (() -> Unit)? = null,
    /** Starts measuring; true = area. */
    onMeasure: ((area: Boolean) -> Unit)? = null,
    onProjects: () -> Unit = {},
    onExport: () -> Unit = {},
    onCollectSettings: () -> Unit = {},
    onSettings: () -> Unit = {},
    /** Offline team (R3); null hides the menu item. */
    onTeam: (() -> Unit)? = null,
    wheelSide: WheelSide = WheelSide.RIGHT,
    /** Docked below the map in place of the tool wheel (collecting data). */
    panel: (@Composable () -> Unit)? = null,
    /** Ground metres per dp at the map's centre, for the rulers; null before the map has a camera. */
    metresPerDp: Double? = null,
    units: Units = Units.METRIC,
    rulers: Boolean = false,
    guidesOn: Boolean = false,
    /** Guides to start with (previews); the user's guides then live in saved state. */
    initialGuides: Guides = Guides(),
    mapContent: @Composable () -> Unit,
) {
    var guides by rememberSaveable(stateSaver = GuidesSaver) { mutableStateOf(initialGuides) }
    val graduation = remember(metresPerDp, units) { metresPerDp?.let { rulerScale(it, units) } }
    val canAdd = guidesOn && guides.count < MAX_GUIDES
    var menuOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val comingSoonText = stringResource(R.string.coming_soon)
    // One message at a time: repeated taps do not queue a pile of snackbars.
    val comingSoon: () -> Unit = {
        if (snackbar.currentSnackbarData == null) scope.launch { snackbar.showSnackbar(comingSoonText) }
    }

    var transfer by remember { mutableStateOf(false) }
    val tools = listOf(
        WheelTool(Icons.Outlined.Edit, stringResource(R.string.tool_record), Icons.Outlined.Add, onHub ?: comingSoon),
        WheelTool(Icons.Outlined.Timeline, stringResource(R.string.tool_track), onClick = onRecord ?: comingSoon),
        WheelTool(Icons.Outlined.Layers, stringResource(R.string.tool_layers), onClick = onLayers ?: comingSoon),
        WheelTool(Icons.Outlined.Search, stringResource(R.string.tool_search), onClick = onSearch ?: comingSoon),
        WheelTool(Icons.Outlined.PinDrop, stringResource(R.string.tool_find_coord), onClick = onFindCoordinate ?: comingSoon),
        WheelTool(Icons.Outlined.Navigation, stringResource(R.string.tool_navigate), onClick = onNavigateTo ?: comingSoon),
        WheelTool(Icons.Outlined.ImportExport, stringResource(R.string.tool_transfer), onClick = { transfer = true }),
        WheelTool(Icons.Outlined.AddAPhoto, stringResource(R.string.tool_photo), onClick = onPhoto ?: comingSoon),
        WheelTool(Icons.Outlined.SquareFoot, stringResource(R.string.tool_area), onClick = { onMeasure?.invoke(true) ?: comingSoon() }),
        WheelTool(Icons.Outlined.Straighten, stringResource(R.string.tool_distance), onClick = { onMeasure?.invoke(false) ?: comingSoon() }),
    )

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            FieldBookHeader(
                state = gnss,
                onGnss = onGnssClick ?: comingSoon,
                onMenu = { menuOpen = true },
                onPosition = onCopyPosition,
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
                        onSettings = { menuOpen = false; onSettings() },
                        onTeam = onTeam?.let { t -> { menuOpen = false; t() } },
                        onDismiss = { menuOpen = false },
                    )
                },
            )
            if (rulers) {
                MapRuler(
                    graduation, metresPerDp, vertical = false, mapSideAtStart = false, guides.vertical, canAdd, guidesOn,
                    { guides = guides.copy(vertical = it) },
                    Modifier
                        .fillMaxWidth()
                        .background(Color(Tokens.paper))
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .height(RulerWidth)
                        .testTag("ruler_top"),
                )
            } else {
                // Without the ruler a hairline closes the header.
                Box(Modifier.fillMaxWidth().height(hairline()).background(Color(Tokens.hairline)))
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            ) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    mapContent()
                    if (rulers) {
                        SideRuler(graduation, metresPerDp, units, wheelSide, guides, canAdd, guidesOn) { guides = it }
                    }
                    MapOverlay(
                        scale = scale,
                        attribution = attribution ?: stringResource(app.map123.feature.map.R.string.osm_attribution),
                        actions = actions,
                        side = wheelSide,
                        tools = if (panel != null) emptyList() else tools,
                        projectTab = {
                            ProjectTab(
                                recording ?: projectName ?: stringResource(R.string.no_project), recording != null, onProjects, it,
                            )
                        },
                    )
                    // Below the project tab: messages never cover the wheel.
                    SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).padding(top = 48.dp))
                }
                panel?.invoke()
            }
        }
    }
    if (transfer) TransferDialog(onExport, { transfer = false })
}

private val BaselineHeight = 24.dp
private val MaxWheel = 214.dp

/**
 * Floating layer over the map:
 *  - project tab hanging from the header,
 *  - tool wheel in the bottom corner of [side], map buttons on the other side,
 *  - baseline strip at the bottom (attribution left, scale right).
 */
@Composable
private fun MapOverlay(
    scale: ScaleBarSpec?,
    attribution: String,
    actions: MapActions,
    side: WheelSide,
    tools: List<WheelTool>,
    projectTab: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Short map areas (landscape phones): map buttons go side by side.
        val compact = maxHeight < 340.dp
        val right = side == WheelSide.RIGHT
        val radius = wheelRadius(maxWidth, maxHeight)
        projectTab(Modifier.align(AbsoluteAlignment.TopLeft))
        RotaryWheel(
            tools, side,
            Modifier.align(if (right) AbsoluteAlignment.BottomRight else AbsoluteAlignment.BottomLeft).padding(bottom = BaselineHeight),
            radius,
        )

        val locate = listOf(ControlAction(Icons.Outlined.MyLocation, stringResource(R.string.cd_my_location), actions.myLocation))
        val navigation = listOf(
            ControlAction(
                Icons.Outlined.Explore,
                stringResource(if (actions.followCompass) R.string.cd_north_following else R.string.cd_north),
                actions.resetNorth,
                selected = actions.followCompass,
            ) { NorthNeedle(actions.bearing, actions.followCompass) },
            ControlAction(Icons.Outlined.ZoomOutMap, stringResource(R.string.cd_zoom_data), actions.zoomToData),
            ControlAction(Icons.Outlined.ViewInAr, stringResource(R.string.cd_ar), actions.ar),
        )
        val zoom = listOf(
            ControlAction(Icons.Outlined.Add, stringResource(R.string.cd_zoom_in), actions.zoomIn),
            ControlAction(Icons.Outlined.Remove, stringResource(R.string.cd_zoom_out), actions.zoomOut),
        )
        val buttons = Modifier.align(if (right) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.BottomRight)
            .padding(start = Gap, end = Gap, bottom = BaselineHeight + Gap)
        if (compact) {
            Row(buttons, Arrangement.spacedBy(8.dp), Alignment.Bottom) {
                val groups = listOf(locate, zoom, navigation)
                (if (right) groups else groups.reversed()).forEach { MapControlGroup(it) }
            }
        } else {
            Column(buttons, Arrangement.spacedBy(8.dp)) { listOf(navigation, zoom, locate).forEach { MapControlGroup(it) } }
        }

        BaselineStrip(attribution, scale, Modifier.align(Alignment.BottomCenter))
    }
}

/** The tool wheel's radius in a map area of [width] x [height]. */
private fun wheelRadius(width: Dp, height: Dp): Dp {
    // Room above the rim for the index, and for the project tab when the wheel reaches under it.
    val room = height - BaselineHeight - if (height < 340.dp) 16.dp else 56.dp
    return min(min(MaxWheel, width * 0.55f), room)
}

/**
 * The see-through ruler on the wheel's side (the map buttons and their compass are on the other), from the top of the
 * map down to above the wheel, and the guide lines over the map.
 */
@Composable
private fun SideRuler(
    graduation: RulerScale?,
    metresPerDp: Double?,
    units: Units,
    side: WheelSide,
    guides: Guides,
    canAdd: Boolean,
    guidesOn: Boolean,
    onGuides: (Guides) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val right = side == WheelSide.RIGHT
        val length = (maxHeight - BaselineHeight - wheelRadius(maxWidth, maxHeight) - 8.dp).coerceAtLeast(0.dp)
        if (guidesOn && metresPerDp != null && guides.count > 0) GuideLines(guides, length, right, metresPerDp, units)
        MapRuler(
            graduation, metresPerDp, vertical = true, mapSideAtStart = right, guides.horizontal, canAdd, guidesOn,
            { onGuides(guides.copy(horizontal = it)) },
            Modifier
                .align(if (right) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft)
                .width(RulerWidth)
                .height(length)
                .background(Color(Tokens.paper).copy(alpha = 0.55f))
                .testTag("ruler_side"),
        )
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
    onSettings: () -> Unit,
    onTeam: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_projects)) }, onClick = onProjects)
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_export)) }, onClick = onExport)
        ImportMenuItem(onDismiss)
        DropdownMenuItem(text = { Text(stringResource(R.string.collect_settings)) }, onClick = onCollectSettings)
        if (onTeam != null) DropdownMenuItem(text = { Text(stringResource(R.string.menu_team)) }, onClick = onTeam, modifier = Modifier.testTag("menu_team"))
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_settings)) }, onClick = onSettings)
        HorizontalDivider()
        Text(
            stringResource(R.string.menu_gnss_source),
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        GNSS_SOURCES.forEach { kind ->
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

/** Import or export, from the wheel. */
@Composable
private fun TransferDialog(onExport: () -> Unit, onDismiss: () -> Unit) {
    val openImport = LocalImport.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tool_transfer)) },
        text = {
            Column {
                TextButton({ onDismiss(); openImport() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.menu_import)) }
                TextButton({ onDismiss(); onExport() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.menu_export)) }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The north button's needle: its plum half points to true north on screen (red would read as a SINGLE fix). */
@Composable
private fun NorthNeedle(bearing: () -> Float, follow: Boolean) {
    val north = Color(if (follow) Tokens.onPrimary else Tokens.primary)
    val south = Color(if (follow) Tokens.secondary else Tokens.outline)
    Canvas(Modifier.size(26.dp).graphicsLayer { rotationZ = -bearing() }) {
        val half = size.width * 0.23f
        val c = center
        drawPath(Path().apply { moveTo(c.x, 0f); lineTo(c.x + half, c.y); lineTo(c.x - half, c.y); close() }, north)
        drawPath(
            Path().apply { moveTo(c.x - half, c.y); lineTo(c.x + half, c.y); lineTo(c.x, size.height); close() },
            south, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round),
        )
    }
}

/** What a tap on the north button does. */
internal enum class NorthTap { NORTH_UP, FOLLOW }

/** Following → north-up; turned by hand → north-up; already north-up → follow the compass. */
internal fun northTap(following: Boolean, bearing: Double): NorthTap {
    val turned = bearing.mod(360.0).let { it > 1.0 && it < 359.0 }
    return if (following || turned) NorthTap.NORTH_UP else NorthTap.FOLLOW
}
