package com.rubooks.app.data.torrents

import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.RemoteServerAudioFile
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.SmbCoverKey
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.torrent.TorrentEngine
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
import java.util.UUID

class DuplicateInLegacyException(message: String) : IllegalStateException(message)

data class ServerDiagnosticsReport(
    val apiOk: Boolean,
    val apiMessage: String,
    val smbOk: Boolean?,
    val smbMessage: String,
    val templateOk: Boolean,
    val templatePreviewPath: String,
    val templateMessage: String,
)

/**
 * Центральный координатор новой системы «Торрент-сервер + папки».
 * Изолирован от [WatchFolderExporter] / `home_books`, никогда не удаляет файлы и не останавливает раздачи.
 */
class TorrentStorageManager(
    private val settingsRepository: SettingsRepository,
    private val catalogRepository: CatalogRepository,
    private val userDatabase: UserDatabase,
    private val smbWatchClient: SmbWatchClient,
    private val torrentEngine: TorrentEngine,
    private val adapterProvider: (TorrentClientType) -> TorrentClientAdapter?,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val syncMutex = Mutex()
    private var syncJob: Job? = null

    private val _tasks = MutableStateFlow<List<ManagedTorrentTaskRecord>>(emptyList())
    val tasks: StateFlow<List<ManagedTorrentTaskRecord>> = _tasks.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _lastSyncAtMs = MutableStateFlow(0L)
    val lastSyncAtMs: StateFlow<Long> = _lastSyncAtMs.asStateFlow()

    fun start() {
        scope.launch {
            reloadTasksFromDb()
        }
        if (syncJob == null) {
            syncJob = scope.launch {
                while (isActive) {
                    val hasPendingRemote = _tasks.value.any {
                        it.isDispatched && (it.status == ManagedTaskStatus.QUEUED || it.status == ManagedTaskStatus.DOWNLOADING)
                    }
                    if (hasPendingRemote) {
                        syncTasks()
                    }
                    delay(20_000L)
                }
            }
        }
    }

    suspend fun reloadTasksFromDb() {
        val raw = userDatabase.getManagedTasks()
        _tasks.value = raw.map { rec ->
            rec.copy(coverModel = catalogRepository.resolveBestCoverModel(rec.topicId, rec.coverUrl))
        }
    }

    /**
     * Отправляет книгу в выбранный торрент-сервер с расчётом конечного пути по шаблону.
     * Если сервер сейчас недоступен, задание сохраняется локально в статусе ERROR/QUEUED для повторной отправки.
     */
    suspend fun dispatchBook(
        book: CatalogBook,
        serverId: String? = null,
        templateIdOverride: String? = null,
        allowIfAlreadyInLegacy: Boolean = false,
    ): Result<ManagedTorrentTaskRecord> {
        val settings = settingsRepository.getSnapshot()
        if (settings.integrationMode != DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
            return Result.failure(IllegalStateException("Режим «Торрент-сервер + папки» отключён в Настройках"))
        }

        val magnet = book.magnetUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: return Result.failure(IllegalStateException("У этой книги отсутствует magnet-ссылка"))

        if (!allowIfAlreadyInLegacy) {
            val legacyExists = userDatabase.getHomeBooks().any { it.topicId == book.topicId }
            if (legacyExists) {
                return Result.failure(
                    DuplicateInLegacyException("Эта книга уже отправлена через старую систему Watch Folder. Отправить повторно на сервер нового модуля?"),
                )
            }
        }

        val profile = (serverId?.let { id -> settings.managedServers.firstOrNull { it.id == id } }
            ?: settings.activeManagedServer)
            ?: return Result.failure(IllegalStateException("Не настроен ни один сервер в разделе «Торрент-сервер + папки»"))

        if (!profile.isValid) {
            return Result.failure(IllegalStateException("Профиль сервера «${profile.name}» заполнен не полностью"))
        }
        val adapter = adapterProvider(profile.clientType)
            ?: return Result.failure(IllegalStateException("Адаптер для ${profile.clientType.titleRu} не поддерживается"))

        val hashHint = TorrentEngine.extractInfoHashHex(magnet).orEmpty().lowercase()
        val existingTasks = userDatabase.getManagedTasks()
        val existingSame = existingTasks.firstOrNull { rec ->
            rec.serverId == profile.id && (
                rec.topicId == book.topicId ||
                    (hashHint.isNotEmpty() && rec.infoHash.equals(hashHint, ignoreCase = true))
                )
        }
        if (existingSame != null) {
            if (existingSame.isDispatched && existingSame.status != ManagedTaskStatus.ERROR) {
                return Result.success(existingSame)
            }
            return retryTask(existingSame.taskUid)
        }

        val rawFields = runCatching { catalogRepository.getRawFieldsById(book.topicId) }.getOrNull()
        val metadata = MetadataResolver.resolve(
            book = book,
            rawFields = rawFields,
            stripAuthorPrefixFromTitle = settings.missingValuePolicy.stripAuthorPrefixFromTitle,
        )

        val selectedTemplateId = templateIdOverride
            ?: if (metadata.bookType == BookMediaType.EBOOK) {
                profile.ebookTemplateId ?: settings.defaultEbookTemplateId
            } else {
                profile.audioTemplateId ?: settings.defaultAudioTemplateId
            }
        val template = PathTemplateEngine.findTemplate(
            templateId = selectedTemplateId,
            customTemplates = settings.pathTemplates,
            bookType = metadata.bookType,
        )

        val existingPathsOnServer = existingTasks
            .filter { it.serverId == profile.id }
            .mapTo(hashSetOf()) { it.relativePath }

        val winRoot = if (profile.clientType == TorrentClientType.QBITTORRENT) profile.libraryRootPath else "D:\\Media"
        val synoRoot = if (profile.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) profile.libraryRootPath else "books"
        val rendered = PathTemplateEngine.render(
            pattern = template.pattern,
            metadata = metadata,
            missingPolicy = settings.missingValuePolicy,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
            existingRelativePaths = existingPathsOnServer,
        )
        if (!rendered.isValid) {
            return Result.failure(IllegalStateException(rendered.validationError ?: "Не удалось сформировать путь для книги"))
        }

        val targetSavePath = if (profile.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) {
            rendered.synologyDestination
        } else {
            rendered.windowsFullPath
        }

        val now = System.currentTimeMillis()
        val initialRecord = ManagedTorrentTaskRecord(
            taskUid = UUID.randomUUID().toString(),
            topicId = book.topicId,
            serverId = profile.id,
            clientType = profile.clientType,
            infoHash = hashHint,
            title = metadata.title,
            author = metadata.author,
            genre = metadata.genre,
            bookType = metadata.bookType,
            coverUrl = book.coverUrl,
            magnetUrl = magnet,
            templateId = template.id,
            relativePath = rendered.relativePath,
            targetSavePath = targetSavePath,
            smbRelativePath = computeSmbBookRelativePath(profile, targetSavePath, contentPath = "", renderedRelative = rendered.relativePath),
            status = ManagedTaskStatus.QUEUED,
            isDispatched = false,
            createdAtMs = now,
            updatedAtMs = now,
        )
        userDatabase.upsertManagedTask(initialRecord)
        reloadTasksFromDb()

        return sendRecordToClient(initialRecord, profile, adapter)
    }

    suspend fun retryTask(taskUid: String): Result<ManagedTorrentTaskRecord> {
        val record = userDatabase.getManagedTasks().firstOrNull { it.taskUid == taskUid }
            ?: return Result.failure(IllegalStateException("Задача не найдена"))
        val settings = settingsRepository.getSnapshot()
        val profile = settings.managedServers.firstOrNull { it.id == record.serverId }
            ?: return Result.failure(IllegalStateException("Профиль сервера больше не существует"))
        val adapter = adapterProvider(profile.clientType)
            ?: return Result.failure(IllegalStateException("Адаптер ${profile.clientType.titleRu} не поддерживается"))

        return sendRecordToClient(record, profile, adapter)
    }

    private suspend fun sendRecordToClient(
        record: ManagedTorrentTaskRecord,
        profile: ManagedServerProfile,
        adapter: TorrentClientAdapter,
    ): Result<ManagedTorrentTaskRecord> {
        val apiPassword = settingsRepository.getManagedServerApiPassword(profile.id)
        val torrentBytes: ByteArray? = if (profile.sendAsTorrentFile) {
            val fetchRes = torrentEngine.fetchTorrentFileBytes(record.magnetUrl, timeoutSec = 25)
            if (fetchRes.isFailure) {
                val errMsg = fetchRes.exceptionOrNull()?.message ?: "Не удалось получить .torrent из magnet"
                val failed = record.copy(
                    status = ManagedTaskStatus.ERROR,
                    isDispatched = false,
                    errorMessage = errMsg,
                    updatedAtMs = System.currentTimeMillis(),
                )
                userDatabase.upsertManagedTask(failed)
                reloadTasksFromDb()
                return Result.failure(IllegalStateException(errMsg))
            }
            fetchRes.getOrNull()
        } else {
            null
        }

        val addRes = adapter.addTorrent(
            AddTorrentRequest(
                profile = profile,
                apiPassword = apiPassword,
                magnetUrl = record.magnetUrl,
                torrentBytes = torrentBytes,
                torrentFileName = "${record.topicId}.torrent",
                infoHashHint = record.infoHash.ifBlank { null },
                targetSavePath = record.targetSavePath,
                category = profile.category,
                paused = false,
            ),
        )

        return addRes.fold(
            onSuccess = { receipt ->
                val updated = record.copy(
                    remoteTaskId = receipt.remoteTaskId.ifBlank { record.remoteTaskId },
                    infoHash = receipt.infoHash.ifBlank { record.infoHash }.lowercase(),
                    targetSavePath = receipt.actualSavePath.ifBlank { record.targetSavePath },
                    status = ManagedTaskStatus.QUEUED,
                    isDispatched = true,
                    errorMessage = null,
                    updatedAtMs = System.currentTimeMillis(),
                )
                userDatabase.upsertManagedTask(updated)
                reloadTasksFromDb()
                Result.success(updated)
            },
            onFailure = { err ->
                val msg = err.message ?: "Сервер недоступен"
                AppDebugLog.w(TAG, "Dispatch failed for ${record.topicId} -> ${profile.name}: $msg")
                val failed = record.copy(
                    status = ManagedTaskStatus.ERROR,
                    isDispatched = false,
                    errorMessage = msg,
                    updatedAtMs = System.currentTimeMillis(),
                )
                userDatabase.upsertManagedTask(failed)
                reloadTasksFromDb()
                Result.failure(IllegalStateException(msg, err))
            },
        )
    }

    suspend fun syncTasks(serverIdFilter: String? = null): Result<Int> = syncMutex.withLock {
        _isSyncing.value = true
        try {
            val settings = settingsRepository.getSnapshot()
            val allLocal = userDatabase.getManagedTasks()
            val targets = allLocal.filter {
                it.isDispatched && (serverIdFilter == null || it.serverId == serverIdFilter)
            }
            if (targets.isEmpty()) {
                _lastSyncAtMs.value = System.currentTimeMillis()
                return@withLock Result.success(0)
            }

            var updatedCount = 0
            val byServer = targets.groupBy { it.serverId }
            for ((srvId, serverTasks) in byServer) {
                val profile = settings.managedServers.firstOrNull { it.id == srvId } ?: continue
                val adapter = adapterProvider(profile.clientType) ?: continue
                val apiPwd = settingsRepository.getManagedServerApiPassword(srvId)
                val lookupKeys = serverTasks.flatMap { listOf(it.remoteTaskId, it.infoHash) }
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()

                val remoteList = adapter.listTasks(profile, apiPwd, lookupKeys).getOrElse { err ->
                    AppDebugLog.w(TAG, "Sync skipped for offline server ${profile.name}: ${err.message}")
                    continue
                }

                for (local in serverTasks) {
                    val remote = remoteList.firstOrNull { r ->
                        (local.infoHash.isNotEmpty() && r.infoHash.equals(local.infoHash, ignoreCase = true)) ||
                            (local.remoteTaskId.isNotEmpty() && r.remoteTaskId.equals(local.remoteTaskId, ignoreCase = true))
                    } ?: continue

                    var files = local.files
                    if ((remote.status == ManagedTaskStatus.COMPLETED || remote.status == ManagedTaskStatus.SEEDING) && files.isEmpty()) {
                        val lookupKey = remote.infoHash.ifBlank { remote.remoteTaskId }
                        files = adapter.getTaskFiles(profile, apiPwd, lookupKey).getOrDefault(local.files)
                    }

                    val smbRel = computeSmbBookRelativePath(
                        profile = profile,
                        targetSavePath = remote.savePath.ifBlank { local.targetSavePath },
                        contentPath = remote.contentPath,
                        renderedRelative = local.relativePath,
                    )

                    val now = System.currentTimeMillis()
                    val merged = local.copy(
                        remoteTaskId = remote.remoteTaskId.ifBlank { local.remoteTaskId },
                        infoHash = remote.infoHash.ifBlank { local.infoHash }.lowercase(),
                        targetSavePath = remote.savePath.ifBlank { local.targetSavePath },
                        contentPath = remote.contentPath.ifBlank { local.contentPath },
                        smbRelativePath = smbRel.ifBlank { local.smbRelativePath },
                        files = files,
                        totalBytes = if (remote.totalBytes > 0L) remote.totalBytes else local.totalBytes,
                        downloadedBytes = remote.downloadedBytes,
                        progress = remote.progress,
                        downloadSpeedBps = remote.downloadSpeedBps,
                        uploadSpeedBps = remote.uploadSpeedBps,
                        numSeeds = remote.numSeeds,
                        numPeers = remote.numPeers,
                        status = remote.status,
                        errorMessage = remote.errorMessage,
                        completedAtMs = if (remote.completedAtMs > 0L) remote.completedAtMs else local.completedAtMs,
                        updatedAtMs = now,
                    )
                    userDatabase.upsertManagedTask(merged)
                    updatedCount++
                }
            }

            reloadTasksFromDb()
            _lastSyncAtMs.value = System.currentTimeMillis()
            Result.success(updatedCount)
        } finally {
            _isSyncing.value = false
        }
    }

    suspend fun pauseRemoteTask(taskUid: String): Result<Unit> =
        controlRemoteTask(taskUid, pause = true)

    suspend fun resumeRemoteTask(taskUid: String): Result<Unit> =
        controlRemoteTask(taskUid, pause = false)

    private suspend fun controlRemoteTask(taskUid: String, pause: Boolean): Result<Unit> {
        val local = userDatabase.getManagedTasks().firstOrNull { it.taskUid == taskUid }
            ?: return Result.failure(IllegalStateException("Задача не найдена"))
        val settings = settingsRepository.getSnapshot()
        val profile = settings.managedServers.firstOrNull { it.id == local.serverId }
            ?: return Result.failure(IllegalStateException("Профиль сервера не найден"))
        val adapter = adapterProvider(profile.clientType)
            ?: return Result.failure(IllegalStateException("Адаптер недоступен"))
        val key = local.remoteTaskId.ifBlank { local.infoHash }
        val apiPwd = settingsRepository.getManagedServerApiPassword(profile.id)
        val res = if (pause) adapter.pauseTask(profile, apiPwd, key) else adapter.resumeTask(profile, apiPwd, key)
        if (res.isSuccess) syncTasks(profile.id)
        return res
    }

    /**
     * Удаляет только запись мониторинга из UI RuBooks. Торрент и файлы на сервере НЕ затрагиваются!
     */
    suspend fun removeTaskRecord(taskUid: String) {
        userDatabase.deleteManagedTask(taskUid)
        reloadTasksFromDb()
    }

    /**
     * Преобразует задачу в [RemoteServerBook] для переиспользования существующего SMB-скачивания и стриминга.
     */
    suspend fun buildRemoteBookForTask(taskUid: String): Result<RemoteServerBook> {
        val task = userDatabase.getManagedTasks().firstOrNull { it.taskUid == taskUid }
            ?: return Result.failure(IllegalStateException("Задача не найдена"))
        val settings = settingsRepository.getSnapshot()
        val profile = settings.managedServers.firstOrNull { it.id == task.serverId }
            ?: return Result.failure(IllegalStateException("Сервер для этой книги удалён из настроек"))
        val smbCfg = settingsRepository.resolveManagedServerSmbConfig(profile)
            ?: return Result.failure(IllegalStateException("В профиле «${profile.name}» не настроен SMB путь (\\\\сервер\\шара)"))

        val bookSubPath = task.smbRelativePath.ifBlank {
            computeSmbBookRelativePath(profile, task.targetSavePath, task.contentPath, task.relativePath)
        }.trim('\\', '/')

        val baseSub = smbCfg.subPath.trim('\\', '/').replace('/', '\\')
        val fullBookRelPath = listOf(baseSub, bookSubPath)
            .filter { it.isNotEmpty() }
            .joinToString("\\")

        // Prefer already known file list from client API filtered to audio tracks
        val knownAudioFiles = task.files
            .filter { AudioFileFormats.isAudioFile(it.name) }
            .sortedWith { a, b -> AudioFileFormats.naturalCompare(a.relativePath, b.relativePath) }
            .map { file ->
                val relInsideShare = listOf(fullBookRelPath, file.relativePath.replace('/', '\\').trim('\\'))
                    .filter { it.isNotEmpty() }
                    .joinToString("\\")
                RemoteServerAudioFile(
                    relativePath = relInsideShare,
                    name = file.name,
                    sizeBytes = file.sizeBytes,
                )
            }

        if (knownAudioFiles.isNotEmpty()) {
            val coverRel = runCatching { smbWatchClient.findCoverInRemoteFolder(smbCfg, fullBookRelPath) }.getOrNull()
            val bestCover = catalogRepository.resolveLocalCoverModel(task.topicId)
                ?: coverRel?.let { SmbCoverKey(it, profile.id) }
                ?: catalogRepository.resolveBestCoverModel(task.topicId, task.coverUrl)
            return Result.success(
                RemoteServerBook(
                    name = task.title,
                    relativePath = fullBookRelPath,
                    isDirectory = true,
                    totalSizeBytes = knownAudioFiles.sumOf { it.sizeBytes },
                    files = knownAudioFiles,
                    modifiedAtMs = task.completedAtMs.takeIf { it > 0L } ?: task.updatedAtMs,
                    matchedTopicId = task.topicId,
                    matchedTitle = task.title,
                    matchedAuthor = task.author,
                    coverRelativePath = coverRel,
                    folderLabel = task.relativePath,
                    sourceId = profile.id,
                    coverModel = bestCover,
                ),
            )
        }

        // Fallback: probe the exact target directory over SMB without scanning the whole NAS tree
        val probeCfg = smbCfg.copy(subPath = fullBookRelPath)
        val scanned = smbWatchClient.scanLibraryBooks(
            config = probeCfg,
            sourceId = profile.id,
            forceFullScan = true,
        ).getOrElse { err ->
            return Result.failure(IllegalStateException("Не удалось прочитать папку по SMB ($fullBookRelPath): ${err.message}", err))
        }
        val found = scanned.firstOrNull()
            ?: return Result.failure(IllegalStateException("Аудиофайлы ещё не появились в SMB папке «$fullBookRelPath»"))
        val fallbackCover = catalogRepository.resolveLocalCoverModel(task.topicId)
            ?: found.coverModel
            ?: catalogRepository.resolveBestCoverModel(task.topicId, task.coverUrl)
        return Result.success(
            found.copy(
                matchedTopicId = task.topicId,
                matchedTitle = task.title,
                matchedAuthor = task.author,
                sourceId = profile.id,
                coverModel = fallbackCover,
            ),
        )
    }

    suspend fun runDiagnostics(
        profile: ManagedServerProfile,
        apiPassword: String,
        smbPassword: String,
        previewBook: CatalogBook,
    ): ServerDiagnosticsReport {
        val adapter = adapterProvider(profile.clientType)
        val apiRes = adapter?.testConnection(profile, apiPassword)
            ?: Result.failure(IllegalStateException("Адаптер ${profile.clientType.titleRu} ещё не поддерживается"))
        val apiOk = apiRes.isSuccess
        val apiMsg = apiRes.fold(
            onSuccess = { it.message },
            onFailure = { it.message ?: "Ошибка API" },
        )

        var smbOk: Boolean? = null
        val smbMsg: String
        val smbParsed = SmbWatchConfig.parsePath(profile.smbShareUnc)
        if (smbParsed == null) {
            smbMsg = "SMB не задан (опционально для забора файлов)"
        } else {
            val smbCfg = SmbWatchConfig(
                host = smbParsed.first,
                share = smbParsed.second,
                subPath = smbParsed.third,
                username = profile.smbUsername.trim(),
                password = smbPassword,
                domain = profile.smbDomain.trim(),
                anonymous = profile.smbAnonymous,
            )
            val smbRes = smbWatchClient.testReadFolder(smbCfg)
            smbOk = smbRes.isSuccess
            smbMsg = smbRes.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Ошибка SMB" },
            )
        }

        val settings = settingsRepository.getSnapshot()
        val metadata = MetadataResolver.resolve(
            book = previewBook,
            stripAuthorPrefixFromTitle = settings.missingValuePolicy.stripAuthorPrefixFromTitle,
        )
        val templateId = if (metadata.bookType == BookMediaType.EBOOK) {
            profile.ebookTemplateId ?: settings.defaultEbookTemplateId
        } else {
            profile.audioTemplateId ?: settings.defaultAudioTemplateId
        }
        val template = PathTemplateEngine.findTemplate(templateId, settings.pathTemplates, metadata.bookType)
        val render = PathTemplateEngine.render(
            pattern = template.pattern,
            metadata = metadata,
            missingPolicy = settings.missingValuePolicy,
            windowsLibraryRoot = if (profile.clientType == TorrentClientType.QBITTORRENT) profile.libraryRootPath else "D:\\Media",
            synologySharedFolderRoot = if (profile.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) profile.libraryRootPath else "books",
        )
        val finalTarget = if (profile.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) {
            render.synologyDestination
        } else {
            render.windowsFullPath
        }
        val tplOk = render.isValid && profile.libraryRootPath.isNotBlank()
        val tplMsg = when {
            profile.libraryRootPath.isBlank() -> "Укажите корневую папку библиотеки в профиле сервера"
            !render.isValid -> render.validationError ?: "Ошибка шаблона"
            else -> "Шаблон «${template.name}» корректно формирует путь"
        }

        return ServerDiagnosticsReport(
            apiOk = apiOk,
            apiMessage = apiMsg,
            smbOk = smbOk,
            smbMessage = smbMsg,
            templateOk = tplOk,
            templatePreviewPath = finalTarget,
            templateMessage = tplMsg,
        )
    }

    companion object {
        private const val TAG = "RuBooksTsm"

        /**
         * Вычисляет относительный путь внутри SMB-шары, убирая корневой префикс клиента
         * (`libraryRootPath`) из `contentPath` или `targetSavePath`.
         */
        internal fun computeSmbBookRelativePath(
            profile: ManagedServerProfile,
            targetSavePath: String,
            @Suppress("UNUSED_PARAMETER") contentPath: String,
            renderedRelative: String,
        ): String {
            val rootClean = profile.libraryRootPath
                .trim()
                .replace('/', '\\')
                .trimEnd('\\')
            // Используем именно targetSavePath (save_path / destination), так как имена файлов из API
            // (torrents/files и additional.file) уже содержат внутреннюю корневую папку торрента.
            val candidate = targetSavePath.trim()
                .replace('/', '\\')
                .trimEnd('\\')

            if (candidate.isNotEmpty() && rootClean.isNotEmpty()) {
                val rootPrefix = "$rootClean\\"
                if (candidate.startsWith(rootPrefix, ignoreCase = true)) {
                    return candidate.substring(rootPrefix.length).trim('\\')
                }
                if (candidate.equals(rootClean, ignoreCase = true)) {
                    return ""
                }
            }
            return renderedRelative.replace('/', '\\').trim('\\')
        }
    }
}
