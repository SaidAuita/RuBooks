package android.app

import android.content.Context
import android.content.Intent
import android.content.IntentSender
import java.awt.SystemTray
import java.awt.TrayIcon

open class Application : Context() {
    override val applicationContext: Context
        get() = this

    open fun onCreate() {}
}

open class Activity : Context() {
    companion object {
        const val RESULT_OK = -1
        const val RESULT_CANCELED = 0
    }
}

open class Service : Context()

class Notification(
    val title: String = "",
    val text: String = "",
)

class NotificationChannel(
    val id: String,
    val name: CharSequence,
    val importance: Int,
)

class NotificationManager {
    fun createNotificationChannel(channel: NotificationChannel) {}

    fun notify(id: Int, notification: Notification) {
        if (notification.title.isBlank() && notification.text.isBlank()) return
        runCatching {
            if (SystemTray.isSupported()) {
                val tray = SystemTray.getSystemTray()
                val icon = tray.trayIcons.firstOrNull()
                icon?.displayMessage(notification.title, notification.text, TrayIcon.MessageType.INFO)
            }
        }
    }

    companion object {
        const val IMPORTANCE_LOW = 2
        const val IMPORTANCE_DEFAULT = 3
        const val IMPORTANCE_HIGH = 4
    }
}

class PendingIntent private constructor() {
    val intentSender: IntentSender = IntentSender()

    companion object {
        const val FLAG_UPDATE_CURRENT = 1 shl 27
        const val FLAG_IMMUTABLE = 1 shl 26

        @JvmStatic
        fun getActivity(context: Context, requestCode: Int, intent: Intent, flags: Int): PendingIntent =
            PendingIntent()
    }
}
