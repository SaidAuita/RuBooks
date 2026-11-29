package com.rubooks.app.data.settings

import android.content.Context
import android.os.Environment
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

private val Context.dataStore by preferencesDataStore(name = "rubooks_settings")

enum class WatchTargetMode {
    LOCAL,
    SMB,
}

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
    val lmStudioUrl: String = "http://RyzenQuietPro:1234",
    val lmStudioModel: String = "qwen/qwen3-4b-2507",
    val lmStudioAutoFormat: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val rewindSec: Int = 10,
    val forwardSec: Int = 30,
    val wifiOnly: Boolean = false,
) {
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
}

class SettingsRepository(private val context: Context) {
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
        val LM_STUDIO_URL = stringPreferencesKey("lm_studio_url")
        val LM_STUDIO_MODEL = stringPreferencesKey("lm_studio_model")
        val LM_STUDIO_AUTO_FORMAT = booleanPreferencesKey("lm_studio_auto_format")
        val PLAYBACK_SPEED = floatPreferencesKey("playback_speed")
        val REWIND_SEC = intPreferencesKey("rewind_sec")
        val FORWARD_SEC = intPreferencesKey("forward_sec")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val rawMode = prefs[Keys.WATCH_TARGET_MODE] ?: WatchTargetMode.LOCAL.name
        val mode = runCatching { WatchTargetMode.valueOf(rawMode) }.getOrDefault(WatchTargetMode.LOCAL)
        val rawFormat = prefs[Keys.WATCH_EXPORT_FORMAT] ?: WatchExportFormat.MAGNET.name
        val exportFormat = runCatching { WatchExportFormat.valueOf(rawFormat) }.getOrDefault(WatchExportFormat.MAGNET)
        AppSettings(
            downloadFolderPath = prefs[Keys.DOWNLOAD_FOLDER] ?: defaultDownloadDir().absolutePath,
            extraLibraryFolders = prefs[Keys.EXTRA_FOLDERS] ?: emptySet(),
            watchTargetMode = mode,
            watchExportFormat = exportFormat,
            homeWatchFolderUri = prefs[Keys.WATCH_FOLDER_URI] ?: "",
            homeWatchFolderLabel = prefs[Keys.WATCH_FOLDER_LABEL] ?: "",
            smbHost = prefs[Keys.SMB_HOST] ?: "",
            smbShare = prefs[Keys.SMB_SHARE] ?: "",
            smbSubPath = prefs[Keys.SMB_SUB_PATH] ?: "",
            smbUsername = prefs[Keys.SMB_USERNAME] ?: "",
            smbPassword = prefs[Keys.SMB_PASSWORD] ?: "",
            smbDomain = prefs[Keys.SMB_DOMAIN] ?: "",
            smbAnonymous = prefs[Keys.SMB_ANONYMOUS] ?: false,
            smbCompletedPath = prefs[Keys.SMB_COMPLETED_PATH] ?: "",
            homeSyncAutoCheck = prefs[Keys.HOME_SYNC_AUTO_CHECK] ?: true,
            showCovers = prefs[Keys.SHOW_COVERS] ?: true,
            catalogReleaseTag = prefs[Keys.CATALOG_RELEASE_TAG] ?: "",
            lmStudioUrl = prefs[Keys.LM_STUDIO_URL] ?: "http://RyzenQuietPro:1234",
            lmStudioModel = prefs[Keys.LM_STUDIO_MODEL] ?: "qwen/qwen3-4b-2507",
            lmStudioAutoFormat = prefs[Keys.LM_STUDIO_AUTO_FORMAT] ?: false,
            playbackSpeed = prefs[Keys.PLAYBACK_SPEED] ?: 1.0f,
            rewindSec = prefs[Keys.REWIND_SEC] ?: 10,
            forwardSec = prefs[Keys.FORWARD_SEC] ?: 30,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: false,
        )
    }

    fun defaultDownloadDir(): File {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val candidate = File(publicDownloads, "RuBooks/Books")
        if (runCatching { candidate.mkdirs(); candidate.canWrite() }.getOrDefault(false)) {
            return candidate
        }
        return (context.getExternalFilesDir("Books") ?: File(context.filesDir, "Books")).apply {
            mkdirs()
        }
    }

    fun defaultWatchDir(): File {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val candidate = File(publicDownloads, "RuBooks/WatchFolder")
        if (runCatching { candidate.mkdirs(); candidate.canWrite() }.getOrDefault(false)) {
            return candidate
        }
        return (context.getExternalFilesDir("WatchFolder") ?: File(context.filesDir, "WatchFolder")).apply {
            mkdirs()
        }
    }

    suspend fun getSnapshot(): AppSettings = settingsFlow.first()

    suspend fun setDownloadFolder(path: String) {
        context.dataStore.edit { it[Keys.DOWNLOAD_FOLDER] = path }
    }

    suspend fun addExtraLibraryFolder(path: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.EXTRA_FOLDERS] ?: emptySet()
            prefs[Keys.EXTRA_FOLDERS] = current + path
        }
    }

    suspend fun removeExtraLibraryFolder(path: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.EXTRA_FOLDERS] ?: emptySet()
            prefs[Keys.EXTRA_FOLDERS] = current - path
        }
    }

    suspend fun setWatchTargetMode(mode: WatchTargetMode) {
        context.dataStore.edit { it[Keys.WATCH_TARGET_MODE] = mode.name }
    }

    suspend fun setWatchExportFormat(format: WatchExportFormat) {
        context.dataStore.edit { it[Keys.WATCH_EXPORT_FORMAT] = format.name }
    }

    suspend fun setWatchFolder(uri: String, label: String) {
        context.dataStore.edit {
            it[Keys.WATCH_TARGET_MODE] = WatchTargetMode.LOCAL.name
            it[Keys.WATCH_FOLDER_URI] = uri
            it[Keys.WATCH_FOLDER_LABEL] = label
        }
    }

    suspend fun setSmbConfig(config: SmbWatchConfig, activateSmbMode: Boolean = true) {
        context.dataStore.edit {
            it[Keys.SMB_HOST] = config.host.trim()
            it[Keys.SMB_SHARE] = config.share.trim().trim('\\', '/')
            it[Keys.SMB_SUB_PATH] = config.subPath.trim().trim('\\', '/')
            it[Keys.SMB_USERNAME] = config.username.trim()
            it[Keys.SMB_PASSWORD] = config.password
            it[Keys.SMB_DOMAIN] = config.domain.trim()
            it[Keys.SMB_ANONYMOUS] = config.anonymous
            if (activateSmbMode) {
                it[Keys.WATCH_TARGET_MODE] = WatchTargetMode.SMB.name
            }
        }
    }

    suspend fun setSmbCompletedPath(path: String) {
        context.dataStore.edit { it[Keys.SMB_COMPLETED_PATH] = path.trim() }
    }

    suspend fun setHomeSyncAutoCheck(enabled: Boolean) {
        context.dataStore.edit { it[Keys.HOME_SYNC_AUTO_CHECK] = enabled }
    }

    suspend fun setShowCovers(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_COVERS] = enabled }
    }

    suspend fun setCatalogReleaseTag(tag: String) {
        context.dataStore.edit { it[Keys.CATALOG_RELEASE_TAG] = tag }
    }

    suspend fun setLmStudioConfig(url: String, model: String) {
        context.dataStore.edit {
            it[Keys.LM_STUDIO_URL] = url.trim().trimEnd('/')
            it[Keys.LM_STUDIO_MODEL] = model.trim()
        }
    }

    suspend fun setLmStudioAutoFormat(enabled: Boolean) {
        context.dataStore.edit { it[Keys.LM_STUDIO_AUTO_FORMAT] = enabled }
    }

    suspend fun setPlaybackSpeed(speed: Float) {
        context.dataStore.edit { it[Keys.PLAYBACK_SPEED] = speed.coerceIn(0.5f, 3.0f) }
    }

    suspend fun setWifiOnly(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }
}
