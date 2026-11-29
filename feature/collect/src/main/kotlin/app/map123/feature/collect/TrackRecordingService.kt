package app.map123.feature.collect

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import app.map123.core.model.FixQuality
import app.map123.core.model.LatLon
import app.map123.core.storage.ProjectDb
import app.map123.gnss.nmea.PositionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * What [TrackRecordingService] needs from the app. The Application class implements it; GNSS session code stays in
 * gnss:transport/app and is reached only through [trackPositions].
 */
interface TrackRecordingHost {
    /** Live receiver solutions (e.g. the GNSS session output). Collected for as long as recording runs. */
    val trackPositions: Flow<PositionState>

    /** The open project the track is written to; null means no project is open and recording stops. */
    fun trackProject(): ProjectDb?

    /** Antenna height and frame tag for track vertices. */
    fun trackGnssContext(): GnssContext
}

data class TrackRecordingState(
    val recording: Boolean = false,
    val trackUuid: String? = null,
    val vertices: Int = 0,
    val lengthM: Double = 0.0,
    /** Newest vertex, for drawing the track live. */
    val last: LatLon? = null,
)

/**
 * Foreground service (type location) that records a track while the screen is off (C-08). Start it with [start];
 * it keeps a partial wake lock while recording so external receivers keep streaming. If the system restarts it,
 * it resumes the same track.
 */
class TrackRecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var recorder: TrackRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs().edit().remove(KEY_TRACK).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        // Must be called promptly after startForegroundService, even if we stop right after.
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (recorder == null) begin(intent, redelivered = flags and START_FLAG_REDELIVERY != 0)
        return START_REDELIVER_INTENT
    }

    private fun begin(intent: Intent?, redelivered: Boolean) {
        val host = application as? TrackRecordingHost
        val db = host?.trackProject()
        if (host == null || db == null) {
            Log.w(TAG, "no TrackRecordingHost or no open project; not recording")
            stopSelf()
            return
        }
        val filter = StreamingFilter(
            minDistanceM = intent?.getDoubleExtra(EXTRA_MIN_DISTANCE, -1.0)?.takeIf { it >= 0 },
            minIntervalMs = intent?.getLongExtra(EXTRA_MIN_INTERVAL, -1L)?.takeIf { it >= 0 } ?: DEFAULT_INTERVAL_MS.takeIf {
                intent?.hasExtra(EXTRA_MIN_DISTANCE) != true
            },
            minFix = intent?.getStringExtra(EXTRA_MIN_FIX)?.let { runCatching { FixQuality.valueOf(it) }.getOrNull() } ?: FixQuality.NONE,
        )
        val rec = TrackRecorder(db, filter, host.trackGnssContext())
        val resumeUuid = prefs().getString(KEY_TRACK, null)?.takeIf { redelivered }
        val track = resumeUuid?.let { runCatching { rec.resume(it) }.getOrNull() }
            ?: rec.start(intent?.getStringExtra(EXTRA_NAME) ?: "Track", intent?.getIntExtra(EXTRA_COLOR, DEFAULT_COLOR) ?: DEFAULT_COLOR)
        prefs().edit().putString(KEY_TRACK, track.meta.uuid).apply()
        recorder = rec
        acquireWakeLock()
        publish(rec)
        job = scope.launch {
            host.trackPositions.collect { p ->
                try {
                    if (rec.offer(p) != null) publish(rec)
                } catch (e: Exception) {
                    Log.e(TAG, "track vertex not written", e)
                }
            }
        }
    }

    private fun publish(rec: TrackRecorder) {
        mutableState.value = TrackRecordingState(true, rec.track?.meta?.uuid, rec.vertexCount, rec.lengthM, rec.last)
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(rec.vertexCount, rec.lengthM))
    }

    private fun goForeground(): Boolean = try {
        val n = notification(recorder?.vertexCount ?: 0, recorder?.lengthM ?: 0.0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        true
    } catch (e: RuntimeException) {
        // Android 14+: SecurityException without location permission; 12+: start from background not allowed.
        Log.e(TAG, "cannot start foreground track recording", e)
        false
    }

    private fun notification(vertices: Int, lengthM: Double): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.track_channel_name), NotificationManager.IMPORTANCE_LOW),
            )
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TrackRecordingService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val length = if (lengthM < 1000) String.format(Locale.ROOT, "%.0f m", lengthM) else String.format(Locale.ROOT, "%.2f km", lengthM / 1000)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_track)
            .setContentTitle(getString(R.string.track_notification_title))
            .setContentText(resources.getQuantityString(R.plurals.track_notification_text, vertices, vertices, length))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.track_stop), stop).build())
            .build()
    }

    private fun acquireWakeLock() {
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "123Map:track")
            .apply { setReferenceCounted(false); acquire(WAKE_LOCK_TIMEOUT_MS) }
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        recorder?.stop()
        recorder = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        mutableState.value = TrackRecordingState()
        super.onDestroy()
    }

    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    companion object {
        private const val TAG = "TrackRecording"
        private const val CHANNEL_ID = "track_recording"
        private const val NOTIFICATION_ID = 1230
        private const val PREFS = "track_recording"
        private const val KEY_TRACK = "track_uuid"
        private const val ACTION_START = "app.map123.feature.collect.TRACK_START"
        private const val ACTION_STOP = "app.map123.feature.collect.TRACK_STOP"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_COLOR = "color"
        private const val EXTRA_MIN_DISTANCE = "min_distance_m"
        private const val EXTRA_MIN_INTERVAL = "min_interval_ms"
        private const val EXTRA_MIN_FIX = "min_fix"
        private const val DEFAULT_INTERVAL_MS = 1000L
        private const val DEFAULT_COLOR = 0xFF4A1F5E.toInt()
        /** Upper bound so a forgotten recording cannot hold the CPU forever (12 h). */
        private const val WAKE_LOCK_TIMEOUT_MS = 12 * 60 * 60 * 1000L

        private val mutableState = MutableStateFlow(TrackRecordingState())

        /** Recording state for the UI (recording flag, track, vertex count, length). */
        val state: StateFlow<TrackRecordingState> = mutableState.asStateFlow()

        /**
         * Intent that starts recording. With neither [minDistanceM] nor [minIntervalMs], one vertex per second.
         * The caller must hold location permission (and POST_NOTIFICATIONS on Android 13+ to see the notification).
         */
        fun startIntent(
            context: Context,
            name: String,
            color: Int,
            minDistanceM: Double? = null,
            minIntervalMs: Long? = null,
            minFix: FixQuality = FixQuality.NONE,
        ): Intent = Intent(context, TrackRecordingService::class.java).setAction(ACTION_START).apply {
            putExtra(EXTRA_NAME, name)
            putExtra(EXTRA_COLOR, color)
            minDistanceM?.let { putExtra(EXTRA_MIN_DISTANCE, it) }
            minIntervalMs?.let { putExtra(EXTRA_MIN_INTERVAL, it) }
            putExtra(EXTRA_MIN_FIX, minFix.name)
        }

        fun start(
            context: Context,
            name: String,
            color: Int,
            minDistanceM: Double? = null,
            minIntervalMs: Long? = null,
            minFix: FixQuality = FixQuality.NONE,
        ) {
            context.startForegroundService(startIntent(context, name, color, minDistanceM, minIntervalMs, minFix))
        }

        fun stop(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_TRACK).apply()
            context.stopService(Intent(context, TrackRecordingService::class.java))
        }
    }
}
