package com.rubooks.app.data.torrent

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.rubooks.app.RuBooksApp

class HomeServerCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? RuBooksApp ?: return Result.success()
        app.container.homeServerManager.checkCompletedFolder(notifyNewReady = true)
        return Result.success()
    }
}
