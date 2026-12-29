package com.rubooks.app.data.model

import com.rubooks.app.data.library.SavedSeederCheck
import kotlinx.serialization.SerialName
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
    SIZE("По размеру"),
    BITRATE("По битрейту"),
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

    val topicPageUrl: String?
        get() = topicId.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
            ?.let { "https://rutracker.org/forum/viewtopic.php?t=$it" }
}

enum class CoversQualityPreset(
    val id: String,
    val titleRu: String,
    val shortTitleRu: String,
    val approxSizeLabel: String,
    val assetFileName: String,
) {
    STANDARD(
        id = "standard",
        titleRu = "Стандарт (240 px, q=10)",
        shortTitleRu = "Стандарт (240 px)",
        approxSizeLabel = "~300 МБ",
        assetFileName = "covers.db",
    ),
    HIGH_RES(
        id = "hires",
        titleRu = "HiRes (400 px, q=25)",
        shortTitleRu = "HiRes (400 px)",
        approxSizeLabel = "~823 МБ",
        assetFileName = "covers_400q25.db",
    );

    companion object {
        fun fromId(raw: String?): CoversQualityPreset =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: STANDARD
    }
}

enum class CatalogUpdateInterval(
    val id: String,
    val labelRu: String,
    val shortLabelRu: String,
    val intervalMs: Long,
) {
    DAILY("daily", "Раз в день", "День", 24L * 60L * 60L * 1000L),
    WEEKLY("weekly", "Раз в неделю", "Неделя", 7L * 24L * 60L * 60L * 1000L),
    MONTHLY("monthly", "Раз в месяц", "Месяц", 30L * 24L * 60L * 60L * 1000L),
    QUARTERLY("quarterly", "Раз в 3 месяца", "3 мес.", 90L * 24L * 60L * 60L * 1000L),
    SEMIANNUAL("semiannual", "Раз в 6 месяцев", "6 мес.", 180L * 24L * 60L * 60L * 1000L);

    companion object {
        fun fromId(raw: String?): CatalogUpdateInterval =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: MONTHLY
    }
}

enum class CatalogMirrorMode(
    val id: String,
    val labelRu: String,
    val shortLabelRu: String,
) {
    AUTO("auto", "Авто (SMB → GitHub → HF)", "Авто"),
    LOCAL_SMB("smb", "Локальная SMB-папка", "SMB (Wi‑Fi)"),
    GITHUB_ONLY("github", "Только GitHub", "GitHub"),
    HUGGING_FACE_ONLY("huggingface", "Только Hugging Face", "Hugging Face");

    companion object {
        fun fromId(raw: String?): CatalogMirrorMode =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true) }
                ?: AUTO
    }
}

object CatalogUpdateScheduleHelper {
    fun isCheckDue(
        enabled: Boolean,
        interval: CatalogUpdateInterval,
        lastCheckedAtMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!enabled) return false
        if (lastCheckedAtMs <= 0L) return true
        return (nowMs - lastCheckedAtMs) >= interval.intervalMs
    }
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
    val coversMaxPx: Int = 0,
    val coversQuality: Int = 0,
    val coversFileSizeBytes: Long = 0L,
    val builtAt: String = "",
    val coversBuiltAt: String = "",
    val baseEpoch: String = "",
    val schemaVersion: Int = 1,
    val appliedPatches: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val lastError: String? = null,
)

@Serializable
data class CatalogPatchManifest(
    val schema: Int = 1,
    @SerialName("base_epoch")
    val baseEpoch: String = "",
    @SerialName("base_built_at")
    val baseBuiltAt: String = "",
    @SerialName("updated_at")
    val updatedAt: String = "",
    val patches: List<CatalogPatchEntry> = emptyList(),
)

@Serializable
data class CatalogPatchEntry(
    val id: String,
    val kind: String = "monthly",
    val title: String = "",
    @SerialName("base_epoch")
    val baseEpoch: String = "",
    @SerialName("created_at")
    val createdAt: String = "",
    val supersedes: List<String> = emptyList(),
    @SerialName("topics_count")
    val topicsCount: Int = 0,
    @SerialName("details_count")
    val detailsCount: Int = 0,
    @SerialName("covers_count")
    val coversCount: Int = 0,
    @SerialName("hires_covers_count")
    val hiResCoversCount: Int = 0,
    @SerialName("catalog_asset")
    val catalogAsset: String = "",
    @SerialName("covers_asset")
    val coversAsset: String = "",
    @SerialName("covers_hires_asset")
    val coversHiResAsset: String = "",
) {
    val isCumulative: Boolean
        get() = kind.equals("cumulative", ignoreCase = true)
}

