package com.rubooks.app.torrent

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
import android.util.Log
import androidx.core.app.NotificationCompat
import com.rubooks.app.MainActivity
import com.rubooks.app.RuBooksApp
import com.rubooks.app.data.model.TorrentStateLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal object TorrentServicePolicy {
    fun isActiveForForeground(state: TorrentStateLabel): Boolean = when (state) {
        TorrentStateLabel.DOWNLOADING,
        TorrentStateLabel.METADATA,
        TorrentStateLabel.CHECKING,
        TorrentStateLabel.SEEDING,
        -> true
        TorrentStateLabel.PAUSED,
        TorrentStateLabel.COMPLETED,
        TorrentStateLabel.ERROR,
        -> false
    }

    fun isDownloadingState(state: TorrentStateLabel): Boolean = when (state) {
        TorrentStateLabel.DOWNLOADING,
        TorrentStateLabel.METADATA,
        TorrentStateLabel.CHECKING,
        -> true
        TorrentStateLabel.SEEDING,
        TorrentStateLabel.PAUSED,
        TorrentStateLabel.COMPLETED,
        TorrentStateLabel.ERROR,
        -> false
    }
}

class TorrentDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val channelId = "rubooks_torrents"
    private val notifId = 101

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastNotifiedTitle: String? = null
    private var lastNotifiedText: String? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notification = buildNotification("Торрент-движок активен", "Подготовка закачек...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(notifId, notification)
        }
        acquireLocks()

        val engine = (application as RuBooksApp).container.torrentEngine
        engine.ensureStarted()

        scope.launch {
            engine.downloads.collectLatest { items ->
                val active = items.filter { TorrentServicePolicy.isActiveForForeground(it.state) }
                if (active.isEmpty()) {
                    // Grace period prevents immediate self-stop during startup/restore or state transitions.
                    delay(EMPTY_STOP_GRACE_MS)
                    releaseLocks()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    acquireLocks()
                    val downloading = active.filter { TorrentServicePolicy.isDownloadingState(it.state) }
                    val mgr = getSystemService(NotificationManager::class.java)
                    val (title, text) = if (downloading.isNotEmpty()) {
                        val first = downloading.first()
                        val pct = (first.progress * 100).toInt()
                        val speedKb = first.downloadSpeedBytesPerSec / 1024
                        val statusHint = when (first.state) {
                            TorrentStateLabel.METADATA -> "получение метаданных..."
                            TorrentStateLabel.CHECKING -> "проверка файлов ($pct%)"
                            else -> "$pct% ($speedKb КБ/с)"
                        }
                        "Загрузка аудиокниг (${downloading.size})" to "${first.title.take(40)} — $statusHint"
                    } else {
                        val first = active.first()
                        val upKb = first.uploadSpeedBytesPerSec / 1024
                        "Раздача аудиокниг (${active.size})" to "${first.title.take(40)} — отдача $upKb КБ/с"
                    }
                    if (title != lastNotifiedTitle || text != lastNotifiedText) {
                        lastNotifiedTitle = title
                        lastNotifiedText = text
                        mgr.notify(notifId, buildNotification(title, text))
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        (application as RuBooksApp).container.torrentEngine.ensureStarted()
        acquireLocks()
        return START_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Foreground service dataSync timeout reached (startId=$startId, fgsType=$fgsType); stopping gracefully")
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        releaseLocks()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    @Synchronized
    private fun acquireLocks() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm != null) {
                val wl = wakeLock ?: pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "RuBooks:TorrentDownload",
                ).apply {
                    setReferenceCounted(false)
                    wakeLock = this
                }
                if (!wl.isHeld) {
                    wl.acquire(WAKE_LOCK_TIMEOUT_MS)
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to acquire WakeLock", err)
        }

        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                val wfl = wifiLock ?: wm.createWifiLock(lockMode, "RuBooks:TorrentWifi").apply {
                    setReferenceCounted(false)
                    wifiLock = this
                }
                if (!wfl.isHeld) {
                    wfl.acquire()
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to acquire WifiLock", err)
        }
    }

    @Synchronized
    private fun releaseLocks() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
        wakeLock = null
        runCatching {
            wifiLock?.let { if (it.isHeld) it.release() }
        }
        wifiLock = null
    }

    private fun createChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(channelId) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(channelId, "Загрузки аудиокниг", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val TAG = "RuBooksTorrentSvc"
        private const val EMPTY_STOP_GRACE_MS = 4_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 12L * 60L * 60L * 1000L
    }
}
