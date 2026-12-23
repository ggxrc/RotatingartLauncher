package com.app.ralaunch.feature.steam.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.app.ralaunch.R
import com.app.ralaunch.core.logging.AppLog
import com.app.ralaunch.feature.main.ui.MainActivityCompose
import com.app.ralaunch.feature.steam.data.SteamGameDownloader
import com.app.ralaunch.feature.steam.model.SteamDownloadEffort
import com.app.ralaunch.feature.steam.model.SteamDownloadState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.java.KoinJavaComponent

/**
 * Foreground service (`dataSync`) holding a partial WakeLock and low-latency
 * WifiLock so Steam downloads sustain maximum throughput in background and with
 * the screen off.
 */
class SteamDownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastNotifyMs: Long = 0L

    private val downloader: SteamGameDownloader?
        get() = runCatching { KoinJavaComponent.getKoin().get<SteamGameDownloader>() }.getOrNull()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                AppLog.i(TAG, "Cancel action received from notification")
                downloader?.cancel()
                shutdown()
                return START_NOT_STICKY
            }
            else -> {
                val gameName = intent?.getStringExtra(EXTRA_GAME_NAME).orEmpty().ifBlank { "Steam" }
                val initialNotif = buildNotification(
                    title = getString(R.string.steam_notif_title, gameName),
                    text = getString(R.string.steam_downloading, 0),
                    percent = 0,
                    indeterminate = true
                )
                startForegroundCompat(initialNotif)
                acquireLocks()
                observeDownload()
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        collectJob?.cancel()
        serviceScope.cancel()
        releaseLocks()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RaLaunch:SteamDownload").apply {
                    setReferenceCounted(false)
                    acquire(WAKE_LOCK_TIMEOUT_MS)
                }
            }.onFailure { AppLog.w(TAG, "Failed to acquire WakeLock: ${it.message}") }
        }
        if (wifiLock == null) {
            runCatching {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "RaLaunch:SteamDownloadWifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.onFailure { AppLog.w(TAG, "Failed to acquire WifiLock: ${it.message}") }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun observeDownload() {
        if (collectJob?.isActive == true) return
        val dl = downloader ?: run {
            shutdown()
            return
        }
        collectJob = serviceScope.launch {
            dl.state.collect { state ->
                when (state) {
                    is SteamDownloadState.Running -> {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastNotifyMs >= NOTIFY_INTERVAL_MS) {
                            lastNotifyMs = now
                            updateNotification(state)
                        }
                    }
                    else -> shutdown()
                }
            }
        }
    }

    private fun updateNotification(state: SteamDownloadState.Running) {
        val pct = (state.percent * 100f).toInt().coerceIn(0, 100)
        val m = state.metrics
        val effortLabel = getString(
            when (m.effort) {
                SteamDownloadEffort.SLOW -> R.string.steam_effort_slow
                SteamDownloadEffort.NORMAL -> R.string.steam_effort_normal
                SteamDownloadEffort.FAST -> R.string.steam_effort_fast
                SteamDownloadEffort.MAX -> R.string.steam_effort_max
            }
        )
        val speedMb = m.bytesPerSecond / (1024.0 * 1024.0)
        val speedStr = if (speedMb >= 1.0) "%.1f MB/s".format(speedMb) else "%.0f KB/s".format(m.bytesPerSecond / 1024.0)
        val filesStr = "%.0f/s".format(m.filesPerSecond)
        val etaStr = m.etaSeconds?.let { s ->
            if (s >= 3600) "%dh%02dm".format(s / 3600, (s % 3600) / 60)
            else if (s >= 60) "%dm%02ds".format(s / 60, s % 60)
            else "${s}s"
        } ?: "--"
        val game = state.gameName.ifBlank { "Steam" }
        val text = "$pct% · $effortLabel · $speedStr · $filesStr · ETA $etaStr"
        val notification = buildNotification(
            title = getString(R.string.steam_notif_title, game),
            text = text,
            percent = pct,
            indeterminate = m.totalBytes <= 0L
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun buildNotification(
        title: String,
        text: String,
        percent: Int,
        indeterminate: Boolean
    ): Notification {
        val openIntent = Intent(this, MainActivityCompose::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = Intent(this, SteamDownloadForegroundService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, indeterminate)
            .addAction(0, getString(R.string.steam_download_cancel), cancelPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.steam_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.steam_notif_channel_desc)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun shutdown() {
        collectJob?.cancel()
        collectJob = null
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val TAG = "SteamDownloadService"
        private const val CHANNEL_ID = "steam_downloads"
        private const val NOTIFICATION_ID = 4201
        private const val ACTION_START = "com.app.ralaunch.action.STEAM_DL_START"
        private const val ACTION_CANCEL = "com.app.ralaunch.action.STEAM_DL_CANCEL"
        private const val EXTRA_GAME_NAME = "game_name"
        private const val NOTIFY_INTERVAL_MS = 750L
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60_000L

        fun start(context: Context, gameName: String) {
            val intent = Intent(context, SteamDownloadForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_GAME_NAME, gameName)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                AppLog.w(TAG, "Unable to start foreground service: ${it.message}")
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SteamDownloadForegroundService::class.java)
            runCatching { context.stopService(intent) }
        }
    }
}