data class PendingCatalogPatch(
    val entry: CatalogPatchEntry,
    val catalogUrl: String,
    val catalogSizeBytes: Long,
    val coversUrl: String? = null,
    val coversSizeBytes: Long = 0L,
    val hiResCoversUrl: String? = null,
    val hiResCoversSizeBytes: Long = 0L,
    val fallbackCatalogUrl: String? = null,
    val fallbackCoversUrl: String? = null,
    val fallbackHiResCoversUrl: String? = null,
) {
    fun coversAssetFor(preset: CoversQualityPreset): Pair<String, Long>? = when (preset) {
        CoversQualityPreset.STANDARD -> coversUrl?.takeIf { it.isNotBlank() }?.let { it to coversSizeBytes }
        CoversQualityPreset.HIGH_RES -> hiResCoversUrl?.takeIf { it.isNotBlank() }?.let { it to hiResCoversSizeBytes }
    }

    fun fallbackCoversUrlFor(preset: CoversQualityPreset): String? = when (preset) {
        CoversQualityPreset.STANDARD -> fallbackCoversUrl?.takeIf { it.isNotBlank() }
        CoversQualityPreset.HIGH_RES -> fallbackHiResCoversUrl?.takeIf { it.isNotBlank() }
    }
}

object CatalogPatchPlanner {
    private fun parseInstantMillis(raw: String): Long? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return runCatching { java.time.Instant.parse(s).toEpochMilli() }.getOrNull()
    }

    internal fun isPatchTimestampNewer(remoteCreatedAt: String, localBuiltAt: String): Boolean {
        val remoteMs = parseInstantMillis(remoteCreatedAt) ?: return false
        val localMs = parseInstantMillis(localBuiltAt) ?: return false
        return remoteMs > localMs + 5_000L
    }

    fun planPendingPatches(
        manifest: CatalogPatchManifest,
        localBaseEpoch: String,
        appliedPatchIds: Set<String>,
        assetMap: Map<String, Pair<String, Long>>,
        localBuiltAt: String = "",
    ): List<PendingCatalogPatch> {
        val cleanLocalEpoch = localBaseEpoch.trim()
        val eligible = manifest.patches.filter { patch ->
            if (patch.id.isBlank()) return@filter false
            val alreadyApplied = patch.id in appliedPatchIds
            if (alreadyApplied && !isPatchTimestampNewer(patch.createdAt, localBuiltAt)) {
                return@filter false
            }
            val targetEpoch = patch.baseEpoch.ifBlank { manifest.baseEpoch }.trim()
            if (cleanLocalEpoch.isNotEmpty() && targetEpoch.isNotEmpty() && !cleanLocalEpoch.equals(targetEpoch, ignoreCase = true)) {
                return@filter false
            }
            val catAsset = assetMap[patch.catalogAsset]
            catAsset != null && catAsset.first.isNotBlank()
        }
        if (eligible.isEmpty()) return emptyList()

        // Cumulative patches replace the monthly patches they supersede if any superseded month wasn't applied yet.
        val activeCumulative = eligible.filter { cum ->
            cum.isCumulative && (cum.supersedes.isEmpty() || cum.supersedes.any { it !in appliedPatchIds })
        }
        val supersededIds = activeCumulative.flatMap { it.supersedes }.toSet()

        return eligible.mapNotNull { patch ->
            if (!patch.isCumulative && patch.id in supersededIds) return@mapNotNull null
            if (patch.isCumulative &&
                patch.supersedes.isNotEmpty() &&
                patch.supersedes.all { it in appliedPatchIds } &&
                !isPatchTimestampNewer(patch.createdAt, localBuiltAt)
            ) {
                return@mapNotNull null
            }
            val (catUrl, catSz) = assetMap[patch.catalogAsset] ?: return@mapNotNull null
            val stdAsset = patch.coversAsset.takeIf { it.isNotBlank() }?.let { assetMap[it] }
            val hiAsset = patch.coversHiResAsset.takeIf { it.isNotBlank() }?.let { assetMap[it] }
            PendingCatalogPatch(
                entry = patch,
                catalogUrl = catUrl,
                catalogSizeBytes = catSz,
                coversUrl = stdAsset?.first,
                coversSizeBytes = stdAsset?.second ?: 0L,
                hiResCoversUrl = hiAsset?.first,
                hiResCoversSizeBytes = hiAsset?.second ?: 0L,
            )
        }
    }

    fun planCoverCatchupPatches(
        manifest: CatalogPatchManifest,
        localBaseEpoch: String,
        appliedPatchIds: Set<String>,
        assetMap: Map<String, Pair<String, Long>>,
    ): List<PendingCatalogPatch> {
        if (appliedPatchIds.isEmpty()) return emptyList()
        val cleanLocalEpoch = localBaseEpoch.trim()
        val eligible = manifest.patches.filter { patch ->
            if (patch.id.isBlank() || patch.id !in appliedPatchIds) return@filter false
            val targetEpoch = patch.baseEpoch.ifBlank { manifest.baseEpoch }.trim()
            if (cleanLocalEpoch.isNotEmpty() && targetEpoch.isNotEmpty() && !cleanLocalEpoch.equals(targetEpoch, ignoreCase = true)) {
                return@filter false
            }
            val stdAsset = patch.coversAsset.takeIf { it.isNotBlank() }?.let { assetMap[it] }
            val hiAsset = patch.coversHiResAsset.takeIf { it.isNotBlank() }?.let { assetMap[it] }
            stdAsset != null || hiAsset != null
        }
        val supersededByAppliedCumulative = eligible
            .filter { it.isCumulative }
            .flatMap { it.supersedes }
            .toSet()

        return eligible.mapNotNull { patch ->
            if (!patch.isCumulative && patch.id in supersededByAppliedCumulative) return@mapNotNull null
            val stdAsset = patch.coversAsset.takeIf { it.isNotBlank() }?.let { assetMap[it] }
            val hiAsset = patch.coversHiResAsset.takeIf { it.isNotBlank() }?.let { assetMap[it] }
            PendingCatalogPatch(
                entry = patch,
                catalogUrl = "",
                catalogSizeBytes = 0L,
                coversUrl = stdAsset?.first,
                coversSizeBytes = stdAsset?.second ?: 0L,
                hiResCoversUrl = hiAsset?.first,
                hiResCoversSizeBytes = hiAsset?.second ?: 0L,
            )
        }
    }
}

