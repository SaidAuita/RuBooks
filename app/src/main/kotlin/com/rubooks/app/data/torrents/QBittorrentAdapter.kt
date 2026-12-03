package com.rubooks.app.data.torrents

import com.rubooks.app.data.diagnostics.AppDebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Фабрика OkHttp-клиентов для API удалённых торрент-клиентов.
 * Изолирует настройку TLS/таймаутов на профиль и не допускает утечки паролей/cookie в логи.
 */
object TorrentHttpClientFactory {
    private val clients = ConcurrentHashMap<Boolean, OkHttpClient>()

    fun getClient(trustSelfSigned: Boolean): OkHttpClient =
        clients.getOrPut(trustSelfSigned) {
            val builder = OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(35, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)

            if (trustSelfSigned) {
                val trustAll = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val sslCtx = SSLContext.getInstance("TLS").apply {
                    init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
                }
                builder.sslSocketFactory(sslCtx.socketFactory, trustAll)
                builder.hostnameVerifier { _, _ -> true }
            }
            builder.build()
        }
}

@Serializable
private data class QbitTorrentJson(
    val hash: String = "",
    val name: String = "",
    @SerialName("save_path") val savePath: String = "",
    @SerialName("content_path") val contentPath: String = "",
    val state: String = "",
    val progress: Float = 0f,
    @SerialName("total_size") val totalSize: Long = 0L,
    val size: Long = 0L,
    val downloaded: Long = 0L,
    val dlspeed: Long = 0L,
    val upspeed: Long = 0L,
    @SerialName("num_seeds") val numSeeds: Int = 0,
    @SerialName("num_leechs") val numLeechs: Int = 0,
    @SerialName("added_on") val addedOn: Long = 0L,
    @SerialName("completion_on") val completionOn: Long = 0L,
)

@Serializable
private data class QbitFileJson(
    val index: Int = -1,
    val name: String = "",
    val size: Long = 0L,
    val progress: Float = 0f,
)

/**
 * Полноценный адаптер qBittorrent Web API v2:
 * - авторизация по SID cookie + повторная авторизация при 403;
 * - создание категории без перезаписи индивидуального `savepath` (`autoTMM=false`);
 * - добавление `.magnet` и `.torrent` файлов с точным конечным путём;
 * - чтение состояния, прогресса, списка файлов и управление паузой/запуском.
 */
class QBittorrentAdapter : TorrentClientAdapter {
    override val supportedType: TorrentClientType = TorrentClientType.QBITTORRENT

    private val json = Json { ignoreUnknownKeys = true }
    private val sidCache = ConcurrentHashMap<String, String>()

    override suspend fun testConnection(
        profile: ManagedServerProfile,
        apiPassword: String,
    ): Result<ClientDiagnostics> = withContext(Dispatchers.IO) {
        runCatching {
            require(profile.host.isNotBlank()) { "Укажите адрес сервера qBittorrent" }
            ensureAuthenticated(profile, apiPassword, forceRefresh = true)
            val appVersion = executeGetText(profile, apiPassword, "/api/v2/app/version").trim()
            val webApiVersion = runCatching {
                executeGetText(profile, apiPassword, "/api/v2/app/webapiVersion").trim()
            }.getOrDefault("")
            val rootHint = profile.libraryRootPath.trim().ifBlank { "не задан" }
            val msg = buildString {
                append("Подключено: qBittorrent ")
                append(appVersion.ifBlank { "OK" })
                if (webApiVersion.isNotBlank()) append(" (Web API $webApiVersion)")
                append(" • корень: $rootHint")
            }
            ClientDiagnostics(
                ok = true,
                clientVersion = appVersion,
                apiVersion = webApiVersion,
                message = msg,
            )
        }
    }

