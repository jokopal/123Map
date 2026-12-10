package app.map123.gnss.transport

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** What [RawLog] is doing: the file being written and the bytes in it so far, or the last finished file. */
data class RawLogState(val file: File? = null, val bytes: Long = 0, val recording: Boolean = false)

/**
 * Records a receiver's byte stream exactly as it arrives (G-08): NMEA, UBX, RTCM, whatever the receiver sends, so it
 * can be post-processed (RTKLIB, receiver vendor tools). Written from the reading thread; started and stopped by the UI.
 */
class RawLog {
    private val lock = Any()
    private var out: OutputStream? = null
    private val _state = MutableStateFlow(RawLogState())
    val state: StateFlow<RawLogState> = _state.asStateFlow()

    /** Starts writing to [file], ending any recording in progress. */
    @Throws(IOException::class)
    fun start(file: File) = synchronized(lock) {
        stopLocked()
        file.parentFile?.mkdirs()
        out = BufferedOutputStream(file.outputStream(), 64 * 1024)
        _state.value = RawLogState(file, 0, recording = true)
    }

    fun write(bytes: ByteArray, n: Int) {
        if (n <= 0) return
        synchronized(lock) {
            val o = out ?: return
            try {
                o.write(bytes, 0, n)
                val s = _state.value
                // Count every write, publish about once per 4 KiB: the UI needs no more.
                val total = s.bytes + n
                if (total / 4096 != s.bytes / 4096) o.flush()
                _state.value = s.copy(bytes = total)
            } catch (_: IOException) {
                stopLocked() // disk full or removed: keep what was written
            }
        }
    }

    /** Ends the recording; returns the finished file, if any. */
    fun stop(): File? = synchronized(lock) { stopLocked() }

    private fun stopLocked(): File? {
        val o = out ?: return null
        out = null
        runCatching { o.close() }
        _state.value = _state.value.copy(recording = false)
        return _state.value.file
    }
}