data class RemoteCatalogReleaseInfo(
    val tagName: String,
    val catalogUrl: String,
    val catalogSizeBytes: Long,
    val coversUrl: String?,
    val coversSizeBytes: Long,
    val hiResCoversUrl: String? = null,
    val hiResCoversSizeBytes: Long = 0L,
    val baseEpoch: String = "",
    val remoteSchemaVersion: Int = 1,
    val remoteCatalogBuiltAt: String = "",
    val remoteCoversBuiltAt: String = "",
    val remoteHiResCoversBuiltAt: String = "",
    val updatesTagName: String = "",
    val pendingPatches: List<PendingCatalogPatch> = emptyList(),
    val coverCatchupPatches: List<PendingCatalogPatch> = emptyList(),
    val mirrorSourceLabel: String = "GitHub",
    val fallbackCatalogUrl: String? = null,
    val fallbackCoversUrl: String? = null,
    val fallbackHiResCoversUrl: String? = null,
    val torrentMagnet: String = "",
    val torrentInfoHash: String = "",
    val torrentFileUrl: String = "",
    val torrentSizeBytes: Long = 0L,
) {
    val hasAnyCovers: Boolean
        get() = !coversUrl.isNullOrBlank() || !hiResCoversUrl.isNullOrBlank()

    val hasPendingPatches: Boolean
        get() = pendingPatches.isNotEmpty()

    val pendingTopicsCount: Int
        get() = pendingPatches.sumOf { it.entry.topicsCount }

    fun coversAssetFor(preset: CoversQualityPreset): Pair<String, Long>? = when (preset) {
        CoversQualityPreset.STANDARD -> coversUrl?.takeIf { it.isNotBlank() }?.let { it to coversSizeBytes }
        CoversQualityPreset.HIGH_RES -> hiResCoversUrl?.takeIf { it.isNotBlank() }?.let { it to hiResCoversSizeBytes }
    }

    fun coversBuiltAtFor(preset: CoversQualityPreset): String = when (preset) {
        CoversQualityPreset.STANDARD -> remoteCoversBuiltAt
        CoversQualityPreset.HIGH_RES -> remoteHiResCoversBuiltAt
    }

    fun isNewerBaseThan(local: CatalogStats): Boolean {
        if (catalogUrl.isBlank()) return false
        if (local.dbPath == null) return true
        if (remoteSchemaVersion > local.schemaVersion) return true
        if (baseEpoch.isNotBlank() && local.baseEpoch.isNotBlank() && baseEpoch != local.baseEpoch) return true
        if (remoteCatalogBuiltAt.isNotBlank() && local.builtAt.isNotBlank() && remoteCatalogBuiltAt > local.builtAt) return true
        return false
    }

    fun isNewerCoversThan(local: CatalogStats, preset: CoversQualityPreset): Boolean {
        if (coversAssetFor(preset) == null) return false
        if (local.coversDbCount == 0 || local.coversDbCount in 1..999) return true
        if (preset == CoversQualityPreset.HIGH_RES && local.coversMaxPx in 1..359) return true
        if (preset == CoversQualityPreset.STANDARD && local.coversMaxPx >= 360) return true
        val remoteBuilt = coversBuiltAtFor(preset)
        if (remoteBuilt.isNotBlank() && (local.coversBuiltAt.isBlank() || remoteBuilt > local.coversBuiltAt)) return true
        return false
    }

    fun fallbackCoversUrlFor(preset: CoversQualityPreset): String? = when (preset) {
        CoversQualityPreset.STANDARD -> fallbackCoversUrl?.takeIf { it.isNotBlank() }
        CoversQualityPreset.HIGH_RES -> fallbackHiResCoversUrl?.takeIf { it.isNotBlank() }
    }

    fun pendingDownloadBytes(includeCovers: Boolean, preset: CoversQualityPreset): Long =
        pendingPatches.sumOf { p ->
            val covBytes = if (includeCovers) p.coversAssetFor(preset)?.second ?: 0L else 0L
            p.catalogSizeBytes + covBytes
        }
}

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
    val hasIncrementalUpdates: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

