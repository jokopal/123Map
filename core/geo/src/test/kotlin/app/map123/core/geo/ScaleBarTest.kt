package app.map123.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScaleBarTest {
    @Test fun twoKm() = assertEquals(ScaleBarSpec(2000.0, 200, "2 km"), ScaleBar.compute(10.0, 200))

    @Test fun twoHundredMeters() = assertEquals(ScaleBarSpec(200.0, 61, "200 m"), ScaleBar.compute(3.3, 120))

    @Test fun thousandKm() = assertEquals("1000 km", ScaleBar.compute(10000.0, 100)!!.label)

    @Test fun subMeter() = assertEquals(ScaleBarSpec(0.2, 50, "0.2 m"), ScaleBar.compute(0.004, 100))

    @Test fun exactPowerOfTen() = assertEquals(ScaleBarSpec(100.0, 100, "100 m"), ScaleBar.compute(1.0, 100))

    @Test fun invalidInputsReturnNull() {
        assertNull(ScaleBar.compute(0.0, 100))
        assertNull(ScaleBar.compute(-1.0, 100))
        assertNull(ScaleBar.compute(Double.NaN, 100))
        assertNull(ScaleBar.compute(Double.POSITIVE_INFINITY, 100))
        assertNull(ScaleBar.compute(10.0, 0))
        assertNull(ScaleBar.compute(0.0001, 100))
        assertNull(ScaleBar.compute(Double.MAX_VALUE, 100))
    }
}
