package com.rubooks.app.data.torrents

import kotlinx.serialization.Serializable

@Serializable
enum class TorrentClientType(
    val titleRu: String,
    val defaultPort: Int,
    val defaultUseHttps: Boolean,
    val isImplemented: Boolean,
) {
    QBITTORRENT(
        titleRu = "qBittorrent (Windows / Web API v2)",
        defaultPort = 8080,
        defaultUseHttps = false,
        isImplemented = true,
    ),
    SYNOLOGY_DOWNLOAD_STATION(
        titleRu = "Synology Download Station (DSM 7.1+)",
        defaultPort = 5000,
        defaultUseHttps = false,
        isImplemented = true,
    ),
    TRANSMISSION(
        titleRu = "Transmission (JSON-RPC)",
        defaultPort = 9091,
        defaultUseHttps = false,
        isImplemented = false,
    ),
}

@Serializable
enum class LocationDispatchMode(val titleRu: String, val shortRu: String) {
    CLIENT_API("Торрент-клиент + папки по шаблону", "В папки"),
    WATCH_FOLDER("Горячая папка (.torrent / .magnet)", "Горячая папка"),
}

@Serializable
data class ManagedServerProfile(
    val id: String,
    val name: String,
    val clientType: TorrentClientType = TorrentClientType.QBITTORRENT,
    val dispatchMode: LocationDispatchMode = LocationDispatchMode.CLIENT_API,
    val host: String = "",
    val port: Int = clientType.defaultPort,
    val useHttps: Boolean = clientType.defaultUseHttps,
    val trustSelfSignedCert: Boolean = false,
    val basePath: String = "",
    val username: String = "",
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
    val smbDomain: String = "",
    val smbAnonymous: Boolean = false,
    val fetchFilesEnabled: Boolean = true,
    val lastCheckOk: Boolean? = null,
    val lastStatusMessage: String = "",
    val lastCheckedAtMs: Long = 0L,
) {
    val isValid: Boolean
        get() {
            val resolved = withInferredFields()
            if (resolved.name.trim().isEmpty()) return false
            return if (resolved.dispatchMode == LocationDispatchMode.WATCH_FOLDER) {
                com.rubooks.app.data.settings.SmbWatchConfig.parsePath(resolved.watchFolderUnc) != null
            } else {
                resolved.host.trim().isNotEmpty() &&
                    resolved.port in 1..65535 &&
                    resolved.libraryRootPath.trim().isNotEmpty()
            }
        }

    fun withInferredFields(): ManagedServerProfile {
        val libUnc = com.rubooks.app.data.settings.SmbWatchConfig.parsePath(smbShareUnc)
        val wfUnc = com.rubooks.app.data.settings.SmbWatchConfig.parsePath(watchFolderUnc)
        val resolvedHost = host.trim().ifBlank { libUnc?.first ?: wfUnc?.first ?: "" }
        val resolvedLibRoot = libraryRootPath.trim().ifBlank {
            if (clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION && libUnc != null) {
                listOf(libUnc.second, libUnc.third.replace('\\', '/').trim('/'))
                    .filter { it.isNotEmpty() }
                    .joinToString("/")
            } else {
                ""
            }
        }
        val resolvedSmbUser = smbUsername.trim().ifBlank { username.trim() }
        return copy(
            host = resolvedHost,
            libraryRootPath = resolvedLibRoot,
            smbUsername = resolvedSmbUser,
        )
    }

    fun baseUrl(): String {
        val scheme = if (useHttps) "https" else "http"
        val cleanHost = host.trim().trimEnd('/')
        val formattedHost = if (cleanHost.contains(':') && !cleanHost.startsWith("[")) {
            "[$cleanHost]"
        } else {
            cleanHost
        }
        val cleanBase = basePath.trim().trim('/').let { if (it.isEmpty()) "" else "/$it" }
        return "$scheme://$formattedHost:$port$cleanBase"
    }
}

enum class ManagedTaskStatus(val titleRu: String) {
    QUEUED("В очереди"),
    DOWNLOADING("Скачивается"),
    COMPLETED("Скачано (на паузе)"),
    SEEDING("Раздаётся"),
    ERROR("Ошибка"),
}

@Serializable
data class ManagedRemoteFile(
    val index: Int,
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
    val progress: Float,
)

data class ManagedRemoteTaskInfo(
    val remoteTaskId: String,
    val infoHash: String,
    val title: String,
    val savePath: String,
    val contentPath: String = "",
    val status: ManagedTaskStatus,
    val progress: Float,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val downloadSpeedBps: Long,
    val uploadSpeedBps: Long,
    val numSeeds: Int = 0,
    val numPeers: Int = 0,
    val addedAtMs: Long = 0L,
    val completedAtMs: Long = 0L,
    val errorMessage: String? = null,
)

data class ClientDiagnostics(
    val ok: Boolean,
    val clientVersion: String = "",
    val apiVersion: String = "",
    val message: String,
)

data class AddTorrentRequest(
    val profile: ManagedServerProfile,
    val apiPassword: String,
    val magnetUrl: String?,
    val torrentBytes: ByteArray?,
    val torrentFileName: String = "book.torrent",
    val infoHashHint: String? = null,
    val targetSavePath: String,
    val category: String = profile.category,
    val paused: Boolean = false,
)

data class AddTorrentReceipt(
    val remoteTaskId: String,
    val infoHash: String,
    val actualSavePath: String,
    val verifiedByClient: Boolean = false,
    val alreadyExisted: Boolean = false,
)

interface TorrentClientAdapter {
    val supportedType: TorrentClientType

    suspend fun testConnection(
        profile: ManagedServerProfile,
        apiPassword: String,
    ): Result<ClientDiagnostics>

    suspend fun addTorrent(request: AddTorrentRequest): Result<AddTorrentReceipt>

    suspend fun listTasks(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashesOrIds: Set<String> = emptySet(),
    ): Result<List<ManagedRemoteTaskInfo>>

    suspend fun getTaskFiles(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<List<ManagedRemoteFile>>

    suspend fun pauseTask(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<Unit>

    suspend fun resumeTask(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<Unit>
}
