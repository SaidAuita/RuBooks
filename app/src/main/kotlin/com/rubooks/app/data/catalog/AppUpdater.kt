package com.rubooks.app.data.catalog

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.rubooks.app.data.model.AppVersionComparator
import com.rubooks.app.data.model.RemoteAppReleaseInfo
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.SmbApkCandidate
import com.rubooks.app.data.torrent.SmbWatchClient
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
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

sealed interface AppInstallLaunchResult {
    data object Launched : AppInstallLaunchResult
    data object NeedsInstallPermission : AppInstallLaunchResult
    data class Failed(val message: String) : AppInstallLaunchResult
}

/**
 * Checks GitHub Releases for newer RuBooks APK builds, downloads them into cache/apk_updates,
 * and launches the system package installer via FileProvider.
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
            val updatesDir = File(context.cacheDir, "apk_updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { f ->
                if (f.name != sanitizeApkName(release.apkName)) {
                    runCatching { f.delete() }
                }
            }
            val safeName = sanitizeApkName(release.apkName)
            val destFile = File(updatesDir, safeName)
            if (destFile.exists() && release.apkSizeBytes > 0L && destFile.length() == release.apkSizeBytes) {
                onProgress(release.apkSizeBytes, release.apkSizeBytes, 0L)
                return@runCatching destFile
            }
            val tmpFile = File(updatesDir, "$safeName.dl.tmp")
            if (tmpFile.exists()) tmpFile.delete()

            val req = Request.Builder()
                .url(release.apkUrl)
                .header("User-Agent", "RuBooks-Android")
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Ошибка скачивания APK: HTTP ${resp.code}")
                }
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
                if (downloaded < 1024L * 1024L) {
                    tmpFile.delete()
                    error("Скачанный APK повреждён или слишком мал ($downloaded байт)")
                }
                if (destFile.exists()) destFile.delete()
                check(tmpFile.renameTo(destFile)) { "Не удалось сохранить APK в кэш" }
                onProgress(downloaded, total.coerceAtLeast(downloaded), speed)
            }
            destFile
        }
    }

    suspend fun fetchLatestSmbRelease(
        smbWatchClient: SmbWatchClient,
        config: SmbWatchConfig,
    ): Result<RemoteAppReleaseInfo?> {
        return smbWatchClient.listApkFilesInShare(config).map { candidates ->
            pickBestSmbRelease(candidates, config.formattedUncPath())
        }
    }

    suspend fun downloadSmbApk(
        smbWatchClient: SmbWatchClient,
        config: SmbWatchConfig,
        release: RemoteAppReleaseInfo,
        onProgress: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val relPath = release.smbRelativePath?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(IllegalArgumentException("Не указан путь к APK на SMB"))
        val updatesDir = File(context.cacheDir, "apk_updates").apply { mkdirs() }
        val safeName = sanitizeApkName(release.apkName)
        updatesDir.listFiles()?.forEach { f ->
            if (f.name != safeName) runCatching { f.delete() }
        }
        val destFile = File(updatesDir, safeName)
        val cachedValid = destFile.exists() &&
            release.apkSizeBytes > 0L &&
            destFile.length() == release.apkSizeBytes &&
            (release.modifiedAtMs <= 0L || destFile.lastModified() >= release.modifiedAtMs)
        if (cachedValid) {
            onProgress(release.apkSizeBytes, release.apkSizeBytes, 0L)
            return@withContext Result.success(destFile)
        }
        val res = smbWatchClient.downloadFileFromShare(
            config = config,
            remoteRelativePath = relPath,
            destFile = destFile,
            expectedSize = release.apkSizeBytes,
            onProgress = onProgress,
        )
        if (res.isSuccess && release.modifiedAtMs > 0L) {
            runCatching { destFile.setLastModified(release.modifiedAtMs) }
        }
        res
    }

    fun launchApkInstaller(apkFile: File): AppInstallLaunchResult {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return AppInstallLaunchResult.Failed("Файл APK не найден")
        }
        return try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(permIntent)
                AppInstallLaunchResult.NeedsInstallPermission
            } else {
                val contentUri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    apkFile,
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
                AppInstallLaunchResult.Launched
            }
        } catch (t: Throwable) {
            AppInstallLaunchResult.Failed(t.message ?: "Не удалось открыть установщик APK")
        }
    }

    private fun fetchText(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "RuBooks-Android")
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

        internal fun sanitizeApkName(name: String): String {
            val clean = name.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
            return if (clean.endsWith(".apk", ignoreCase = true)) clean else "RuBooks-update.apk"
        }

        internal fun parseVersionFromApkFileName(fileName: String): String? {
            val clean = fileName.trim()
            if (!clean.endsWith(".apk", ignoreCase = true)) return null
            val match = Regex("(?:^|[-_vV])(\\d+(?:\\.\\d+)+)(?=\\.apk$|[-_])", RegexOption.IGNORE_CASE)
                .find(clean)
                ?: return null
            return match.groupValues[1]
        }

        internal fun pickBestSmbRelease(
            candidates: List<SmbApkCandidate>,
            smbUncLabel: String,
        ): RemoteAppReleaseInfo? {
            if (candidates.isEmpty()) return null
            val withVer = candidates.map { it to parseVersionFromApkFileName(it.fileName) }
            val best = withVer.maxWithOrNull { (a, va), (b, vb) ->
                when {
                    va != null && vb == null -> 1
                    va == null && vb != null -> -1
                    va != null && vb != null -> {
                        val cmp = AppVersionComparator.compareVersions(va, vb)
                        if (cmp != 0) cmp else a.modifiedAtMs.compareTo(b.modifiedAtMs)
                    }
                    else -> a.modifiedAtMs.compareTo(b.modifiedAtMs)
                }
            } ?: return null

            val (cand, ver) = best
            val resolvedVer = ver ?: "0.0"
            val tag = if (ver != null) "v$ver" else cand.fileName.removeSuffix(".apk")
            return RemoteAppReleaseInfo(
                tagName = tag,
                versionName = resolvedVer,
                apkName = cand.fileName,
                apkUrl = "",
                apkSizeBytes = cand.sizeBytes,
                releaseNotes = "Локальная SMB-папка разработчика: $smbUncLabel",
                htmlUrl = "",
                smbRelativePath = cand.relativePath,
                isFromDevSmb = true,
                modifiedAtMs = cand.modifiedAtMs,
            )
        }

        internal fun parseReleaseObject(obj: JsonObject): RemoteAppReleaseInfo? {
            val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty().trim()
            if (tag.isEmpty() || AppVersionComparator.normalizeVersion(tag).isEmpty()) return null
            val assets = obj["assets"]?.jsonArray ?: return null
            val apkAsset = assets.firstNotNullOfOrNull { el ->
                val a = el.jsonObject
                val name = a["name"]?.jsonPrimitive?.content.orEmpty()
                if (name.endsWith(".apk", ignoreCase = true)) a else null
            } ?: return null
            val url = apkAsset["browser_download_url"]?.jsonPrimitive?.content.orEmpty().trim()
            if (url.isEmpty()) return null
            val name = apkAsset["name"]?.jsonPrimitive?.content.orEmpty().ifBlank { "RuBooks-$tag.apk" }
            val size = apkAsset["size"]?.jsonPrimitive?.longOrNull ?: 0L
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
