package com.rubooks.app.data.library

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.RemoteServerBook
import kotlinx.coroutines.Dispatchers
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

data class SavedTorrentRecord(
    val infoHash: String,
    val topicId: String?,
    val title: String,
    val author: String,
    val coverUrl: String?,
    val magnetUrl: String,
    val savePath: String,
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

@Serializable
private data class RemoteServerCachePayload(
    val serverKey: String,
    val cachedAtMs: Long,
    val books: List<RemoteServerBook>,
)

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
        val payload = RemoteServerCachePayload(serverKey = serverKey, cachedAtMs = cachedAtMs, books = books)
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

class UserDatabase(context: Context) : SQLiteOpenHelper(context, "rubooks_user.db", null, 6) {
    private val serverCacheStore = RemoteServerCacheStore(
        File(context.applicationContext.filesDir, "remote_server_cache"),
    )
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 6) {
            runCatching { db.execSQL("DROP TABLE IF EXISTS remote_server_cache") }
        }
        onCreate(db)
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
    ) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            """
            INSERT INTO book_progress(
                book_id, title, author, folder_path, cover_path,
                last_chapter_index, last_position_ms, total_chapters, updated_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(book_id) DO UPDATE SET
                title = excluded.title,
                author = excluded.author,
                folder_path = excluded.folder_path,
                cover_path = COALESCE(excluded.cover_path, book_progress.cover_path),
                last_chapter_index = excluded.last_chapter_index,
                last_position_ms = excluded.last_position_ms,
                total_chapters = excluded.total_chapters,
                updated_at = excluded.updated_at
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
                System.currentTimeMillis(),
            ),
        )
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
        writableDatabase.execSQL(
            """
            INSERT INTO saved_torrents(info_hash, topic_id, title, author, cover_url, magnet_url, save_path, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(info_hash) DO UPDATE SET
                topic_id = COALESCE(excluded.topic_id, saved_torrents.topic_id),
                title = excluded.title,
                author = excluded.author,
                cover_url = COALESCE(excluded.cover_url, saved_torrents.cover_url),
                magnet_url = excluded.magnet_url,
                save_path = excluded.save_path
            """.trimIndent(),
            arrayOf<Any?>(
                record.infoHash,
                record.topicId,
                record.title,
                record.author,
                record.coverUrl,
                record.magnetUrl,
                record.savePath,
                System.currentTimeMillis(),
            ),
        )
    }

    suspend fun deleteTorrent(infoHash: String) = withContext(Dispatchers.IO) {
        writableDatabase.delete("saved_torrents", "info_hash = ?", arrayOf(infoHash))
    }

    suspend fun getSavedTorrents(): List<SavedTorrentRecord> = withContext(Dispatchers.IO) {
        val list = mutableListOf<SavedTorrentRecord>()
        readableDatabase.rawQuery(
            "SELECT info_hash, topic_id, title, author, cover_url, magnet_url, save_path FROM saved_torrents ORDER BY created_at DESC",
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
        writableDatabase.execSQL(
            """
            INSERT INTO home_books(
                topic_id, title, author, cover_url, magnet_file_name, status, sent_at, updated_at
            )
            VALUES (?, ?, ?, ?, ?, 'SENT', ?, ?)
            ON CONFLICT(topic_id) DO UPDATE SET
                title = excluded.title,
                author = excluded.author,
                cover_url = COALESCE(excluded.cover_url, home_books.cover_url),
                magnet_file_name = excluded.magnet_file_name,
                status = CASE
                    WHEN home_books.status = 'COPIED_TO_PHONE' THEN 'COPIED_TO_PHONE'
                    WHEN home_books.status = 'READY_ON_SERVER' THEN 'READY_ON_SERVER'
                    ELSE 'SENT'
                END,
                sent_at = excluded.sent_at,
                updated_at = excluded.updated_at
            """.trimIndent(),
            arrayOf<Any?>(topicId, title, author, coverUrl, magnetFileName, now, now),
        )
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
            INSERT INTO live_seeder_checks(topic_id, seeders, leechers, source, checked_at_ms, has_error)
            VALUES (?, ?, ?, ?, ?, ?)
            ON CONFLICT(topic_id) DO UPDATE SET
                seeders = excluded.seeders,
                leechers = excluded.leechers,
                source = excluded.source,
                checked_at_ms = excluded.checked_at_ms,
                has_error = excluded.has_error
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
        writableDatabase.delete("book_progress", "book_id = ? OR folder_path = ?", arrayOf(bookId, folderPath))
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
    }

    suspend fun onLocalBookMoved(oldFolderPath: String, newFolderPath: String) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(
            "UPDATE book_progress SET folder_path = ? WHERE folder_path = ?",
            arrayOf<Any?>(newFolderPath, oldFolderPath),
        )
        writableDatabase.execSQL(
            "UPDATE home_books SET local_path = ?, updated_at = ? WHERE local_path = ?",
            arrayOf<Any?>(newFolderPath, System.currentTimeMillis(), oldFolderPath),
        )
    }
}
