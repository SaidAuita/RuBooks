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
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rubooks.app.data.model.ServerBookSortOrder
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
    val catalogReleaseTag: String = "",
    val seederFreshnessHours: Int = 24,
    val playbackSpeed: Float = 1.0f,
    val rewindSec: Int = 10,
    val forwardSec: Int = 30,
    val wifiOnly: Boolean = false,
    val servers: List<ServerProfile> = emptyList(),
    val activeServerId: String? = null,
    val onboardingCompleted: Boolean = false,
    val onboardingStep: OnboardingStep = OnboardingStep.WELCOME,
    val onboardingUseServer: Boolean? = null,
    val serverSortOrder: ServerBookSortOrder = ServerBookSortOrder.RECENT,
    val serverOnlyFolders: Boolean = false,
    val libraryServers: List<RemoteLibraryProfile> = emptyList(),
) {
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

    fun toCompletedSmbConfig(): SmbWatchConfig? =
        SmbWatchConfig.resolveCompletedTarget(toSmbConfig(), smbCompletedPath)

    fun watchTargetHostLabel(): String = when (watchTargetMode) {
        WatchTargetMode.SMB -> activeServer?.name?.trim()?.ifBlank { smbHost.trim() }
            ?: smbHost.trim().ifBlank { "сервер" }
        WatchTargetMode.LOCAL -> homeWatchFolderLabel.trim().ifBlank { "папку" }
    }

    fun serverTabLabel(): String = activeServer?.name?.trim()?.ifBlank { smbHost.trim() }
        ?: smbHost.trim().ifBlank { "Сервер SMB" }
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
    val seederFreshnessHours: Int = 24,
    val playbackSpeed: Float = 1.0f,
    val rewindSec: Int = 10,
    val forwardSec: Int = 30,
    val wifiOnly: Boolean = false,
    val serverSortOrder: String = ServerBookSortOrder.RECENT.name,
    val serverOnlyFolders: Boolean = false,
    val activeServerId: String? = null,
    val servers: List<ExportedServerProfile> = emptyList(),
    val libraryServers: List<ExportedLibraryProfile> = emptyList(),
    val onboardingCompleted: Boolean = true,
)

