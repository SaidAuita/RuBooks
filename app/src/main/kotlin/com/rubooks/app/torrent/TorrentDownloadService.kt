package com.rubooks.app.torrent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.rubooks.app.MainActivity
import com.rubooks.app.RuBooksApp
import com.rubooks.app.data.model.TorrentStateLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class TorrentDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val channelId = "rubooks_torrents"
    private val notifId = 101

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val notification = buildNotification("Торрент-движок активен", "Подготовка закачек...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(notifId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(notifId, notification)
        }

        val engine = (application as RuBooksApp).container.torrentEngine
        scope.launch {
            engine.downloads.collectLatest { items ->
                val active = items.filter {
                    it.state == TorrentStateLabel.DOWNLOADING || it.state == TorrentStateLabel.METADATA
                }
                if (active.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    val first = active.first()
                    val pct = (first.progress * 100).toInt()
                    val speedKb = first.downloadSpeedBytesPerSec / 1024
                    val text = "${first.title.take(40)} — $pct% ($speedKb КБ/с)"
                    val mgr = getSystemService(NotificationManager::class.java)
                    mgr.notify(notifId, buildNotification("Загрузка аудиокниг (${active.size})", text))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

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
}
