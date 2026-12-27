package com.rubooks.app.data.sync

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

data class GoogleAuthSession(
    val refreshToken: String,
    val accessToken: String,
    val expiresAtMs: Long,
    val email: String,
)

data class DriveSyncFile(
    val id: String,
    val name: String,
)

/**
 * Транспорт синхронизации через Google Drive (`appDataFolder` — скрытая папка приложения).
 *
 * Авторизация использует OAuth 2.0 PKCE с локальным loopback-сервером `http://127.0.0.1:<port>/callback`,
 * что работает одинаково и на Windows 11, и на Android 8.0+ (без Play Services и привязки к SHA-1)
 * с одним Desktop OAuth Client ID из Google Cloud Console.
 */
class GoogleDriveHistorySyncBackend(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedAccessToken: String = ""
    @Volatile
    private var cachedTokenExpiresAtMs: Long = 0L
    @Volatile
    private var cachedForRefreshToken: String = ""

    fun clearTokenCache() {
        cachedAccessToken = ""
        cachedTokenExpiresAtMs = 0L
        cachedForRefreshToken = ""
    }

    /**
     * Запускает интерактивный вход через браузер (OAuth 2.0 PKCE + localhost callback).
     */
    fun signInInteractive(
        clientId: String,
        clientSecret: String,
        openBrowser: (String) -> Unit,
        timeoutMs: Int = 180_000,
    ): Result<GoogleAuthSession> = runCatching {
        val cleanClientId = clientId.trim()
        require(cleanClientId.isNotEmpty()) {
            "Укажите Google OAuth Client ID (тип Desktop app в Google Cloud Console)"
        }
        val codeVerifier = generateCodeVerifier()
        val codeChallenge = generateCodeChallengeS256(codeVerifier)
        val state = UUID.randomUUID().toString().replace("-", "")

        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = timeoutMs
            val port = server.localPort
            val redirectUri = "http://127.0.0.1:$port/callback"

            val authUrl = buildString {
                append(AUTH_ENDPOINT)
                append("?client_id=").append(urlEnc(cleanClientId))
                append("&redirect_uri=").append(urlEnc(redirectUri))
                append("&response_type=code")
                append("&scope=").append(urlEnc(SCOPES))
                append("&access_type=offline")
                append("&prompt=consent")
                append("&code_challenge=").append(urlEnc(codeChallenge))
                append("&code_challenge_method=S256")
                append("&state=").append(urlEnc(state))
            }

            openBrowser(authUrl)

            var authCode: String? = null
            var authError: String? = null
            val deadline = System.currentTimeMillis() + timeoutMs
            while (authCode == null && authError == null && System.currentTimeMillis() < deadline) {
                val socket = server.accept()
                socket.use { s ->
                    s.soTimeout = 10_000
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    val pathWithQuery = requestLine.split(' ').getOrNull(1).orEmpty()
                    if (!pathWithQuery.startsWith("/callback")) {
                        writeHttpHtml(s, 200, "RuBooks OAuth", "Ожидание авторизации...")
                        return@use
                    }
                    val params = parseQueryParams(pathWithQuery.substringAfter('?', ""))
                    val returnedState = params["state"].orEmpty()
                    val err = params["error"]
                    val code = params["code"]
                    when {
                        !err.isNullOrBlank() -> {
                            authError = "Авторизация отменена: $err"
                            writeHttpHtml(s, 200, "RuBooks — Ошибка входа", "<h2>Авторизация отменена</h2><p>$err</p>")
                        }
                        returnedState != state -> {
                            authError = "Несовпадение параметра state (OAuth)"
                            writeHttpHtml(s, 400, "RuBooks — Ошибка", "<h2>Ошибка безопасности (state mismatch)</h2>")
                        }
                        !code.isNullOrBlank() -> {
                            authCode = code
                            writeHttpHtml(
                                s,
                                200,
                                "RuBooks — Вход выполнен",
                                "<h2 style='color:#22c55e'>&#10004; Вход в Google выполнен!</h2><p>Теперь вы можете закрыть эту вкладку и вернуться в RuBooks.</p>",
                            )
                        }
                        else -> {
                            authError = "Google не вернул код авторизации"
                            writeHttpHtml(s, 400, "RuBooks — Ошибка", "<h2>Не получен код авторизации</h2>")
                        }
                    }
                }
            }

            if (authError != null) error(authError!!)
            val code = authCode ?: error("Истекло время ожидания входа в браузере")

            val form = FormBody.Builder()
                .add("client_id", cleanClientId)
                .apply { if (clientSecret.isNotBlank()) add("client_secret", clientSecret.trim()) }
                .add("code", code)
                .add("code_verifier", codeVerifier)
                .add("grant_type", "authorization_code")
                .add("redirect_uri", redirectUri)
                .build()

            val tokenReq = Request.Builder()
                .url(TOKEN_ENDPOINT)
                .post(form)
                .build()

            val tokenObj = httpClient.newCall(tokenReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("Google OAuth token HTTP ${resp.code}: ${extractGoogleError(raw)}")
                }
                json.parseToJsonElement(raw).jsonObject
            }

            val accessToken = tokenObj["access_token"]?.jsonPrimitive?.content.orEmpty()
            val refreshToken = tokenObj["refresh_token"]?.jsonPrimitive?.content.orEmpty()
            val expiresIn = tokenObj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
            require(accessToken.isNotBlank()) { "Google не вернул access_token" }
            require(refreshToken.isNotBlank()) {
                "Google не вернул refresh_token — попробуйте отозвать доступ RuBooks в myaccount.google.com/permissions и войти снова"
            }

            val expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
            cachedAccessToken = accessToken
            cachedTokenExpiresAtMs = expiresAtMs
            cachedForRefreshToken = refreshToken

            val email = fetchUserEmail(accessToken).getOrDefault("")
            GoogleAuthSession(
                refreshToken = refreshToken,
                accessToken = accessToken,
                expiresAtMs = expiresAtMs,
                email = email,
            )
        }
    }

    fun getValidAccessToken(
        clientId: String,
        clientSecret: String,
        refreshToken: String,
    ): Result<String> = runCatching {
        val cleanClientId = clientId.trim()
        val cleanRefresh = refreshToken.trim()
        require(cleanClientId.isNotEmpty()) { "Не указан Google OAuth Client ID" }
        require(cleanRefresh.isNotEmpty()) { "Вы не вошли в Google аккаунт" }

        val now = System.currentTimeMillis()
        if (cachedAccessToken.isNotEmpty() &&
            cachedForRefreshToken == cleanRefresh &&
            now < cachedTokenExpiresAtMs - 60_000L
        ) {
            return@runCatching cachedAccessToken
        }

        val form = FormBody.Builder()
            .add("client_id", cleanClientId)
            .apply { if (clientSecret.isNotBlank()) add("client_secret", clientSecret.trim()) }
            .add("refresh_token", cleanRefresh)
            .add("grant_type", "refresh_token")
            .build()

        val req = Request.Builder()
            .url(TOKEN_ENDPOINT)
            .post(form)
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                if (raw.contains("invalid_grant", ignoreCase = true)) {
                    error("Сессия Google истекла (invalid_grant) — нажмите «Войти через Google» повторно")
                }
                error("Google token refresh HTTP ${resp.code}: ${extractGoogleError(raw)}")
            }
            val obj = json.parseToJsonElement(raw).jsonObject
            val accessToken = obj["access_token"]?.jsonPrimitive?.content.orEmpty()
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600L
            require(accessToken.isNotBlank()) { "Пустой access_token от Google" }
            cachedAccessToken = accessToken
            cachedTokenExpiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
            cachedForRefreshToken = cleanRefresh
            accessToken
        }
    }

    fun testConnection(clientId: String, clientSecret: String, refreshToken: String): Result<String> {
        val token = getValidAccessToken(clientId, clientSecret, refreshToken).getOrElse { return Result.failure(it) }
        val files = listStateFiles(token).getOrElse { return Result.failure(it) }
        return Result.success("Google Drive (appDataFolder) подключён • файлов устройств: ${files.size}")
    }

    fun listStateFiles(accessToken: String): Result<List<DriveSyncFile>> = runCatching {
        val url = "$DRIVE_FILES_ENDPOINT?spaces=appDataFolder&fields=files(id,name)&pageSize=100"
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $accessToken")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Drive list HTTP ${resp.code}: ${extractGoogleError(raw)}")
            val arr = json.parseToJsonElement(raw).jsonObject["files"]?.jsonArray ?: return@runCatching emptyList()
            arr.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.content.orEmpty()
                val name = obj["name"]?.jsonPrimitive?.content.orEmpty()
                if (id.isNotBlank() && name.startsWith("state_", ignoreCase = true) && name.endsWith(".json", ignoreCase = true)) {
                    DriveSyncFile(id = id, name = name)
                } else {
                    null
                }
            }
        }
    }

    fun downloadText(accessToken: String, fileId: String): Result<String> = runCatching {
        val req = Request.Builder()
            .url("$DRIVE_FILES_ENDPOINT/$fileId?alt=media")
            .get()
            .header("Authorization", "Bearer $accessToken")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Drive download HTTP ${resp.code}")
            resp.body?.string().orEmpty()
        }
    }

    fun uploadText(
        accessToken: String,
        fileName: String,
        content: String,
        existingFileId: String?,
    ): Result<Unit> = runCatching {
        if (!existingFileId.isNullOrBlank()) {
            val body = content.toByteArray(Charsets.UTF_8)
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_ENDPOINT/$existingFileId?uploadType=media")
                .patch(body)
                .header("Authorization", "Bearer $accessToken")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    error("Drive update HTTP ${resp.code}: ${extractGoogleError(raw)}")
                }
            }
        } else {
            val boundary = "rubooks_${UUID.randomUUID().toString().replace("-", "")}"
            val safeName = fileName.replace("\"", "")
            val metadataJson = """{"name":"$safeName","parents":["appDataFolder"]}"""
            val multipartPayload = buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadataJson).append("\r\n")
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(content).append("\r\n")
                append("--").append(boundary).append("--")
            }
            val body = multipartPayload.toByteArray(Charsets.UTF_8)
                .toRequestBody("multipart/related; boundary=$boundary".toMediaType())
            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_ENDPOINT?uploadType=multipart")
                .post(body)
                .header("Authorization", "Bearer $accessToken")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val raw = resp.body?.string().orEmpty()
                    error("Drive create HTTP ${resp.code}: ${extractGoogleError(raw)}")
                }
            }
        }
    }

    private fun fetchUserEmail(accessToken: String): Result<String> = runCatching {
        val req = Request.Builder()
            .url(USERINFO_ENDPOINT)
            .get()
            .header("Authorization", "Bearer $accessToken")
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching ""
            val obj = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            obj["email"]?.jsonPrimitive?.content.orEmpty()
        }
    }

    private fun writeHttpHtml(socket: java.net.Socket, status: Int, title: String, bodyHtml: String) {
        val html = """
            <!DOCTYPE html><html lang="ru"><head><meta charset="utf-8"><title>$title</title>
            <style>body{font-family:system-ui,-apple-system,sans-serif;background:#0f172a;color:#f8fafc;display:flex;align-items:center;justify-content:center;min-height:100vh;margin:0}
            .box{background:#1e293b;border:1px solid #334155;border-radius:14px;padding:28px 32px;max-width:440px;text-align:center}</style></head>
            <body><div class="box">$bodyHtml</div></body></html>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $status OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n"
            .toByteArray(Charsets.UTF_8)
        runCatching {
            val out = socket.getOutputStream()
            out.write(headers)
            out.write(html)
            out.flush()
        }
    }

    private fun extractGoogleError(raw: String): String {
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            obj["error_description"]?.jsonPrimitive?.content
                ?: obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                ?: obj["error"]?.jsonPrimitive?.content
                ?: raw.take(180)
        }.getOrDefault(raw.take(180))
    }

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun generateCodeChallengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    private fun urlEnc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split('&').mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx <= 0) null
            else {
                val k = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                k to v
            }
        }.toMap()
    }

    companion object {
        private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        private const val USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v2/userinfo"
        private const val DRIVE_FILES_ENDPOINT = "https://www.googleapis.com/drive/v3/files"
        private const val DRIVE_UPLOAD_ENDPOINT = "https://www.googleapis.com/upload/drive/v3/files"
        private const val SCOPES = "https://www.googleapis.com/auth/drive.appdata https://www.googleapis.com/auth/userinfo.email"
    }
}
