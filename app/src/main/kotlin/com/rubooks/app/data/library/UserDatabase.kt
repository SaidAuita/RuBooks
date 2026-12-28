package com.rubooks.app.data.library

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.BookRatingResolver
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.torrents.BookMediaType
import com.rubooks.app.data.torrents.ManagedRemoteFile
import com.rubooks.app.data.torrents.ManagedTaskStatus
import com.rubooks.app.data.torrents.TorrentClientType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class BookProgressRecord(
    val bookId: String,
    val title: String,
    val author: String,
    val folderPath: String,
    val coverPath: String?,
    val lastChapterIndex: Int,
    val lastPositionMs: Long,
    val totalChapters: Int,
    val updatedAtMs: Long,
)

data class BookPositionCheckpoint(
    val id: Long,
    val bookId: String,
    val chapterIndex: Int,
    val positionMs: Long,
    val totalChapters: Int,
    val source: String,
    val createdAtMs: Long,
)

data class CatalogUpdateLogEntry(
    val id: Long,
    val updateTag: String,
    val appliedAtMs: Long,
    val addedCount: Int,
    val totalBooks: Int,
    val sampleTopicIds: List<String>,
)

data class SavedTorrentRecord(
    val infoHash: String,
    val topicId: String?,
    val title: String,
    val author: String,
    val coverUrl: String?,
    val magnetUrl: String,
    val savePath: String,
    val isFinished: Boolean = false,
    val isPaused: Boolean = false,
    val firstChapterOnly: Boolean = false,
    val selectedChaptersCsv: String? = null,
)

data class SavedSeederCheck(
    val topicId: String,
    val seeders: Int,
    val leechers: Int,
    val source: String,
    val checkedAtMs: Long,
    val hasError: Boolean = false,
)

data class CachedServerLibrary(
    val serverKey: String,
    val books: List<RemoteServerBook>,
    val cachedAtMs: Long,
)

data class ManagedTorrentTaskRecord(
    val taskUid: String,
    val topicId: String,
    val serverId: String,
    val clientType: TorrentClientType,
    val remoteTaskId: String = "",
    val infoHash: String = "",
    val title: String,
    val author: String = "",
    val genre: String = "",
    val bookType: BookMediaType = BookMediaType.AUDIOBOOK,
    val coverUrl: String? = null,
    val magnetUrl: String,
    val templateId: String,
    val relativePath: String,
    val targetSavePath: String,
    val contentPath: String = "",
    val smbRelativePath: String = "",
    val files: List<ManagedRemoteFile> = emptyList(),
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val progress: Float = 0f,
    val downloadSpeedBps: Long = 0L,
    val uploadSpeedBps: Long = 0L,
    val numSeeds: Int = 0,
    val numPeers: Int = 0,
    val status: ManagedTaskStatus = ManagedTaskStatus.QUEUED,
    val isDispatched: Boolean = false,
    val errorMessage: String? = null,
    val createdAtMs: Long = 0L,
    val completedAtMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val localPath: String = "",
    @kotlinx.serialization.Transient val coverModel: Any? = null,
)

@Serializable
private data class RemoteServerCachePayload(
    val serverKey: String,
    val cachedAtMs: Long,
    val books: List<RemoteServerBook>,
    val schemaVersion: Int = 1,
)

private const val REMOTE_CACHE_SCHEMA_VERSION = 2

object PlaybackProgressMigrationHelper {
    private val trailingBracketsRegex = Regex("""(?:\s*(?:\[[^\]]{2,80}\]|\([^\)]{2,80}\)))+\s*$""")
    private val commonRootPrefixes = listOf(
        "_audiobooks\\",
        "_audiobook\\",
        "audiobooks\\",
        "audiobook\\",
        "books\\",
        "audio\\",
    )

    internal fun normalizePathForMatch(path: String): String =
        path.trim().replace('/', '\\').trim('\\').lowercase()

    fun stripTrailingBrackets(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val stripped = trimmed.replace(trailingBracketsRegex, "").trim()
        return if (stripped.length >= 3) stripped else trimmed
    }

    fun extractCanonicalTopicId(bookId: String): String {
        val clean = bookId.trim()
        if (clean.isNotEmpty() && clean.all(Char::isDigit)) return clean
        return BookRatingResolver.canonicalNumericTopicId(clean).orEmpty()
    }

    fun extractBookFolderTail(bookId: String, folderPath: String): String {
        val rawCandidate = if (bookId.startsWith("smb:", ignoreCase = true)) {
            val rest = bookId.substring(4)
            val colonIdx = rest.indexOf(':')
            if (colonIdx > 0 && !rest.substring(0, colonIdx).contains('\\') && !rest.substring(0, colonIdx).contains('/')) {
                rest.substring(colonIdx + 1)
            } else {
                rest
            }
        } else {
            folderPath
        }
        var norm = normalizePathForMatch(rawCandidate)
        if (norm.isEmpty()) return ""
        for (prefix in commonRootPrefixes) {
            if (norm.startsWith(prefix) && norm.length > prefix.length + 2) {
                norm = norm.removePrefix(prefix).trim('\\')
                break
            }
        }
        return norm
    }

    fun buildCanonicalTitleKey(author: String, title: String): String {
        val cleanTitle = stripTrailingBrackets(title)
        val normTitle = BookRatingResolver.normalizeToken(cleanTitle)
        if (normTitle.isBlank()) return ""
        val normAuthor = BookRatingResolver.normalizeToken(author)
        return "$normAuthor|$normTitle"
    }

    fun areSameBook(
        bookIdA: String,
        topicIdA: String = "",
        authorA: String,
        titleA: String,
        folderPathA: String = "",
        bookIdB: String,
        topicIdB: String = "",
        authorB: String,
        titleB: String,
        folderPathB: String = "",
    ): Boolean {
        val idA = bookIdA.trim()
        val idB = bookIdB.trim()
        if (idA.isNotEmpty() && idA.equals(idB, ignoreCase = true)) return true

        val tA = topicIdA.ifBlank { extractCanonicalTopicId(idA) }
        val tB = topicIdB.ifBlank { extractCanonicalTopicId(idB) }
        if (tA.isNotEmpty() && tB.isNotEmpty() && tA == tB) return true
        if (tA.isNotEmpty() && idB == tA) return true
        if (tB.isNotEmpty() && idA == tB) return true

        val tailA = extractBookFolderTail(idA, folderPathA)
        val tailB = extractBookFolderTail(idB, folderPathB)
        if (tailA.isNotEmpty() && tailB.isNotEmpty() && pathsOverlapOrMatch(tailA, tailB)) {
            return true
        }

        val keyA = buildCanonicalTitleKey(authorA, titleA)
        val keyB = buildCanonicalTitleKey(authorB, titleB)
        if (keyA.isNotEmpty() && keyA == keyB) return true

        // Если у одной записи пустой author, а название в формате «Автор - Книга», сверяем очищенные названия (>= 8 симв.)
        val pureTitleA = BookRatingResolver.normalizeToken(stripTrailingBrackets(titleA))
        val pureTitleB = BookRatingResolver.normalizeToken(stripTrailingBrackets(titleB))
        if (pureTitleA.length >= 8 && pureTitleA == pureTitleB &&
            (authorA.isBlank() || authorB.isBlank() || BookRatingResolver.normalizeToken(authorA) == BookRatingResolver.normalizeToken(authorB))
        ) {
            return true
        }
        return false
    }

    fun areSameBook(a: BookProgressRecord, b: BookProgressRecord): Boolean =
        areSameBook(
            bookIdA = a.bookId,
            authorA = a.author,
            titleA = a.title,
            folderPathA = a.folderPath,
            bookIdB = b.bookId,
            authorB = b.author,
            titleB = b.title,
            folderPathB = b.folderPath,
        )

    /**
     * Схлопывает дубли одной и той же книги (например, с домашнего SMB, рабочего SMB и локальной копии)
     * в одну карточку с самой свежей позицией и временем (`maxBy { updatedAtMs }`),
     * сохраняя обложку и чистое каталожное название.
     */
    fun deduplicateHistoryRecords(records: List<BookProgressRecord>): List<BookProgressRecord> {
        if (records.size <= 1) return records
        val groups = mutableListOf<MutableList<BookProgressRecord>>()
        for (rec in records) {
            val existingGroup = groups.firstOrNull { grp -> grp.any { areSameBook(it, rec) } }
            if (existingGroup != null) {
                existingGroup += rec
            } else {
                groups += mutableListOf(rec)
            }
        }
        return groups.map { grp ->
            if (grp.size == 1) {
                grp.first()
            } else {
                val newest = grp.maxBy { it.updatedAtMs }
                val bestCover = newest.coverPath?.takeIf { it.isNotBlank() }
                    ?: grp.firstNotNullOfOrNull { it.coverPath?.takeIf(String::isNotBlank) }
                val cleanTitleCandidate = grp
                    .map { it.title.trim() }
                    .filter { it.isNotEmpty() }
                    .firstOrNull { it == stripTrailingBrackets(it) }
                    ?: newest.title.ifBlank { grp.firstOrNull { it.title.isNotBlank() }?.title.orEmpty() }
                val bestAuthor = newest.author.ifBlank {
                    grp.firstOrNull { it.author.isNotBlank() }?.author.orEmpty()
                }
                val bestTotalChapters = maxOf(newest.totalChapters, grp.maxOf { it.totalChapters })
                newest.copy(
                    title = cleanTitleCandidate,
                    author = bestAuthor,
                    coverPath = bestCover,
                    totalChapters = bestTotalChapters,
                )
            }
        }.sortedByDescending { it.updatedAtMs }
    }

