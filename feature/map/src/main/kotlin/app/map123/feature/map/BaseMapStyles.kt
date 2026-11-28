package app.map123.feature.map

object BaseMapStyles {
    /** Default camera: Indonesia. Also written into the style so a style load never resets to the world view. */
    const val DEFAULT_LAT = -2.5
    const val DEFAULT_LON = 118.0
    const val DEFAULT_ZOOM = 4.0

    fun osmRaster(): String = LayerStyle.build(MapLayers())
}
