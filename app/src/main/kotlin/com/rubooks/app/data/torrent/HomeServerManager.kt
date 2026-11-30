package com.rubooks.app.data.torrent

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.rubooks.app.MainActivity
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit

private const val HOME_READY_CHANNEL_ID = "rubooks_home_ready"
private const val HOME_CHECK_WORK_NAME = "rubooks_home_server_poll"

object BookFolderMatcher {
    private val STOP_WORDS = setOf(
        "mp3", "m4b", "m4a", "flac", "ogg", "opus", "kbps", "кбит", "кб", "сек",
        "читает", "аудиокнига", "audiobook", "часть", "том", "книга", "серия",
    )

    internal fun tokenize(raw: String): Set<String> {
        val noBrackets = raw.replace(Regex("\\[[^\\]]*]"), " ")
        return Regex("[a-zа-яё0-9]{2,}", RegexOption.IGNORE_CASE)
            .findAll(noBrackets.lowercase())
            .map { it.value.replace('ё', 'е') }
            .filter { it !in STOP_WORDS && !Regex("^\\d{4}$").matches(it) }
            .toSet()
    }

    fun findMatch(tracked: HomeTrackedBook, remotes: List<RemoteServerBook>): RemoteServerBook? {
        if (remotes.isEmpty()) return null

        // 1. Exact topic ID inside folder or file name
        remotes.firstOrNull {
            it.name.contains(tracked.topicId) || it.relativePath.contains(tracked.topicId)
        }?.let { return it }

        // 2. Compare normalized title + author tokens against remote entry names
        val titleTokens = tokenize(tracked.title)
        val authorTokens = tokenize(tracked.author)
        val expectedTokens = (titleTokens + authorTokens).ifEmpty { return null }
        val minRequired = when {
            titleTokens.size >= 3 -> 2
            else -> titleTokens.size.coerceAtLeast(1)
        }

        var bestScore = 0.0
        var bestCandidate: RemoteServerBook? = null
        val cleanTitleSub = tracked.title
            .replace(Regex("\\[[^\\]]*]"), "")
            .replace(Regex("[^a-zа-яё0-9]+", RegexOption.IGNORE_CASE), "")
            .lowercase()
            .replace('ё', 'е')

        for (remote in remotes) {
            val cleanRemoteSub = remote.name
                .replace(Regex("\\[[^\\]]*]"), "")
                .replace(Regex("[^a-zа-яё0-9]+", RegexOption.IGNORE_CASE), "")
                .lowercase()
                .replace('ё', 'е')

            if (cleanTitleSub.length >= 6 && cleanRemoteSub.contains(cleanTitleSub)) {
                return remote
            }

            val remoteTokens = tokenize(remote.name)
            if (remoteTokens.isEmpty()) continue
            val matchedTitle = titleTokens.count { it in remoteTokens }
            if (matchedTitle < minRequired) continue

            val matchedAll = expectedTokens.count { it in remoteTokens }
            val ratio = matchedAll.toDouble() / expectedTokens.size.toDouble()
            if (ratio >= 0.5 && ratio > bestScore) {
                bestScore = ratio
                bestCandidate = remote
            }
        }
        return bestCandidate
    }
}

