package app.map123.feature.map

import android.view.Gravity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import kotlin.math.max

@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    onReady: (MapCommands) -> Unit = {},
    onCameraChanged: (CameraInfo) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnCamera by rememberUpdatedState(onCameraChanged)
    val mapView = remember {
        MapView(context).apply {
            onCreate(null)
            getMapAsync { map ->
                val density = resources.displayMetrics.density
                map.uiSettings.apply {
                    isLogoEnabled = false
                    isCompassEnabled = false // the overlay has its own north button
                    attributionGravity = Gravity.BOTTOM or Gravity.END
                    setAttributionMargins(0, 0, (4 * density).toInt(), (2 * density).toInt())
                }
                fun emitCamera() {
                    val cp = map.cameraPosition
                    val lat = cp.target?.latitude ?: return
                    currentOnCamera(CameraInfo(lat, cp.zoom, cp.bearing, metersPerPixel(lat, cp.zoom)))
                }
                map.addOnCameraMoveListener { emitCamera() }
                map.addOnCameraIdleListener { emitCamera() }
                map.setStyle(Style.Builder().fromJson(BaseMapStyles.osmRaster())) { style ->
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
                    map.cameraPosition = CameraPosition.Builder()
                        .target(LatLng(BaseMapStyles.DEFAULT_LAT, BaseMapStyles.DEFAULT_LON))
                        .zoom(BaseMapStyles.DEFAULT_ZOOM)
                        .build()
                    emitCamera()
                    currentOnReady(MapLibreMapCommands(map, style))
                }
            }
        }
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
        MapAttribution(Modifier.align(Alignment.BottomStart).padding(start = 4.dp, bottom = 2.dp))
    }
}

private const val POSITION_SOURCE = "app-position"
private const val POSITION_LAYER = "app-position-dot"

private class MapLibreMapCommands(private val map: MapLibreMap, private val style: Style) : MapCommands {
    override fun zoomIn() = map.animateCamera(CameraUpdateFactory.zoomIn())
    override fun zoomOut() = map.animateCamera(CameraUpdateFactory.zoomOut())
    override fun resetNorth() = map.animateCamera(CameraUpdateFactory.bearingTo(0.0))
    override fun flyTo(lat: Double, lon: Double, zoom: Double) =
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), zoom), 1200)

    override fun centerOn(lat: Double, lon: Double, minZoom: Double) =
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(lat, lon), max(map.cameraPosition.zoom, minZoom)), 800)

    override fun showPosition(lat: Double, lon: Double, colorArgb: Int) {
        if (!style.isFullyLoaded) return
        style.getSourceAs<GeoJsonSource>(POSITION_SOURCE)?.setGeoJson(Point.fromLngLat(lon, lat))
        style.getLayerAs<CircleLayer>(POSITION_LAYER)?.setProperties(circleColor(colorArgb))
    }

    override fun hidePosition() {
        if (!style.isFullyLoaded) return
        style.getSourceAs<GeoJsonSource>(POSITION_SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
    }
}

/** Always-visible OSM attribution (tile usage policy); MapLibre's own "i" dialog stays too. */
@Composable
fun MapAttribution(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.osm_attribution),
        color = Color(0xFF1B1B1B),
        fontSize = 11.sp,
        modifier = modifier
            .background(Color(0xD9FFFFFF))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
