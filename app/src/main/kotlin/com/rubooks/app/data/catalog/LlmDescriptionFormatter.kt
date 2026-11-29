package com.rubooks.app.data.catalog

import com.rubooks.app.data.torrent.SmbWatchClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

class LlmDescriptionFormatter {
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    private fun resolveEndpointUrl(rawBaseUrl: String, path: String): String {
        val clean = rawBaseUrl.trim().trimEnd('/').removeSuffix("/v1")
        val parsed = runCatching { URI(clean) }.getOrNull()
        if (parsed != null && !parsed.host.isNullOrBlank()) {
            val resolvedHost = SmbWatchClient.resolveHostAddress(parsed.host)
            if (!resolvedHost.equals(parsed.host, ignoreCase = true)) {
                val scheme = parsed.scheme ?: "http"
                val portPart = if (parsed.port > 0) ":${parsed.port}" else ""
                return "$scheme://$resolvedHost$portPart$path"
            }
        }
        return "$clean$path"
    }

    suspend fun fetchModels(baseUrl: String): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = resolveEndpointUrl(baseUrl, "/v1/models")
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("LM Studio HTTP ${resp.code}")
                val body = resp.body.string()
                val arr = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray
                    ?: error("Некорректный ответ /v1/models")
                arr.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }
                    .filter { !it.contains("embedding", ignoreCase = true) }
            }
        }
    }

    suspend fun formatWithLlm(
        baseUrl: String,
        modelId: String,
        rawDescription: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(baseUrl.isNotBlank()) { "Не указан адрес LM Studio" }
            require(modelId.isNotBlank()) { "Не выбрана модель LM Studio" }
            require(rawDescription.isNotBlank()) { "Описание пустое" }

            val sysPrompt = """
                Ты форматтер текста. Отредактируй ТОЛЬКО оформление и структуру исходного текста, БЕЗ перефразирования и БЕЗ добавления новых слов.
                1. Удали в начале технические строки (Год выпуска, Автор, Исполнитель, Жанр, Издательство, Аудиокодек, Битрейт, Вид битрейта, Частота дискретизации, Количество каналов, Время звучания).
                2. Удали в конце трекерные приписки («Альтернативные начитки», «Набор в группу «Хранители»...», «Помощь | Донаты»).
                3. Аннотацию разбей на 1-2 читаемых абзаца, сохраняя исходный текст.
                4. Если есть «Содержание» / список рассказов или глав — оформи каждый пункт с новой строки с маркером «• ».
            """.trimIndent()

            val bodyObj = buildJsonObject {
                put("model", modelId.trim())
                put("temperature", 0.0)
                put("max_tokens", 1024)
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", sysPrompt)
                    }
                    addJsonObject {
                        put("role", "user")
                        put("content", rawDescription.take(4000))
                    }
                }
            }

            val url = resolveEndpointUrl(baseUrl, "/v1/chat/completions")
            val req = Request.Builder()
                .url(url)
                .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("LM Studio ошибка HTTP ${resp.code}")
                }
                val respJson = json.parseToJsonElement(resp.body.string()).jsonObject
                val content = respJson["choices"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
                    ?.trim()
                if (content.isNullOrBlank()) error("Модель вернула пустой ответ")
                content
            }
        }
    }
}
