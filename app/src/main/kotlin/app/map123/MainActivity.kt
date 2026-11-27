package app.map123

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.map123.core.designsystem.GnssBadgeState
import app.map123.core.designsystem.MapTheme
import app.map123.core.geo.ScaleBar
import app.map123.core.model.FixQuality
import app.map123.feature.map.BaseMapStyles
import app.map123.feature.map.CameraInfo
import app.map123.feature.map.MapCommands
import app.map123.feature.map.MapScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The top bar is dark teal, so the status bar needs light icons.
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        setContent {
            MapTheme {
                var commands by remember { mutableStateOf<MapCommands?>(null) }
                var camera by remember { mutableStateOf<CameraInfo?>(null) }
                val density = LocalDensity.current
                val maxScalePx = with(density) { 100.dp.roundToPx() }
                // derivedStateOf: camera moves every frame, but the scale bar only recomposes when its spec changes.
                val scale by remember(density) {
                    derivedStateOf { camera?.let { ScaleBar.compute(it.metersPerDp / density.density, maxScalePx) } }
                }
                // Taps before the map is ready (commands == null) are ignored.
                val actions = remember {
                    MapActions(
                        zoomIn = { commands?.zoomIn() },
                        zoomOut = { commands?.zoomOut() },
                        resetNorth = { commands?.resetNorth() },
                        zoomToData = {
                            commands?.flyTo(BaseMapStyles.DEFAULT_LAT, BaseMapStyles.DEFAULT_LON, BaseMapStyles.DEFAULT_ZOOM)
                        },
                    )
                }
                MainScreen(GnssBadgeState(FixQuality.NONE, null, null, null), scale, actions) {
                    MapScreen(onReady = { commands = it }, onCameraChanged = { camera = it })
                }
            }
        }
    }
}
