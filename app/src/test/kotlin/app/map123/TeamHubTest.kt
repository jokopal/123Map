package app.map123

import android.app.Application
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Two hubs over loopback, as two phones on one Wi-Fi. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TeamHubTest {
    private val hubs = mutableListOf<TeamHub>()
    private fun hub(id: String) = TeamHub(id).also { hubs += it }

    @After fun tearDown() = hubs.forEach { it.close() }

    @Test fun membersSeeEachOtherAndPositions() = runBlocking {
        val a = hub("aaa")
        val b = hub("bbb")
        a.start("Andi", "Desa-1")
        val port = b.start("Budi", "desa-1 ") // codes compare trimmed, ignoring case
        a.sendPosition(-6.9147, 107.6098, "RTK_FIX", 0.012)
        a.connect("127.0.0.1", port, "bbb")
        val seen = withTimeout(10_000) { b.members.first { it["aaa"]?.lat != null } }
        assertEquals("Andi", seen.getValue("aaa").name)
        assertEquals(-6.9147, seen.getValue("aaa").lat!!, 1e-9)
        assertEquals("RTK_FIX", seen.getValue("aaa").fix)
        assertEquals("Budi", withTimeout(10_000) { a.members.first { "bbb" in it } }.getValue("bbb").name)
    }

    @Test fun layersArriveWhole() = runBlocking {
        val a = hub("aaa")
        val b = hub("bbb")
        a.start("Andi", "x")
        val port = b.start("Budi", "x")
        a.connect("127.0.0.1", port)
        withTimeout(10_000) { a.members.first { "bbb" in it } }
        val geojson = ("{\"type\":\"FeatureCollection\",\"features\":[" + List(2000) { "{\"type\":\"Feature\",\"properties\":{\"n\":$it},\"geometry\":null}" }.joinToString(",") + "]}").toByteArray()
        val received = async { withTimeout(10_000) { b.layers.first() } }
        kotlinx.coroutines.delay(100)
        assertEquals(1, a.sendLayer("Patok Batas", geojson))
        val got = received.await()
        assertEquals("Andi", got.from)
        assertEquals("Patok Batas", got.name)
        assertTrue(got.geojson.contentEquals(geojson))
    }

    @Test fun anotherTeamIsRefused() = runBlocking {
        val a = hub("aaa")
        val b = hub("bbb")
        a.start("Andi", "tim-a")
        val port = b.start("Budi", "tim-b")
        a.connect("127.0.0.1", port)
        kotlinx.coroutines.delay(1_500)
        assertTrue(a.members.value.isEmpty())
        assertTrue(b.members.value.isEmpty())
    }

    @Test fun dialingEachOtherKeepsOneLink() = runBlocking {
        val a = hub("aaa")
        val b = hub("bbb")
        val pa = a.start("Andi", "x")
        val pb = b.start("Budi", "x")
        a.connect("127.0.0.1", pb)
        b.connect("127.0.0.1", pa)
        withTimeout(10_000) { a.members.first { "bbb" in it } }
        withTimeout(10_000) { b.members.first { "aaa" in it } }
        kotlinx.coroutines.delay(1_000)
        a.sendPosition(1.0, 2.0, "SINGLE", null)
        assertEquals(1.0, withTimeout(10_000) { b.members.first { it["aaa"]?.lat != null } }.getValue("aaa").lat!!, 0.0)
        assertEquals(setOf("bbb"), a.members.value.keys)
        assertEquals(setOf("aaa"), b.members.value.keys)
    }

    @Test fun leavingClearsMembersOnTheOtherSide() = runBlocking {
        val a = hub("aaa")
        val b = hub("bbb")
        a.start("Andi", "x")
        val port = b.start("Budi", "x")
        a.connect("127.0.0.1", port)
        withTimeout(10_000) { b.members.first { "aaa" in it } }
        a.stop()
        withTimeout(10_000) { b.members.first { it.isEmpty() } }
        Unit
    }
}
