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
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.model.SmbCoverKey
import com.rubooks.app.data.settings.RemoteLibraryProfile
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.StorageAccessHelper
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.data.torrents.PhoneBookPathHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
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
    private val BRACKETS_REGEX = Regex("\\[[^\\]]*]")
    private val PARENS_REGEX = Regex("\\([^)]*\\)")
    private val NON_ALNUM_REGEX = Regex("[^a-zа-яё0-9]+", RegexOption.IGNORE_CASE)
    private val VOL_NUM_REGEX = Regex("\\b(\\d{1,3})\\b")

    private fun normalizeTokenChar(ch: Char): Char {
        return when (ch) {
            in 'a'..'z', in '0'..'9', in 'а'..'я' -> ch
            in 'A'..'Z' -> (ch.code + 32).toChar()
            in 'А'..'Я' -> (ch.code + 32).toChar()
            'ё', 'Ё' -> 'е'
            else -> '\u0000'
        }
    }

    private fun isFourDigits(s: String): Boolean =
        s.length == 4 && s[0] in '0'..'9' && s[1] in '0'..'9' && s[2] in '0'..'9' && s[3] in '0'..'9'

    internal fun tokenize(raw: String): Set<String> {
        val len = raw.length
        if (len < 2) return emptySet()
        var out: LinkedHashSet<String>? = null
        val sb = StringBuilder(24)
        var i = 0
        while (i < len) {
            val ch = raw[i]
            if (ch == '[') {
                val closeIdx = raw.indexOf(']', i + 1)
                if (closeIdx > i) {
                    if (sb.length >= 2) {
                        val tok = sb.toString()
                        if (!isFourDigits(tok) && tok !in STOP_WORDS) {
                            (out ?: LinkedHashSet<String>(8).also { out = it }).add(tok)
                        }
                    }
                    sb.setLength(0)
                    i = closeIdx + 1
                    continue
                }
            }
            val norm = normalizeTokenChar(ch)
            if (norm != '\u0000') {
                sb.append(norm)
            } else if (sb.isNotEmpty()) {
                if (sb.length >= 2) {
                    val tok = sb.toString()
                    if (!isFourDigits(tok) && tok !in STOP_WORDS) {
                        (out ?: LinkedHashSet<String>(8).also { out = it }).add(tok)
                    }
                }
                sb.setLength(0)
            }
            i++
        }
        if (sb.length >= 2) {
            val tok = sb.toString()
            if (!isFourDigits(tok) && tok !in STOP_WORDS) {
                (out ?: LinkedHashSet<String>(8).also { out = it }).add(tok)
            }
        }
        return out ?: emptySet()
    }

    internal fun extractVolumeNumbers(raw: String): Set<String> {
        val noBrackets = if ('[' in raw) raw.replace(BRACKETS_REGEX, " ") else raw
        return VOL_NUM_REGEX
            .findAll(noBrackets)
            .map { it.groupValues[1].trimStart('0').ifEmpty { "0" } }
            .filter { it != "0" }
            .toSet()
    }

    internal fun scoreBookAgainstFolder(
        bookTitle: String,
        bookAuthor: String,
        folderName: String,
        fullHint: String = folderName,
    ): Double {
        val titleNums = extractVolumeNumbers(bookTitle)
        val folderNums = extractVolumeNumbers(folderName)
        if (titleNums.isNotEmpty() && folderNums.isNotEmpty() && titleNums.none { it in folderNums }) {
            return 0.0
        }

        val cleanTitleSub = bookTitle
            .replace(BRACKETS_REGEX, "")
            .replace(PARENS_REGEX, "")
            .replace(NON_ALNUM_REGEX, "")
            .lowercase()
            .replace('ё', 'е')
        val cleanRemoteSub = fullHint
            .replace(BRACKETS_REGEX, "")
            .replace(PARENS_REGEX, "")
            .replace(NON_ALNUM_REGEX, "")
            .lowercase()
            .replace('ё', 'е')

        if (cleanTitleSub.length >= 6 && cleanRemoteSub.contains(cleanTitleSub)) {
            return 1.0
        }

        val titleTokens = tokenize(bookTitle)
        val authorTokens = tokenize(bookAuthor)
        val expectedTokens = (titleTokens + authorTokens).ifEmpty { return 0.0 }
        val minRequired = when {
            titleTokens.size >= 3 -> 2
            else -> titleTokens.size.coerceAtLeast(1)
        }
        val remoteTokens = tokenize(fullHint).ifEmpty { tokenize(folderName) }
        if (remoteTokens.isEmpty()) return 0.0
        val matchedTitle = titleTokens.count { it in remoteTokens }
        if (matchedTitle < minRequired) return 0.0

        val matchedAll = expectedTokens.count { it in remoteTokens }
        val catalogCoverage = matchedAll.toDouble() / expectedTokens.size.toDouble()

        val folderSignificant = tokenize(folderName).filter { it.length >= 3 }
        if (folderSignificant.size >= 2 && matchedTitle >= 2 && catalogCoverage >= 0.30) {
            val matchedFolder = folderSignificant.count { it in expectedTokens }
            val folderCoverage = matchedFolder.toDouble() / folderSignificant.size.toDouble()
            if (folderCoverage >= 0.85) {
                return maxOf(catalogCoverage, 0.50 + 0.35 * folderCoverage + 0.10 * catalogCoverage)
            }
        }
        return catalogCoverage
    }

    fun findMatch(tracked: HomeTrackedBook, remotes: List<RemoteServerBook>): RemoteServerBook? {
        if (remotes.isEmpty()) return null

        // 1. Exact topic ID inside folder or file name
        remotes.firstOrNull {
            val filePath = it.files.firstOrNull()?.relativePath.orEmpty()
            it.name.contains(tracked.topicId) || it.relativePath.contains(tracked.topicId) || filePath.contains(tracked.topicId)
        }?.let { return it }

        // 2. Compare normalized title + author tokens against remote entry names and nested paths
        var bestScore = 0.0
        var bestCandidate: RemoteServerBook? = null
        for (remote in remotes) {
            val nestedDir = remote.files.firstOrNull()?.relativePath
                ?.replace('/', '\\')
                ?.substringBeforeLast('\\', "")
                .orEmpty()
            val fullHint = listOf(remote.relativePath, remote.name, nestedDir)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val effectiveName = nestedDir.substringAfterLast('\\').ifBlank { remote.name }
            val score = maxOf(
                scoreBookAgainstFolder(tracked.title, tracked.author, remote.name, fullHint),
                scoreBookAgainstFolder(tracked.title, tracked.author, effectiveName, fullHint),
            )
            if (score >= 1.0) return remote
            if (score >= 0.5 && score > bestScore) {
                bestScore = score
                bestCandidate = remote
            }
        }
        return bestCandidate
    }

    internal fun findManagedMatch(
        remote: RemoteServerBook,
        managedTasks: List<com.rubooks.app.data.library.ManagedTorrentTaskRecord>,
    ): com.rubooks.app.data.library.ManagedTorrentTaskRecord? {
        if (managedTasks.isEmpty()) return null
        val remoteNorm = com.rubooks.app.data.library.PlaybackProgressMigrationHelper.normalizePathForMatch(remote.relativePath)
        val firstFileDirNorm = remote.files.firstOrNull()?.relativePath
            ?.replace('/', '\\')
            ?.substringBeforeLast('\\', "")
            ?.let { com.rubooks.app.data.library.PlaybackProgressMigrationHelper.normalizePathForMatch(it) }
            .orEmpty()
        val remoteName = remote.name.trim().lowercase()
        val fullHint = listOf(remoteNorm, firstFileDirNorm, remoteName).filter { it.isNotEmpty() }.joinToString(" ")
        return managedTasks.firstOrNull { task ->
            val smbRel = com.rubooks.app.data.library.PlaybackProgressMigrationHelper.normalizePathForMatch(task.smbRelativePath)
            val tplRel = com.rubooks.app.data.library.PlaybackProgressMigrationHelper.normalizePathForMatch(task.relativePath)
            (smbRel.isNotEmpty() && (
                com.rubooks.app.data.library.PlaybackProgressMigrationHelper.pathsOverlapOrMatch(remoteNorm, smbRel) ||
                    (firstFileDirNorm.isNotEmpty() && com.rubooks.app.data.library.PlaybackProgressMigrationHelper.pathsOverlapOrMatch(firstFileDirNorm, smbRel))
                )) ||
                (tplRel.isNotEmpty() && (
                    com.rubooks.app.data.library.PlaybackProgressMigrationHelper.pathsOverlapOrMatch(remoteNorm, tplRel) ||
                        (firstFileDirNorm.isNotEmpty() && com.rubooks.app.data.library.PlaybackProgressMigrationHelper.pathsOverlapOrMatch(firstFileDirNorm, tplRel))
                    )) ||
                (task.topicId.isNotBlank() && (remote.name.contains(task.topicId) || remoteNorm.contains(task.topicId) || firstFileDirNorm.contains(task.topicId))) ||
                scoreBookAgainstFolder(task.title, task.author, remoteName, fullHint) >= 0.7
        }
    }
}

