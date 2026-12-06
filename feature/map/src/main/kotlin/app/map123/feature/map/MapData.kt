package app.map123.feature.map

import app.map123.core.model.Feature
import app.map123.core.model.GeometryType
import app.map123.core.model.LatLon
import app.map123.core.model.Layer
import app.map123.core.model.Track
import org.json.JSONObject
import java.util.Locale

/** A photo point on the map (C-09). */
data class PhotoMark(val uuid: String, val at: LatLon)

/** A collected feature under the finger; [MapData.PHOTO_LAYER] for a photo point. */
data class MapHit(val layerUuid: String, val featureUuid: String)

/** GeoJSON drawn above the raster layers: finished [features], and the [sketch] being collected. */
data class MapData(val features: String = EMPTY, val sketch: String = EMPTY, val icons: List<PointIcon> = emptyList(), val grid: String = EMPTY) {
    companion object {
        const val EMPTY = """{"type":"FeatureCollection","features":[]}"""
        internal const val LAYER = "l"
        internal const val FEATURE = "u"
        internal const val COLOR = "c"
        internal const val FILL = "f"
        internal const val WIDTH = "w"
        internal const val ICON = "s"
        internal const val LABEL = "t"

        /** [MapHit.layerUuid] of a photo point. */
        const val PHOTO_LAYER = "photo"

        /** [Layer.labelFieldUuid] for "label with the feature name" instead of an attribute. */
        const val LABEL_NAME = "name"

        /** The map has glyphs for Latin and general punctuation only; MapLibre drops a whole label it lacks one glyph of. */
        internal fun label(layer: Layer, f: Feature): String? {
            val field = layer.labelFieldUuid ?: return null
            val text = if (field == LABEL_NAME) f.name else f.attributes.firstOrNull { it.fieldUuid == field }?.value.orEmpty()
            return text.trim().take(MAX_LABEL).map { if (it.code < 0x200 || it.code in 0x2000..0x20FF) it else '?' }.joinToString("").ifEmpty { null }
        }

        /** Visible layers in drawing order, then tracks, photos on top; [hidden] (the open feature) is drawn by [sketch] instead. */
        fun features(layers: List<Layer>, features: Map<String, List<Feature>>, tracks: List<Track>, hidden: String?, photos: List<PhotoMark> = emptyList()): String {
            val parts = ArrayList<String>()
            for (layer in layers) {
                if (!layer.visible) continue
                val icon = if (layer.geometryType == GeometryType.POINT) PointIcon.of(layer).key else null
                for (f in features[layer.meta.uuid].orEmpty()) {
                    if (f.meta.uuid == hidden) continue
                    val points = f.orderedVertices().map { it.toLatLon() }
                    geometry(f.geometryType, points)?.let { parts += item(it, layer.color, layer.fillColor, layer.lineWidth, layer.meta.uuid, f.meta.uuid, icon, label(layer, f)) }
                }
            }
            for (t in tracks) {
                val points = t.vertices.filter { !it.meta.deleted }.sortedBy { it.seq }.map { it.toLatLon() }
                if (points.size >= 2) parts += item(geometry(GeometryType.LINE, points)!!, t.color, t.color, TRACK_WIDTH, null, null)
            }
            for (p in photos) parts += item(point(p.at), PointIcon.PHOTO_COLOR, PointIcon.PHOTO_COLOR, TRACK_WIDTH, PHOTO_LAYER, p.uuid, PointIcon.PHOTO.key)
            return collection(parts)
        }

        /** The open line/polygon with its vertices, the live track, the averaging mean, and what is being measured. */
        fun sketch(
            open: Feature?, layer: Layer?, liveTrack: List<LatLon>, trackColor: Int, mean: LatLon?, meanColor: Int,
            measured: List<LatLon> = emptyList(), measuredArea: Boolean = false, pin: LatLon? = null,
        ): String {
            val parts = ArrayList<String>()
            if (liveTrack.size >= 2) parts += item(geometry(GeometryType.LINE, liveTrack)!!, trackColor, trackColor, TRACK_WIDTH, null, null)
            if (open != null && layer != null) {
                val points = open.orderedVertices().map { it.toLatLon() }
                // Two vertices of a polygon are still a line.
                if (points.size >= 2) {
                    val shape = if (open.geometryType == GeometryType.POLYGON && points.size < 3) GeometryType.LINE else open.geometryType
                    parts += item(geometry(shape, points)!!, layer.color, layer.fillColor, layer.lineWidth, null, null)
                }
                points.forEach { parts += item(point(it), layer.color, layer.fillColor, layer.lineWidth, null, null) }
            }
            if (measured.size >= 2) {
                val shape = if (measuredArea && measured.size >= 3) GeometryType.POLYGON else GeometryType.LINE
                parts += item(geometry(shape, measured)!!, meanColor, (meanColor and 0x00FFFFFF) or 0x33000000, TRACK_WIDTH, null, null)
            }
            measured.forEach { parts += item(point(it), meanColor, meanColor, TRACK_WIDTH, null, null) }
            mean?.let { parts += item(point(it), meanColor, meanColor, TRACK_WIDTH, null, null) }
            // A found coordinate: a white dot ringed in the accent.
            pin?.let { parts += item(point(it), meanColor, 0xFFFFFFFF.toInt(), TRACK_WIDTH * 2, null, null) }
            return collection(parts)
        }

        /** Extent of everything drawn, or null when there is nothing. */
        fun bounds(layers: List<Layer>, features: Map<String, List<Feature>>, tracks: List<Track>): Bounds? {
            var w = Double.MAX_VALUE
            var s = Double.MAX_VALUE
            var e = -Double.MAX_VALUE
            var n = -Double.MAX_VALUE
            val visible = layers.filter { it.visible }.flatMap { features[it.meta.uuid].orEmpty() }.flatMap { it.vertices }
            for (v in visible.asSequence() + tracks.asSequence().flatMap { it.vertices }) {
                if (v.meta.deleted) continue
                w = minOf(w, v.lon); e = maxOf(e, v.lon); s = minOf(s, v.lat); n = maxOf(n, v.lat)
            }
            return if (w > e) null else Bounds(w, s, e, n)
        }

        private const val TRACK_WIDTH = 3f
        private const val MAX_LABEL = 60

        private fun collection(parts: List<String>) =
            if (parts.isEmpty()) EMPTY else parts.joinToString(",", """{"type":"FeatureCollection","features":[""", "]}")

        private fun coord(p: LatLon) = "[${p.lon},${p.lat}]"

        private fun point(p: LatLon) = """{"type":"Point","coordinates":${coord(p)}}"""

        private fun geometry(type: GeometryType, p: List<LatLon>): String? = when (type) {
            GeometryType.POINT -> p.lastOrNull()?.let(::point)
            GeometryType.LINE ->
                if (p.size < 2) null else """{"type":"LineString","coordinates":[${p.joinToString(",") { coord(it) }}]}"""
            GeometryType.POLYGON ->
                if (p.size < 3) null else """{"type":"Polygon","coordinates":[[${(p + p.first()).joinToString(",") { coord(it) }}]]}"""
        }

        private fun item(
            geometry: String, color: Int, fill: Int, width: Float, layer: String?, feature: String?, icon: String? = null, label: String? = null,
        ): String {
            val ids = if (layer != null && feature != null) ""","$LAYER":"$layer","$FEATURE":"$feature"""" else ""
            val look = (icon?.let { ""","$ICON":"$it"""" } ?: "") + (label?.let { ""","$LABEL":${JSONObject.quote(it)}""" } ?: "")
            return """{"type":"Feature","geometry":$geometry,"properties":{"$COLOR":"${rgba(color)}","$FILL":"${rgba(fill)}","$WIDTH":$width$ids$look}}"""
        }

        internal fun rgba(argb: Int): String = String.format(
            Locale.ROOT, "rgba(%d,%d,%d,%.3f)", (argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, ((argb ushr 24) and 0xFF) / 255.0,
        )
    }
}
