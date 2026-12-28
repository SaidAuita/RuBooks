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
 * Windows 11 проверка новых релизов RuBooks на GitHub и бесшовное автообновление (в стиле Telegram Desktop):
 * - для установленной версии (MSI / Setup) скачивает `.msi`, тихо обновляет поверх (`msiexec /passive /norestart`) и перезапускает `RuBooks.exe`;
 * - для Portable / локальной папки скачивает `Win11-Portable.zip`, обновляет файлы (сохраняя `data\` и `.portable`) и перезапускает `RuBooks.exe`.
 */
class AppUpdater(
    private val context: Context,
) {
    @Volatile
    var onSeamlessRestartRequested: (() -> Unit)? = null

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
        val exeFile = currentExeFile()
        val ext = apkFile.extension.lowercase()
        if (exeFile != null && (ext == "msi" || ext == "zip" || ext == "exe")) {
            return runCatching {
                launchSeamlessWindowsUpdateScript(
                    updateFile = apkFile,
                    currentExe = exeFile,
                    currentPid = ProcessHandle.current().pid(),
                )
                onSeamlessRestartRequested?.invoke()
                AppInstallLaunchResult.Launched
            }.getOrElse { err ->
                AppInstallLaunchResult.Failed(err.message ?: "Не удалось запустить обновление")
            }
        }
        return try {
            if (Desktop.isDesktopSupported()) {
                val target = if (ext == "msi" || ext == "exe") apkFile else (apkFile.parentFile ?: apkFile)
                Desktop.getDesktop().open(target)
                AppInstallLaunchResult.Launched
            } else {
                AppInstallLaunchResult.Failed("Не удалось открыть проводник Windows")
            }
        } catch (t: Throwable) {
            AppInstallLaunchResult.Failed(t.message ?: "Ошибка открытия обновления")
        }
    }

    private fun launchSeamlessWindowsUpdateScript(
        updateFile: File,
        currentExe: File,
        currentPid: Long,
    ) {
        val tempDir = File(System.getProperty("java.io.tmpdir")).apply { mkdirs() }
        val scriptFile = File(tempDir, "rubooks_seamless_update_${System.currentTimeMillis()}.ps1")
        val ext = updateFile.extension.lowercase()
        val escapedUpdate = updateFile.absolutePath.replace("'", "''")
        val escapedExe = currentExe.absolutePath.replace("'", "''")
        val escapedAppDir = (currentExe.parentFile?.absolutePath ?: "").replace("'", "''")

        val body = when (ext) {
            "msi" -> """
                |${'$'}ErrorActionPreference = 'SilentlyContinue'
                |try { Wait-Process -Id $currentPid -Timeout 15 } catch {}
                |Start-Sleep -Milliseconds 600
                |${'$'}p = Start-Process -FilePath 'msiexec.exe' -ArgumentList '/i "$escapedUpdate" /passive /norestart' -Wait -PassThru
                |Start-Sleep -Milliseconds 500
                |if (Test-Path '$escapedExe') {
                |    Start-Process -FilePath '$escapedExe'
                |}
                |Remove-Item -Path '${scriptFile.absolutePath.replace("'", "''")}' -Force -ErrorAction SilentlyContinue
            """.trimMargin()
            "zip" -> """
                |${'$'}ErrorActionPreference = 'SilentlyContinue'
                |try { Wait-Process -Id $currentPid -Timeout 15 } catch {}
                |Start-Sleep -Milliseconds 700
                |${'$'}stage = Join-Path ${'$'}env:TEMP ('rubooks_upd_' + [guid]::NewGuid().ToString('N'))
                |New-Item -ItemType Directory -Force -Path ${'$'}stage | Out-Null
                |Expand-Archive -Path '$escapedUpdate' -DestinationPath ${'$'}stage -Force
                |${'$'}src = if (Test-Path (Join-Path ${'$'}stage 'RuBooks\RuBooks.exe')) { Join-Path ${'$'}stage 'RuBooks' } else { ${'$'}stage }
                |if (Test-Path (Join-Path ${'$'}src 'RuBooks.exe')) {
                |    Get-ChildItem -Path '$escapedAppDir' -Force -ErrorAction SilentlyContinue | Where-Object { ${'$'}_.Name -ne 'data' -and ${'$'}_.Name -ne '.portable' } | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
                |    Copy-Item -Path (Join-Path ${'$'}src '*') -Destination '$escapedAppDir' -Recurse -Force
                |}
                |Remove-Item -Path ${'$'}stage -Recurse -Force -ErrorAction SilentlyContinue
                |Start-Sleep -Milliseconds 400
                |if (Test-Path '$escapedExe') {
                |    Start-Process -FilePath '$escapedExe'
                |}
                |Remove-Item -Path '${scriptFile.absolutePath.replace("'", "''")}' -Force -ErrorAction SilentlyContinue
            """.trimMargin()
            else -> """
                |${'$'}ErrorActionPreference = 'SilentlyContinue'
                |try { Wait-Process -Id $currentPid -Timeout 15 } catch {}
                |Start-Sleep -Milliseconds 600
                |Start-Process -FilePath '$escapedUpdate' -Wait
                |if (Test-Path '$escapedExe') {
                |    Start-Process -FilePath '$escapedExe'
                |}
                |Remove-Item -Path '${scriptFile.absolutePath.replace("'", "''")}' -Force -ErrorAction SilentlyContinue
            """.trimMargin()
        }

        // UTF-8 with BOM so Windows PowerShell 5.1 parses Cyrillic paths reliably
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        scriptFile.writeBytes(bom + body.toByteArray(Charsets.UTF_8))

        ProcessBuilder(
            "powershell.exe",
            "-NoProfile",
            "-ExecutionPolicy", "Bypass",
            "-WindowStyle", "Hidden",
            "-File", scriptFile.absolutePath,
        ).start()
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

        internal fun currentExeFile(): File? {
            val cmd = runCatching { ProcessHandle.current().info().command().orElse(null) }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: return null
            val f = File(cmd)
            return if (f.exists() && f.name.equals("RuBooks.exe", ignoreCase = true)) f else null
        }

        internal fun isPortableOrFolderInstall(): Boolean {
            if (com.rubooks.app.DesktopPaths.isPortable) return true
            val exe = currentExeFile() ?: return false
            val dir = exe.parentFile ?: return false
            if (File(dir, ".portable").exists()) return true
            val path = dir.absolutePath.lowercase()
            val isStandardMsi = path.contains("\\appdata\\local\\") || path.contains("\\program files")
            return !isStandardMsi
        }

        internal fun parseReleaseObject(obj: JsonObject): RemoteAppReleaseInfo? {
            val tag = obj["tag_name"]?.jsonPrimitive?.content.orEmpty().trim()
            if (tag.isEmpty() || AppVersionComparator.normalizeVersion(tag).isEmpty()) return null
            val assets = obj["assets"]?.jsonArray ?: return null
            val assetObjs = assets.mapNotNull { runCatching { it.jsonObject }.getOrNull() }
            val preferZip = isPortableOrFolderInstall()

            val msiAsset = assetObjs.firstOrNull { a ->
                a["name"]?.jsonPrimitive?.content.orEmpty().endsWith(".msi", true)
            }
            val zipAsset = assetObjs.firstOrNull { a ->
                val name = a["name"]?.jsonPrimitive?.content.orEmpty()
                name.contains("win", true) && name.endsWith(".zip", true)
            }
            val exeAsset = assetObjs.firstOrNull { a ->
                a["name"]?.jsonPrimitive?.content.orEmpty().endsWith(".exe", true)
            }
            val apkAsset = assetObjs.firstOrNull { a ->
                a["name"]?.jsonPrimitive?.content.orEmpty().endsWith(".apk", true)
            }
            val winAsset = if (preferZip) {
                zipAsset ?: msiAsset ?: exeAsset ?: apkAsset
            } else {
                msiAsset ?: exeAsset ?: zipAsset ?: apkAsset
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