data class RemoteAppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val releaseNotes: String = "",
    val htmlUrl: String = "",
    val smbRelativePath: String? = null,
    val isFromDevSmb: Boolean = false,
    val modifiedAtMs: Long = 0L,
)

data class AppUpdateState(
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val availableRelease: RemoteAppReleaseInfo? = null,
    val hasUpdate: Boolean = false,
    val downloadedApkPath: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

object AppVersionComparator {
    fun normalizeVersion(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
            .trim()
        if (cleaned.isEmpty()) return emptyList()
        return cleaned.split('.').mapNotNull { part ->
            val digits = part.takeWhile { it.isDigit() }
            digits.toIntOrNull()
        }
    }

    fun compareVersions(a: String, b: String): Int {
        val va = normalizeVersion(a)
        val vb = normalizeVersion(b)
        val len = maxOf(va.size, vb.size)
        for (i in 0 until len) {
            val ia = va.getOrElse(i) { 0 }
            val ib = vb.getOrElse(i) { 0 }
            if (ia != ib) return ia.compareTo(ib)
        }
        return 0
    }

    fun isRemoteNewer(remoteTagOrVersion: String, currentVersionName: String): Boolean {
        val remote = normalizeVersion(remoteTagOrVersion)
        val current = normalizeVersion(currentVersionName)
        if (remote.isEmpty() || current.isEmpty()) return false
        return compareVersions(remoteTagOrVersion, currentVersionName) > 0
    }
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
    val firstChapterOnly: Boolean = false,
    val selectedChapterIndices: Set<Int>? = null,
) {
    val audioFiles: List<TorrentFileItem>
        get() = files.filter { it.isAudio }

    val readyAudioFiles: List<TorrentFileItem>
        get() = audioFiles.filter { it.isComplete }

    val firstAudioReady: Boolean
        get() = state == TorrentStateLabel.COMPLETED || audioFiles.firstOrNull()?.isComplete == true || readyAudioFiles.isNotEmpty()

    val isPartialSelection: Boolean
        get() = selectedChapterIndices != null || firstChapterOnly

    val selectedAudioCount: Int
        get() = selectedChapterIndices?.size ?: if (firstChapterOnly) 1 else audioFiles.size

    val areAllSelectedAudioReady: Boolean
        get() {
            val audio = audioFiles
            if (audio.isEmpty()) return false
            val sel = selectedChapterIndices ?: if (firstChapterOnly) setOf(0) else null
            if (sel == null) return readyAudioFiles.size >= audio.size
            val valid = sel.filter { it in audio.indices }
            return valid.isNotEmpty() && valid.all { audio[it].isComplete }
        }

    val isFirstChapterTrialPaused: Boolean
        get() = isPartialSelection && state == TorrentStateLabel.PAUSED && readyAudioFiles.isNotEmpty()
}

data class LocalChapter(
    val index: Int,
    val title: String,
    val filePath: String,
    val sizeBytes: Long,
    val durationMs: Long = 0L,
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
    val matchedTopicId: String? = null,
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
    private val PERFORMER_TOKEN_REGEX = Regex("[a-zа-яё0-9]{2,}", RegexOption.IGNORE_CASE)
    private val PERFORMER_STOP_WORDS = setOf(
        "читает", "читают", "исполняет", "исполняют", "исполнитель",
        "озвучка", "озвучивает", "текст", "аудиокнига", "роли", "ролях",
    )
    private val TRAILING_BRACKETS_REGEX = Regex("\\s*\\[([^\\]]{2,80})]\\s*$")
    private val TRAILING_PARENS_REGEX = Regex("\\s*\\(([^)]{2,80})\\)\\s*$")
    private val NON_READER_BRACKET_HINT_REGEX = Regex(
        "\\b(?:mp3|m4b|m4a|flac|ogg|opus|aac|wma|kbps|кбит|мбит|vbr|cbr|stereo|mono|стерео|моно|" +
            "аудиокнига|audiobook|аудиоспектакль|радиоспектакль|спектакль|" +
            "литрес|litres|союз|ардис|ardis|эксмо|аст|полная|версия|" +
            "часть|том|книга|серия|цикл|сборник|fb2|epub|pdf)\\b|^\\d{4,9}$",
        RegexOption.IGNORE_CASE,
    )

    internal fun isNumericTopicId(raw: String?): Boolean {
        val clean = raw?.trim().orEmpty()
        return clean.isNotEmpty() && clean.all(Char::isDigit)
    }

    internal fun hasConflictingTopicId(local: LocalBook, targetTopicId: String): Boolean {
        val target = targetTopicId.trim()
        if (target.isEmpty()) return false
        val explicitId = local.id.trim().takeIf { isNumericTopicId(it) }
        if (explicitId != null && explicitId != target) return true
        val matchedId = local.matchedTopicId?.trim()?.takeIf { it.isNotEmpty() }
        if (matchedId != null && matchedId != target) return true
        return false
    }

    internal fun hasAnyKnownTopicId(local: LocalBook): Boolean =
        isNumericTopicId(local.id) || !local.matchedTopicId.isNullOrBlank()

    internal fun extractReaderHintFromPath(folderPathOrName: String): String {
        var leaf = folderPathOrName
            .replace('\\', '/')
            .trimEnd('/')
            .substringAfterLast('/')
            .trim()
        if (leaf.isEmpty()) return ""
        while (true) {
            val bracketMatch = TRAILING_BRACKETS_REGEX.find(leaf)
            val parensMatch = if (bracketMatch == null) TRAILING_PARENS_REGEX.find(leaf) else null
            val match = bracketMatch ?: parensMatch ?: break
            val inner = match.groupValues[1].trim()
            if (NON_READER_BRACKET_HINT_REGEX.containsMatchIn(inner)) {
                leaf = leaf.removeRange(match.range).trim()
                continue
            }
            val cleaned = inner
                .replace(Regex("^(?:читает|читают|исполняет|озвучка)\\s*[:\\-]?\\s*", RegexOption.IGNORE_CASE), "")
                .trim()
            if (tokenizePerformer(cleaned).isNotEmpty()) {
                return cleaned
            }
            leaf = leaf.removeRange(match.range).trim()
        }
        return ""
    }

    internal fun tokenizePerformer(raw: String): Set<String> =
        PERFORMER_TOKEN_REGEX
            .findAll(raw.lowercase().replace('ё', 'е'))
            .map { it.value }
            .filter { it !in PERFORMER_STOP_WORDS && !it.all(Char::isDigit) }
            .toSet()

    internal fun performersMatch(a: String, b: String): Boolean {
        val ta = tokenizePerformer(a)
        val tb = tokenizePerformer(b)
        if (ta.isEmpty() || tb.isEmpty()) return false
        if (ta == tb) return true
        val overlap = ta.count { it in tb }
        if (ta.size >= 2 && tb.size >= 2) {
            return overlap >= 2
        }
        val single = if (ta.size == 1) ta.first() else tb.first()
        val multi = if (ta.size == 1) tb else ta
        return single.length >= 4 && single in multi
    }

    internal fun hasConflictingPerformer(book: CatalogBook, local: LocalBook): Boolean {
        val bookPerf = book.performer.trim()
        val localPerf = local.performer.trim().ifBlank { extractReaderHintFromPath(local.folderPath) }
        if (bookPerf.isEmpty() || localPerf.isEmpty()) return false
        return !performersMatch(bookPerf, localPerf)
    }

    private fun authorsCompatible(bookAuthor: String, localAuthor: String): Boolean {
        val ta = tokenizePerformer(bookAuthor)
        val tb = tokenizePerformer(localAuthor)
        if (ta.isEmpty() || tb.isEmpty()) return true
        return ta.any { it in tb }
    }

    private fun performersCompatibleForUntaggedTitleMatch(book: CatalogBook, local: LocalBook): Boolean {
        val bookPerf = book.performer.trim()
        val localPerf = local.performer.trim().ifBlank { extractReaderHintFromPath(local.folderPath) }
        return if (bookPerf.isNotEmpty()) {
            localPerf.isNotEmpty() && performersMatch(bookPerf, localPerf)
        } else {
            localPerf.isEmpty() || performersMatch("${book.title} ${book.description}", localPerf)
        }
    }

    fun findMatchForCatalogBook(
        book: CatalogBook,
        localBooks: List<LocalBook>,
        trackedLocalPath: String? = null,
    ): LocalBook? {
        val targetTopicId = book.topicId.trim()
        if (targetTopicId.isNotEmpty()) {
            localBooks.firstOrNull { it.id.trim() == targetTopicId }?.let { return it }
        }
        if (!trackedLocalPath.isNullOrBlank()) {
            localBooks.firstOrNull {
                it.folderPath == trackedLocalPath && !hasConflictingTopicId(it, targetTopicId)
            }?.let { return it }
        }
        if (targetTopicId.isNotEmpty()) {
            localBooks.firstOrNull {
                !hasConflictingTopicId(it, targetTopicId) &&
                    it.matchedTopicId?.trim() == targetTopicId &&
                    !hasConflictingPerformer(book, it)
            }?.let { return it }
        }
        val cleanTitle = book.title.trim()
        if (cleanTitle.isNotEmpty()) {
            return localBooks.firstOrNull { local ->
                !hasAnyKnownTopicId(local) &&
                    local.title.trim().equals(cleanTitle, ignoreCase = true) &&
                    authorsCompatible(book.author, local.author) &&
                    performersCompatibleForUntaggedTitleMatch(book, local)
            }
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
        sortAscending: Boolean = false,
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
            ServerBookSortOrder.RECENT -> if (sortAscending) {
                unsortedFolders.sortedWith(
                    compareBy<RemoteFolderNode> { it.modifiedAtMs }.thenBy { it.name.lowercase() },
                )
            } else {
                unsortedFolders.sortedWith(
                    compareByDescending<RemoteFolderNode> { it.modifiedAtMs }.thenBy { it.name.lowercase() },
                )
            }
            ServerBookSortOrder.NAME -> if (sortAscending) {
                unsortedFolders.sortedByDescending { it.name.lowercase() }
            } else {
                unsortedFolders.sortedBy { it.name.lowercase() }
            }
            ServerBookSortOrder.SIZE -> if (sortAscending) {
                unsortedFolders.sortedWith(
                    compareBy<RemoteFolderNode> { it.totalSizeBytes }.thenBy { it.name.lowercase() },
                )
            } else {
                unsortedFolders.sortedWith(
                    compareByDescending<RemoteFolderNode> { it.totalSizeBytes }.thenBy { it.name.lowercase() },
                )
            }
        }

        val sortedBooks = RemoteServerBooksHelper.filterAndSort(
            books = directBooks,
            onlyFolders = false,
            sortOrder = sortOrder,
            sortAscending = sortAscending,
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

data class LocalFolderLevel(
    val currentPath: String,
    val breadcrumbs: List<Pair<String, String>>,
    val folders: List<RemoteFolderNode>,
    val books: List<LocalBook>,
)

object LocalFolderBrowser {
    fun relativeSegments(folderPath: String): List<String> {
        val norm = folderPath.trim().replace('\\', '/').trim('/')
        if (norm.isEmpty()) return emptyList()
        val parts = norm.split('/').filter { it.isNotEmpty() }
        val trimmed = when {
            parts.size >= 4 && parts[0].equals("storage", ignoreCase = true) &&
                parts[1].equals("emulated", ignoreCase = true) -> parts.drop(3)
            parts.size >= 3 && parts[0].equals("storage", ignoreCase = true) -> parts.drop(2)
            parts.indexOfFirst { it.equals("files", ignoreCase = true) } >= 0 ->
                parts.drop(parts.indexOfFirst { it.equals("files", ignoreCase = true) } + 1)
            else -> parts
        }
        return trimmed.ifEmpty { parts }
    }

    private fun parentSegmentsForBook(folderPath: String): List<String> {
        val segs = relativeSegments(folderPath)
        return if (segs.size > 1) segs.dropLast(1) else emptyList()
    }

    private fun collapseSingleChildPath(
        booksWithSegs: List<Pair<LocalBook, List<String>>>,
        baseParts: List<String>,
    ): Pair<String, List<String>> {
        var curParts = baseParts
        val displayParts = mutableListOf(baseParts.last())
        while (true) {
            val matching = booksWithSegs.filter { (_, segs) ->
                segs.size >= curParts.size &&
                    curParts.indices.all { i -> segs[i].equals(curParts[i], ignoreCase = true) }
            }
            val directHere = matching.any { (_, segs) -> segs.size == curParts.size }
            if (directHere) break
            val childDirs = matching
                .mapNotNull { (_, segs) -> segs.getOrNull(curParts.size) }
                .distinctBy { it.lowercase() }
            if (childDirs.size != 1) break
            val onlyChild = childDirs.first()
            curParts = curParts + onlyChild
            displayParts += onlyChild
        }
        return displayParts.joinToString("/") to curParts
    }

    fun buildLevel(
        books: List<LocalBook>,
        currentPath: String,
    ): LocalFolderLevel {
        val cleanCur = RemoteFolderBrowser.normalizeRel(currentPath)
        val curParts = if (cleanCur.isEmpty()) emptyList() else cleanCur.split('\\').filter { it.isNotEmpty() }
        val booksWithSegs = books.map { it to parentSegmentsForBook(it.folderPath) }

        // Auto-skip root chains only at root if every single book shares the same top branch
        val effectiveParts = if (curParts.isEmpty() && booksWithSegs.isNotEmpty()) {
            val (_, skipped) = collapseSingleChildPath(booksWithSegs, emptyListOrNull(booksWithSegs)).let {
                "" to (if (hasSingleRoot(booksWithSegs)) {
                    var p = emptyList<String>()
                    while (true) {
                        val directHere = booksWithSegs.any { (_, segs) -> segs.size == p.size }
                        if (directHere) break
                        val kids = booksWithSegs.mapNotNull { (_, s) -> s.getOrNull(p.size) }.distinctBy { it.lowercase() }
                        if (kids.size != 1) break
                        p = p + kids.first()
                    }
                    p
                } else emptyList())
            }
            skipped
        } else {
            curParts
        }

        val folderBuckets = linkedMapOf<String, MutableList<LocalBook>>()
        val directBooks = mutableListOf<LocalBook>()

        for ((book, segs) in booksWithSegs) {
            if (segs.size < effectiveParts.size) continue
            val matches = effectiveParts.indices.all { i -> segs[i].equals(effectiveParts[i], ignoreCase = true) }
            if (!matches) continue
            val rem = segs.drop(effectiveParts.size)
            if (rem.isEmpty()) {
                directBooks += book
            } else {
                folderBuckets.getOrPut(rem.first()) { mutableListOf() }.add(book)
            }
        }

        val folders = folderBuckets.map { (folderName, _) ->
            val (displayName, resolvedParts) = collapseSingleChildPath(booksWithSegs, effectiveParts + folderName)
            val resolvedBooks = booksWithSegs.filter { (_, segs) ->
                segs.size >= resolvedParts.size &&
                    resolvedParts.indices.all { i -> segs[i].equals(resolvedParts[i], ignoreCase = true) }
            }.map { it.first }
            RemoteFolderNode(
                name = displayName,
                path = resolvedParts.joinToString("\\"),
                bookCount = resolvedBooks.size,
                totalSizeBytes = resolvedBooks.sumOf { b -> b.chapters.sumOf { it.sizeBytes } },
                modifiedAtMs = resolvedBooks.maxOfOrNull { it.updatedAtMs } ?: 0L,
            )
        }.sortedBy { it.name.lowercase() }

        val crumbs = buildList {
            var acc = ""
            val shown = effectiveParts
            for (seg in shown) {
                acc = if (acc.isEmpty()) seg else "$acc\\$seg"
                add(seg to acc)
            }
        }

        return LocalFolderLevel(
            currentPath = effectiveParts.joinToString("\\"),
            breadcrumbs = crumbs,
            folders = folders,
            books = directBooks.sortedByDescending { it.updatedAtMs },
        )
    }

    private fun hasSingleRoot(booksWithSegs: List<Pair<LocalBook, List<String>>>): Boolean =
        booksWithSegs.none { it.second.isEmpty() } &&
            booksWithSegs.mapNotNull { it.second.firstOrNull() }.distinctBy { it.lowercase() }.size == 1

    private fun emptyListOrNull(booksWithSegs: List<Pair<LocalBook, List<String>>>): List<String> =
        booksWithSegs.firstOrNull()?.second?.take(1).orEmpty()
}

object RemoteServerBooksHelper {
    fun copyJobKey(remote: RemoteServerBook): String =
        if (remote.sourceId.isNullOrBlank()) remote.relativePath else "${remote.sourceId}|${remote.relativePath}"

    fun filterAndSort(
        books: List<RemoteServerBook>,
        onlyFolders: Boolean,
        sortOrder: ServerBookSortOrder,
        query: String = "",
        sortAscending: Boolean = false,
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
            ServerBookSortOrder.RECENT -> if (sortAscending) {
                filtered.sortedWith(
                    compareBy<RemoteServerBook> { it.modifiedAtMs }
                        .thenBy { it.name.lowercase() },
                )
            } else {
                filtered.sortedWith(
                    compareByDescending<RemoteServerBook> { it.modifiedAtMs }
                        .thenBy { it.name.lowercase() },
                )
            }
            ServerBookSortOrder.NAME -> if (sortAscending) {
                filtered.sortedByDescending { it.name.lowercase() }
            } else {
                filtered.sortedBy { it.name.lowercase() }
            }
            ServerBookSortOrder.SIZE -> if (sortAscending) {
                filtered.sortedWith(
                    compareBy<RemoteServerBook> { it.totalSizeBytes }
                        .thenBy { it.name.lowercase() },
                )
            } else {
                filtered.sortedWith(
                    compareByDescending<RemoteServerBook> { it.totalSizeBytes }
                        .thenBy { it.name.lowercase() },
                )
            }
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
