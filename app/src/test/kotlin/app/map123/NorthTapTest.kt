package app.map123

import org.junit.Assert.assertEquals
import org.junit.Test

class NorthTapTest {
    @Test fun northUpStartsFollowing() {
        assertEquals(NorthTap.FOLLOW, northTap(following = false, bearing = 0.0))
        assertEquals(NorthTap.FOLLOW, northTap(following = false, bearing = 359.6))
    }

    @Test fun followingGoesBackToNorthUp() = assertEquals(NorthTap.NORTH_UP, northTap(following = true, bearing = 0.0))

    @Test fun turnedByHandGoesBackToNorthUp() {
        assertEquals(NorthTap.NORTH_UP, northTap(following = false, bearing = 40.0))
        assertEquals(NorthTap.NORTH_UP, northTap(following = false, bearing = -40.0))
    }
}
