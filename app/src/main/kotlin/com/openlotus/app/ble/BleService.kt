package com.openlotus.app.ble

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.openlotus.app.log.AppLog

private const val TAG = "ble-service"
private const val SERVICE_ID = 1001
private const val CHANNEL_ID = "openlotus_ble_foreground"

/**
 * Runs the BLE stack in an Android Service, independent of the Compose UI lifecycle.
 *
 * The UI binds to this service and gets a [BleBinder] that exposes the same
 * [BleManager] instance. Because the Service runs independently, BLE stays
 * alive when the app is backgrounded and timer frames can be (re)sent even
 * after a dropped link.
 */
class BleService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())

    // Built in onCreate. The Service constructor runs before the base context is
    // attached, so applicationContext is null there and a field initializer
    // crashes with a NullPointerException.
    private lateinit var bleManager: BleManager

    inner class BleBinder : Binder() {
        fun getBleManager(): BleManager = bleManager
    }

    override fun onCreate() {
        super.onCreate()
        bleManager = BleManager(applicationContext).also { manager ->
            manager.onConnectionStateChange = { device ->
                if (device != null) {
                    updateForegroundState()
                } else {
                    // Delay stopping foreground briefly to allow reconnect attempts
                    mainHandler.postDelayed({ updateForegroundState() }, 5000L)
                }
            }
        }
    }

    override fun onBind(intent: Intent): IBinder {
        AppLog.d(TAG, "onBind")
        return BleBinder()
    }

    override fun onUnbind(intent: Intent): Boolean {
        AppLog.d(TAG, "onUnbind")
        return super.onUnbind(intent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLog.d(TAG, "onStartCommand")
        updateForegroundState()
        return START_STICKY
    }

    override fun onDestroy() {
        AppLog.d(TAG, "onDestroy")
        if (::bleManager.isInitialized) {
            bleManager.disconnect()
        }
        stopForeground(true)
        super.onDestroy()
    }

    /**
     * Starts a foreground service when connected (keeps BLE alive in background),
     * stops it when disconnected.
     */
    private fun updateForegroundState() {
        if (bleManager.connectedDevice != null) {
            startForeground(SERVICE_ID, createNotification())
        } else {
            stopForeground(true)
        }
    }

    private fun createNotification(): android.app.Notification {
        val channelId = CHANNEL_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                channelId,
                "OpenLotus BLE",
                android.app.NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
                .createNotificationChannel(channel)
        }
        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("OpenLotus")
            .setContentText("BLE service running")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()
    }
}

/**
 * Watches the service binder and exposes the [BleManager] once bound.
 *
 * [binder] is backed by Compose state so a composable that reads it recomposes
 * when the async bind completes. A plain field would leave the UI on its
 * "initializing" branch until some unrelated state change happened to trigger
 * a recomposition.
 */
class BleServiceConnection : android.content.ServiceConnection {
    var binder by mutableStateOf<BleService.BleBinder?>(null)
        private set

    override fun onServiceConnected(componentName: android.content.ComponentName, service: android.os.IBinder) {
        binder = service as? BleService.BleBinder
    }

    override fun onServiceDisconnected(componentName: android.content.ComponentName) {
        binder = null
    }
}
