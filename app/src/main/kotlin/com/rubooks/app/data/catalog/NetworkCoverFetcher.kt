package com.rubooks.app.data.catalog

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.rubooks.app.data.settings.SettingsRepository
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okio.Buffer
import okio.FileSystem

/**
 * Fetches remote book cover images with browser headers and HTTP Range (<16 KB) chunk fallback
 * when the cover is missing from covers.db and direct GET stalls on DPI/provider limits.
 */
class NetworkCoverFetcher(
    private val url: String,
    private val settingsRepository: SettingsRepository,
    private val client: OkHttpClient,
    private val rangeClient: OkHttpClient,
) : Fetcher {

    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        if (!settingsRepository.getSnapshot().networkCoverBypass) {
            val plain = tryPlainGet() ?: return@withContext null
            return@withContext toFetchResult(plain.first, plain.second)
        }

        val isFastpic = url.contains("fastpic.", ignoreCase = true)
        if (!isFastpic) {
            tryDirectGet()?.let { (bytes, mime) ->
                return@withContext toFetchResult(bytes, mime)
            }
        }

        val referers: List<String?> = if (isFastpic) {
            listOf(RUTRACKER_REFERER, FASTPIC_REFERER, null)
        } else {
            listOf(RUTRACKER_REFERER, null)
        }

        for (ref in referers) {
            val data = downloadViaRanges(url, referer = ref) ?: continue
            val mime = detectMimeType(data) ?: continue
            return@withContext toFetchResult(data, mime)
        }

        null
    }

    private fun tryPlainGet(): Pair<ByteArray, String>? =
        executeGet(Request.Builder().url(url).build())

    private fun tryDirectGet(): Pair<ByteArray, String>? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", CHROME_UA)
            .header("Referer", RUTRACKER_REFERER)
            .header("Accept", ACCEPT_HEADER)
            .build()
        return executeGet(req)
    }

    private fun executeGet(req: Request): Pair<ByteArray, String>? {
        return try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body
                val expectedLen = body.contentLength()
                if (expectedLen > MAX_IMAGE_BYTES) return null
                val bytes = body.bytes()
                if (expectedLen > 0L && bytes.size.toLong() < expectedLen) return null
                val mime = detectMimeType(bytes, resp.header("Content-Type")) ?: return null
                bytes to mime
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun downloadViaRanges(coverUrl: String, referer: String?): ByteArray? {
        val out = ByteArrayOutputStream()
        var start = 0
        while (start < MAX_IMAGE_BYTES) {
            val reqBuilder = Request.Builder()
                .url(coverUrl)
                .header("User-Agent", CHROME_UA)
                .header("Accept", ACCEPT_HEADER)
                .header("Connection", "close")
                .header("Range", "bytes=$start-${start + CHUNK_SIZE - 1}")
            if (referer != null) {
                reqBuilder.header("Referer", referer)
            }
            var chunk: ByteArray? = null
            var fullBody: ByteArray? = null
            var contentRangeHeader: String? = null
            var failedStatus = false
            for (attempt in 0 until 2) {
                try {
                    rangeClient.newCall(reqBuilder.build()).execute().use { resp ->
                        val statusCode = resp.code
                        contentRangeHeader = resp.header("Content-Range")
                        if (statusCode != 200 && statusCode != 206) {
                            failedStatus = true
                            return@use
                        }
                        val bytes = resp.body.bytes()
                        if (statusCode == 200) {
                            fullBody = bytes.takeIf { it.isNotEmpty() && it.size <= MAX_IMAGE_BYTES }
                            return@use
                        }
                        chunk = bytes
                    }
                    break
                } catch (_: IOException) {
                    chunk = null
                }
            }
            if (failedStatus) return null
            if (fullBody != null) return fullBody
            val resolvedChunk = chunk ?: return null

            if (resolvedChunk.isEmpty()) break
            out.write(resolvedChunk)
            val total = parseContentRangeTotal(contentRangeHeader)
            start += resolvedChunk.size
            if (total != null && start >= total) break
            if (resolvedChunk.size < CHUNK_SIZE && total == null) break
        }
        val assembled = out.toByteArray()
        return assembled.takeIf { it.isNotEmpty() && it.size <= MAX_IMAGE_BYTES }
    }

    private fun toFetchResult(bytes: ByteArray, mimeType: String): SourceFetchResult {
        val buffer = Buffer().write(bytes)
        return SourceFetchResult(
            source = ImageSource(source = buffer, fileSystem = FileSystem.SYSTEM),
            mimeType = mimeType,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(
        private val settingsRepository: SettingsRepository,
        private val client: OkHttpClient = defaultHttpClient(),
        private val rangeClient: OkHttpClient = defaultRangeHttpClient(),
    ) : Fetcher.Factory<Uri> {
        override fun create(
            data: Uri,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher? {
            val scheme = data.scheme?.lowercase().orEmpty()
            if (scheme != "http" && scheme != "https") return null
            return NetworkCoverFetcher(
                url = data.toString(),
                settingsRepository = settingsRepository,
                client = client,
                rangeClient = rangeClient,
            )
        }
    }

    companion object {
        private const val CHUNK_SIZE = 10_240
        private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
        private const val RUTRACKER_REFERER = "https://rutracker.org/"
        private const val FASTPIC_REFERER = "https://fastpic.org/"
        private const val CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val ACCEPT_HEADER = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        // Fresh HTTP/1.1 TCP socket per Range chunk prevents DPI 16 KB connection stalls
        fun defaultRangeHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .dispatcher(Dispatcher().apply {
                maxRequests = 32
                maxRequestsPerHost = 12
            })
            .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        internal fun parseContentRangeTotal(header: String?): Int? {
            val raw = header?.trim().orEmpty()
            if (!raw.contains('/')) return null
            val tail = raw.substringAfterLast('/').trim()
            return tail.toIntOrNull()?.takeIf { it > 0 }
        }

        internal fun detectMimeType(bytes: ByteArray, contentTypeHeader: String? = null): String? {
            if (bytes.size < 128) return null
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
                return "image/jpeg"
            }
            if (bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
            ) {
                return "image/png"
            }
            if (bytes.size >= 12 &&
                bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            ) {
                return "image/webp"
            }
            if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
                return "image/gif"
            }
            val ct = contentTypeHeader?.lowercase().orEmpty()
            if (ct.startsWith("image/") && !looksLikeHtml(bytes)) {
                return ct.substringBefore(';').trim()
            }
            return null
        }

        private fun looksLikeHtml(bytes: ByteArray): Boolean {
            val prefix = bytes.copyOfRange(0, minOf(bytes.size, 32))
                .decodeToString()
                .trimStart()
                .lowercase()
            return prefix.startsWith("<html") || prefix.startsWith("<!doc") || prefix.startsWith("<head")
        }
    }
}