class HomeServerManager(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val catalogRepository: CatalogRepository,
    private val userDatabase: UserDatabase,
    private val smbWatchClient: SmbWatchClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _trackedBooks = MutableStateFlow<List<HomeTrackedBook>>(emptyList())
    val trackedBooks: StateFlow<List<HomeTrackedBook>> = _trackedBooks.asStateFlow()

    private val _remoteBooks = MutableStateFlow<List<RemoteServerBook>>(emptyList())
    val remoteBooks: StateFlow<List<RemoteServerBook>> = _remoteBooks.asStateFlow()

    private val _copyJobs = MutableStateFlow<List<SmbCopyProgress>>(emptyList())
    val copyJobs: StateFlow<List<SmbCopyProgress>> = _copyJobs.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _lastCheckedAtMs = MutableStateFlow(0L)
    val lastCheckedAtMs: StateFlow<Long> = _lastCheckedAtMs.asStateFlow()

    private val _isFromCache = MutableStateFlow(false)
    val isFromCache: StateFlow<Boolean> = _isFromCache.asStateFlow()

    private var watcherJob: Job? = null
    private val checkMutex = Mutex()
    private var onLibraryUpdated: (() -> Unit)? = null

    fun setOnLibraryUpdatedListener(listener: () -> Unit) {
        onLibraryUpdated = listener
    }

    fun start() {
        scope.launch {
            reloadTrackedFromDb()
            loadCachedRemoteBooks()
        }
        if (watcherJob == null) {
            watcherJob = scope.launch {
                while (isActive) {
                    val settings = settingsRepository.getSnapshot()
                    val hasPending = _trackedBooks.value.any { it.status == HomeBookStatus.SENT }
                    if (settings.homeSyncAutoCheck && settings.toCompletedSmbConfig() != null && hasPending) {
                        checkCompletedFolder(notifyNewReady = true)
                    }
                    syncBackgroundWorker(settings.homeSyncAutoCheck && settings.toCompletedSmbConfig() != null && hasPending)
                    delay(25_000L)
                }
            }
        }
    }

    suspend fun reloadTrackedFromDb() {
        val raw = userDatabase.getHomeBooks()
        _trackedBooks.value = raw.map { entry ->
            val cover = catalogRepository.resolveLocalCoverModel(entry.topicId) ?: entry.coverModel
            entry.copy(coverModel = cover)
        }
    }

    suspend fun loadCachedRemoteBooks() {
        runCatching {
            val cfg = settingsRepository.getSnapshot().toCompletedSmbConfig() ?: return
            val cached = userDatabase.getRemoteServerCache(cacheKeyFor(cfg)) ?: return
            if (cached.books.isEmpty()) return
            val tracked = userDatabase.getHomeBooks()
            val matchedMap = mutableMapOf<String, HomeTrackedBook>()
            for (item in tracked) {
                BookFolderMatcher.findMatch(item, cached.books)?.let { matchedMap[it.relativePath] = item }
            }
            _remoteBooks.value = enrichRemoteBooks(cached.books, matchedMap)
            _lastCheckedAtMs.value = cached.cachedAtMs
            _isFromCache.value = true
        }
    }

    suspend fun clearServerCache() {
        userDatabase.clearRemoteServerCache()
    }

    private fun cacheKeyFor(cfg: SmbWatchConfig): String =
        "${cfg.host.trim().lowercase()}|${cfg.share.trim().trim('\\', '/').lowercase()}|${cfg.subPath.trim().trim('\\', '/').lowercase()}"

    private suspend fun enrichRemoteBooks(
        raw: List<RemoteServerBook>,
        matchedMap: Map<String, HomeTrackedBook>,
    ): List<RemoteServerBook> = raw.map { remote ->
        val linked = matchedMap[remote.relativePath]
        val catBook = linked?.topicId?.let { catalogRepository.getBookById(it) }
        val cover = catBook?.coverModel
            ?: linked?.topicId?.let { catalogRepository.resolveLocalCoverModel(it) }
            ?: linked?.coverModel
        remote.copy(
            matchedTopicId = linked?.topicId ?: remote.matchedTopicId,
            matchedTitle = linked?.title ?: remote.matchedTitle,
            matchedAuthor = linked?.author ?: remote.matchedAuthor,
            matchedPerformer = catBook?.performer ?: remote.matchedPerformer,
            coverModel = cover,
            trackedStatus = linked?.status ?: remote.trackedStatus,
        )
    }

    suspend fun checkCompletedFolder(
        notifyNewReady: Boolean = false,
        waitIfRunning: Boolean = false,
        forceFullScan: Boolean = false,
    ): Result<Int> {
        val settings = settingsRepository.getSnapshot()
        val smbCfg = settings.toCompletedSmbConfig()
            ?: return Result.failure(IllegalStateException("Папка готовых книг SMB не настроена"))

        if (!waitIfRunning && checkMutex.isLocked) {
            return Result.success(_remoteBooks.value.size)
        }
        return checkMutex.withLock {
            _isChecking.value = true
            _lastError.value = null
            try {
                val key = cacheKeyFor(smbCfg)
                val sentIds = userDatabase.getHomeBooks()
                    .filter { it.status == HomeBookStatus.SENT }
                    .mapTo(hashSetOf()) { it.topicId }
                val cachedMap = if (forceFullScan) {
                    emptyMap()
                } else {
                    userDatabase.getRemoteServerCache(key)
                        ?.books
                        ?.filter { it.matchedTopicId == null || it.matchedTopicId !in sentIds }
                        ?.associateBy { it.relativePath }
                        .orEmpty()
                }

                val scanRes = smbWatchClient.scanCompletedBooks(smbCfg, cachedMap, forceFullScan)
                if (scanRes.isFailure) {
                    val msg = scanRes.exceptionOrNull()?.message ?: "Не удалось прочитать папку готовых книг"
                    _lastError.value = msg
                    return@withLock Result.failure(IllegalStateException(msg))
                }

                val scanned = scanRes.getOrThrow()
                val tracked = userDatabase.getHomeBooks()
                val matchedMap = mutableMapOf<String, HomeTrackedBook>()
                val newlyReadyTitles = mutableListOf<String>()

                for (item in tracked) {
                    val match = BookFolderMatcher.findMatch(item, scanned)
                    if (match != null) {
                        matchedMap[match.relativePath] = item
                        val localExists = !item.localPath.isNullOrBlank() && File(item.localPath).exists()
                        val targetStatus = if (localExists || item.status == HomeBookStatus.COPIED_TO_PHONE) {
                            HomeBookStatus.COPIED_TO_PHONE
                        } else {
                            HomeBookStatus.READY_ON_SERVER
                        }
                        if (item.status == HomeBookStatus.SENT && targetStatus == HomeBookStatus.READY_ON_SERVER) {
                            newlyReadyTitles += item.title
                        }
                        userDatabase.updateHomeBookState(
                            topicId = item.topicId,
                            status = targetStatus,
                            remotePath = match.relativePath,
                            remoteSizeBytes = match.totalSizeBytes,
                            remoteFilesCount = match.files.size,
                        )
                    }
                }

                reloadTrackedFromDb()
                val enriched = enrichRemoteBooks(scanned, matchedMap)
                val nowMs = System.currentTimeMillis()
                _remoteBooks.value = enriched
                _lastCheckedAtMs.value = nowMs
                _isFromCache.value = false
                userDatabase.saveRemoteServerCache(key, enriched.map { it.copy(coverModel = null) }, nowMs)

                if (notifyNewReady && newlyReadyTitles.isNotEmpty()) {
                    postReadyNotification(newlyReadyTitles)
                }

                Result.success(scanned.size)
            } finally {
                _isChecking.value = false
            }
        }
    }

    fun copyRemoteBookToPhone(
        remoteBook: RemoteServerBook,
        onComplete: (Result<File>) -> Unit = {},
    ) {
        scope.launch {
            val settings = settingsRepository.getSnapshot()
            val smbCfg = settings.toCompletedSmbConfig()
            if (smbCfg == null) {
                onComplete(Result.failure(IllegalStateException("Папка готовых книг SMB не настроена")))
                return@launch
            }

            val topicId = remoteBook.matchedTopicId
            val rootDir = File(settings.downloadFolderPath).let {
                if (runCatching { it.mkdirs(); it.canWrite() }.getOrDefault(false)) {
                    it
                } else {
                    settingsRepository.defaultDownloadDir()
                }
            }
            val baseName = (remoteBook.matchedTitle ?: remoteBook.name)
                .replace(Regex("[<>:\"/\\\\|?*]"), "_")
                .replace(Regex("\\s+"), "_")
                .take(70)
                .trim('_')
                .ifEmpty { "book" }
            val folderName = if (topicId != null) "${topicId}_$baseName" else baseName
            val destDir = File(rootDir, folderName).apply { mkdirs() }

            if (topicId != null) {
                userDatabase.updateHomeBookState(topicId, HomeBookStatus.COPYING)
                reloadTrackedFromDb()
            }

            val jobKey = remoteBook.relativePath
            updateCopyJob(
                SmbCopyProgress(
                    key = jobKey,
                    topicId = topicId,
                    title = remoteBook.matchedTitle ?: remoteBook.name,
                    coverModel = remoteBook.coverModel,
                    destPath = destDir.absolutePath,
                    copiedBytes = 0L,
                    totalBytes = remoteBook.totalSizeBytes,
                    filesDone = 0,
                    totalFiles = remoteBook.files.size,
                ),
            )

            val res = smbWatchClient.copyRemoteBook(smbCfg, remoteBook, destDir) { copied, total, done, count, speed, readyAudio ->
                updateCopyJob(
                    SmbCopyProgress(
                        key = jobKey,
                        topicId = topicId,
                        title = remoteBook.matchedTitle ?: remoteBook.name,
                        coverModel = remoteBook.coverModel,
                        destPath = destDir.absolutePath,
                        copiedBytes = copied,
                        totalBytes = total,
                        filesDone = done,
                        totalFiles = count,
                        speedBytesPerSec = speed,
                        readyAudioCount = readyAudio,
                    ),
                )
            }

            if (res.isSuccess) {
                if (topicId != null) {
                    userDatabase.updateHomeBookState(
                        topicId = topicId,
                        status = HomeBookStatus.COPIED_TO_PHONE,
                        localPath = destDir.absolutePath,
                    )
                    reloadTrackedFromDb()
                }
                updateCopyJob(
                    SmbCopyProgress(
                        key = jobKey,
                        topicId = topicId,
                        title = remoteBook.matchedTitle ?: remoteBook.name,
                        coverModel = remoteBook.coverModel,
                        destPath = destDir.absolutePath,
                        copiedBytes = remoteBook.totalSizeBytes,
                        totalBytes = remoteBook.totalSizeBytes,
                        filesDone = remoteBook.files.size,
                        totalFiles = remoteBook.files.size,
                        readyAudioCount = remoteBook.files.size,
                        isFinished = true,
                    ),
                )
                onLibraryUpdated?.invoke()
            } else {
                if (topicId != null) {
                    userDatabase.updateHomeBookState(topicId, HomeBookStatus.READY_ON_SERVER)
                    reloadTrackedFromDb()
                }
                updateCopyJob(
                    SmbCopyProgress(
                        key = jobKey,
                        topicId = topicId,
                        title = remoteBook.matchedTitle ?: remoteBook.name,
                        coverModel = remoteBook.coverModel,
                        destPath = destDir.absolutePath,
                        copiedBytes = 0L,
                        totalBytes = remoteBook.totalSizeBytes,
                        filesDone = 0,
                        totalFiles = remoteBook.files.size,
                        errorMessage = res.exceptionOrNull()?.message ?: "Ошибка копирования",
                    ),
                )
            }
            onComplete(res)
        }
    }

    suspend fun removeTrackedBook(topicId: String) {
        userDatabase.deleteHomeBook(topicId)
        reloadTrackedFromDb()
    }

    fun onActiveServerChanged() {
        _remoteBooks.value = emptyList()
        _lastError.value = null
        _lastCheckedAtMs.value = 0L
        _isFromCache.value = false
        scope.launch {
            loadCachedRemoteBooks()
            val settings = settingsRepository.getSnapshot()
            if (settings.toCompletedSmbConfig() != null) {
                checkCompletedFolder(notifyNewReady = false)
            } else {
                syncBackgroundWorker(false)
            }
        }
    }

    private fun updateCopyJob(job: SmbCopyProgress) {
        val current = _copyJobs.value.toMutableList()
        val idx = current.indexOfFirst { it.key == job.key }
        if (idx >= 0) current[idx] = job else current.add(0, job)
        _copyJobs.value = current
    }

    private fun syncBackgroundWorker(shouldRun: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!shouldRun) {
            wm.cancelUniqueWork(HOME_CHECK_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
        val request = PeriodicWorkRequestBuilder<HomeServerCheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(
            HOME_CHECK_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    private fun postReadyNotification(titles: List<String>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            HOME_READY_CHANNEL_ID,
            "Готовые книги на сервере",
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        nm.createNotificationChannel(channel)

        val text = if (titles.size == 1) {
            "Скачана на домашнем сервере: ${titles.first()}"
        } else {
            "Готово на сервере: ${titles.size} книг (${titles.first()})"
        }
        val pi = PendingIntent.getActivity(
            context,
            204,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, HOME_READY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("RuBooks • Домашний сервер")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(2040, notif)
    }
}
