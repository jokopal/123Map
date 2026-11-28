package app.map123.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FixQualityTest {
    @Test fun mapsGgaCodes() {
        assertEquals(FixQuality.RTK_FIX, FixQuality.fromGga(4))
        assertEquals(FixQuality.RTK_FLOAT, FixQuality.fromGga(5))
        assertEquals(FixQuality.SINGLE, FixQuality.fromGga(1))
        assertEquals(FixQuality.NONE, FixQuality.fromGga(0))
    }

    @Test fun rankOrdersQuality() {
        assertEquals(true, FixQuality.RTK_FIX.isAtLeast(FixQuality.RTK_FIX))
        assertEquals(false, FixQuality.RTK_FLOAT.isAtLeast(FixQuality.RTK_FIX))
        assertEquals(true, FixQuality.DGPS.isAtLeast(FixQuality.SINGLE))
        assertEquals(false, FixQuality.NONE.isAtLeast(FixQuality.SINGLE))
        assertEquals(true, FixQuality.NONE.isAtLeast(FixQuality.NONE))
    }

    @Test fun unknownCodeIsNone() {
        assertEquals(FixQuality.NONE, FixQuality.fromGga(99))
        assertEquals(FixQuality.NONE, FixQuality.fromGga(-1))
    }
}
