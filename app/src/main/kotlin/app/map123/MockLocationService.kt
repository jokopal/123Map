package app.map123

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

/** Keeps 123Map running while it gives the receiver position to other apps (G-07); its notification can stop it. */
class MockLocationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as App
        if (intent?.action == ACTION_STOP) {
            app.settings.save(app.settings.prefs.value.copy(mockLocation = false))
            stopSelf()
            return START_NOT_STICKY
        }
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        // Restarted after the process was killed: the bridge starts sharing again, or stops this service.
        app.mock
        return START_STICKY
    }

    private fun goForeground(): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        true
    } catch (e: RuntimeException) {
        // No location permission (Android 14+) or started from the background (12+): share without the service.
        Log.w(TAG, "mock location runs without a foreground service", e)
        false
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.mock_channel_name), NotificationManager.IMPORTANCE_LOW))
        }
        val stop = PendingIntent.getService(this, 1, Intent(this, MockLocationService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_123map)
            .setContentTitle(getString(R.string.mock_notification_title))
            .setContentText(getString(R.string.mock_active))
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, getString(R.string.mock_stop), stop).build())
            .build()
    }

    companion object {
        private const val TAG = "MockLocation"
        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_STOP = "app.map123.MOCK_STOP"

        fun run(context: Context, on: Boolean) {
            val intent = Intent(context, MockLocationService::class.java)
            runCatching { if (on) context.startForegroundService(intent) else context.stopService(intent) }
                .onFailure { Log.w(TAG, "mock location service not changed", it) }
        }
    }
}
