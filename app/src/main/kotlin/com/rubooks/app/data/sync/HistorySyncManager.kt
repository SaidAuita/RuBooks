package com.rubooks.app.data.sync

import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.library.PlaybackProgressMigrationHelper
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.BookRatingResolver
import com.rubooks.app.data.settings.HistorySyncTransport
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.SmbWatchClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs

@Serializable
data class SyncedBookPosition(
    val bookId: String,
    val topicId: String = "",
    val normalizedKey: String = "",
    val folderPath: String = "",
    val title: String,
    val author: String = "",
    val chapterIndex: Int,
    val positionMs: Long,
    val totalChapters: Int = 0,
    val updatedAtMs: Long,
)

@Serializable
data class DeviceSyncEnvelope(
    val formatVersion: Int = 1,
    val deviceId: String,
    val deviceLabel: String,
    val exportedAtMs: Long,
    val positions: List<SyncedBookPosition> = emptyList(),
    val ratings: List<BookRatingRecord> = emptyList(),
)

data class HistorySyncStatus(
    val isSyncing: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
    val activeHostLabel: String = "",
    val lastMessage: String? = null,
    val lastError: String? = null,
    val lastMergedPositions: Int = 0,
    val lastMergedRatings: Int = 0,
    val hasUnseenRemoteUpdate: Boolean = false,
)

data class HistorySyncResult(
    val hostLabel: String,
    val pushedPositions: Int,
    val pushedRatings: Int,
    val pulledPositions: Int,
    val pulledRatings: Int,
    val peersFound: Int,
    val latestMergedPosition: SyncedBookPosition? = null,
)

/**
 * Автоматическая двусторонняя синхронизация истории прослушивания и личных оценок между
 * Android и Windows 11 через один из трёх транспортов:
 * - **SMB** (домашняя/рабочая сетевая папка, с основной и резервной шарой);
 * - **WebDAV** (Яндекс.Диск, Synology WebDAV, Nextcloud, OwnCloud и др.);
 * - **Google Drive (`appDataFolder`)** (скрытая папка приложения в Google Диске через OAuth 2.0 PKCE).
 *
 * Архитектура без конфликтов записи:
 * - каждое устройство пишет только в свой файл `state_<deviceId>.json`;
 * - при чтении мержатся все `state_*.json` по правилу Last-Write-Wins (`updatedAtMs`)
 *   отдельно для каждой книги, сопоставляя книги по `bookId`, `topicId` или `author|title`.
 */
