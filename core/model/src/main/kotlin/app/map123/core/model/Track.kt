package app.map123.core.model

data class Track(
    val meta: SyncMeta,
    val name: String,
    val color: Int,
    val remarks: String,
    val vertices: List<Vertex>,
)
