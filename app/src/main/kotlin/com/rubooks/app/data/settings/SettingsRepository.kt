package com.rubooks.app.data.settings

import android.content.Context
import android.os.Environment
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.CatalogMirrorMode
import com.rubooks.app.data.model.CatalogSearchScope
import com.rubooks.app.data.model.CatalogUpdateInterval
import com.rubooks.app.data.model.CoversQualityPreset
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.model.TorrentSeedingMode
import com.rubooks.app.data.torrents.BookMediaType
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.data.torrents.ManagedServerProfile
import com.rubooks.app.data.torrents.MissingValuePolicyConfig
import com.rubooks.app.data.torrents.PathTemplate
import com.rubooks.app.data.torrents.PathTemplateEngine
import com.rubooks.app.data.torrents.TorrentClientType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.UUID

private val Context.dataStore by preferencesDataStore(name = "rubooks_settings")

enum class WatchTargetMode {
    LOCAL,
    SMB,
}

enum class HistorySyncTransport {
    SMB,
    WEBDAV,
    GOOGLE_DRIVE,
}

@Serializable
enum class WatchExportFormat(val title: String, val ext: String) {
    MAGNET(".magnet (qBittorrent / Deluge)", "magnet"),
    TORRENT(".torrent (Synology / NAS)", "torrent"),
}

data class SmbWatchConfig(
    val host: String = "",
    val share: String = "",
    val subPath: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
) {
    val isValid: Boolean
        get() = host.trim().isNotEmpty() && share.trim().isNotEmpty()

    fun formattedUncPath(): String {
        val h = host.trim()
        val s = share.trim().trim('\\', '/')
        if (h.isEmpty() || s.isEmpty()) return ""
        val sub = subPath.trim().trim('\\', '/').replace('/', '\\')
        return if (sub.isEmpty()) "\\\\$h\\$s" else "\\\\$h\\$s\\$sub"
    }

    companion object {
        /**
         * Parses UNC / SMB URIs such as:
         * - `\\server\torrent_inbox`
         * - `\\server\torrent_inbox\books`
         * - `smb://server/torrent_inbox`
         * - `//server/torrent_inbox`
         */
        fun parsePath(raw: String): Triple<String, String, String>? {
            var cleaned = raw.trim()
            if (cleaned.isEmpty()) return null
            if (cleaned.startsWith("smb://", ignoreCase = true)) {
                cleaned = cleaned.substring(6)
            }
            cleaned = cleaned.replace('\\', '/').trimStart('/')
            val parts = cleaned.split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val host = parts[0].trim()
            val share = parts[1].trim()
            val sub = if (parts.size > 2) parts.drop(2).joinToString("/") else ""
            if (host.isEmpty() || share.isEmpty()) return null
            return Triple(host, share, sub)
        }

        /**
         * Resolves a completed-books SMB target from either a full UNC/smb path (`\\server\done\books`)
         * or a relative share/subfolder (`done/books`) inheriting host and credentials from [base].
         */
        fun resolveCompletedTarget(base: SmbWatchConfig, completedPath: String): SmbWatchConfig? {
            val raw = completedPath.trim()
            if (raw.isEmpty()) return null
            val hasNetworkPrefix = raw.startsWith("\\\\") ||
                raw.startsWith("//") ||
                raw.startsWith("smb://", ignoreCase = true)
            if (hasNetworkPrefix) {
                val parsed = parsePath(raw) ?: return null
                return base.copy(host = parsed.first, share = parsed.second, subPath = parsed.third)
            }
            if (base.host.isBlank()) return null
            val parts = raw.replace('\\', '/').trim('/').split('/').filter { it.isNotBlank() }
            if (parts.isEmpty()) return null
            return base.copy(
                share = parts[0],
                subPath = if (parts.size > 1) parts.drop(1).joinToString("/") else "",
            )
        }
    }
}

