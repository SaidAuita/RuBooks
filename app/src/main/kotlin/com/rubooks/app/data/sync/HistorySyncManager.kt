package com.rubooks.app.data.sync

import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.BookRatingResolver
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
)

data class HistorySyncResult(
    val hostLabel: String,
    val pushedPositions: Int,
    val pushedRatings: Int,
    val pulledPositions: Int,
    val pulledRatings: Int,
    val peersFound: Int,
)

/**
 * Автоматическая двусторонняя синхронизация истории прослушивания и личных оценок между
 * Android и Windows 11 через общую SMB-папку (например, `\\192.168.0.22\Exchange\_Sync` на работе
 * и `\\192.168.1.4\Exchange\_Sync` дома).
 *
 * Архитектура без конфликтов записи:
 * - каждое устройство пишет только в свой файл `RuBooks/state_<deviceId>.json`;
 * - при чтении мержатся все `state_*.json` в папке по правилу Last-Write-Wins (`updatedAtMs`)
 *   отдельно для каждой книги, сопоставляя книги сквозным образом по `bookId`, `topicId` или `author|title`.
 */
class HistorySyncManager(
    private val settingsRepository: SettingsRepository,
    private val userDatabase: UserDatabase,
    private val smbWatchClient: SmbWatchClient,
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

    var onRemoteChangesApplied: (() -> Unit)? = null

    fun scheduleAutoPush(debounceMs: Long = 1_500L) {
        pendingPushJob?.cancel()
        pendingPushJob = scope.launch {
            delay(debounceMs)
            val snap = settingsRepository.getSnapshot()
            if (!snap.historySyncEnabled) return@launch
            syncNow(pushLocal = true, pullRemote = true, forceHostProbe = false)
        }
    }

    fun triggerAutoPullIfDue(minIntervalMs: Long = 15_000L) {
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

    suspend fun syncNow(
        pushLocal: Boolean = true,
        pullRemote: Boolean = true,
        forceHostProbe: Boolean = true,
    ): Result<HistorySyncResult> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val snap = settingsRepository.getSnapshot()
            val pwd = settingsRepository.getHistorySyncPassword()
            val configs = snap.toHistorySyncSmbConfigs(pwd)
            if (configs.isEmpty()) {
                val err = "Не указана SMB-папка синхронизации"
                _status.value = _status.value.copy(isSyncing = false, lastError = err)
                return@withLock Result.failure(IllegalStateException(err))
            }

            _status.value = _status.value.copy(isSyncing = true, lastError = null)
            try {
                val activeBaseCfg = resolveActiveConfig(configs, forceHostProbe)
                    ?: run {
                        val hosts = configs.joinToString(", ") { it.host }
                        val err = "Папка синхронизации недоступна ($hosts)"
                        _status.value = _status.value.copy(isSyncing = false, lastError = err)
                        return@withLock Result.failure(IllegalStateException(err))
                    }
                val syncDirCfg = activeBaseCfg.copy(
                    subPath = appendSubPath(activeBaseCfg.subPath, SYNC_SUBFOLDER),
                )
                val deviceId = settingsRepository.getOrCreateHistorySyncDeviceId()
                val myFileName = "state_${deviceId}.json"

                var pulledPositions = 0
                var pulledRatings = 0
                var peersFound = 0

                // 1. PULL: читаем состояния всех других устройств и мержим более свежие позиции/оценки
                if (pullRemote) {
                    val filesRes = smbWatchClient.listFilesInDirectory(syncDirCfg)
                    val peerFiles = filesRes.getOrDefault(emptyList()).filter {
                        it.fileName.startsWith("state_", ignoreCase = true) &&
                            it.fileName.endsWith(".json", ignoreCase = true) &&
                            !it.fileName.equals(myFileName, ignoreCase = true)
                    }
                    peersFound = peerFiles.size
                    if (peerFiles.isNotEmpty()) {
                        val localProgressMap = userDatabase.getAllProgress()
                        val localRatingsMap = userDatabase.getAllBookRatings().associateBy { it.ratingKey }

                        for (peer in peerFiles) {
                            val raw = smbWatchClient.readTextFileFromShare(syncDirCfg, peer.relativePath, maxBytes = 4 * 1024 * 1024)
                                .getOrNull() ?: continue
                            val envelope = runCatching { json.decodeFromString<DeviceSyncEnvelope>(raw) }.getOrNull()
                                ?: continue

                            for (remotePos in envelope.positions) {
                                if (mergeRemotePosition(remotePos, localProgressMap)) {
                                    pulledPositions++
                                }
                            }
                            for (remoteRating in envelope.ratings) {
                                if (mergeRemoteRating(remoteRating, localRatingsMap)) {
                                    pulledRatings++
                                }
                            }
                        }
                    }
                }

                // 2. PUSH: записываем актуальное состояние этого устройства в свой файл state_<deviceId>.json
                var pushedPositions = 0
                var pushedRatings = 0
                if (pushLocal) {
                    val freshProgress = userDatabase.getAllProgress().values
                        .sortedByDescending { it.updatedAtMs }
                        .take(MAX_SYNCED_BOOKS)
                        .map { toSyncedPosition(it) }
                    val freshRatings = userDatabase.getAllBookRatings()
                        .sortedByDescending { it.updatedAtMs }
                        .take(MAX_SYNCED_RATINGS)

                    val envelope = DeviceSyncEnvelope(
                        formatVersion = 1,
                        deviceId = deviceId,
                        deviceLabel = buildDeviceLabel(),
                        exportedAtMs = System.currentTimeMillis(),
                        positions = freshProgress,
                        ratings = freshRatings,
                    )
                    val payloadBytes = json.encodeToString(envelope).toByteArray(Charsets.UTF_8)
                    val writeRes = smbWatchClient.writeMagnetFile(syncDirCfg, myFileName, payloadBytes)
                    if (writeRes.isFailure) {
                        val msg = writeRes.exceptionOrNull()?.message ?: "Не удалось записать файл синхронизации"
                        _status.value = _status.value.copy(isSyncing = false, lastError = msg)
                        return@withLock Result.failure(IllegalStateException(msg))
                    }
                    pushedPositions = freshProgress.size
                    pushedRatings = freshRatings.size
                }

                val now = System.currentTimeMillis()
                val msg = buildString {
                    append("Синхронизировано (${activeBaseCfg.host})")
                    if (pulledPositions > 0 || pulledRatings > 0) {
                        append(" • обновлено: ")
                        val parts = mutableListOf<String>()
                        if (pulledPositions > 0) parts += "позиций $pulledPositions"
                        if (pulledRatings > 0) parts += "оценок $pulledRatings"
                        append(parts.joinToString(", "))
                    }
                }
                _status.value = HistorySyncStatus(
                    isSyncing = false,
                    lastSyncedAtMs = now,
                    activeHostLabel = activeBaseCfg.formattedUncPath(),
                    lastMessage = msg,
                    lastError = null,
                    lastMergedPositions = pulledPositions,
                    lastMergedRatings = pulledRatings,
                )
                if (pulledPositions > 0 || pulledRatings > 0) {
                    AppDebugLog.i(TAG, "History sync applied from ${activeBaseCfg.host}: positions=$pulledPositions, ratings=$pulledRatings")
                    onRemoteChangesApplied?.invoke()
                }
                Result.success(
                    HistorySyncResult(
                        hostLabel = activeBaseCfg.host,
                        pushedPositions = pushedPositions,
                        pushedRatings = pushedRatings,
                        pulledPositions = pulledPositions,
                        pulledRatings = pulledRatings,
                        peersFound = peersFound,
                    ),
                )
            } catch (t: Throwable) {
                val err = t.message ?: "Ошибка синхронизации истории"
                AppDebugLog.w(TAG, "History sync failed: $err", t)
                _status.value = _status.value.copy(isSyncing = false, lastError = err)
                Result.failure(t)
            }
        }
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
        localMap: Map<String, BookProgressRecord>,
    ): Boolean {
        if (remote.updatedAtMs <= 0L || (remote.chapterIndex == 0 && remote.positionMs <= 0L)) return false

        // 1. Ищем локальное совпадение по bookId, topicId или нормализованным (author|title)
        val matchedLocal: BookProgressRecord? =
            localMap[remote.bookId]
                ?: remote.topicId.takeIf { it.isNotBlank() }?.let { tid ->
                    localMap[tid] ?: localMap.values.firstOrNull { extractTopicId(it) == tid }
                }
                ?: remote.normalizedKey.takeIf { it.isNotBlank() }?.let { normKey ->
                    localMap.values.firstOrNull { buildNormalizedKey(it.author, it.title) == normKey }
                }

        if (matchedLocal != null) {
            if (remote.updatedAtMs <= matchedLocal.updatedAtMs + 1_000L) return false
            val sameChapter = matchedLocal.lastChapterIndex == remote.chapterIndex
            val samePos = abs(matchedLocal.lastPositionMs - remote.positionMs) < 2_000L
            if (sameChapter && samePos) return false

            userDatabase.savePlaybackProgress(
                bookId = matchedLocal.bookId,
                title = matchedLocal.title.ifBlank { remote.title },
                author = matchedLocal.author.ifBlank { remote.author },
                folderPath = matchedLocal.folderPath,
                coverPath = matchedLocal.coverPath,
                chapterIndex = remote.chapterIndex,
                positionMs = remote.positionMs,
                totalChapters = if (matchedLocal.totalChapters > 0) matchedLocal.totalChapters else remote.totalChapters,
                updatedAtMs = remote.updatedAtMs,
                checkpointSource = "sync",
            )
            return true
        }

        // 2. Если книги ещё нет в локальной истории — сохраняем под каноническим topicId (если есть) или remote.bookId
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
        return true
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
        title = rec.title,
        author = rec.author,
        chapterIndex = rec.lastChapterIndex,
        positionMs = rec.lastPositionMs,
        totalChapters = rec.totalChapters,
        updatedAtMs = rec.updatedAtMs,
    )

    private fun extractTopicId(rec: BookProgressRecord): String {
        val id = rec.bookId.trim()
        if (id.isNotEmpty() && id.all(Char::isDigit)) return id
        return BookRatingResolver.canonicalTopicId(id).orEmpty()
    }

    private fun buildNormalizedKey(author: String, title: String): String {
        val a = BookRatingResolver.normalizeToken(author)
        val t = BookRatingResolver.normalizeToken(title)
        return if (t.isBlank()) "" else "$a|$t"
    }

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
