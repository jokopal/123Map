package app.map123.gnss.nmea

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SatellitesTest {
    private fun s(body: String) = NmeaWriter.sentence(body)
    private val gga = s("GPGGA,120000.00,0654.88464,S,10736.58860,E,4,08,0.6,712.345,M,0.512,M,1.0,0000")

    @Test fun gsvParsesSatelliteBlocksAndIgnoresSignalId() {
        val g = NmeaParser.parse(s("GPGSV,2,1,05,01,45,120,42,02,,,,03,10,359,,04,91,400,99,1")) as Gsv
        assertEquals(5, g.satellitesInView)
        assertEquals(listOf(1, 2, 3, 4), g.satellites.map { it.id })
        assertEquals(GsvSat(1, 45, 120, 42), g.satellites[0])
        assertEquals(GsvSat(2, null, null, null), g.satellites[1])
        assertEquals(GsvSat(3, 10, 359, null), g.satellites[2])
        assertEquals(GsvSat(4, null, null, 99), g.satellites[3]) // out-of-range elevation/azimuth dropped
    }

    @Test fun gsaParsesUsedIdsAndSystemId() {
        val g = NmeaParser.parse(s("GNGSA,A,3,05,12,,,,,,,,,,,1.6,0.9,1.3,3")) as Gsa
        assertEquals(listOf(5, 12), g.usedIds)
        assertEquals(3, g.systemId)
    }

    @Test fun aggregatorMarksUsedSatellitesPerConstellation() {
        val agg = NmeaAggregator()
        listOf(
            gga,
            s("GPGSV,1,1,02,05,40,090,45,07,20,180,30"),
            s("GLGSV,1,1,01,05,60,270,38"),
            s("GPGSA,A,3,05,,,,,,,,,,,,1.6,0.9,1.3"),
            // L5 signal for GPS 05 is stronger: keep the stronger SNR
            s("GPGSV,1,1,01,05,40,090,48,8"),
            gga,
        ).forEach(agg::feed)
        val sats = agg.state.satellites.associateBy { it.constellation to it.id }
        assertEquals(3, sats.size)
        assertTrue(sats.getValue(Constellation.GPS to 5).usedInFix)
        assertEquals(48, sats.getValue(Constellation.GPS to 5).snrDbHz)
        assertFalse(sats.getValue(Constellation.GPS to 7).usedInFix)
        assertFalse(sats.getValue(Constellation.GLONASS to 5).usedInFix) // same ID, other system
    }

    @Test fun gngsaWithoutSystemIdMatchesByIdOnly() {
        val agg = NmeaAggregator()
        listOf(gga, s("GLGSV,1,1,01,70,60,270,38"), s("GNGSA,A,3,70,,,,,,,,,,,,1.6,0.9,1.3"), gga).forEach(agg::feed)
        assertTrue(agg.state.satellites.single().usedInFix)
    }

    @Test fun simulatorProducesSkyplotData() {
        val agg = NmeaAggregator()
        val sim = SimulatedReceiver()
        (39..40).forEach { t -> sim.epoch(t).forEach(agg::feed) }
        val sats = agg.state.satellites
        assertEquals(agg.state.satellitesInView, sats.size)
        assertEquals(agg.state.satellitesUsed, sats.count { it.usedInFix })
        assertTrue(sats.all { it.elevationDeg != null && it.azimuthDeg != null && it.snrDbHz != null })
    }

    @Test fun noGsvKeepsEmptyList() {
        val agg = NmeaAggregator()
        agg.feed(gga)
        assertTrue(agg.state.satellites.isEmpty())
        assertNull(Constellation.fromSystemId(9))
    }
}
