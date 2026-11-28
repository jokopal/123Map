package app.map123.gnss.transport

import app.map123.core.model.FixQuality
import app.map123.gnss.nmea.NmeaWriter
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.ntrip.NtripClient
import app.map123.gnss.ntrip.NtripConfig
import app.map123.gnss.ntrip.NtripStatus
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GnssSessionState(
    val position: PositionState = PositionState(),
    /** An external receiver is delivering NMEA right now (not merely selected). */
    val receiverConnected: Boolean = false,
    val ntrip: NtripStatus = NtripStatus.Idle,
)

/** True once NMEA is flowing, even before a fix. */
internal fun PositionState.isReceiving() = fix != FixQuality.NONE || satellitesUsed != null || satellitesInView != null

/**
 * Runs one GNSS source and, when [ntrip] is set and the source accepts corrections, an NTRIP client that
 * sends the latest position as GGA and forwards RTCM to the receiver. Cancel collection to stop both.
 */
fun gnssSession(source: GnssSource?, ntrip: NtripConfig?): Flow<GnssSessionState> = channelFlow {
    if (source == null) {
        send(GnssSessionState())
        awaitClose()
        return@channelFlow
    }
    val state = MutableStateFlow(GnssSessionState())
    launch {
        source.states.collect { p ->
            state.update { it.copy(position = p, receiverConnected = source.isExternalReceiver && p.isReceiving()) }
        }
    }
    if (ntrip != null && source is CorrectionSink) {
        launch {
            NtripClient(ntrip)
                .statusWithRetry(gga = { NmeaWriter.gga(state.value.position) }, sink = source::sendCorrections)
                .collect { s -> state.update { it.copy(ntrip = s) } }
        }
    }
    state.collect { send(it) }
}
