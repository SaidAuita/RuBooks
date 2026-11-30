package com.rubooks.app.data.torrent

import android.content.Context
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.key.Keyer
import coil3.request.Options
import com.rubooks.app.data.model.SmbCoverKey
import com.rubooks.app.data.settings.SettingsRepository
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.security.MessageDigest

class SmbCoverKeyer : Keyer<SmbCoverKey> {
    override fun key(data: SmbCoverKey, options: Options): String =
        "smb_cover:${data.sourceId.orEmpty()}:${data.relativePath}"
}

class SmbCoverFetcher(
    private val relativePath: String,
    private val sourceId: String?,
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val smbWatchClient: SmbWatchClient,
) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val cfg = settingsRepository.resolveSmbConfigBySourceId(sourceId) ?: return null
        val cacheDir = File(context.cacheDir, "smb_covers").apply { mkdirs() }
        val key = sha256("${sourceId.orEmpty()}|${cfg.host}|${cfg.share}|$relativePath")
        val ext = relativePath.substringAfterLast('.', "jpg").lowercase()
            .takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
        val cacheFile = File(cacheDir, "$key.$ext")
        if (!cacheFile.exists() || cacheFile.length() == 0L) {
            val bytes = smbWatchClient.readSmallFileBytes(cfg, relativePath) ?: return null
            if (bytes.isEmpty()) return null
            val tmp = File(cacheDir, "$key.tmp")
            tmp.writeBytes(bytes)
            if (cacheFile.exists()) cacheFile.delete()
            if (!tmp.renameTo(cacheFile)) {
                tmp.copyTo(cacheFile, overwrite = true)
                tmp.delete()
            }
        }
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            else -> "image/jpeg"
        }
        return SourceFetchResult(
            source = ImageSource(file = cacheFile.toOkioPath(), fileSystem = FileSystem.SYSTEM),
            mimeType = mime,
            dataSource = DataSource.DISK,
        )
    }

    private fun sha256(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    class Factory(
        private val context: Context,
        private val settingsRepository: SettingsRepository,
        private val smbWatchClient: SmbWatchClient,
    ) : Fetcher.Factory<SmbCoverKey> {
        override fun create(
            data: SmbCoverKey,
            options: Options,
            imageLoader: ImageLoader,
        ): Fetcher = SmbCoverFetcher(data.relativePath, data.sourceId, context, settingsRepository, smbWatchClient)
    }
}