    internal fun pathsOverlapOrMatch(a: String, b: String): Boolean {
        val normA = normalizePathForMatch(a)
        val normB = normalizePathForMatch(b)
        if (normA.isEmpty() || normB.isEmpty()) return false
        if (normA == normB) return true
        if (normA.startsWith("$normB\\") || normB.startsWith("$normA\\")) return true
        val shorter = if (normA.length <= normB.length) normA else normB
        val longer = if (normA.length <= normB.length) normB else normA
        val hasMultiSegments = shorter.contains('\\')
        return (hasMultiSegments || shorter.length >= 10) && longer.endsWith("\\$shorter")
    }

    internal fun selectBestProgressCandidate(
        all: Map<String, BookProgressRecord>,
        oldBookIds: List<String>,
        oldFolderPath: String,
        fallbackChapterIndex: Int = 0,
        fallbackPositionMs: Long = 0L,
        fallbackTotalChapters: Int = 0,
        fallbackTitle: String = "",
        fallbackAuthor: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): BookProgressRecord? {
        val candidates = buildList {
            oldBookIds.filter { it.isNotBlank() }.forEach { id -> all[id]?.let(::add) }
            val normOld = normalizePathForMatch(oldFolderPath)
            if (normOld.isNotEmpty()) {
                all.values.filter {
                    val normRec = normalizePathForMatch(it.folderPath)
                    normRec == normOld || normRec.startsWith("$normOld\\") || normOld.startsWith("$normRec\\")
                }.forEach(::add)
            }
        }
        val bestDb = candidates.maxByOrNull { it.updatedAtMs }
        val hasFallback = fallbackChapterIndex > 0 || fallbackPositionMs > 0L
        if (bestDb == null) {
            if (!hasFallback) return null
            return BookProgressRecord(
                bookId = oldBookIds.firstOrNull { it.isNotBlank() }.orEmpty(),
                title = fallbackTitle,
                author = fallbackAuthor,
                folderPath = oldFolderPath,
                coverPath = null,
                lastChapterIndex = fallbackChapterIndex.coerceAtLeast(0),
                lastPositionMs = fallbackPositionMs.coerceAtLeast(0L),
                totalChapters = fallbackTotalChapters.coerceAtLeast(0),
                updatedAtMs = nowMs,
            )
        }
        if (bestDb.lastChapterIndex == 0 && bestDb.lastPositionMs <= 0L && hasFallback) {
            return bestDb.copy(
                lastChapterIndex = fallbackChapterIndex.coerceAtLeast(0),
                lastPositionMs = fallbackPositionMs.coerceAtLeast(0L),
                totalChapters = if (fallbackTotalChapters > 0) fallbackTotalChapters else bestDb.totalChapters,
                updatedAtMs = maxOf(bestDb.updatedAtMs, nowMs),
            )
        }
        return bestDb
    }

    fun findProgressForRemoteBook(
        remote: RemoteServerBook,
        allProgress: Map<String, BookProgressRecord>,
    ): BookProgressRecord? {
        if (allProgress.isEmpty()) return null
        val srcId = remote.sourceId?.takeIf { it.isNotBlank() }
        if (srcId != null) {
            allProgress["smb:$srcId:${remote.relativePath}"]?.let { return it }
        }
        allProgress["smb:${remote.relativePath}"]?.let { return it }

        val remNorm = normalizePathForMatch(remote.relativePath)
        val firstFileDirNorm = remote.files.firstOrNull()?.relativePath
            ?.replace('/', '\\')
            ?.substringBeforeLast('\\', "")
            ?.let(::normalizePathForMatch)
            .orEmpty()

        val smbRecords = allProgress.values.filter { it.bookId.startsWith("smb:") }
        val exactNormMatch = smbRecords
            .filter {
                val recNorm = normalizePathForMatch(it.folderPath)
                recNorm.isNotEmpty() && (recNorm == remNorm || (firstFileDirNorm.isNotEmpty() && recNorm == firstFileDirNorm))
            }
            .maxByOrNull { it.updatedAtMs }
        if (exactNormMatch != null) return exactNormMatch

        val overlapMatch = smbRecords
            .filter { rec ->
                pathsOverlapOrMatch(rec.folderPath, remote.relativePath) ||
                    (firstFileDirNorm.isNotEmpty() && pathsOverlapOrMatch(rec.folderPath, firstFileDirNorm))
            }
            .maxByOrNull { it.updatedAtMs }
        if (overlapMatch != null) return overlapMatch

        val topicId = remote.matchedTopicId?.takeIf { it.isNotBlank() }
        if (topicId != null) {
            allProgress[topicId]?.let { return it }
        }
        return null
    }

    fun findProgressForTorrent(
        topicId: String?,
        infoHash: String,
        savePath: String,
        allProgress: Map<String, BookProgressRecord>,
    ): BookProgressRecord? {
        if (allProgress.isEmpty()) return null
        return selectBestProgressCandidate(
            all = allProgress,
            oldBookIds = listOfNotNull(
                topicId?.takeIf { it.isNotBlank() },
                infoHash.takeIf { it.isNotBlank() },
            ),
            oldFolderPath = savePath,
        )
    }

    /**
     * Вычисляет общий прогресс прослушивания книги в диапазоне 0f..1f для визуальной индикации на кнопке.
     * Возвращает 0f, если книга ещё не начата.
     */
    fun computeProgressFraction(record: BookProgressRecord?): Float {
        if (record == null) return 0f
        if (record.lastChapterIndex <= 0 && record.lastPositionMs <= 0L) return 0f
        val total = record.totalChapters
        if (total <= 0) {
            return if (record.lastChapterIndex > 0 || record.lastPositionMs > 0L) 0.08f else 0f
        }
        val clampedChapter = record.lastChapterIndex.coerceIn(0, total - 1)
        // Оцениваем прогресс внутри текущей главы (предполагаем ~25 мин на главу как мягкую оценку, если длительность неизвестна)
        val inChapterEst = (record.lastPositionMs.toFloat() / (25f * 60f * 1000f)).coerceIn(0f, 0.92f)
        val raw = (clampedChapter.toFloat() + inChapterEst) / total.toFloat()
        return raw.coerceIn(0.05f, 1f)
    }

    /**
     * Определяет, должна ли запись из бэкапа перезаписать текущую запись в БД.
     * Помимо более нового updatedAtMs, восстанавливает прогресс из бэкапа,
     * если текущая позиция была случайно сброшена в начало (глава 0, < 60с),
     * а в бэкапе прогресс существенно дальше.
     */
    fun shouldRestoreBackupRecord(
        current: BookProgressRecord?,
        backup: BookProgressRecord,
    ): Boolean {
        if (current == null) return true
        if (backup.updatedAtMs >= current.updatedAtMs) return true
        val currentLooksReset = current.lastChapterIndex == 0 && current.lastPositionMs < 60_000L
        val backupHasRealProgress = backup.lastChapterIndex > 0 || backup.lastPositionMs >= 60_000L
        return currentLooksReset && backupHasRealProgress
    }

    fun isSignificantPositionJump(
        oldChapter: Int,
        oldPositionMs: Long,
        newChapter: Int,
        newPositionMs: Long,
    ): Boolean {
        if (oldChapter <= 0 && oldPositionMs < 15_000L) return false
        if (oldChapter != newChapter) return true
        return kotlin.math.abs(oldPositionMs - newPositionMs) >= 90_000L
    }
}

/**
 * File-backed gzipped JSON cache for remote server book listings.
 * Avoids Android SQLite CursorWindow (~2 MB row limit) crashes on large SMB libraries.
 */
