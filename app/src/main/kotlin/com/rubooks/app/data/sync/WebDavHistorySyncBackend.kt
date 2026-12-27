package com.rubooks.app.data.sync

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * WebDAV-транспорт для автосинхронизации истории и оценок RuBooks
 * (Яндекс.Диск `https://webdav.yandex.ru/RuBooks_Sync`, Synology WebDAV, Nextcloud, OwnCloud и др.).
 *
 * Каждое устройство пишет только в свой файл `state_<deviceId>.json`, поэтому конфликты исключены.
 */
class WebDavHistorySyncBackend(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun hostLabel(rawUrl: String): String {
        val url = normalizeBaseUrl(rawUrl)
        return runCatching { URI(url).host?.takeIf { it.isNotBlank() } }.getOrNull() ?: "WebDAV"
    }

    fun testConnection(rawUrl: String, username: String, password: String): Result<String> {
        val baseUrl = normalizeBaseUrl(rawUrl)
        if (baseUrl.isEmpty()) {
            return Result.failure(IllegalArgumentException("Укажите URL папки WebDAV (например, https://webdav.yandex.ru/RuBooks_Sync)"))
        }
        val ensureRes = ensureDirectory(baseUrl, username, password)
        if (ensureRes.isFailure) return Result.failure(ensureRes.exceptionOrNull()!!)
        val listRes = listStateFiles(baseUrl, username, password)
        if (listRes.isFailure) return Result.failure(listRes.exceptionOrNull()!!)
        val count = listRes.getOrDefault(emptyList()).size
        return Result.success("WebDAV доступен (${hostLabel(baseUrl)}) • файлов устройств: $count")
    }

    fun ensureDirectory(rawUrl: String, username: String, password: String): Result<Unit> {
        val baseUrl = normalizeBaseUrl(rawUrl)
        if (baseUrl.isEmpty()) return Result.failure(IllegalArgumentException("Пустой URL WebDAV"))
        val req = Request.Builder()
            .url("$baseUrl/")
            .method("MKCOL", ByteArray(0).toRequestBody(null))
            .applyAuth(username, password)
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                when (resp.code) {
                    200, 201, 204, 301, 302, 405 -> Unit // 405 = папка уже существует (RFC 4918)
                    401 -> error("Ошибка авторизации (401): проверьте логин и пароль приложения")
                    403 -> error("Доступ запрещён (403): нет прав на папку WebDAV")
                    409 -> error("Родительская папка не существует (409) — укажите папку первого уровня, например /RuBooks_Sync")
                    else -> error("WebDAV MKCOL вернул HTTP ${resp.code}")
                }
            }
        }
    }

    fun listStateFiles(rawUrl: String, username: String, password: String): Result<List<String>> {
        val baseUrl = normalizeBaseUrl(rawUrl)
        if (baseUrl.isEmpty()) return Result.failure(IllegalArgumentException("Пустой URL WebDAV"))
        val propfindBody = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:getcontentlength/>
                <d:getlastmodified/>
              </d:prop>
            </d:propfind>
        """.trimIndent().toRequestBody("application/xml; charset=utf-8".toMediaType())

        val req = Request.Builder()
            .url("$baseUrl/")
            .method("PROPFIND", propfindBody)
            .header("Depth", "1")
            .applyAuth(username, password)
            .build()

        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code == 401) error("Ошибка авторизации (401): проверьте логин и пароль приложения")
                if (resp.code == 403) error("Доступ запрещён (403)")
                if (resp.code == 404) return@runCatching emptyList()
                if (resp.code !in listOf(200, 207)) {
                    error("WebDAV PROPFIND вернул HTTP ${resp.code}")
                }
                val xml = resp.body?.string().orEmpty()
                parseStateFileNamesFromPropfind(xml)
            }
        }
    }

    fun downloadText(rawUrl: String, fileName: String, username: String, password: String): Result<String> {
        val baseUrl = normalizeBaseUrl(rawUrl)
        val req = Request.Builder()
            .url("$baseUrl/$fileName")
            .get()
            .applyAuth(username, password)
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("WebDAV GET $fileName вернул HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
        }
    }

    fun uploadText(rawUrl: String, fileName: String, content: String, username: String, password: String): Result<Unit> {
        val baseUrl = normalizeBaseUrl(rawUrl)
        ensureDirectory(baseUrl, username, password).getOrElse { return Result.failure(it) }
        val body = content.toByteArray(Charsets.UTF_8)
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url("$baseUrl/$fileName")
            .put(body)
            .applyAuth(username, password)
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) {
                    error("WebDAV PUT $fileName вернул HTTP ${resp.code}")
                }
            }
        }
    }

    private fun Request.Builder.applyAuth(username: String, password: String): Request.Builder {
        if (username.isNotBlank() || password.isNotEmpty()) {
            header("Authorization", Credentials.basic(username.trim(), password, Charsets.UTF_8))
        }
        return this
    }

    companion object {
        const val YANDEX_DEFAULT_URL = "https://webdav.yandex.ru/RuBooks_Sync"
        private val HREF_REGEX = Regex("<(?:[a-zA-Z0-9_-]+:)?href[^>]*>([^<]+)</(?:[a-zA-Z0-9_-]+:)?href>", RegexOption.IGNORE_CASE)

        internal fun parseStateFileNamesFromPropfind(xml: String): List<String> {
            val found = LinkedHashSet<String>()
            for (m in HREF_REGEX.findAll(xml)) {
                val rawHref = m.groupValues[1].trim().trimEnd('/')
                val lastSegment = rawHref.substringAfterLast('/')
                val decoded = runCatching { URLDecoder.decode(lastSegment, "UTF-8") }.getOrDefault(lastSegment)
                if (decoded.startsWith("state_", ignoreCase = true) && decoded.endsWith(".json", ignoreCase = true)) {
                    found.add(decoded)
                }
            }
            return found.toList()
        }
    }
}
