package app.map123

import app.map123.core.designsystem.PositionRow
import android.app.Application
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.map123.core.designsystem.MapTheme
import app.map123.core.geo.GeoidGrid
import app.map123.core.model.FixQuality
import app.map123.core.model.HeightSource
import app.map123.feature.collect.AveragingTarget
import app.map123.feature.collect.GnssContext
import app.map123.feature.collect.PointAverager
import app.map123.feature.collect.Vertices
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CoordinatesTest {
    @get:Rule val rule = createComposeRule()

    @get:Rule val tmp = TemporaryFolder()

    private val lat = -6.9147
    private val lon = 107.6098
    private fun prefs(f: CoordFormat, epsg: Int = 23830) = AppPrefs(coords = f, epsg = epsg)

    @Test fun everyFormatReadsBack() {
        for (f in CoordFormat.entries) for (epsg in listOf(4326, 32748, 3857)) {
            val p = prefs(f, epsg)
            for ((la, lo) in listOf(lat to lon, 5.5483 to 95.3238, -0.0001 to 114.0)) {
                val text = formatPosition(la, lo, p)
                val back = parsePosition(text, p)
                assertNotNull("$f $epsg $text", back)
                assertEquals(text, la, back!!.lat, 2e-8)
                assertEquals(text, lo, back.lon, 2e-8)
            }
        }
    }

    @Test fun formats() {
        assertEquals("-6.91470000, 107.60980000", formatPosition(lat, lon, AppPrefs()))
        assertTrue(formatPosition(lat, lon, prefs(CoordFormat.UTM)).startsWith("48S  788"))
        assertTrue(formatPosition(lat, lon, prefs(CoordFormat.DMS)).startsWith("6°54'52.9200\" S"))
        assertEquals(formatPosition(lat, lon, AppPrefs()), formatPosition(lat, lon, prefs(CoordFormat.CRS, 999999)))
        // Outside UTM and beyond the projection's reach.
        assertTrue(formatPosition(89.9, 0.0, prefs(CoordFormat.CRS, 3857)).startsWith("89.9"))
    }

    @Test fun liveLineFollowsTheFormatAndPrefersMsl() {
        val p = PositionState(FixQuality.RTK_FIX, lat, lon, ellipsoidHeight = 712.5, altitudeMsl = 730.1234)
        assertEquals("-6.91470000, 107.60980000  ·  730.123 m MSL", p.liveLine(AppPrefs(), "%1\$s m MSL", "%1\$s m ell"))
        assertTrue(p.liveLine(prefs(CoordFormat.UTM), "%1\$s m MSL", "%1\$s m ell")!!.startsWith("48S  788"))
        assertEquals("-6.91470000, 107.60980000  ·  712.500 m ell", p.copy(altitudeMsl = null).liveLine(AppPrefs(), "%1\$s m MSL", "%1\$s m ell"))
        assertEquals("-6.91470000, 107.60980000", p.copy(altitudeMsl = null, ellipsoidHeight = null).liveLine(AppPrefs(), "", ""))
        assertNull(p.copy(fix = FixQuality.NONE).liveLine(AppPrefs(), "", ""))
        assertNull(PositionState().liveLine(AppPrefs(), "", ""))
    }

    @Test fun plateFollowsTheFormat() {
        val p = PositionState(FixQuality.SINGLE, lat, lon, altitudeMsl = 730.1234)
        val decimal = p.plate(AppPrefs(), "%1\$s MSL", "%1\$s ell")!!
        assertEquals("WGS84", decimal.system)
        assertEquals(listOf(PositionRow("S", "6.91470000"), PositionRow("E", "107.60980000"), PositionRow("Z", "730.123 MSL")), decimal.rows)
        val utm = p.plate(prefs(CoordFormat.UTM), "%1\$s MSL", "%1\$s ell")!!
        assertEquals("UTM 48S", utm.system)
        assertEquals(listOf("E", "N", "Z"), utm.rows.map { it.axis })
        assertTrue(utm.rows[0].value, utm.rows[0].value.startsWith("788"))
        assertTrue(utm.rows[1].value, utm.rows[1].value.startsWith("9234"))
        val dms = p.plate(prefs(CoordFormat.DMS), "", "")!!.rows
        assertEquals("S", dms[0].axis)
        assertTrue(dms[0].value, dms[0].value.startsWith("6°54'") && !dms[0].value.endsWith("S"))
        assertEquals("712.500 ell", p.copy(altitudeMsl = null, ellipsoidHeight = 712.5).plate(AppPrefs(), "%1\$s MSL", "%1\$s ell")!!.rows.last().value)
        assertNull(PositionState().plate(AppPrefs(), "", ""))
    }

    @Test fun nonsenseIsNotAPosition() {
        for (s in listOf("", "Patok 12", "61S 500000 9000000", "6°70'00\" S 107°00'00\" E", "6°10'00\" S 7°10'00\" S", "788000 9230000")) {
            assertNull(s, parsePosition(s, AppPrefs()))
        }
    }

    private val fix = PositionState(fix = FixQuality.RTK_FIX, lat = lat, lon = lon, ellipsoidHeight = 712.0, altitudeMsl = 700.0, geoidSeparation = 12.0, epoch = 1)

    @Test fun geoidReplacesTheReceiverHeight() {
        val egm = GeoidGrid.egm96()
        val p = fix.withGeoid(egm)
        val n = egm.undulation(lat, lon)!!
        assertEquals(712.0 - n, p.altitudeMsl!!, 1e-9)
        assertEquals(egm.name, p.geoidName)
        val v = Vertices.fromGnss(p, GnssContext(antennaHeight = 2.0), 0)
        assertEquals(HeightSource.APP_GEOID, v.heightSource)
        assertEquals(710.0 - n, v.orthoHeight!!, 1e-9)
        val avg = PointAverager(AveragingTarget.Epochs(2), GnssContext()).apply { add(p, 1); add(p.copy(epoch = 2), 2) }
        assertEquals(HeightSource.APP_GEOID, avg.result()!!.heightSource)
        assertEquals(fix, fix.withGeoid(null))
        val noHeight = fix.copy(ellipsoidHeight = null)
        assertEquals(noHeight, noHeight.withGeoid(egm))
        assertEquals(HeightSource.RECEIVER, Vertices.fromGnss(fix, GnssContext(), 0).heightSource)
    }

    @Test fun geoidFollowsTheSetting() {
        val prefs = MutableStateFlow(AppPrefs())
        val g = Geoids(tmp.root, prefs, CoroutineScope(Dispatchers.Unconfined + Job()), Dispatchers.Unconfined)
        assertNull(g.grid.value)
        prefs.value = AppPrefs(geoid = GeoidChoice.EGM96)
        assertNotNull(g.grid.value)
        prefs.value = AppPrefs(geoid = GeoidChoice.FILE, geoidName = "gone") // no file: receiver heights, no crash
        assertNull(g.grid.value)
        assertThrows(IOException::class.java) { g.import("bukan geoid".byteInputStream(), "x.gtx") }
        assertEquals(0, tmp.root.listFiles()!!.size)
        val egm = GeoidGrid::class.java.getResourceAsStream("egm96-15.pgm")!!
        val name = g.import(egm, "lokal.pgm")
        assertEquals("lokal.pgm", name)
        assertNotNull(g.grid.value!!.undulation(lat, lon))
    }

    @Test fun settingsChooseCrsAndGeoid() {
        val prefs = MutableStateFlow(AppPrefs())
        var picked = 0
        rule.setContent {
            val p by prefs.collectAsState()
            MapTheme { SettingsDialog(p, { prefs.value = it }, onPickGeoid = { picked++ }) {} }
        }
        rule.onNodeWithTag("set_geoid").performScrollTo().performClick()
        rule.onNodeWithTag("set_geoid_FILE").performScrollTo().performClick()
        assertEquals(1, picked) // nothing to switch to yet
        assertEquals(GeoidChoice.RECEIVER, prefs.value.geoid)
        rule.onNodeWithTag("set_geoid").performScrollTo().performClick()
        rule.onNodeWithTag("set_geoid_EGM96").performScrollTo().performClick()
        assertEquals(GeoidChoice.EGM96, prefs.value.geoid)
        rule.onNodeWithTag("set_coords").performScrollTo().performClick()
        rule.onNodeWithTag("set_coords_CRS").performScrollTo().performClick()
        assertEquals(CoordFormat.CRS, prefs.value.coords)
        rule.onNodeWithTag("crspick_search").performTextInput("32748")
        rule.onNodeWithTag("crspick_32748").performClick()
        assertEquals(32748, prefs.value.epsg)
    }

    @Test fun settingsAreKept() {
        val store = RuntimeEnvironment.getApplication().getSharedPreferences("app", Context.MODE_PRIVATE)
        val p = AppPrefs(coords = CoordFormat.CRS, epsg = 32748, geoid = GeoidChoice.FILE, geoidName = "x")
        AppSettings(store).save(p)
        assertEquals(p, AppSettings(store).prefs.value)
    }
}
