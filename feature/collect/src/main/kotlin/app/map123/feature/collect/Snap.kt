package app.map123.feature.collect

import app.map123.core.model.LatLon
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Snapping (C-12): a vertex placed on the map lands exactly on the nearest existing vertex within [toleranceM], so
 * neighbouring parcels share a corner instead of leaving a sliver. Only finished features of visible layers count, and
 * never the feature being drawn or edited ([exclude]), which would fold onto itself.
 */
object Snap {
    fun target(state: CollectState, lat: Double, lon: Double, toleranceM: Double, exclude: String? = null): LatLon? {
        val mPerDegLon = M_PER_DEG * cos(Math.toRadians(lat))
        var best: LatLon? = null
        var bestM = toleranceM
        for (layer in state.layers) {
            if (!layer.visible) continue
            for (f in state.features[layer.meta.uuid].orEmpty()) {
                if (f.meta.uuid == exclude || f.meta.uuid == state.open?.meta?.uuid) continue
                for (v in f.orderedVertices()) {
                    val d = hypot((v.lat - lat) * M_PER_DEG, (v.lon - lon) * mPerDegLon)
                    if (d <= bestM) { bestM = d; best = v.toLatLon() }
                }
            }
        }
        return best
    }

    private const val M_PER_DEG = 111_320.0
}