class HistorySyncManager(
    private val settingsRepository: SettingsRepository,
    private val userDatabase: UserDatabase,
    private val smbWatchClient: SmbWatchClient,
    private val webDavBackend: WebDavHistorySyncBackend = WebDavHistorySyncBackend(),
    private val googleDriveBackend: GoogleDriveHistorySyncBackend = GoogleDriveHistorySyncBackend(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _status = MutableStateFlow(HistorySyncStatus())
    val status: StateFlow<HistorySyncStatus> = _status.asStateFlow()

    @Volatile
    private var cachedReachableConfig: Pair<SmbWatchConfig, Long>? = null
    @Volatile
    private var lastAutoPullAtMs: Long = 0L
    private var pendingPushJob: Job? = null

    var onRemoteChangesApplied: ((SyncedBookPosition?) -> Unit)? = null

    fun markRemoteSyncSeen() {
        val cur = _status.value
        if (cur.hasUnseenRemoteUpdate) {
            _status.value = cur.copy(hasUnseenRemoteUpdate = false)
        }
    }

    fun scheduleAutoPush(debounceMs: Long = 1_500L) {
        pendingPushJob?.cancel()
        pendingPushJob = scope.launch {
            delay(debounceMs)
            val snap = settingsRepository.getSnapshot()
            if (!snap.historySyncEnabled) return@launch
            syncNow(pushLocal = true, pullRemote = true, forceHostProbe = false)
        }
    }

    fun triggerAutoPullIfDue(minIntervalMs: Long = 5_000L) {
        val now = System.currentTimeMillis()
        if (now - lastAutoPullAtMs < minIntervalMs) return
        scope.launch {
            val snap = settingsRepository.getSnapshot()
            if (!snap.historySyncEnabled) return@launch
            lastAutoPullAtMs = System.currentTimeMillis()
            syncNow(pushLocal = false, pullRemote = true, forceHostProbe = false)
        }
    }

    suspend fun testSyncFolder(
        primaryUnc: String,
        secondaryUnc: String,
        username: String,
        password: String,
        anonymous: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        val candidates = listOf(primaryUnc, secondaryUnc)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (candidates.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Укажите хотя бы один SMB-путь для синхронизации"))
        }
        val errors = mutableListOf<String>()
        for (unc in candidates) {
            val parsed = SmbWatchConfig.parsePath(unc)
            if (parsed == null) {
                errors += "$unc: неверный формат UNC"
                continue
            }
            val cfg = SmbWatchConfig(
                host = parsed.first,
                share = parsed.second,
                subPath = appendSubPath(parsed.third, SYNC_SUBFOLDER),
                username = username.trim(),
                password = password,
                anonymous = anonymous,
            )
            val res = smbWatchClient.testConnection(cfg)
            if (res.isSuccess) {
                cachedReachableConfig = cfg to System.currentTimeMillis()
                return@withContext Result.success("Доступно: ${cfg.formattedUncPath()}")
            } else {
                errors += "${cfg.host}: ${res.exceptionOrNull()?.message ?: "недоступен"}"
            }
        }
        Result.failure(IllegalStateException(errors.joinToString(" • ")))
    }

    suspend fun testWebDav(
        url: String,
        username: String,
        password: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        webDavBackend.testConnection(url, username, password)
    }

    suspend fun signInGoogleDrive(
        clientId: String,
        clientSecret: String,
        openBrowser: (String) -> Unit,
    ): Result<GoogleAuthSession> = withContext(Dispatchers.IO) {
        settingsRepository.saveHistorySyncGoogleConfig(
            enabled = true,
            clientId = clientId,
            clientSecret = clientSecret,
        )
        val res = googleDriveBackend.signInInteractive(
            clientId = clientId,
            clientSecret = clientSecret,
            openBrowser = openBrowser,
        )
        res.onSuccess { session ->
            settingsRepository.saveHistorySyncGoogleSession(
                email = session.email.ifBlank { "Google Account" },
                refreshToken = session.refreshToken,
            )
        }
        res
    }

    suspend fun signOutGoogleDrive() = withContext(Dispatchers.IO) {
        googleDriveBackend.clearTokenCache()
        settingsRepository.clearHistorySyncGoogleSession()
        _status.value = _status.value.copy(lastMessage = "Вышли из Google аккаунта", lastError = null)
    }

    suspend fun testGoogleDrive(
        clientId: String,
        clientSecret: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val refresh = settingsRepository.getHistorySyncGoogleRefreshToken()
        googleDriveBackend.testConnection(clientId, clientSecret, refresh)
    }

    suspend fun syncNow(
        pushLocal: Boolean = true,
        pullRemote: Boolean = true,
        forceHostProbe: Boolean = true,
    ): Result<HistorySyncResult> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val snap = settingsRepository.getSnapshot()
            _status.value = _status.value.copy(isSyncing = true, lastError = null)
            try {
                val deviceId = settingsRepository.getOrCreateHistorySyncDeviceId()
                val myFileName = "state_${deviceId}.json"

                val result = when (snap.historySyncTransport) {
                    HistorySyncTransport.SMB -> syncViaSmb(snap, deviceId, myFileName, pushLocal, pullRemote, forceHostProbe)
                    HistorySyncTransport.WEBDAV -> syncViaWebDav(snap, deviceId, myFileName, pushLocal, pullRemote)
                    HistorySyncTransport.GOOGLE_DRIVE -> syncViaGoogleDrive(snap, deviceId, myFileName, pushLocal, pullRemote)
                }

                result.fold(
                    onSuccess = { r ->
                        val now = System.currentTimeMillis()
                        val msg = buildString {
                            append("Синхронизировано (${r.hostLabel})")
                            if (r.pulledPositions > 0 || r.pulledRatings > 0) {
                                append(" • обновлено: ")
                                val parts = mutableListOf<String>()
                                if (r.pulledPositions > 0) parts += "позиций ${r.pulledPositions}"
                                if (r.pulledRatings > 0) parts += "оценок ${r.pulledRatings}"
                                append(parts.joinToString(", "))
                            }
                        }
                        val gotRemoteChanges = r.pulledPositions > 0 || r.pulledRatings > 0
                        _status.value = HistorySyncStatus(
                            isSyncing = false,
                            lastSyncedAtMs = now,
                            activeHostLabel = r.hostLabel,
                            lastMessage = msg,
                            lastError = null,
                            lastMergedPositions = r.pulledPositions,
                            lastMergedRatings = r.pulledRatings,
                            hasUnseenRemoteUpdate = _status.value.hasUnseenRemoteUpdate || gotRemoteChanges,
                        )
                        if (gotRemoteChanges) {
                            AppDebugLog.i(TAG, "History sync applied from ${r.hostLabel}: positions=${r.pulledPositions}, ratings=${r.pulledRatings}")
                            onRemoteChangesApplied?.invoke(r.latestMergedPosition)
                        }
                        Result.success(r)
                    },
                    onFailure = { err ->
                        val msg = err.message ?: "Ошибка синхронизации истории"
                        AppDebugLog.w(TAG, "History sync failed: $msg", err)
                        _status.value = _status.value.copy(isSyncing = false, lastError = msg)
                        Result.failure(err)
                    },
                )
            } catch (t: Throwable) {
                val err = t.message ?: "Ошибка синхронизации истории"
                AppDebugLog.w(TAG, "History sync failed: $err", t)
                _status.value = _status.value.copy(isSyncing = false, lastError = err)
                Result.failure(t)
            }
        }
    }

    private suspend fun syncViaSmb(
        snap: com.rubooks.app.data.settings.AppSettings,
        deviceId: String,
        myFileName: String,
        pushLocal: Boolean,
        pullRemote: Boolean,
        forceHostProbe: Boolean,
    ): Result<HistorySyncResult> {
        val pwd = settingsRepository.getHistorySyncPassword()
        val configs = snap.toHistorySyncSmbConfigs(pwd)
        if (configs.isEmpty()) {
            return Result.failure(IllegalStateException("Не указана SMB-папка синхронизации"))
        }
        val activeBaseCfg = resolveActiveConfig(configs, forceHostProbe)
            ?: return Result.failure(IllegalStateException("Папка синхронизации недоступна (${configs.joinToString(", ") { it.host }})"))

        val syncDirCfg = activeBaseCfg.copy(
            subPath = appendSubPath(activeBaseCfg.subPath, SYNC_SUBFOLDER),
        )
        var pulledPositions = 0
        var pulledRatings = 0
        var peersFound = 0
        var latestMerged: SyncedBookPosition? = null

        if (pullRemote) {
            val peerFiles = smbWatchClient.listFilesInDirectory(syncDirCfg).getOrDefault(emptyList()).filter {
                it.fileName.startsWith("state_", ignoreCase = true) &&
                    it.fileName.endsWith(".json", ignoreCase = true) &&
                    !it.fileName.equals(myFileName, ignoreCase = true)
            }
            peersFound = peerFiles.size
            if (peerFiles.isNotEmpty()) {
                val rawPayloads = peerFiles.mapNotNull { peer ->
                    smbWatchClient.readTextFileFromShare(syncDirCfg, peer.relativePath, maxBytes = 4 * 1024 * 1024).getOrNull()
                }
                val merged = mergePeerPayloads(rawPayloads)
                pulledPositions = merged.pulledPositions
                pulledRatings = merged.pulledRatings
                latestMerged = merged.latestMergedPosition
            }
        }

        var pushedPositions = 0
        var pushedRatings = 0
        if (pushLocal) {
            val envelope = buildLocalEnvelope(deviceId)
            val payloadBytes = json.encodeToString(envelope).toByteArray(Charsets.UTF_8)
            val writeRes = smbWatchClient.writeMagnetFile(syncDirCfg, myFileName, payloadBytes)
            if (writeRes.isFailure) {
                return Result.failure(writeRes.exceptionOrNull() ?: IllegalStateException("Не удалось записать файл синхронизации"))
            }
            pushedPositions = envelope.positions.size
            pushedRatings = envelope.ratings.size
        }

        return Result.success(
            HistorySyncResult(
                hostLabel = activeBaseCfg.host,
                pushedPositions = pushedPositions,
                pushedRatings = pushedRatings,
                pulledPositions = pulledPositions,
                pulledRatings = pulledRatings,
                peersFound = peersFound,
                latestMergedPosition = latestMerged,
            ),
        )
    }

    private suspend fun syncViaWebDav(
        snap: com.rubooks.app.data.settings.AppSettings,
        deviceId: String,
        myFileName: String,
        pushLocal: Boolean,
        pullRemote: Boolean,
    ): Result<HistorySyncResult> {
        val url = webDavBackend.normalizeBaseUrl(snap.historySyncWebDavUrl)
        if (url.isEmpty()) {
            return Result.failure(IllegalStateException("Не указан URL папки WebDAV"))
        }
        val user = snap.historySyncWebDavUsername
        val pwd = settingsRepository.getHistorySyncWebDavPassword()
        val hostLabel = webDavBackend.hostLabel(url)

        var pulledPositions = 0
        var pulledRatings = 0
        var peersFound = 0
        var latestMerged: SyncedBookPosition? = null

        if (pullRemote) {
            val allFiles = webDavBackend.listStateFiles(url, user, pwd).getOrElse { return Result.failure(it) }
            val peerNames = allFiles.filter { !it.equals(myFileName, ignoreCase = true) }
            peersFound = peerNames.size
            if (peerNames.isNotEmpty()) {
                val rawPayloads = peerNames.mapNotNull { name ->
                    webDavBackend.downloadText(url, name, user, pwd).getOrNull()
                }
                val merged = mergePeerPayloads(rawPayloads)
                pulledPositions = merged.pulledPositions
                pulledRatings = merged.pulledRatings
                latestMerged = merged.latestMergedPosition
            }
        }

        var pushedPositions = 0
        var pushedRatings = 0
        if (pushLocal) {
            val envelope = buildLocalEnvelope(deviceId)
            val payloadText = json.encodeToString(envelope)
            webDavBackend.uploadText(url, myFileName, payloadText, user, pwd).getOrElse { return Result.failure(it) }
            pushedPositions = envelope.positions.size
            pushedRatings = envelope.ratings.size
        }

        return Result.success(
            HistorySyncResult(
                hostLabel = hostLabel,
                pushedPositions = pushedPositions,
                pushedRatings = pushedRatings,
                pulledPositions = pulledPositions,
                pulledRatings = pulledRatings,
                peersFound = peersFound,
                latestMergedPosition = latestMerged,
            ),
        )
    }

    private suspend fun syncViaGoogleDrive(
        snap: com.rubooks.app.data.settings.AppSettings,
        deviceId: String,
        myFileName: String,
        pushLocal: Boolean,
        pullRemote: Boolean,
    ): Result<HistorySyncResult> {
        val clientId = snap.historySyncGoogleClientId
        val clientSecret = settingsRepository.getHistorySyncGoogleClientSecret()
        val refreshToken = settingsRepository.getHistorySyncGoogleRefreshToken()
        val accessToken = googleDriveBackend.getValidAccessToken(clientId, clientSecret, refreshToken)
            .getOrElse { return Result.failure(it) }

        val allFiles = googleDriveBackend.listStateFiles(accessToken).getOrElse { return Result.failure(it) }
        val myExistingFile = allFiles.firstOrNull { it.name.equals(myFileName, ignoreCase = true) }
        val peerFiles = allFiles.filter { !it.name.equals(myFileName, ignoreCase = true) }

        var pulledPositions = 0
        var pulledRatings = 0
        var latestMerged: SyncedBookPosition? = null
        if (pullRemote && peerFiles.isNotEmpty()) {
            val rawPayloads = peerFiles.mapNotNull { file ->
                googleDriveBackend.downloadText(accessToken, file.id).getOrNull()
            }
            val merged = mergePeerPayloads(rawPayloads)
            pulledPositions = merged.pulledPositions
            pulledRatings = merged.pulledRatings
            latestMerged = merged.latestMergedPosition
        }

        var pushedPositions = 0
        var pushedRatings = 0
        if (pushLocal) {
            val envelope = buildLocalEnvelope(deviceId)
            val payloadText = json.encodeToString(envelope)
            googleDriveBackend.uploadText(accessToken, myFileName, payloadText, myExistingFile?.id)
                .getOrElse { return Result.failure(it) }
            pushedPositions = envelope.positions.size
            pushedRatings = envelope.ratings.size
        }

        val label = snap.historySyncGoogleEmail.takeIf { it.isNotBlank() }?.let { "Google ($it)" } ?: "Google Drive"
        return Result.success(
            HistorySyncResult(
                hostLabel = label,
                pushedPositions = pushedPositions,
                pushedRatings = pushedRatings,
                pulledPositions = pulledPositions,
                pulledRatings = pulledRatings,
                peersFound = peerFiles.size,
                latestMergedPosition = latestMerged,
            ),
        )
    }

    private suspend fun buildLocalEnvelope(deviceId: String): DeviceSyncEnvelope {
        val allValues = userDatabase.getAllProgress().values.sortedByDescending { it.updatedAtMs }
        val dedupedProgress = PlaybackProgressMigrationHelper.deduplicateHistoryRecords(allValues)
            .take(MAX_SYNCED_BOOKS)
            .map { toSyncedPosition(it) }
        val freshRatings = userDatabase.getAllBookRatings()
            .sortedByDescending { it.updatedAtMs }
            .take(MAX_SYNCED_RATINGS)
        return DeviceSyncEnvelope(
            formatVersion = 1,
            deviceId = deviceId,
            deviceLabel = buildDeviceLabel(),
            exportedAtMs = System.currentTimeMillis(),
            positions = dedupedProgress,
            ratings = freshRatings,
        )
    }

    private data class MergeOutcome(
        val pulledPositions: Int,
        val pulledRatings: Int,
        val latestMergedPosition: SyncedBookPosition?,
    )

    private fun areSameSyncedBook(a: SyncedBookPosition, b: SyncedBookPosition): Boolean =
        PlaybackProgressMigrationHelper.areSameBook(
            bookIdA = a.bookId,
            topicIdA = a.topicId,
            authorA = a.author,
            titleA = a.title,
            folderPathA = a.folderPath,
            bookIdB = b.bookId,
            topicIdB = b.topicId,
            authorB = b.author,
            titleB = b.title,
            folderPathB = b.folderPath,
        ) || (a.normalizedKey.isNotBlank() && a.normalizedKey == b.normalizedKey)

    private suspend fun mergePeerPayloads(rawPayloads: List<String>): MergeOutcome {
        if (rawPayloads.isEmpty()) return MergeOutcome(0, 0, null)
        val localProgressMap = userDatabase.getAllProgress().toMutableMap()
        val localRatingsMap = userDatabase.getAllBookRatings().associateBy { it.ratingKey }.toMutableMap()
        var pulledPositions = 0
        var pulledRatings = 0
        var latestMerged: SyncedBookPosition? = null

        val allEnvelopes = rawPayloads.mapNotNull { raw ->
            runCatching { json.decodeFromString<DeviceSyncEnvelope>(raw) }.getOrNull()
        }
        if (allEnvelopes.isEmpty()) return MergeOutcome(0, 0, null)

        // Глобальная дедупликация по всем устройствам-пирам сразу:
        // для каждой книги выбираем единственного победителя с самым свежим updatedAtMs (Global Last-Write-Wins),
        // независимо от порядка обхода файлов state_*.json и различий в именах папок / скобках чтеца.
        val allRemotePositions = allEnvelopes.flatMap { it.positions }
            .filter { it.updatedAtMs > 0L && (it.chapterIndex > 0 || it.positionMs > 0L) }
        val remoteGroups = mutableListOf<MutableList<SyncedBookPosition>>()
        for (pos in allRemotePositions) {
            val grp = remoteGroups.firstOrNull { g -> g.any { areSameSyncedBook(it, pos) } }
            if (grp != null) grp += pos else remoteGroups += mutableListOf(pos)
        }
        val winningRemotePositions = remoteGroups.map { grp -> grp.maxBy { it.updatedAtMs } }

        for (remotePos in winningRemotePositions) {
            val applied = mergeRemotePosition(remotePos, localProgressMap)
            if (applied != null) {
                localProgressMap[applied.bookId] = applied
                pulledPositions++
                if (latestMerged == null || remotePos.updatedAtMs > latestMerged.updatedAtMs) {
                    latestMerged = remotePos
                }
            }
        }

        val allRemoteRatings = allEnvelopes.flatMap { it.ratings }
            .groupBy { it.ratingKey }
            .values
            .map { grp -> grp.maxBy { it.updatedAtMs } }
        for (remoteRating in allRemoteRatings) {
            if (mergeRemoteRating(remoteRating, localRatingsMap)) {
                localRatingsMap[remoteRating.ratingKey] = remoteRating
                pulledRatings++
            }
        }
        return MergeOutcome(pulledPositions, pulledRatings, latestMerged)
    }

    private suspend fun resolveActiveConfig(
        configs: List<SmbWatchConfig>,
        forceProbe: Boolean,
    ): SmbWatchConfig? {
        val cached = cachedReachableConfig
        if (!forceProbe && cached != null && System.currentTimeMillis() - cached.second < 60_000L) {
            if (configs.any { it.host.equals(cached.first.host, true) && it.share.equals(cached.first.share, true) }) {
                return cached.first
            }
        }
        for (cfg in configs) {
            if (smbWatchClient.isHostReachable(cfg.host, port = 445, timeoutMs = 1_100)) {
                cachedReachableConfig = cfg to System.currentTimeMillis()
                return cfg
            }
        }
        return null
    }

    private suspend fun mergeRemotePosition(
        remote: SyncedBookPosition,
        localMap: MutableMap<String, BookProgressRecord>,
    ): BookProgressRecord? {
        if (remote.updatedAtMs <= 0L || (remote.chapterIndex == 0 && remote.positionMs <= 0L)) return null

        // Находим ВСЕ локальные записи этой же книги (по bookId, topicId, каноническому названию без [Чтеца] и хвосту папки),
        // чтобы при наличии нескольких записей обновить все и не оставлять устаревшие дубли.
        val matchingLocals = localMap.values.filter { local ->
            PlaybackProgressMigrationHelper.areSameBook(
                bookIdA = local.bookId,
                authorA = local.author,
                titleA = local.title,
                folderPathA = local.folderPath,
                bookIdB = remote.bookId,
                topicIdB = remote.topicId,
                authorB = remote.author,
                titleB = remote.title,
                folderPathB = remote.folderPath,
            ) || (remote.normalizedKey.isNotBlank() && buildNormalizedKey(local.author, local.title) == remote.normalizedKey)
        }

        if (matchingLocals.isNotEmpty()) {
            var latestApplied: BookProgressRecord? = null
            for (matchedLocal in matchingLocals) {
                if (remote.updatedAtMs <= matchedLocal.updatedAtMs + 1_000L) continue
                val sameChapter = matchedLocal.lastChapterIndex == remote.chapterIndex
                val samePos = abs(matchedLocal.lastPositionMs - remote.positionMs) < 2_000L
                if (sameChapter && samePos) continue

                val updatedTitle = matchedLocal.title.ifBlank { remote.title }
                val updatedAuthor = matchedLocal.author.ifBlank { remote.author }
                val updatedTotal = if (matchedLocal.totalChapters > 0) matchedLocal.totalChapters else remote.totalChapters
                userDatabase.savePlaybackProgress(
                    bookId = matchedLocal.bookId,
                    title = updatedTitle,
                    author = updatedAuthor,
                    folderPath = matchedLocal.folderPath,
                    coverPath = matchedLocal.coverPath,
                    chapterIndex = remote.chapterIndex,
                    positionMs = remote.positionMs,
                    totalChapters = updatedTotal,
                    updatedAtMs = remote.updatedAtMs,
                    checkpointSource = "sync",
                )
                val updated = matchedLocal.copy(
                    title = updatedTitle,
                    author = updatedAuthor,
                    lastChapterIndex = remote.chapterIndex,
                    lastPositionMs = remote.positionMs,
                    totalChapters = updatedTotal,
                    updatedAtMs = remote.updatedAtMs,
                )
                localMap[updated.bookId] = updated
                latestApplied = updated
            }
            return latestApplied
        }

        val targetBookId = remote.topicId.takeIf { it.isNotBlank() } ?: remote.bookId
        userDatabase.savePlaybackProgress(
            bookId = targetBookId,
            title = remote.title,
            author = remote.author,
            folderPath = "",
            coverPath = null,
            chapterIndex = remote.chapterIndex,
            positionMs = remote.positionMs,
            totalChapters = remote.totalChapters,
            updatedAtMs = remote.updatedAtMs,
            checkpointSource = "sync",
        )
        val created = BookProgressRecord(
            bookId = targetBookId,
            title = remote.title,
            author = remote.author,
            folderPath = "",
            coverPath = null,
            lastChapterIndex = remote.chapterIndex,
            lastPositionMs = remote.positionMs,
            totalChapters = remote.totalChapters,
            updatedAtMs = remote.updatedAtMs,
        )
        localMap[created.bookId] = created
        return created
    }

    private suspend fun mergeRemoteRating(
        remote: BookRatingRecord,
        localMap: Map<String, BookRatingRecord>,
    ): Boolean {
        if (remote.rating !in 1..5 || remote.title.isBlank()) return false
        val local = localMap[remote.ratingKey]
        if (local != null && remote.updatedAtMs <= local.updatedAtMs) return false
        userDatabase.upsertBookRating(remote)
        return true
    }

    private fun toSyncedPosition(rec: BookProgressRecord): SyncedBookPosition = SyncedBookPosition(
        bookId = rec.bookId,
        topicId = extractTopicId(rec),
        normalizedKey = buildNormalizedKey(rec.author, rec.title),
        folderPath = rec.folderPath,
        title = rec.title,
        author = rec.author,
        chapterIndex = rec.lastChapterIndex,
        positionMs = rec.lastPositionMs,
        totalChapters = rec.totalChapters,
        updatedAtMs = rec.updatedAtMs,
    )

    private fun extractTopicId(rec: BookProgressRecord): String =
        PlaybackProgressMigrationHelper.extractCanonicalTopicId(rec.bookId)

    private fun buildNormalizedKey(author: String, title: String): String =
        PlaybackProgressMigrationHelper.buildCanonicalTitleKey(author, title)

    private fun appendSubPath(base: String, child: String): String {
        val cleanBase = base.trim().trim('\\', '/').replace('/', '\\')
        val cleanChild = child.trim().trim('\\', '/').replace('/', '\\')
        return when {
            cleanBase.isEmpty() -> cleanChild
            cleanBase.endsWith("\\$cleanChild", ignoreCase = true) || cleanBase.equals(cleanChild, ignoreCase = true) -> cleanBase
            else -> "$cleanBase\\$cleanChild"
        }
    }

    private fun buildDeviceLabel(): String {
        val os = System.getProperty("os.name").orEmpty()
        return if (os.contains("win", ignoreCase = true)) {
            val host = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("Windows")
            "Windows ($host)"
        } else {
            "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
        }
    }

    companion object {
        private const val TAG = "RuBooksSync"
        private const val SYNC_SUBFOLDER = "RuBooks"
        private const val MAX_SYNCED_BOOKS = 400
        private const val MAX_SYNCED_RATINGS = 1000
    }
}
