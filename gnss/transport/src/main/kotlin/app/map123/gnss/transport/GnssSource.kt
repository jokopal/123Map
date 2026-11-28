package app.map123.gnss.transport

import app.map123.gnss.nmea.NmeaAggregator
import app.map123.gnss.nmea.PositionState
import app.map123.gnss.nmea.SimulatedReceiver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

enum class GnssSourceKind { INTERNAL, BLUETOOTH, USB, TCP, SIMULATOR }

/** A position stream. Collecting starts the source; cancelling the collector stops it and frees the hardware. */
interface GnssSource {
    val states: Flow<PositionState>

    /** True for an external receiver (Bluetooth/USB/simulated RTK); false for the phone's own GNSS chip. */
    val isExternalReceiver: Boolean
}

/** Simulated RTK receiver fed through the real NMEA parser, one epoch per [periodMs]. Accepts (ignores) corrections. */
class SimulatorSource(
    private val receiver: SimulatedReceiver = SimulatedReceiver(),
    private val periodMs: Long = 1000,
) : GnssSource, CorrectionSink {
    override val isExternalReceiver = true

    @Volatile var correctionBytes: Long = 0
        private set

    override fun sendCorrections(bytes: ByteArray) {
        correctionBytes += bytes.size
    }

    override val states: Flow<PositionState> = flow {
        val aggregator = NmeaAggregator()
        var t = 0
        while (true) {
            receiver.epoch(t).forEach(aggregator::feed)
            emit(aggregator.state)
            t++
            delay(periodMs)
        }
    }
}