    override suspend fun addTorrent(request: AddTorrentRequest): Result<AddTorrentReceipt> =
        withContext(Dispatchers.IO) {
            runCatching {
                val profile = request.profile
                require(!request.magnetUrl.isNullOrBlank() || request.torrentBytes != null) {
                    "Не передана magnet-ссылка или .torrent файл"
                }
                val cleanSavePath = request.targetSavePath.trim()
                require(cleanSavePath.isNotEmpty()) { "Конечный путь сохранения пуст" }

                ensureAuthenticated(profile, request.apiPassword, forceRefresh = false)

                val hashLower = request.infoHashHint?.trim()?.lowercase().orEmpty()
                if (hashLower.isNotEmpty()) {
                    val existing = listTasks(profile, request.apiPassword, setOf(hashLower))
                        .getOrNull()
                        ?.firstOrNull { it.infoHash.equals(hashLower, ignoreCase = true) }
                    if (existing != null) {
                        AppDebugLog.i(TAG, "Torrent $hashLower already exists on qBittorrent at ${existing.savePath}")
                        return@runCatching AddTorrentReceipt(
                            remoteTaskId = existing.infoHash,
                            infoHash = existing.infoHash,
                            actualSavePath = existing.savePath.ifBlank { cleanSavePath },
                            verifiedByClient = true,
                            alreadyExisted = true,
                        )
                    }
                }

                if (request.category.isNotBlank()) {
                    ensureCategory(profile, request.apiPassword, request.category.trim())
                }

                val bodyBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("savepath", cleanSavePath)
                    .addFormDataPart("autoTMM", "false")
                    .addFormDataPart("contentLayout", "Original")
                    .addFormDataPart("paused", request.paused.toString())
                    .addFormDataPart("stopped", request.paused.toString())
                    .addFormDataPart("skip_checking", "false")

                if (profile.tempDownloadPath.isNotBlank()) {
                    bodyBuilder.addFormDataPart("useDownloadPath", "true")
                    bodyBuilder.addFormDataPart("downloadPath", profile.tempDownloadPath.trim())
                } else {
                    // Загружаем сразу в конечный каталог без временного перемещения
                    bodyBuilder.addFormDataPart("useDownloadPath", "false")
                }

                if (request.category.isNotBlank()) {
                    bodyBuilder.addFormDataPart("category", request.category.trim())
                }

                if (request.torrentBytes != null) {
                    val fileName = request.torrentFileName.ifBlank { "book.torrent" }
                    bodyBuilder.addFormDataPart(
                        "torrents",
                        fileName,
                        request.torrentBytes.toRequestBody("application/x-bittorrent".toMediaType()),
                    )
                } else {
                    bodyBuilder.addFormDataPart("urls", request.magnetUrl!!.trim())
                }

                val respText = executePostWithAuthRetry(profile, request.apiPassword, "/api/v2/torrents/add") {
                    bodyBuilder.build()
                }.trim()

                if (respText.equals("Fails.", ignoreCase = true)) {
                    error("qBittorrent отклонил добавление торрента (Fails.) — проверьте права на путь «$cleanSavePath»")
                }

                // Poll briefly if infoHash is known so we confirm registration & actual save_path
                var confirmed: ManagedRemoteTaskInfo? = null
                if (hashLower.isNotEmpty()) {
                    repeat(3) { attempt ->
                        if (attempt > 0) delay(350)
                        confirmed = listTasks(profile, request.apiPassword, setOf(hashLower))
                            .getOrNull()
                            ?.firstOrNull { it.infoHash.equals(hashLower, ignoreCase = true) }
                        if (confirmed != null) return@repeat
                    }
                }

                AppDebugLog.i(
                    TAG,
                    "qBittorrent added task: hash=${hashLower.ifBlank { "unknown" }}, savepath=$cleanSavePath, verified=${confirmed != null}",
                )
                AddTorrentReceipt(
                    remoteTaskId = confirmed?.remoteTaskId ?: hashLower,
                    infoHash = confirmed?.infoHash ?: hashLower,
                    actualSavePath = confirmed?.savePath?.ifBlank { cleanSavePath } ?: cleanSavePath,
                    verifiedByClient = confirmed != null,
                )
            }
        }

