package app.map123

import app.map123.gnss.transport.GnssSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssSourcesTest {
    /** The simulated RTK receiver is for development: never offered in a release build. */
    @Test fun simulatorOnlyInDebugBuilds() {
        assertEquals(BuildConfig.DEBUG, GnssSourceKind.SIMULATOR in GNSS_SOURCES)
        assertTrue(GNSS_SOURCES.containsAll(listOf(GnssSourceKind.INTERNAL, GnssSourceKind.BLUETOOTH, GnssSourceKind.USB, GnssSourceKind.TCP)))
    }
}
