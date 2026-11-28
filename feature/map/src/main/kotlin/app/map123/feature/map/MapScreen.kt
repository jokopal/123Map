package app.map123.feature.map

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
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.visibility
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import kotlin.math.max

@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    layers: MapLayers = MapLayers(),
    /** False when the host shows the credits itself (the main screen does, on its baseline strip). */
    showAttribution: Boolean = true,
    onReady: (MapCommands) -> Unit = {},
    onCameraChanged: (CameraInfo) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnCamera by rememberUpdatedState(onCameraChanged)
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
                holder.emitCamera = {
                    val cp = map.cameraPosition
                    cp.target?.latitude?.let { lat -> currentOnCamera(CameraInfo(lat, cp.zoom, cp.bearing, metersPerPixel(lat, cp.zoom))) }
                }
                holder.onReady = { currentOnReady(it) }
                map.addOnCameraMoveListener { holder.emitCamera() }
                map.addOnCameraIdleListener { holder.emitCamera() }
                holder.load(currentLayers, first = true)
            }
        }
    }
    // Opacity/visibility changes are applied in place; a different set of sources rebuilds the style.
    SideEffect { holder.update(layers) }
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

private const val POSITION_SOURCE = "app-position"
private const val POSITION_LAYER = "app-position-dot"

/** Owns the style lifecycle so the UI can swap layers without losing the camera or the position dot. */
private class MapHolder {
    var map: MapLibreMap? = null
    var style: Style? = null
    var emitCamera: () -> Unit = {}
    var onReady: (MapCommands) -> Unit = {}
    var appliedKey: String? = null
    var lastPosition: Triple<Double, Double, Int>? = null
    private var latest: MapLayers? = null

    fun update(layers: MapLayers) {
        latest = layers
        if (map == null) return
        if (LayerStyle.structureKey(layers) != appliedKey) load(layers, first = false) else style?.let { applyPaint(it, layers) }
    }

    fun load(layers: MapLayers, first: Boolean) {
        val map = map ?: return
        appliedKey = LayerStyle.structureKey(layers)
        val camera = if (first) null else map.cameraPosition
        style = null
        map.setStyle(Style.Builder().fromJson(LayerStyle.build(layers, includeCamera = first))) { style ->
            style.addSource(GeoJsonSource(POSITION_SOURCE))
            style.addLayer(
                CircleLayer(POSITION_LAYER, POSITION_SOURCE).withProperties(
                    circleRadius(7f),
                    circleColor(android.graphics.Color.GRAY),
                    circleStrokeColor(android.graphics.Color.WHITE),
                    circleStrokeWidth(3f),
                ),
            )
            // Set the camera after the style loads; setting it earlier gets reset to the world view.
            map.cameraPosition = camera ?: CameraPosition.Builder()
                .target(LatLng(BaseMapStyles.DEFAULT_LAT, BaseMapStyles.DEFAULT_LON))
                .zoom(BaseMapStyles.DEFAULT_ZOOM)
                .build()
            this.style = style
            // Opacity/visibility changed while the style was loading still applies.
            latest?.takeIf { LayerStyle.structureKey(it) == appliedKey }?.let { applyPaint(style, it) }
            val commands = MapLibreMapCommands(map, style, this)
            lastPosition?.let { (lat, lon, c) -> commands.showPosition(lat, lon, c) }
            emitCamera()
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
    }
}

private class MapLibreMapCommands(private val map: MapLibreMap, private val style: Style, private val holder: MapHolder) : MapCommands {
    override fun zoomIn() = map.animateCamera(CameraUpdateFactory.zoomIn())
    override fun zoomOut() = map.animateCamera(CameraUpdateFactory.zoomOut())
    override fun resetNorth() = map.animateCamera(CameraUpdateFactory.bearingTo(0.0))
    override fun flyTo(lat: Double, lon: Double, zoom: Double) =
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), zoom), 1200)

    override fun centerOn(lat: Double, lon: Double, minZoom: Double) =
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), max(map.cameraPosition.zoom, minZoom)), 800)

    override fun fitBounds(bounds: Bounds) {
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

    override fun showPosition(lat: Double, lon: Double, colorArgb: Int) {
        holder.lastPosition = Triple(lat, lon, colorArgb)
        if (!style.isFullyLoaded) return
        style.getSourceAs<GeoJsonSource>(POSITION_SOURCE)?.setGeoJson(Point.fromLngLat(lon, lat))
        style.getLayerAs<CircleLayer>(POSITION_LAYER)?.setProperties(circleColor(colorArgb))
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
