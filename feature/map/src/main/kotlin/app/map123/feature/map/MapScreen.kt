package app.map123.feature.map

import org.maplibre.android.style.layers.PropertyFactory.iconRotate
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
import org.maplibre.android.style.layers.PropertyFactory.textAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import android.graphics.RectF
import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textJustify
import org.maplibre.android.style.layers.PropertyFactory.textRadialOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.PropertyFactory.textVariableAnchor
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import kotlin.math.max

@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    layers: MapLayers = MapLayers(),
    data: MapData = MapData(),
    /** False when the host shows the credits itself (the main screen does, on its baseline strip). */
    showAttribution: Boolean = true,
    onReady: (MapCommands) -> Unit = {},
    onCameraChanged: (CameraInfo) -> Unit = {},
    /** A tap, with the collected features under it (topmost first), or else the overlay features. */
    onMapClick: (lat: Double, lon: Double, hits: List<MapHit>, overlays: List<OverlayHit>) -> Unit = { _, _, _, _ -> },
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnCamera by rememberUpdatedState(onCameraChanged)
    val currentOnClick by rememberUpdatedState(onMapClick)
    val currentLayers by rememberUpdatedState(layers)
    val holder = remember { MapHolder() }
    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                val density = resources.displayMetrics.density
                map.uiSettings.apply {
                    isLogoEnabled = false
                    // Credits are always printed as text (ours or the host's), so the "i" button is redundant.
                    isAttributionEnabled = showAttribution
                    isCompassEnabled = false // the overlay has its own north button
                    attributionGravity = Gravity.BOTTOM or Gravity.END
                    setAttributionMargins(0, 0, (4 * density).toInt(), (2 * density).toInt())
                }
                holder.map = map
                holder.density = density
                holder.emitCamera = { moving ->
                    val cp = map.cameraPosition
                    val box = runCatching { map.projection.visibleRegion.latLngBounds }.getOrNull()
                    val bounds = box?.let { b -> runCatching { Bounds(b.longitudeWest, b.latitudeSouth, b.longitudeEast, b.latitudeNorth) }.getOrNull() }
                    cp.target?.latitude?.let { lat -> currentOnCamera(CameraInfo(lat, cp.zoom, cp.bearing, metersPerPixel(lat, cp.zoom), bounds, moving)) }
                }
                holder.onReady = { currentOnReady(it) }
                map.addOnCameraMoveListener { holder.emitCamera(true) }
                map.addOnCameraIdleListener { holder.emitCamera(false) }
                map.addOnMapClickListener { at ->
                    val hits = holder.hits(at, TOUCH_DP * density)
                    val overlays = if (hits.isEmpty()) holder.overlayHits(at, TOUCH_DP * density) else emptyList()
                    currentOnClick(at.latitude, at.longitude, hits, overlays)
                    true
                }
                holder.load(currentLayers, first = true)
            }
        }
    }
    // Opacity/visibility changes are applied in place; a different set of sources rebuilds the style.
    SideEffect {
        holder.update(layers)
        holder.update(data)
    }
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            // onDispose owns destruction so onDestroy runs exactly once.
            // addObserver replays events, so the view mirrors the lifecycle; unwind what is still active.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
        val attribution = LayerStyle.attribution(layers)
        if (showAttribution && attribution.isNotEmpty()) {
            MapAttribution(Modifier.align(Alignment.BottomStart).padding(start = 4.dp, bottom = 2.dp), attribution)
        }
    }
}

private const val TOUCH_DP = 14f
private const val MAX_HITS = 20
private const val MIN_SPAN_DEG = 0.0002 // about 20 m
private const val TINY_ZOOM = 18.0
private const val MARKER_SOURCE = "app-marker"
private const val MARKER_COLOR = 0xFF4A1F5E.toInt() // brand plum, Tokens.primary
private const val POSITION_SOURCE = "app-position"
private const val POSITION_LAYER = "app-position-dot"

/** Last position shown, kept across style reloads. */
private data class ShownPosition(val lat: Double, val lon: Double, val color: Int, val heading: Float?)

/** Owns the style lifecycle so the UI can swap layers without losing the camera or the position dot. */
private class MapHolder {
    var map: MapLibreMap? = null
    var style: Style? = null
    var emitCamera: (moving: Boolean) -> Unit = {}
    var onReady: (MapCommands) -> Unit = {}
    var appliedKey: String? = null
    var lastPosition: ShownPosition? = null
    var marker: LatLng? = null
    var team: List<TeamMark> = emptyList()
    private var latest: MapLayers? = null
    private var data = MapData()
    private var shown: MapData? = null
    var density = 1f

    fun update(layers: MapLayers) {
        latest = layers
        if (map == null) return
        if (LayerStyle.structureKey(layers) != appliedKey) load(layers, first = false) else style?.let { applyPaint(it, layers) }
    }

