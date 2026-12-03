package com.rubooks.app.data.torrents

import com.rubooks.app.data.diagnostics.AppDebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

private data class SynoApiEndpointInfo(
    val name: String,
    val path: String,
    val minVersion: Int,
    val maxVersion: Int,
)

private data class SynoSession(
    val sid: String,
    val synoToken: String,
    val apis: Map<String, SynoApiEndpointInfo>,
)

/**
 * Адаптер штатного Synology Download Station (DSM 6.x / 7.1.1+):
 * - динамически определяет пути и версии через `SYNO.API.Info`;
 * - авторизуется через `SYNO.API.Auth` с поддержкой `X-SYNO-TOKEN` (DSM 7 CSRF);
 * - предварительно создаёт вложенные папки через `SYNO.FileStation.CreateFolder` (`force_parent=true`),
 *   чтобы избежать ошибок `406/408` при создании задачи с индивидуальным `destination`;
 * - поддерживает `SYNO.DownloadStation2.Task` (v2 multipart/url) и fallback на `SYNO.DownloadStation.Task`;
 * - отслеживает прогресс, файлы, завершение и сохранение раздачи (`seeding`).
 */
class SynologyDownloadStationAdapter(
    private val smbFolderEnsurer: (suspend (ManagedServerProfile, String) -> Boolean)? = null,
) : TorrentClientAdapter {
    override val supportedType: TorrentClientType = TorrentClientType.SYNOLOGY_DOWNLOAD_STATION

    private val json = Json { ignoreUnknownKeys = true }
    private val sessionCache = ConcurrentHashMap<String, SynoSession>()

    override suspend fun testConnection(
        profile: ManagedServerProfile,
        apiPassword: String,
    ): Result<ClientDiagnostics> = withContext(Dispatchers.IO) {
        runCatching {
            require(profile.host.isNotBlank()) { "Укажите адрес NAS Synology" }
            val session = ensureSession(profile, apiPassword, forceRefresh = true)
            val hasDs2 = session.apis.containsKey(API_DS2_TASK)
            val hasDs1 = session.apis.containsKey(API_DS1_TASK)
            require(hasDs2 || hasDs1) {
                "Пакет Download Station не найден или API недоступен в DSM"
            }

            // Lightweight task count probe to avoid slow metadata fetches during Diagnostics
            val taskCount = probeTaskCountInternal(profile, session, apiPassword).getOrThrow()

            // Verify shared folder visibility via FileStation if available
            val cleanRoot = normalizeSynologyDestination(profile.libraryRootPath)
            val rootSharedFolder = cleanRoot.substringBefore('/')
            var fsNote = ""
            if (rootSharedFolder.isNotEmpty() && session.apis.containsKey(API_FS_LIST)) {
                val fsOk = checkFileStationPathExists(profile, session, "/$rootSharedFolder")
                fsNote = if (fsOk) {
                    " • папка «$rootSharedFolder» доступна"
                } else {
                    " • внимание: папка «$rootSharedFolder» не найдена в FileStation"
                }
            }

            val apiLabel = when {
                hasDs2 -> "DS2 v${session.apis[API_DS2_TASK]?.maxVersion ?: 2}"
                else -> "DS1 v${session.apis[API_DS1_TASK]?.maxVersion ?: 1}"
            }
            ClientDiagnostics(
                ok = true,
                clientVersion = "Synology Download Station",
                apiVersion = apiLabel,
                message = "Подключено ($apiLabel) • задач в клиенте: $taskCount$fsNote",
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
                val destination = normalizeSynologyDestination(request.targetSavePath)
                require(destination.isNotEmpty()) {
                    "Конечный путь Synology пуст (укажите общую папку NAS в настройках профиля)"
                }

                val session = ensureSession(profile, request.apiPassword, forceRefresh = false)
                val hashLower = request.infoHashHint?.trim()?.lowercase().orEmpty()

                // 1. Check duplicate task by infoHash in URI
                val beforeTasks = listTasksInternal(profile, session, request.apiPassword).getOrDefault(emptyList())
                if (hashLower.isNotEmpty()) {
                    val existing = beforeTasks.firstOrNull {
                        it.infoHash.equals(hashLower, ignoreCase = true)
                    }
                    if (existing != null) {
                        AppDebugLog.i(TAG, "Synology task for $hashLower already exists: ${existing.remoteTaskId}")
                        return@runCatching AddTorrentReceipt(
                            remoteTaskId = existing.remoteTaskId,
                            infoHash = hashLower,
                            actualSavePath = existing.savePath.ifBlank { destination },
                            verifiedByClient = true,
                            alreadyExisted = true,
                        )
                    }
                }

                // 2. Ensure destination folder hierarchy exists BEFORE calling DownloadStation create
                val folderCreated = ensureDestinationFolder(profile, session, destination)
                if (!folderCreated && smbFolderEnsurer != null) {
                    val smbRes = runCatching { smbFolderEnsurer.invoke(profile, destination) }
                    AppDebugLog.i(TAG, "Synology FileStation mkdir failed for '$destination', SMB mkdir ok=${smbRes.isSuccess}")
                }

                // 3. Create Download Station task (prefer SYNO.DownloadStation2.Task if exposed on DSM 7.x)
                val beforeIds = beforeTasks.mapTo(hashSetOf()) { it.remoteTaskId }
                val startedAtSec = (System.currentTimeMillis() / 1000L) - 5L

                val created = createTaskWithFallbacks(profile, session, request, destination)

                // 4. Match newly created task_id (since DSM Task.create typically returns data: {})
                var matched: ManagedRemoteTaskInfo? = null
                repeat(4) { attempt ->
                    if (attempt > 0) delay(400)
                    val current = listTasksInternal(profile, session, request.apiPassword).getOrDefault(emptyList())
                    matched = matchCreatedTask(
                        tasks = current,
                        beforeIds = beforeIds,
                        infoHashHint = hashLower,
                        destination = destination,
                        startedAtSec = startedAtSec,
                    )
                    if (matched != null) return@repeat
                }

                AppDebugLog.i(
                    TAG,
                    "Synology added task: id=${matched?.remoteTaskId ?: created}, dest=$destination, verified=${matched != null}",
                )
                AddTorrentReceipt(
                    remoteTaskId = matched?.remoteTaskId ?: created,
                    infoHash = matched?.infoHash?.ifBlank { hashLower } ?: hashLower,
                    actualSavePath = matched?.savePath?.ifBlank { destination } ?: destination,
                    verifiedByClient = matched != null,
                )
            }
        }

    override suspend fun listTasks(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashesOrIds: Set<String>,
    ): Result<List<ManagedRemoteTaskInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val session = ensureSession(profile, apiPassword, forceRefresh = false)
            val all = listTasksInternal(profile, session, apiPassword).getOrThrow()
            if (hashesOrIds.isEmpty()) return@runCatching all
            val needles = hashesOrIds.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            all.filter {
                it.remoteTaskId.lowercase() in needles ||
                    (it.infoHash.isNotEmpty() && it.infoHash.lowercase() in needles)
            }
        }
    }

    override suspend fun getTaskFiles(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<List<ManagedRemoteFile>> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = hashOrId.trim()
            require(cleanId.isNotEmpty()) { "Не указан ID задачи Synology" }
            val session = ensureSession(profile, apiPassword, forceRefresh = false)
            val ep = session.apis[API_DS1_TASK]
                ?: SynoApiEndpointInfo(API_DS1_TASK, "DownloadStation/task.cgi", 1, 3)
            val version = ep.maxVersion.coerceIn(1, 3)
            val params = mapOf(
                "api" to ep.name,
                "version" to version.toString(),
                "method" to "getinfo",
                "id" to cleanId,
                "additional" to "detail,transfer,file",
            )
            val root = callSynoGet(profile, session, apiPassword, ep.path, params)
            val tasksArr = root["data"]?.asObjectOrNull()?.get("tasks")?.asArrayOrNull()
                ?: return@runCatching emptyList()
            val taskObj = tasksArr.firstOrNull()?.asObjectOrNull() ?: return@runCatching emptyList()
            val filesArr = taskObj["additional"]?.asObjectOrNull()?.get("file")?.asArrayOrNull()
                ?: return@runCatching emptyList()
            filesArr.mapIndexedNotNull { idx, elem ->
                val obj = elem.asObjectOrNull() ?: return@mapIndexedNotNull null
                val rawName = obj.str("filename").ifBlank { obj.str("name") }
                if (rawName.isBlank()) return@mapIndexedNotNull null
                val size = obj.long("size")
                val done = obj.long("size_downloaded")
                val prog = if (size > 0L) (done.toFloat() / size.toFloat()).coerceIn(0f, 1f) else 0f
                val normRel = rawName.replace('/', '\\').trim('\\')
                val leaf = normRel.substringAfterLast('\\', normRel)
                ManagedRemoteFile(
                    index = obj.int("id").takeIf { it >= 0 } ?: idx,
                    relativePath = normRel,
                    name = leaf,
                    sizeBytes = size,
                    progress = prog,
                )
            }
        }
    }

    override suspend fun pauseTask(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<Unit> = changeTaskState(profile, apiPassword, hashOrId, "pause")

    override suspend fun resumeTask(
        profile: ManagedServerProfile,
        apiPassword: String,
        hashOrId: String,
    ): Result<Unit> = changeTaskState(profile, apiPassword, hashOrId, "resume")

    private suspend fun changeTaskState(
        profile: ManagedServerProfile,
        apiPassword: String,
        taskId: String,
        method: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = taskId.trim()
            require(cleanId.isNotEmpty()) { "Не указан ID задачи Synology" }
            val session = ensureSession(profile, apiPassword, forceRefresh = false)
            val ep = session.apis[API_DS1_TASK]
                ?: SynoApiEndpointInfo(API_DS1_TASK, "DownloadStation/task.cgi", 1, 3)
            callSynoGet(
                profile = profile,
                session = session,
                apiPassword = apiPassword,
                cgiPath = ep.path,
                params = mapOf(
                    "api" to ep.name,
                    "version" to ep.minVersion.toString(),
                    "method" to method,
                    "id" to cleanId,
                ),
            )
            Unit
        }
    }

    private fun probeTaskCountInternal(
        profile: ManagedServerProfile,
        session: SynoSession,
        apiPassword: String,
    ): Result<Int> = runCatching {
        val ds2 = session.apis[API_DS2_TASK]
        if (ds2 != null) {
            val res = runCatching {
                val root = callSynoGet(
                    profile = profile,
                    session = session,
                    apiPassword = apiPassword,
                    cgiPath = ds2.path,
                    params = mapOf(
                        "api" to ds2.name,
                        "version" to ds2.maxVersion.coerceIn(1, 2).toString(),
                        "method" to "list",
                        "offset" to "0",
                        "limit" to "1",
                    ),
                )
                val dataObj = root["data"]?.asObjectOrNull()
                dataObj?.int("total")?.takeIf { it >= 0 }
                    ?: dataObj?.get("task")?.asArrayOrNull()?.size
            }.getOrNull()
            if (res != null) return@runCatching res
        }

        val ep = session.apis[API_DS1_TASK]
            ?: SynoApiEndpointInfo(API_DS1_TASK, "DownloadStation/task.cgi", 1, 3)
        val root = callSynoGet(
            profile = profile,
            session = session,
            apiPassword = apiPassword,
            cgiPath = ep.path,
            params = mapOf(
                "api" to ep.name,
                "version" to ep.maxVersion.coerceIn(1, 3).toString(),
                "method" to "list",
            ),
        )
        val dataObj = root["data"]?.asObjectOrNull()
        dataObj?.get("tasks")?.asArrayOrNull()?.size
            ?: dataObj?.int("total")?.takeIf { it >= 0 }
            ?: 0
    }

    private fun listTasksInternal(
        profile: ManagedServerProfile,
        session: SynoSession,
        apiPassword: String,
    ): Result<List<ManagedRemoteTaskInfo>> = runCatching {
        val ep = session.apis[API_DS1_TASK]
            ?: SynoApiEndpointInfo(API_DS1_TASK, "DownloadStation/task.cgi", 1, 3)
        val version = ep.maxVersion.coerceIn(1, 3)
        val root = callSynoGet(
            profile = profile,
            session = session,
            apiPassword = apiPassword,
            cgiPath = ep.path,
            params = mapOf(
                "api" to ep.name,
                "version" to version.toString(),
                "method" to "list",
                "additional" to "detail,transfer",
            ),
        )
        val tasksArr = root["data"]?.asObjectOrNull()?.get("tasks")?.asArrayOrNull()
            ?: return@runCatching emptyList()
        tasksArr.mapNotNull { parseTaskObject(it.asObjectOrNull()) }
    }

    private fun createTaskWithFallbacks(
        profile: ManagedServerProfile,
        session: SynoSession,
        request: AddTorrentRequest,
        destination: String,
    ): String {
        val attempts = buildList<Pair<String, () -> String>> {
            val hasDs2 = session.apis.containsKey(API_DS2_TASK)
            val hasDs1 = session.apis.containsKey(API_DS1_TASK)
            if (hasDs2) {
                add("DS2" to { createTaskV2(profile, session, request, destination, forceUrl = false) })
            }
            if (hasDs1) {
                add("DS1" to { createTaskV1(profile, session, request, destination, forceUrl = false) })
            }
            if (request.torrentBytes != null && !request.magnetUrl.isNullOrBlank()) {
                if (hasDs2) {
                    add("DS2-magnet" to { createTaskV2(profile, session, request, destination, forceUrl = true) })
                }
                if (hasDs1) {
                    add("DS1-magnet" to { createTaskV1(profile, session, request, destination, forceUrl = true) })
                }
            }
        }
        var lastError: Throwable? = null
        for ((label, call) in attempts) {
            val res = runCatching { call() }
            if (res.isSuccess) {
                AppDebugLog.i(TAG, "Synology $label create succeeded (dest=$destination, hasBytes=${request.torrentBytes != null})")
                return res.getOrThrow()
            }
            lastError = res.exceptionOrNull()
            AppDebugLog.w(TAG, "Synology $label create failed: ${lastError?.message}")
        }
        throw (lastError ?: IllegalStateException("Не удалось создать задачу в Synology Download Station"))
    }

    private fun createTaskV2(
        profile: ManagedServerProfile,
        session: SynoSession,
        request: AddTorrentRequest,
        destination: String,
        forceUrl: Boolean = false,
    ): String {
        val ep = session.apis[API_DS2_TASK] ?: SynoApiEndpointInfo(API_DS2_TASK, "entry.cgi", 2, 2)
        val version = ep.maxVersion.coerceIn(1, 2)
        val quotedDestination = "\"${escapeJsonString(destination)}\""
        val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("api", ep.name)
            .addFormDataPart("version", version.toString())
            .addFormDataPart("method", "create")
            .addFormDataPart("destination", quotedDestination)
            .addFormDataPart("create_list", "false")

        if (!forceUrl && request.torrentBytes != null) {
            val fileName = request.torrentFileName.ifBlank { "book.torrent" }
            mb.addFormDataPart("type", "\"file\"")
            mb.addFormDataPart("file", "[\"torrent\"]")
            mb.addFormDataPart("mtime", System.currentTimeMillis().toString())
            mb.addFormDataPart("size", request.torrentBytes.size.toString())
            mb.addFormDataPart(
                "torrent",
                fileName,
                request.torrentBytes.toRequestBody("application/x-bittorrent".toMediaType()),
            )
        } else {
            val escapedMagnet = escapeJsonString(request.magnetUrl!!.trim())
            mb.addFormDataPart("type", "\"url\"")
            mb.addFormDataPart("url", "[\"$escapedMagnet\"]")
        }

        val root = callSynoPostMultipart(profile, session, request.apiPassword, ep.path, mb.build())
        val dataObj = root["data"]?.asObjectOrNull()
        val taskId = dataObj?.get("task_id")?.asArrayOrNull()?.firstOrNull()?.jsonPrimitive?.contentOrNull
            ?: dataObj?.str("task_id")
            ?: dataObj?.get("list_id")?.asArrayOrNull()?.firstOrNull()?.jsonPrimitive?.contentOrNull
            ?: ""
        return taskId
    }

    private fun createTaskV1(
        profile: ManagedServerProfile,
        session: SynoSession,
        request: AddTorrentRequest,
        destination: String,
        forceUrl: Boolean = false,
    ): String {
        val ep = session.apis[API_DS1_TASK] ?: SynoApiEndpointInfo(API_DS1_TASK, "DownloadStation/task.cgi", 1, 3)
        // SYNO.DownloadStation.Task `create` method uses version 1 on DSM 6/7
        val version = 1
        val root = if (!forceUrl && request.torrentBytes != null) {
            val fileName = request.torrentFileName.ifBlank { "book.torrent" }
            val mb = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("api", ep.name)
                .addFormDataPart("version", version.toString())
                .addFormDataPart("method", "create")
                .addFormDataPart("_sid", session.sid)
                .addFormDataPart("destination", destination)
                .addFormDataPart(
                    "file",
                    fileName,
                    request.torrentBytes.toRequestBody("application/x-bittorrent".toMediaType()),
                )
            callSynoPostMultipart(profile, session, request.apiPassword, ep.path, mb.build())
        } else {
            val form = FormBody.Builder()
                .add("api", ep.name)
                .add("version", version.toString())
                .add("method", "create")
                .add("_sid", session.sid)
                .add("destination", destination)
                .add("uri", request.magnetUrl!!.trim())
                .build()
            callSynoPostFormWithRetry(profile, session, request.apiPassword, ep.path, form)
        }
        val dataObj = root["data"]?.asObjectOrNull()
        return dataObj?.str("id").orEmpty()
    }

    /**
     * Предварительно создаёт недостающие вложенные каталоги через `SYNO.FileStation.CreateFolder` (`force_parent=true`),
     * а при необходимости создаёт сегменты пошагово.
     */
    private fun ensureDestinationFolder(
        profile: ManagedServerProfile,
        session: SynoSession,
        destination: String,
    ): Boolean {
        val clean = normalizeSynologyDestination(destination)
        val segments = clean.split('/').filter { it.isNotEmpty() }
        if (segments.size <= 1) return true // Top shared folder must exist already

        val ep = session.apis[API_FS_CREATE_FOLDER] ?: return false
        val parentPath = "/" + segments.dropLast(1).joinToString("/")
        val leafName = segments.last()
        val version = ep.maxVersion.coerceIn(1, 2)

        val directOk = runCatching {
            val form = FormBody.Builder()
                .add("api", ep.name)
                .add("version", version.toString())
                .add("method", "create")
                .add("folder_path", "[\"${escapeJsonString(parentPath)}\"]")
                .add("name", "[\"${escapeJsonString(leafName)}\"]")
                .add("force_parent", "true")
                .build()
            val root = callSynoPostForm(profile, session, ep.path, form)
            root["success"]?.jsonPrimitive?.booleanOrNull == true
        }.getOrElse { err ->
            val msg = err.message.orEmpty()
            msg.contains("1100") || msg.contains("408")
        }
        if (directOk) return true

        // Fallback: create nested subdirectories segment by segment from the shared folder root
        var curParent = "/${segments.first()}"
        for (idx in 1 until segments.size) {
            val seg = segments[idx]
            val stepOk = runCatching {
                val form = FormBody.Builder()
                    .add("api", ep.name)
                    .add("version", version.toString())
                    .add("method", "create")
                    .add("folder_path", "[\"${escapeJsonString(curParent)}\"]")
                    .add("name", "[\"${escapeJsonString(seg)}\"]")
                    .add("force_parent", "true")
                    .build()
                val root = callSynoPostForm(profile, session, ep.path, form)
                root["success"]?.jsonPrimitive?.booleanOrNull == true
            }.getOrElse { err ->
                val msg = err.message.orEmpty()
                msg.contains("1100") || msg.contains("408")
            }
            if (!stepOk) return false
            curParent = "$curParent/$seg"
        }
        return true
    }

    private fun checkFileStationPathExists(
        profile: ManagedServerProfile,
        session: SynoSession,
        folderPath: String,
    ): Boolean {
        val ep = session.apis[API_FS_LIST] ?: return false
        return runCatching {
            val root = callSynoGetRaw(
                profile = profile,
                session = session,
                cgiPath = ep.path,
                params = mapOf(
                    "api" to ep.name,
                    "version" to ep.maxVersion.coerceIn(1, 2).toString(),
                    "method" to "list",
                    "folder_path" to folderPath,
                    "limit" to "1",
                ),
            )
            root["success"]?.jsonPrimitive?.booleanOrNull == true
        }.getOrDefault(false)
    }

    private fun ensureSession(
        profile: ManagedServerProfile,
        apiPassword: String,
        forceRefresh: Boolean,
    ): SynoSession {
        val key = profile.id.ifBlank { profile.baseUrl() }
        if (!forceRefresh) {
            sessionCache[key]?.let { return it }
        }

        val apis = queryApiInfo(profile)
        val authEp = apis[API_AUTH] ?: SynoApiEndpointInfo(API_AUTH, "entry.cgi", 1, 7)
        val authVersion = authEp.maxVersion.coerceIn(1, 7)

        val form = FormBody.Builder()
            .add("api", API_AUTH)
            .add("version", authVersion.toString())
            .add("method", "login")
            .add("account", profile.username.trim())
            .add("passwd", apiPassword)
            .add("session", "DownloadStation")
            .add("format", "sid")
        if (authVersion >= 3) {
            form.add("enable_syno_token", "yes")
        }

        val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
        val req = Request.Builder()
            .url("${profile.baseUrl()}/webapi/${authEp.path}")
            .post(form.build())
            .build()

        val root = client.newCall(req).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) {
                error("Synology HTTP ${resp.code} при авторизации")
            }
            json.parseToJsonElement(text).jsonObject
        }

        if (root["success"]?.jsonPrimitive?.booleanOrNull != true) {
            val code = root["error"]?.asObjectOrNull()?.int("code") ?: -1
            error(formatSynoAuthError(code))
        }
        val dataObj = root["data"]?.asObjectOrNull() ?: error("Пустой ответ авторизации Synology")
        val sid = dataObj.str("sid")
        val synoToken = dataObj.str("synotoken")
        require(sid.isNotBlank()) { "Synology не вернула SID сессии" }

        val session = SynoSession(sid = sid, synoToken = synoToken, apis = apis)
        sessionCache[key] = session
        return session
    }

    private fun queryApiInfo(profile: ManagedServerProfile): Map<String, SynoApiEndpointInfo> {
        val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
        val query = "SYNO.API.Auth,SYNO.DownloadStation.Task,SYNO.DownloadStation2.Task,SYNO.FileStation.CreateFolder,SYNO.FileStation.List"
        val url = "${profile.baseUrl()}/webapi/query.cgi?api=SYNO.API.Info&version=1&method=query&query=${URLEncoder.encode(query, "UTF-8")}"
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val root = json.parseToJsonElement(resp.body.string()).jsonObject
                val data = root["data"]?.asObjectOrNull() ?: return@use emptyMap()
                buildMap {
                    for ((apiName, elem) in data) {
                        val obj = elem.asObjectOrNull() ?: continue
                        val path = obj.str("path").trimStart('/').ifBlank { "entry.cgi" }
                        put(
                            apiName,
                            SynoApiEndpointInfo(
                                name = apiName,
                                path = path,
                                minVersion = obj.int("minVersion").coerceAtLeast(1),
                                maxVersion = obj.int("maxVersion").coerceAtLeast(1),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun callSynoGet(
        profile: ManagedServerProfile,
        session: SynoSession,
        apiPassword: String,
        cgiPath: String,
        params: Map<String, String>,
    ): JsonObject {
        var curSession = session
        repeat(2) { attempt ->
            val root = callSynoGetRaw(profile, curSession, cgiPath, params)
            if (root["success"]?.jsonPrimitive?.booleanOrNull == true) {
                return root
            }
            val code = root["error"]?.asObjectOrNull()?.int("code") ?: -1
            if (code in SESSION_EXPIRED_CODES && attempt == 0) {
                sessionCache.remove(profile.id.ifBlank { profile.baseUrl() })
                curSession = ensureSession(profile, apiPassword, forceRefresh = true)
                return@repeat
            }
            error(formatSynoTaskError(code))
        }
        error("Не удалось выполнить запрос к Synology API")
    }

    private fun callSynoGetRaw(
        profile: ManagedServerProfile,
        session: SynoSession,
        cgiPath: String,
        params: Map<String, String>,
    ): JsonObject {
        val qs = buildString {
            params.entries.forEachIndexed { idx, (k, v) ->
                if (idx > 0) append('&')
                append(URLEncoder.encode(k, "UTF-8"))
                append('=')
                append(URLEncoder.encode(v, "UTF-8"))
            }
            append("&_sid=")
            append(URLEncoder.encode(session.sid, "UTF-8"))
        }
        val reqBuilder = Request.Builder()
            .url("${profile.baseUrl()}/webapi/${cgiPath.trimStart('/')}?$qs")
            .get()
            .header("Cookie", "id=${session.sid}")
        if (session.synoToken.isNotEmpty()) {
            reqBuilder.header("X-SYNO-TOKEN", session.synoToken)
        }
        val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
        return client.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) {
                error("Synology HTTP ${resp.code}: ${text.take(120)}")
            }
            json.parseToJsonElement(text).jsonObject
        }
    }

    private fun callSynoPostForm(
        profile: ManagedServerProfile,
        session: SynoSession,
        cgiPath: String,
        form: FormBody,
    ): JsonObject {
        val url = "${profile.baseUrl()}/webapi/${cgiPath.trimStart('/')}?_sid=${URLEncoder.encode(session.sid, "UTF-8")}"
        val reqBuilder = Request.Builder()
            .url(url)
            .post(form)
            .header("Cookie", "id=${session.sid}")
        if (session.synoToken.isNotEmpty()) {
            reqBuilder.header("X-SYNO-TOKEN", session.synoToken)
        }
        val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
        val root = client.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) error("Synology HTTP ${resp.code}")
            json.parseToJsonElement(text).jsonObject
        }
        if (root["success"]?.jsonPrimitive?.booleanOrNull != true) {
            val code = root["error"]?.asObjectOrNull()?.int("code") ?: -1
            error("Ошибка Synology (код $code)")
        }
        return root
    }

    private fun callSynoPostFormWithRetry(
        profile: ManagedServerProfile,
        session: SynoSession,
        apiPassword: String,
        cgiPath: String,
        form: FormBody,
    ): JsonObject {
        var curSession = session
        repeat(2) { attempt ->
            val url = "${profile.baseUrl()}/webapi/${cgiPath.trimStart('/')}?_sid=${URLEncoder.encode(curSession.sid, "UTF-8")}"
            val reqBuilder = Request.Builder()
                .url(url)
                .post(form)
                .header("Cookie", "id=${curSession.sid}")
            if (curSession.synoToken.isNotEmpty()) {
                reqBuilder.header("X-SYNO-TOKEN", curSession.synoToken)
            }
            val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
            val root = client.newCall(reqBuilder.build()).execute().use { resp ->
                val text = resp.body.string()
                if (!resp.isSuccessful) error("Synology HTTP ${resp.code}: ${text.take(120)}")
                json.parseToJsonElement(text).jsonObject
            }
            if (root["success"]?.jsonPrimitive?.booleanOrNull == true) {
                return root
            }
            val code = root["error"]?.asObjectOrNull()?.int("code") ?: -1
            if (code in SESSION_EXPIRED_CODES && attempt == 0) {
                sessionCache.remove(profile.id.ifBlank { profile.baseUrl() })
                curSession = ensureSession(profile, apiPassword, forceRefresh = true)
                return@repeat
            }
            error(formatSynoTaskError(code))
        }
        error("Не удалось создать задачу в Synology Download Station")
    }

    private fun callSynoPostMultipart(
        profile: ManagedServerProfile,
        session: SynoSession,
        apiPassword: String,
        cgiPath: String,
        multipartBody: MultipartBody,
    ): JsonObject {
        var curSession = session
        repeat(2) { attempt ->
            val url = "${profile.baseUrl()}/webapi/${cgiPath.trimStart('/')}?_sid=${URLEncoder.encode(curSession.sid, "UTF-8")}"
            val reqBuilder = Request.Builder()
                .url(url)
                .post(multipartBody)
                .header("Cookie", "id=${curSession.sid}")
            if (curSession.synoToken.isNotEmpty()) {
                reqBuilder.header("X-SYNO-TOKEN", curSession.synoToken)
            }
            val client = TorrentHttpClientFactory.getClient(profile.trustSelfSignedCert)
            val root = client.newCall(reqBuilder.build()).execute().use { resp ->
                val text = resp.body.string()
                if (!resp.isSuccessful) error("Synology HTTP ${resp.code}: ${text.take(120)}")
                json.parseToJsonElement(text).jsonObject
            }
            if (root["success"]?.jsonPrimitive?.booleanOrNull == true) {
                return root
            }
            val code = root["error"]?.asObjectOrNull()?.int("code") ?: -1
            if (code in SESSION_EXPIRED_CODES && attempt == 0) {
                sessionCache.remove(profile.id.ifBlank { profile.baseUrl() })
                curSession = ensureSession(profile, apiPassword, forceRefresh = true)
                return@repeat
            }
            error(formatSynoTaskError(code))
        }
        error("Не удалось создать задачу в Synology Download Station")
    }

    private fun parseTaskObject(obj: JsonObject?): ManagedRemoteTaskInfo? {
        obj ?: return null
        val id = obj.str("id")
        if (id.isBlank()) return null
        val title = obj.str("title")
        val size = obj.long("size")
        val rawStatus = obj.str("status")
        val additional = obj["additional"]?.asObjectOrNull()
        val detail = additional?.get("detail")?.asObjectOrNull()
        val transfer = additional?.get("transfer")?.asObjectOrNull()

        val uri = detail?.str("uri").orEmpty()
        val infoHash = extractHashFromUri(uri)
        val destination = normalizeSynologyDestination(detail?.str("destination").orEmpty())
        val downloaded = transfer?.long("size_downloaded") ?: 0L
        val dlSpeed = transfer?.long("speed_download") ?: 0L
        val ulSpeed = transfer?.long("speed_upload") ?: 0L
        val createTime = detail?.long("create_time") ?: 0L
        val completedTime = detail?.long("completed_time") ?: 0L
        val seeders = detail?.int("connected_seeders")?.takeIf { it >= 0 } ?: 0
        val peers = detail?.int("total_peers")?.takeIf { it >= 0 }
            ?: detail?.int("connected_peers")?.takeIf { it >= 0 }
            ?: 0

        val progress = when {
            rawStatus.equals("finished", true) || rawStatus.equals("seeding", true) -> 1f
            size > 0L -> (downloaded.toFloat() / size.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
        val mappedStatus = mapSynologyStatus(rawStatus, progress)

        return ManagedRemoteTaskInfo(
            remoteTaskId = id,
            infoHash = infoHash,
            title = title,
            savePath = destination,
            contentPath = if (destination.isNotEmpty() && title.isNotEmpty()) "$destination/$title" else destination,
            status = mappedStatus,
            progress = progress,
            totalBytes = size,
            downloadedBytes = downloaded,
            downloadSpeedBps = dlSpeed,
            uploadSpeedBps = ulSpeed,
            numSeeds = seeders,
            numPeers = peers,
            addedAtMs = if (createTime > 0L) createTime * 1000L else 0L,
            completedAtMs = if (completedTime > 0L) completedTime * 1000L else 0L,
            errorMessage = if (mappedStatus == ManagedTaskStatus.ERROR) {
                extractStatusExtraMessage(obj, detail, rawStatus)
            } else {
                null
            },
        )
    }

    private fun extractStatusExtraMessage(
        obj: JsonObject,
        detail: JsonObject?,
        rawStatus: String,
    ): String {
        val statusExtra = obj["status_extra"]?.asObjectOrNull()
            ?: detail?.get("status_extra")?.asObjectOrNull()
        val errorDetail = statusExtra?.str("error_detail").orEmpty().ifBlank {
            obj.str("status_extra").ifBlank { detail?.str("status_extra").orEmpty() }
        }.trim()
        return when (errorDetail.lowercase()) {
            "" -> "Ошибка Synology Download Station ($rawStatus)"
            "torrent_duplicate" -> "Торрент уже есть в Synology Download Station (дубликат)"
            "broken_link" -> "Битая ссылка или повреждённый торрент на Synology"
            "file_not_found", "destination_not_found" -> "Папка назначения не найдена на Synology NAS"
            "permission_denied" -> "Нет прав на запись в папку на Synology NAS"
            "disk_full" -> "Недостаточно места на диске Synology NAS"
            else -> "Ошибка Synology: $errorDetail"
        }
    }

    private fun escapeJsonString(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        private const val TAG = "RuBooksSyno"
        private const val API_AUTH = "SYNO.API.Auth"
        private const val API_DS1_TASK = "SYNO.DownloadStation.Task"
        private const val API_DS2_TASK = "SYNO.DownloadStation2.Task"
        private const val API_FS_CREATE_FOLDER = "SYNO.FileStation.CreateFolder"
        private const val API_FS_LIST = "SYNO.FileStation.List"
        private val SESSION_EXPIRED_CODES = setOf(105, 106, 107, 119)

        internal fun normalizeSynologyDestination(raw: String): String {
            var clean = raw.trim().replace('\\', '/').trim('/')
            clean = clean.replace(Regex("^volume\\d+/", RegexOption.IGNORE_CASE), "")
            return clean.trim('/')
        }

        internal fun extractHashFromUri(uri: String): String {
            val hex = Regex("urn:btih:([A-Fa-f0-9]{40})", RegexOption.IGNORE_CASE).find(uri)
            return hex?.groupValues?.get(1)?.lowercase().orEmpty()
        }

        internal fun mapSynologyStatus(rawStatus: String, progress: Float): ManagedTaskStatus =
            when (rawStatus.lowercase()) {
                "seeding" -> ManagedTaskStatus.SEEDING
                "finished" -> ManagedTaskStatus.COMPLETED
                "downloading" -> ManagedTaskStatus.DOWNLOADING
                "waiting", "hash_checking", "hash checking", "finishing", "extracting", "filehosting_waiting" ->
                    ManagedTaskStatus.QUEUED
                "paused" -> if (progress >= 0.9999f) ManagedTaskStatus.COMPLETED else ManagedTaskStatus.QUEUED
                "error", "erroneous" -> ManagedTaskStatus.ERROR
                else -> if (progress >= 0.9999f) ManagedTaskStatus.COMPLETED else ManagedTaskStatus.DOWNLOADING
            }

        internal fun matchCreatedTask(
            tasks: List<ManagedRemoteTaskInfo>,
            beforeIds: Set<String>,
            infoHashHint: String,
            destination: String,
            startedAtSec: Long,
        ): ManagedRemoteTaskInfo? {
            if (infoHashHint.isNotBlank()) {
                tasks.firstOrNull { it.infoHash.equals(infoHashHint, ignoreCase = true) }?.let { return it }
            }
            val newlyAdded = tasks.filter { it.remoteTaskId !in beforeIds }
            if (newlyAdded.isNotEmpty()) {
                newlyAdded.firstOrNull { it.savePath.equals(destination, ignoreCase = true) }?.let { return it }
                return newlyAdded.first()
            }
            return tasks.firstOrNull {
                it.savePath.equals(destination, ignoreCase = true) &&
                    (it.addedAtMs == 0L || it.addedAtMs >= startedAtSec * 1000L)
            }
        }

        private fun formatSynoAuthError(code: Int): String = when (code) {
            400 -> "Неверный логин или пароль Synology DSM"
            401 -> "Учётная запись отключена в DSM"
            402 -> "Доступ запрещён для пользователя DSM"
            403 -> "Требуется 2FA-код (настройте отдельного пользователя API без 2FA)"
            else -> "Ошибка авторизации Synology DSM (код $code)"
        }

        private fun formatSynoTaskError(code: Int): String = when (code) {
            101 -> "Неверные параметры запроса к Synology API (101)"
            105, 106, 107, 119 -> "Сессия Synology истекла (код $code)"
            400, 401 -> "Некорректная задача или ссылка в Download Station (код $code)"
            406 -> "Нет прав на запись в целевую папку NAS (код 406)"
            408 -> "Целевая папка не найдена на NAS (код 408)"
            else -> "Ошибка Synology Download Station (код $code)"
        }
    }
}

private fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject
private fun JsonElement.asArrayOrNull(): JsonArray? = this as? JsonArray

private fun JsonObject.str(key: String): String {
    val prim = this[key] as? JsonPrimitive ?: return ""
    return prim.contentOrNull.orEmpty()
}

private fun JsonObject.long(key: String): Long {
    val prim = this[key] as? JsonPrimitive ?: return 0L
    return prim.longOrNull ?: prim.contentOrNull?.toLongOrNull() ?: 0L
}

private fun JsonObject.int(key: String): Int {
    val prim = this[key] as? JsonPrimitive ?: return -1
    return prim.intOrNull ?: prim.contentOrNull?.toIntOrNull() ?: -1
}
