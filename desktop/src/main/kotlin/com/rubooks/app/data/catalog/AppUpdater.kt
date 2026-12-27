package com.rubooks.app.data.catalog

import android.content.Context
import com.rubooks.app.data.model.AppVersionComparator
import com.rubooks.app.data.model.RemoteAppReleaseInfo
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.SmbWatchClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Desktop
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

sealed interface AppInstallLaunchResult {
    data object Launched : AppInstallLaunchResult
    data object NeedsInstallPermission : AppInstallLaunchResult
    data class Failed(val message: String) : AppInstallLaunchResult
}

/**
 * Windows 11 проверка новых релизов RuBooks на GitHub (.zip / .msi / .exe / .apk) и открытие скачанного релиза.
 */
class AppUpdater(
    private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun fetchLatestAppRelease(): Result<RemoteAppReleaseInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val latest = runCatching { fetchText(LATEST_RELEASE_API_URL) }.getOrNull()
                ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
                ?.let(::parseReleaseObject)
            if (latest != null) return@runCatching latest

            val listText = fetchText(RELEASES_LIST_API_URL)
            val arr = json.parseToJsonElement(listText).jsonArray
            arr.asSequence()
                .mapNotNull { runCatching { it.jsonObject }.getOrNull() }
                .filter { obj ->
                    val draft = obj["draft"]?.jsonPrimitive?.booleanOrNull == true
                    val pre = obj["prerelease"]?.jsonPrimitive?.booleanOrNull == true
                    !draft && !pre
                }
                .mapNotNull(::parseReleaseObject)
                .maxWithOrNull { a, b ->
                    when {
                        AppVersionComparator.isRemoteNewer(a.tagName, b.tagName) -> 1
                        AppVersionComparator.isRemoteNewer(b.tagName, a.tagName) -> -1
                        else -> 0
                    }
                }
        }
    }

    suspend fun downloadApk(
        release: RemoteAppReleaseInfo,
        onProgress: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updatesDir = File(context.cacheDir, "app_updates").apply { mkdirs() }
            val safeName = release.apkName.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "RuBooks-update.zip" }
            val destFile = File(updatesDir, safeName)
            if (destFile.exists() && release.apkSizeBytes > 0L && destFile.length() == release.apkSizeBytes) {
                onProgress(release.apkSizeBytes, release.apkSizeBytes, 0L)
                return@runCatching destFile
            }
            val tmpFile = File(updatesDir, "$safeName.dl.tmp")
            if (tmpFile.exists()) tmpFile.delete()

            val req = Request.Builder()
                .url(release.apkUrl)
                .header("User-Agent", "RuBooks-Windows")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Ошибка скачивания обновления: HTTP ${resp.code}")
                val body = resp.body
                val total = body.contentLength().takeIf { it > 0L } ?: release.apkSizeBytes
                val buf = ByteArray(64 * 1024)
                var downloaded = 0L
                var lastReportMs = System.currentTimeMillis()
                var lastBytes = 0L
                var speed = 0L

                FileOutputStream(tmpFile).use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            out.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            val dt = now - lastReportMs
                            if (dt >= 350L || (total > 0 && downloaded >= total)) {
                                speed = if (dt > 0) ((downloaded - lastBytes) * 1000L) / dt else 0L
                                lastReportMs = now
                                lastBytes = downloaded
                                onProgress(downloaded, total.coerceAtLeast(downloaded), speed)
                            }
                        }
                    }
                }
                if (destFile.exists()) destFile.delete()
                if (!tmpFile.renameTo(destFile)) {
                    tmpFile.copyTo(destFile, overwrite = true)
                    tmpFile.delete()
                }
                onProgress(downloaded, total.coerceAtLeast(downloaded), speed)
            }
            destFile
        }
    }

    suspend fun fetchLatestSmbRelease(
        smbWatchClient: SmbWatchClient,
        config: SmbWatchConfig,
    ): Result<RemoteAppReleaseInfo?> = Result.success(null)

    suspend fun downloadSmbApk(
        smbWatchClient: SmbWatchClient,
        config: SmbWatchConfig,
        release: RemoteAppReleaseInfo,
        onProgress: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<File> = Result.failure(UnsupportedOperationException("SMB APK update is Android-only"))

    fun launchApkInstaller(apkFile: File): AppInstallLaunchResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return AppInstallLaunchResult.Failed("Файл обновления не найден")
        }
        return try {
            if (Desktop.isDesktopSupported()) {
                val target = if (apkFile.extension.equals("msi", true) || apkFile.extension.equals("exe", true)) {
                    apkFile
                } else {
                    apkFile.parentFile ?: apkFile
                }
                Desktop.getDesktop().open(target)
                AppInstallLaunchResult.Launched
            } else {
                AppInstallLaunchResult.Failed("Не удалось открыть проводник Windows")
            }
        } catch (t: Throwable) {
            AppInstallLaunchResult.Failed(t.message ?: "Ошибка открытия обновления")
        }
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "RuBooks-Windows")
            .header("Accept", "application/vnd.github+json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return resp.body.string()
        }
    }

    companion object {
        private const val LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/SaidAuita/RuBooks/releases/latest"
        private const val RELEASES_LIST_API_URL =
            "https://api.github.com/repos/SaidAuita/RuBooks/releases?per_page=10"

        internal fun parseReleaseObject(obj: JsonObject): RemoteAppReleaseInfo? {
            val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty().trim()
            if (tag.isEmpty() || AppVersionComparator.normalizeVersion(tag).isEmpty()) return null
            val assets = obj["assets"]?.jsonArray ?: return null
            // Предпочитаем Windows-артефакт (.msi / .exe / win*.zip), иначе показываем страницу релиза
            val winAsset = assets.firstNotNullOfOrNull { el ->
                val a = el.jsonObject
                val name = a["name"]?.jsonPrimitive?.content.orEmpty()
                if (name.endsWith(".msi", true) ||
                    name.endsWith(".exe", true) ||
                    (name.contains("win", true) && name.endsWith(".zip", true))
                ) {
                    a
                } else {
                    null
                }
            } ?: assets.firstNotNullOfOrNull { el ->
                val a = el.jsonObject
                val name = a["name"]?.jsonPrimitive?.content.orEmpty()
                if (name.endsWith(".apk", true)) a else null
            } ?: return null

            val url = winAsset["browser_download_url"]?.jsonPrimitive?.content.orEmpty().trim()
            if (url.isEmpty()) return null
            val name = winAsset["name"]?.jsonPrimitive?.content.orEmpty().ifBlank { "RuBooks-$tag.zip" }
            val size = winAsset["size"]?.jsonPrimitive?.longOrNull ?: 0L
            val body = obj["body"]?.jsonPrimitive?.content.orEmpty().trim()
            val htmlUrl = obj["html_url"]?.jsonPrimitive?.content.orEmpty().trim()
            val verName = tag.removePrefix("v").removePrefix("V").trim()
            return RemoteAppReleaseInfo(
                tagName = tag,
                versionName = verName,
                apkName = name,
                apkUrl = url,
                apkSizeBytes = size,
                releaseNotes = body,
                htmlUrl = htmlUrl,
            )
        }
    }
}