    override suspend fun listTasks(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashesOrIds: Set<String>,
    ): Result<List<ManagedRemoteTaskInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanHashes = hashesOrIds
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
            val querySuffix = if (cleanHashes.isNotEmpty()) {
                "?hashes=${java.net.URLEncoder.encode(cleanHashes.joinToString("|"), "UTF-8")}"
            } else {
                ""
            }
            val rawJson = executeGetText(profile, apiPassword, "/api/v2/torrents/info$querySuffix")
            val parsed = json.decodeFromString<List<QbitTorrentJson>>(rawJson)
            parsed.map { item ->
                val resolvedTotal = if (item.totalSize > 0L) item.totalSize else item.size
                ManagedRemoteTaskInfo(
                    remoteTaskId = item.hash.lowercase(),
                    infoHash = item.hash.lowercase(),
                    title = item.name,
                    savePath = item.savePath,
                    contentPath = item.contentPath,
                    status = mapQbitState(item.state, item.progress),
                    progress = item.progress.coerceIn(0f, 1f),
                    totalBytes = resolvedTotal,
                    downloadedBytes = item.downloaded.coerceAtLeast(0L),
                    downloadSpeedBps = item.dlspeed.coerceAtLeast(0L),
                    uploadSpeedBps = item.upspeed.coerceAtLeast(0L),
                    numSeeds = item.numSeeds.coerceAtLeast(0),
                    numPeers = item.numLeechs.coerceAtLeast(0),
                    addedAtMs = if (item.addedOn > 0L) item.addedOn * 1000L else 0L,
                    completedAtMs = if (item.completionOn > 0L) item.completionOn * 1000L else 0L,
                    errorMessage = if (item.state.equals("error", true) || item.state.equals("missingFiles", true)) {
                        "Ошибка qBittorrent: ${item.state}"
                    } else {
                        null
                    },
                )
            }
        }
    }

    override suspend fun getTaskFiles(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<List<ManagedRemoteFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanHash = hashOrId.trim().lowercase()
            require(cleanHash.isNotEmpty()) { "Не указан hash торрента" }
            val encoded = java.net.URLEncoder.encode(cleanHash, "UTF-8")
            val rawJson = executeGetText(profile, apiPassword, "/api/v2/torrents/files?hash=$encoded")
            val parsed = json.decodeFromString<List<QbitFileJson>>(rawJson)
            parsed.mapIndexed { idx, file ->
                val normRel = file.name.replace('/', '\\').trim('\\')
                val leaf = normRel.substringAfterLast('\\', normRel)
                ManagedRemoteFile(
                    index = if (file.index >= 0) file.index else idx,
                    relativePath = normRel,
                    name = leaf,
                    sizeBytes = file.size.coerceAtLeast(0L),
                    progress = file.progress.coerceIn(0f, 1f),
                )
            }
        }
    }

    override suspend fun pauseTask(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanHash = hashOrId.trim().lowercase()
            require(cleanHash.isNotEmpty())
            val form = FormBody.Builder().add("hashes", cleanHash).build()
            try {
                executePostWithAuthRetry(profile, apiPassword, "/api/v2/torrents/pause") { form }
            } catch (e: HttpStatusException) {
                if (e.code == 404) {
                    // qBittorrent v5.0+ renamed pause -> stop
                    executePostWithAuthRetry(profile, apiPassword, "/api/v2/torrents/stop") { form }
                } else {
                    throw e
                }
            }
            Unit
        }
    }

    override suspend fun resumeTask(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanHash = hashOrId.trim().lowercase()
            require(cleanHash.isNotEmpty())
            val form = FormBody.Builder().add("hashes", cleanHash).build()
            try {
                executePostWithAuthRetry(profile, apiPassword, "/api/v2/torrents/resume") { form }
            } catch (e: HttpStatusException) {
                if (e.code == 404) {
                    // qBittorrent v5.0+ renamed resume -> start
                    executePostWithAuthRetry(profile, apiPassword, "/api/v2/torrents/start") { form }
                } else {
                    throw e
                }
            }
            Unit
        }
    }

    suspend fun recheckTask(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanHash = hashOrId.trim().lowercase()
            require(cleanHash.isNotEmpty())
            val form = FormBody.Builder().add("hashes", cleanHash).build()
            executePostWithAuthRetry(profile, apiPassword, "/api/v2/torrents/recheck") { form }
            Unit
        }
    }

    suspend fun renameFolder(
        profile: ManagedServerProfile,
        apiPassword: String,
        hash: String,
        oldPath: String,
        newPath: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanHash = hash.trim().lowercase()
            require(cleanHash.isNotEmpty() && oldPath.isNotBlank() && newPath.isNotBlank())
            val form = FormBody.Builder()
                .add("hash", cleanHash)
                .add("oldPath", oldPath)
                .add("newPath", newPath)
                .build()
            executePostWithAuthRetry(profile, apiPassword, "/api/v2/torrents/renameFolder") { form }
            Unit
        }
    }

    private fun ensureCategory(profile: ManagedServerProfile, apiPassword: String, category: String) {
        runCatching {
            val form = FormBody.Builder()
                .add("category", category)
                .add("savePath", "")
                .build()
            executePostWithAuthRetry(profile, apiPassword, "/api/v2/torrents/createCategory") { form }
        }
    }

    private fun ensureAuthenticated(
        profile: ManagedServerProfile,
        apiPassword: String,
        forceRefresh: Boolean,
    ): String {
        val cacheKey = profile.id.ifBlank { profile.baseUrl() }
        if (!forceRefresh) {
            sidCache[cacheKey]?.let { return it }
        }
        val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
        if (profile.username.isBlank() && apiPassword.isEmpty()) {
            // Check if LAN IP whitelist / no-auth mode is enabled in qBittorrent
            val probeReq = Request.Builder()
                .url("${profile.baseUrl()}/api/v2/app/version")
                .get()
                .build()
            client.newCall(probeReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    sidCache[cacheKey] = ""
                    return ""
                }
                if (resp.code == 403) {
                    error("qBittorrent требует логин и пароль (HTTP 403)")
                }
            }
        }

        val loginBody = FormBody.Builder()
            .add("username", profile.username.trim())
            .add("password", apiPassword)
            .build()
        val loginReq = Request.Builder()
            .url("${profile.baseUrl()}/api/v2/auth/login")
            .post(loginBody)
            .build()
        client.newCall(loginReq).execute().use { resp ->
            val body = resp.body.string().trim()
            if (!resp.isSuccessful) {
                error("Ошибка входа в qBittorrent (HTTP ${resp.code})")
            }
            if (!body.equals("Ok.", ignoreCase = true)) {
                error("Неверный логин или пароль qBittorrent ($body)")
            }
            val sidCookie = resp.headers("Set-Cookie")
                .mapNotNull { header ->
                    header.substringBefore(';').trim().takeIf { it.contains('=') }
                }
                .distinct()
                .joinToString("; ")
            sidCache[cacheKey] = sidCookie
            return sidCookie
        }
    }

    private fun executeGetText(
        profile: ManagedServerProfile,
        apiPassword: String,
        pathWithQuery: String,
    ): String {
        val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
        val cacheKey = profile.id.ifBlank { profile.baseUrl() }
        var sid = ensureAuthenticated(profile, apiPassword, forceRefresh = false)
        repeat(2) { attempt ->
            val reqBuilder = Request.Builder()
                .url("${profile.baseUrl()}$pathWithQuery")
                .get()
            if (sid.isNotEmpty()) reqBuilder.header("Cookie", sid)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 403 && attempt == 0) {
                    sidCache.remove(cacheKey)
                    sid = ensureAuthenticated(profile, apiPassword, forceRefresh = true)
                    return@use
                }
                val text = resp.body.string()
                if (!resp.isSuccessful) {
                    throw HttpStatusException(resp.code, "qBittorrent HTTP ${resp.code}: ${text.take(120)}")
                }
                return text
            }
        }
        error("Не удалось выполнить авторизованный запрос к qBittorrent")
    }

    private fun executePostWithAuthRetry(
        profile: ManagedServerProfile,
        apiPassword: String,
        path: String,
        bodyProvider: () -> okhttp3.RequestBody,
    ): String {
        val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
        val cacheKey = profile.id.ifBlank { profile.baseUrl() }
        var sid = ensureAuthenticated(profile, apiPassword, forceRefresh = false)
        repeat(2) { attempt ->
            val reqBuilder = Request.Builder()
                .url("${profile.baseUrl()}$path")
                .post(bodyProvider())
            if (sid.isNotEmpty()) reqBuilder.header("Cookie", sid)
            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 403 && attempt == 0) {
                    sidCache.remove(cacheKey)
                    sid = ensureAuthenticated(profile, apiPassword, forceRefresh = true)
                    return@use
                }
                val text = resp.body.string()
                if (!resp.isSuccessful) {
                    throw HttpStatusException(resp.code, "qBittorrent HTTP ${resp.code}: ${text.take(120)}")
                }
                return text
            }
        }
        error("Не удалось отправить POST-запрос в qBittorrent")
    }

    private class HttpStatusException(val code: Int, message: String) : IllegalStateException(message)

    companion object {
        private const val TAG = "RuBooksQbit"

        internal fun mapQbitState(state: String, progress: Float): ManagedTaskStatus =
            when (state.lowercase()) {
                "error", "missingfiles" -> ManagedTaskStatus.ERROR
                "uploading", "stalledup", "queuedup", "checkingup", "forcedup" -> ManagedTaskStatus.SEEDING
                "pausedup", "stoppedup" -> ManagedTaskStatus.COMPLETED
                "downloading", "forceddl", "metadl", "stalleddl",
                "allocating", "checkingdl", "checkingresumedata", "moving",
                -> ManagedTaskStatus.DOWNLOADING
                "queueddl", "pauseddl", "stoppeddl" ->
                    if (progress >= 0.9999f) ManagedTaskStatus.COMPLETED else ManagedTaskStatus.QUEUED
                else ->
                    if (progress >= 0.9999f) ManagedTaskStatus.COMPLETED else ManagedTaskStatus.DOWNLOADING
            }
    }
}
