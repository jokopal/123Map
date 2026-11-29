package app.map123.feature.map

import com.google.gson.JsonObject
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Read-only vector overlay (M-05): a WGS84 GeoJSON file in the maps folder. Drawn above the raster overlays and
 * below the project data, in list order (last = top). [fields] is the attribute order of the file.
 */
data class VectorOverlay(
    val id: String,
    val name: String,
    val path: String,
    val color: Int,
    val opacity: Float = 1f,
    val visible: Boolean = true,
    val bounds: Bounds? = null,
    val fields: List<String> = emptyList(),
) {
    internal fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("path", path).put("color", color).put("opacity", opacity.toDouble()).put("visible", visible)
        .put("fields", JSONArray(fields))
        .apply { bounds?.let { put("bounds", it.toCsv()) } }

    companion object {
        internal fun fromJson(o: JSONObject) = VectorOverlay(
            id = o.getString("id"),
            name = o.optString("name"),
            path = o.getString("path"),
            color = o.getInt("color"),
            opacity = o.optDouble("opacity", 1.0).toFloat(),
            visible = o.optBoolean("visible", true),
            bounds = Bounds.parseCsv(o.optString("bounds", "")),
            fields = o.optJSONArray("fields")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
        )
    }
}

/** A vector overlay to be added; [write] puts the GeoJSON in the given file (called off the main thread by the host). */
class NewVector(val name: String, val color: Int, val bounds: Bounds?, val fields: List<String> = emptyList(), val write: (File) -> Unit)

/** An overlay feature under the finger, with its filled attributes in the order of the file. */
data class OverlayHit(val overlayId: String, val overlayName: String, val attributes: List<Pair<String, String>>) {
    companion object {
        private val FIRST = listOf("name", "remarks")

        fun of(overlay: VectorOverlay, properties: JsonObject?): OverlayHit {
            // The renderer returns properties in no particular order.
            val order = FIRST + overlay.fields
            val rank = order.withIndex().reversed().associate { (i, key) -> key to i }
            val attributes = properties?.entrySet().orEmpty()
                .filter { !it.value.isJsonNull }
                .map { it.key to if (it.value.isJsonPrimitive) it.value.asString else it.value.toString() }
                .filter { it.second.isNotBlank() }
                .sortedWith(compareBy({ rank[it.first] ?: Int.MAX_VALUE }, { it.first }))
            return OverlayHit(overlay.id, overlay.name, attributes)
        }
    }
}
