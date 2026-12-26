package com.example.transfer.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ShareBoxApp
import com.example.transfer.model.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Battery-efficient foreground service keeping Share Box transports and active transfers alive
 * when the screen is off, in Doze, or during Battery Saver.
 *
 * Background survival design:
 *  - Declares `foregroundServiceType="connectedDevice|dataSync"` (Android 14+ / API 34+).
 *  - Acquires bounded `PARTIAL_WAKE_LOCK` and `WIFI_MODE_FULL_LOW_LATENCY` WifiLock (API 29+,
 *    `WIFI_MODE_FULL_HIGH_PERF` fallback on API 21–28) ONLY while transfers or sockets are active.
 *  - Listens for `ACTION_POWER_SAVE_MODE_CHANGED` and USB attach/detach events to adapt power
 *    usage cleanly without killing in-flight transfers.
 *  - On Android 15+ (API 35+), `onTimeout()` checkpoints cleanly if `dataSync` hits its 6-hour cap.
 */
class ShareBoxService : Service() {

    companion object {
        const val CHANNEL_ID = "sharebox_transfer_channel"
        const val NOTIFICATION_ID = 4580

        const val ACTION_START = "com.example.sharebox.ACTION_START"
        const val ACTION_STOP = "com.example.sharebox.ACTION_STOP"
        const val ACTION_TOGGLE_PAUSE = "com.example.sharebox.ACTION_TOGGLE_PAUSE"

        fun start(context: Context) {
            val intent = Intent(context, ShareBoxService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, ShareBoxService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var systemReceiverRegistered = false

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val app = application as? ShareBoxApp ?: return
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED,
                UsbManager.ACTION_USB_DEVICE_DETACHED,
                UsbManager.ACTION_USB_ACCESSORY_ATTACHED,
                UsbManager.ACTION_USB_ACCESSORY_DETACHED,
                -> app.container.transportManager.usb.refreshState()
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    app.container.transportManager.refreshAll()
                    updateNotification()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerSystemReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as ShareBoxApp
        val engine = app.container.transferEngine
        val transports = app.container.transportManager

        when (intent?.action) {
            ACTION_STOP -> {
                serviceScope.launch {
                    app.container.httpFileServer.stop()
                    transports.stopAll()
                    engine.stopServers()
                    releaseLocks()
                    stopForegroundCompat()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                engine.togglePause()
                updateNotification()
                return START_STICKY
            }
            else -> {
                promoteToForeground(buildNotification("Share Box active", "Listening for nearby devices", false))
                acquireLocks()
                engine.startServers()
                observeTransferProgress()
                return START_STICKY
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ (API 35+) dataSync 6-hour runtime limit reached: checkpoint & stop cleanly.
        val app = application as? ShareBoxApp
        app?.container?.transferEngine?.togglePause()
        releaseLocks()
        stopForegroundCompat()
        stopSelf(startId)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        observerJob?.cancel()
        unregisterSystemReceiver()
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun observeTransferProgress() {
        if (observerJob != null) return
        val app = application as ShareBoxApp
        val engine = app.container.transferEngine
        val transportManager = app.container.transportManager

        observerJob = serviceScope.launch {
            combine(
                engine.activeJobs,
                engine.totalBytesPerSec,
                engine.isPaused,
                transportManager.snapshots,
            ) { jobs, speed, paused, snaps ->
                val activeCount = jobs.count {
                    it.status == TransferStatus.ACTIVE ||
                        it.status == TransferStatus.QUEUED ||
                        it.status == TransferStatus.PAUSED
                }
                val activeTransports = snaps.filter { it.enabled }.joinToString(" + ") { it.id.shortName }
                val title = when {
                    paused && activeCount > 0 -> "Transfers paused ($activeCount)"
                    activeCount > 0 -> "Transferring $activeCount item(s) · ${formatSpeed(speed)}"
                    activeTransports.isNotEmpty() -> "Ready on $activeTransports"
                    else -> "Share Box service ready"
                }
                val primary = jobs.firstOrNull {
                    it.status == TransferStatus.ACTIVE || it.status == TransferStatus.PAUSED
                }
                val progress = primary?.let { (it.progressFraction * 100).toInt() }
                val content = primary?.name ?: "Screen-off transfers protected"
                buildNotification(title, content, paused, progress)
            }.collect { notification ->
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val app = application as ShareBoxApp
        val paused = app.container.transferEngine.isPaused.value
        val title = if (paused) "Share Box paused" else "Share Box active"
        nm.notify(NOTIFICATION_ID, buildNotification(title, "Keeping local peer links awake", paused))
    }

    private fun promoteToForeground(notification: Notification) {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            type
        } else {
            0
        }
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
        }.onFailure {
            // Fallback to dataSync-only if runtime connectedDevice prerequisite isn't granted yet.
            val fallbackType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fallbackType)
        }
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun buildNotification(
        title: String,
        body: String,
        isPaused: Boolean,
        progressPercent: Int? = null,
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val pauseIntent = Intent(this, ShareBoxService::class.java).apply { action = ACTION_TOGGLE_PAUSE }
        val pausePending = PendingIntent.getService(
            this,
            1,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = Intent(this, ShareBoxService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .apply {
                if (progressPercent != null) {
                    setProgress(100, progressPercent.coerceIn(0, 100), false)
                }
            }
            .addAction(
                0,
                getString(if (isPaused) R.string.notif_action_resume else R.string.notif_action_pause),
                pausePending,
            )
            .addAction(0, getString(R.string.notif_action_stop), stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_transfer_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notif_channel_transfer_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShareBox::TransferWakeLock").apply {
                setReferenceCounted(false)
            }
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(4L * 60L * 60L * 1000L) // Bounded 4h safety cap
        }

        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "ShareBox::HighSpeedWifiLock").apply {
                setReferenceCounted(false)
            }
        }
        if (wifiLock?.isHeld == false) {
            wifiLock?.acquire()
        }
    }

    private fun releaseLocks() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }

    private fun registerSystemReceiver() {
        if (systemReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
            addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        ContextCompat.registerReceiver(this, systemReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        systemReceiverRegistered = true
    }

    private fun unregisterSystemReceiver() {
        if (!systemReceiverRegistered) return
        runCatching { unregisterReceiver(systemReceiver) }
        systemReceiverRegistered = false
    }

    private fun formatSpeed(bytesPerSec: Long): String = when {
        bytesPerSec >= 1_000_000L -> "%.1f MB/s".format(bytesPerSec / 1_000_000.0)
        bytesPerSec >= 1_000L -> "${bytesPerSec / 1_000L} KB/s"
        else -> "$bytesPerSec B/s"
    }
}
