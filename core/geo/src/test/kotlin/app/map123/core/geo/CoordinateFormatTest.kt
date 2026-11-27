package app.map123.core.geo

import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CoordinateFormatTest {
    @Test fun dmsSouthLatitude() = assertEquals("6°12'00.00\" S", CoordinateFormat.dms(-6.2, isLat = true))
    @Test fun dmsEastLongitude() = assertEquals("106°49'00.00\" E", CoordinateFormat.dms(106.8166667, isLat = false))
    @Test fun dmsRoundingCarries() = assertEquals("1°00'00.00\" N", CoordinateFormat.dms(0.99999999, isLat = true))
    @Test fun dmsRejectsNaN() { assertFailsWith<IllegalArgumentException> { CoordinateFormat.dms(Double.NaN, true) } }
    @Test fun dmsRejectsInfinity() { assertFailsWith<IllegalArgumentException> { CoordinateFormat.dms(Double.POSITIVE_INFINITY, false) } }
    @Test fun dmsRejectsLatOutOfRange() { assertFailsWith<IllegalArgumentException> { CoordinateFormat.dms(91.0, true) } }
    @Test fun dmsRejectsLonOutOfRange() { assertFailsWith<IllegalArgumentException> { CoordinateFormat.dms(181.0, false) } }
    @Test fun dmsTinyNegativeIsNorth() = assertEquals("0°00'00.00\" N", CoordinateFormat.dms(-1e-9, isLat = true))
    @Test fun dmsPadsSeconds() = assertEquals("0°00'05.00\" N", CoordinateFormat.dms(0.0013888889, isLat = true))
    @Test fun dmsSecondsCarryToMinute() = assertEquals("0°01'00.00\" N", CoordinateFormat.dms(0.016666666, isLat = true))
    @Test fun dmsNegativeLonIsWest() = assertEquals("106°49'00.00\" W", CoordinateFormat.dms(-106.8166667, isLat = false))
    @Test fun decimalUsesDotRegardlessOfLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale("in", "ID"))
            assertEquals("-6.20000000", CoordinateFormat.decimal(-6.2))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
