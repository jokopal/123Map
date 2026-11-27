package app.map123.core.geo

import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals

class CoordinateFormatTest {
    @Test fun dmsSouthLatitude() = assertEquals("6°12'00.00\" S", CoordinateFormat.dms(-6.2, isLat = true))
    @Test fun dmsEastLongitude() = assertEquals("106°49'00.00\" E", CoordinateFormat.dms(106.8166667, isLat = false))
    @Test fun dmsRoundingCarries() = assertEquals("1°00'00.00\" N", CoordinateFormat.dms(0.99999999, isLat = true))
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
