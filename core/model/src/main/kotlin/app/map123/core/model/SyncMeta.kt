package app.map123.core.model

import java.util.UUID

data class SyncMeta(
    val uuid: String,
    /** Epoch milliseconds UTC (wall clock). */
    val createdAt: Long,
    /** Epoch milliseconds UTC (wall clock). */
    val updatedAt: Long,
    val deviceId: String,
    val deleted: Boolean = false,
) {
    companion object {
        fun new(deviceId: String, now: Long): SyncMeta =
            SyncMeta(UUID.randomUUID().toString(), now, now, deviceId)
    }
}
