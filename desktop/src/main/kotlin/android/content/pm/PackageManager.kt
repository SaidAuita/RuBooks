package android.content.pm

class PackageManager {
    fun canRequestPackageInstalls(): Boolean = true

    companion object {
        const val PERMISSION_GRANTED = 0
        const val PERMISSION_DENIED = -1
    }
}

object ServiceInfo {
    const val FOREGROUND_SERVICE_TYPE_DATA_SYNC = 1
    const val FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK = 2
}
