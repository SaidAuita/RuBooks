package com.rubooks.app.data.torrents

import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogSearchScope
import com.rubooks.app.data.model.RemoteServerAudioFile
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.BookFolderMatcher
import com.rubooks.app.data.torrent.SmbWatchClient
import com.rubooks.app.torrent.ParsedTorrentFileEntry
import com.rubooks.app.torrent.ParsedTorrentStructure
import com.rubooks.app.torrent.TorrentEngine
import kotlinx.coroutines.delay
import java.util.UUID
import kotlin.math.abs

enum class TorrentLinkMatchConfidence(val labelRu: String) {
    EXACT("Точное совпадение файлов"),
    LIKELY("Вероятное совпадение"),
    WEAK("По названию (требует проверки)"),
}

data class TorrentLinkFolderPlan(
    val targetSavePath: String,
    val smbBookRelativePath: String,
    val needsFolderRename: Boolean,
    val supportsAutoRename: Boolean,
    val torrentTopFolder: String?,
    val remoteLeafFolder: String,
    val actualDiskBookRel: String = smbBookRelativePath,
    val suggestedRenameName: String? = null,
)

data class TorrentLinkFileMatchStats(
    val matchedAudioCount: Int,
    val remoteAudioCount: Int,
    val torrentAudioCount: Int,
    val matchedAudioBytes: Long,
    val remoteTotalBytes: Long,
    val torrentAudioBytes: Long,
) {
    val sizeMatchRatio: Float
        get() {
            val denom = maxOf(remoteAudioCount, torrentAudioCount)
            return if (denom <= 0) 0f else (matchedAudioCount.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
        }
}

data class TorrentLinkCandidate(
    val catalogBook: CatalogBook,
    val structure: ParsedTorrentStructure?,
    val stats: TorrentLinkFileMatchStats,
    val textScore: Double,
    val performerMatched: Boolean,
    val totalScore: Double,
    val confidence: TorrentLinkMatchConfidence,
    val folderPlan: TorrentLinkFolderPlan?,
    val reasonSummary: String,
)

data class BatchTorrentLinkPreviewItem(
    val remote: RemoteServerBook,
    val bestCandidate: TorrentLinkCandidate?,
    val selected: Boolean,
)

/**
 * Поиск и привязка уже лежащих на сервере (SMB) аудиокниг к раздачам из локального каталога RuTracker
 * по совпадению метаданных, количества аудиофайлов и точных размеров файлов без перекачивания.
 */
class RemoteTorrentLinker(
    private val settingsRepository: SettingsRepository,
    private val catalogRepository: CatalogRepository,
    private val userDatabase: UserDatabase,
    private val smbWatchClient: SmbWatchClient,
    private val torrentEngine: TorrentEngine,
    private val torrentStorageManager: TorrentStorageManager,
    private val adapterProvider: (TorrentClientType) -> TorrentClientAdapter?,
) {
    suspend fun findCandidatesForRemoteBook(
        remote: RemoteServerBook,
        targetProfile: ManagedServerProfile,
        maxVerifyCount: Int = 5,
    ): List<TorrentLinkCandidate> {
        val rawCandidates = collectCatalogCandidates(remote)
        if (rawCandidates.isEmpty()) return emptyList()
        return rankAndVerifyCatalogBooks(
            remote = remote,
            rawCandidates = rawCandidates,
            targetProfile = targetProfile,
            maxVerifyCount = maxVerifyCount,
            manualMode = false,
        )
    }

    suspend fun searchAndVerifyManualCandidates(
        remote: RemoteServerBook,
        userQuery: String,
        targetProfile: ManagedServerProfile,
        maxVerifyCount: Int = 6,
    ): List<TorrentLinkCandidate> {
        val clean = userQuery.trim()
        if (clean.isEmpty()) return emptyList()
        val res = catalogRepository.searchBooks(
            query = clean,
            onlyWithMagnet = true,
            sortOrder = SortOrder.SEEDERS,
            searchScope = CatalogSearchScope.ALL,
            limit = 30,
        )
        if (res.books.isEmpty()) return emptyList()
        return rankAndVerifyCatalogBooks(
            remote = remote,
            rawCandidates = res.books,
            targetProfile = targetProfile,
            maxVerifyCount = maxVerifyCount,
            manualMode = true,
        )
    }

    private suspend fun rankAndVerifyCatalogBooks(
        remote: RemoteServerBook,
        rawCandidates: List<CatalogBook>,
        targetProfile: ManagedServerProfile,
        maxVerifyCount: Int,
        manualMode: Boolean,
    ): List<TorrentLinkCandidate> {
        val smbSubRoot = SmbWatchConfig.parsePath(targetProfile.smbShareUnc)?.third.orEmpty()
        val performerHint = extractPerformerHint(remote)
        val rankedRaw = rawCandidates.map { book ->
            val hint = listOfNotNull(
                remote.relativePath.takeIf { it.isNotBlank() },
                remote.name.takeIf { it.isNotBlank() },
                remote.matchedTitle?.takeIf { it.isNotBlank() },
            ).joinToString(" ")
            val tScore = maxOf(
                BookFolderMatcher.scoreBookAgainstFolder(book.title, book.author, remote.name, hint),
                BookFolderMatcher.scoreBookAgainstFolder(
                    book.title,
                    book.author,
                    remote.matchedTitle ?: remote.name,
                    hint,
                ),
            )
            val perfMatched = hasPerformerMatch(book.performer, remote, performerHint)
            val catalogSizeBytes = parseApproxCatalogSizeBytes(book.size)
            val approxSizeBonus = computeApproxSizeScore(remote.totalSizeBytes, catalogSizeBytes)
            val seederBonus = (book.seeders.coerceAtMost(50).toDouble() / 50.0) * 0.12
            val preScore = if (manualMode) {
                approxSizeBonus * 0.58 + tScore * 0.25 + (if (perfMatched) 0.12 else 0.0) + seederBonus
            } else {
                tScore * 0.55 +
                    approxSizeBonus * 0.30 +
                    (if (perfMatched) 0.15 else 0.0) +
                    (if (book.topicId == remote.matchedTopicId) 0.10 else 0.0)
            }
            Triple(book, tScore, preScore to perfMatched)
        }.sortedByDescending { it.third.first }

        val toVerify = rankedRaw.take(maxVerifyCount.coerceIn(1, 8))
        val verifiedCandidates = ArrayList<TorrentLinkCandidate>(toVerify.size)
        for ((book, textScore, pair) in toVerify) {
            val perfMatched = pair.second
            val magnet = book.magnetUrl?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val structure = torrentEngine.resolveTorrentStructure(
                magnet = magnet,
                infoHashHint = null,
                requireTorrentBytes = targetProfile.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION ||
                    targetProfile.sendAsTorrentFile,
                timeoutSec = 18,
            ).getOrNull()

            if (structure != null) {
                val stats = evaluateCandidateFiles(remote.files, structure.files)
                val topFolder = BookToServerUploader.detectTopFolder(structure.files)
                val cleanCatalogName = listOf(book.author.trim(), book.title.trim())
                    .filter { it.isNotEmpty() }
                    .joinToString(" - ")
                val folderPlan = computeTargetSavePathForRemote(
                    profile = targetProfile,
                    remoteRelativePath = remote.relativePath,
                    remoteIsDirectory = remote.isDirectory,
                    remoteName = remote.name,
                    smbSubRoot = smbSubRoot,
                    torrentTopFolder = topFolder,
                    remoteFiles = remote.files,
                    torrentFiles = structure.files,
                    suggestedCatalogName = cleanCatalogName,
                )
                val ratio = stats.sizeMatchRatio.toDouble()
                val byteDelta = if (remote.totalSizeBytes > 0L && stats.torrentAudioBytes > 0L) {
                    1.0 - (abs(remote.totalSizeBytes - stats.torrentAudioBytes).toDouble() /
                        maxOf(remote.totalSizeBytes, stats.torrentAudioBytes).toDouble())
                } else {
                    0.0
                }
                val totalScore = (ratio * 0.62) + (byteDelta * 0.18) + (textScore * 0.12) + (if (perfMatched) 0.08 else 0.0)
                val confidence = when {
                    stats.matchedAudioCount > 0 &&
                        stats.matchedAudioCount == remote.files.size &&
                        stats.sizeMatchRatio >= 0.90f -> TorrentLinkMatchConfidence.EXACT
                    stats.sizeMatchRatio >= 0.70f ||
                        (stats.matchedAudioCount >= 1 && textScore >= 0.55 && byteDelta >= 0.85) ->
                        TorrentLinkMatchConfidence.LIKELY
                    else -> TorrentLinkMatchConfidence.WEAK
                }
                val summary = buildSummaryLine(stats, perfMatched, confidence, folderPlan)
                verifiedCandidates += TorrentLinkCandidate(
                    catalogBook = book,
                    structure = structure,
                    stats = stats,
                    textScore = textScore,
                    performerMatched = perfMatched,
                    totalScore = totalScore,
                    confidence = confidence,
                    folderPlan = folderPlan,
                    reasonSummary = summary,
                )
            } else {
                val stats = TorrentLinkFileMatchStats(
                    matchedAudioCount = 0,
                    remoteAudioCount = remote.files.size,
                    torrentAudioCount = 0,
                    matchedAudioBytes = 0L,
                    remoteTotalBytes = remote.totalSizeBytes,
                    torrentAudioBytes = parseApproxCatalogSizeBytes(book.size) ?: 0L,
                )
                verifiedCandidates += TorrentLinkCandidate(
                    catalogBook = book,
                    structure = null,
                    stats = stats,
                    textScore = textScore,
                    performerMatched = perfMatched,
                    totalScore = textScore * 0.4,
                    confidence = TorrentLinkMatchConfidence.WEAK,
                    folderPlan = null,
                    reasonSummary = "Метаданные торрента недоступны (проверьте сеть/DHT)",
                )
            }
        }
        return verifiedCandidates.sortedByDescending { it.totalScore }
    }

    suspend fun linkRemoteBookToCandidate(
        remote: RemoteServerBook,
        candidate: TorrentLinkCandidate,
        profile: ManagedServerProfile,
        renameFolderOnSmb: Boolean = false,
    ): Result<ManagedTorrentTaskRecord> {
        val adapter = adapterProvider(profile.clientType)
            ?: return Result.failure(IllegalStateException("Адаптер ${profile.clientType.titleRu} не поддерживается"))
        val structure = candidate.structure
            ?: return Result.failure(IllegalStateException("Не удалось получить .torrent-метаданные выбранной раздачи"))
        val initialPlan = candidate.folderPlan
            ?: return Result.failure(IllegalStateException("Не удалось вычислить путь на сервере"))

        var effectiveRemote = remote
        var folderPlan = initialPlan

        if (renameFolderOnSmb && remote.isDirectory) {
            val newLeaf = folderPlan.suggestedRenameName?.trim()?.takeIf { it.isNotEmpty() }
                ?: return Result.failure(IllegalStateException("Не определено новое имя папки"))
            if (!newLeaf.equals(folderPlan.remoteLeafFolder, ignoreCase = true)) {
                val smbCfg = resolveSmbConfigForLink(remote, profile)
                    ?: return Result.failure(IllegalStateException("SMB-доступ для переименования папки не настроен"))
                val cfgSub = smbCfg.subPath.trim('\\', '/').replace('/', '\\')
                val profileSub = SmbWatchConfig.parsePath(profile.smbShareUnc)?.third?.trim('\\', '/')?.replace('/', '\\').orEmpty()
                val bookRelFromShare = if (cfgSub.isNotEmpty() && !folderPlan.actualDiskBookRel.startsWith("$cfgSub\\", ignoreCase = true)) {
                    listOf(cfgSub, folderPlan.actualDiskBookRel).filter { it.isNotEmpty() }.joinToString("\\")
                } else {
                    folderPlan.actualDiskBookRel
                }
                val parentShareRel = bookRelFromShare.substringBeforeLast('\\', "")
                val newShareRel = listOf(parentShareRel, newLeaf).filter { it.isNotEmpty() }.joinToString("\\")
                val renameRes = smbWatchClient.renameDirectory(smbCfg, bookRelFromShare, newShareRel)
                if (renameRes.isFailure) {
                    return Result.failure(renameRes.exceptionOrNull() ?: IllegalStateException("Не удалось переименовать папку на SMB"))
                }
                val newFiles = remote.files.map { f ->
                    val fNorm = f.relativePath.replace('/', '\\').trim('\\')
                    val replaced = if (fNorm.startsWith("$bookRelFromShare\\", ignoreCase = true)) {
                        newShareRel + fNorm.substring(bookRelFromShare.length)
                    } else {
                        fNorm
                    }
                    f.copy(relativePath = replaced)
                }
                effectiveRemote = remote.copy(
                    name = newLeaf,
                    relativePath = newShareRel,
                    files = newFiles,
                )
                folderPlan = computeTargetSavePathForRemote(
                    profile = profile,
                    remoteRelativePath = effectiveRemote.relativePath,
                    remoteIsDirectory = effectiveRemote.isDirectory,
                    remoteName = effectiveRemote.name,
                    smbSubRoot = profileSub,
                    torrentTopFolder = folderPlan.torrentTopFolder,
                    remoteFiles = effectiveRemote.files,
                    torrentFiles = structure.files,
                    suggestedCatalogName = newLeaf,
                )
                userDatabase.migrateBookProgressToServer(
                    oldBookIds = listOfNotNull(
                        remote.matchedTopicId,
                        remote.sourceId?.let { "smb:$it:${remote.relativePath}" },
                        "smb:${remote.relativePath}",
                    ).distinct(),
                    oldFolderPath = remote.relativePath,
                    newBookId = remote.sourceId?.let { "smb:$it:${effectiveRemote.relativePath}" }
                        ?: "smb:${effectiveRemote.relativePath}",
                    newFolderPath = effectiveRemote.relativePath,
                    title = candidate.catalogBook.title.ifBlank { newLeaf },
                    author = candidate.catalogBook.author,
                    fallbackChapterIndex = 0,
                    fallbackPositionMs = 0L,
                    fallbackTotalChapters = effectiveRemote.files.size,
                )
            }
        }

        if (folderPlan.targetSavePath.isBlank()) {
            return Result.failure(IllegalStateException("Укажите корневую папку библиотеки в настройках сервера «${profile.name}»"))
        }
        if (folderPlan.needsFolderRename && !folderPlan.supportsAutoRename) {
            return Result.failure(
                IllegalStateException(
                    "На Synology имя папки на диске («${folderPlan.remoteLeafFolder}») отличается от имени в торренте («${folderPlan.torrentTopFolder}»)",
                ),
            )
        }

        val apiPassword = settingsRepository.getManagedServerApiPassword(profile.id)
        val magnet = candidate.catalogBook.magnetUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: return Result.failure(IllegalStateException("У раздачи отсутствует magnet-ссылка"))

        val hashHintLower = structure.infoHash.trim().lowercase()
        val existingLive = if (hashHintLower.isNotEmpty()) {
            adapter.listTasks(profile, apiPassword, setOf(hashHintLower)).getOrNull()?.firstOrNull()
        } else {
            null
        }

        val shouldPauseBeforeRename = folderPlan.needsFolderRename &&
            folderPlan.supportsAutoRename &&
            adapter is QBittorrentAdapter &&
            existingLive == null

        var finalHash = existingLive?.infoHash?.ifBlank { hashHintLower }?.lowercase() ?: hashHintLower
        var remoteTaskId = existingLive?.remoteTaskId.orEmpty()

        if (existingLive != null) {
            if (existingLive.progress < 0.999f && adapter is QBittorrentAdapter && finalHash.isNotBlank()) {
                adapter.recheckTask(profile, apiPassword, finalHash)
            }
        } else {
            val addRes = adapter.addTorrent(
                AddTorrentRequest(
                    profile = profile,
                    apiPassword = apiPassword,
                    magnetUrl = magnet,
                    torrentBytes = structure.torrentBytes,
                    torrentFileName = "${candidate.catalogBook.topicId}.torrent",
                    infoHashHint = hashHintLower.ifBlank { null },
                    targetSavePath = folderPlan.targetSavePath,
                    category = profile.category,
                    paused = shouldPauseBeforeRename,
                ),
            )
            if (addRes.isFailure) {
                return Result.failure(addRes.exceptionOrNull() ?: IllegalStateException("Не удалось добавить раздачу на сервер"))
            }
            val receipt = addRes.getOrThrow()
            finalHash = receipt.infoHash.ifBlank { hashHintLower }.lowercase()
            remoteTaskId = receipt.remoteTaskId

            if (shouldPauseBeforeRename && adapter is QBittorrentAdapter && !folderPlan.torrentTopFolder.isNullOrBlank()) {
                // Wait briefly until qBittorrent registers the added torrent while paused before renaming root folder
                for (w in 0 until 6) {
                    val reg = adapter.listTasks(profile, apiPassword, setOf(finalHash)).getOrNull()?.firstOrNull()
                    if (reg != null) break
                    delay(350)
                }
                val renameRes = adapter.renameFolder(
                    profile = profile,
                    apiPassword = apiPassword,
                    hash = finalHash,
                    oldPath = folderPlan.torrentTopFolder,
                    newPath = folderPlan.remoteLeafFolder,
                )
                if (renameRes.isFailure) {
                    return Result.failure(
                        IllegalStateException(
                            "Не удалось сопоставить папку в qBittorrent («${folderPlan.torrentTopFolder}» → «${folderPlan.remoteLeafFolder}»): раздача оставлена на паузе, чтобы не началось скачивание",
                            renameRes.exceptionOrNull(),
                        ),
                    )
                }
                adapter.recheckTask(profile, apiPassword, finalHash)
                delay(400)
                adapter.resumeTask(profile, apiPassword, finalHash)
            } else if (adapter is QBittorrentAdapter && receipt.alreadyExisted && finalHash.isNotBlank()) {
                val cur = adapter.listTasks(profile, apiPassword, setOf(finalHash)).getOrNull()?.firstOrNull()
                if (cur == null || cur.progress < 0.999f) {
                    adapter.recheckTask(profile, apiPassword, finalHash)
                }
            }
        }

        var status = ManagedTaskStatus.DOWNLOADING
        val lookupKeys = buildSet {
            if (remoteTaskId.isNotBlank()) add(remoteTaskId)
            if (finalHash.isNotBlank()) add(finalHash)
        }
        if (lookupKeys.isNotEmpty()) {
            for (attempt in 0 until 8) {
                delay(500)
                val info = adapter.listTasks(profile, apiPassword, lookupKeys).getOrNull()?.firstOrNull()
                if (info != null) {
                    if (info.remoteTaskId.isNotBlank()) remoteTaskId = info.remoteTaskId
                    if (info.infoHash.isNotBlank()) finalHash = info.infoHash.lowercase()
                    status = info.status
                    if (info.progress >= 0.999f ||
                        status == ManagedTaskStatus.SEEDING ||
                        status == ManagedTaskStatus.COMPLETED
                    ) {
                        break
                    }
                }
            }
        }

        val existing = userDatabase.getManagedTasks().firstOrNull {
            it.serverId == profile.id && (
                it.topicId == candidate.catalogBook.topicId ||
                    (finalHash.isNotBlank() && it.infoHash.equals(finalHash, ignoreCase = true))
                )
        }
        val settings = settingsRepository.getSnapshot()
        val metadata = MetadataResolver.resolve(
            book = candidate.catalogBook,
            rawFields = runCatching { catalogRepository.getRawFieldsById(candidate.catalogBook.topicId) }.getOrNull(),
            stripAuthorPrefixFromTitle = settings.missingValuePolicy.stripAuthorPrefixFromTitle,
        )
        val now = System.currentTimeMillis()
        val record = ManagedTorrentTaskRecord(
            taskUid = existing?.taskUid ?: UUID.randomUUID().toString(),
            topicId = candidate.catalogBook.topicId,
            serverId = profile.id,
            clientType = profile.clientType,
            remoteTaskId = remoteTaskId,
            infoHash = finalHash,
            title = metadata.title.ifBlank { candidate.catalogBook.title },
            author = metadata.author.ifBlank { candidate.catalogBook.author },
            genre = metadata.genre,
            bookType = metadata.bookType,
            coverUrl = candidate.catalogBook.coverUrl,
            magnetUrl = magnet,
            templateId = profile.audioTemplateId ?: settings.defaultAudioTemplateId,
            relativePath = folderPlan.smbBookRelativePath,
            targetSavePath = folderPlan.targetSavePath,
            smbRelativePath = folderPlan.smbBookRelativePath,
            totalBytes = candidate.stats.torrentAudioBytes.takeIf { it > 0L } ?: remote.totalSizeBytes,
            downloadedBytes = candidate.stats.torrentAudioBytes.takeIf { it > 0L } ?: remote.totalSizeBytes,
            progress = 1f,
            status = status,
            isDispatched = true,
            createdAtMs = existing?.createdAtMs ?: now,
            completedAtMs = now,
            updatedAtMs = now,
        )
        userDatabase.upsertManagedTask(record)
        torrentStorageManager.reloadTasksFromDb()
        val cleanRemoteName = PathSanitizer.sanitizeSegment(effectiveRemote.name, maxLength = 120)
        AppDebugLog.i(
            TAG,
            "Linked SMB '$cleanRemoteName' -> topic=${candidate.catalogBook.topicId} on ${profile.name}: status=$status, save='${folderPlan.targetSavePath}'",
        )
        return Result.success(record)
    }

    private suspend fun resolveSmbConfigForLink(
        remote: RemoteServerBook,
        profile: ManagedServerProfile,
    ): SmbWatchConfig? {
        if (!remote.sourceId.isNullOrBlank()) {
            settingsRepository.resolveSmbConfigBySourceId(remote.sourceId)?.let { return it }
        }
        val parsed = SmbWatchConfig.parsePath(profile.smbShareUnc)
        if (parsed != null) {
            val smbPwd = settingsRepository.getManagedServerSmbPassword(profile.id)
            return SmbWatchConfig(
                host = parsed.first,
                share = parsed.second,
                subPath = parsed.third,
                username = profile.smbUsername.ifBlank { profile.username }.trim(),
                password = smbPwd,
                domain = profile.smbDomain.trim(),
                anonymous = profile.smbAnonymous,
            )
        }
        return settingsRepository.resolveEffectiveCompletedSmbConfig()
    }

    private suspend fun collectCatalogCandidates(remote: RemoteServerBook): List<CatalogBook> {
        val out = LinkedHashMap<String, CatalogBook>()
        remote.matchedTopicId?.takeIf { it.isNotBlank() }?.let { tid ->
            catalogRepository.getBookById(tid)?.let { out[it.topicId] = it }
        }
        for (query in buildSearchQueries(remote)) {
            if (query.isBlank()) continue
            val res = catalogRepository.searchBooks(
                query = query,
                onlyWithMagnet = true,
                sortOrder = SortOrder.SEEDERS,
                searchScope = CatalogSearchScope.ALL,
                limit = 25,
            )
            for (book in res.books) {
                out.putIfAbsent(book.topicId, book)
            }
            if (out.size >= 30) break
        }
        return out.values.toList()
    }

    private fun buildSummaryLine(
        stats: TorrentLinkFileMatchStats,
        performerMatched: Boolean,
        confidence: TorrentLinkMatchConfidence,
        plan: TorrentLinkFolderPlan?,
    ): String {
        val parts = ArrayList<String>(4)
        parts += if (stats.torrentAudioCount > 0) {
            "файлы: ${stats.matchedAudioCount}/${stats.remoteAudioCount} (в раздаче ${stats.torrentAudioCount})"
        } else {
            confidence.labelRu
        }
        if (performerMatched) parts += "чтец совпал"
        if (plan?.needsFolderRename == true && !plan.supportsAutoRename) {
            parts += "имя папки отличается"
        }
        return parts.joinToString(" • ")
    }

    companion object {
        private const val TAG = "RuBooksTorrentLink"

        fun isLinkedToManagedTasks(
            remote: RemoteServerBook,
            tasks: List<ManagedTorrentTaskRecord>,
            activeServerId: String?,
            liveTasks: List<ManagedRemoteTaskInfo> = emptyList(),
            activeProfile: ManagedServerProfile? = null,
        ): Boolean {
            val normRemoteRel = remote.relativePath.replace('/', '\\').trim('\\')
            val smbSub = activeProfile?.smbShareUnc
                ?.takeIf { it.isNotBlank() }
                ?.let { SmbWatchConfig.parsePath(it)?.third }
                ?.replace('/', '\\')
                ?.trim('\\')
                .orEmpty()
            val cleanRemoteFromSub = stripPrefixPath(normRemoteRel, smbSub)
            val normRemoteName = normalizeCompareTitle(remote.name)

            val targetTasks = if (!activeServerId.isNullOrBlank()) {
                tasks.filter { it.isDispatched && it.serverId == activeServerId }
            } else {
                tasks.filter { it.isDispatched }
            }
            val matchedInDb = targetTasks.any { t ->
                val byTopic = !remote.matchedTopicId.isNullOrBlank() && t.topicId == remote.matchedTopicId
                val normTaskRel = t.smbRelativePath.replace('/', '\\').trim('\\')
                val byPath = cleanRemoteFromSub.isNotEmpty() && normTaskRel.isNotEmpty() && pathsOverlap(cleanRemoteFromSub, normTaskRel)
                byTopic || byPath
            }
            if (matchedInDb) return true

            if (liveTasks.isEmpty()) return false
            val libRoot = activeProfile?.libraryRootPath
                ?.replace('/', '\\')
                ?.trim('\\')
                .orEmpty()
            val smbUncRoot = activeProfile?.smbShareUnc
                ?.replace('/', '\\')
                ?.trim('\\')
                .orEmpty()

            return liveTasks.any { live ->
                val rawContent = live.contentPath.replace('/', '\\').trim('\\')
                val rawSaveTitle = listOf(
                    live.savePath.replace('/', '\\').trim('\\'),
                    live.title.replace('/', '\\').trim('\\'),
                ).filter { it.isNotEmpty() }.joinToString("\\")

                val contentRel = stripAnyPrefix(rawContent, listOf(libRoot, smbUncRoot, smbSub))
                val saveTitleRel = stripAnyPrefix(rawSaveTitle, listOf(libRoot, smbUncRoot, smbSub))

                val pathHit = (contentRel.isNotEmpty() && pathsOverlap(cleanRemoteFromSub, contentRel)) ||
                    (saveTitleRel.isNotEmpty() && pathsOverlap(cleanRemoteFromSub, saveTitleRel))
                if (pathHit) return@any true

                val normLiveTitle = normalizeCompareTitle(live.title)
                val normContentLeaf = normalizeCompareTitle(contentRel.substringAfterLast('\\'))
                val titleHit = normRemoteName.length >= 4 &&
                    (normLiveTitle == normRemoteName || normContentLeaf == normRemoteName)
                if (!titleHit) return@any false

                val sizeTolerance = maxOf(5_242_880L, (remote.totalSizeBytes * 0.08).toLong())
                remote.totalSizeBytes <= 0L ||
                    live.totalBytes <= 0L ||
                    abs(live.totalBytes - remote.totalSizeBytes) <= sizeTolerance
            }
        }

        private fun stripPrefixPath(path: String, prefix: String): String {
            if (prefix.isEmpty()) return path
            return when {
                path.equals(prefix, ignoreCase = true) -> ""
                path.startsWith("$prefix\\", ignoreCase = true) -> path.substring(prefix.length + 1)
                else -> path
            }
        }

        private fun stripAnyPrefix(path: String, prefixes: List<String>): String {
            var cur = path
            for (p in prefixes.filter { it.isNotEmpty() }.sortedByDescending { it.length }) {
                val stripped = stripPrefixPath(cur, p)
                if (stripped != cur) {
                    cur = stripped
                    break
                }
            }
            return cur
        }

        private fun pathsOverlap(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            return a.equals(b, ignoreCase = true) ||
                a.endsWith("\\$b", ignoreCase = true) ||
                b.endsWith("\\$a", ignoreCase = true)
        }

        private fun normalizeCompareTitle(raw: String): String = raw
            .replace('ё', 'е')
            .replace('Ё', 'Е')
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase()

        internal fun buildSearchQueries(remote: RemoteServerBook): List<String> {
            val queries = LinkedHashSet<String>()
            val cleanTitle = cleanQueryText(remote.matchedTitle ?: "")
            val cleanAuthor = cleanQueryText(remote.matchedAuthor ?: "")
            val cleanName = cleanQueryText(remote.name)
            val nestedName = remote.files.firstOrNull()?.relativePath
                ?.replace('/', '\\')
                ?.substringBeforeLast('\\', "")
                ?.substringAfterLast('\\', "")
                ?.let(::cleanQueryText)
                .orEmpty()

            if (cleanAuthor.isNotBlank() && cleanTitle.isNotBlank()) {
                queries += "$cleanAuthor $cleanTitle"
            }
            if (cleanTitle.isNotBlank()) queries += cleanTitle
            if (cleanName.isNotBlank()) queries += cleanName
            if (nestedName.isNotBlank() && nestedName != cleanName) queries += nestedName

            // Broad fallback with first 3 significant tokens of remote folder name
            val tokens = cleanName.split(' ').filter { it.length >= 3 }.take(3)
            if (tokens.size >= 2) {
                queries += tokens.joinToString(" ")
            }
            return queries.toList()
        }

        private fun cleanQueryText(raw: String): String = raw
            .replace(Regex("\\[[^\\]]*]"), " ")
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("[._/#—–-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        internal fun extractPerformerHint(remote: RemoteServerBook): String {
            val combined = "${remote.name} ${remote.relativePath}"
            val bracket = Regex("\\[([^\\]]+)]").find(combined)?.groupValues?.get(1).orEmpty()
            return bracket.split(',').firstOrNull()?.trim().orEmpty()
        }

        internal fun hasPerformerMatch(
            catalogPerformer: String,
            remote: RemoteServerBook,
            performerHint: String,
        ): Boolean {
            if (catalogPerformer.isBlank()) return false
            val pTokens = BookFolderMatcher.tokenize(catalogPerformer)
            if (pTokens.isEmpty()) return false
            val hay = "${remote.matchedPerformer.orEmpty()} ${remote.name} ${remote.relativePath} $performerHint"
                .lowercase()
                .replace('ё', 'е')
            val hits = pTokens.count { it.length >= 3 && hay.contains(it) }
            return hits >= minOf(pTokens.size, 2).coerceAtLeast(1)
        }

        internal fun evaluateCandidateFiles(
            remoteFiles: List<RemoteServerAudioFile>,
            torrentFiles: List<ParsedTorrentFileEntry>,
        ): TorrentLinkFileMatchStats {
            val torrentAudio = torrentFiles.filter { entry ->
                val leaf = entry.relativePath.replace('\\', '/').substringAfterLast('/')
                AudioFileFormats.isAudioFile(leaf)
            }
            val remoteSizes = HashMap<Long, Int>()
            for (rf in remoteFiles) {
                if (rf.sizeBytes > 0L) {
                    remoteSizes[rf.sizeBytes] = (remoteSizes[rf.sizeBytes] ?: 0) + 1
                }
            }
            var matchedCount = 0
            var matchedBytes = 0L
            for (tf in torrentAudio) {
                val sz = tf.sizeBytes
                val left = remoteSizes[sz] ?: 0
                if (left > 0) {
                    remoteSizes[sz] = left - 1
                    matchedCount++
                    matchedBytes += sz
                }
            }
            return TorrentLinkFileMatchStats(
                matchedAudioCount = matchedCount,
                remoteAudioCount = remoteFiles.size,
                torrentAudioCount = torrentAudio.size,
                matchedAudioBytes = matchedBytes,
                remoteTotalBytes = remoteFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) },
                torrentAudioBytes = torrentAudio.sumOf { it.sizeBytes.coerceAtLeast(0L) },
            )
        }

        internal fun parseApproxCatalogSizeBytes(sizeText: String): Long? {
            val clean = sizeText.trim().replace(',', '.')
            val num = Regex("([0-9]+(?:\\.[0-9]+)?)").find(clean)?.groupValues?.get(1)?.toDoubleOrNull() ?: return null
            val upper = clean.uppercase()
            val mult = when {
                "TB" in upper || "ТБ" in upper -> 1099511627776.0
                "GB" in upper || "ГБ" in upper -> 1073741824.0
                "MB" in upper || "МБ" in upper -> 1048576.0
                "KB" in upper || "КБ" in upper -> 1024.0
                else -> 1.0
            }
            return (num * mult).toLong().takeIf { it > 0L }
        }

        private fun computeApproxSizeScore(remoteBytes: Long, catalogBytes: Long?): Double {
            if (remoteBytes <= 0L || catalogBytes == null || catalogBytes <= 0L) return 0.0
            val maxB = maxOf(remoteBytes, catalogBytes).toDouble()
            val diffRatio = abs(remoteBytes - catalogBytes).toDouble() / maxB
            return (1.0 - diffRatio * 2.5).coerceIn(0.0, 1.0)
        }

        internal fun computeTargetSavePathForRemote(
            profile: ManagedServerProfile,
            remoteRelativePath: String,
            remoteIsDirectory: Boolean,
            remoteName: String,
            smbSubRoot: String,
            torrentTopFolder: String?,
            remoteFiles: List<RemoteServerAudioFile> = emptyList(),
            torrentFiles: List<ParsedTorrentFileEntry> = emptyList(),
            suggestedCatalogName: String? = null,
        ): TorrentLinkFolderPlan {
            val sep = if (profile.clientType == TorrentClientType.QBITTORRENT) "\\" else "/"
            val rootClean = profile.libraryRootPath.trim()
                .replace('\\', '/')
                .replace("/", sep)
                .trimEnd('\\', '/')

            val subNorm = smbSubRoot.trim('\\', '/').replace('/', '\\')
            val fullNorm = remoteRelativePath.trim('\\', '/').replace('/', '\\')
            val strippedFromSub = stripPrefixPath(fullNorm, subNorm)

            val suggestedRename = if (!remoteIsDirectory) {
                null
            } else if (!torrentTopFolder.isNullOrBlank()) {
                PathSanitizer.sanitizeSegment(torrentTopFolder, maxLength = 120)
            } else if (!suggestedCatalogName.isNullOrBlank()) {
                PathSanitizer.sanitizeSegment(suggestedCatalogName, maxLength = 120)
            } else {
                null
            }?.takeIf { it.isNotBlank() }

            // 1. Exact suffix alignment between on-disk SMB audio file path and .torrent entry path
            if (remoteFiles.isNotEmpty() && torrentFiles.isNotEmpty()) {
                val torrentAudio = torrentFiles.filter { entry ->
                    val leaf = entry.relativePath.replace('\\', '/').substringAfterLast('/')
                    AudioFileFormats.isAudioFile(leaf)
                }
                for (rf in remoteFiles) {
                    val rfRel = stripPrefixPath(rf.relativePath.trim('\\', '/').replace('/', '\\'), subNorm)
                    val matchedEntry = torrentAudio.firstOrNull { tf ->
                        tf.sizeBytes == rf.sizeBytes &&
                            rfRel.endsWith("\\${tf.relativePath.replace('/', '\\').trim('\\')}", ignoreCase = true)
                    } ?: torrentAudio.firstOrNull { tf ->
                        tf.sizeBytes == rf.sizeBytes &&
                            rfRel.equals(tf.relativePath.replace('/', '\\').trim('\\'), ignoreCase = true)
                    }
                    if (matchedEntry != null) {
                        val entryNorm = matchedEntry.relativePath.replace('/', '\\').trim('\\')
                        val exactSaveRel = rfRel.dropLast(entryNorm.length).trim('\\', '/')
                        val cleanChosen = exactSaveRel.replace("\\", sep)
                        val savePath = when {
                            rootClean.isEmpty() -> ""
                            cleanChosen.isEmpty() -> rootClean
                            else -> "$rootClean$sep$cleanChosen"
                        }
                        val bookRel = if (torrentTopFolder != null) {
                            listOf(exactSaveRel, torrentTopFolder).filter { it.isNotEmpty() }.joinToString("\\")
                        } else {
                            exactSaveRel
                        }
                        val leaf = bookRel.substringAfterLast('\\', remoteName)
                        return TorrentLinkFolderPlan(
                            targetSavePath = savePath,
                            smbBookRelativePath = bookRel,
                            needsFolderRename = false,
                            supportsAutoRename = false,
                            torrentTopFolder = torrentTopFolder,
                            remoteLeafFolder = leaf,
                            actualDiskBookRel = bookRel,
                            suggestedRenameName = suggestedRename?.takeUnless { it.equals(leaf, ignoreCase = true) },
                        )
                    }
                }
                // 1b. Check suffix alignment inside topFolder when disk folder name differs from torrentTopFolder
                if (torrentTopFolder != null) {
                    for (rf in remoteFiles) {
                        val rfRel = stripPrefixPath(rf.relativePath.trim('\\', '/').replace('/', '\\'), subNorm)
                        val matchedEntry = torrentAudio.firstOrNull { tf ->
                            val tfNorm = tf.relativePath.replace('/', '\\').trim('\\')
                            val insideTop = tfNorm.substringAfter('\\', "")
                            tf.sizeBytes == rf.sizeBytes &&
                                insideTop.isNotEmpty() &&
                                rfRel.endsWith("\\$insideTop", ignoreCase = true)
                        }
                        if (matchedEntry != null) {
                            val insideTop = matchedEntry.relativePath.replace('/', '\\').trim('\\').substringAfter('\\')
                            val bookDirRel = rfRel.dropLast(insideTop.length).trim('\\', '/')
                            val parentDirRel = bookDirRel.substringBeforeLast('\\', "")
                            val leafFolder = bookDirRel.substringAfterLast('\\', remoteName)
                            val needsRename = !torrentTopFolder.equals(leafFolder, ignoreCase = true)
                            val supportsRename = needsRename && profile.clientType == TorrentClientType.QBITTORRENT
                            val cleanChosen = parentDirRel.trim('\\', '/').replace("\\", sep)
                            val savePath = when {
                                rootClean.isEmpty() -> ""
                                cleanChosen.isEmpty() -> rootClean
                                else -> "$rootClean$sep$cleanChosen"
                            }
                            return TorrentLinkFolderPlan(
                                targetSavePath = savePath,
                                smbBookRelativePath = bookDirRel,
                                needsFolderRename = needsRename,
                                supportsAutoRename = supportsRename,
                                torrentTopFolder = torrentTopFolder,
                                remoteLeafFolder = leafFolder,
                                actualDiskBookRel = bookDirRel,
                                suggestedRenameName = suggestedRename?.takeUnless { it.equals(leafFolder, ignoreCase = true) },
                            )
                        }
                    }
                }
            }

            // 2. Fallback based on book directory path
            val bookDirRel = if (remoteIsDirectory) {
                strippedFromSub
            } else {
                strippedFromSub.substringBeforeLast('\\', "")
            }
            val parentDirRel = bookDirRel.substringBeforeLast('\\', "")
            val remoteLeaf = bookDirRel.substringAfterLast('\\', remoteName)

            val needsRename = remoteIsDirectory &&
                !torrentTopFolder.isNullOrBlank() &&
                !torrentTopFolder.equals(remoteLeaf, ignoreCase = true)
            val supportsRename = needsRename && profile.clientType == TorrentClientType.QBITTORRENT

            val chosenRel = when {
                !remoteIsDirectory -> bookDirRel
                torrentTopFolder != null -> parentDirRel
                else -> bookDirRel
            }
            val cleanChosen = chosenRel.trim('\\', '/').replace("\\", sep)
            val savePath = when {
                rootClean.isEmpty() -> ""
                cleanChosen.isEmpty() -> rootClean
                else -> "$rootClean$sep$cleanChosen"
            }

            return TorrentLinkFolderPlan(
                targetSavePath = savePath,
                smbBookRelativePath = bookDirRel,
                needsFolderRename = needsRename,
                supportsAutoRename = supportsRename,
                torrentTopFolder = torrentTopFolder,
                remoteLeafFolder = remoteLeaf,
                actualDiskBookRel = bookDirRel,
                suggestedRenameName = suggestedRename?.takeUnless { it.equals(remoteLeaf, ignoreCase = true) },
            )
        }
    }
}