    fun update(data: MapData) {
        this.data = data
        style?.let(::applyData)
    }

    private fun applyData(style: Style) {
        if (!style.isFullyLoaded) return
        for (icon in data.icons) if (style.getImage(icon.key) == null) style.addImage(icon.key, icon.bitmap(density))
        if (shown?.features != data.features) style.getSourceAs<GeoJsonSource>(DATA_SOURCE)?.setGeoJson(data.features)
        if (shown?.sketch != data.sketch) style.getSourceAs<GeoJsonSource>(SKETCH_SOURCE)?.setGeoJson(data.sketch)
        if (shown?.grid != data.grid) style.getSourceAs<GeoJsonSource>(GRID_SOURCE)?.setGeoJson(data.grid)
        shown = data
    }

    private fun touchBox(map: MapLibreMap, at: LatLng, radiusPx: Float): RectF {
        val p = map.projection.toScreenLocation(at)
        return RectF(p.x - radiusPx, p.y - radiusPx, p.x + radiusPx, p.y + radiusPx)
    }

    /** Overlay features under the finger, topmost overlay first. */
    fun overlayHits(at: LatLng, radiusPx: Float): List<OverlayHit> {
        val map = map ?: return emptyList()
        val box = touchBox(map, at, radiusPx)
        return latest?.vectors.orEmpty().asReversed().filter { it.visible }.flatMap { v ->
            map.queryRenderedFeatures(box, *LayerStyle.vectorLayerIds(v).toTypedArray()).take(MAX_HITS).map { OverlayHit.of(v, it.properties()) }
        }.distinct().take(MAX_HITS)
    }

    fun hits(at: LatLng, radiusPx: Float): List<MapHit> {
        val map = map ?: return emptyList()
        return map.queryRenderedFeatures(touchBox(map, at, radiusPx), *DATA_LAYERS).mapNotNull { f ->
            val layer = f.getStringProperty(MapData.LAYER) ?: return@mapNotNull null
            MapHit(layer, f.getStringProperty(MapData.FEATURE) ?: return@mapNotNull null)
        }.distinct()
    }

    fun load(layers: MapLayers, first: Boolean) {
        val map = map ?: return
        appliedKey = LayerStyle.structureKey(layers)
        val camera = if (first) null else map.cameraPosition
        style = null
        shown = null
        map.setStyle(Style.Builder().fromJson(LayerStyle.build(layers, includeCamera = first))) { style ->
            addDataLayers(style)
            style.addSource(GeoJsonSource(MARKER_SOURCE))
            style.addLayer(
                CircleLayer("app-marker-ring", MARKER_SOURCE).withProperties(
                    circleRadius(9f),
                    circleColor(MARKER_COLOR),
                    circleStrokeColor(android.graphics.Color.WHITE),
                    circleStrokeWidth(4f),
                ),
            )
            style.addSource(GeoJsonSource(TEAM_SOURCE))
            style.addLayer(
                CircleLayer("app-team", TEAM_SOURCE).withProperties(
                    circleRadius(7f),
                    circleColor(Expression.switchCase(Expression.get("stale"), Expression.color(TEAM_STALE), Expression.color(TEAM_COLOR))),
                    circleStrokeColor(android.graphics.Color.WHITE),
                    circleStrokeWidth(2.5f),
                ),
            )
            style.addLayer(
                SymbolLayer("app-team-label", TEAM_SOURCE).withProperties(
                    textField(Expression.get("name")), textFont(LABEL_FONT), textSize(12f), textColor(android.graphics.Color.BLACK),
                    textHaloColor(android.graphics.Color.WHITE), textHaloWidth(1.5f), textOffset(arrayOf(0f, 1.3f)), textAllowOverlap(true),
                ),
            )
            style.addSource(GeoJsonSource(POSITION_SOURCE))
            style.addLayer(
                SymbolLayer(POSITION_LAYER, POSITION_SOURCE).withProperties(
                    iconAllowOverlap(true), iconIgnorePlacement(true),
                    // The heading is from north, so the mark turns with the map.
                    iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                ),
            )
            // Set the camera after the style loads; setting it earlier gets reset to the world view.
            map.cameraPosition = camera ?: CameraPosition.Builder()
                .target(LatLng(BaseMapStyles.DEFAULT_LAT, BaseMapStyles.DEFAULT_LON))
                .zoom(BaseMapStyles.DEFAULT_ZOOM)
                .build()
            this.style = style
            applyData(style)
            // Opacity/visibility changed while the style was loading still applies.
            latest?.takeIf { LayerStyle.structureKey(it) == appliedKey }?.let { applyPaint(style, it) }
            val commands = MapLibreMapCommands(map, style, this)
            lastPosition?.let { commands.showPosition(it.lat, it.lon, it.color, it.heading) }
            commands.drawMarker()
            commands.drawTeam()
            emitCamera(false)
            onReady(commands)
        }
    }