data class SettingsImportSummary(
    val serverCount: Int,
    val extraFolderCount: Int,
    val activeServerName: String?,
    val libraryCount: Int = 0,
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
        val CATALOG_RELEASE_TAG = stringPreferencesKey("catalog_release_tag")
        val SEEDER_FRESHNESS_HOURS = intPreferencesKey("seeder_freshness_hours")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val REWIND_SEC = intPreferencesKey("rewind_sec")
        val FORWARD_SEC = intPreferencesKey("forward_sec")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")

        // v2 multi-server & onboarding
        val SERVER_PROFILES_JSON = stringPreferencesKey("server_profiles_json")
        val ACTIVE_SERVER_ID = stringPreferencesKey("active_server_id")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
        val ONBOARDING_STEP = stringPreferencesKey("onboarding_step")
        val ONBOARDING_USE_SERVER = stringPreferencesKey("onboarding_use_server")
        val LEGACY_MIGRATED = booleanPreferencesKey("legacy_v2_migrated")
        val SERVER_SORT_ORDER = stringPreferencesKey("server_sort_order")
        val SERVER_ONLY_FOLDERS = booleanPreferencesKey("server_only_folders")
        val LIBRARY_PROFILES_JSON = stringPreferencesKey("library_profiles_json")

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
            catalogReleaseTag = prefs[Keys.CATALOG_RELEASE_TAG] ?: "",
            seederFreshnessHours = prefs[Keys.SEEDER_FRESHNESS_HOURS] ?: 24,
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            rewindSec = prefs[Keys.REWIND_SEC] ?: 10,
            forwardSec = prefs[Keys.FORWARD_SEC] ?: 30,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
            servers = profiles,
            activeServerId = savedActiveId,
            onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false,
            onboardingStep = onboardingStep,
            onboardingUseServer = useServer,
            serverSortOrder = runCatching {
                ServerBookSortOrder.valueOf(prefs[Keys.SERVER_SORT_ORDER] ?: ServerBookSortOrder.RECENT.name)
            }.getOrDefault(ServerBookSortOrder.RECENT),
            serverOnlyFolders = prefs[Keys.SERVER_ONLY_FOLDERS] ?: false,
            libraryServers = decodeLibraryProfiles(prefs[Keys.LIBRARY_PROFILES_JSON]),
        )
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

    suspend fun resolveSmbConfigBySourceId(sourceId: String?): SmbWatchConfig? {
        val cleanId = sourceId?.trim().orEmpty()
        val snap = getSnapshot()
        if (cleanId.isEmpty()) {
            return snap.toCompletedSmbConfig()
        }
        snap.libraryServers.firstOrNull { it.id == cleanId }?.let { lib ->
            return lib.toSmbConfig(secretStore.getPassword(lib.id))
        }
        snap.servers.firstOrNull { it.id == cleanId }?.let { srv ->
            return srv.toCompletedSmbConfig(secretStore.getPassword(srv.id))
        }
        return snap.toCompletedSmbConfig()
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

    suspend fun setCatalogReleaseTag(tag: String) {
        ensureInitialized()
        store.edit { it[Keys.CATALOG_RELEASE_TAG] = tag }
    }

    suspend fun setSeederFreshnessHours(hours: Int) {
        ensureInitialized()
        store.edit { it[Keys.SEEDER_FRESHNESS_HOURS] = hours.coerceIn(1, 720) }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        ensureInitialized()
        store.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 3.0f) }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setServerSortOrder(order: ServerBookSortOrder) {
        ensureInitialized()
        store.edit { it[Keys.SERVER_SORT_ORDER] = order.name }
    }

    suspend fun setServerOnlyFolders(onlyFolders: Boolean) {
        ensureInitialized()
        store.edit { it[Keys.SERVER_ONLY_FOLDERS] = onlyFolders }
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
            seederFreshnessHours = snap.seederFreshnessHours,
            playbackSpeed = snap.playbackSpeed,
            rewindSec = snap.rewindSec,
            forwardSec = snap.forwardSec,
            wifiOnly = snap.wifiOnly,
            serverSortOrder = snap.serverSortOrder.name,
            serverOnlyFolders = snap.serverOnlyFolders,
            activeServerId = snap.activeServerId,
            servers = exportedServers,
            libraryServers = exportedLibraries,
            onboardingCompleted = snap.onboardingCompleted,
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
                "wifiOnly",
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

            val importedLibraries = ArrayList<RemoteLibraryProfile>(backup.libraryServers.size)
            val usedLibIds = HashSet<String>()
            for (entry in backup.libraryServers) {
                val baseId = entry.id.trim().ifBlank { "lib_${UUID.randomUUID()}" }
                val finalId = if (usedLibIds.add(baseId)) {
                    baseId
                } else {
                    "lib_${UUID.randomUUID()}".also { usedLibIds.add(it) }
                }
                importedLibraries.add(entry.toLibraryProfile(finalId))
                importedPasswords[finalId] = entry.password
            }

            val previousLibIds = store.data.first()[Keys.LIBRARY_PROFILES_JSON]
                ?.let { decodeLibraryProfiles(it) }
                ?.map { it.id }
                ?: emptyList()

            val previousIds = (store.data.first()[Keys.SERVER_PROFILES_JSON]
                ?.let { decodeProfiles(it) }
                ?.map { it.id }
                ?: emptyList()) + previousLibIds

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
                prefs[Keys.SEEDER_FRESHNESS_HOURS] = backup.seederFreshnessHours.coerceIn(1, 720)
                prefs[Keys.PLAYBACK_SPEED] = backup.playbackSpeed.coerceIn(0.5f, 3.0f)
                prefs[Keys.REWIND_SEC] = backup.rewindSec.coerceIn(1, 300)
                prefs[Keys.FORWARD_SEC] = backup.forwardSec.coerceIn(1, 300)
                prefs[Keys.WIFI_ONLY] = backup.wifiOnly
                prefs[Keys.SERVER_SORT_ORDER] = sortOrder.name
                prefs[Keys.SERVER_ONLY_FOLDERS] = backup.serverOnlyFolders
                prefs[Keys.SERVER_PROFILES_JSON] = encodeProfiles(importedProfiles)
                prefs[Keys.LIBRARY_PROFILES_JSON] = encodeLibraryProfiles(importedLibraries)
                prefs[Keys.ACTIVE_SERVER_ID] = effectiveActiveId.orEmpty()
                prefs[Keys.LEGACY_MIGRATED] = true
                if (backup.onboardingCompleted || importedProfiles.isNotEmpty() || importedLibraries.isNotEmpty() || backup.downloadFolderPath.isNotBlank()) {
                    prefs[Keys.ONBOARDING_COMPLETED] = true
                    prefs[Keys.ONBOARDING_STEP] = OnboardingStep.SUMMARY.name
                }
            }

            SettingsImportSummary(
                serverCount = importedProfiles.size,
                extraFolderCount = cleanFolders.size,
                activeServerName = importedProfiles.firstOrNull { it.id == effectiveActiveId }?.name,
                libraryCount = importedLibraries.size,
            )
        }
    }

    companion object {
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
