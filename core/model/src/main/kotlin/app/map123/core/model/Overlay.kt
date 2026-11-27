package app.map123.core.model

data class Overlay(
    val meta: SyncMeta,
    val path: String,
    val kind: OverlayKind,
    val opacity: Float = 1f,
    val order: Int,
    val visible: Boolean = true,
)