class RemoteServerCacheStore(
    private val cacheDir: File,
) {
    private val cacheJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun save(serverKey: String, books: List<RemoteServerBook>, cachedAtMs: Long) {
        if (serverKey.isBlank()) return
        cacheDir.mkdirs()
        val target = fileForKey(serverKey)
        val tmp = File(cacheDir, "${target.name}.tmp")
        val payload = RemoteServerCachePayload(
            serverKey = serverKey,
            cachedAtMs = cachedAtMs,
            books = books,
            schemaVersion = REMOTE_CACHE_SCHEMA_VERSION,
        )
        runCatching {
            GZIPOutputStream(tmp.outputStream().buffered()).use { gz ->
                cacheJson.encodeToStream(payload, gz)
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }.onFailure {
            tmp.delete()
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun load(serverKey: String): CachedServerLibrary? {
        if (serverKey.isBlank()) return null
        val file = fileForKey(serverKey)
        if (!file.exists() || !file.isFile) return null
        return runCatching {
            val payload = GZIPInputStream(file.inputStream().buffered()).use { gz ->
                cacheJson.decodeFromStream<RemoteServerCachePayload>(gz)
            }
            if (payload.schemaVersion < REMOTE_CACHE_SCHEMA_VERSION) {
                runCatching { file.delete() }
                return null
            }
            CachedServerLibrary(
                serverKey = serverKey,
                books = payload.books,
                cachedAtMs = payload.cachedAtMs,
            )
        }.onFailure {
            runCatching { file.delete() }
        }.getOrNull()
    }

    fun clear(serverKey: String? = null) {
        if (serverKey.isNullOrBlank()) {
            cacheDir.listFiles()?.forEach { runCatching { it.delete() } }
        } else {
            runCatching { fileForKey(serverKey).delete() }
        }
    }

    private fun fileForKey(serverKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(serverKey.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return File(cacheDir, "$hex.json.gz")
    }
}

class UserDatabase(context: Context) : SQLiteOpenHelper(context, "rubooks_user.db", null, 16) {
    private val dbJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val serverCacheStore = RemoteServerCacheStore(
        File(context.applicationContext.filesDir, "remote_server_cache"),
    )
    private val _progressChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val progressChanged: SharedFlow<Unit> = _progressChanged.asSharedFlow()
    private val _ratingsChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val ratingsChanged: SharedFlow<Unit> = _ratingsChanged.asSharedFlow()
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS book_progress (
                book_id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                author TEXT NOT NULL,
                folder_path TEXT NOT NULL,
                cover_path TEXT,
                last_chapter_index INTEGER NOT NULL DEFAULT 0,
                last_position_ms INTEGER NOT NULL DEFAULT 0,
                total_chapters INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS saved_torrents (
                info_hash TEXT PRIMARY KEY NOT NULL,
                topic_id TEXT,
                title TEXT NOT NULL,
                author TEXT NOT NULL,
                cover_url TEXT,
                magnet_url TEXT NOT NULL,
                save_path TEXT NOT NULL,
                is_finished INTEGER NOT NULL DEFAULT 0,
                is_paused INTEGER NOT NULL DEFAULT 0,
                first_chapter_only INTEGER NOT NULL DEFAULT 0,
                selected_chapters_csv TEXT,
                created_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS home_books (
                topic_id TEXT PRIMARY KEY NOT NULL,
                title TEXT NOT NULL,
                author TEXT NOT NULL,
                cover_url TEXT,
                magnet_file_name TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'SENT',
                remote_path TEXT,
                remote_size_bytes INTEGER NOT NULL DEFAULT 0,
                remote_files_count INTEGER NOT NULL DEFAULT 0,
                local_path TEXT,
                sent_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS formatted_descriptions (
                topic_id TEXT PRIMARY KEY NOT NULL,
                formatted_text TEXT NOT NULL,
                model_id TEXT NOT NULL DEFAULT '',
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS live_seeder_checks (
                topic_id TEXT PRIMARY KEY NOT NULL,
                seeders INTEGER NOT NULL DEFAULT 0,
                leechers INTEGER NOT NULL DEFAULT 0,
                source TEXT NOT NULL DEFAULT '',
                checked_at_ms INTEGER NOT NULL DEFAULT 0,
                has_error INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS managed_torrent_tasks (
                task_uid TEXT PRIMARY KEY NOT NULL,
                topic_id TEXT NOT NULL,
                server_id TEXT NOT NULL,
                client_type TEXT NOT NULL,
                remote_task_id TEXT NOT NULL DEFAULT '',
                info_hash TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                genre TEXT NOT NULL DEFAULT '',
                book_type TEXT NOT NULL DEFAULT 'AUDIOBOOK',
                cover_url TEXT,
                magnet_url TEXT NOT NULL,
                template_id TEXT NOT NULL,
                relative_path TEXT NOT NULL,
                target_save_path TEXT NOT NULL,
                content_path TEXT NOT NULL DEFAULT '',
                smb_relative_path TEXT NOT NULL DEFAULT '',
                files_json TEXT NOT NULL DEFAULT '[]',
                total_bytes INTEGER NOT NULL DEFAULT 0,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                progress REAL NOT NULL DEFAULT 0,
                download_speed INTEGER NOT NULL DEFAULT 0,
                upload_speed INTEGER NOT NULL DEFAULT 0,
                num_seeds INTEGER NOT NULL DEFAULT 0,
                num_peers INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'QUEUED',
                is_dispatched INTEGER NOT NULL DEFAULT 0,
                error_message TEXT,
                created_at_ms INTEGER NOT NULL DEFAULT 0,
                completed_at_ms INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL DEFAULT 0,
                local_path TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS book_position_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                book_id TEXT NOT NULL,
                chapter_index INTEGER NOT NULL DEFAULT 0,
                position_ms INTEGER NOT NULL DEFAULT 0,
                total_chapters INTEGER NOT NULL DEFAULT 0,
                source TEXT NOT NULL DEFAULT 'auto',
                created_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_book_position_history_book
            ON book_position_history(book_id, created_at DESC)
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS catalog_alert_hits (
                topic_id TEXT PRIMARY KEY NOT NULL,
                matched_rule_label TEXT NOT NULL DEFAULT '',
                update_tag TEXT NOT NULL DEFAULT '',
                detected_at INTEGER NOT NULL DEFAULT 0,
                is_seen INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS catalog_update_log (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                update_tag TEXT NOT NULL,
                applied_at INTEGER NOT NULL DEFAULT 0,
                added_count INTEGER NOT NULL DEFAULT 0,
                total_books INTEGER NOT NULL DEFAULT 0,
                sample_topic_ids_csv TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS book_ratings (
                rating_key TEXT PRIMARY KEY NOT NULL,
                topic_id TEXT,
                rating INTEGER NOT NULL,
                title TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT '',
                performer TEXT NOT NULL DEFAULT '',
                genres TEXT NOT NULL DEFAULT '',
                series TEXT NOT NULL DEFAULT '',
                release_year TEXT NOT NULL DEFAULT '',
                duration TEXT NOT NULL DEFAULT '',
                cover_path TEXT,
                listened_at INTEGER NOT NULL DEFAULT 0,
                rated_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE INDEX IF NOT EXISTS idx_book_ratings_topic
            ON book_ratings(topic_id)
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 6) {
            runCatching { db.execSQL("DROP TABLE IF EXISTS remote_server_cache") }
        }
        onCreate(db)
        if (oldVersion < 7) {
            runCatching {
                db.execSQL("ALTER TABLE saved_torrents ADD COLUMN is_finished INTEGER NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion < 9) {
            runCatching {
                db.execSQL("ALTER TABLE managed_torrent_tasks ADD COLUMN local_path TEXT NOT NULL DEFAULT ''")
            }
        }
        if (oldVersion < 10) {
            runCatching {
                db.execSQL("ALTER TABLE saved_torrents ADD COLUMN is_paused INTEGER NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion < 11) {
            runCatching {
                db.execSQL("ALTER TABLE saved_torrents ADD COLUMN first_chapter_only INTEGER NOT NULL DEFAULT 0")
            }
        }
        if (oldVersion < 12) {
            runCatching {
                db.execSQL("ALTER TABLE saved_torrents ADD COLUMN selected_chapters_csv TEXT")
            }
        }
    }

    suspend fun savePlaybackProgress(
        bookId: String,
        title: String,
        author: String,
        folderPath: String,
        coverPath: String?,
        chapterIndex: Int,
        positionMs: Long,
        totalChapters: Int,
        updatedAtMs: Long = System.currentTimeMillis(),
        checkpointSource: String = "auto",
    ) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val nowMs = updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        val prev = readSingleProgressLocked(db, bookId)

        // Защита от ложного «омоложения» времени на паузе/выходе:
        // если это автоматическое сохранение плеера ("auto") и ни глава, ни позиция (< 1.5 с) не изменились —
        // не перезаписываем updated_at на текущее время, чтобы старая пауза не затёрла свежую синхронизацию с другого устройства.
        val isUnchangedAutoSave = checkpointSource == "auto" &&
            prev != null &&
            prev.lastChapterIndex == chapterIndex &&
            kotlin.math.abs(prev.lastPositionMs - positionMs) < 1_500L
        if (isUnchangedAutoSave && prev != null) {
            val coverUnchanged = coverPath.isNullOrBlank() || coverPath == prev.coverPath
            val metaUnchanged = title == prev.title && author == prev.author && totalChapters == prev.totalChapters && coverUnchanged
            if (metaUnchanged) {
                return@withContext
            }
        }
        val effectiveNowMs = if (isUnchangedAutoSave && prev != null && prev.updatedAtMs > 0L) {
            prev.updatedAtMs
        } else {
            nowMs
        }

        // Сохраняем предыдущую позицию в историю чекпоинтов при заметном скачке (смена главы или перемотка > 90с)
        prev?.let {
            if (PlaybackProgressMigrationHelper.isSignificantPositionJump(
                    oldChapter = it.lastChapterIndex,
                    oldPositionMs = it.lastPositionMs,
                    newChapter = chapterIndex,
                    newPositionMs = positionMs,
                )
            ) {
                insertPositionCheckpointLocked(
                    db = db,
                    bookId = bookId,
                    chapterIndex = it.lastChapterIndex,
                    positionMs = it.lastPositionMs,
                    totalChapters = if (it.totalChapters > 0) it.totalChapters else totalChapters,
                    source = checkpointSource,
                    createdAtMs = it.updatedAtMs.takeIf { ts -> ts > 0L } ?: effectiveNowMs,
                )
            }
        }
        if (prev != null) {
            db.execSQL(
                """
                UPDATE book_progress SET
                    title = ?,
                    author = ?,
                    folder_path = ?,
                    cover_path = COALESCE(?, cover_path),
                    last_chapter_index = ?,
                    last_position_ms = ?,
                    total_chapters = ?,
                    updated_at = ?
                WHERE book_id = ?
                """.trimIndent(),
                arrayOf<Any?>(
                    title,
                    author,
                    folderPath,
                    coverPath,
                    chapterIndex,
                    positionMs,
                    totalChapters,
                    effectiveNowMs,
                    bookId,
                ),
            )
        } else {
            db.execSQL(
                """
                INSERT INTO book_progress(
                    book_id, title, author, folder_path, cover_path,
                    last_chapter_index, last_position_ms, total_chapters, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(
                    bookId,
                    title,
                    author,
                    folderPath,
                    coverPath,
                    chapterIndex,
                    positionMs,
                    totalChapters,
                    effectiveNowMs,
                ),
            )
        }

        // Если позиция реально обновилась — синхронно подтягиваем дубли этой же книги в локальной БД
        // (например, записи этой же книги с другого SMB-сервера или по topicId), чтобы не оставалось отставших двойников.
        if (!isUnchangedAutoSave) {
            val savedRec = BookProgressRecord(
                bookId = bookId,
                title = title,
                author = author,
                folderPath = folderPath,
                coverPath = coverPath,
                lastChapterIndex = chapterIndex,
                lastPositionMs = positionMs,
                totalChapters = totalChapters,
                updatedAtMs = effectiveNowMs,
            )
            val siblings = readAllProgressLocked(db).filter { other ->
                other.bookId != bookId &&
                    other.updatedAtMs < effectiveNowMs &&
                    PlaybackProgressMigrationHelper.areSameBook(savedRec, other)
            }
            for (sib in siblings) {
                db.execSQL(
                    """
                    UPDATE book_progress SET
                        last_chapter_index = ?,
                        last_position_ms = ?,
                        total_chapters = ?,
                        updated_at = ?
                    WHERE book_id = ?
                    """.trimIndent(),
                    arrayOf<Any?>(
                        chapterIndex,
                        positionMs,
                        maxOf(sib.totalChapters, totalChapters),
                        effectiveNowMs,
                        sib.bookId,
                    ),
                )
            }
        }
        _progressChanged.tryEmit(Unit)
    }

    private fun readAllProgressLocked(db: SQLiteDatabase): List<BookProgressRecord> {
        val list = mutableListOf<BookProgressRecord>()
        db.rawQuery(
            """
            SELECT book_id, title, author, folder_path, cover_path, last_chapter_index, last_position_ms, total_chapters, updated_at
            FROM book_progress
            ORDER BY updated_at DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                list += BookProgressRecord(
                    bookId = c.getString(0),
                    title = c.getString(1),
                    author = c.getString(2),
                    folderPath = c.getString(3),
                    coverPath = c.getString(4),
                    lastChapterIndex = c.getInt(5),
                    lastPositionMs = c.getLong(6),
                    totalChapters = c.getInt(7),
                    updatedAtMs = c.getLong(8),
                )
            }
        }
        return list
    }

    private fun rowExists(db: SQLiteDatabase, table: String, pkColumn: String, pkValue: String): Boolean =
        db.rawQuery("SELECT 1 FROM $table WHERE $pkColumn = ? LIMIT 1", arrayOf(pkValue)).use { it.moveToFirst() }

    private fun readSingleProgressLocked(db: SQLiteDatabase, bookId: String): BookProgressRecord? {
        return db.rawQuery(
            """
            SELECT book_id, title, author, folder_path, cover_path, last_chapter_index, last_position_ms, total_chapters, updated_at
            FROM book_progress
            WHERE book_id = ?
            LIMIT 1
            """.trimIndent(),
            arrayOf(bookId),
        ).use { c ->
            if (c.moveToFirst()) {
                BookProgressRecord(
                    bookId = c.getString(0),
                    title = c.getString(1),
                    author = c.getString(2),
                    folderPath = c.getString(3),
                    coverPath = c.getString(4),
                    lastChapterIndex = c.getInt(5),
                    lastPositionMs = c.getLong(6),
                    totalChapters = c.getInt(7),
                    updatedAtMs = c.getLong(8),
                )
            } else {
                null
            }
        }
    }

    private fun insertPositionCheckpointLocked(
        db: SQLiteDatabase,
        bookId: String,
        chapterIndex: Int,
        positionMs: Long,
        totalChapters: Int,
        source: String,
        createdAtMs: Long,
    ) {
        if (bookId.isBlank()) return
        if (source != "backup" && chapterIndex <= 0 && positionMs < 5_000L) return
        // Проверяем, нет ли уже почти такой же последней точки
        val isDuplicate = db.rawQuery(
            """
            SELECT chapter_index, position_ms
            FROM book_position_history
            WHERE book_id = ?
            ORDER BY created_at DESC, id DESC
            LIMIT 1
            """.trimIndent(),
            arrayOf(bookId),
        ).use { c ->
            if (c.moveToFirst()) {
                val lastCh = c.getInt(0)
                val lastPos = c.getLong(1)
                lastCh == chapterIndex && kotlin.math.abs(lastPos - positionMs) < 20_000L
            } else {
                false
            }
        }
        if (isDuplicate) return
        db.execSQL(
            """
            INSERT INTO book_position_history(book_id, chapter_index, position_ms, total_chapters, source, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any>(
                bookId,
                chapterIndex.coerceAtLeast(0),
                positionMs.coerceAtLeast(0L),
                totalChapters.coerceAtLeast(0),
                source,
                createdAtMs.coerceAtLeast(0L),
            ),
        )
        db.execSQL(
            """
            DELETE FROM book_position_history
            WHERE book_id = ?
              AND id NOT IN (
                  SELECT id FROM book_position_history
                  WHERE book_id = ?
                  ORDER BY created_at DESC, id DESC
                  LIMIT 20
              )
            """.trimIndent(),
            arrayOf(bookId, bookId),
        )
    }

    suspend fun savePositionCheckpoint(
        bookId: String,
        chapterIndex: Int,
        positionMs: Long,
        totalChapters: Int,
        source: String = "manual",
        createdAtMs: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        insertPositionCheckpointLocked(
            db = writableDatabase,
            bookId = bookId,
            chapterIndex = chapterIndex,
            positionMs = positionMs,
            totalChapters = totalChapters,
            source = source,
            createdAtMs = createdAtMs,
        )
    }

    suspend fun getPositionCheckpoints(bookId: String): List<BookPositionCheckpoint> = withContext(Dispatchers.IO) {
        val db = readableDatabase
        val allProgress = readAllProgressLocked(db)
        val target = allProgress.firstOrNull { it.bookId == bookId }
        val matchingIds = if (target != null) {
            allProgress.filter { PlaybackProgressMigrationHelper.areSameBook(target, it) }.map { it.bookId }.distinct()
        } else {
            listOf(bookId)
        }
        val placeholders = matchingIds.joinToString(",") { "?" }
        val raw = mutableListOf<BookPositionCheckpoint>()
        db.rawQuery(
            """
            SELECT id, book_id, chapter_index, position_ms, total_chapters, source, created_at
            FROM book_position_history
            WHERE book_id IN ($placeholders)
            ORDER BY created_at DESC, id DESC
            """.trimIndent(),
            matchingIds.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) {
                raw += BookPositionCheckpoint(
                    id = c.getLong(0),
                    bookId = c.getString(1),
                    chapterIndex = c.getInt(2),
                    positionMs = c.getLong(3),
                    totalChapters = c.getInt(4),
                    source = c.getString(5),
                    createdAtMs = c.getLong(6),
                )
            }
        }
        val deduped = mutableListOf<BookPositionCheckpoint>()
        for (cp in raw) {
            val dup = deduped.any {
                it.chapterIndex == cp.chapterIndex &&
                    kotlin.math.abs(it.positionMs - cp.positionMs) < 20_000L &&
                    kotlin.math.abs(it.createdAtMs - cp.createdAtMs) < 60_000L
            }
            if (!dup) deduped += cp
            if (deduped.size >= 20) break
        }
        deduped
    }

    suspend fun deletePositionCheckpoint(id: Long): Int = withContext(Dispatchers.IO) {
        writableDatabase.delete("book_position_history", "id = ?", arrayOf(id.toString()))
    }

    suspend fun saveCatalogAlertHits(hits: List<com.rubooks.app.data.model.CatalogAlertHit>): Int = withContext(Dispatchers.IO) {
        if (hits.isEmpty()) return@withContext 0
        val db = writableDatabase
        var inserted = 0
        db.beginTransaction()
        try {
            val sql = """
                INSERT OR IGNORE INTO catalog_alert_hits(
                    topic_id, matched_rule_label, update_tag, detected_at, is_seen
                )
                VALUES (?, ?, ?, ?, ?)
            """.trimIndent()
            val stmt = db.compileStatement(sql)
            try {
                for (hit in hits) {
                    if (hit.topicId.isBlank()) continue
                    stmt.clearBindings()
                    stmt.bindString(1, hit.topicId)
                    stmt.bindString(2, hit.matchedRuleLabel)
                    stmt.bindString(3, hit.updateTag)
                    stmt.bindLong(4, hit.detectedAtMs)
                    stmt.bindLong(5, if (hit.isSeen) 1L else 0L)
                    if (stmt.executeInsert() != -1L) {
                        inserted++
                    }
                }
            } finally {
                runCatching { stmt.close() }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        inserted
    }

    suspend fun getCatalogAlertHits(limit: Int = 300): List<com.rubooks.app.data.model.CatalogAlertHit> = withContext(Dispatchers.IO) {
        val list = mutableListOf<com.rubooks.app.data.model.CatalogAlertHit>()
        readableDatabase.rawQuery(
            """
            SELECT topic_id, matched_rule_label, update_tag, detected_at, is_seen
            FROM catalog_alert_hits
            ORDER BY detected_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                list += com.rubooks.app.data.model.CatalogAlertHit(
                    topicId = c.getString(0),
                    matchedRuleLabel = c.getString(1),
                    updateTag = c.getString(2),
                    detectedAtMs = c.getLong(3),
                    isSeen = c.getInt(4) != 0,
                )
            }
        }
        list
    }

    suspend fun markAllCatalogAlertHitsSeen(): Int = withContext(Dispatchers.IO) {
        val cv = android.content.ContentValues().apply { put("is_seen", 1) }
        writableDatabase.update("catalog_alert_hits", cv, "is_seen = 0", null)
    }

    suspend fun clearCatalogAlertHits(): Int = withContext(Dispatchers.IO) {
        writableDatabase.delete("catalog_alert_hits", null, null)
    }

    suspend fun insertCatalogUpdateLog(
        updateTag: String,
        addedCount: Int,
        totalBooks: Int,
        sampleTopicIds: List<String>,
        appliedAtMs: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        val csv = sampleTopicIds.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(200)
            .joinToString(",")
        writableDatabase.execSQL(
            """
            INSERT INTO catalog_update_log(update_tag, applied_at, added_count, total_books, sample_topic_ids_csv)
            VALUES (?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any>(updateTag, appliedAtMs, addedCount.coerceAtLeast(0), totalBooks.coerceAtLeast(0), csv),
        )
    }

    suspend fun getCatalogUpdateLogs(limit: Int = 50): List<CatalogUpdateLogEntry> = withContext(Dispatchers.IO) {
        val list = mutableListOf<CatalogUpdateLogEntry>()
        readableDatabase.rawQuery(
            """
            SELECT id, update_tag, applied_at, added_count, total_books, sample_topic_ids_csv
            FROM catalog_update_log
            ORDER BY applied_at DESC, id DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val csv = c.getString(5).orEmpty()
                val ids = if (csv.isBlank()) emptyList() else csv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                list += CatalogUpdateLogEntry(
                    id = c.getLong(0),
                    updateTag = c.getString(1).orEmpty(),
                    appliedAtMs = c.getLong(2),
                    addedCount = c.getInt(3),
                    totalBooks = c.getInt(4),
                    sampleTopicIds = ids,
                )
            }
        }
        list
    }

    suspend fun getPlaybackHistory(): List<BookProgressRecord> = withContext(Dispatchers.IO) {
        val list = readAllProgressLocked(readableDatabase)
        PlaybackProgressMigrationHelper.deduplicateHistoryRecords(list)
    }

    suspend fun importPlaybackProgress(records: List<BookProgressRecord>): Int = withContext(Dispatchers.IO) {
        if (records.isEmpty()) return@withContext 0
        var applied = 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            val updateSql = """
                UPDATE book_progress SET
                    title = ?,
                    author = ?,
                    folder_path = ?,
                    cover_path = COALESCE(?, cover_path),
                    last_chapter_index = ?,
                    last_position_ms = ?,
                    total_chapters = ?,
                    updated_at = ?
                WHERE book_id = ?
            """.trimIndent()
            val insertSql = """
                INSERT INTO book_progress(
                    book_id, title, author, folder_path, cover_path,
                    last_chapter_index, last_position_ms, total_chapters, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent()
            for (rec in records) {
                if (rec.bookId.isBlank()) continue
                val existing = readSingleProgressLocked(db, rec.bookId)
                // Всегда сохраняем ненулевую позицию из бэкапа в историю чекпоинтов
                if (rec.lastChapterIndex > 0 || rec.lastPositionMs > 0L) {
                    insertPositionCheckpointLocked(
                        db = db,
                        bookId = rec.bookId,
                        chapterIndex = rec.lastChapterIndex,
                        positionMs = rec.lastPositionMs,
                        totalChapters = rec.totalChapters,
                        source = "backup",
                        createdAtMs = rec.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                    )
                }
                if (PlaybackProgressMigrationHelper.shouldRestoreBackupRecord(existing, rec)) {
                    // Если заменяем существующую ненулевую позицию — сохраним её тоже в чекпоинты
                    if (existing != null && (existing.lastChapterIndex > 0 || existing.lastPositionMs > 0L)) {
                        insertPositionCheckpointLocked(
                            db = db,
                            bookId = existing.bookId,
                            chapterIndex = existing.lastChapterIndex,
                            positionMs = existing.lastPositionMs,
                            totalChapters = existing.totalChapters,
                            source = "auto",
                            createdAtMs = existing.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        )
                    }
                    val effectiveUpdatedAt = if (existing != null && rec.updatedAtMs < existing.updatedAtMs) {
                        existing.updatedAtMs + 1L
                    } else {
                        rec.updatedAtMs.coerceAtLeast(0L)
                    }
                    if (existing != null) {
                        db.execSQL(
                            updateSql,
                            arrayOf<Any?>(
                                rec.title,
                                rec.author,
                                rec.folderPath,
                                rec.coverPath,
                                rec.lastChapterIndex.coerceAtLeast(0),
                                rec.lastPositionMs.coerceAtLeast(0L),
                                rec.totalChapters.coerceAtLeast(0),
                                effectiveUpdatedAt,
                                rec.bookId,
                            ),
                        )
                    } else {
                        db.execSQL(
                            insertSql,
                            arrayOf<Any?>(
                                rec.bookId,
                                rec.title,
                                rec.author,
                                rec.folderPath,
                                rec.coverPath,
                                rec.lastChapterIndex.coerceAtLeast(0),
                                rec.lastPositionMs.coerceAtLeast(0L),
                                rec.totalChapters.coerceAtLeast(0),
                                effectiveUpdatedAt,
                            ),
                        )
                    }
                    applied++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (applied > 0) {
            _progressChanged.tryEmit(Unit)
        }
        applied
    }

    suspend fun deleteProgressByBookId(bookId: String): Int = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val allProgress = readAllProgressLocked(db)
        val target = allProgress.firstOrNull { it.bookId == bookId }
        val idsToDelete = if (target != null) {
            allProgress.filter { PlaybackProgressMigrationHelper.areSameBook(target, it) }.map { it.bookId }.distinct()
        } else {
            listOf(bookId)
        }
        var deleted = 0
        for (id in idsToDelete) {
            deleted += db.delete("book_progress", "book_id = ?", arrayOf(id))
            db.delete("book_position_history", "book_id = ?", arrayOf(id))
        }
        if (deleted > 0) _progressChanged.tryEmit(Unit)
        deleted
    }

    suspend fun clearProgressOlderThan(cutoffMs: Long): Int = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val deleted = db.delete("book_progress", "updated_at < ?", arrayOf(cutoffMs.toString()))
        db.delete(
            "book_position_history",
            "created_at < ? OR book_id NOT IN (SELECT book_id FROM book_progress)",
            arrayOf(cutoffMs.toString()),
        )
        if (deleted > 0) _progressChanged.tryEmit(Unit)
        deleted
    }

    suspend fun clearAllProgress(): Int = withContext(Dispatchers.IO) {
        val db = writableDatabase
        val deleted = db.delete("book_progress", null, null)
        db.delete("book_position_history", null, null)
        if (deleted > 0) _progressChanged.tryEmit(Unit)
        deleted
    }

    suspend fun migrateBookProgressToServer(
        oldBookIds: List<String>,
        oldFolderPath: String,
        newBookId: String,
        newFolderPath: String,
        title: String,
        author: String,
        fallbackChapterIndex: Int = 0,
        fallbackPositionMs: Long = 0L,
        fallbackTotalChapters: Int = 0,
    ) = withContext(Dispatchers.IO) {
        if (newBookId.isBlank()) return@withContext
        val all = getAllProgress()
        val best = PlaybackProgressMigrationHelper.selectBestProgressCandidate(
            all = all,
            oldBookIds = oldBookIds,
            oldFolderPath = oldFolderPath,
            fallbackChapterIndex = fallbackChapterIndex,
            fallbackPositionMs = fallbackPositionMs,
            fallbackTotalChapters = fallbackTotalChapters,
            fallbackTitle = title,
            fallbackAuthor = author,
        ) ?: return@withContext
        val normOld = PlaybackProgressMigrationHelper.normalizePathForMatch(oldFolderPath)
        val matchedOldIds = buildSet {
            oldBookIds.filter { it.isNotBlank() && all.containsKey(it) }.forEach(::add)
            if (normOld.isNotEmpty()) {
                all.values.filter {
                    PlaybackProgressMigrationHelper.normalizePathForMatch(it.folderPath) == normOld
                }.forEach { add(it.bookId) }
            }
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (rowExists(db, "book_progress", "book_id", newBookId)) {
                db.execSQL(
                    """
                    UPDATE book_progress SET
                        title = ?,
                        author = ?,
                        folder_path = ?,
                        last_chapter_index = ?,
                        last_position_ms = ?,
                        total_chapters = ?,
                        updated_at = ?
                    WHERE book_id = ? AND ? >= updated_at
                    """.trimIndent(),
                    arrayOf<Any?>(
                        title.ifBlank { best.title },
                        author.ifBlank { best.author },
                        newFolderPath,
                        best.lastChapterIndex,
                        best.lastPositionMs,
                        best.totalChapters,
                        best.updatedAtMs,
                        newBookId,
                        best.updatedAtMs,
                    ),
                )
            } else {
                db.execSQL(
                    """
                    INSERT INTO book_progress(
                        book_id, title, author, folder_path, cover_path,
                        last_chapter_index, last_position_ms, total_chapters, updated_at
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    arrayOf<Any?>(
                        newBookId,
                        title.ifBlank { best.title },
                        author.ifBlank { best.author },
                        newFolderPath,
                        null,
                        best.lastChapterIndex,
                        best.lastPositionMs,
                        best.totalChapters,
                        best.updatedAtMs,
                    ),
                )
            }
            matchedOldIds.filter { it != newBookId }.forEach { oldId ->
                db.delete("book_progress", "book_id = ?", arrayOf(oldId))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _progressChanged.tryEmit(Unit)
    }

    suspend fun getAllProgress(): Map<String, BookProgressRecord> = withContext(Dispatchers.IO) {
        val map = mutableMapOf<String, BookProgressRecord>()
        readableDatabase.rawQuery(
            "SELECT book_id, title, author, folder_path, cover_path, last_chapter_index, last_position_ms, total_chapters, updated_at FROM book_progress",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                map[id] = BookProgressRecord(
                    bookId = id,
                    title = c.getString(1),
                    author = c.getString(2),
                    folderPath = c.getString(3),
                    coverPath = c.getString(4),
                    lastChapterIndex = c.getInt(5),
                    lastPositionMs = c.getLong(6),
                    totalChapters = c.getInt(7),
                    updatedAtMs = c.getLong(8),
                )
            }
        }
        map
    }

    suspend fun saveTorrent(record: SavedTorrentRecord) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (rowExists(db, "saved_torrents", "info_hash", record.infoHash)) {
                db.execSQL(
                    """
                    UPDATE saved_torrents SET
                        topic_id = COALESCE(?, topic_id),
                        title = ?,
                        author = ?,
                        cover_url = COALESCE(?, cover_url),
                        magnet_url = ?,
                        save_path = ?,
                        is_finished = CASE WHEN ? = 1 THEN 1 ELSE is_finished END,
                        is_paused = ?,
                        first_chapter_only = ?,
                        selected_chapters_csv = ?
                    WHERE info_hash = ?
                    """.trimIndent(),
                    arrayOf<Any?>(
                        record.topicId,
                        record.title,
                        record.author,
                        record.coverUrl,
                        record.magnetUrl,
                        record.savePath,
                        if (record.isFinished) 1 else 0,
                        if (record.isPaused) 1 else 0,
                        if (record.firstChapterOnly) 1 else 0,
                        record.selectedChaptersCsv,
                        record.infoHash,
                    ),
                )
            } else {
                db.execSQL(
                    """
                    INSERT INTO saved_torrents(info_hash, topic_id, title, author, cover_url, magnet_url, save_path, is_finished, is_paused, first_chapter_only, selected_chapters_csv, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    arrayOf<Any?>(
                        record.infoHash,
                        record.topicId,
                        record.title,
                        record.author,
                        record.coverUrl,
                        record.magnetUrl,
                        record.savePath,
                        if (record.isFinished) 1 else 0,
                        if (record.isPaused) 1 else 0,
                        if (record.firstChapterOnly) 1 else 0,
                        record.selectedChaptersCsv,
                        System.currentTimeMillis(),
                    ),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    suspend fun markTorrentFinished(infoHash: String) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE saved_torrents SET is_finished = 1, is_paused = 0, first_chapter_only = 0, selected_chapters_csv = NULL WHERE info_hash = ?",
            arrayOf<Any?>(infoHash.lowercase()),
        )
    }

    suspend fun setTorrentPaused(infoHash: String, isPaused: Boolean) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE saved_torrents SET is_paused = ? WHERE info_hash = ?",
            arrayOf<Any?>(if (isPaused) 1 else 0, infoHash.lowercase()),
        )
    }

    suspend fun setTorrentFirstChapterOnly(infoHash: String, firstChapterOnly: Boolean) = withContext(Dispatchers.IO) {
        val csv = if (firstChapterOnly) "0" else null
        writableDatabase.execSQL(
            "UPDATE saved_torrents SET first_chapter_only = ?, selected_chapters_csv = ? WHERE info_hash = ?",
            arrayOf<Any?>(if (firstChapterOnly) 1 else 0, csv, infoHash.lowercase()),
        )
    }

    suspend fun setTorrentChapterSelection(
        infoHash: String,
        firstChapterOnly: Boolean,
        selectedChaptersCsv: String?,
    ) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE saved_torrents SET first_chapter_only = ?, selected_chapters_csv = ? WHERE info_hash = ?",
            arrayOf<Any?>(if (firstChapterOnly) 1 else 0, selectedChaptersCsv, infoHash.lowercase()),
        )
    }

    suspend fun deleteTorrent(infoHash: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("saved_torrents", "info_hash = ?", arrayOf(infoHash))
    }

    suspend fun getSavedTorrents(): List<SavedTorrentRecord> = withContext(Dispatchers.IO) {
        val list = mutableListOf<SavedTorrentRecord>()
        readableDatabase.rawQuery(
            "SELECT info_hash, topic_id, title, author, cover_url, magnet_url, save_path, is_finished, is_paused, first_chapter_only, selected_chapters_csv FROM saved_torrents ORDER BY created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    SavedTorrentRecord(
                        infoHash = c.getString(0),
                        topicId = c.getString(1),
                        title = c.getString(2),
                        author = c.getString(3),
                        coverUrl = c.getString(4),
                        magnetUrl = c.getString(5),
                        savePath = c.getString(6),
                        isFinished = c.getInt(7) == 1,
                        isPaused = c.getInt(8) == 1,
                        firstChapterOnly = c.getInt(9) == 1,
                        selectedChaptersCsv = c.getString(10),
                    ),
                )
            }
        }
        list
    }

    suspend fun upsertHomeSent(
        topicId: String,
        title: String,
        author: String,
        coverUrl: String?,
        magnetFileName: String,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (rowExists(db, "home_books", "topic_id", topicId)) {
                db.execSQL(
                    """
                    UPDATE home_books SET
                        title = ?,
                        author = ?,
                        cover_url = COALESCE(?, cover_url),
                        magnet_file_name = ?,
                        status = CASE
                            WHEN status = 'COPIED_TO_PHONE' THEN 'COPIED_TO_PHONE'
                            WHEN status = 'READY_ON_SERVER' THEN 'READY_ON_SERVER'
                            ELSE 'SENT'
                        END,
                        sent_at = ?,
                        updated_at = ?
                    WHERE topic_id = ?
                    """.trimIndent(),
                    arrayOf<Any?>(title, author, coverUrl, magnetFileName, now, now, topicId),
                )
            } else {
                db.execSQL(
                    """
                    INSERT INTO home_books(
                        topic_id, title, author, cover_url, magnet_file_name, status, sent_at, updated_at
                    )
                    VALUES (?, ?, ?, ?, ?, 'SENT', ?, ?)
                    """.trimIndent(),
                    arrayOf<Any?>(topicId, title, author, coverUrl, magnetFileName, now, now),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    suspend fun updateHomeBookState(
        topicId: String,
        status: HomeBookStatus,
        remotePath: String? = null,
        remoteSizeBytes: Long? = null,
        remoteFilesCount: Int? = null,
        localPath: String? = null,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        writableDatabase.execSQL(
            """
            UPDATE home_books
            SET status = ?,
                remote_path = COALESCE(?, remote_path),
                remote_size_bytes = COALESCE(?, remote_size_bytes),
                remote_files_count = COALESCE(?, remote_files_count),
                local_path = COALESCE(?, local_path),
                updated_at = ?
            WHERE topic_id = ?
            """.trimIndent(),
            arrayOf<Any?>(status.name, remotePath, remoteSizeBytes, remoteFilesCount, localPath, now, topicId),
        )
    }

    suspend fun getHomeBooks(): List<HomeTrackedBook> = withContext(Dispatchers.IO) {
        val list = mutableListOf<HomeTrackedBook>()
        readableDatabase.rawQuery(
            """
            SELECT topic_id, title, author, cover_url, magnet_file_name, status,
                   remote_path, remote_size_bytes, remote_files_count, local_path, sent_at, updated_at
            FROM home_books
            ORDER BY updated_at DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val statusStr = c.getString(5)
                val status = runCatching { HomeBookStatus.valueOf(statusStr) }.getOrDefault(HomeBookStatus.SENT)
                list.add(
                    HomeTrackedBook(
                        topicId = c.getString(0),
                        title = c.getString(1),
                        author = c.getString(2),
                        coverModel = c.getString(3),
                        magnetFileName = c.getString(4),
                        status = status,
                        remotePath = c.getString(6),
                        remoteSizeBytes = c.getLong(7),
                        remoteFilesCount = c.getInt(8),
                        localPath = c.getString(9),
                        sentAtMs = c.getLong(10),
                        updatedAtMs = c.getLong(11),
                    ),
                )
            }
        }
        list
    }

    suspend fun deleteHomeBook(topicId: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("home_books", "topic_id = ?", arrayOf(topicId))
    }

    suspend fun saveSeederCheck(check: SavedSeederCheck) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            """
            INSERT OR REPLACE INTO live_seeder_checks(topic_id, seeders, leechers, source, checked_at_ms, has_error)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(
                check.topicId,
                check.seeders,
                check.leechers,
                check.source,
                check.checkedAtMs,
                if (check.hasError) 1 else 0,
            ),
        )
    }

    suspend fun getAllSeederChecks(): Map<String, SavedSeederCheck> = withContext(Dispatchers.IO) {
        val map = mutableMapOf<String, SavedSeederCheck>()
        readableDatabase.rawQuery(
            "SELECT topic_id, seeders, leechers, source, checked_at_ms, has_error FROM live_seeder_checks",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                map[id] = SavedSeederCheck(
                    topicId = id,
                    seeders = c.getInt(1),
                    leechers = c.getInt(2),
                    source = c.getString(3),
                    checkedAtMs = c.getLong(4),
                    hasError = c.getInt(5) != 0,
                )
            }
        }
        map
    }

    suspend fun saveRemoteServerCache(
        serverKey: String,
        books: List<RemoteServerBook>,
        cachedAtMs: Long,
    ) = withContext(Dispatchers.IO) {
        serverCacheStore.save(serverKey, books, cachedAtMs)
    }

    suspend fun getRemoteServerCache(serverKey: String): CachedServerLibrary? = withContext(Dispatchers.IO) {
        serverCacheStore.load(serverKey)
    }

    suspend fun clearRemoteServerCache(serverKey: String? = null) = withContext(Dispatchers.IO) {
        serverCacheStore.clear(serverKey)
    }

    suspend fun onLocalBookDeleted(bookId: String, folderPath: String) = withContext(Dispatchers.IO) {
        val deleted = writableDatabase.delete("book_progress", "book_id = ? OR folder_path = ?", arrayOf(bookId, folderPath))
        if (deleted > 0) _progressChanged.tryEmit(Unit)
        writableDatabase.execSQL(
            """
            UPDATE home_books
            SET local_path = NULL,
                status = CASE WHEN remote_path IS NOT NULL AND remote_path != '' THEN 'READY_ON_SERVER' ELSE status END,
                updated_at = ?
            WHERE local_path = ? OR topic_id = ?
            """.trimIndent(),
            arrayOf<Any?>(System.currentTimeMillis(), folderPath, bookId),
        )
        writableDatabase.execSQL(
            "UPDATE managed_torrent_tasks SET local_path = '' WHERE local_path = ? OR topic_id = ?",
            arrayOf<Any?>(folderPath, bookId),
        )
    }

    suspend fun onLocalBookMoved(oldFolderPath: String, newFolderPath: String) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE book_progress SET folder_path = ? WHERE folder_path = ?",
            arrayOf<Any?>(newFolderPath, oldFolderPath),
        )
        _progressChanged.tryEmit(Unit)
        writableDatabase.execSQL(
            "UPDATE home_books SET local_path = ?, updated_at = ? WHERE local_path = ?",
            arrayOf<Any?>(newFolderPath, System.currentTimeMillis(), oldFolderPath),
        )
        writableDatabase.execSQL(
            "UPDATE managed_torrent_tasks SET local_path = ? WHERE local_path = ?",
            arrayOf<Any?>(newFolderPath, oldFolderPath),
        )
    }

    suspend fun updateManagedTaskLocalPath(topicId: String, localPath: String) = withContext(Dispatchers.IO) {
        if (topicId.isBlank()) return@withContext
        writableDatabase.execSQL(
            "UPDATE managed_torrent_tasks SET local_path = ?, updated_at_ms = ? WHERE topic_id = ?",
            arrayOf<Any?>(localPath, System.currentTimeMillis(), topicId),
        )
    }

    suspend fun upsertManagedTask(record: ManagedTorrentTaskRecord) = withContext(Dispatchers.IO) {
        val encodedFiles = dbJson.encodeToString(record.files)
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (rowExists(db, "managed_torrent_tasks", "task_uid", record.taskUid)) {
                db.execSQL(
                    """
                    UPDATE managed_torrent_tasks SET
                        remote_task_id = CASE WHEN ? != '' THEN ? ELSE remote_task_id END,
                        info_hash = CASE WHEN ? != '' THEN ? ELSE info_hash END,
                        content_path = CASE WHEN ? != '' THEN ? ELSE content_path END,
                        smb_relative_path = CASE WHEN ? != '' THEN ? ELSE smb_relative_path END,
                        files_json = CASE WHEN ? != '[]' THEN ? ELSE files_json END,
                        total_bytes = CASE WHEN ? > 0 THEN ? ELSE total_bytes END,
                        downloaded_bytes = ?,
                        progress = ?,
                        download_speed = ?,
                        upload_speed = ?,
                        num_seeds = ?,
                        num_peers = ?,
                        status = ?,
                        is_dispatched = ?,
                        error_message = ?,
                        completed_at_ms = CASE WHEN ? > 0 THEN ? ELSE completed_at_ms END,
                        updated_at_ms = ?,
                        local_path = CASE WHEN ? != '' THEN ? ELSE local_path END
                    WHERE task_uid = ?
                    """.trimIndent(),
                    arrayOf<Any?>(
                        record.remoteTaskId,
                        record.remoteTaskId,
                        record.infoHash.lowercase(),
                        record.infoHash.lowercase(),
                        record.contentPath,
                        record.contentPath,
                        record.smbRelativePath,
                        record.smbRelativePath,
                        encodedFiles,
                        encodedFiles,
                        record.totalBytes,
                        record.totalBytes,
                        record.downloadedBytes,
                        record.progress.toDouble(),
                        record.downloadSpeedBps,
                        record.uploadSpeedBps,
                        record.numSeeds,
                        record.numPeers,
                        record.status.name,
                        if (record.isDispatched) 1 else 0,
                        record.errorMessage,
                        record.completedAtMs,
                        record.completedAtMs,
                        record.updatedAtMs,
                        record.localPath,
                        record.localPath,
                        record.taskUid,
                    ),
                )
            } else {
                db.execSQL(
                    """
                    INSERT INTO managed_torrent_tasks(
                        task_uid, topic_id, server_id, client_type, remote_task_id, info_hash,
                        title, author, genre, book_type, cover_url, magnet_url,
                        template_id, relative_path, target_save_path, content_path, smb_relative_path,
                        files_json, total_bytes, downloaded_bytes, progress, download_speed, upload_speed,
                        num_seeds, num_peers, status, is_dispatched, error_message,
                        created_at_ms, completed_at_ms, updated_at_ms, local_path
                    )
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    arrayOf<Any?>(
                        record.taskUid,
                        record.topicId,
                        record.serverId,
                        record.clientType.name,
                        record.remoteTaskId,
                        record.infoHash.lowercase(),
                        record.title,
                        record.author,
                        record.genre,
                        record.bookType.name,
                        record.coverUrl,
                        record.magnetUrl,
                        record.templateId,
                        record.relativePath,
                        record.targetSavePath,
                        record.contentPath,
                        record.smbRelativePath,
                        encodedFiles,
                        record.totalBytes,
                        record.downloadedBytes,
                        record.progress.toDouble(),
                        record.downloadSpeedBps,
                        record.uploadSpeedBps,
                        record.numSeeds,
                        record.numPeers,
                        record.status.name,
                        if (record.isDispatched) 1 else 0,
                        record.errorMessage,
                        record.createdAtMs,
                        record.completedAtMs,
                        record.updatedAtMs,
                        record.localPath,
                    ),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    suspend fun getManagedTasks(): List<ManagedTorrentTaskRecord> = withContext(Dispatchers.IO) {
        val out = mutableListOf<ManagedTorrentTaskRecord>()
        readableDatabase.rawQuery(
            """
            SELECT task_uid, topic_id, server_id, client_type, remote_task_id, info_hash,
                   title, author, genre, book_type, cover_url, magnet_url,
                   template_id, relative_path, target_save_path, content_path, smb_relative_path,
                   files_json, total_bytes, downloaded_bytes, progress, download_speed, upload_speed,
                   num_seeds, num_peers, status, is_dispatched, error_message,
                   created_at_ms, completed_at_ms, updated_at_ms, local_path
            FROM managed_torrent_tasks
            ORDER BY created_at_ms DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val clientType = runCatching { TorrentClientType.valueOf(c.getString(3)) }
                    .getOrDefault(TorrentClientType.QBITTORRENT)
                val bookType = runCatching { BookMediaType.valueOf(c.getString(9)) }
                    .getOrDefault(BookMediaType.AUDIOBOOK)
                val status = runCatching { ManagedTaskStatus.valueOf(c.getString(25)) }
                    .getOrDefault(ManagedTaskStatus.QUEUED)
                val files = runCatching {
                    dbJson.decodeFromString<List<ManagedRemoteFile>>(c.getString(17))
                }.getOrDefault(emptyList())

                out += ManagedTorrentTaskRecord(
                    taskUid = c.getString(0),
                    topicId = c.getString(1),
                    serverId = c.getString(2),
                    clientType = clientType,
                    remoteTaskId = c.getString(4),
                    infoHash = c.getString(5),
                    title = c.getString(6),
                    author = c.getString(7),
                    genre = c.getString(8),
                    bookType = bookType,
                    coverUrl = c.getString(10),
                    magnetUrl = c.getString(11),
                    templateId = c.getString(12),
                    relativePath = c.getString(13),
                    targetSavePath = c.getString(14),
                    contentPath = c.getString(15),
                    smbRelativePath = c.getString(16),
                    files = files,
                    totalBytes = c.getLong(18),
                    downloadedBytes = c.getLong(19),
                    progress = c.getDouble(20).toFloat(),
                    downloadSpeedBps = c.getLong(21),
                    uploadSpeedBps = c.getLong(22),
                    numSeeds = c.getInt(23),
                    numPeers = c.getInt(24),
                    status = status,
                    isDispatched = c.getInt(26) == 1,
                    errorMessage = c.getString(27),
                    createdAtMs = c.getLong(28),
                    completedAtMs = c.getLong(29),
                    updatedAtMs = c.getLong(30),
                    localPath = c.getString(31).orEmpty(),
                )
            }
        }
        out
    }

    suspend fun deleteManagedTask(taskUid: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("managed_torrent_tasks", "task_uid = ?", arrayOf(taskUid))
    }

    /**
     * Removes accidental duplicate managed_torrent_tasks rows for the same (server_id, topic_id/info_hash),
     * preferring the canonical record without `[topicId]` suffix and then the most recently updated one.
     */
    suspend fun deduplicateManagedTasks(): Int = withContext(Dispatchers.IO) {
        val all = getManagedTasks()
        if (all.size <= 1) return@withContext 0
        val deleteUids = HashSet<String>()
        val byServerTopic = all
            .filter { it.topicId.isNotBlank() && !it.topicId.startsWith("local_") }
            .groupBy { "${it.serverId}|topic|${it.topicId}" }
        for ((_, group) in byServerTopic) {
            if (group.size <= 1) continue
            val winner = group.sortedWith(
                compareBy<ManagedTorrentTaskRecord> {
                    it.relativePath.endsWith("[${it.topicId}]")
                }.thenByDescending { it.updatedAtMs }
                    .thenByDescending { it.createdAtMs },
            ).first()
            group.filter { it.taskUid != winner.taskUid }.forEach { deleteUids.add(it.taskUid) }
        }
        val remaining = all.filter { it.taskUid !in deleteUids }
        val byServerHash = remaining
            .filter { it.infoHash.isNotBlank() }
            .groupBy { "${it.serverId}|hash|${it.infoHash.lowercase()}" }
        for ((_, group) in byServerHash) {
            if (group.size <= 1) continue
            val winner = group.maxByOrNull { it.updatedAtMs } ?: continue
            group.filter { it.taskUid != winner.taskUid }.forEach { deleteUids.add(it.taskUid) }
        }
        if (deleteUids.isEmpty()) return@withContext 0
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (uid in deleteUids) {
                db.delete("managed_torrent_tasks", "task_uid = ?", arrayOf(uid))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        deleteUids.size
    }

    suspend fun getAllBookRatings(): List<BookRatingRecord> = withContext(Dispatchers.IO) {
        val out = mutableListOf<BookRatingRecord>()
        readableDatabase.rawQuery(
            """
            SELECT rating_key, topic_id, rating, title, author, performer, genres, series,
                   release_year, duration, cover_path, listened_at, rated_at, updated_at
            FROM book_ratings
            ORDER BY updated_at DESC
            """.trimIndent(),
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out += BookRatingRecord(
                    ratingKey = c.getString(0),
                    topicId = c.getString(1)?.takeIf { it.isNotBlank() },
                    rating = c.getInt(2).coerceIn(1, 5),
                    title = c.getString(3).orEmpty(),
                    author = c.getString(4).orEmpty(),
                    performer = c.getString(5).orEmpty(),
                    genres = c.getString(6).orEmpty(),
                    series = c.getString(7).orEmpty(),
                    releaseYear = c.getString(8).orEmpty(),
                    duration = c.getString(9).orEmpty(),
                    coverPath = c.getString(10)?.takeIf { it.isNotBlank() },
                    listenedAtMs = c.getLong(11),
                    ratedAtMs = c.getLong(12),
                    updatedAtMs = c.getLong(13),
                )
            }
        }
        out
    }

    suspend fun upsertBookRating(record: BookRatingRecord) = withContext(Dispatchers.IO) {
        val clampedRating = record.rating.coerceIn(1, 5)
        val cleanTopic = BookRatingResolver.canonicalTopicId(record.topicId)
        val canonicalKey = BookRatingResolver.buildKey(cleanTopic, record.author, record.title)
        val nowMs = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            var inheritedRatedAt = record.ratedAtMs
            var inheritedListenedAt = record.listenedAtMs
            if (cleanTopic != null) {
                val legacyMetaKey = BookRatingResolver.metaKey(record.author, record.title)
                if (legacyMetaKey != canonicalKey) {
                    db.rawQuery(
                        "SELECT listened_at, rated_at FROM book_ratings WHERE rating_key = ? LIMIT 1",
                        arrayOf(legacyMetaKey),
                    ).use { c ->
                        if (c.moveToFirst()) {
                            if (inheritedListenedAt <= 0L) inheritedListenedAt = c.getLong(0)
                            if (inheritedRatedAt <= 0L) inheritedRatedAt = c.getLong(1)
                        }
                    }
                    db.delete("book_ratings", "rating_key = ?", arrayOf(legacyMetaKey))
                }
            }
            val effectiveRatedAt = inheritedRatedAt.takeIf { it > 0L } ?: nowMs
            val effectiveUpdatedAt = record.updatedAtMs.takeIf { it > 0L } ?: nowMs
            upsertBookRatingLocked(
                db = db,
                record = record.copy(
                    ratingKey = canonicalKey,
                    topicId = cleanTopic,
                    rating = clampedRating,
                    listenedAtMs = inheritedListenedAt.coerceAtLeast(0L),
                    ratedAtMs = effectiveRatedAt,
                    updatedAtMs = effectiveUpdatedAt,
                ),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _ratingsChanged.tryEmit(Unit)
    }

    private fun upsertBookRatingLocked(db: SQLiteDatabase, record: BookRatingRecord) {
        if (rowExists(db, "book_ratings", "rating_key", record.ratingKey)) {
            db.execSQL(
                """
                UPDATE book_ratings SET
                    topic_id = COALESCE(?, topic_id),
                    rating = ?,
                    title = CASE WHEN ? != '' THEN ? ELSE title END,
                    author = CASE WHEN ? != '' THEN ? ELSE author END,
                    performer = CASE WHEN ? != '' THEN ? ELSE performer END,
                    genres = CASE WHEN ? != '' THEN ? ELSE genres END,
                    series = CASE WHEN ? != '' THEN ? ELSE series END,
                    release_year = CASE WHEN ? != '' THEN ? ELSE release_year END,
                    duration = CASE WHEN ? != '' THEN ? ELSE duration END,
                    cover_path = COALESCE(?, cover_path),
                    listened_at = ?,
                    rated_at = CASE WHEN rated_at > 0 THEN rated_at ELSE ? END,
                    updated_at = ?
                WHERE rating_key = ?
                """.trimIndent(),
                arrayOf<Any?>(
                    record.topicId,
                    record.rating.coerceIn(1, 5),
                    record.title,
                    record.title,
                    record.author,
                    record.author,
                    record.performer,
                    record.performer,
                    record.genres,
                    record.genres,
                    record.series,
                    record.series,
                    record.releaseYear,
                    record.releaseYear,
                    record.duration,
                    record.duration,
                    record.coverPath,
                    record.listenedAtMs.coerceAtLeast(0L),
                    record.ratedAtMs.coerceAtLeast(0L),
                    record.updatedAtMs.coerceAtLeast(0L),
                    record.ratingKey,
                ),
            )
        } else {
            db.execSQL(
                """
                INSERT INTO book_ratings(
                    rating_key, topic_id, rating, title, author, performer, genres, series,
                    release_year, duration, cover_path, listened_at, rated_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                arrayOf<Any?>(
                    record.ratingKey,
                    record.topicId,
                    record.rating.coerceIn(1, 5),
                    record.title,
                    record.author,
                    record.performer,
                    record.genres,
                    record.series,
                    record.releaseYear,
                    record.duration,
                    record.coverPath,
                    record.listenedAtMs.coerceAtLeast(0L),
                    record.ratedAtMs.coerceAtLeast(0L),
                    record.updatedAtMs.coerceAtLeast(0L),
                ),
            )
        }
    }

    suspend fun deleteBookRating(ratingKey: String) = withContext(Dispatchers.IO) {
        if (ratingKey.isBlank()) return@withContext
        writableDatabase.delete("book_ratings", "rating_key = ?", arrayOf(ratingKey))
        _ratingsChanged.tryEmit(Unit)
    }

    suspend fun clearAllBookRatings() = withContext(Dispatchers.IO) {
        writableDatabase.delete("book_ratings", null, null)
        _ratingsChanged.tryEmit(Unit)
    }

    suspend fun updateListenedAtIfRated(
        topicId: String?,
        author: String,
        title: String,
        listenedAtMs: Long,
    ) = withContext(Dispatchers.IO) {
        if (listenedAtMs <= 0L) return@withContext
        val cleanTopic = BookRatingResolver.canonicalTopicId(topicId)
        val key = BookRatingResolver.buildKey(cleanTopic, author, title)
        val db = writableDatabase
        val updatedRows = if (cleanTopic != null) {
            val stmt = db.compileStatement(
                "UPDATE book_ratings SET listened_at = ?, updated_at = ? WHERE (rating_key = ? OR topic_id = ?) AND listened_at <= 0",
            )
            stmt.bindLong(1, listenedAtMs)
            stmt.bindLong(2, listenedAtMs)
            stmt.bindString(3, key)
            stmt.bindString(4, cleanTopic)
            stmt.executeUpdateDelete()
        } else {
            val stmt = db.compileStatement(
                "UPDATE book_ratings SET listened_at = ?, updated_at = ? WHERE rating_key = ? AND listened_at <= 0",
            )
            stmt.bindLong(1, listenedAtMs)
            stmt.bindLong(2, listenedAtMs)
            stmt.bindString(3, key)
            stmt.executeUpdateDelete()
        }
        if (updatedRows > 0) {
            _ratingsChanged.tryEmit(Unit)
        }
    }

    suspend fun importBookRatings(imported: List<BookRatingRecord>): Int = withContext(Dispatchers.IO) {
        if (imported.isEmpty()) return@withContext 0
        val existingByKey = getAllBookRatings().associateBy { it.ratingKey }
        val db = writableDatabase
        var applied = 0
        db.beginTransaction()
        try {
            for (raw in imported) {
                if (raw.title.isBlank() || raw.rating !in 1..5) continue
                val cleanTopic = BookRatingResolver.canonicalTopicId(raw.topicId)
                val canonicalKey = BookRatingResolver.buildKey(cleanTopic, raw.author, raw.title)
                val current = existingByKey[canonicalKey]
                if (current == null || raw.updatedAtMs >= current.updatedAtMs) {
                    val nowMs = System.currentTimeMillis()
                    upsertBookRatingLocked(
                        db = db,
                        record = raw.copy(
                            ratingKey = canonicalKey,
                            topicId = cleanTopic,
                            rating = raw.rating.coerceIn(1, 5),
                            listenedAtMs = if (raw.listenedAtMs > 0L) raw.listenedAtMs else (current?.listenedAtMs ?: 0L),
                            ratedAtMs = raw.ratedAtMs.takeIf { it > 0L } ?: current?.ratedAtMs ?: nowMs,
                            updatedAtMs = raw.updatedAtMs.takeIf { it > 0L } ?: nowMs,
                        ),
                    )
                    applied++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (applied > 0) {
            _ratingsChanged.tryEmit(Unit)
        }
        applied
    }
}
