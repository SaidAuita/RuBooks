package com.rubooks.app.data.model

import com.rubooks.app.data.library.SavedSeederCheck
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class SortOrder(val label: String) {
    SEEDERS("По сидам"),
    RECENT("По дате раздачи"),
    PERFORMER("По чтецу"),
    TITLE("По названию"),
}

enum class CatalogSearchScope(val label: String) {
    ALL("Везде"),
    PERFORMER("Чтец"),
    AUTHOR("Автор"),
    TITLE("Название"),
}

data class CatalogSearchResult(
    val books: List<CatalogBook>,
    val totalCount: Int,
)

data class CoversDbKey(val topicId: String)

data class SmbCoverKey(
    val relativePath: String,
    val sourceId: String? = null,
)

data class CatalogBook(
    val topicId: String,
    val title: String,
    val author: String,
    val category: String,
    val size: String,
    val seeders: Int,
    val leechers: Int,
    val magnetUrl: String?,
    val torrentUrl: String?,
    val coverUrl: String?,
    val localCoverFile: File? = null,
    val hasCoversDbEntry: Boolean = false,
    val performer: String = "",
    val series: String = "",
    val genres: String = "",
    val duration: String = "",
    val bitrate: String = "",
    val audioCodec: String = "",
    val description: String = "",
    val downloadsCount: Int? = null,
    val registered: String = "",
    val releaseYear: String = "",
) {
    val coverModel: Any?
        get() = localCoverFile?.takeIf { it.exists() && it.length() > 0 }
            ?: (if (hasCoversDbEntry) CoversDbKey(topicId) else null)
            ?: coverUrl?.takeIf { it.isNotBlank() }

    val hasMagnet: Boolean
        get() = !magnetUrl.isNullOrBlank()
}

data class CatalogStats(
    val dbPath: String? = null,
    val coversDirPath: String? = null,
    val coversDbPath: String? = null,
    val totalBooks: Int = 0,
    val withMagnet: Int = 0,
    val withCoverUrl: Int = 0,
    val localCoversCount: Int = 0,
    val coversDbCount: Int = 0,
    val builtAt: String = "",
    val categories: List<String> = emptyList(),
    val lastError: String? = null,
)

data class RemoteCatalogReleaseInfo(
    val tagName: String,
    val catalogUrl: String,
    val catalogSizeBytes: Long,
    val coversUrl: String?,
    val coversSizeBytes: Long,
)

