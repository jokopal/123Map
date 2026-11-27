package app.map123.core.model

data class Layer(
    val meta: SyncMeta,
    val name: String,
    val group: String = "",
    val geometryType: GeometryType,
    val color: Int,
    val fillColor: Int,
    val lineWidth: Float = 3f,
    val pointShape: PointShape = PointShape.CIRCLE,
    val pngSymbol: ByteArray? = null,
    val zIndex: Int = 0,
    val labelFieldUuid: String? = null,
    val active: Boolean = true,
    val visible: Boolean = true,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Layer) return false
        return meta == other.meta && name == other.name && group == other.group &&
            geometryType == other.geometryType && color == other.color &&
            fillColor == other.fillColor && lineWidth == other.lineWidth &&
            pointShape == other.pointShape && pngSymbol.contentEquals(other.pngSymbol) &&
            zIndex == other.zIndex && labelFieldUuid == other.labelFieldUuid &&
            active == other.active && visible == other.visible
    }

    override fun hashCode(): Int {
        var h = meta.hashCode()
        h = 31 * h + name.hashCode()
        h = 31 * h + group.hashCode()
        h = 31 * h + geometryType.hashCode()
        h = 31 * h + color
        h = 31 * h + fillColor
        h = 31 * h + lineWidth.hashCode()
        h = 31 * h + pointShape.hashCode()
        h = 31 * h + pngSymbol.contentHashCode()
        h = 31 * h + zIndex
        h = 31 * h + (labelFieldUuid?.hashCode() ?: 0)
        h = 31 * h + active.hashCode()
        h = 31 * h + visible.hashCode()
        return h
    }
}
