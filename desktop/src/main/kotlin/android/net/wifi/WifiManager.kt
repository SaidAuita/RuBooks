package android.net.wifi

class WifiManager {
    class WifiLock(private val tag: String) {
        var isHeld: Boolean = false
            private set

        fun setReferenceCounted(refCounted: Boolean) {}
        fun acquire() { isHeld = true }
        fun acquire(timeout: Long) { isHeld = true }
        fun release() { isHeld = false }
    }

    fun createWifiLock(lockType: Int, tag: String): WifiLock = WifiLock(tag)

    companion object {
        const val WIFI_MODE_FULL_HIGH_PERF = 3
        const val WIFI_MODE_FULL_LOW_LATENCY = 4
    }
}
