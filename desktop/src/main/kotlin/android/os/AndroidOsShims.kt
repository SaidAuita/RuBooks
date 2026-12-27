package android.os

import com.rubooks.app.DesktopPaths
import java.io.File

object Build {
    val MANUFACTURER: String = "Microsoft"
    val MODEL: String = System.getProperty("os.name", "Windows 11") + " (" + System.getProperty("os.arch", "amd64") + ")"

    object VERSION {
        const val SDK_INT: Int = 34
        val RELEASE: String = System.getProperty("os.version", "11")
    }

    object VERSION_CODES {
        const val Q = 29
        const val R = 30
        const val S = 31
        const val TIRAMISU = 33
        const val UPSIDE_DOWN_CAKE = 34
    }
}

class Bundle

interface IBinder

object SystemClock {
    private val startNs = System.nanoTime()

    @JvmStatic
    fun elapsedRealtime(): Long = (System.nanoTime() - startNs) / 1_000_000L

    @JvmStatic
    fun uptimeMillis(): Long = elapsedRealtime()
}

object Process {
    @JvmStatic
    fun myPid(): Int = ProcessHandle.current().pid().toInt()
}

object Environment {
    const val DIRECTORY_DOWNLOADS = "Downloads"
    const val DIRECTORY_AUDIOBOOKS = "Audiobooks"
    const val DIRECTORY_MUSIC = "Music"

    @JvmStatic
    fun isExternalStorageManager(): Boolean = true

    @JvmStatic
    fun getExternalStorageDirectory(): File = DesktopPaths.userHomeDir

    @JvmStatic
    fun getExternalStoragePublicDirectory(type: String): File {
        return when (type) {
            DIRECTORY_DOWNLOADS -> DesktopPaths.publicDownloadsDir
            DIRECTORY_MUSIC -> File(DesktopPaths.userHomeDir, "Music")
            DIRECTORY_AUDIOBOOKS -> File(DesktopPaths.userHomeDir, "Audiobooks")
            else -> File(DesktopPaths.userHomeDir, type)
        }
    }
}

class PowerManager {
    class WakeLock(private val tag: String) {
        var isHeld: Boolean = false
            private set

        fun setReferenceCounted(value: Boolean) {}
        fun acquire() { isHeld = true }
        fun acquire(timeoutMs: Long) { isHeld = true }
        fun release() { isHeld = false }
    }

    fun newWakeLock(levelAndFlags: Int, tag: String): WakeLock = WakeLock(tag)
    fun isIgnoringBatteryOptimizations(packageName: String): Boolean = true

    companion object {
        const val PARTIAL_WAKE_LOCK = 1
    }
}

object BatteryManager {
    const val EXTRA_STATUS = "status"
    const val EXTRA_PLUGGED = "plugged"
    const val BATTERY_STATUS_CHARGING = 2
    const val BATTERY_STATUS_FULL = 5
    const val BATTERY_PLUGGED_AC = 1
}