    private fun applyPaint(style: Style, layers: MapLayers) {
        if (!style.isFullyLoaded) return
        for (o in layers.overlays) {
            style.getLayer(LayerStyle.overlayLayerId(o))?.setProperties(
                rasterOpacity(o.opacity),
                visibility(if (o.visible) Property.VISIBLE else Property.NONE),
            )
        }
        for (v in layers.vectors) {
            val shown = visibility(if (v.visible) Property.VISIBLE else Property.NONE)
            val color = LayerStyle.hex(v.color)
            val (fill, line, point) = LayerStyle.vectorLayerIds(v)
            style.getLayer(fill)?.setProperties(fillColor(color), fillOpacity(LayerStyle.vectorFillOpacity(v)), shown)
            style.getLayer(line)?.setProperties(lineColor(color), lineOpacity(v.opacity), shown)
            style.getLayer(point)?.setProperties(circleColor(color), circleOpacity(v.opacity), circleStrokeOpacity(v.opacity), shown)
        }
    }
}

private const val DATA_SOURCE = "app-data"
private const val TEAM_SOURCE = "app-team"
private val TEAM_COLOR = 0xFF0B7285.toInt()
private val TEAM_STALE = 0xFF8A8F98.toInt()
private const val SKETCH_SOURCE = "app-sketch"
private const val GRID_SOURCE = "app-grid"
private val DATA_LAYERS = arrayOf("app-data-point", "app-data-line", "app-data-fill")
private val LABEL_FONT = arrayOf("map")
private val GRID_COLOR = 0x8C3A3A3A.toInt()

