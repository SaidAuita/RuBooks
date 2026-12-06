package com.rubooks.app.data.torrent

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.WatchExportFormat
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.torrent.TorrentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Exports a book to the user-configured home watch folder (`.magnet` or converted `.torrent`
 * for Synology/Transmission/NAS) over SMB2/SMB3 or an explicitly selected local/SAF folder.
 */
class WatchFolderExporter(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val smbWatchClient: SmbWatchClient,
    private val userDatabase: UserDatabase,
    private val torrentEngine: TorrentEngine,
) {
    suspend fun exportToWatchFolder(book: CatalogBook): Result<String> = withContext(Dispatchers.IO) {
        val magnet = book.magnetUrl?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(IllegalStateException("У этой книги нет magnet-ссылки"))

        val settings = settingsRepository.getSnapshot()

        // Validate destination BEFORE doing expensive metadata conversion
        if (settings.watchTargetMode == WatchTargetMode.SMB) {
            if (!settings.toSmbConfig().isValid) {
                return@withContext Result.failure(
                    IllegalStateException("SMB не настроен: укажите сервер и папку в Настройках"),
                )
            }
        } else if (settings.homeWatchFolderUri.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Папка обмена не настроена — выберите её или настройте SMB в Настройках"),
            )
        }

        val format = settings.watchExportFormat
        val fileName = buildExportFileName(book.topicId, book.title, format.ext)
        val payloadBytes: ByteArray = if (format == WatchExportFormat.TORRENT) {
            val res = torrentEngine.fetchTorrentFileBytes(magnet, timeoutSec = 25)
            if (res.isFailure) {
                return@withContext Result.failure(
                    res.exceptionOrNull() ?: IllegalStateException("Не удалось преобразовать magnet в .torrent"),
                )
            }
            res.getOrThrow()
        } else {
            (ensureMagnetDisplayName(magnet, book.title) + "\n").toByteArray(Charsets.UTF_8)
        }

        val exportRes: Result<String> = if (settings.watchTargetMode == WatchTargetMode.SMB) {
            smbWatchClient.writeMagnetFile(
                config = settings.toSmbConfig(),
                fileName = fileName,
                payload = payloadBytes,
            )
        } else {
            runCatching {
                val watchUri = settings.homeWatchFolderUri
                if (watchUri.startsWith("content://")) {
                    val treeUri = Uri.parse(watchUri)
                    val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
                    val mime = if (format == WatchExportFormat.TORRENT) "application/x-bittorrent" else "application/x-magnet"
                    val docUri = DocumentsContract.createDocument(
                        context.contentResolver,
                        dirUri,
                        mime,
                        fileName,
                    ) ?: error("Нет доступа к выбранной папке (возможно, она удалена)")
                    context.contentResolver.openOutputStream(docUri, "wt")?.use { out ->
                        out.write(payloadBytes)
                        out.flush()
                    } ?: error("Не удалось записать файл в выбранную папку")
                    return@runCatching "${settings.homeWatchFolderLabel.ifBlank { "Папка раздачи" }}/$fileName"
                }

                val dir = File(watchUri)
                if (!dir.exists() && !dir.mkdirs()) {
                    error("Папка «$watchUri» недоступна для создания")
                }
                if (!dir.canWrite()) {
                    error("Нет прав на запись в папку «$watchUri»")
                }
                val target = File(dir, fileName)
                target.writeBytes(payloadBytes)
                check(target.exists() && target.length() > 0) { "Файл не был записан" }
                target.absolutePath
            }
        }

        if (exportRes.isSuccess) {
            userDatabase.upsertHomeSent(
                topicId = book.topicId,
                title = book.title,
                author = book.author,
                coverUrl = book.coverUrl,
                magnetFileName = fileName,
            )
        }
        exportRes
    }

    /**
     * Экспортирует `.torrent` или `.magnet` напрямую в горячую SMB-папку выбранной локации [profile].
     */
    suspend fun exportToWatchFolderForManaged(
        book: CatalogBook,
        profile: com.rubooks.app.data.torrents.ManagedServerProfile,
        smbPassword: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val magnet = book.magnetUrl?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(IllegalStateException("У этой книги нет magnet-ссылки"))

        val parsed = com.rubooks.app.data.settings.SmbWatchConfig.parsePath(profile.watchFolderUnc)
            ?: return@withContext Result.failure(
                IllegalStateException("В локации «${profile.name}» не указана горячая папка SMB"),
            )

        val smbCfg = com.rubooks.app.data.settings.SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = profile.smbUsername.ifBlank { profile.username }.trim(),
            password = smbPassword,
            domain = profile.smbDomain.trim(),
            anonymous = profile.smbAnonymous,
        )

        val format = if (profile.sendAsTorrentFile) WatchExportFormat.TORRENT else WatchExportFormat.MAGNET
        val fileName = buildExportFileName(book.topicId, book.title, format.ext)
        val payloadBytes: ByteArray = if (format == WatchExportFormat.TORRENT) {
            val res = torrentEngine.fetchTorrentFileBytes(magnet, timeoutSec = 25)
            if (res.isFailure) {
                return@withContext Result.failure(
                    res.exceptionOrNull() ?: IllegalStateException("Не удалось преобразовать magnet в .torrent"),
                )
            }
            res.getOrThrow()
        } else {
            (ensureMagnetDisplayName(magnet, book.title) + "\n").toByteArray(Charsets.UTF_8)
        }

        val exportRes = smbWatchClient.writeMagnetFile(
            config = smbCfg,
            fileName = fileName,
            payload = payloadBytes,
        )
        if (exportRes.isSuccess) {
            userDatabase.upsertHomeSent(
                topicId = book.topicId,
                title = book.title,
                author = book.author,
                coverUrl = book.coverUrl,
                magnetFileName = fileName,
            )
        }
        exportRes
    }

    companion object {
        fun buildExportFileName(topicId: String, title: String, ext: String = "magnet"): String {
            val safeTitle = title
                .replace(Regex("[<>:\"/\\\\|?*]"), "_")
                .replace(Regex("\\s+"), "_")
                .take(60)
                .trim('_')
            return "${topicId}_${safeTitle.ifEmpty { "book" }}.$ext"
        }

        internal fun ensureMagnetDisplayName(magnet: String, title: String): String {
            val trimmed = magnet.trim()
            val cleanTitle = title.trim()
            if (cleanTitle.isEmpty() || trimmed.contains("&dn=", ignoreCase = true) || trimmed.contains("?dn=", ignoreCase = true)) {
                return trimmed
            }
            val encoded = java.net.URLEncoder.encode(cleanTitle, "UTF-8").replace("+", "%20")
            val sep = if ('?' in trimmed) "&" else "?"
            return "$trimmed${sep}dn=$encoded"
        }
    }
}