data class AppSettings(
    val isLoaded: Boolean = false,
    val downloadFolderPath: String = "",
    val extraLibraryFolders: Set<String> = emptySet(),
    val watchTargetMode: WatchTargetMode = WatchTargetMode.LOCAL,
    val watchExportFormat: WatchExportFormat = WatchExportFormat.MAGNET,
    val homeWatchFolderUri: String = "",
    val homeWatchFolderLabel: String = "",
    val smbHost: String = "",
    val smbShare: String = "",
    val smbSubPath: String = "",
    val smbUsername: String = "",
    val smbPassword: String = "",
    val smbDomain: String = "",
    val smbAnonymous: Boolean = false,
    val smbCompletedPath: String = "",
    val homeSyncAutoCheck: Boolean = true,
    val showCovers: Boolean = true,
    val showBookRatings: Boolean = true,
    val networkCoverBypass: Boolean = true,
    val preferredCoversQuality: CoversQualityPreset = CoversQualityPreset.STANDARD,
    val catalogReleaseTag: String = "",
    val catalogAutoCheckEnabled: Boolean = true,
    val catalogUpdateInterval: CatalogUpdateInterval = CatalogUpdateInterval.MONTHLY,
    val catalogAutoApplyUpdates: Boolean = false,
    val lastCatalogUpdateCheckMs: Long = 0L,
    val lastAppUpdateCheckMs: Long = 0L,
    val catalogMirrorMode: CatalogMirrorMode = CatalogMirrorMode.AUTO,
    val seederFreshnessHours: Int = 24,
    val historyFilterMonths: Int = 0,
    val alertRules: List<com.rubooks.app.data.model.CatalogAlertRule> = emptyList(),
    val playbackSpeed: Float = 1.0f,
    val rewindSec: Int = 10,
    val forwardSec: Int = 30,
    val wifiOnly: Boolean = false,
    val warmUpLocalDhtOnStart: Boolean = true,
    val torrentSeedingMode: TorrentSeedingMode = TorrentSeedingMode.STOP_AFTER_DOWNLOAD,
    val servers: List<ServerProfile> = emptyList(),
    val activeServerId: String? = null,
    val onboardingCompleted: Boolean = false,
    val onboardingStep: OnboardingStep = OnboardingStep.WELCOME,
    val onboardingUseServer: Boolean? = null,
    val serverSortOrder: ServerBookSortOrder = ServerBookSortOrder.RECENT,
    val serverSortAscending: Boolean = false,
    val serverOnlyFolders: Boolean = false,
    val expandBookTitles: Boolean = false,
    val catalogSelectedCategory: String? = null,
    val catalogHiddenCategories: Set<String> = emptySet(),
    val catalogOnlyWithMagnet: Boolean = true,
    val catalogOnlyWithCover: Boolean = false,
    val catalogSortOrder: SortOrder = SortOrder.RECENT,
    val catalogSortAscending: Boolean = false,
    val catalogSearchScope: CatalogSearchScope = CatalogSearchScope.ALL,
    val autoSwitchServersByNetwork: Boolean = false,
    val libraryServers: List<RemoteLibraryProfile> = emptyList(),
    // Isolated Torrent Server & Storage Manager (v3+, disabled/legacy by default)
    val integrationMode: DownloadIntegrationMode = DownloadIntegrationMode.LEGACY_WATCH_FOLDER,
    val pathTemplates: List<PathTemplate> = emptyList(),
    val defaultAudioTemplateId: String = PathTemplateEngine.PRESET_AUTHOR_ID,
    val defaultEbookTemplateId: String = PathTemplateEngine.PRESET_AUTHOR_ID,
    val phoneAudioTemplateId: String = PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID,
    val missingValuePolicy: MissingValuePolicyConfig = MissingValuePolicyConfig(),
    val managedServers: List<ManagedServerProfile> = emptyList(),
    val activeManagedServerId: String? = null,
    val developerModeEnabled: Boolean = false,
    val devApkUseSmb: Boolean = false,
    val devApkSmbUnc: String = "",
    val devApkSmbUsername: String = "",
    val devApkSmbAnonymous: Boolean = false,
    val historySyncEnabled: Boolean = false,
    val historySyncTransport: HistorySyncTransport = HistorySyncTransport.SMB,
    val historySyncPrimaryUnc: String = "",
    val historySyncSecondaryUnc: String = "",
    val historySyncUsername: String = "",
    val historySyncAnonymous: Boolean = true,
    val historySyncWebDavUrl: String = "",
    val historySyncWebDavUsername: String = "",
    val historySyncGoogleClientId: String = "",
    val historySyncGoogleEmail: String = "",
    val historySyncAutoPrefetchLatest: Boolean = false,
    val historySyncDeviceId: String = "",
) {
    fun isHistorySyncConfigured(): Boolean = when (historySyncTransport) {
        HistorySyncTransport.SMB -> historySyncPrimaryUnc.isNotBlank() || historySyncSecondaryUnc.isNotBlank()
        HistorySyncTransport.WEBDAV -> historySyncWebDavUrl.isNotBlank()
        HistorySyncTransport.GOOGLE_DRIVE -> historySyncGoogleClientId.isNotBlank() && historySyncGoogleEmail.isNotBlank()
    }
    fun toHistorySyncSmbConfigs(password: String): List<SmbWatchConfig> =
        listOf(historySyncPrimaryUnc, historySyncSecondaryUnc)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .mapNotNull { unc ->
                val parsed = SmbWatchConfig.parsePath(unc) ?: return@mapNotNull null
                SmbWatchConfig(
                    host = parsed.first,
                    share = parsed.second,
                    subPath = parsed.third,
                    username = historySyncUsername.trim(),
                    password = password,
                    anonymous = historySyncAnonymous,
                ).takeIf { it.isValid }
            }

    fun toDevApkSmbConfig(password: String): SmbWatchConfig? {
        val parsed = SmbWatchConfig.parsePath(devApkSmbUnc) ?: return null
        return SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = devApkSmbUsername.trim(),
            password = password,
            anonymous = devApkSmbAnonymous,
        ).takeIf { it.isValid }
    }
    val allPathTemplates: List<PathTemplate>
        get() = PathTemplateEngine.BUILTIN_PRESETS + pathTemplates
    val activeManagedServer: ManagedServerProfile?
        get() = managedServers.firstOrNull { it.id == activeManagedServerId } ?: managedServers.firstOrNull()
    val enabledLibraries: List<RemoteLibraryProfile>
        get() = libraryServers.filter { it.enabled }
    val activeServer: ServerProfile?
        get() = servers.firstOrNull { it.id == activeServerId }

    val hasActiveWatchTarget: Boolean
        get() = when (watchTargetMode) {
            WatchTargetMode.SMB -> toSmbConfig().isValid
            WatchTargetMode.LOCAL -> homeWatchFolderUri.isNotBlank()
        }

    fun toSmbConfig(): SmbWatchConfig = SmbWatchConfig(
        host = smbHost,
        share = smbShare,
        subPath = smbSubPath,
        username = smbUsername,
        password = smbPassword,
        domain = smbDomain,
        anonymous = smbAnonymous,
    )

    fun toCompletedSmbConfig(): SmbWatchConfig? {
        if (integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
            val ms = activeManagedServer
            if (ms != null && ms.smbShareUnc.isNotBlank()) {
                val parsed = SmbWatchConfig.parsePath(ms.smbShareUnc)
                if (parsed != null) {
                    return SmbWatchConfig(
                        host = parsed.first,
                        share = parsed.second,
                        subPath = parsed.third,
                        username = ms.smbUsername.ifBlank { ms.username },
                        password = "",
                        domain = ms.smbDomain,
                        anonymous = ms.smbAnonymous,
                    )
                }
            }
        }
        return SmbWatchConfig.resolveCompletedTarget(toSmbConfig(), smbCompletedPath)
    }

    fun watchTargetHostLabel(): String {
        if (integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
            activeManagedServer?.name?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return when (watchTargetMode) {
            WatchTargetMode.SMB -> activeServer?.name?.trim()?.ifBlank { smbHost.trim() }
                ?: smbHost.trim().ifBlank { "сервер" }
            WatchTargetMode.LOCAL -> homeWatchFolderLabel.trim().ifBlank { "папку" }
        }
    }

    fun serverTabLabel(): String {
        if (integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
            activeManagedServer?.name?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return activeServer?.name?.trim()?.ifBlank { smbHost.trim() }
            ?: smbHost.trim().ifBlank { "Сервер SMB" }
    }
}

@Serializable
data class ExportedServerProfile(
    val id: String,
    val name: String,
    val type: ServerConnectionType = ServerConnectionType.SMB,
    val host: String = "",
    val share: String = "",
    val inboxSubPath: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
    val completedPath: String = "",
    val autoCheckCompleted: Boolean = true,
    val exportFormat: WatchExportFormat = WatchExportFormat.MAGNET,
) {
    fun toServerProfile(resolvedId: String): ServerProfile = ServerProfile(
        id = resolvedId,
        name = name.trim().ifBlank { host.trim().ifBlank { "Сервер" } },
        type = type,
        host = host.trim(),
        share = share.trim().trim('\\', '/'),
        inboxSubPath = inboxSubPath.trim().trim('\\', '/'),
        username = username.trim(),
        domain = domain.trim(),
        anonymous = anonymous,
        completedPath = completedPath.trim(),
        autoCheckCompleted = autoCheckCompleted,
        exportFormat = exportFormat,
    )

    companion object {
        fun fromProfile(profile: ServerProfile, password: String): ExportedServerProfile =
            ExportedServerProfile(
                id = profile.id,
                name = profile.name,
                type = profile.type,
                host = profile.host,
                share = profile.share,
                inboxSubPath = profile.inboxSubPath,
                username = profile.username,
                password = password,
                domain = profile.domain,
                anonymous = profile.anonymous,
                completedPath = profile.completedPath,
                autoCheckCompleted = profile.autoCheckCompleted,
                exportFormat = profile.exportFormat,
            )
    }
}

@Serializable
data class ExportedLibraryProfile(
    val id: String,
    val name: String = "Полка",
    val uncPath: String = "",
    val username: String = "",
    val password: String = "",
    val domain: String = "",
    val anonymous: Boolean = false,
    val enabled: Boolean = true,
) {
    fun toLibraryProfile(resolvedId: String): RemoteLibraryProfile = RemoteLibraryProfile(
        id = resolvedId,
        name = name.trim().ifBlank { "Полка" },
        uncPath = uncPath.trim(),
        username = username.trim(),
        domain = domain.trim(),
        anonymous = anonymous,
        enabled = enabled,
    )

    companion object {
        fun fromProfile(profile: RemoteLibraryProfile, password: String): ExportedLibraryProfile =
            ExportedLibraryProfile(
                id = profile.id,
                name = profile.name,
                uncPath = profile.formattedUnc(),
                username = profile.username,
                password = password,
                domain = profile.domain,
                anonymous = profile.anonymous,
                enabled = profile.enabled,
            )
    }
}

@Serializable
data class ExportedManagedServerProfile(
    val id: String,
    val name: String,
    val clientType: TorrentClientType = TorrentClientType.QBITTORRENT,
    val host: String = "",
    val port: Int = 8080,
    val useHttps: Boolean = false,
    val trustSelfSignedCert: Boolean = false,
    val basePath: String = "",
    val username: String = "",
    val apiPassword: String = "",
    val libraryRootPath: String = "",
    val tempDownloadPath: String = "",
    val category: String = "RuBooks",
    val sendAsTorrentFile: Boolean = false,
    val audioTemplateId: String? = null,
    val ebookTemplateId: String? = null,
    val enabledBookTypes: Set<BookMediaType> = setOf(BookMediaType.AUDIOBOOK),
    val watchFolderUnc: String = "",
    val smbShareUnc: String = "",
    val smbUsername: String = "",
    val smbPassword: String = "",
    val smbDomain: String = "",
    val smbAnonymous: Boolean = false,
    val fetchFilesEnabled: Boolean = true,
) {
    fun toProfile(resolvedId: String): ManagedServerProfile = ManagedServerProfile(
        id = resolvedId,
        name = name.trim().ifBlank { host.trim().ifBlank { "Сервер" } },
        clientType = clientType,
        host = host.trim(),
        port = port.coerceIn(1, 65535),
        useHttps = useHttps,
        trustSelfSignedCert = trustSelfSignedCert,
        basePath = basePath.trim(),
        username = username.trim(),
        libraryRootPath = libraryRootPath.trim(),
        tempDownloadPath = tempDownloadPath.trim(),
        category = category.trim(),
        sendAsTorrentFile = sendAsTorrentFile,
        audioTemplateId = audioTemplateId?.takeIf { it.isNotBlank() },
        ebookTemplateId = ebookTemplateId?.takeIf { it.isNotBlank() },
        enabledBookTypes = enabledBookTypes,
        watchFolderUnc = watchFolderUnc.trim(),
        smbShareUnc = smbShareUnc.trim(),
        smbUsername = smbUsername.trim(),
        smbDomain = smbDomain.trim(),
        smbAnonymous = smbAnonymous,
        fetchFilesEnabled = fetchFilesEnabled,
    ).withInferredFields()

    companion object {
        fun fromProfile(
            profile: ManagedServerProfile,
            apiPassword: String,
            smbPassword: String,
        ): ExportedManagedServerProfile = ExportedManagedServerProfile(
            id = profile.id,
            name = profile.name,
            clientType = profile.clientType,
            host = profile.host,
            port = profile.port,
            useHttps = profile.useHttps,
            trustSelfSignedCert = profile.trustSelfSignedCert,
            basePath = profile.basePath,
            username = profile.username,
            apiPassword = apiPassword,
            libraryRootPath = profile.libraryRootPath,
            tempDownloadPath = profile.tempDownloadPath,
            category = profile.category,
            sendAsTorrentFile = profile.sendAsTorrentFile,
            audioTemplateId = profile.audioTemplateId,
            ebookTemplateId = profile.ebookTemplateId,
            enabledBookTypes = profile.enabledBookTypes,
            watchFolderUnc = profile.watchFolderUnc,
            smbShareUnc = profile.smbShareUnc,
            smbUsername = profile.smbUsername,
            smbPassword = smbPassword,
            smbDomain = profile.smbDomain,
            smbAnonymous = profile.smbAnonymous,
            fetchFilesEnabled = profile.fetchFilesEnabled,
        )
    }
}

@Serializable
data class ExportedBookProgress(
    val bookId: String,
    val title: String,
    val author: String = "",
    val folderPath: String = "",
    val coverPath: String? = null,
    val lastChapterIndex: Int = 0,
    val lastPositionMs: Long = 0L,
    val totalChapters: Int = 0,
    val updatedAtMs: Long = 0L,
) {
    fun toRecord(remappedBookId: String = bookId): BookProgressRecord = BookProgressRecord(
        bookId = remappedBookId,
        title = title,
        author = author,
        folderPath = folderPath,
        coverPath = coverPath,
        lastChapterIndex = lastChapterIndex.coerceAtLeast(0),
        lastPositionMs = lastPositionMs.coerceAtLeast(0L),
        totalChapters = totalChapters.coerceAtLeast(0),
        updatedAtMs = updatedAtMs.coerceAtLeast(0L),
    )

    companion object {
        fun fromRecord(rec: BookProgressRecord): ExportedBookProgress = ExportedBookProgress(
            bookId = rec.bookId,
            title = rec.title,
            author = rec.author,
            folderPath = rec.folderPath,
            coverPath = rec.coverPath,
            lastChapterIndex = rec.lastChapterIndex,
            lastPositionMs = rec.lastPositionMs,
            totalChapters = rec.totalChapters,
            updatedAtMs = rec.updatedAtMs,
        )
    }
}

@Serializable
data class SettingsBackup(
    val app: String = "RuBooks",
    val formatVersion: Int = 1,
    val exportedAtMs: Long = 0L,
    val appVersionName: String = "",
    val appVersionCode: Int = 0,
    val downloadFolderPath: String = "",
    val extraLibraryFolders: List<String> = emptyList(),
    val watchTargetMode: String = WatchTargetMode.LOCAL.name,
    val watchExportFormat: String = WatchExportFormat.MAGNET.name,
    val homeWatchFolderUri: String = "",
    val homeWatchFolderLabel: String = "",
    val homeSyncAutoCheck: Boolean = true,
    val showCovers: Boolean = true,
    val showBookRatings: Boolean = true,
    val networkCoverBypass: Boolean = true,
    val preferredCoversQuality: String = CoversQualityPreset.STANDARD.id,
    val catalogAutoCheckEnabled: Boolean = true,
    val catalogUpdateInterval: String = CatalogUpdateInterval.MONTHLY.id,
    val catalogAutoApplyUpdates: Boolean = false,
    val catalogMirrorMode: String = CatalogMirrorMode.AUTO.id,
    val seederFreshnessHours: Int = 24,
    val historyFilterMonths: Int = 0,
    val alertRules: List<com.rubooks.app.data.model.CatalogAlertRule> = emptyList(),
    val playbackSpeed: Float = 1.0f,
    val rewindSec: Int = 10,
    val forwardSec: Int = 30,
    val wifiOnly: Boolean = false,
    val torrentSeedingMode: String = TorrentSeedingMode.STOP_AFTER_DOWNLOAD.name,
    val serverSortOrder: String = ServerBookSortOrder.RECENT.name,
    val serverSortAscending: Boolean = false,
    val serverOnlyFolders: Boolean = false,
    val expandBookTitles: Boolean = false,
    val catalogSelectedCategory: String? = null,
    val catalogHiddenCategories: List<String> = emptyList(),
    val catalogOnlyWithMagnet: Boolean = true,
    val catalogOnlyWithCover: Boolean = false,
    val catalogSortOrder: String = SortOrder.RECENT.name,
    val catalogSortAscending: Boolean = false,
    val catalogSearchScope: String = CatalogSearchScope.ALL.name,
    val autoSwitchServersByNetwork: Boolean = false,
    val activeServerId: String? = null,
    val servers: List<ExportedServerProfile> = emptyList(),
    val libraryServers: List<ExportedLibraryProfile> = emptyList(),
    val onboardingCompleted: Boolean = true,
    val integrationMode: String = DownloadIntegrationMode.LEGACY_WATCH_FOLDER.name,
    val pathTemplates: List<PathTemplate> = emptyList(),
    val defaultAudioTemplateId: String = PathTemplateEngine.PRESET_AUTHOR_ID,
    val defaultEbookTemplateId: String = PathTemplateEngine.PRESET_AUTHOR_ID,
    val phoneAudioTemplateId: String = PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID,
    val missingValuePolicy: MissingValuePolicyConfig = MissingValuePolicyConfig(),
    val managedServers: List<ExportedManagedServerProfile> = emptyList(),
    val activeManagedServerId: String? = null,
    val playbackHistory: List<ExportedBookProgress> = emptyList(),
    val bookRatings: List<BookRatingRecord> = emptyList(),
    val developerModeEnabled: Boolean = false,
    val devApkUseSmb: Boolean = false,
    val devApkSmbUnc: String = "",
    val devApkSmbUsername: String = "",
    val devApkSmbPassword: String = "",
    val devApkSmbAnonymous: Boolean = false,
    val historySyncEnabled: Boolean = false,
    val historySyncTransport: String = HistorySyncTransport.SMB.name,
    val historySyncPrimaryUnc: String = "",
    val historySyncSecondaryUnc: String = "",
    val historySyncUsername: String = "",
    val historySyncPassword: String = "",
    val historySyncAnonymous: Boolean = true,
    val historySyncWebDavUrl: String = "",
    val historySyncWebDavUsername: String = "",
    val historySyncWebDavPassword: String = "",
    val historySyncGoogleClientId: String = "",
    val historySyncGoogleClientSecret: String = "",
    val historySyncGoogleEmail: String = "",
    val historySyncAutoPrefetchLatest: Boolean = false,
)

data class SettingsImportSummary(
    val serverCount: Int,
    val extraFolderCount: Int,
    val activeServerName: String?,
    val libraryCount: Int = 0,
    val historyCount: Int = 0,
    val playbackHistory: List<BookProgressRecord> = emptyList(),
    val ratingsCount: Int = 0,
    val bookRatings: List<BookRatingRecord> = emptyList(),
)

class SettingsRepository internal constructor(
    private val store: DataStore<Preferences>,
    private val secretStore: ServerSecretStore,
    private val defaultDownloadPathProvider: () -> String,
    private val defaultWatchPathProvider: () -> String,
    private val existingLocalDataChecker: () -> Boolean,
) {
    constructor(context: Context) : this(
        store = context.dataStore,
        secretStore = KeystoreServerSecretStore(context),
        defaultDownloadPathProvider = { computeDefaultDownloadDir(context).absolutePath },
        defaultWatchPathProvider = { computeDefaultWatchDir(context).absolutePath },
        existingLocalDataChecker = { hasExistingLocalCatalog(context) },
    )

    private object Keys {
        val DOWNLOAD_FOLDER = stringPreferencesKey("download_folder")
        val EXTRA_FOLDERS = stringSetPreferencesKey("extra_folders")
        val WATCH_TARGET_MODE = stringPreferencesKey("watch_target_mode")
        val WATCH_EXPORT_FORMAT = stringPreferencesKey("watch_export_format")
        val WATCH_FOLDER_URI = stringPreferencesKey("watch_folder_uri")
        val WATCH_FOLDER_LABEL = stringPreferencesKey("watch_folder_label")
        val SMB_HOST = stringPreferencesKey("smb_host")
        val SMB_SHARE = stringPreferencesKey("smb_share")
        val SMB_SUB_PATH = stringPreferencesKey("smb_sub_path")
        val SMB_USERNAME = stringPreferencesKey("smb_username")
        val SMB_PASSWORD = stringPreferencesKey("smb_password")
        val SMB_DOMAIN = stringPreferencesKey("smb_domain")
        val SMB_ANONYMOUS = booleanPreferencesKey("smb_anonymous")
        val SMB_COMPLETED_PATH = stringPreferencesKey("smb_completed_path")
        val HOME_SYNC_AUTO_CHECK = booleanPreferencesKey("home_sync_auto_check")
        val SHOW_COVERS = booleanPreferencesKey("show_covers")
        val SHOW_BOOK_RATINGS = booleanPreferencesKey("show_book_ratings")
        val NETWORK_COVER_BYPASS = booleanPreferencesKey("network_cover_bypass")
        val PREFERRED_COVERS_QUALITY = stringPreferencesKey("preferred_covers_quality")
        val CATALOG_RELEASE_TAG = stringPreferencesKey("catalog_release_tag")
        val CATALOG_AUTO_CHECK_ENABLED = booleanPreferencesKey("catalog_auto_check_enabled")
        val CATALOG_UPDATE_INTERVAL = stringPreferencesKey("catalog_update_interval")
        val CATALOG_AUTO_APPLY_UPDATES = booleanPreferencesKey("catalog_auto_apply_updates")
        val LAST_CATALOG_UPDATE_CHECK_MS = longPreferencesKey("last_catalog_update_check_ms")
        val LAST_APP_UPDATE_CHECK_MS = longPreferencesKey("last_app_update_check_ms")
        val CATALOG_MIRROR_MODE = stringPreferencesKey("catalog_mirror_mode")
        val SEEDER_FRESHNESS_HOURS = intPreferencesKey("seeder_freshness_hours")
        val HISTORY_FILTER_MONTHS = intPreferencesKey("history_filter_months")
        val CATALOG_ALERT_RULES_JSON = stringPreferencesKey("catalog_alert_rules_json")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val REWIND_SEC = intPreferencesKey("rewind_sec")
        val FORWARD_SEC = intPreferencesKey("forward_sec")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val WARM_UP_LOCAL_DHT = booleanPreferencesKey("warm_up_local_dht")
        val TORRENT_SEEDING_MODE = stringPreferencesKey("torrent_seeding_mode")

        // v2 multi-server & onboarding
        val SERVER_PROFILES_JSON = stringPreferencesKey("server_profiles_json")
        val ACTIVE_SERVER_ID = stringPreferencesKey("active_server_id")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ONBOARDING_STEP = stringPreferencesKey("onboarding_step")
        val ONBOARDING_USE_SERVER = stringPreferencesKey("onboarding_use_server")
        val LEGACY_MIGRATED = booleanPreferencesKey("legacy_v2_migrated")
        val SERVER_SORT_ORDER = stringPreferencesKey("server_sort_order")
        val SERVER_SORT_ASCENDING = booleanPreferencesKey("server_sort_ascending")
        val SERVER_ONLY_FOLDERS = booleanPreferencesKey("server_only_folders")
        val EXPAND_BOOK_TITLES = booleanPreferencesKey("expand_book_titles")
        val CATALOG_SELECTED_CATEGORY = stringPreferencesKey("catalog_selected_category")
        val CATALOG_HIDDEN_CATEGORIES = stringSetPreferencesKey("catalog_hidden_categories")
        val CATALOG_ONLY_WITH_MAGNET = booleanPreferencesKey("catalog_only_with_magnet")
        val CATALOG_ONLY_WITH_COVER = booleanPreferencesKey("catalog_only_with_cover")
        val CATALOG_SORT_ORDER = stringPreferencesKey("catalog_sort_order")
        val CATALOG_SORT_ASCENDING = booleanPreferencesKey("catalog_sort_ascending")
        val CATALOG_SEARCH_SCOPE = stringPreferencesKey("catalog_search_scope")
        val AUTO_SWITCH_SERVERS_BY_NETWORK = booleanPreferencesKey("auto_switch_servers_by_network")
        val LIBRARY_PROFILES_JSON = stringPreferencesKey("library_profiles_json")

        // Isolated Torrent Server & Storage Manager keys
        val TSM_INTEGRATION_MODE = stringPreferencesKey("tsm_integration_mode")
        val TSM_TEMPLATES_JSON = stringPreferencesKey("tsm_templates_json")
        val TSM_DEFAULT_AUDIO_TEMPLATE_ID = stringPreferencesKey("tsm_default_audio_template_id")
        val TSM_DEFAULT_EBOOK_TEMPLATE_ID = stringPreferencesKey("tsm_default_ebook_template_id")
        val PHONE_AUDIO_TEMPLATE_ID = stringPreferencesKey("phone_audio_template_id")
        val TSM_MISSING_POLICY_JSON = stringPreferencesKey("tsm_missing_policy_json")
        val TSM_MANAGED_SERVERS_JSON = stringPreferencesKey("tsm_managed_servers_json")
        val TSM_ACTIVE_MANAGED_SERVER_ID = stringPreferencesKey("tsm_active_managed_server_id")
        val DEV_MODE_ENABLED = booleanPreferencesKey("dev_mode_enabled")
        val DEV_APK_USE_SMB = booleanPreferencesKey("dev_apk_use_smb")
        val DEV_APK_SMB_UNC = stringPreferencesKey("dev_apk_smb_unc")
        val DEV_APK_SMB_USERNAME = stringPreferencesKey("dev_apk_smb_username")
        val DEV_APK_SMB_ANONYMOUS = booleanPreferencesKey("dev_apk_smb_anonymous")
        val HISTORY_SYNC_ENABLED = booleanPreferencesKey("history_sync_enabled")
        val HISTORY_SYNC_TRANSPORT = stringPreferencesKey("history_sync_transport")
        val HISTORY_SYNC_PRIMARY_UNC = stringPreferencesKey("history_sync_primary_unc")
        val HISTORY_SYNC_SECONDARY_UNC = stringPreferencesKey("history_sync_secondary_unc")
        val HISTORY_SYNC_USERNAME = stringPreferencesKey("history_sync_username")
        val HISTORY_SYNC_ANONYMOUS = booleanPreferencesKey("history_sync_anonymous")
        val HISTORY_SYNC_WEBDAV_URL = stringPreferencesKey("history_sync_webdav_url")
        val HISTORY_SYNC_WEBDAV_USERNAME = stringPreferencesKey("history_sync_webdav_username")
        val HISTORY_SYNC_GOOGLE_CLIENT_ID = stringPreferencesKey("history_sync_google_client_id")
        val HISTORY_SYNC_GOOGLE_EMAIL = stringPreferencesKey("history_sync_google_email")
        val HISTORY_SYNC_AUTO_PREFETCH_LATEST = booleanPreferencesKey("history_sync_auto_prefetch_latest")
        val HISTORY_SYNC_DEVICE_ID = stringPreferencesKey("history_sync_device_id")

        val LEGACY_DETECTION_KEYS = listOf(
            DOWNLOAD_FOLDER,
            EXTRA_FOLDERS,
            WATCH_TARGET_MODE,
            WATCH_EXPORT_FORMAT,
            WATCH_FOLDER_URI,
            SMB_HOST,
            SMB_SHARE,
            SMB_COMPLETED_PATH,
            CATALOG_RELEASE_TAG,
            PLAYBACK_SPEED,
            WIFI_ONLY,
            SHOW_COVERS,
            NETWORK_COVER_BYPASS,
        )
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val backupJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val initMutex = Mutex()
    @Volatile
    private var initialized = false

    val settingsFlow: Flow<AppSettings> = store.data
        .onStart { ensureInitialized() }
        .map { prefs -> mapPreferencesToSettings(prefs) }

    suspend fun ensureInitialized() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            store.edit { prefs ->
                migrateLegacyPreferencesLocked(prefs)
            }
            initialized = true
        }
    }

    private fun migrateLegacyPreferencesLocked(prefs: MutablePreferences) {
        if (prefs[Keys.LEGACY_MIGRATED] == true) return

        val hasLegacyPrefs = Keys.LEGACY_DETECTION_KEYS.any { prefs.contains(it) }
        val existingUser = hasLegacyPrefs || existingLocalDataChecker()

        val existingProfilesJson = prefs[Keys.SERVER_PROFILES_JSON]
        val legacyHost = prefs[Keys.SMB_HOST]?.trim().orEmpty()
        val legacyShare = prefs[Keys.SMB_SHARE]?.trim()?.trim('\\', '/').orEmpty()

        if (existingProfilesJson.isNullOrBlank() && legacyHost.isNotEmpty() && legacyShare.isNotEmpty()) {
            val rawFormat = prefs[Keys.WATCH_EXPORT_FORMAT] ?: WatchExportFormat.MAGNET.name
            val format = runCatching { WatchExportFormat.valueOf(rawFormat) }.getOrDefault(WatchExportFormat.MAGNET)
            val profileId = "srv_${UUID.randomUUID()}"
            val legacyProfile = ServerProfile(
                id = profileId,
                name = "Дом",
                type = ServerConnectionType.SMB,
                host = legacyHost,
                share = legacyShare,
                inboxSubPath = prefs[Keys.SMB_SUB_PATH]?.trim()?.trim('\\', '/').orEmpty(),
                username = prefs[Keys.SMB_USERNAME]?.trim().orEmpty(),
                domain = prefs[Keys.SMB_DOMAIN]?.trim().orEmpty(),
                anonymous = prefs[Keys.SMB_ANONYMOUS] ?: false,
                completedPath = prefs[Keys.SMB_COMPLETED_PATH]?.trim().orEmpty(),
                autoCheckCompleted = prefs[Keys.HOME_SYNC_AUTO_CHECK] ?: true,
                exportFormat = format,
            )
            val legacyPassword = prefs[Keys.SMB_PASSWORD].orEmpty()
            if (legacyPassword.isNotEmpty()) {
                secretStore.setPassword(profileId, legacyPassword)
            }
            prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(listOf(legacyProfile))
            val rawMode = prefs[Keys.WATCH_TARGET_MODE] ?: WatchTargetMode.SMB.name
            if (rawMode == WatchTargetMode.SMB.name) {
                prefs[Keys.ACTIVE_SERVER_ID] = profileId
                prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.SMB.name
            }
        } else if (existingProfilesJson.isNullOrBlank() && prefs[Keys.WATCH_TARGET_MODE] == WatchTargetMode.SMB.name) {
            // Invalid empty SMB leftover: fallback cleanly
            prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.LOCAL.name
        }

        // Remove raw plaintext password from Preferences DataStore after migrating to Keystore
        if (prefs.contains(Keys.SMB_PASSWORD)) {
            prefs.remove(Keys.SMB_PASSWORD)
        }

        if (!prefs.contains(Keys.ONBOARDING_COMPLETED)) {
            prefs[Keys.ONBOARDING_COMPLETED] = existingUser
            if (!existingUser && !prefs.contains(Keys.ONBOARDING_STEP)) {
                prefs[Keys.ONBOARDING_STEP] = OnboardingStep.WELCOME.name
            }
        }

        prefs[Keys.LEGACY_MIGRATED] = true
    }

    private fun mapPreferencesToSettings(prefs: Preferences): AppSettings {
        val rawMode = prefs[Keys.WATCH_TARGET_MODE] ?: WatchTargetMode.LOCAL.name
        val mode = runCatching { WatchTargetMode.valueOf(rawMode) }.getOrDefault(WatchTargetMode.LOCAL)
        val rawFormat = prefs[Keys.WATCH_EXPORT_FORMAT] ?: WatchExportFormat.MAGNET.name
        val defaultExportFormat = runCatching { WatchExportFormat.valueOf(rawFormat) }.getOrDefault(WatchExportFormat.MAGNET)

        val profiles = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON])
        val savedActiveId = prefs[Keys.ACTIVE_SERVER_ID]?.takeIf { id ->
            id.isNotBlank() && profiles.any { it.id == id }
        }
        val activeProfile = profiles.firstOrNull { it.id == savedActiveId }

        val effectiveMode = when {
            activeProfile != null && mode == WatchTargetMode.SMB -> WatchTargetMode.SMB
            activeProfile != null && prefs[Keys.WATCH_FOLDER_URI].isNullOrBlank() && !prefs.contains(Keys.WATCH_TARGET_MODE) -> WatchTargetMode.SMB
            else -> mode
        }

        val effectivePassword = if (activeProfile != null) {
            secretStore.getPassword(activeProfile.id)
        } else {
            prefs[Keys.SMB_PASSWORD] ?: ""
        }

        val onboardingStep = runCatching {
            OnboardingStep.valueOf(prefs[Keys.ONBOARDING_STEP] ?: OnboardingStep.WELCOME.name)
        }.getOrDefault(OnboardingStep.WELCOME)

        val useServer = when (prefs[Keys.ONBOARDING_USE_SERVER]) {
            "true" -> true
            "false" -> false
            else -> null
        }

        val useProfileFields = activeProfile != null && effectiveMode == WatchTargetMode.SMB

        return AppSettings(
            isLoaded = true,
            downloadFolderPath = prefs[Keys.DOWNLOAD_FOLDER] ?: defaultDownloadPathProvider(),
            extraLibraryFolders = prefs[Keys.EXTRA_FOLDERS] ?: emptySet(),
            watchTargetMode = effectiveMode,
            watchExportFormat = if (activeProfile != null && useProfileFields) activeProfile.exportFormat else defaultExportFormat,
            homeWatchFolderUri = prefs[Keys.WATCH_FOLDER_URI] ?: "",
            homeWatchFolderLabel = prefs[Keys.WATCH_FOLDER_LABEL] ?: "",
            smbHost = if (activeProfile != null && useProfileFields) activeProfile.host else "",
            smbShare = if (activeProfile != null && useProfileFields) activeProfile.share else "",
            smbSubPath = if (activeProfile != null && useProfileFields) activeProfile.inboxSubPath else "",
            smbUsername = if (activeProfile != null && useProfileFields) activeProfile.username else "",
            smbPassword = if (useProfileFields) effectivePassword else "",
            smbDomain = if (activeProfile != null && useProfileFields) activeProfile.domain else "",
            smbAnonymous = if (activeProfile != null && useProfileFields) activeProfile.anonymous else false,
            smbCompletedPath = if (activeProfile != null && useProfileFields) activeProfile.completedPath else "",
            homeSyncAutoCheck = if (activeProfile != null && useProfileFields) activeProfile.autoCheckCompleted else (prefs[Keys.HOME_SYNC_AUTO_CHECK] ?: true),
            showCovers = prefs[Keys.SHOW_COVERS] ?: true,
            showBookRatings = prefs[Keys.SHOW_BOOK_RATINGS] ?: true,
            networkCoverBypass = prefs[Keys.NETWORK_COVER_BYPASS] ?: true,
            preferredCoversQuality = CoversQualityPreset.fromId(prefs[Keys.PREFERRED_COVERS_QUALITY]),
            catalogReleaseTag = prefs[Keys.CATALOG_RELEASE_TAG] ?: "",
            catalogAutoCheckEnabled = prefs[Keys.CATALOG_AUTO_CHECK_ENABLED] ?: true,
            catalogUpdateInterval = CatalogUpdateInterval.fromId(prefs[Keys.CATALOG_UPDATE_INTERVAL]),
            catalogAutoApplyUpdates = prefs[Keys.CATALOG_AUTO_APPLY_UPDATES] ?: false,
            lastCatalogUpdateCheckMs = prefs[Keys.LAST_CATALOG_UPDATE_CHECK_MS] ?: 0L,
            lastAppUpdateCheckMs = prefs[Keys.LAST_APP_UPDATE_CHECK_MS] ?: 0L,
            catalogMirrorMode = CatalogMirrorMode.fromId(prefs[Keys.CATALOG_MIRROR_MODE]),
            seederFreshnessHours = prefs[Keys.SEEDER_FRESHNESS_HOURS] ?: 24,
            historyFilterMonths = prefs[Keys.HISTORY_FILTER_MONTHS] ?: 0,
            alertRules = prefs[Keys.CATALOG_ALERT_RULES_JSON]
                ?.takeIf { it.isNotBlank() }
                ?.let { raw ->
                    runCatching {
                        json.decodeFromString<List<com.rubooks.app.data.model.CatalogAlertRule>>(raw)
                    }.getOrDefault(emptyList())
                } ?: emptyList(),
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            rewindSec = prefs[Keys.REWIND_SEC] ?: 10,
            forwardSec = prefs[Keys.FORWARD_SEC] ?: 30,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            warmUpLocalDhtOnStart = prefs[Keys.WARM_UP_LOCAL_DHT] ?: true,
            torrentSeedingMode = runCatching {
                TorrentSeedingMode.valueOf(prefs[Keys.TORRENT_SEEDING_MODE] ?: TorrentSeedingMode.STOP_AFTER_DOWNLOAD.name)
            }.getOrDefault(TorrentSeedingMode.STOP_AFTER_DOWNLOAD),
            servers = profiles,
            activeServerId = savedActiveId,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            onboardingStep = onboardingStep,
            onboardingUseServer = useServer,
            serverSortOrder = runCatching {
                ServerBookSortOrder.valueOf(prefs[Keys.SERVER_SORT_ORDER] ?: ServerBookSortOrder.RECENT.name)
            }.getOrDefault(ServerBookSortOrder.RECENT),
            serverSortAscending = prefs[Keys.SERVER_SORT_ASCENDING] ?: false,
            serverOnlyFolders = prefs[Keys.SERVER_ONLY_FOLDERS] ?: false,
            expandBookTitles = prefs[Keys.EXPAND_BOOK_TITLES] ?: false,
            catalogSelectedCategory = prefs[Keys.CATALOG_SELECTED_CATEGORY]?.takeIf { it.isNotBlank() },
            catalogHiddenCategories = prefs[Keys.CATALOG_HIDDEN_CATEGORIES] ?: emptySet(),
            catalogOnlyWithMagnet = prefs[Keys.CATALOG_ONLY_WITH_MAGNET] ?: true,
            catalogOnlyWithCover = prefs[Keys.CATALOG_ONLY_WITH_COVER] ?: false,
            catalogSortOrder = runCatching {
                SortOrder.valueOf(prefs[Keys.CATALOG_SORT_ORDER] ?: SortOrder.RECENT.name)
            }.getOrDefault(SortOrder.RECENT),
            catalogSortAscending = prefs[Keys.CATALOG_SORT_ASCENDING] ?: false,
            catalogSearchScope = runCatching {
                CatalogSearchScope.valueOf(prefs[Keys.CATALOG_SEARCH_SCOPE] ?: CatalogSearchScope.ALL.name)
            }.getOrDefault(CatalogSearchScope.ALL),
            autoSwitchServersByNetwork = prefs[Keys.AUTO_SWITCH_SERVERS_BY_NETWORK] ?: false,
            libraryServers = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON]),
            integrationMode = runCatching {
                DownloadIntegrationMode.valueOf(
                    prefs[Keys.TSM_INTEGRATION_MODE] ?: DownloadIntegrationMode.LEGACY_WATCH_FOLDER.name,
                )
            }.getOrDefault(DownloadIntegrationMode.LEGACY_WATCH_FOLDER),
            pathTemplates = decodePathTemplates(prefs[Keys.TSM_TEMPLATES_JSON]),
            defaultAudioTemplateId = prefs[Keys.TSM_DEFAULT_AUDIO_TEMPLATE_ID]?.takeIf { it.isNotBlank() }
                ?: PathTemplateEngine.PRESET_AUTHOR_ID,
            defaultEbookTemplateId = prefs[Keys.TSM_DEFAULT_EBOOK_TEMPLATE_ID]?.takeIf { it.isNotBlank() }
                ?: PathTemplateEngine.PRESET_AUTHOR_ID,
            phoneAudioTemplateId = prefs[Keys.PHONE_AUDIO_TEMPLATE_ID]?.takeIf { it.isNotBlank() }
                ?: PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID,
            missingValuePolicy = decodeMissingPolicy(prefs[Keys.TSM_MISSING_POLICY_JSON]),
            managedServers = decodeManagedServers(prefs[Keys.TSM_MANAGED_SERVERS_JSON]),
            activeManagedServerId = prefs[Keys.TSM_ACTIVE_MANAGED_SERVER_ID]?.takeIf { it.isNotBlank() },
            developerModeEnabled = prefs[Keys.DEV_MODE_ENABLED] ?: false,
            devApkUseSmb = prefs[Keys.DEV_APK_USE_SMB] ?: false,
            devApkSmbUnc = prefs[Keys.DEV_APK_SMB_UNC] ?: "",
            devApkSmbUsername = prefs[Keys.DEV_APK_SMB_USERNAME] ?: "",
            devApkSmbAnonymous = prefs[Keys.DEV_APK_SMB_ANONYMOUS] ?: false,
            historySyncEnabled = prefs[Keys.HISTORY_SYNC_ENABLED] ?: false,
            historySyncTransport = prefs[Keys.HISTORY_SYNC_TRANSPORT]?.let { raw ->
                runCatching { HistorySyncTransport.valueOf(raw) }.getOrDefault(HistorySyncTransport.SMB)
            } ?: HistorySyncTransport.SMB,
            historySyncPrimaryUnc = prefs[Keys.HISTORY_SYNC_PRIMARY_UNC] ?: "",
            historySyncSecondaryUnc = prefs[Keys.HISTORY_SYNC_SECONDARY_UNC] ?: "",
            historySyncUsername = prefs[Keys.HISTORY_SYNC_USERNAME] ?: "",
            historySyncAnonymous = prefs[Keys.HISTORY_SYNC_ANONYMOUS] ?: true,
            historySyncWebDavUrl = prefs[Keys.HISTORY_SYNC_WEBDAV_URL] ?: "",
            historySyncWebDavUsername = prefs[Keys.HISTORY_SYNC_WEBDAV_USERNAME] ?: "",
            historySyncGoogleClientId = prefs[Keys.HISTORY_SYNC_GOOGLE_CLIENT_ID] ?: "",
            historySyncGoogleEmail = prefs[Keys.HISTORY_SYNC_GOOGLE_EMAIL] ?: "",
            historySyncAutoPrefetchLatest = prefs[Keys.HISTORY_SYNC_AUTO_PREFETCH_LATEST] ?: false,
            historySyncDeviceId = prefs[Keys.HISTORY_SYNC_DEVICE_ID] ?: "",
        )
    }

    private fun decodeManagedServers(raw: String?): List<ManagedServerProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<ManagedServerProfile>>(raw) }.getOrDefault(emptyList())
    }

    private fun encodeManagedServers(servers: List<ManagedServerProfile>): String =
        json.encodeToString(servers)

    private fun decodePathTemplates(raw: String?): List<PathTemplate> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<PathTemplate>>(raw) }.getOrDefault(emptyList())
    }

    private fun encodePathTemplates(templates: List<PathTemplate>): String =
        json.encodeToString(templates.filterNot { it.isBuiltIn })

    private fun decodeMissingPolicy(raw: String?): MissingValuePolicyConfig {
        if (raw.isNullOrBlank()) return MissingValuePolicyConfig()
        return runCatching { json.decodeFromString<MissingValuePolicyConfig>(raw) }.getOrDefault(MissingValuePolicyConfig())
    }

    private fun decodeProfiles(raw: String?): List<ServerProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<ServerProfile>>(raw) }.getOrDefault(emptyList())
    }

    private fun encodeProfiles(profiles: List<ServerProfile>): String =
        json.encodeToString(profiles)

    private fun decodeLibraryProfiles(raw: String?): List<RemoteLibraryProfile> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<RemoteLibraryProfile>>(raw) }.getOrDefault(emptyList())
    }

    private fun encodeLibraryProfiles(profiles: List<RemoteLibraryProfile>): String =
        json.encodeToString(profiles)

    fun defaultDownloadDir(): File = File(defaultDownloadPathProvider()).apply { mkdirs() }

    fun defaultWatchDir(): File = File(defaultWatchPathProvider()).apply { mkdirs() }

    suspend fun getSnapshot(): AppSettings {
        ensureInitialized()
        return store.data.map { mapPreferencesToSettings(it) }.first()
    }

    suspend fun setDownloadFolder(path: String) {
        ensureInitialized()
        store.edit { it[Keys.DOWNLOAD_FOLDER] = path }
    }

    suspend fun addExtraLibraryFolder(path: String) {
        ensureInitialized()
        store.edit { prefs ->
            val current = prefs[Keys.EXTRA_FOLDERS] ?: emptySet()
            prefs[Keys.EXTRA_FOLDERS] = current + path
        }
    }

    suspend fun removeExtraLibraryFolder(path: String) {
        ensureInitialized()
        store.edit { prefs ->
            val current = prefs[Keys.EXTRA_FOLDERS] ?: emptySet()
            prefs[Keys.EXTRA_FOLDERS] = current - path
        }
    }

    suspend fun setWatchTargetMode(mode: WatchTargetMode) {
        ensureInitialized()
        store.edit { prefs ->
            prefs[Keys.WATCH_TARGET_MODE] = mode.name
            if (mode == WatchTargetMode.SMB && prefs[Keys.ACTIVE_SERVER_ID].isNullOrBlank()) {
                val firstId = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON]).firstOrNull()?.id
                if (firstId != null) {
                    prefs[Keys.ACTIVE_SERVER_ID] = firstId
                }
            }
        }
    }

    suspend fun setWatchExportFormat(format: WatchExportFormat) {
        ensureInitialized()
        store.edit { prefs ->
            prefs[Keys.WATCH_EXPORT_FORMAT] = format.name
            val activeId = prefs[Keys.ACTIVE_SERVER_ID]
            if (!activeId.isNullOrBlank()) {
                val updated = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON]).map {
                    if (it.id == activeId) it.copy(exportFormat = format) else it
                }
                prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(updated)
            }
        }
    }

    suspend fun setWatchFolder(uri: String, label: String) {
        ensureInitialized()
        store.edit {
            it[Keys.WATCH_TARGET_MODE] = WatchTargetMode.LOCAL.name
            it[Keys.WATCH_FOLDER_URI] = uri
            it[Keys.WATCH_FOLDER_LABEL] = label
            it[Keys.ACTIVE_SERVER_ID] = ""
        }
    }

    suspend fun clearLocalWatchFolder() {
        ensureInitialized()
        store.edit {
            it.remove(Keys.WATCH_FOLDER_URI)
            it.remove(Keys.WATCH_FOLDER_LABEL)
        }
    }

    suspend fun saveServerProfile(
        draft: ServerDraft,
        verification: ServerVerificationState? = null,
    ): ServerProfile {
        ensureInitialized()
        val id = draft.id?.takeIf { it.isNotBlank() } ?: "srv_${UUID.randomUUID()}"
        val status = when (verification?.isOverallSuccess) {
            true -> ServerConnectionStatus.CONNECTED
            false -> ServerConnectionStatus.ERROR
            null -> ServerConnectionStatus.UNKNOWN
        }
        val statusMessage = verification?.summaryMessage().orEmpty()
        val checkedAt = if (verification?.isOverallSuccess != null) System.currentTimeMillis() else 0L

        var savedProfile = draft.toProfile(id, status, statusMessage, checkedAt)
        secretStore.setPassword(id, draft.password)

        store.edit { prefs ->
            val current = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON])
            val existing = current.firstOrNull { it.id == id }
            if (verification?.isOverallSuccess == null && existing != null) {
                savedProfile = savedProfile.copy(
                    lastStatus = existing.lastStatus,
                    lastStatusMessage = existing.lastStatusMessage,
                    lastCheckedAtMs = existing.lastCheckedAtMs,
                )
            }
            val updatedList = if (existing != null) {
                current.map { if (it.id == id) savedProfile else it }
            } else {
                current + savedProfile
            }
            prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(updatedList)
            if (draft.setAsActive || prefs[Keys.ACTIVE_SERVER_ID].isNullOrBlank()) {
                prefs[Keys.ACTIVE_SERVER_ID] = id
                prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.SMB.name
            }
        }
        return savedProfile
    }

    suspend fun setActiveServer(serverId: String?) {
        ensureInitialized()
        store.edit { prefs ->
            val cleanId = serverId?.trim().orEmpty()
            if (cleanId.isEmpty()) {
                prefs[Keys.ACTIVE_SERVER_ID] = ""
                prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.LOCAL.name
            } else {
                val profiles = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON])
                if (profiles.any { it.id == cleanId }) {
                    prefs[Keys.ACTIVE_SERVER_ID] = cleanId
                    prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.SMB.name
                }
            }
        }
    }

    suspend fun deleteServerProfile(serverId: String) {
        ensureInitialized()
        secretStore.deletePassword(serverId)
        store.edit { prefs ->
            val remaining = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON]).filterNot { it.id == serverId }
            prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(remaining)
            if (prefs[Keys.ACTIVE_SERVER_ID] == serverId) {
                val fallback = remaining.firstOrNull()
                if (fallback != null) {
                    prefs[Keys.ACTIVE_SERVER_ID] = fallback.id
                } else {
                    prefs[Keys.ACTIVE_SERVER_ID] = ""
                    prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.LOCAL.name
                }
            }
        }
    }

    suspend fun duplicateServerProfile(serverId: String): ServerProfile? {
        ensureInitialized()
        var duplicated: ServerProfile? = null
        store.edit { prefs ->
            val current = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON])
            val source = current.firstOrNull { it.id == serverId } ?: return@edit
            val newId = "srv_${UUID.randomUUID()}"
            val copy = source.copy(
                id = newId,
                name = "${source.name} (копия)",
                lastStatus = ServerConnectionStatus.UNKNOWN,
                lastStatusMessage = "",
                lastCheckedAtMs = 0L,
            )
            val pwd = secretStore.getPassword(source.id)
            if (pwd.isNotEmpty()) {
                secretStore.setPassword(newId, pwd)
            }
            prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(current + copy)
            duplicated = copy
        }
        return duplicated
    }

    suspend fun updateServerStatus(
        serverId: String,
        status: ServerConnectionStatus,
        message: String,
    ) {
        ensureInitialized()
        store.edit { prefs ->
            val updated = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON]).map {
                if (it.id == serverId) {
                    it.copy(
                        lastStatus = status,
                        lastStatusMessage = message,
                        lastCheckedAtMs = System.currentTimeMillis(),
                    )
                } else {
                    it
                }
            }
            prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(updated)
        }
    }

    fun getServerPassword(serverId: String): String = secretStore.getPassword(serverId)

    fun getLibraryPassword(libraryId: String): String = secretStore.getPassword(libraryId)

    suspend fun resolveEffectiveCompletedSmbConfig(): SmbWatchConfig? {
        val snap = getSnapshot()
        if (snap.integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
            snap.activeManagedServer?.let { ms ->
                resolveManagedServerSmbConfig(ms)?.let { return it }
            }
        }
        return snap.toCompletedSmbConfig()
    }

    suspend fun resolveSmbConfigBySourceId(sourceId: String?): SmbWatchConfig? {
        val cleanId = sourceId?.trim().orEmpty()
        val snap = getSnapshot()
        if (cleanId.isEmpty()) {
            return resolveEffectiveCompletedSmbConfig()
        }
        snap.libraryServers.firstOrNull { it.id == cleanId }?.let { lib ->
            return lib.toSmbConfig(secretStore.getPassword(lib.id))
        }
        snap.servers.firstOrNull { it.id == cleanId }?.let { srv ->
            return srv.toCompletedSmbConfig(secretStore.getPassword(srv.id))
        }
        snap.managedServers.firstOrNull { it.id == cleanId }?.let { ms ->
            return resolveManagedServerSmbConfig(ms)
        }
        return snap.toCompletedSmbConfig()
    }

    fun resolveManagedServerSmbConfig(profile: ManagedServerProfile): SmbWatchConfig? {
        val parsed = SmbWatchConfig.parsePath(profile.smbShareUnc) ?: return null
        return SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = profile.smbUsername.trim().ifBlank { profile.username.trim() },
            password = getManagedServerSmbPassword(profile.id),
            domain = profile.smbDomain.trim(),
            anonymous = profile.smbAnonymous,
        )
    }

    suspend fun saveLibraryProfile(
        draft: RemoteLibraryDraft,
        verification: RemoteLibraryVerificationState? = null,
    ): RemoteLibraryProfile {
        ensureInitialized()
        val id = draft.id?.takeIf { it.isNotBlank() } ?: "lib_${UUID.randomUUID()}"
        val status = when (verification?.isOk) {
            true -> ServerConnectionStatus.CONNECTED
            false -> ServerConnectionStatus.ERROR
            null -> ServerConnectionStatus.UNKNOWN
        }
        val statusMessage = verification?.message.orEmpty()
        val checkedAt = if (verification?.isOk != null) System.currentTimeMillis() else 0L

        var saved = draft.toProfile(id, status, statusMessage, checkedAt)
        if (draft.password.isNotEmpty()) {
            secretStore.setPassword(id, draft.password)
        } else {
            secretStore.deletePassword(id)
        }

        store.edit { prefs ->
            val current = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON])
            val existing = current.firstOrNull { it.id == id }
            if (verification?.isOk == null && existing != null) {
                saved = saved.copy(
                    lastStatus = existing.lastStatus,
                    lastStatusMessage = existing.lastStatusMessage,
                    lastCheckedAtMs = existing.lastCheckedAtMs,
                )
            }
            val updated = if (existing != null) {
                current.map { if (it.id == id) saved else it }
            } else {
                current + saved
            }
            prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(updated)
        }
        return saved
    }

    suspend fun setLibraryEnabled(libraryId: String, enabled: Boolean) {
        ensureInitialized()
        store.edit { prefs ->
            val updated = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON]).map {
                if (it.id == libraryId) it.copy(enabled = enabled) else it
            }
            prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(updated)
        }
    }

    suspend fun deleteLibraryProfile(libraryId: String) {
        ensureInitialized()
        secretStore.deletePassword(libraryId)
        store.edit { prefs ->
            val remaining = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON]).filterNot { it.id == libraryId }
            prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(remaining)
        }
    }

    suspend fun duplicateLibraryProfile(libraryId: String): RemoteLibraryProfile? {
        ensureInitialized()
        var duplicated: RemoteLibraryProfile? = null
        store.edit { prefs ->
            val current = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON])
            val source = current.firstOrNull { it.id == libraryId } ?: return@edit
            val newId = "lib_${UUID.randomUUID()}"
            val copy = source.copy(
                id = newId,
                name = "${source.name} (копия)",
                lastStatus = ServerConnectionStatus.UNKNOWN,
                lastStatusMessage = "",
                lastCheckedAtMs = 0L,
            )
            val pwd = secretStore.getPassword(source.id)
            if (pwd.isNotEmpty()) {
                secretStore.setPassword(newId, pwd)
            }
            prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(current + copy)
            duplicated = copy
        }
        return duplicated
    }

    suspend fun updateLibraryStatus(
        libraryId: String,
        status: ServerConnectionStatus,
        message: String,
    ) {
        ensureInitialized()
        store.edit { prefs ->
            val updated = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON]).map {
                if (it.id == libraryId) {
                    it.copy(
                        lastStatus = status,
                        lastStatusMessage = message,
                        lastCheckedAtMs = System.currentTimeMillis(),
                    )
                } else {
                    it
                }
            }
            prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(updated)
        }
    }

    suspend fun setSmbConfig(config: SmbWatchConfig, activateSmbMode: Boolean = true) {
        ensureInitialized()
        val snapshot = getSnapshot()
        val targetId = snapshot.activeServerId ?: snapshot.servers.firstOrNull()?.id
        val current = snapshot.servers.firstOrNull { it.id == targetId }
        val draft = ServerDraft(
            id = targetId,
            name = current?.name ?: "Дом",
            host = config.host,
            share = config.share,
            inboxSubPath = config.subPath,
            username = config.username,
            password = config.password,
            domain = config.domain,
            anonymous = config.anonymous,
            completedPath = current?.completedPath ?: snapshot.smbCompletedPath,
            autoCheckCompleted = current?.autoCheckCompleted ?: snapshot.homeSyncAutoCheck,
            exportFormat = current?.exportFormat ?: snapshot.watchExportFormat,
            setAsActive = activateSmbMode,
        )
        saveServerProfile(draft)
    }

    suspend fun setSmbCompletedPath(path: String) {
        ensureInitialized()
        store.edit { prefs ->
            val trimmed = path.trim()
            prefs[Keys.SMB_COMPLETED_PATH] = trimmed
            val activeId = prefs[Keys.ACTIVE_SERVER_ID]
            if (!activeId.isNullOrBlank()) {
                val updated = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON]).map {
                    if (it.id == activeId) it.copy(completedPath = trimmed) else it
                }
                prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(updated)
            }
        }
    }

    suspend fun setHomeSyncAutoCheck(enabled: Boolean) {
        ensureInitialized()
        store.edit { prefs ->
            prefs[Keys.HOME_SYNC_AUTO_CHECK] = enabled
            val activeId = prefs[Keys.ACTIVE_SERVER_ID]
            if (!activeId.isNullOrBlank()) {
                val updated = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON]).map {
                    if (it.id == activeId) it.copy(autoCheckCompleted = enabled) else it
                }
                prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(updated)
            }
        }
    }

    suspend fun setShowCovers(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.SHOW_COVERS] = enabled }
    }

    suspend fun setShowBookRatings(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.SHOW_BOOK_RATINGS] = enabled }
    }

    suspend fun setNetworkCoverBypass(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.NETWORK_COVER_BYPASS] = enabled }
    }

    suspend fun setPreferredCoversQuality(preset: CoversQualityPreset) {
        ensureInitialized()
        store.edit { it[Keys.PREFERRED_COVERS_QUALITY] = preset.id }
    }

    suspend fun setCatalogReleaseTag(tag: String) {
        ensureInitialized()
        store.edit { it[Keys.CATALOG_RELEASE_TAG] = tag }
    }

    suspend fun setLastAppUpdateCheckMs(ms: Long) {
        ensureInitialized()
        store.edit { it[Keys.LAST_APP_UPDATE_CHECK_MS] = ms }
    }

    suspend fun setSeederFreshnessHours(hours: Int) {
        ensureInitialized()
        store.edit { it[Keys.SEEDER_FRESHNESS_HOURS] = hours.coerceIn(1, 720) }
    }

    suspend fun setHistoryFilterMonths(months: Int) {
        ensureInitialized()
        val normalized = when (months) {
            1, 3, 6 -> months
            else -> 0
        }
        store.edit { it[Keys.HISTORY_FILTER_MONTHS] = normalized }
    }

    suspend fun setAlertRules(rules: List<com.rubooks.app.data.model.CatalogAlertRule>) {
        ensureInitialized()
        val encoded = json.encodeToString(rules)
        store.edit { it[Keys.CATALOG_ALERT_RULES_JSON] = encoded }
    }

    suspend fun addAlertRule(
        type: com.rubooks.app.data.model.CatalogAlertRuleType,
        value: String,
    ): Boolean {
        val clean = value.trim()
        if (clean.isEmpty()) return false
        val current = getSnapshot().alertRules
        val exists = current.any {
            com.rubooks.app.data.model.CatalogAlertMatcher.ruleMatchesExactValue(it, type, clean)
        }
        if (exists) return false
        val next = current + com.rubooks.app.data.model.CatalogAlertRule(
            id = "alert_${System.currentTimeMillis()}_${(1000..9999).random()}",
            type = type,
            value = clean,
            enabled = true,
        )
        setAlertRules(next)
        return true
    }

    suspend fun toggleAlertRule(ruleId: String, enabled: Boolean) {
        val current = getSnapshot().alertRules
        val next = current.map { if (it.id == ruleId) it.copy(enabled = enabled) else it }
        setAlertRules(next)
    }

    suspend fun removeAlertRule(ruleId: String) {
        val current = getSnapshot().alertRules
        setAlertRules(current.filterNot { it.id == ruleId })
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        ensureInitialized()
        store.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 3.0f) }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setWarmUpLocalDhtOnStart(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.WARM_UP_LOCAL_DHT] = enabled }
    }

    suspend fun setTorrentSeedingMode(mode: TorrentSeedingMode) {
        ensureInitialized()
        store.edit { it[Keys.TORRENT_SEEDING_MODE] = mode.name }
    }

    suspend fun setDownloadIntegrationMode(mode: DownloadIntegrationMode) {
        ensureInitialized()
        store.edit { it[Keys.TSM_INTEGRATION_MODE] = mode.name }
    }

    suspend fun savePathTemplate(template: PathTemplate): PathTemplate {
        ensureInitialized()
        val id = template.id.trim().takeIf { it.isNotEmpty() } ?: "tpl_${UUID.randomUUID()}"
        val clean = template.copy(
            id = id,
            name = template.name.trim().ifEmpty { "Пользовательский шаблон" },
            pattern = template.pattern.trim(),
            isBuiltIn = false,
        )
        store.edit { prefs ->
            val current = decodePathTemplates(prefs[Keys.TSM_TEMPLATES_JSON])
            val updated = if (current.any { it.id == id }) {
                current.map { if (it.id == id) clean else it }
            } else {
                current + clean
            }
            prefs[Keys.TSM_TEMPLATES_JSON] = encodePathTemplates(updated)
        }
        return clean
    }

    suspend fun deletePathTemplate(templateId: String) {
        ensureInitialized()
        store.edit { prefs ->
            val updated = decodePathTemplates(prefs[Keys.TSM_TEMPLATES_JSON]).filterNot { it.id == templateId }
            prefs[Keys.TSM_TEMPLATES_JSON] = encodePathTemplates(updated)
            if (prefs[Keys.TSM_DEFAULT_AUDIO_TEMPLATE_ID] == templateId) {
                prefs[Keys.TSM_DEFAULT_AUDIO_TEMPLATE_ID] = PathTemplateEngine.PRESET_AUTHOR_ID
            }
            if (prefs[Keys.TSM_DEFAULT_EBOOK_TEMPLATE_ID] == templateId) {
                prefs[Keys.TSM_DEFAULT_EBOOK_TEMPLATE_ID] = PathTemplateEngine.PRESET_AUTHOR_ID
            }
            if (prefs[Keys.PHONE_AUDIO_TEMPLATE_ID] == templateId) {
                prefs[Keys.PHONE_AUDIO_TEMPLATE_ID] = PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID
            }
        }
    }

    suspend fun setDefaultAudioTemplateId(templateId: String) {
        ensureInitialized()
        store.edit { it[Keys.TSM_DEFAULT_AUDIO_TEMPLATE_ID] = templateId.ifBlank { PathTemplateEngine.PRESET_AUTHOR_ID } }
    }

    suspend fun setDefaultEbookTemplateId(templateId: String) {
        ensureInitialized()
        store.edit { it[Keys.TSM_DEFAULT_EBOOK_TEMPLATE_ID] = templateId.ifBlank { PathTemplateEngine.PRESET_AUTHOR_ID } }
    }

    suspend fun setPhoneAudioTemplateId(templateId: String) {
        ensureInitialized()
        store.edit {
            it[Keys.PHONE_AUDIO_TEMPLATE_ID] =
                templateId.ifBlank { PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID }
        }
    }

    suspend fun setMissingValuePolicy(policy: MissingValuePolicyConfig) {
        ensureInitialized()
        store.edit { it[Keys.TSM_MISSING_POLICY_JSON] = json.encodeToString(policy) }
    }

    fun getManagedServerApiPassword(serverId: String): String =
        if (serverId.isBlank()) "" else secretStore.getPassword("tsm_api_$serverId")

    fun getManagedServerSmbPassword(serverId: String): String =
        if (serverId.isBlank()) "" else secretStore.getPassword("tsm_smb_$serverId")

    suspend fun saveManagedServer(
        profile: ManagedServerProfile,
        apiPassword: String,
        smbPassword: String,
        setAsActive: Boolean = false,
    ): ManagedServerProfile {
        ensureInitialized()
        val id = profile.id.trim().takeIf { it.isNotEmpty() } ?: "tsm_${UUID.randomUUID()}"
        val clean = profile.copy(
            id = id,
            name = profile.name.trim().ifBlank { profile.host.trim().ifBlank { "Сервер" } },
            host = profile.host.trim(),
            port = profile.port.coerceIn(1, 65535),
            basePath = profile.basePath.trim(),
            username = profile.username.trim(),
            libraryRootPath = profile.libraryRootPath.trim(),
            tempDownloadPath = profile.tempDownloadPath.trim(),
            category = profile.category.trim(),
            watchFolderUnc = profile.watchFolderUnc.trim(),
            smbShareUnc = profile.smbShareUnc.trim(),
            smbUsername = profile.smbUsername.trim(),
            smbDomain = profile.smbDomain.trim(),
        ).withInferredFields()
        val resolvedSmbPass = smbPassword.ifEmpty { apiPassword }
        secretStore.setPassword("tsm_api_$id", apiPassword)
        secretStore.setPassword("tsm_smb_$id", resolvedSmbPass)
        store.edit { prefs ->
            val current = decodeManagedServers(prefs[Keys.TSM_MANAGED_SERVERS_JSON])
            val updated = if (current.any { it.id == id }) {
                current.map { if (it.id == id) clean else it }
            } else {
                current + clean
            }
            prefs[Keys.TSM_MANAGED_SERVERS_JSON] = encodeManagedServers(updated)
            if (setAsActive || prefs[Keys.TSM_ACTIVE_MANAGED_SERVER_ID].isNullOrBlank()) {
                prefs[Keys.TSM_ACTIVE_MANAGED_SERVER_ID] = id
            }
            // Keep matching Watch Folder profile synced if user provided watchFolderUnc
            val wfParsed = SmbWatchConfig.parsePath(clean.watchFolderUnc)
            if (wfParsed != null) {
                val legacyList = decodeProfiles(prefs[Keys.SERVER_PROFILES_JSON])
                val matched = legacyList.firstOrNull {
                    it.name.equals(clean.name, ignoreCase = true) || it.host.equals(wfParsed.first, ignoreCase = true)
                }
                val legacyId = matched?.id ?: "srv_${UUID.randomUUID()}"
                val syncedLegacy = ServerProfile(
                    id = legacyId,
                    name = clean.name,
                    type = ServerConnectionType.SMB,
                    host = wfParsed.first,
                    share = wfParsed.second,
                    inboxSubPath = wfParsed.third,
                    username = clean.smbUsername.ifBlank { clean.username },
                    domain = clean.smbDomain,
                    anonymous = clean.smbAnonymous,
                    completedPath = clean.smbShareUnc.trim(),
                    autoCheckCompleted = matched?.autoCheckCompleted ?: true,
                    exportFormat = if (clean.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION || clean.sendAsTorrentFile) {
                        WatchExportFormat.TORRENT
                    } else {
                        WatchExportFormat.MAGNET
                    },
                )
                secretStore.setPassword(legacyId, resolvedSmbPass)
                val updatedLegacy = if (matched != null) {
                    legacyList.map { if (it.id == legacyId) syncedLegacy else it }
                } else {
                    legacyList + syncedLegacy
                }
                prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(updatedLegacy)
                if (setAsActive || prefs[Keys.ACTIVE_SERVER_ID].isNullOrBlank()) {
                    prefs[Keys.ACTIVE_SERVER_ID] = legacyId
                    prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.SMB.name
                }
            }
        }
        return clean
    }

    suspend fun deleteManagedServer(serverId: String) {
        ensureInitialized()
        secretStore.deletePassword("tsm_api_$serverId")
        secretStore.deletePassword("tsm_smb_$serverId")
        store.edit { prefs ->
            val remaining = decodeManagedServers(prefs[Keys.TSM_MANAGED_SERVERS_JSON]).filterNot { it.id == serverId }
            prefs[Keys.TSM_MANAGED_SERVERS_JSON] = encodeManagedServers(remaining)
            if (prefs[Keys.TSM_ACTIVE_MANAGED_SERVER_ID] == serverId) {
                prefs[Keys.TSM_ACTIVE_MANAGED_SERVER_ID] = remaining.firstOrNull()?.id.orEmpty()
            }
        }
    }

    suspend fun setActiveManagedServer(serverId: String?) {
        ensureInitialized()
        store.edit { it[Keys.TSM_ACTIVE_MANAGED_SERVER_ID] = serverId.orEmpty() }
    }

    suspend fun updateManagedServerCheckResult(
        serverId: String,
        ok: Boolean,
        message: String,
    ) {
        ensureInitialized()
        store.edit { prefs ->
            val current = decodeManagedServers(prefs[Keys.TSM_MANAGED_SERVERS_JSON])
            val updated = current.map {
                if (it.id == serverId) {
                    it.copy(
                        lastCheckOk = ok,
                        lastStatusMessage = message,
                        lastCheckedAtMs = System.currentTimeMillis(),
                    )
                } else {
                    it
                }
            }
            prefs[Keys.TSM_MANAGED_SERVERS_JSON] = encodeManagedServers(updated)
        }
    }

    suspend fun setServerSortOrder(order: ServerBookSortOrder, ascending: Boolean = false) {
        ensureInitialized()
        store.edit {
            it[Keys.SERVER_SORT_ORDER] = order.name
            it[Keys.SERVER_SORT_ASCENDING] = ascending
        }
    }

    suspend fun setServerOnlyFolders(onlyFolders: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.SERVER_ONLY_FOLDERS] = onlyFolders }
    }

    suspend fun setExpandBookTitles(expanded: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.EXPAND_BOOK_TITLES] = expanded }
    }

    suspend fun setCatalogFilterPreferences(
        selectedCategory: String?,
        onlyWithMagnet: Boolean,
        onlyWithCover: Boolean,
        sortOrder: SortOrder,
        sortAscending: Boolean,
        searchScope: CatalogSearchScope,
    ) {
        ensureInitialized()
        store.edit { prefs ->
            prefs[Keys.CATALOG_SELECTED_CATEGORY] = selectedCategory.orEmpty()
            prefs[Keys.CATALOG_ONLY_WITH_MAGNET] = onlyWithMagnet
            prefs[Keys.CATALOG_ONLY_WITH_COVER] = onlyWithCover
            prefs[Keys.CATALOG_SORT_ORDER] = sortOrder.name
            prefs[Keys.CATALOG_SORT_ASCENDING] = sortAscending
            prefs[Keys.CATALOG_SEARCH_SCOPE] = searchScope.name
        }
    }

    suspend fun setCatalogHiddenCategories(hiddenCategories: Set<String>) {
        ensureInitialized()
        store.edit { prefs ->
            prefs[Keys.CATALOG_HIDDEN_CATEGORIES] = hiddenCategories.filter { it.isNotBlank() }.toSet()
        }
    }

    suspend fun setAutoSwitchServersByNetwork(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.AUTO_SWITCH_SERVERS_BY_NETWORK] = enabled }
    }

    suspend fun setCatalogAutoCheckEnabled(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.CATALOG_AUTO_CHECK_ENABLED] = enabled }
    }

    suspend fun setCatalogUpdateInterval(interval: CatalogUpdateInterval) {
        ensureInitialized()
        store.edit { it[Keys.CATALOG_UPDATE_INTERVAL] = interval.id }
    }

    suspend fun setCatalogAutoApplyUpdates(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.CATALOG_AUTO_APPLY_UPDATES] = enabled }
    }

    suspend fun setLastCatalogUpdateCheckMs(tsMs: Long) {
        ensureInitialized()
        store.edit { it[Keys.LAST_CATALOG_UPDATE_CHECK_MS] = tsMs }
    }

    suspend fun setCatalogMirrorMode(mode: CatalogMirrorMode) {
        ensureInitialized()
        store.edit { it[Keys.CATALOG_MIRROR_MODE] = mode.id }
    }

    suspend fun applyNetworkAutoSwitch(
        newActiveServerId: String?,
        newEnabledLibraryIds: Set<String>?,
        newActiveManagedServerId: String? = null,
    ) {
        ensureInitialized()
        store.edit { prefs ->
            if (newActiveServerId != null) {
                prefs[Keys.ACTIVE_SERVER_ID] = newActiveServerId
                prefs[Keys.WATCH_TARGET_MODE] = WatchTargetMode.SMB.name
            }
            if (newActiveManagedServerId != null) {
                prefs[Keys.TSM_ACTIVE_MANAGED_SERVER_ID] = newActiveManagedServerId
            }
            if (newEnabledLibraryIds != null) {
                val updatedLibs = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON]).map { lib ->
                    val shouldEnable = lib.id in newEnabledLibraryIds
                    if (lib.enabled == shouldEnable) lib else lib.copy(enabled = shouldEnable)
                }
                prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(updatedLibs)
            }
        }
    }

    suspend fun setOnboardingStep(step: OnboardingStep) {
        ensureInitialized()
        store.edit { it[Keys.ONBOARDING_STEP] = step.name }
    }

    suspend fun setOnboardingUseServer(useServer: Boolean?) {
        ensureInitialized()
        store.edit { prefs ->
            if (useServer == null) {
                prefs.remove(Keys.ONBOARDING_USE_SERVER)
            } else {
                prefs[Keys.ONBOARDING_USE_SERVER] = useServer.toString()
            }
        }
    }

    suspend fun completeOnboarding() {
        ensureInitialized()
        store.edit {
            it[Keys.ONBOARDING_COMPLETED] = true
            it[Keys.ONBOARDING_STEP] = OnboardingStep.SUMMARY.name
        }
    }

    suspend fun exportSettingsToJson(
        appVersionName: String = "",
        appVersionCode: Int = 0,
        playbackHistory: List<BookProgressRecord> = emptyList(),
        bookRatings: List<BookRatingRecord> = emptyList(),
    ): String {
        val snap = getSnapshot()
        val exportedServers = snap.servers.map { profile ->
            ExportedServerProfile.fromProfile(profile, secretStore.getPassword(profile.id))
        }
        val exportedLibraries = snap.libraryServers.map { profile ->
            ExportedLibraryProfile.fromProfile(profile, secretStore.getPassword(profile.id))
        }
        val backup = SettingsBackup(
            app = "RuBooks",
            formatVersion = 1,
            exportedAtMs = System.currentTimeMillis(),
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            downloadFolderPath = snap.downloadFolderPath,
            extraLibraryFolders = snap.extraLibraryFolders.toList().sorted(),
            watchTargetMode = snap.watchTargetMode.name,
            watchExportFormat = snap.watchExportFormat.name,
            homeWatchFolderUri = snap.homeWatchFolderUri,
            homeWatchFolderLabel = snap.homeWatchFolderLabel,
            homeSyncAutoCheck = snap.homeSyncAutoCheck,
            showCovers = snap.showCovers,
            showBookRatings = snap.showBookRatings,
            networkCoverBypass = snap.networkCoverBypass,
            preferredCoversQuality = snap.preferredCoversQuality.id,
            catalogAutoCheckEnabled = snap.catalogAutoCheckEnabled,
            catalogUpdateInterval = snap.catalogUpdateInterval.id,
            catalogAutoApplyUpdates = snap.catalogAutoApplyUpdates,
            catalogMirrorMode = snap.catalogMirrorMode.id,
            seederFreshnessHours = snap.seederFreshnessHours,
            historyFilterMonths = snap.historyFilterMonths,
            alertRules = snap.alertRules,
            playbackSpeed = snap.playbackSpeed,
            rewindSec = snap.rewindSec,
            forwardSec = snap.forwardSec,
            wifiOnly = snap.wifiOnly,
            torrentSeedingMode = snap.torrentSeedingMode.name,
            serverSortOrder = snap.serverSortOrder.name,
            serverSortAscending = snap.serverSortAscending,
            serverOnlyFolders = snap.serverOnlyFolders,
            expandBookTitles = snap.expandBookTitles,
            catalogSelectedCategory = snap.catalogSelectedCategory,
            catalogHiddenCategories = snap.catalogHiddenCategories.sorted(),
            catalogOnlyWithMagnet = snap.catalogOnlyWithMagnet,
            catalogOnlyWithCover = snap.catalogOnlyWithCover,
            catalogSortOrder = snap.catalogSortOrder.name,
            catalogSortAscending = snap.catalogSortAscending,
            catalogSearchScope = snap.catalogSearchScope.name,
            autoSwitchServersByNetwork = snap.autoSwitchServersByNetwork,
            activeServerId = snap.activeServerId,
            servers = exportedServers,
            libraryServers = exportedLibraries,
            onboardingCompleted = snap.onboardingCompleted,
            integrationMode = snap.integrationMode.name,
            pathTemplates = snap.pathTemplates.filterNot { it.isBuiltIn },
            defaultAudioTemplateId = snap.defaultAudioTemplateId,
            defaultEbookTemplateId = snap.defaultEbookTemplateId,
            phoneAudioTemplateId = snap.phoneAudioTemplateId,
            missingValuePolicy = snap.missingValuePolicy,
            managedServers = snap.managedServers.map { srv ->
                ExportedManagedServerProfile.fromProfile(
                    profile = srv,
                    apiPassword = getManagedServerApiPassword(srv.id),
                    smbPassword = getManagedServerSmbPassword(srv.id),
                )
            },
            activeManagedServerId = snap.activeManagedServerId,
            playbackHistory = playbackHistory
                .filter { it.bookId.isNotBlank() }
                .sortedByDescending { it.updatedAtMs }
                .map { ExportedBookProgress.fromRecord(it) },
            bookRatings = bookRatings
                .filter { it.title.isNotBlank() && it.rating in 1..5 }
                .sortedByDescending { it.updatedAtMs },
            developerModeEnabled = snap.developerModeEnabled,
            devApkUseSmb = snap.devApkUseSmb,
            devApkSmbUnc = snap.devApkSmbUnc,
            devApkSmbUsername = snap.devApkSmbUsername,
            devApkSmbPassword = getDeveloperApkSmbPassword(),
            devApkSmbAnonymous = snap.devApkSmbAnonymous,
            historySyncEnabled = snap.historySyncEnabled,
            historySyncTransport = snap.historySyncTransport.name,
            historySyncPrimaryUnc = snap.historySyncPrimaryUnc,
            historySyncSecondaryUnc = snap.historySyncSecondaryUnc,
            historySyncUsername = snap.historySyncUsername,
            historySyncPassword = getHistorySyncPassword(),
            historySyncAnonymous = snap.historySyncAnonymous,
            historySyncWebDavUrl = snap.historySyncWebDavUrl,
            historySyncWebDavUsername = snap.historySyncWebDavUsername,
            historySyncWebDavPassword = getHistorySyncWebDavPassword(),
            historySyncGoogleClientId = snap.historySyncGoogleClientId,
            historySyncGoogleClientSecret = getHistorySyncGoogleClientSecret(),
            historySyncGoogleEmail = snap.historySyncGoogleEmail,
            historySyncAutoPrefetchLatest = snap.historySyncAutoPrefetchLatest,
        )
        return backupJson.encodeToString(backup)
    }

    suspend fun importSettingsFromJson(rawJson: String): Result<SettingsImportSummary> {
        ensureInitialized()
        return runCatching {
            val trimmed = rawJson.trim()
            require(trimmed.isNotEmpty()) { "Файл настроек пуст" }
            val jsonObj = backupJson.parseToJsonElement(trimmed).jsonObject
            val recognizedKeys = setOf(
                "servers",
                "libraryServers",
                "downloadFolderPath",
                "watchTargetMode",
                "showCovers",
                "showBookRatings",
                "wifiOnly",
                "playbackHistory",
                "bookRatings",
                "formatVersion",
                "app",
            )
            require(recognizedKeys.any { jsonObj.containsKey(it) }) {
                "Файл не является резервной копией настроек RuBooks"
            }
            val backup = backupJson.decodeFromString<SettingsBackup>(trimmed)
            require(backup.app.isBlank() || backup.app.equals("RuBooks", ignoreCase = true)) {
                "Неподдерживаемый формат файла: ${backup.app}"
            }
            require(backup.formatVersion == 1) {
                "Неподдерживаемая версия формата: ${backup.formatVersion}"
            }

            val usedIds = HashSet<String>()
            val importedProfiles = ArrayList<ServerProfile>(backup.servers.size)
            val importedPasswords = LinkedHashMap<String, String>()
            val idRemap = HashMap<String, String>()
            for (entry in backup.servers) {
                val baseId = entry.id.trim().ifBlank { "srv_${UUID.randomUUID()}" }
                val finalId = if (usedIds.add(baseId)) {
                    baseId
                } else {
                    "srv_${UUID.randomUUID()}".also { usedIds.add(it) }
                }
                if (entry.id.isNotBlank()) {
                    idRemap[entry.id] = finalId
                }
                importedProfiles.add(entry.toServerProfile(finalId))
                importedPasswords[finalId] = entry.password
            }

            val resolvedActiveId = backup.activeServerId
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { rawId -> idRemap[rawId] ?: rawId }
                ?.takeIf { id -> importedProfiles.any { it.id == id } }

            val targetMode = runCatching { WatchTargetMode.valueOf(backup.watchTargetMode) }
                .getOrDefault(if (resolvedActiveId != null) WatchTargetMode.SMB else WatchTargetMode.LOCAL)
            val effectiveActiveId = if (targetMode == WatchTargetMode.SMB && resolvedActiveId == null) {
                importedProfiles.firstOrNull()?.id
            } else {
                resolvedActiveId
            }
            val exportFormat = runCatching { WatchExportFormat.valueOf(backup.watchExportFormat) }
                .getOrDefault(WatchExportFormat.MAGNET)
            val sortOrder = runCatching { ServerBookSortOrder.valueOf(backup.serverSortOrder) }
                .getOrDefault(ServerBookSortOrder.RECENT)
            val catalogSortOrder = runCatching { SortOrder.valueOf(backup.catalogSortOrder) }
                .getOrDefault(SortOrder.RECENT)
            val catalogSearchScope = runCatching { CatalogSearchScope.valueOf(backup.catalogSearchScope) }
                .getOrDefault(CatalogSearchScope.ALL)
            val seedingMode = runCatching { TorrentSeedingMode.valueOf(backup.torrentSeedingMode) }
                .getOrDefault(TorrentSeedingMode.STOP_AFTER_DOWNLOAD)
            val integrationMode = runCatching { DownloadIntegrationMode.valueOf(backup.integrationMode) }
                .getOrDefault(DownloadIntegrationMode.LEGACY_WATCH_FOLDER)

            val importedLibraries = ArrayList<RemoteLibraryProfile>(backup.libraryServers.size)
            val usedLibIds = HashSet<String>()
            val libIdRemap = HashMap<String, String>()
            for (entry in backup.libraryServers) {
                val baseId = entry.id.trim().ifBlank { "lib_${UUID.randomUUID()}" }
                val finalId = if (usedLibIds.add(baseId)) {
                    baseId
                } else {
                    "lib_${UUID.randomUUID()}".also { usedLibIds.add(it) }
                }
                if (entry.id.isNotBlank()) {
                    libIdRemap[entry.id.trim()] = finalId
                }
                importedLibraries.add(entry.toLibraryProfile(finalId))
                importedPasswords[finalId] = entry.password
            }

            val importedManagedServers = ArrayList<ManagedServerProfile>(backup.managedServers.size)
            val usedManagedIds = HashSet<String>()
            val managedIdRemap = HashMap<String, String>()
            for (entry in backup.managedServers) {
                val baseId = entry.id.trim().ifBlank { "tsm_${UUID.randomUUID()}" }
                val finalId = if (usedManagedIds.add(baseId)) baseId else "tsm_${UUID.randomUUID()}".also { usedManagedIds.add(it) }
                if (entry.id.isNotBlank()) managedIdRemap[entry.id] = finalId
                importedManagedServers.add(entry.toProfile(finalId))
                importedPasswords["tsm_api_$finalId"] = entry.apiPassword
                importedPasswords["tsm_smb_$finalId"] = entry.smbPassword
            }
            val resolvedActiveManagedId = backup.activeManagedServerId
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { raw -> managedIdRemap[raw] ?: raw }
                ?.takeIf { id -> importedManagedServers.any { it.id == id } }
                ?: importedManagedServers.firstOrNull()?.id

            val prevPrefs = store.data.first()
            val prevManagedIds = prevPrefs[Keys.TSM_MANAGED_SERVERS_JSON]
                ?.let { decodeManagedServers(it) }
                ?.flatMap { listOf("tsm_api_${it.id}", "tsm_smb_${it.id}") }
                ?: emptyList()

            val previousLibIds = prevPrefs[Keys.LIBRARY_PROFILES_JSON]
                ?.let { decodeLibraryProfiles(it) }
                ?.map { it.id }
                ?: emptyList()

            val previousIds = (prevPrefs[Keys.SERVER_PROFILES_JSON]
                ?.let { decodeProfiles(it) }
                ?.map { it.id }
                ?: emptyList()) + previousLibIds + prevManagedIds

            previousIds.forEach { oldId ->
                if (!importedPasswords.containsKey(oldId)) {
                    secretStore.deletePassword(oldId)
                }
            }
            importedPasswords.forEach { (id, pwd) ->
                if (pwd.isNotEmpty()) {
                    secretStore.setPassword(id, pwd)
                } else {
                    secretStore.deletePassword(id)
                }
            }
            if (backup.devApkSmbPassword.isNotEmpty()) {
                secretStore.setPassword(DEV_APK_SMB_SECRET_ID, backup.devApkSmbPassword)
            } else {
                secretStore.deletePassword(DEV_APK_SMB_SECRET_ID)
            }

            val cleanFolders = backup.extraLibraryFolders
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()

            store.edit { prefs ->
                if (backup.downloadFolderPath.isNotBlank()) {
                    prefs[Keys.DOWNLOAD_FOLDER] = backup.downloadFolderPath.trim()
                }
                prefs[Keys.EXTRA_FOLDERS] = cleanFolders
                prefs[Keys.WATCH_TARGET_MODE] = targetMode.name
                prefs[Keys.WATCH_EXPORT_FORMAT] = exportFormat.name
                prefs[Keys.WATCH_FOLDER_URI] = backup.homeWatchFolderUri.trim()
                prefs[Keys.WATCH_FOLDER_LABEL] = backup.homeWatchFolderLabel.trim()
                prefs[Keys.HOME_SYNC_AUTO_CHECK] = backup.homeSyncAutoCheck
                prefs[Keys.SHOW_COVERS] = backup.showCovers
                prefs[Keys.SHOW_BOOK_RATINGS] = backup.showBookRatings
                prefs[Keys.NETWORK_COVER_BYPASS] = backup.networkCoverBypass
                prefs[Keys.PREFERRED_COVERS_QUALITY] = CoversQualityPreset.fromId(backup.preferredCoversQuality).id
                prefs[Keys.CATALOG_AUTO_CHECK_ENABLED] = backup.catalogAutoCheckEnabled
                prefs[Keys.CATALOG_UPDATE_INTERVAL] = CatalogUpdateInterval.fromId(backup.catalogUpdateInterval).id
                prefs[Keys.CATALOG_AUTO_APPLY_UPDATES] = backup.catalogAutoApplyUpdates
                prefs[Keys.CATALOG_MIRROR_MODE] = CatalogMirrorMode.fromId(backup.catalogMirrorMode).id
                prefs[Keys.SEEDER_FRESHNESS_HOURS] = backup.seederFreshnessHours.coerceIn(1, 720)
                prefs[Keys.HISTORY_FILTER_MONTHS] = backup.historyFilterMonths
                if (backup.alertRules.isNotEmpty()) {
                    prefs[Keys.CATALOG_ALERT_RULES_JSON] = json.encodeToString(backup.alertRules)
                }
                prefs[Keys.PLAYBACK_SPEED] = backup.playbackSpeed.coerceIn(0.5f, 3.0f)
                prefs[Keys.REWIND_SEC] = backup.rewindSec.coerceIn(1, 300)
                prefs[Keys.FORWARD_SEC] = backup.forwardSec.coerceIn(1, 300)
                prefs[Keys.WIFI_ONLY] = backup.wifiOnly
                prefs[Keys.TORRENT_SEEDING_MODE] = seedingMode.name
                prefs[Keys.SERVER_SORT_ORDER] = sortOrder.name
                prefs[Keys.SERVER_SORT_ASCENDING] = backup.serverSortAscending
                prefs[Keys.SERVER_ONLY_FOLDERS] = backup.serverOnlyFolders
                prefs[Keys.EXPAND_BOOK_TITLES] = backup.expandBookTitles
                prefs[Keys.CATALOG_SELECTED_CATEGORY] = backup.catalogSelectedCategory.orEmpty()
                prefs[Keys.CATALOG_HIDDEN_CATEGORIES] = backup.catalogHiddenCategories.filter { it.isNotBlank() }.toSet()
                prefs[Keys.CATALOG_ONLY_WITH_MAGNET] = backup.catalogOnlyWithMagnet
                prefs[Keys.CATALOG_ONLY_WITH_COVER] = backup.catalogOnlyWithCover
                prefs[Keys.CATALOG_SORT_ORDER] = catalogSortOrder.name
                prefs[Keys.CATALOG_SORT_ASCENDING] = backup.catalogSortAscending
                prefs[Keys.CATALOG_SEARCH_SCOPE] = catalogSearchScope.name
                prefs[Keys.AUTO_SWITCH_SERVERS_BY_NETWORK] = backup.autoSwitchServersByNetwork
                prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(importedProfiles)
                prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(importedLibraries)
                prefs[Keys.ACTIVE_SERVER_ID] = effectiveActiveId.orEmpty()
                prefs[Keys.TSM_INTEGRATION_MODE] = integrationMode.name
                prefs[Keys.TSM_TEMPLATES_JSON] = encodePathTemplates(backup.pathTemplates)
                prefs[Keys.TSM_DEFAULT_AUDIO_TEMPLATE_ID] = backup.defaultAudioTemplateId.ifBlank { PathTemplateEngine.PRESET_AUTHOR_ID }
                prefs[Keys.TSM_DEFAULT_EBOOK_TEMPLATE_ID] = backup.defaultEbookTemplateId.ifBlank { PathTemplateEngine.PRESET_AUTHOR_ID }
                prefs[Keys.PHONE_AUDIO_TEMPLATE_ID] = backup.phoneAudioTemplateId.ifBlank { PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID }
                prefs[Keys.TSM_MISSING_POLICY_JSON] = json.encodeToString(backup.missingValuePolicy)
                prefs[Keys.TSM_MANAGED_SERVERS_JSON] = encodeManagedServers(importedManagedServers)
                prefs[Keys.TSM_ACTIVE_MANAGED_SERVER_ID] = resolvedActiveManagedId.orEmpty()
                prefs[Keys.DEV_MODE_ENABLED] = backup.developerModeEnabled
                prefs[Keys.DEV_APK_USE_SMB] = backup.devApkUseSmb
                prefs[Keys.DEV_APK_SMB_UNC] = backup.devApkSmbUnc.trim()
                prefs[Keys.DEV_APK_SMB_USERNAME] = backup.devApkSmbUsername.trim()
                prefs[Keys.DEV_APK_SMB_ANONYMOUS] = backup.devApkSmbAnonymous
                if (backup.historySyncPrimaryUnc.isNotBlank() ||
                    backup.historySyncSecondaryUnc.isNotBlank() ||
                    backup.historySyncWebDavUrl.isNotBlank() ||
                    backup.historySyncGoogleClientId.isNotBlank() ||
                    backup.historySyncEnabled
                ) {
                    prefs[Keys.HISTORY_SYNC_ENABLED] = backup.historySyncEnabled
                    prefs[Keys.HISTORY_SYNC_TRANSPORT] = runCatching {
                        HistorySyncTransport.valueOf(backup.historySyncTransport).name
                    }.getOrDefault(HistorySyncTransport.SMB.name)
                    prefs[Keys.HISTORY_SYNC_PRIMARY_UNC] = backup.historySyncPrimaryUnc.trim()
                    prefs[Keys.HISTORY_SYNC_SECONDARY_UNC] = backup.historySyncSecondaryUnc.trim()
                    prefs[Keys.HISTORY_SYNC_USERNAME] = backup.historySyncUsername.trim()
                    prefs[Keys.HISTORY_SYNC_ANONYMOUS] = backup.historySyncAnonymous
                    prefs[Keys.HISTORY_SYNC_WEBDAV_URL] = backup.historySyncWebDavUrl.trim()
                    prefs[Keys.HISTORY_SYNC_WEBDAV_USERNAME] = backup.historySyncWebDavUsername.trim()
                    prefs[Keys.HISTORY_SYNC_GOOGLE_CLIENT_ID] = backup.historySyncGoogleClientId.trim()
                    if (backup.historySyncGoogleEmail.isNotBlank()) {
                        prefs[Keys.HISTORY_SYNC_GOOGLE_EMAIL] = backup.historySyncGoogleEmail.trim()
                    }
                    prefs[Keys.HISTORY_SYNC_AUTO_PREFETCH_LATEST] = backup.historySyncAutoPrefetchLatest
                }
                prefs[Keys.LEGACY_MIGRATED] = true
                if (backup.onboardingCompleted || importedProfiles.isNotEmpty() || importedLibraries.isNotEmpty() || backup.downloadFolderPath.isNotBlank()) {
                    prefs[Keys.ONBOARDING_COMPLETED] = true
                    prefs[Keys.ONBOARDING_STEP] = OnboardingStep.SUMMARY.name
                }
            }

            if (backup.historySyncPassword.isNotEmpty()) {
                secretStore.setPassword(HISTORY_SYNC_SMB_SECRET_ID, backup.historySyncPassword)
            }
            if (backup.historySyncWebDavPassword.isNotEmpty()) {
                secretStore.setPassword(HISTORY_SYNC_WEBDAV_SECRET_ID, backup.historySyncWebDavPassword)
            }
            if (backup.historySyncGoogleClientSecret.isNotEmpty()) {
                secretStore.setPassword(HISTORY_SYNC_GOOGLE_SECRET_ID, backup.historySyncGoogleClientSecret)
            }
            val remappedHistory = backup.playbackHistory
                .filter { it.bookId.isNotBlank() }
                .map { entry ->
                    entry.toRecord(remappedBookId = remapHistoryBookId(entry.bookId, libIdRemap))
                }

            val cleanRatings = backup.bookRatings
                .filter { it.title.isNotBlank() && it.rating in 1..5 }

            SettingsImportSummary(
                serverCount = importedProfiles.size,
                extraFolderCount = cleanFolders.size,
                activeServerName = importedProfiles.firstOrNull { it.id == effectiveActiveId }?.name,
                libraryCount = importedLibraries.size,
                historyCount = remappedHistory.size,
                playbackHistory = remappedHistory,
                ratingsCount = cleanRatings.size,
                bookRatings = cleanRatings,
            )
        }
    }

    suspend fun setDeveloperModeEnabled(enabled: Boolean) {
        ensureInitialized()
        store.edit { prefs ->
            prefs[Keys.DEV_MODE_ENABLED] = enabled
            if (!enabled) {
                prefs[Keys.DEV_APK_USE_SMB] = false
            }
        }
    }

    suspend fun saveDeveloperApkSmbConfig(
        useSmb: Boolean,
        uncPath: String,
        username: String,
        password: String,
        anonymous: Boolean,
    ) {
        ensureInitialized()
        val cleanPwd = password
        if (cleanPwd.isNotEmpty() && !anonymous) {
            secretStore.setPassword(DEV_APK_SMB_SECRET_ID, cleanPwd)
        } else if (anonymous || cleanPwd.isEmpty()) {
            secretStore.deletePassword(DEV_APK_SMB_SECRET_ID)
        }
        store.edit { prefs ->
            prefs[Keys.DEV_APK_USE_SMB] = useSmb
            prefs[Keys.DEV_APK_SMB_UNC] = uncPath.trim()
            prefs[Keys.DEV_APK_SMB_USERNAME] = username.trim()
            prefs[Keys.DEV_APK_SMB_ANONYMOUS] = anonymous
        }
    }

    fun getDeveloperApkSmbPassword(): String = secretStore.getPassword(DEV_APK_SMB_SECRET_ID)

    suspend fun saveHistorySyncConfig(
        enabled: Boolean,
        primaryUnc: String,
        secondaryUnc: String,
        username: String,
        password: String,
        anonymous: Boolean,
    ) {
        ensureInitialized()
        if (password.isNotEmpty()) {
            secretStore.setPassword(HISTORY_SYNC_SMB_SECRET_ID, password)
        } else if (anonymous) {
            secretStore.deletePassword(HISTORY_SYNC_SMB_SECRET_ID)
        }
        store.edit { prefs ->
            prefs[Keys.HISTORY_SYNC_ENABLED] = enabled
            prefs[Keys.HISTORY_SYNC_TRANSPORT] = HistorySyncTransport.SMB.name
            prefs[Keys.HISTORY_SYNC_PRIMARY_UNC] = primaryUnc.trim()
            prefs[Keys.HISTORY_SYNC_SECONDARY_UNC] = secondaryUnc.trim()
            prefs[Keys.HISTORY_SYNC_USERNAME] = username.trim()
            prefs[Keys.HISTORY_SYNC_ANONYMOUS] = anonymous
        }
    }

    suspend fun saveHistorySyncWebDavConfig(
        enabled: Boolean,
        url: String,
        username: String,
        password: String,
    ) {
        ensureInitialized()
        if (password.isNotEmpty()) {
            secretStore.setPassword(HISTORY_SYNC_WEBDAV_SECRET_ID, password)
        }
        store.edit { prefs ->
            prefs[Keys.HISTORY_SYNC_ENABLED] = enabled
            prefs[Keys.HISTORY_SYNC_TRANSPORT] = HistorySyncTransport.WEBDAV.name
            prefs[Keys.HISTORY_SYNC_WEBDAV_URL] = url.trim()
            prefs[Keys.HISTORY_SYNC_WEBDAV_USERNAME] = username.trim()
        }
    }

    suspend fun saveHistorySyncGoogleConfig(
        enabled: Boolean,
        clientId: String,
        clientSecret: String,
    ) {
        ensureInitialized()
        if (clientSecret.isNotEmpty()) {
            secretStore.setPassword(HISTORY_SYNC_GOOGLE_SECRET_ID, clientSecret.trim())
        } else {
            secretStore.deletePassword(HISTORY_SYNC_GOOGLE_SECRET_ID)
        }
        store.edit { prefs ->
            prefs[Keys.HISTORY_SYNC_ENABLED] = enabled
            prefs[Keys.HISTORY_SYNC_TRANSPORT] = HistorySyncTransport.GOOGLE_DRIVE.name
            prefs[Keys.HISTORY_SYNC_GOOGLE_CLIENT_ID] = clientId.trim()
        }
    }

    suspend fun saveHistorySyncGoogleSession(email: String, refreshToken: String) {
        ensureInitialized()
        if (refreshToken.isNotBlank()) {
            secretStore.setPassword(HISTORY_SYNC_GOOGLE_REFRESH_ID, refreshToken.trim())
        }
        store.edit { prefs ->
            prefs[Keys.HISTORY_SYNC_TRANSPORT] = HistorySyncTransport.GOOGLE_DRIVE.name
            prefs[Keys.HISTORY_SYNC_GOOGLE_EMAIL] = email.trim()
            prefs[Keys.HISTORY_SYNC_ENABLED] = true
        }
    }

    suspend fun clearHistorySyncGoogleSession() {
        ensureInitialized()
        secretStore.deletePassword(HISTORY_SYNC_GOOGLE_REFRESH_ID)
        store.edit { prefs ->
            prefs[Keys.HISTORY_SYNC_GOOGLE_EMAIL] = ""
        }
    }

    suspend fun setHistorySyncAutoPrefetchLatest(enabled: Boolean) {
        ensureInitialized()
        store.edit { prefs ->
            prefs[Keys.HISTORY_SYNC_AUTO_PREFETCH_LATEST] = enabled
        }
    }

    fun getHistorySyncPassword(): String = secretStore.getPassword(HISTORY_SYNC_SMB_SECRET_ID)
    fun getHistorySyncWebDavPassword(): String = secretStore.getPassword(HISTORY_SYNC_WEBDAV_SECRET_ID)
    fun getHistorySyncGoogleClientSecret(): String = secretStore.getPassword(HISTORY_SYNC_GOOGLE_SECRET_ID)
    fun getHistorySyncGoogleRefreshToken(): String = secretStore.getPassword(HISTORY_SYNC_GOOGLE_REFRESH_ID)

    suspend fun getOrCreateHistorySyncDeviceId(): String {
        ensureInitialized()
        val existing = getSnapshot().historySyncDeviceId.trim()
        if (existing.isNotEmpty()) return existing
        val osName = System.getProperty("os.name").orEmpty().lowercase()
        val prefix = if (osName.contains("win")) "win" else "android"
        val hostPart = runCatching {
            java.net.InetAddress.getLocalHost().hostName
                .lowercase()
                .replace(Regex("[^a-z0-9]"), "")
                .take(10)
        }.getOrDefault("")
        val suffix = UUID.randomUUID().toString().replace("-", "").take(6)
        val generated = listOf(prefix, hostPart, suffix).filter { it.isNotBlank() }.joinToString("_")
        store.edit { it[Keys.HISTORY_SYNC_DEVICE_ID] = generated }
        return generated
    }

    suspend fun resolveDeveloperApkSmbConfig(): SmbWatchConfig? {
        val snap = getSnapshot()
        if (!snap.developerModeEnabled || !snap.devApkUseSmb) return null
        return snap.toDevApkSmbConfig(getDeveloperApkSmbPassword())
    }

    suspend fun resolveCatalogReleasesSmbConfig(explicitSmbMode: Boolean = false): SmbWatchConfig? {
        val snap = getSnapshot()
        if (snap.devApkSmbUnc.isBlank()) return null
        if (!explicitSmbMode && (!snap.developerModeEnabled || !snap.devApkUseSmb)) return null
        return snap.toDevApkSmbConfig(getDeveloperApkSmbPassword())
    }

    companion object {
        private const val DEV_APK_SMB_SECRET_ID = "dev_apk_smb"
        private const val HISTORY_SYNC_SMB_SECRET_ID = "history_sync_smb"
        private const val HISTORY_SYNC_WEBDAV_SECRET_ID = "history_sync_webdav"
        private const val HISTORY_SYNC_GOOGLE_SECRET_ID = "history_sync_google_secret"
        private const val HISTORY_SYNC_GOOGLE_REFRESH_ID = "history_sync_google_refresh"

        internal fun remapHistoryBookId(bookId: String, libIdRemap: Map<String, String>): String {
            if (!bookId.startsWith("smb:") || libIdRemap.isEmpty()) return bookId
            val rest = bookId.removePrefix("smb:")
            val colonIdx = rest.indexOf(':')
            if (colonIdx <= 0) return bookId
            val oldSourceId = rest.substring(0, colonIdx)
            val newSourceId = libIdRemap[oldSourceId] ?: return bookId
            val relPath = rest.substring(colonIdx + 1)
            return "smb:$newSourceId:$relPath"
        }

        private fun computeDefaultDownloadDir(context: Context): File {
            val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val candidate = File(publicDownloads, "RuBooks/Books")
            if (StorageAccessHelper.isDirectoryActuallyWritable(candidate)) {
                return candidate
            }
            return (context.getExternalFilesDir("Books") ?: File(context.filesDir, "Books")).apply {
                mkdirs()
            }
        }

        private fun computeDefaultWatchDir(context: Context): File {
            val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val candidate = File(publicDownloads, "RuBooks/WatchFolder")
            if (StorageAccessHelper.isDirectoryActuallyWritable(candidate)) {
                return candidate
            }
            return (context.getExternalFilesDir("WatchFolder") ?: File(context.filesDir, "WatchFolder")).apply {
                mkdirs()
            }
        }

        private fun hasExistingLocalCatalog(context: Context): Boolean {
            val internalDb = File(context.filesDir, "catalog/rubooks_catalog.db")
            if (internalDb.exists() && internalDb.length() > 1024L) return true
            val externalDb = context.getExternalFilesDir(null)?.let { File(it, "catalog/rubooks_catalog.db") }
            if (externalDb != null && externalDb.exists() && externalDb.length() > 1024L) return true
            val downloadsDb = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "RuBooks/rubooks_catalog.db",
            )
            return downloadsDb.exists() && downloadsDb.length() > 1024L
        }
    }
}