/** Collected features, then the sketch being collected, above every raster layer and below the position dot. */
private fun addDataLayers(style: Style) {
    fun color(key: String) = Expression.toColor(Expression.get(key))
    val isPolygon = Expression.eq(Expression.geometryType(), Expression.literal("Polygon"))
    val isPoint = Expression.eq(Expression.geometryType(), Expression.literal("Point"))
    // The coordinate grid (M-08) under the collected data.
    style.addSource(GeoJsonSource(GRID_SOURCE))
    style.addLayer(LineLayer("app-grid-line", GRID_SOURCE).withProperties(lineColor(GRID_COLOR), lineWidth(1f)))
    style.addLayer(
        SymbolLayer("app-grid-label", GRID_SOURCE).withProperties(
            textField(Expression.get(MapGrid.LABEL)), textFont(LABEL_FONT), textSize(11f), textColor(android.graphics.Color.BLACK),
            textHaloColor(android.graphics.Color.WHITE), textHaloWidth(1.4f), textAnchor(Property.TEXT_ANCHOR_BOTTOM_LEFT),
            textOffset(arrayOf(0.3f, -0.3f)), textAllowOverlap(false),
        ).withFilter(Expression.has(MapGrid.LABEL)),
    )
    style.addSource(GeoJsonSource(DATA_SOURCE))
    style.addSource(GeoJsonSource(SKETCH_SOURCE))
    for ((prefix, source) in listOf("app-data" to DATA_SOURCE, "app-sketch" to SKETCH_SOURCE)) {
        style.addLayer(
            FillLayer("$prefix-fill", source).withProperties(fillColor(color(MapData.FILL))).withFilter(isPolygon),
        )
        style.addLayer(
            LineLayer("$prefix-line", source).withProperties(
                lineColor(color(MapData.COLOR)),
                lineWidth(Expression.toNumber(Expression.get(MapData.WIDTH))),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
        if (source == DATA_SOURCE) {
            style.addLayer(
                SymbolLayer("$prefix-point", source).withProperties(
                    iconImage(Expression.get(MapData.ICON)), iconAllowOverlap(true), iconIgnorePlacement(true),
                ).withFilter(isPoint),
            )
            // Labels last and allowed to give way to each other; the symbols always stay.
            style.addLayer(
                SymbolLayer("$prefix-label", source).withProperties(
                    textField(Expression.get(MapData.LABEL)), textFont(LABEL_FONT), textSize(13f),
                    textColor(android.graphics.Color.BLACK), textHaloColor(android.graphics.Color.WHITE), textHaloWidth(1.6f),
                    textVariableAnchor(arrayOf(Property.TEXT_ANCHOR_LEFT, Property.TEXT_ANCHOR_RIGHT, Property.TEXT_ANCHOR_TOP, Property.TEXT_ANCHOR_BOTTOM)),
                    textRadialOffset(0.9f), textJustify(Property.TEXT_JUSTIFY_AUTO),
                ).withFilter(Expression.has(MapData.LABEL)),
            )
        } else {
            style.addLayer(
                CircleLayer("$prefix-point", source).withProperties(
                    circleRadius(4f), circleColor(color(MapData.COLOR)), circleStrokeColor(android.graphics.Color.WHITE), circleStrokeWidth(1.5f),
                ).withFilter(isPoint),
            )
        }
    }
}

private class MapLibreMapCommands(private val map: MapLibreMap, private val style: Style, private val holder: MapHolder) : MapCommands {
    override fun zoomIn() = map.animateCamera(CameraUpdateFactory.zoomIn())
    override fun zoomOut() = map.animateCamera(CameraUpdateFactory.zoomOut())
    override fun resetNorth() = map.animateCamera(CameraUpdateFactory.bearingTo(0.0))
    override fun rotateTo(bearing: Double) = map.moveCamera(CameraUpdateFactory.bearingTo(bearing))
    override fun flyTo(lat: Double, lon: Double, zoom: Double) =
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), zoom), 1200)

    override fun centerOn(lat: Double, lon: Double, minZoom: Double) =
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), max(map.cameraPosition.zoom, minZoom)), 800)

    override fun fitBounds(bounds: Bounds) {
        if (bounds.east - bounds.west < MIN_SPAN_DEG && bounds.north - bounds.south < MIN_SPAN_DEG) {
            return centerOn((bounds.north + bounds.south) / 2, (bounds.east + bounds.west) / 2, TINY_ZOOM)
        }
        val b = LatLngBounds.from(bounds.north.coerceAtMost(MAX_LAT), bounds.east, bounds.south.coerceAtLeast(-MAX_LAT), bounds.west)
        map.animateCamera(CameraUpdateFactory.newLatLngBounds(b, 48), 1200)
    }

    override fun visibleBounds(): Bounds? = runCatching {
        val b = map.projection.visibleRegion.latLngBounds
        // Across the antimeridian MapLibre returns west > east; take the full width then.
        val (w, e) = if (b.longitudeWest <= b.longitudeEast) b.longitudeWest to b.longitudeEast else -180.0 to 180.0
        Bounds(
            w.coerceIn(-180.0, 180.0), b.latitudeSouth.coerceIn(-MAX_LAT, MAX_LAT),
            e.coerceIn(-180.0, 180.0), b.latitudeNorth.coerceIn(-MAX_LAT, MAX_LAT),
        )
    }.getOrNull()

    override fun zoom(): Double = map.cameraPosition.zoom

    override fun showPosition(lat: Double, lon: Double, colorArgb: Int, heading: Float?) {
        holder.lastPosition = ShownPosition(lat, lon, colorArgb, heading)
        if (!style.isFullyLoaded) return
        val key = PositionMarker.key(colorArgb, heading != null)
        if (style.getImage(key) == null) style.addImage(key, PositionMarker.bitmap(colorArgb, heading != null, holder.density))
        style.getSourceAs<GeoJsonSource>(POSITION_SOURCE)?.setGeoJson(Point.fromLngLat(lon, lat))
        style.getLayerAs<SymbolLayer>(POSITION_LAYER)?.setProperties(iconImage(key), iconRotate(heading ?: 0f))
    }

    override fun showMarker(lat: Double, lon: Double) {
        holder.marker = LatLng(lat, lon)
        drawMarker()
    }

    override fun hideMarker() {
        holder.marker = null
        drawMarker()
    }

    fun drawMarker() {
        if (!style.isFullyLoaded) return
        val points = listOfNotNull(holder.marker?.let { Point.fromLngLat(it.longitude, it.latitude) })
        style.getSourceAs<GeoJsonSource>(MARKER_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(points.map(Feature::fromGeometry)))
    }

    override fun showTeam(members: List<TeamMark>) {
        holder.team = members
        drawTeam()
    }

    fun drawTeam() {
        if (!style.isFullyLoaded) return
        val features = holder.team.map { m ->
            Feature.fromGeometry(Point.fromLngLat(m.lon, m.lat)).apply { addStringProperty("name", m.name); addBooleanProperty("stale", m.stale) }
        }
        style.getSourceAs<GeoJsonSource>(TEAM_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    override fun hidePosition() {
        holder.lastPosition = null
        if (!style.isFullyLoaded) return
        style.getSourceAs<GeoJsonSource>(POSITION_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
    }
}

/** Always-visible attribution of the shown sources (OSM tile policy); the MapLibre "i" dialog stays too. */
@Composable
fun MapAttribution(modifier: Modifier = Modifier, text: String = stringResource(R.string.osm_attribution)) {
    Text(
        text = text,
        color = Color(0xFF1B1B1B),
        fontSize = 11.sp,
        modifier = modifier
            .background(Color(0xD9FFFFFF))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