data class RemoteLibraryState(
    val profile: RemoteLibraryProfile,
    val books: List<RemoteServerBook> = emptyList(),
    val isScanning: Boolean = false,
    val scanFoldersCount: Int = 0,
    val scanBooksCount: Int = 0,
    val lastCheckedAtMs: Long = 0L,
    val isFromCache: Boolean = false,
    val errorMessage: String? = null,
)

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

    private val _libraryStates = MutableStateFlow<Map<String, RemoteLibraryState>>(emptyMap())
    val libraryStates: StateFlow<Map<String, RemoteLibraryState>> = _libraryStates.asStateFlow()

    private var watcherJob: Job? = null
    private val checkMutex = Mutex()
    private val autoSwitchMutex = Mutex()
    private val libraryScanMutexes = mutableMapOf<String, Mutex>()
    private val activeCopyCoroutines = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private var onLibraryUpdated: (() -> Unit)? = null
    @Volatile
    private var lastAutoSwitchCheckAtMs: Long = 0L
    @Volatile
    private var lastScheduledWorkerState: Boolean? = null

    fun setOnLibraryUpdatedListener(listener: () -> Unit) {
        onLibraryUpdated = listener
    }

    fun start() {
        scope.launch {
            reloadTrackedFromDb()
            loadCachedRemoteBooks()
        }
        scope.launch {
            settingsRepository.settingsFlow.collectLatest { snap ->
                syncEnabledLibraries(snap.enabledLibraries)
            }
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
            val cover = catalogRepository.resolveBestCoverModel(entry.topicId, entry.coverModel as? String)
                ?: entry.coverModel
            entry.copy(coverModel = cover)
        }
    }

    suspend fun reloadCoversForAllSources() {
        reloadTrackedFromDb()
        loadCachedRemoteBooks()
        settingsRepository.getSnapshot().enabledLibraries.forEach { profile ->
            loadCachedLibraryBooks(profile)
        }
    }

    suspend fun loadCachedRemoteBooks() {
        runCatching {
            val cfg = settingsRepository.resolveEffectiveCompletedSmbConfig() ?: return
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
    ): List<RemoteServerBook> = enrichSmbBooks(
        raw = raw,
        sourceId = null,
        matchedMap = matchedMap,
        allowCatalogFallbackSearch = true,
    )

    private suspend fun enrichSmbBooks(
        raw: List<RemoteServerBook>,
        sourceId: String?,
        matchedMap: Map<String, HomeTrackedBook>,
        allowCatalogFallbackSearch: Boolean,
    ): List<RemoteServerBook> {
        val managedTasks = runCatching { userDatabase.getManagedTasks() }.getOrDefault(emptyList())
        return raw.map { remote ->
            val linkedHome = matchedMap[remote.relativePath]
            val linkedManaged = findManagedMatchForRemote(remote, managedTasks)
            val resolvedTopicId = linkedHome?.topicId
                ?: linkedManaged?.topicId
                ?: remote.matchedTopicId
            val deepHint = listOfNotNull(
                remote.relativePath.takeIf { it.isNotBlank() },
                remote.files.firstOrNull()?.relativePath
                    ?.replace('/', '\\')
                    ?.substringBeforeLast('\\', "")
                    ?.takeIf { it.isNotBlank() },
            ).distinct().joinToString(" ")
            val explicitBook = resolvedTopicId?.let { catalogRepository.getBookById(it) }
                ?: if (allowCatalogFallbackSearch && remote.coverRelativePath.isNullOrBlank()) {
                    catalogRepository.findBestMatchByFolderName(remote.name, deepHint)
                        ?: remote.folderLabel.split(" / ")
                            .lastOrNull()
                            ?.takeIf { it.isNotBlank() }
                            ?.let { parentSeg -> catalogRepository.findBestMatchByFolderName(parentSeg, deepHint) }
                } else {
                    null
                }
            val finalTopicId = explicitBook?.topicId ?: resolvedTopicId
            val cover = finalTopicId?.let { catalogRepository.resolveLocalCoverModel(it) }
                ?: remote.coverRelativePath?.takeIf { it.isNotBlank() }?.let { SmbCoverKey(it, sourceId = sourceId) }
                ?: explicitBook?.coverModel
                ?: finalTopicId?.let { catalogRepository.resolveBestCoverModel(it, linkedManaged?.coverUrl) }
                ?: linkedHome?.coverModel

            remote.copy(
                sourceId = sourceId ?: remote.sourceId,
                matchedTopicId = finalTopicId,
                matchedTitle = linkedHome?.title ?: linkedManaged?.title ?: explicitBook?.title ?: remote.matchedTitle,
                matchedAuthor = linkedHome?.author ?: linkedManaged?.author ?: explicitBook?.author ?: remote.matchedAuthor,
                matchedPerformer = explicitBook?.performer ?: remote.matchedPerformer,
                coverModel = cover,
                trackedStatus = linkedHome?.status ?: remote.trackedStatus,
            )
        }
    }

    internal fun findManagedMatchForRemote(
        remote: RemoteServerBook,
        managedTasks: List<com.rubooks.app.data.library.ManagedTorrentTaskRecord>,
    ): com.rubooks.app.data.library.ManagedTorrentTaskRecord? =
        BookFolderMatcher.findManagedMatch(remote, managedTasks)

    suspend fun checkCompletedFolder(
        notifyNewReady: Boolean = false,
        waitIfRunning: Boolean = false,
        forceFullScan: Boolean = false,
    ): Result<Int> {
        val smbCfg = settingsRepository.resolveEffectiveCompletedSmbConfig()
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

    fun cancelCopyJob(jobKey: String? = null, topicId: String? = null): Boolean {
        var cancelled = false
        val targetJobs = _copyJobs.value.filter { job ->
            !job.isFinished && (
                (!jobKey.isNullOrBlank() && job.key == jobKey) ||
                    (!topicId.isNullOrBlank() && job.topicId == topicId)
                )
        }
        val keysToCancel = buildSet {
            if (!jobKey.isNullOrBlank()) add(jobKey)
            targetJobs.forEach { add(it.key) }
        }
        for (k in keysToCancel) {
            val running = activeCopyCoroutines.remove(k)
            if (running != null) {
                running.cancel()
                cancelled = true
            }
            removeCopyJob(k)
        }
        return cancelled
    }

    fun copyRemoteBookToPhone(
        remoteBook: RemoteServerBook,
        onComplete: (Result<File>) -> Unit = {},
    ) {
        val jobKey = RemoteServerBooksHelper.copyJobKey(remoteBook)
        activeCopyCoroutines.remove(jobKey)?.cancel()
        lateinit var copyJob: Job
        copyJob = scope.launch {
            val topicId = remoteBook.matchedTopicId
            try {
                val settings = settingsRepository.getSnapshot()
                val smbCfg = settingsRepository.resolveSmbConfigBySourceId(remoteBook.sourceId)
                if (smbCfg == null) {
                    onComplete(Result.failure(IllegalStateException("SMB-сервер или библиотека не настроены")))
                    return@launch
                }

                val configuredDir = settings.downloadFolderPath.trim().takeIf { it.isNotEmpty() }?.let { File(it) }
                val rootDir = when {
                    configuredDir != null && StorageAccessHelper.isDirectoryActuallyWritable(configuredDir) -> configuredDir
                    configuredDir != null && StorageAccessHelper.canWriteViaMediaStore(configuredDir) -> configuredDir
                    configuredDir != null -> configuredDir
                    else -> settingsRepository.defaultDownloadDir()
                }
                val catalogBook = topicId?.let { runCatching { catalogRepository.getBookById(it) }.getOrNull() }
                val rawFields = topicId?.let { runCatching { catalogRepository.getRawFieldsById(it) }.getOrNull() }
                val candidateDir = PhoneBookPathHelper.resolveDirectory(
                    rootDir = rootDir,
                    phoneTemplateId = settings.phoneAudioTemplateId,
                    customTemplates = settings.pathTemplates,
                    missingPolicy = settings.missingValuePolicy,
                    catalogBook = catalogBook,
                    rawFields = rawFields,
                    fallbackTopicId = topicId,
                    fallbackTitle = remoteBook.matchedTitle ?: remoteBook.name,
                    fallbackAuthor = remoteBook.matchedAuthor,
                    fallbackPerformer = remoteBook.matchedPerformer,
                )
                val savedTorrents = runCatching { userDatabase.getSavedTorrents() }.getOrDefault(emptyList())
                val homeBooks = runCatching { userDatabase.getHomeBooks() }.getOrDefault(emptyList())
                val cleanTopicId = topicId?.trim().orEmpty()
                val destDir = PhoneBookPathHelper.disambiguateExistingDirectoryIfNeeded(
                    candidateDir = candidateDir,
                    topicId = cleanTopicId,
                    performer = catalogBook?.performer?.takeIf { it.isNotBlank() } ?: remoteBook.matchedPerformer,
                    isSameBookDirectory = { dir ->
                        cleanTopicId.isNotEmpty() && (
                            homeBooks.any { hb -> hb.topicId == cleanTopicId && hb.localPath == dir.absolutePath } ||
                                savedTorrents.any { st -> st.topicId == cleanTopicId && st.savePath == dir.absolutePath }
                            )
                    },
                    isOccupiedByAnotherRecord = { dir ->
                        homeBooks.any { hb -> hb.localPath == dir.absolutePath && (cleanTopicId.isEmpty() || hb.topicId != cleanTopicId) } ||
                            savedTorrents.any { st -> st.savePath == dir.absolutePath && (cleanTopicId.isEmpty() || st.topicId != cleanTopicId) }
                    },
                )
                AppDebugLog.i(
                    "RuBooksHomeServer",
                    "Preparing copy '${remoteBook.name}' -> ${destDir.absolutePath} " +
                        "(direct=${StorageAccessHelper.isDirectoryActuallyWritable(rootDir)}, mediaStore=${StorageAccessHelper.canWriteViaMediaStore(rootDir)})",
                )

                if (topicId != null) {
                    userDatabase.updateHomeBookState(topicId, HomeBookStatus.COPYING)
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
                    ),
                )

                val res = smbWatchClient.copyRemoteBook(
                    config = smbCfg,
                    remoteBook = remoteBook,
                    destDir = destDir,
                    context = context,
                    stopAtRoot = rootDir,
                ) { copied, total, done, count, speed, readyAudio ->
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
                    // Save cover.jpg into the downloaded book folder when direct file writes are allowed
                    runCatching {
                        if (StorageAccessHelper.isDirectoryActuallyWritable(destDir)) {
                            val hasFolderCover = com.rubooks.app.data.library.AudioFileFormats.findFolderCover(destDir) != null
                            if (!hasFolderCover) {
                                val savedFromDb = catalogRepository.saveCoverJpgToBookFolder(topicId, destDir)
                                if (savedFromDb == null && !remoteBook.coverRelativePath.isNullOrBlank()) {
                                    smbWatchClient.readSmallFileBytes(smbCfg, remoteBook.coverRelativePath)?.let { imgBytes ->
                                        CatalogRepository.writeCoverJpgBytesToFolder(imgBytes, destDir)
                                    }
                                }
                            }
                        }
                    }
                    if (topicId != null) {
                        userDatabase.updateHomeBookState(
                            topicId = topicId,
                            status = HomeBookStatus.COPIED_TO_PHONE,
                            localPath = destDir.absolutePath,
                        )
                        userDatabase.updateManagedTaskLocalPath(
                            topicId = topicId,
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
            } catch (ce: kotlinx.coroutines.CancellationException) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    removeCopyJob(jobKey)
                    if (topicId != null) {
                        userDatabase.updateHomeBookState(topicId, HomeBookStatus.READY_ON_SERVER)
                        userDatabase.updateManagedTaskLocalPath(topicId, "")
                        reloadTrackedFromDb()
                    }
                    onLibraryUpdated?.invoke()
                }
                throw ce
            } finally {
                activeCopyCoroutines.remove(jobKey, copyJob)
            }
        }
        activeCopyCoroutines[jobKey] = copyJob
    }

    private fun removeCopyJob(jobKey: String) {
        _copyJobs.value = _copyJobs.value.filterNot { it.key == jobKey }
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
            if (settingsRepository.resolveEffectiveCompletedSmbConfig() != null) {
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
        if (lastScheduledWorkerState == shouldRun) return
        lastScheduledWorkerState = shouldRun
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

    private fun libraryCacheKey(profile: RemoteLibraryProfile, cfg: SmbWatchConfig): String =
        "lib_${profile.id}|${cacheKeyFor(cfg)}"

    private suspend fun enrichLibraryBooks(
        libraryId: String,
        raw: List<RemoteServerBook>,
    ): List<RemoteServerBook> {
        val tracked = runCatching { userDatabase.getHomeBooks() }.getOrDefault(emptyList())
        val matchedMap = mutableMapOf<String, HomeTrackedBook>()
        for (item in tracked) {
            BookFolderMatcher.findMatch(item, raw)?.let { matchedMap[it.relativePath] = item }
        }
        return enrichSmbBooks(
            raw = raw,
            sourceId = libraryId,
            matchedMap = matchedMap,
            allowCatalogFallbackSearch = true,
        )
    }

    private suspend fun syncEnabledLibraries(enabled: List<RemoteLibraryProfile>) {
        val enabledIds = enabled.map { it.id }.toSet()
        _libraryStates.update { current ->
            val kept = current.filterKeys { it in enabledIds }.toMutableMap()
            for (profile in enabled) {
                val prev = kept[profile.id]
                kept[profile.id] = prev?.copy(profile = profile) ?: RemoteLibraryState(profile = profile)
            }
            kept
        }
        for (profile in enabled) {
            val cur = _libraryStates.value[profile.id]
            if (cur != null && cur.books.isEmpty() && cur.lastCheckedAtMs == 0L && !cur.isScanning) {
                loadCachedLibraryBooks(profile)
            }
        }
    }

    private suspend fun loadCachedLibraryBooks(profile: RemoteLibraryProfile) {
        val cfg = profile.toSmbConfig(settingsRepository.getLibraryPassword(profile.id)) ?: return
        val cached = userDatabase.getRemoteServerCache(libraryCacheKey(profile, cfg)) ?: return
        if (cached.books.isEmpty()) return
        val enriched = enrichLibraryBooks(profile.id, cached.books)
        _libraryStates.update { map ->
            val prev = map[profile.id] ?: RemoteLibraryState(profile = profile)
            map + (
                profile.id to prev.copy(
                    profile = profile,
                    books = enriched,
                    lastCheckedAtMs = cached.cachedAtMs,
                    isFromCache = true,
                )
            )
        }
    }

    suspend fun refreshRemoteLibrary(
        libraryId: String,
        forceFullScan: Boolean = false,
    ): Result<Int> {
        val snap = settingsRepository.getSnapshot()
        val profile = snap.libraryServers.firstOrNull { it.id == libraryId }
            ?: return Result.failure(IllegalStateException("Библиотека не найдена"))
        val cfg = profile.toSmbConfig(settingsRepository.getLibraryPassword(libraryId))
            ?: return Result.failure(IllegalStateException("Укажите корректный SMB-путь вида \\\\сервер\\папка"))

        val mutex = synchronized(libraryScanMutexes) {
            libraryScanMutexes.getOrPut(libraryId) { Mutex() }
        }
        return mutex.withLock {
            _libraryStates.update { map ->
                val prev = map[libraryId] ?: RemoteLibraryState(profile = profile)
                map + (
                    libraryId to prev.copy(
                        profile = profile,
                        isScanning = true,
                        scanFoldersCount = 0,
                        scanBooksCount = 0,
                        errorMessage = null,
                    )
                )
            }
            val key = libraryCacheKey(profile, cfg)
            val cachedMap = if (forceFullScan) {
                emptyMap()
            } else {
                userDatabase.getRemoteServerCache(key)
                    ?.books
                    ?.associateBy { it.relativePath }
                    .orEmpty()
            }

            val scanRes = smbWatchClient.scanLibraryBooks(
                config = cfg,
                sourceId = libraryId,
                cachedByRelPath = cachedMap,
                forceFullScan = forceFullScan,
            ) { folders, found ->
                _libraryStates.update { map ->
                    val prev = map[libraryId] ?: return@update map
                    map + (libraryId to prev.copy(scanFoldersCount = folders, scanBooksCount = found))
                }
            }

            if (scanRes.isFailure) {
                val msg = scanRes.exceptionOrNull()?.message ?: "Не удалось просканировать библиотеку"
                _libraryStates.update { map ->
                    val prev = map[libraryId] ?: RemoteLibraryState(profile = profile)
                    map + (libraryId to prev.copy(isScanning = false, errorMessage = msg))
                }
                return@withLock Result.failure(IllegalStateException(msg))
            }

            val enriched = enrichLibraryBooks(libraryId, scanRes.getOrThrow())
            val nowMs = System.currentTimeMillis()
            userDatabase.saveRemoteServerCache(key, enriched.map { it.copy(coverModel = null) }, nowMs)
            _libraryStates.update { map ->
                map + (
                    libraryId to RemoteLibraryState(
                        profile = profile,
                        books = enriched,
                        isScanning = false,
                        scanFoldersCount = 0,
                        scanBooksCount = enriched.size,
                        lastCheckedAtMs = nowMs,
                        isFromCache = false,
                        errorMessage = null,
                    )
                )
            }
            Result.success(enriched.size)
        }
    }

    suspend fun refreshMatchingSourcesAfterUpload(uploadedUncs: Set<String>) {
        val snap = settingsRepository.getSnapshot()
        val targetHostShares = uploadedUncs
            .mapNotNull { unc -> SmbWatchConfig.parsePath(unc) }
            .map { (host, share, _) -> host.trim().lowercase() to share.trim().trim('\\', '/').lowercase() }
            .toSet()

        coroutineScope {
            val completedCfg = settingsRepository.resolveEffectiveCompletedSmbConfig()
            if (completedCfg != null) {
                val pair = completedCfg.host.trim().lowercase() to completedCfg.share.trim().trim('\\', '/').lowercase()
                if (targetHostShares.isEmpty() || pair in targetHostShares) {
                    async {
                        checkCompletedFolder(
                            notifyNewReady = false,
                            waitIfRunning = false,
                            forceFullScan = false,
                        )
                    }
                }
            }
            snap.enabledLibraries.forEach { lib ->
                val parsed = SmbWatchConfig.parsePath(lib.uncPath)
                val pair = parsed?.let { (host, share, _) ->
                    host.trim().lowercase() to share.trim().trim('\\', '/').lowercase()
                }
                if (pair != null && (targetHostShares.isEmpty() || pair in targetHostShares)) {
                    async {
                        refreshRemoteLibrary(lib.id, forceFullScan = false)
                    }
                }
            }
        }
    }

    suspend fun autoSwitchServersIfNeeded(force: Boolean = false): String? {
        val snap = settingsRepository.getSnapshot()
        if (!snap.autoSwitchServersByNetwork && !force) return null
        if (snap.servers.isEmpty() && snap.libraryServers.isEmpty() && snap.managedServers.isEmpty()) return null

        val now = System.currentTimeMillis()
        if (!force && (now - lastAutoSwitchCheckAtMs) < 15_000L) return null

        return autoSwitchMutex.withLock {
            val latest = settingsRepository.getSnapshot()
            if (!latest.autoSwitchServersByNetwork && !force) return@withLock null
            val currentMs = System.currentTimeMillis()
            if (!force && (currentMs - lastAutoSwitchCheckAtMs) < 15_000L) return@withLock null
            lastAutoSwitchCheckAtMs = currentMs

            val smbHosts = linkedSetOf<String>()
            latest.servers.forEach { srv ->
                val h = srv.host.trim()
                if (h.isNotEmpty()) smbHosts += h
            }
            latest.libraryServers.forEach { lib ->
                val h = lib.displayHost().trim()
                if (h.isNotEmpty()) smbHosts += h
            }
            val managedTargets = latest.managedServers.map { ms ->
                val apiHost = ms.host.trim()
                val smbHost = SmbWatchConfig.parsePath(ms.smbShareUnc)?.first.orEmpty().trim()
                ms to Pair(apiHost to ms.port, smbHost)
            }
            managedTargets.forEach { (_, pair) ->
                val (_, smbHost) = pair
                if (smbHost.isNotEmpty()) smbHosts += smbHost
            }

            if (smbHosts.isEmpty() && managedTargets.isEmpty()) return@withLock null

            val reachableMap = coroutineScope {
                val smbJobs = smbHosts.map { host ->
                    async { "smb:$host" to smbWatchClient.isHostReachable(host, port = 445, timeoutMs = 750) }
                }
                val apiJobs = managedTargets.mapNotNull { (_, pair) ->
                    val (apiPair, _) = pair
                    val (apiHost, apiPort) = apiPair
                    if (apiHost.isNotEmpty()) {
                        async { "api:$apiHost:$apiPort" to smbWatchClient.isHostReachable(apiHost, port = apiPort, timeoutMs = 750) }
                    } else {
                        null
                    }
                }
                (smbJobs + apiJobs).awaitAll().toMap()
            }

            if (reachableMap.values.none { it }) {
                return@withLock null
            }

            val reachableServers = latest.servers.filter { reachableMap["smb:${it.host.trim()}"] == true }
            val currentActiveReachable = latest.activeServer?.let { reachableMap["smb:${it.host.trim()}"] == true } == true
            val targetServerId: String? = when {
                latest.servers.isEmpty() -> null
                currentActiveReachable && latest.watchTargetMode == WatchTargetMode.SMB -> latest.activeServerId
                reachableServers.isNotEmpty() -> reachableServers.first().id
                else -> null
            }
            val serverChanged = targetServerId != null && (
                targetServerId != latest.activeServerId || latest.watchTargetMode != WatchTargetMode.SMB
            )

            fun isManagedReachable(ms: com.rubooks.app.data.torrents.ManagedServerProfile): Boolean {
                val apiOk = ms.host.trim().isNotEmpty() && reachableMap["api:${ms.host.trim()}:${ms.port}"] == true
                val smbH = SmbWatchConfig.parsePath(ms.smbShareUnc)?.first.orEmpty().trim()
                val smbOk = smbH.isNotEmpty() && reachableMap["smb:$smbH"] == true
                return apiOk || smbOk
            }

            val reachableManaged = latest.managedServers.filter { isManagedReachable(it) }
            val currentManagedReachable = latest.activeManagedServer?.let { isManagedReachable(it) } == true
            val targetManagedId: String? = when {
                latest.managedServers.isEmpty() -> null
                currentManagedReachable -> latest.activeManagedServer?.id
                reachableManaged.isNotEmpty() -> reachableManaged.first().id
                else -> null
            }
            val managedChanged = targetManagedId != null && targetManagedId != latest.activeManagedServerId

            val targetLibIds = if (latest.libraryServers.isNotEmpty()) {
                latest.libraryServers
                    .filter { reachableMap["smb:${it.displayHost().trim()}"] == true }
                    .map { it.id }
                    .toSet()
            } else {
                null
            }
            val currentEnabledLibIds = latest.enabledLibraries.map { it.id }.toSet()
            val libsChanged = targetLibIds != null && targetLibIds != currentEnabledLibIds

            if (!serverChanged && !libsChanged && !managedChanged) {
                return@withLock null
            }

            settingsRepository.applyNetworkAutoSwitch(
                newActiveServerId = if (serverChanged) targetServerId else null,
                newEnabledLibraryIds = if (libsChanged) targetLibIds else null,
                newActiveManagedServerId = if (managedChanged) targetManagedId else null,
            )
            if (serverChanged || managedChanged) {
                onActiveServerChanged()
            }

            val parts = mutableListOf<String>()
            if (managedChanged) {
                val msName = latest.managedServers.firstOrNull { it.id == targetManagedId }?.name ?: "сервер"
                parts += "торрент-клиент: $msName"
            }
            if (serverChanged) {
                val srvName = latest.servers.firstOrNull { it.id == targetServerId }?.name ?: "сервер"
                parts += "сервер: $srvName"
            }
            if (libsChanged && targetLibIds != null) {
                val names = latest.libraryServers.filter { it.id in targetLibIds }.map { it.name }
                parts += if (names.isEmpty()) {
                    "полки скрыты (вне домашней сети)"
                } else {
                    "полки: ${names.joinToString(", ")}"
                }
            }
            val summary = "Автопереключение: ${parts.joinToString("; ")}"
            AppDebugLog.i("RuBooksAutoSwitch", summary)
            summary
        }
    }
}
