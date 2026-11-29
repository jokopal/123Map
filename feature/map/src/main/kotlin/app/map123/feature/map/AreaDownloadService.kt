package app.map123.feature.map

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
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** The Application class implements it. */
interface AreaDownloadHost {
    val mapLayers: MapLayersRepository
}

/**
 * Keeps the process alive while [MapLayersRepository] downloads an area, and shows the progress. The download itself
 * lives in the repository: without this service (start refused) it still runs, only less protected.
 */
class AreaDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val repo get() = (application as? AreaDownloadHost)?.mapLayers

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            repo?.cancelDownload()
            if (job == null) stopSelf()
            return START_NOT_STICKY
        }
        val downloads = repo
        // Must be called promptly after startForegroundService, even if we stop right after.
        if (!goForeground(downloads?.download?.value) || downloads == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        job?.cancel()
        job = scope.launch {
            downloads.download.takeWhile { it?.status == DownloadStatus.RUNNING }.conflate().collect {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(it))
                delay(UPDATE_MS)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15 allows six hours a day: keep what there is, the user can resume. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        repo?.cancelDownload()
        stopSelf()
    }

    private fun goForeground(state: DownloadState?): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification(state), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification(state))
        }
        true
    } catch (e: RuntimeException) {
        Log.e(TAG, "cannot show the download as a foreground service", e)
        false
    }

    private fun notification(state: DownloadState?): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.download_channel_name), NotificationManager.IMPORTANCE_LOW))
        }
        val cancel = PendingIntent.getService(this, 2, Intent(this, AreaDownloadService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val done = state?.progress?.done ?: 0
        val total = state?.progress?.total ?: 0
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(getString(R.string.download_notification_title, state?.request?.name.orEmpty()))
            .setContentText(getString(R.string.download_notification_text, done.toInt(), total.toInt()))
            .setProgress(total.toInt(), done.toInt(), total.toInt() <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.download_notification_cancel), cancel).build())
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AreaDownload"
        private const val CHANNEL_ID = "area_download"
        internal const val NOTIFICATION_ID = 1231
        internal const val ACTION_CANCEL = "app.map123.feature.map.DOWNLOAD_CANCEL"
        private const val UPDATE_MS = 1000L

        /** Call right after [MapLayersRepository.startDownload], from the screen. */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, AreaDownloadService::class.java)) }
                .onFailure { Log.w(TAG, "download runs without its service", it) }
        }
    }
}
