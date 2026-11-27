package app.map123.core.model

data class PhotoPoint(
    val meta: SyncMeta,
    val fileName: String,
    val remarks: String,
    val location: Vertex,
)
