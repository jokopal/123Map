package app.map123

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import app.map123.gnss.transport.UsbGnssSource
import app.map123.gnss.transport.UsbReceiver

private const val ACTION_USB_PERMISSION = "app.map123.USB_PERMISSION"

/**
 * Asks Android for access to [receiver]; [onResult] gets true when granted (or already granted).
 * Returns false when the device is no longer plugged in.
 */
fun requestUsbPermission(context: Context, receiver: UsbReceiver, onResult: (Boolean) -> Unit): Boolean {
    val manager = context.getSystemService(UsbManager::class.java) ?: return false
    val device = UsbGnssSource.findDevice(manager, receiver) ?: return false
    if (manager.hasPermission(device)) {
        onResult(true)
        return true
    }
    val app = context.applicationContext
    val callback = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action != ACTION_USB_PERMISSION) return
            runCatching { app.unregisterReceiver(this) }
            onResult(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) || manager.hasPermission(device))
        }
    }
    ContextCompat.registerReceiver(app, callback, IntentFilter(ACTION_USB_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
    // Explicit package: the system fills in the extras, so the PendingIntent must be mutable on Android 12+.
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
    val pending = PendingIntent.getBroadcast(app, 0, Intent(ACTION_USB_PERMISSION).setPackage(app.packageName), flags)
    manager.requestPermission(device, pending)
    return true
}
