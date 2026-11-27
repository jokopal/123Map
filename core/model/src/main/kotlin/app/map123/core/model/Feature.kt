package app.map123.core.model

data class AttributeField(
    val meta: SyncMeta,
    val layerUuid: String,
    val name: String,
    val type: AttributeType,
    val choices: List<String> = emptyList(),
    val order: Int,
)

data class AttributeValue(
    val meta: SyncMeta,
    val featureUuid: String,
    val fieldUuid: String,
    val value: String,
)

data class Feature(
    val meta: SyncMeta,
    val layerUuid: String,
    val name: String,
    val remarks: String = "",
    val geometryType: GeometryType,
    val vertices: List<Vertex>,
    val attributes: List<AttributeValue>,
) {
    /** Soft-deleted vertices are ignored. */
    fun isGeometryComplete(): Boolean = orderedVertices().size >= when (geometryType) {
        GeometryType.POINT -> 1
        GeometryType.LINE -> 2
        GeometryType.POLYGON -> 3
    }

    fun orderedVertices(): List<Vertex> = vertices.filter { !it.meta.deleted }.sortedBy { it.seq }
}
