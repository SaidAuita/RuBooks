package com.rubooks.app.data.catalog

import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.RemoteCatalogReleaseInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

private const val RELEASES_API_URL = "https://api.github.com/repos/SaidAuita/RuBooks/releases"

class CatalogUpdater(
    private val catalogRepository: CatalogRepository,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchLatestDatabaseRelease(): Result<RemoteCatalogReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "RuBooks-Android")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("GitHub API вернул HTTP ${resp.code}")
                }
                val body = resp.body.string()
                val releases = json.parseToJsonElement(body).jsonArray
                for (entry in releases) {
                    val obj = entry.jsonObject
                    val draft = obj["draft"]?.jsonPrimitive?.content == "true"
                    if (draft) continue
                    val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty()
                    val assets = obj["assets"]?.jsonArray ?: continue

                    var catUrl: String? = null
                    var catSize = 0L
                    var covUrl: String? = null
                    var covSize = 0L

                    for (asset in assets) {
                        val a = asset.jsonObject
                        val name = a["name"]?.jsonPrimitive?.content.orEmpty()
                        val dlUrl = a["browser_download_url"]?.jsonPrimitive?.content.orEmpty()
                        val size = a["size"]?.jsonPrimitive?.longOrNull ?: 0L
                        if (name.equals("rubooks_catalog.db", ignoreCase = true) && dlUrl.isNotBlank()) {
                            catUrl = dlUrl
                            catSize = size
                        } else if (name.equals("covers.db", ignoreCase = true) && dlUrl.isNotBlank()) {
                            covUrl = dlUrl
                            covSize = size
                        }
                    }
                    if (!catUrl.isNullOrBlank()) {
                        return@runCatching RemoteCatalogReleaseInfo(
                            tagName = tag,
                            catalogUrl = catUrl,
                            catalogSizeBytes = catSize,
                            coversUrl = covUrl,
                            coversSizeBytes = covSize,
                        )
                    }
                }
                error("В релизах GitHub пока не найден файл rubooks_catalog.db")
            }
        }
    }

    suspend fun downloadAndInstallCatalog(
        release: RemoteCatalogReleaseInfo,
        includeCovers: Boolean,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val catDir = catalogRepository.catalogDir()
            val tmpCat = File(catDir, "rubooks_catalog.dl.tmp")
            downloadFile(
                url = release.catalogUrl,
                expectedSize = release.catalogSizeBytes,
                destFile = tmpCat,
                stage = "Скачивание базы каталога (${release.tagName})...",
                onProgress = onProgress,
            )
            onProgress("Подключение базы каталога...", release.catalogSizeBytes, release.catalogSizeBytes, 0L)
            var stats = catalogRepository.installCatalogDbFile(tmpCat).getOrThrow()

            if (includeCovers && !release.coversUrl.isNullOrBlank()) {
                val tmpCovers = File(catDir, "covers.dl.tmp")
                downloadFile(
                    url = release.coversUrl,
                    expectedSize = release.coversSizeBytes,
                    destFile = tmpCovers,
                    stage = "Скачивание обложек (covers.db)...",
                    onProgress = onProgress,
                )
                onProgress("Подключение обложек...", release.coversSizeBytes, release.coversSizeBytes, 0L)
                stats = catalogRepository.installCoversDbFile(tmpCovers).getOrThrow()
            }
            stats
        }
    }

    suspend fun downloadAndInstallCoversOnly(
        release: RemoteCatalogReleaseInfo,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val coversUrl = release.coversUrl
                ?: error("В релизе ${release.tagName} нет файла covers.db")
            val tmpCovers = File(catalogRepository.catalogDir(), "covers.dl.tmp")
            downloadFile(
                url = coversUrl,
                expectedSize = release.coversSizeBytes,
                destFile = tmpCovers,
                stage = "Скачивание обложек (covers.db)...",
                onProgress = onProgress,
            )
            onProgress("Подключение обложек...", release.coversSizeBytes, release.coversSizeBytes, 0L)
            catalogRepository.installCoversDbFile(tmpCovers).getOrThrow()
        }
    }

    private fun downloadFile(
        url: String,
        expectedSize: Long,
        destFile: File,
        stage: String,
        onProgress: (stage: String, downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ) {
        if (destFile.exists()) destFile.delete()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "RuBooks-Android")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("Ошибка загрузки файла: HTTP ${resp.code}")
            }
            val body = resp.body
            val total = body.contentLength().takeIf { it > 0L } ?: expectedSize.coerceAtLeast(1L)
            var downloaded = 0L
            val startedNs = System.nanoTime()
            var lastReportMs = 0L
            val buf = ByteArray(64 * 1024)

            onProgress(stage, 0L, total, 0L)
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { out ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 250L) {
                            lastReportMs = now
                            val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                            onProgress(stage, downloaded, total, (downloaded / elapsedSec).toLong())
                        }
                    }
                    out.flush()
                }
            }
            onProgress(stage, downloaded, total, 0L)
        }
    }
}
