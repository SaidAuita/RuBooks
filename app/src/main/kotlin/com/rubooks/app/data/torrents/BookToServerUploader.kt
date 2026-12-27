package com.rubooks.app.data.torrents

import android.content.Context
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.library.EmbeddedCoverExtractor
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.StorageAccessHelper
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.data.torrent.SmbUploadFileSpec
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.data.torrent.WatchFolderExporter
import com.rubooks.app.torrent.ParsedTorrentFileEntry
import com.rubooks.app.torrent.ParsedTorrentStructure
import com.rubooks.app.torrent.TorrentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class BookUploadProgressState(
    val isRunning: Boolean = false,
    val currentBookTitle: String = "",
    val currentIndex: Int = 0,
    val totalBooks: Int = 0,
    val stageText: String = "",
    val uploadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Long = 0L,
    val currentFileName: String = "",
) {
    val progress: Float
        get() = if (totalBytes > 0L) (uploadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class PendingLocalDeleteTarget(
    val bookId: String,
    val folderPath: String,
    val savedMatchSavePath: String?,
    val files: List<File>,
)

private data class LocalDeleteOutcome(
    val deleted: Boolean,
    val pendingTarget: PendingLocalDeleteTarget?,
)

data class BookUploadItemResult(
    val bookTitle: String,
    val success: Boolean,
    val torrentConnected: Boolean,
    val deletedFromPhone: Boolean,
    val targetLabel: String = "",
    val errorMessage: String? = null,
    val pendingDeleteTarget: PendingLocalDeleteTarget? = null,
    val localBookId: String? = null,
    val localFolderPath: String? = null,
    val topicId: String? = null,
    val serverId: String? = null,
    val smbShareUnc: String? = null,
    val smbBookRelativePath: String? = null,
    val taskStatus: ManagedTaskStatus? = null,
)

data class PlannedUploadFiles(
    val specs: List<SmbUploadFileSpec>,
    val torrentMatched: Boolean,
    val torrentTopFolder: String?,
)

class BookToServerUploader(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val catalogRepository: CatalogRepository,
    private val userDatabase: UserDatabase,
    private val smbWatchClient: SmbWatchClient,
    private val torrentEngine: TorrentEngine,
    private val watchFolderExporter: WatchFolderExporter,
    private val torrentStorageManager: TorrentStorageManager,
    private val adapterProvider: (TorrentClientType) -> TorrentClientAdapter?,
) {
    private val _progressState = MutableStateFlow(BookUploadProgressState())
    val progressState: StateFlow<BookUploadProgressState> = _progressState.asStateFlow()

    suspend fun uploadBooks(
        books: List<LocalBook>,
        connectTorrent: Boolean,
        deleteFromPhone: Boolean,
        protectedRoots: Set<String> = emptySet(),
        onBeforeDeleteLocal: (suspend (
            book: LocalBook,
            smbBookId: String,
            smbFolderPath: String,
            smbChapters: List<com.rubooks.app.data.model.LocalChapter>,
            topicId: String?,
        ) -> Unit)? = null,
    ): List<BookUploadItemResult> = withContext(Dispatchers.IO) {
        if (books.isEmpty()) return@withContext emptyList()
        val results = ArrayList<BookUploadItemResult>(books.size)

        try {
            books.forEachIndexed { idx, book ->
                _progressState.value = BookUploadProgressState(
                    isRunning = true,
                    currentBookTitle = book.title,
                    currentIndex = idx + 1,
                    totalBooks = books.size,
                    stageText = "Подготовка файлов...",
                )
                val res = uploadSingleBook(
                    book = book,
                    bookIndex = idx + 1,
                    totalBooks = books.size,
                    connectTorrent = connectTorrent,
                    deleteFromPhone = deleteFromPhone,
                    protectedRoots = protectedRoots,
                    onBeforeDeleteLocal = onBeforeDeleteLocal,
                )
                results += res
            }
        } finally {
            _progressState.value = BookUploadProgressState()
        }
        results
    }

    private suspend fun uploadSingleBook(
        book: LocalBook,
        bookIndex: Int,
        totalBooks: Int,
        connectTorrent: Boolean,
        deleteFromPhone: Boolean,
        protectedRoots: Set<String>,
        onBeforeDeleteLocal: (suspend (
            book: LocalBook,
            smbBookId: String,
            smbFolderPath: String,
            smbChapters: List<com.rubooks.app.data.model.LocalChapter>,
            topicId: String?,
        ) -> Unit)?,
    ): BookUploadItemResult {
        return runCatching {
            val localDir = File(book.folderPath)
            require(localDir.exists() && localDir.isDirectory) {
                "Локальная папка не найдена: ${book.folderPath}"
            }

            val settings = settingsRepository.getSnapshot()
            val savedTorrents = userDatabase.getSavedTorrents()
            val savedMatch = savedTorrents.firstOrNull { rec ->
                rec.savePath == localDir.absolutePath ||
                    localDir.absolutePath.startsWith(rec.savePath.trimEnd(File.separatorChar) + File.separatorChar) ||
                    (!book.matchedTopicId.isNullOrBlank() && rec.topicId == book.matchedTopicId)
            }
            val fallbackCatalogBook = if (book.matchedTopicId == null && savedMatch?.topicId == null) {
                catalogRepository.findBestMatchForLocalBook(
                    title = book.title,
                    author = book.author,
                    folderPath = localDir.absolutePath,
                )
            } else {
                null
            }
            val topicId = book.matchedTopicId
                ?: savedMatch?.topicId
                ?: book.id.takeIf { it.all(Char::isDigit) }
                ?: fallbackCatalogBook?.topicId
            val catalogBook = topicId?.let { catalogRepository.getBookById(it) } ?: fallbackCatalogBook
            val magnetUrl = savedMatch?.magnetUrl?.takeIf { it.isNotBlank() }
                ?: catalogBook?.magnetUrl?.takeIf { it.isNotBlank() }
            val hashHint = (savedMatch?.infoHash ?: magnetUrl?.let { TorrentEngine.extractInfoHashHex(it) }).orEmpty().lowercase()

            // Before possibly removing the local folder, save cover into covers.db if missing
            if (!topicId.isNullOrBlank() && !catalogRepository.hasCoversDbEntry(topicId)) {
                val coverFile = EmbeddedCoverExtractor.resolveLocalOrEmbeddedCover(
                    context = context,
                    bookDir = localDir,
                    firstAudioPath = book.chapters.firstOrNull()?.filePath,
                    bookKey = topicId,
                )
                if (coverFile != null && coverFile.exists() && coverFile.length() > 0L) {
                    runCatching {
                        catalogRepository.upsertCoverToCoversDb(topicId, coverFile.readBytes())
                    }
                }
            }

            var torrentStructure: ParsedTorrentStructure? = null
            if (connectTorrent && !magnetUrl.isNullOrBlank()) {
                _progressState.value = _progressState.value.copy(
                    stageText = "Получение структуры торрента...",
                )
                val requireBytes = (settings.integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT &&
                    settings.activeManagedServer?.sendAsTorrentFile == true) ||
                    (settings.integrationMode == DownloadIntegrationMode.LEGACY_WATCH_FOLDER &&
                        settings.watchExportFormat.ext == "torrent")
                torrentStructure = torrentEngine.resolveTorrentStructure(
                    magnet = magnetUrl,
                    infoHashHint = hashHint.ifBlank { null },
                    requireTorrentBytes = requireBytes ||
                        settings.activeManagedServer?.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
                ).getOrNull()
            }

            val uploadRootDir = savedMatch?.savePath?.let(::File)?.takeIf {
                it.exists() && it.isDirectory && localDir.absolutePath.startsWith(it.absolutePath)
            } ?: localDir

            if (settings.integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                uploadToManagedServer(
                    book = book,
                    bookIndex = bookIndex,
                    totalBooks = totalBooks,
                    localDir = localDir,
                    uploadRootDir = uploadRootDir,
                    topicId = topicId,
                    catalogBook = catalogBook,
                    magnetUrl = magnetUrl,
                    hashHint = hashHint,
                    torrentStructure = torrentStructure,
                    connectTorrent = connectTorrent,
                    deleteFromPhone = deleteFromPhone,
                    savedMatchSavePath = savedMatch?.savePath,
                    protectedRoots = protectedRoots,
                    onBeforeDeleteLocal = onBeforeDeleteLocal,
                )
            } else {
                uploadToLegacySmbServer(
                    book = book,
                    bookIndex = bookIndex,
                    totalBooks = totalBooks,
                    localDir = localDir,
                    uploadRootDir = uploadRootDir,
                    topicId = topicId,
                    catalogBook = catalogBook,
                    magnetUrl = magnetUrl,
                    hashHint = hashHint,
                    torrentStructure = torrentStructure,
                    connectTorrent = connectTorrent,
                    deleteFromPhone = deleteFromPhone,
                    savedMatchSavePath = savedMatch?.savePath,
                    protectedRoots = protectedRoots,
                    onBeforeDeleteLocal = onBeforeDeleteLocal,
                )
            }
        }.getOrElse { err ->
            AppDebugLog.w(TAG, "Upload failed for ${book.title}: ${err.message}", err)
            BookUploadItemResult(
                bookTitle = book.title,
                success = false,
                torrentConnected = false,
                deletedFromPhone = false,
                errorMessage = err.message ?: "Ошибка переноса на сервер",
            )
        }
    }

    private suspend fun uploadToManagedServer(
        book: LocalBook,
        bookIndex: Int,
        totalBooks: Int,
        localDir: File,
        uploadRootDir: File,
        topicId: String?,
        catalogBook: CatalogBook?,
        magnetUrl: String?,
        hashHint: String,
        torrentStructure: ParsedTorrentStructure?,
        connectTorrent: Boolean,
        deleteFromPhone: Boolean,
        savedMatchSavePath: String?,
        protectedRoots: Set<String>,
        onBeforeDeleteLocal: (suspend (
            book: LocalBook,
            smbBookId: String,
            smbFolderPath: String,
            smbChapters: List<com.rubooks.app.data.model.LocalChapter>,
            topicId: String?,
        ) -> Unit)? = null,
    ): BookUploadItemResult {
        val settings = settingsRepository.getSnapshot()
        val profile = settings.activeManagedServer
            ?: error("Не настроен ни один активный сервер в разделе «Торрент-сервер + папки»")
        val smbCfg = settingsRepository.resolveManagedServerSmbConfig(profile)
            ?: error("В профиле «${profile.name}» не настроен SMB-путь (\\\\сервер\\шара)")

        val rawFields = topicId?.let { runCatching { catalogRepository.getRawFieldsById(it) }.getOrNull() }
        val metadata = if (catalogBook != null) {
            MetadataResolver.resolve(
                book = catalogBook,
                rawFields = rawFields,
                stripAuthorPrefixFromTitle = settings.missingValuePolicy.stripAuthorPrefixFromTitle,
            )
        } else {
            val cleanTitle = book.title.ifBlank { localDir.name }
            BookPathMetadata(
                topicId = topicId.orEmpty(),
                author = book.author,
                title = cleanTitle,
                rawTitle = cleanTitle,
                genre = "",
                yearWritten = "",
                yearRelease = "",
                yearTorrent = "",
                reader = book.performer,
                series = "",
                sequence = "",
                bookType = BookMediaType.AUDIOBOOK,
                language = "",
                publisher = "",
                format = "",
            )
        }

        val templateId = profile.audioTemplateId ?: settings.defaultAudioTemplateId
        val template = PathTemplateEngine.findTemplate(
            templateId = templateId,
            customTemplates = settings.pathTemplates,
        )
        val allServerTasks = userDatabase.getManagedTasks()
            .filter { it.serverId == profile.id }
        val resolvedHashHint = (torrentStructure?.infoHash ?: hashHint).lowercase()
        val existingSame = findExistingManagedTask(
            serverTasks = allServerTasks,
            topicId = topicId,
            infoHash = resolvedHashHint,
        )
        val existingPaths = collectOtherRelativePaths(
            serverTasks = allServerTasks,
            existingSame = existingSame,
            topicId = topicId,
            infoHash = resolvedHashHint,
        )
        val winRoot = if (profile.clientType == TorrentClientType.QBITTORRENT) profile.libraryRootPath else "D:\\Media"
        val synoRoot = if (profile.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) profile.libraryRootPath else "books"
        val prelimPlan = buildUploadPlan(
            localAudioDir = localDir,
            searchRootDir = uploadRootDir,
            remoteBaseDir = "",
            torrentFiles = torrentStructure?.files,
        )
        val hasTorrentRoot = prelimPlan.torrentMatched && !prelimPlan.torrentTopFolder.isNullOrBlank()
        val baseRendered = PathTemplateEngine.render(
            pattern = template.pattern,
            metadata = metadata,
            missingPolicy = settings.missingValuePolicy,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
        )
        val rendered = PathTemplateEngine.resolveSaveTargetForContent(
            render = baseRendered,
            hasOwnTopFolder = hasTorrentRoot,
            windowsLibraryRoot = winRoot,
            synologySharedFolderRoot = synoRoot,
            fallbackBookFolderName = metadata.title.ifBlank { book.title.ifBlank { localDir.name } },
            existingRelativePaths = existingPaths,
            topicIdForCollision = metadata.topicId,
        )
        require(rendered.isValid) { rendered.validationError ?: "Не удалось сформировать путь для книги" }

        val targetSavePath = if (profile.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) {
            rendered.synologyDestination
        } else {
            rendered.windowsFullPath
        }
        val baseSub = smbCfg.subPath.trim('\\', '/').replace('/', '\\')
        val smbRelSub = TorrentStorageManager.computeSmbBookRelativePath(
            profile = profile,
            targetSavePath = targetSavePath,
            contentPath = "",
            renderedRelative = rendered.relativePath,
        ).trim('\\', '/')
        val fullRemoteBase = listOf(baseSub, smbRelSub).filter { it.isNotEmpty() }.joinToString("\\")

        val plan = buildUploadPlan(
            localAudioDir = localDir,
            searchRootDir = uploadRootDir,
            remoteBaseDir = fullRemoteBase,
            torrentFiles = torrentStructure?.files,
        )
        AppDebugLog.i(
            TAG,
            "Uploading '${book.title}' -> ${profile.name} (${profile.clientType}): files=${plan.specs.size}, torrentMatched=${plan.torrentMatched}, target='$targetSavePath', smbSub='$fullRemoteBase'",
        )

        _progressState.value = _progressState.value.copy(
            stageText = "Копирование на ${profile.name}...",
            totalBytes = plan.specs.sumOf { it.localFile.length() },
        )
        smbWatchClient.uploadFilesToShare(smbCfg, plan.specs, skipIfSameSize = true) { uploaded, total, _, _, speed, curFile ->
            _progressState.value = BookUploadProgressState(
                isRunning = true,
                currentBookTitle = book.title,
                currentIndex = bookIndex,
                totalBooks = totalBooks,
                stageText = "Копирование на ${profile.name}...",
                uploadedBytes = uploaded,
                totalBytes = total,
                speedBps = speed,
                currentFileName = curFile,
            )
        }.getOrThrow()

        var torrentConnected = false
        var remoteTaskId = ""
        var finalHash = (torrentStructure?.infoHash ?: hashHint).lowercase()
        var status = ManagedTaskStatus.COMPLETED
        var connectErrNote: String? = null

        val actualSmbBookDir = if (plan.torrentMatched && !plan.torrentTopFolder.isNullOrBlank()) {
            listOf(fullRemoteBase, plan.torrentTopFolder).filter { it.isNotEmpty() }.joinToString("\\")
        } else {
            fullRemoteBase
        }
        val actualSmbSubFromRoot = if (plan.torrentMatched && !plan.torrentTopFolder.isNullOrBlank()) {
            listOf(smbRelSub, plan.torrentTopFolder).filter { it.isNotEmpty() }.joinToString("\\")
        } else {
            smbRelSub
        }

        if (connectTorrent && !magnetUrl.isNullOrBlank() && plan.torrentMatched) {
            _progressState.value = _progressState.value.copy(stageText = "Подключение раздачи на сервере...")
            val exportBook = catalogBook ?: CatalogBook(
                topicId = topicId ?: "local_${UUID.randomUUID().toString().take(8)}",
                title = metadata.title,
                author = metadata.author,
                category = "Аудиокниги",
                size = "",
                seeders = 0,
                leechers = 0,
                magnetUrl = magnetUrl,
                torrentUrl = null,
                coverUrl = null,
            )
            if (profile.dispatchMode == LocationDispatchMode.WATCH_FOLDER) {
                val smbPwd = settingsRepository.getManagedServerSmbPassword(profile.id)
                val wfRes = watchFolderExporter.exportToWatchFolderForManaged(exportBook, profile, smbPwd)
                torrentConnected = wfRes.isSuccess
                if (wfRes.isFailure) connectErrNote = wfRes.exceptionOrNull()?.message
            } else {
                val adapter = adapterProvider(profile.clientType)
                if (adapter != null) {
                    val apiPassword = settingsRepository.getManagedServerApiPassword(profile.id)
                    val addRes = adapter.addTorrent(
                        AddTorrentRequest(
                            profile = profile,
                            apiPassword = apiPassword,
                            magnetUrl = magnetUrl,
                            torrentBytes = torrentStructure?.torrentBytes,
                            torrentFileName = "${exportBook.topicId}.torrent",
                            infoHashHint = finalHash.ifBlank { null },
                            targetSavePath = targetSavePath,
                            category = profile.category,
                            paused = false,
                        ),
                    )
                    if (addRes.isSuccess) {
                        val receipt = addRes.getOrThrow()
                        torrentConnected = true
                        remoteTaskId = receipt.remoteTaskId
                        if (receipt.infoHash.isNotBlank()) finalHash = receipt.infoHash.lowercase()
                        val lookupKeys = buildSet {
                            if (remoteTaskId.isNotBlank()) add(remoteTaskId)
                            if (finalHash.isNotBlank()) add(finalHash)
                        }
                        if (lookupKeys.isNotEmpty()) {
                            var kickedCheck = false
                            if (adapter is QBittorrentAdapter && receipt.alreadyExisted && finalHash.isNotBlank()) {
                                val current = adapter.listTasks(profile, apiPassword, setOf(finalHash))
                                    .getOrNull()
                                    ?.firstOrNull()
                                if (current == null || current.progress < 0.999f) {
                                    adapter.recheckTask(profile, apiPassword, finalHash)
                                } else {
                                    status = current.status
                                }
                            }
                            if (status != ManagedTaskStatus.SEEDING && status != ManagedTaskStatus.COMPLETED) {
                                // Poll briefly so qBittorrent/Synology reflect fast hash-check completion immediately
                                status = ManagedTaskStatus.DOWNLOADING
                                for (attempt in 0 until 10) {
                                    delay(500)
                                    val info = adapter.listTasks(profile, apiPassword, lookupKeys)
                                        .getOrNull()
                                        ?.firstOrNull()
                                    if (info != null) {
                                        if (info.remoteTaskId.isNotBlank()) remoteTaskId = info.remoteTaskId
                                        if (info.infoHash.isNotBlank()) finalHash = info.infoHash.lowercase()
                                        status = info.status
                                        if (info.progress >= 0.999f ||
                                            info.status == ManagedTaskStatus.SEEDING ||
                                            info.status == ManagedTaskStatus.COMPLETED
                                        ) {
                                            break
                                        }
                                        if (adapter is QBittorrentAdapter &&
                                            finalHash.isNotBlank() &&
                                            !kickedCheck &&
                                            attempt >= 5 &&
                                            info.progress <= 0.001f &&
                                            (info.status == ManagedTaskStatus.DOWNLOADING || info.status == ManagedTaskStatus.QUEUED)
                                        ) {
                                            kickedCheck = true
                                            adapter.pauseTask(profile, apiPassword, finalHash)
                                            delay(600)
                                            adapter.resumeTask(profile, apiPassword, finalHash)
                                        }
                                    }
                                }
                            }
                        } else {
                            status = ManagedTaskStatus.DOWNLOADING
                        }
                    } else {
                        connectErrNote = addRes.exceptionOrNull()?.message
                    }
                }
            }

            if (torrentConnected) {
                val now = System.currentTimeMillis()
                val record = ManagedTorrentTaskRecord(
                    taskUid = existingSame?.taskUid ?: UUID.randomUUID().toString(),
                    topicId = exportBook.topicId,
                    serverId = profile.id,
                    clientType = profile.clientType,
                    remoteTaskId = remoteTaskId,
                    infoHash = finalHash,
                    title = metadata.title,
                    author = metadata.author,
                    genre = metadata.genre,
                    bookType = metadata.bookType,
                    coverUrl = catalogBook?.coverUrl,
                    magnetUrl = magnetUrl,
                    templateId = template.id,
                    relativePath = rendered.relativePath,
                    targetSavePath = targetSavePath,
                    smbRelativePath = actualSmbSubFromRoot,
                    totalBytes = plan.specs.sumOf { it.localFile.length() },
                    downloadedBytes = plan.specs.sumOf { it.localFile.length() },
                    progress = 1f,
                    status = status,
                    isDispatched = true,
                    createdAtMs = existingSame?.createdAtMs ?: now,
                    completedAtMs = now,
                    updatedAtMs = now,
                    localPath = localDir.absolutePath,
                )
                userDatabase.upsertManagedTask(record)
                torrentStorageManager.reloadTasksFromDb()
            }
        }

        val newBookId = "smb:${profile.id}:$actualSmbBookDir"
        val oldBookIds = listOfNotNull(
            book.id,
            localDir.absolutePath,
            topicId,
            book.matchedTopicId,
            catalogBook?.topicId,
        ).distinct()
        userDatabase.migrateBookProgressToServer(
            oldBookIds = oldBookIds,
            oldFolderPath = localDir.absolutePath,
            newBookId = newBookId,
            newFolderPath = actualSmbBookDir,
            title = book.title,
            author = book.author,
            fallbackChapterIndex = book.lastChapterIndex,
            fallbackPositionMs = book.lastPositionMs,
            fallbackTotalChapters = book.chapters.size,
        )

        val smbChapters = buildUploadedSmbChapters(plan.specs, sourceId = profile.id)
        runCatching {
            onBeforeDeleteLocal?.invoke(
                book,
                newBookId,
                actualSmbBookDir,
                smbChapters,
                topicId ?: catalogBook?.topicId,
            )
        }

        val deleteOutcome = if (deleteFromPhone) {
            deleteLocalCopySafely(book, localDir, savedMatchSavePath, finalHash, protectedRoots)
        } else {
            LocalDeleteOutcome(deleted = false, pendingTarget = null)
        }
        if (deleteOutcome.deleted && torrentConnected) {
            torrentStorageManager.reloadTasksFromDb()
        }
        AppDebugLog.i(
            TAG,
            "Upload finished '${book.title}' -> ${profile.name}: torrentConnected=$torrentConnected, status=$status, deleted=${deleteOutcome.deleted}, pending=${deleteOutcome.pendingTarget?.files?.size ?: 0}",
        )

        return BookUploadItemResult(
            bookTitle = book.title,
            success = true,
            torrentConnected = torrentConnected,
            deletedFromPhone = deleteOutcome.deleted,
            targetLabel = "${profile.name} (${rendered.relativePath})",
            errorMessage = connectErrNote,
            pendingDeleteTarget = deleteOutcome.pendingTarget,
            localBookId = book.id,
            localFolderPath = localDir.absolutePath,
            topicId = topicId ?: catalogBook?.topicId,
            serverId = profile.id,
            smbShareUnc = profile.smbShareUnc,
            smbBookRelativePath = actualSmbBookDir,
            taskStatus = status,
        )
    }

    private suspend fun uploadToLegacySmbServer(
        book: LocalBook,
        bookIndex: Int,
        totalBooks: Int,
        localDir: File,
        uploadRootDir: File,
        topicId: String?,
        catalogBook: CatalogBook?,
        magnetUrl: String?,
        hashHint: String,
        torrentStructure: ParsedTorrentStructure?,
        connectTorrent: Boolean,
        deleteFromPhone: Boolean,
        savedMatchSavePath: String?,
        protectedRoots: Set<String>,
        onBeforeDeleteLocal: (suspend (
            book: LocalBook,
            smbBookId: String,
            smbFolderPath: String,
            smbChapters: List<com.rubooks.app.data.model.LocalChapter>,
            topicId: String?,
        ) -> Unit)? = null,
    ): BookUploadItemResult {
        val settings = settingsRepository.getSnapshot()
        val completedCfg = settings.toCompletedSmbConfig()
            ?: error("Настройте SMB-папку готовых книг в Настройках → Серверы")

        val baseSub = completedCfg.subPath.trim('\\', '/').replace('/', '\\')
        val prelimPlan = buildUploadPlan(
            localAudioDir = localDir,
            searchRootDir = uploadRootDir,
            remoteBaseDir = "",
            torrentFiles = torrentStructure?.files,
        )
        val hasTorrentRoot = connectTorrent && prelimPlan.torrentMatched && !prelimPlan.torrentTopFolder.isNullOrBlank()
        val remoteBaseDir = if (hasTorrentRoot) {
            // Torrent has its own root folder -> upload inside completedCfg.subPath so client sees <completed>/<torrentTop>
            baseSub
        } else {
            val folderName = PathSanitizer.sanitizeSegment(book.title.ifBlank { localDir.name })
                .ifBlank { "RuBooks_${UUID.randomUUID().toString().take(6)}" }
            listOf(baseSub, folderName).filter { it.isNotEmpty() }.joinToString("\\")
        }

        val plan = buildUploadPlan(
            localAudioDir = localDir,
            searchRootDir = uploadRootDir,
            remoteBaseDir = remoteBaseDir,
            torrentFiles = torrentStructure?.files,
        )

        _progressState.value = _progressState.value.copy(
            stageText = "Копирование на ${settings.watchTargetHostLabel()}...",
            totalBytes = plan.specs.sumOf { it.localFile.length() },
        )
        smbWatchClient.uploadFilesToShare(completedCfg, plan.specs, skipIfSameSize = true) { uploaded, total, _, _, speed, curFile ->
            _progressState.value = BookUploadProgressState(
                isRunning = true,
                currentBookTitle = book.title,
                currentIndex = bookIndex,
                totalBooks = totalBooks,
                stageText = "Копирование на ${settings.watchTargetHostLabel()}...",
                uploadedBytes = uploaded,
                totalBytes = total,
                speedBps = speed,
                currentFileName = curFile,
            )
        }.getOrThrow()

        val actualSmbBookDir = if (plan.torrentMatched && !plan.torrentTopFolder.isNullOrBlank()) {
            listOf(remoteBaseDir, plan.torrentTopFolder).filter { it.isNotEmpty() }.joinToString("\\")
        } else {
            remoteBaseDir
        }

        var torrentConnected = false
        var connectErrNote: String? = null
        val canExportWatch = (settings.watchTargetMode == WatchTargetMode.SMB && settings.toSmbConfig().isValid) ||
            settings.homeWatchFolderUri.isNotBlank()

        if (connectTorrent && !magnetUrl.isNullOrBlank() && plan.torrentMatched && canExportWatch) {
            _progressState.value = _progressState.value.copy(stageText = "Отправка раздачи в горячую папку...")
            val exportBook = catalogBook ?: CatalogBook(
                topicId = topicId ?: "local_${UUID.randomUUID().toString().take(8)}",
                title = book.title,
                author = book.author,
                category = "Аудиокниги",
                size = "",
                seeders = 0,
                leechers = 0,
                magnetUrl = magnetUrl,
                torrentUrl = null,
                coverUrl = null,
            )
            val expRes = watchFolderExporter.exportToWatchFolder(exportBook)
            torrentConnected = expRes.isSuccess
            if (expRes.isSuccess) {
                userDatabase.updateHomeBookState(
                    topicId = exportBook.topicId,
                    status = HomeBookStatus.READY_ON_SERVER,
                    remotePath = actualSmbBookDir,
                    remoteSizeBytes = plan.specs.sumOf { it.localFile.length() },
                    remoteFilesCount = plan.specs.size,
                )
            } else {
                connectErrNote = expRes.exceptionOrNull()?.message
            }
        }

        val newBookId = "smb:$actualSmbBookDir"
        val oldBookIds = listOfNotNull(
            book.id,
            localDir.absolutePath,
            topicId,
            book.matchedTopicId,
            catalogBook?.topicId,
        ).distinct()
        userDatabase.migrateBookProgressToServer(
            oldBookIds = oldBookIds,
            oldFolderPath = localDir.absolutePath,
            newBookId = newBookId,
            newFolderPath = actualSmbBookDir,
            title = book.title,
            author = book.author,
            fallbackChapterIndex = book.lastChapterIndex,
            fallbackPositionMs = book.lastPositionMs,
            fallbackTotalChapters = book.chapters.size,
        )

        val finalHash = (torrentStructure?.infoHash ?: hashHint).lowercase()
        val smbChapters = buildUploadedSmbChapters(plan.specs, sourceId = null)
        runCatching {
            onBeforeDeleteLocal?.invoke(
                book,
                newBookId,
                actualSmbBookDir,
                smbChapters,
                topicId ?: catalogBook?.topicId,
            )
        }
        val deleteOutcome = if (deleteFromPhone) {
            deleteLocalCopySafely(book, localDir, savedMatchSavePath, finalHash, protectedRoots)
        } else {
            LocalDeleteOutcome(deleted = false, pendingTarget = null)
        }

        return BookUploadItemResult(
            bookTitle = book.title,
            success = true,
            torrentConnected = torrentConnected,
            deletedFromPhone = deleteOutcome.deleted,
            targetLabel = actualSmbBookDir,
            errorMessage = connectErrNote,
            pendingDeleteTarget = deleteOutcome.pendingTarget,
        )
    }

    private fun buildUploadedSmbChapters(
        specs: List<SmbUploadFileSpec>,
        sourceId: String?,
    ): List<com.rubooks.app.data.model.LocalChapter> {
        return specs
            .filter { AudioFileFormats.isAudioFile(it.localFile.name) }
            .sortedWith { a, b -> AudioFileFormats.naturalCompare(a.remoteRelativePath, b.remoteRelativePath) }
            .mapIndexed { idx, spec ->
                val uri = com.rubooks.app.data.torrent.SmbStreamUri.buildString(
                    relativePath = spec.remoteRelativePath,
                    fileName = spec.localFile.name,
                    sizeBytes = spec.localFile.length(),
                    sourceId = sourceId,
                )
                com.rubooks.app.data.model.LocalChapter(
                    index = idx,
                    title = spec.localFile.nameWithoutExtension,
                    filePath = uri,
                    sizeBytes = spec.localFile.length(),
                )
            }
    }

    private suspend fun deleteLocalCopySafely(
        book: LocalBook,
        localDir: File,
        savedMatchSavePath: String?,
        infoHash: String,
        protectedRoots: Set<String>,
    ): LocalDeleteOutcome {
        if (infoHash.isNotBlank()) {
            runCatching { torrentEngine.removeTorrentOnlyKeepingHistory(infoHash) }
        }
        val localCanon = runCatching { localDir.canonicalPath }.getOrDefault(localDir.absolutePath)
        val isProtectedRoot = localCanon in protectedRoots
        val targetFiles = if (isProtectedRoot) {
            buildList {
                book.chapters.forEach { add(File(it.filePath)) }
                val coverFile = book.coverModel as? File
                if (coverFile != null && coverFile.parentFile?.absolutePath == localDir.absolutePath) {
                    add(coverFile)
                }
            }.distinctBy { it.absolutePath }
        } else {
            localDir.walkTopDown()
                .filter { it.isFile }
                .toList()
        }

        for (file in targetFiles) {
            StorageAccessHelper.deleteFileRobust(context, file)
        }

        if (!isProtectedRoot && localDir.exists() && localDir.isDirectory) {
            StorageAccessHelper.cleanupBookDirIfEmptyOfAudio(context, localDir, protectedRoots)
        }
        if (!savedMatchSavePath.isNullOrBlank()) {
            val savedDir = File(savedMatchSavePath)
            val savedCanon = runCatching { savedDir.canonicalPath }.getOrDefault(savedDir.absolutePath)
            if (savedDir.exists() && savedCanon !in protectedRoots && savedDir.absolutePath != localDir.absolutePath) {
                StorageAccessHelper.cleanupBookDirIfEmptyOfAudio(context, savedDir, protectedRoots)
            }
        }

        val remainingFiles = targetFiles.filter { it.exists() }
        if (remainingFiles.isEmpty()) {
            userDatabase.onLocalBookDeleted(book.id, localDir.absolutePath)
            return LocalDeleteOutcome(deleted = true, pendingTarget = null)
        }

        AppDebugLog.w(
            TAG,
            "Could not delete ${remainingFiles.size} file(s) from ${localDir.absolutePath} directly (Scoped Storage)",
        )
        return LocalDeleteOutcome(
            deleted = false,
            pendingTarget = PendingLocalDeleteTarget(
                bookId = book.id,
                folderPath = localDir.absolutePath,
                savedMatchSavePath = savedMatchSavePath,
                files = remainingFiles,
            ),
        )
    }

    companion object {
        private const val TAG = "BookToServerUploader"

        internal fun findExistingManagedTask(
            serverTasks: List<ManagedTorrentTaskRecord>,
            topicId: String?,
            infoHash: String,
        ): ManagedTorrentTaskRecord? {
            val cleanTopic = topicId?.trim().orEmpty()
            val cleanHash = infoHash.trim().lowercase()
            return serverTasks.firstOrNull { rec ->
                (cleanTopic.isNotEmpty() && !cleanTopic.startsWith("local_") && rec.topicId == cleanTopic) ||
                    (cleanHash.isNotEmpty() && rec.infoHash.equals(cleanHash, ignoreCase = true))
            }
        }

        internal fun collectOtherRelativePaths(
            serverTasks: List<ManagedTorrentTaskRecord>,
            existingSame: ManagedTorrentTaskRecord?,
            topicId: String?,
            infoHash: String,
        ): Set<String> {
            val cleanTopic = topicId?.trim().orEmpty()
            val cleanHash = infoHash.trim().lowercase()
            return serverTasks
                .filter { rec ->
                    val sameByUid = existingSame != null && rec.taskUid == existingSame.taskUid
                    val sameByTopic = cleanTopic.isNotEmpty() && !cleanTopic.startsWith("local_") && rec.topicId == cleanTopic
                    val sameByHash = cleanHash.isNotEmpty() && rec.infoHash.equals(cleanHash, ignoreCase = true)
                    !sameByUid && !sameByTopic && !sameByHash
                }
                .mapTo(hashSetOf()) { it.relativePath }
        }

        internal fun detectTopFolder(entries: List<ParsedTorrentFileEntry>): String? {
            if (entries.isEmpty()) return null
            val firstSegs = entries.mapNotNull { entry ->
                val norm = entry.relativePath.replace('/', '\\').trim('\\')
                if ('\\' !in norm) return null
                norm.substringBefore('\\').takeIf { it.isNotBlank() }
            }
            if (firstSegs.size != entries.size) return null
            val first = firstSegs.first()
            return if (firstSegs.all { it == first }) first else null
        }

        internal fun buildUploadPlan(
            localAudioDir: File,
            searchRootDir: File,
            remoteBaseDir: String,
            torrentFiles: List<ParsedTorrentFileEntry>?,
        ): PlannedUploadFiles {
            val allLocalFiles = buildList {
                val seen = HashSet<String>()
                for (root in listOf(searchRootDir, localAudioDir).distinctBy { it.absolutePath }) {
                    if (!root.exists()) continue
                    root.walkTopDown()
                        .filter { it.isFile && it.length() > 0L }
                        .forEach { file ->
                            if (seen.add(file.absolutePath)) add(file)
                        }
                }
            }

            fun joinRemote(base: String, rel: String): String {
                val cleanBase = base.trim('\\', '/').replace('/', '\\')
                val cleanRel = rel.trim('\\', '/').replace('/', '\\')
                return when {
                    cleanBase.isEmpty() -> cleanRel
                    cleanRel.isEmpty() -> cleanBase
                    else -> "$cleanBase\\$cleanRel"
                }
            }

            if (!torrentFiles.isNullOrEmpty()) {
                val topFolder = detectTopFolder(torrentFiles)
                val usedLocalPaths = HashSet<String>()
                val matchedSpecs = mutableListOf<SmbUploadFileSpec>()
                var allAudioMatched = true

                val rootNorm = searchRootDir.absolutePath.trimEnd(File.separatorChar) + File.separatorChar
                val localByRel = allLocalFiles.associateBy { file ->
                    file.absolutePath.removePrefix(rootNorm).replace('/', '\\').trim('\\').lowercase()
                }

                for (entry in torrentFiles) {
                    val normRel = entry.relativePath.replace('/', '\\').trim('\\')
                    val strippedRel = if (topFolder != null && normRel.startsWith("$topFolder\\")) {
                        normRel.substring(topFolder.length + 1)
                    } else {
                        normRel
                    }
                    val leafName = normRel.substringAfterLast('\\')

                    val candidate = localByRel[normRel.lowercase()]?.takeIf { it.length() == entry.sizeBytes && it.absolutePath !in usedLocalPaths }
                        ?: localByRel[strippedRel.lowercase()]?.takeIf { it.length() == entry.sizeBytes && it.absolutePath !in usedLocalPaths }
                        ?: allLocalFiles.firstOrNull {
                            it.absolutePath !in usedLocalPaths &&
                                it.name.equals(leafName, ignoreCase = true) &&
                                it.length() == entry.sizeBytes
                        }
                        ?: allLocalFiles.firstOrNull {
                            it.absolutePath !in usedLocalPaths &&
                                AudioFileFormats.isAudioFile(it.name) == AudioFileFormats.isAudioFile(leafName) &&
                                it.length() == entry.sizeBytes
                        }

                    if (candidate != null) {
                        usedLocalPaths.add(candidate.absolutePath)
                        matchedSpecs += SmbUploadFileSpec(
                            localFile = candidate,
                            remoteRelativePath = joinRemote(remoteBaseDir, normRel),
                        )
                    } else if (AudioFileFormats.isAudioFile(normRel)) {
                        allAudioMatched = false
                        break
                    }
                }

                if (allAudioMatched && matchedSpecs.isNotEmpty()) {
                    // Add local cover image beside first audio file if not already part of torrent files
                    val localCover = AudioFileFormats.findFolderCover(localAudioDir)
                    if (localCover != null && localCover.absolutePath !in usedLocalPaths) {
                        val firstAudioRemoteDir = matchedSpecs
                            .firstOrNull { AudioFileFormats.isAudioFile(it.localFile.name) }
                            ?.remoteRelativePath
                            ?.substringBeforeLast('\\', "")
                            ?: joinRemote(remoteBaseDir, topFolder.orEmpty())
                        matchedSpecs += SmbUploadFileSpec(
                            localFile = localCover,
                            remoteRelativePath = joinRemote(firstAudioRemoteDir, localCover.name),
                        )
                    }
                    return PlannedUploadFiles(
                        specs = matchedSpecs,
                        torrentMatched = true,
                        torrentTopFolder = topFolder,
                    )
                }
            }

            // Fallback: upload localAudioDir contents preserving relative paths under remoteBaseDir
            val audioRootNorm = localAudioDir.absolutePath.trimEnd(File.separatorChar) + File.separatorChar
            val plainSpecs = localAudioDir.walkTopDown()
                .filter { it.isFile && it.length() > 0L }
                .map { file ->
                    val rel = file.absolutePath.removePrefix(audioRootNorm).replace('/', '\\').trim('\\')
                    SmbUploadFileSpec(
                        localFile = file,
                        remoteRelativePath = joinRemote(remoteBaseDir, rel),
                    )
                }
                .toList()

            return PlannedUploadFiles(
                specs = plainSpecs,
                torrentMatched = false,
                torrentTopFolder = null,
            )
        }
    }
}
