package app.map123.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SyncMetaTest {
    @Test fun newMetaHasUuidAndEqualTimestamps() {
        val m = SyncMeta.new("dev-1", 1000L)
        assertEquals(36, m.uuid.length); assertEquals(1000L, m.createdAt)
        assertEquals(m.createdAt, m.updatedAt); assertFalse(m.deleted)
        assertNotEquals(m.uuid, SyncMeta.new("dev-1", 1000L).uuid)
    }
}
