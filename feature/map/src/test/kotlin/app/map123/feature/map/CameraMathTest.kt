package app.map123.feature.map

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraMathTest {
    @Test fun equatorZoom0() = assertEquals(40075016.686 / 512, metersPerPixel(0.0, 0.0), 1e-6)

    @Test fun halvesPerZoom() = assertEquals(metersPerPixel(-2.5, 4.0) / 2, metersPerPixel(-2.5, 5.0), 1e-9)

    @Test fun cosLatitude() = assertEquals(metersPerPixel(0.0, 10.0) * 0.5, metersPerPixel(60.0, 10.0), 1e-6)
}