data class CatalogDownloadState(
    val isDownloading: Boolean = false,
    val isCheckingUpdate: Boolean = false,
    val stageLabel: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val availableRelease: RemoteCatalogReleaseInfo? = null,
    val hasCatalogUpdate: Boolean = false,
    val hasCoversUpdate: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

data class LiveSeedersResult(
    val seeders: Int,
    val leechers: Int,
    val completed: Int = 0,
    val source: String = "",
    val isChecking: Boolean = false,
    val error: String? = null,
    val isPeersOnly: Boolean = false,
    val isCappedAtAnnounceLimit: Boolean = false,
)

enum class TorrentSeedingMode(
    val title: String,
    val subtitle: String,
) {
    STOP_AFTER_DOWNLOAD(
        title = "Всегда останавливать",
        subtitle = "После скачивания книга остаётся в библиотеке, а раздача отключается для экономии трафика и батареи",
    ),
    CHARGING_AND_WIFI(
        title = "На зарядке и Wi-Fi",
        subtitle = "Раздавать готовые книги только при подключённой зарядке и по Wi-Fi",
    ),
    CHARGING_ONLY(
        title = "Только на зарядке",
        subtitle = "Раздавать готовые книги, пока устройство подключено к зарядному устройству",
    ),
    ALWAYS(
        title = "Всегда раздавать",
        subtitle = "Раздавать готовые книги без ограничений, пока приложение активно",
    ),
}

object TorrentPolicyHelper {
    fun isSeedingAllowed(
        mode: TorrentSeedingMode,
        isCharging: Boolean,
        isWifi: Boolean,
    ): Boolean = when (mode) {
        TorrentSeedingMode.STOP_AFTER_DOWNLOAD -> false
        TorrentSeedingMode.CHARGING_AND_WIFI -> isCharging && isWifi
        TorrentSeedingMode.CHARGING_ONLY -> isCharging
        TorrentSeedingMode.ALWAYS -> true
    }
}

enum class TorrentStateLabel(val title: String) {
    CHECKING("Проверка"),
    METADATA("Метаданные / поиск пиров"),
    DOWNLOADING("Скачивание"),
    SEEDING("Раздача (готово)"),
    COMPLETED("Скачано (без раздачи)"),
    PAUSED("Пауза"),
    ERROR("Ошибка"),
}

data class TorrentFileItem(
    val index: Int,
    val name: String,
    val relativePath: String,
    val absolutePath: String,
    val sizeBytes: Long,
    val downloadedBytes: Long,
    val isAudio: Boolean,
) {
    val progress: Float
        get() = if (sizeBytes > 0) (downloadedBytes.toFloat() / sizeBytes).coerceIn(0f, 1f) else 0f

    val isComplete: Boolean
        get() = sizeBytes > 0 && downloadedBytes >= sizeBytes && File(absolutePath).exists()
}

data class TorrentDownloadItem(
    val infoHash: String,
    val topicId: String?,
    val title: String,
    val author: String = "",
    val coverModel: Any? = null,
    val savePath: String,
    val state: TorrentStateLabel,
    val progress: Float,
    val downloadSpeedBytesPerSec: Long,
    val uploadSpeedBytesPerSec: Long,
    val numPeers: Int,
    val numSeeds: Int,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val files: List<TorrentFileItem> = emptyList(),
    val errorMessage: String? = null,
) {
    val audioFiles: List<TorrentFileItem>
        get() = files.filter { it.isAudio }

    val readyAudioFiles: List<TorrentFileItem>
        get() = audioFiles.filter { it.isComplete }

    val firstAudioReady: Boolean
        get() = state == TorrentStateLabel.COMPLETED || audioFiles.firstOrNull()?.isComplete == true || readyAudioFiles.isNotEmpty()
}

data class LocalChapter(
    val index: Int,
    val title: String,
    val filePath: String,
    val sizeBytes: Long,
)

data class LocalBook(
    val id: String,
    val title: String,
    val author: String,
    val performer: String = "",
    val folderPath: String,
    val coverModel: Any? = null,
    val chapters: List<LocalChapter>,
    val lastChapterIndex: Int = 0,
    val lastPositionMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val isIncompleteTorrent: Boolean = false,
) {
    val totalChapters: Int
        get() = chapters.size
}

data class SmbTestState(
    val isTesting: Boolean = false,
    val isSuccess: Boolean? = null,
    val message: String? = null,
)

enum class HomeBookStatus {
    SENT,
    READY_ON_SERVER,
    COPYING,
    COPIED_TO_PHONE,
}

data class HomeTrackedBook(
    val topicId: String,
    val title: String,
    val author: String = "",
    val coverModel: Any? = null,
    val magnetFileName: String = "",
    val status: HomeBookStatus = HomeBookStatus.SENT,
    val remotePath: String? = null,
    val remoteSizeBytes: Long = 0L,
    val remoteFilesCount: Int = 0,
    val localPath: String? = null,
    val sentAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
)

object LocalBookMatcher {
    fun findMatchForCatalogBook(
        book: CatalogBook,
        localBooks: List<LocalBook>,
        trackedLocalPath: String? = null,
    ): LocalBook? {
        localBooks.firstOrNull { it.id == book.topicId }?.let { return it }
        if (!trackedLocalPath.isNullOrBlank()) {
            localBooks.firstOrNull { it.folderPath == trackedLocalPath }?.let { return it }
        }
        val cleanTitle = book.title.trim()
        if (cleanTitle.isNotEmpty()) {
            return localBooks.firstOrNull { it.title.trim().equals(cleanTitle, ignoreCase = true) }
        }
        return null
    }
}

enum class ServerBookSortOrder(val label: String) {
    RECENT("Сначала новые"),
    NAME("По названию"),
    SIZE("По размеру"),
}

enum class LibraryBrowserMode {
    LIST,
    TREE,
}

object CatalogCategoryHelper {
    private val audioPrefixRegex = Regex("^\\[(?:аудио|audio)\\]\\s*", RegexOption.IGNORE_CASE)

    fun formatDisplayName(raw: String): String {
        val cleaned = audioPrefixRegex.replace(raw.trim(), "").trim()
        return cleaned.ifEmpty { raw.trim() }
    }
}

data class RemoteFolderNode(
    val name: String,
    val path: String,
    val bookCount: Int,
    val totalSizeBytes: Long,
    val modifiedAtMs: Long,
)

data class RemoteFolderLevel(
    val currentPath: String,
    val breadcrumbs: List<Pair<String, String>>,
    val folders: List<RemoteFolderNode>,
    val books: List<RemoteServerBook>,
)

object RemoteFolderBrowser {
    fun normalizeRel(raw: String): String =
        raw.trim().replace('/', '\\').trim('\\')

    fun stripRootPrefix(relativePath: String, rootSubPath: String): String {
        val rel = normalizeRel(relativePath)
        val root = normalizeRel(rootSubPath)
        if (root.isEmpty()) return rel
        return when {
            rel.equals(root, ignoreCase = true) -> ""
            rel.startsWith("$root\\", ignoreCase = true) -> rel.substring(root.length + 1)
            else -> rel
        }
    }

    fun buildLevel(
        books: List<RemoteServerBook>,
        rootSubPath: String,
        currentPath: String,
        sortOrder: ServerBookSortOrder,
    ): RemoteFolderLevel {
        val cleanCur = normalizeRel(currentPath)
        val curParts = if (cleanCur.isEmpty()) emptyList() else cleanCur.split('\\').filter { it.isNotEmpty() }

        val folderBuckets = linkedMapOf<String, MutableList<RemoteServerBook>>()
        val directBooks = mutableListOf<RemoteServerBook>()

        for (book in books) {
            val relFromRoot = stripRootPrefix(book.relativePath, rootSubPath)
            val segs = if (relFromRoot.isEmpty()) emptyList() else relFromRoot.split('\\').filter { it.isNotEmpty() }
            if (segs.size < curParts.size) continue
            val matchesPrefix = curParts.indices.all { idx -> segs[idx].equals(curParts[idx], ignoreCase = true) }
            if (!matchesPrefix) continue

            val rem = segs.drop(curParts.size)
            if (rem.size <= 1) {
                directBooks += book
            } else {
                val childName = rem.first()
                folderBuckets.getOrPut(childName) { mutableListOf() }.add(book)
            }
        }

        val unsortedFolders = folderBuckets.map { (folderName, list) ->
            val childPath = if (cleanCur.isEmpty()) folderName else "$cleanCur\\$folderName"
            RemoteFolderNode(
                name = folderName,
                path = childPath,
                bookCount = list.size,
                totalSizeBytes = list.sumOf { it.totalSizeBytes },
                modifiedAtMs = list.maxOfOrNull { it.modifiedAtMs } ?: 0L,
            )
        }

        val sortedFolders = when (sortOrder) {
            ServerBookSortOrder.RECENT -> unsortedFolders.sortedWith(
                compareByDescending<RemoteFolderNode> { it.modifiedAtMs }.thenBy { it.name.lowercase() },
            )
            ServerBookSortOrder.NAME -> unsortedFolders.sortedBy { it.name.lowercase() }
            ServerBookSortOrder.SIZE -> unsortedFolders.sortedWith(
                compareByDescending<RemoteFolderNode> { it.totalSizeBytes }.thenBy { it.name.lowercase() },
            )
        }

        val sortedBooks = RemoteServerBooksHelper.filterAndSort(
            books = directBooks,
            onlyFolders = false,
            sortOrder = sortOrder,
        )

        val crumbs = buildList {
            var acc = ""
            for (seg in curParts) {
                acc = if (acc.isEmpty()) seg else "$acc\\$seg"
                add(seg to acc)
            }
        }

        return RemoteFolderLevel(
            currentPath = cleanCur,
            breadcrumbs = crumbs,
            folders = sortedFolders,
            books = sortedBooks,
        )
    }
}

object RemoteServerBooksHelper {
    fun copyJobKey(remote: RemoteServerBook): String =
        if (remote.sourceId.isNullOrBlank()) remote.relativePath else "${remote.sourceId}|${remote.relativePath}"

    fun filterAndSort(
        books: List<RemoteServerBook>,
        onlyFolders: Boolean,
        sortOrder: ServerBookSortOrder,
        query: String = "",
    ): List<RemoteServerBook> {
        val afterFolders = if (onlyFolders) books.filter { it.isDirectory } else books
        val qTokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val filtered = if (qTokens.isEmpty()) {
            afterFolders
        } else {
            afterFolders.filter { book ->
                val haystack = buildString {
                    append(book.name).append(' ')
                    append(book.matchedTitle.orEmpty()).append(' ')
                    append(book.matchedAuthor.orEmpty()).append(' ')
                    append(book.matchedPerformer.orEmpty()).append(' ')
                    append(book.folderLabel).append(' ')
                    append(book.relativePath)
                }.lowercase()
                qTokens.all { haystack.contains(it) }
            }
        }
        return when (sortOrder) {
            ServerBookSortOrder.RECENT -> filtered.sortedWith(
                compareByDescending<RemoteServerBook> { it.modifiedAtMs }
                    .thenBy { it.name.lowercase() },
            )
            ServerBookSortOrder.NAME -> filtered.sortedBy { it.name.lowercase() }
            ServerBookSortOrder.SIZE -> filtered.sortedWith(
                compareByDescending<RemoteServerBook> { it.totalSizeBytes }
                    .thenBy { it.name.lowercase() },
            )
        }
    }
}

@Serializable
data class RemoteServerAudioFile(
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
)

@Serializable
data class RemoteServerBook(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val totalSizeBytes: Long,
    val files: List<RemoteServerAudioFile>,
    val modifiedAtMs: Long = 0L,
    val dirModifiedAtMs: Long = 0L,
    val matchedTopicId: String? = null,
    val matchedTitle: String? = null,
    val matchedAuthor: String? = null,
    val matchedPerformer: String? = null,
    val coverRelativePath: String? = null,
    val folderLabel: String = "",
    val sourceId: String? = null,
    @Transient
    val coverModel: Any? = null,
    val trackedStatus: HomeBookStatus? = null,
)

data class SmbCopyProgress(
    val key: String,
    val topicId: String?,
    val title: String,
    val coverModel: Any? = null,
    val destPath: String,
    val copiedBytes: Long,
    val totalBytes: Long,
    val filesDone: Int,
    val totalFiles: Int,
    val speedBytesPerSec: Long = 0L,
    val readyAudioCount: Int = 0,
    val isFinished: Boolean = false,
    val errorMessage: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (copiedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

data class EffectiveSeederInfo(
    val seeders: Int,
    val leechers: Int,
    val timestampMs: Long,
    val source: String,
    val isFromLiveCheck: Boolean,
    val isFresh: Boolean,
    val hasError: Boolean = false,
    val isPeersOnly: Boolean = false,
)

data class BatchAvailabilityState(
    val isRunning: Boolean = false,
    val total: Int = 0,
    val checked: Int = 0,
)

object SeederFreshnessHelper {
    fun parseIsoTimestampMs(raw: String): Long {
        val clean = raw.trim()
        if (clean.isEmpty()) return 0L
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
        )
        for (pattern in patterns) {
            runCatching {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                if (pattern.endsWith("'Z'")) {
                    fmt.timeZone = TimeZone.getTimeZone("UTC")
                }
                fmt.parse(clean)?.time?.let { return it }
            }
        }
        return 0L
    }

    fun formatShortDate(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        val fmt = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
        return fmt.format(Date(timestampMs))
    }

    fun formatDateTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        val fmt = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        return fmt.format(Date(timestampMs))
    }

    fun resolve(
        bookSeeders: Int,
        bookLeechers: Int,
        catalogBuiltAtMs: Long,
        liveCheck: SavedSeederCheck?,
        freshnessHours: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): EffectiveSeederInfo {
        val useLive = liveCheck != null &&
            !liveCheck.hasError &&
            (catalogBuiltAtMs <= 0L || liveCheck.checkedAtMs >= catalogBuiltAtMs)
        val ts = if (useLive && liveCheck != null) liveCheck.checkedAtMs else catalogBuiltAtMs
        val seeders = if (useLive && liveCheck != null) liveCheck.seeders else bookSeeders
        val rawLeechers = if (useLive && liveCheck != null) liveCheck.leechers else bookLeechers
        val source = if (useLive && liveCheck != null) liveCheck.source else "база"
        val isPeersOnly = useLive && (
            rawLeechers < 0 ||
                source.equals("DHT", ignoreCase = true) ||
                (source.endsWith("t-ru.org", ignoreCase = true) && rawLeechers == 0 && seeders == 30)
            )
        val leechers = if (isPeersOnly) -1 else rawLeechers.coerceAtLeast(0)
        val freshnessMs = freshnessHours.coerceAtLeast(1) * 3_600_000L
        val isFresh = ts > 0L && (nowMs - ts) in 0L..freshnessMs
        return EffectiveSeederInfo(
            seeders = seeders,
            leechers = leechers,
            timestampMs = ts,
            source = source,
            isFromLiveCheck = useLive,
            isFresh = isFresh,
            hasError = false,
            isPeersOnly = isPeersOnly,
        )
    }
}
