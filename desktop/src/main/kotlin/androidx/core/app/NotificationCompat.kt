package androidx.core.app

import android.app.Notification
import android.app.PendingIntent
import android.content.Context

object NotificationCompat {
    class BigTextStyle {
        fun bigText(cs: CharSequence?): BigTextStyle = this
    }

    class Builder(context: Context, channelId: String) {
        private var title: String = ""
        private var text: String = ""

        fun setSmallIcon(icon: Int): Builder = this
        fun setContentTitle(t: CharSequence?): Builder = apply { title = t?.toString().orEmpty() }
        fun setContentText(t: CharSequence?): Builder = apply { text = t?.toString().orEmpty() }
        fun setStyle(style: BigTextStyle?): Builder = this
        fun setAutoCancel(autoCancel: Boolean): Builder = this
        fun setContentIntent(intent: PendingIntent?): Builder = this
        fun build(): Notification = Notification(title, text)
    }
}
