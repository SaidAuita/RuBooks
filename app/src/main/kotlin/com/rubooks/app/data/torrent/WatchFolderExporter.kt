package com.rubooks.app.data.torrent

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.settings.WatchTargetMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Exports a book's magnet link as a `.magnet` file into either a home SMB share
 * (`\\server\torrent_inbox`), a SAF tree URI, or a local directory so a home torrent client
 * can pick it up automatically for seeding, and records the sent book in [UserDatabase].
 */
class WatchFolderExporter(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val smbWatchClient: SmbWatchClient,
    private val userDatabase: UserDatabase,
) {
    suspend fun exportToWatchFolder(book: CatalogBook): Result<String> = withContext(Dispatchers.IO) {
        val magnet = book.magnetUrl?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(IllegalStateException("У этой книги нет magnet-ссылки"))

        val settings = settingsRepository.getSnapshot()
        val fileName = buildMagnetFileName(book.topicId, book.title)
        val payloadText = magnet.trim() + "\n"

        val exportRes: Result<String> = if (settings.watchTargetMode == WatchTargetMode.SMB) {
            smbWatchClient.writeMagnetFile(
                config = settings.toSmbConfig(),
                fileName = fileName,
                payload = payloadText.toByteArray(Charsets.UTF_8),
            )
        } else {
            runCatching {
                val watchUri = settings.homeWatchFolderUri
                if (watchUri.startsWith("content://")) {
                    val treeUri = Uri.parse(watchUri)
                    val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
                    val docUri = DocumentsContract.createDocument(
                        context.contentResolver,
                        dirUri,
                        "application/x-magnet",
                        fileName,
                    ) ?: error("Не удалось создать файл в выбранной папке")
                    context.contentResolver.openOutputStream(docUri, "wt")?.use { out ->
                        out.write(payloadText.toByteArray(Charsets.UTF_8))
                    } ?: error("Не удалось записать в файл")
                    return@runCatching "${settings.homeWatchFolderLabel.ifBlank { "Папка раздачи" }}/$fileName"
                }

                val dir = if (watchUri.isNotBlank()) {
                    File(watchUri).apply { mkdirs() }
                } else {
                    settingsRepository.defaultWatchDir()
                }
                val target = File(dir, fileName)
                target.writeText(payloadText, Charsets.UTF_8)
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

    companion object {
        fun buildMagnetFileName(topicId: String, title: String): String {
            val safeTitle = title
                .replace(Regex("[<>:\"/\\\\|?*]"), "_")
                .replace(Regex("\\s+"), "_")
                .take(60)
                .trim('_')
            return "${topicId}_${safeTitle.ifEmpty { "book" }}.magnet"
        }
    }
}
