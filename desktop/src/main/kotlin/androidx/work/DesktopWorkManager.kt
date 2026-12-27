package androidx.work

import android.content.Context
import com.rubooks.app.RuBooksApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

enum class NetworkType {
    NOT_REQUIRED,
    CONNECTED,
    UNMETERED,
}

enum class ExistingPeriodicWorkPolicy {
    REPLACE,
    KEEP,
    UPDATE,
    CANCEL_AND_REENQUEUE,
}

class Constraints private constructor() {
    class Builder {
        fun setRequiredNetworkType(networkType: NetworkType): Builder = this
        fun build(): Constraints = Constraints()
    }
}

class PeriodicWorkRequest(
    val workerClass: Class<*>,
    val intervalMs: Long,
) {
    class Builder(
        private val workerClass: Class<*>,
        repeatInterval: Long,
        repeatIntervalTimeUnit: TimeUnit,
    ) {
        private val ms = repeatIntervalTimeUnit.toMillis(repeatInterval).coerceAtLeast(60_000L)
        fun setConstraints(constraints: Constraints): Builder = this
        fun build(): PeriodicWorkRequest = PeriodicWorkRequest(workerClass, ms)
    }
}

inline fun <reified W : Any> PeriodicWorkRequestBuilder(
    repeatInterval: Long,
    repeatIntervalTimeUnit: TimeUnit,
): PeriodicWorkRequest.Builder = PeriodicWorkRequest.Builder(W::class.java, repeatInterval, repeatIntervalTimeUnit)

class WorkManager private constructor(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    fun enqueueUniquePeriodicWork(
        uniqueWorkName: String,
        existingPeriodicWorkPolicy: ExistingPeriodicWorkPolicy,
        periodicWork: PeriodicWorkRequest,
    ) {
        if (existingPeriodicWorkPolicy == ExistingPeriodicWorkPolicy.KEEP && jobs[uniqueWorkName]?.isActive == true) {
            return
        }
        jobs.remove(uniqueWorkName)?.cancel()
        jobs[uniqueWorkName] = scope.launch {
            while (isActive) {
                delay(periodicWork.intervalMs)
                runCatching {
                    val app = context.applicationContext as? RuBooksApp
                    app?.container?.homeServerManager?.checkCompletedFolder(notifyNewReady = true)
                }
            }
        }
    }

    fun cancelUniqueWork(uniqueWorkName: String) {
        jobs.remove(uniqueWorkName)?.cancel()
    }

    companion object {
        @Volatile
        private var instance: WorkManager? = null

        @JvmStatic
        fun getInstance(context: Context): WorkManager {
            return instance ?: synchronized(this) {
                instance ?: WorkManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
