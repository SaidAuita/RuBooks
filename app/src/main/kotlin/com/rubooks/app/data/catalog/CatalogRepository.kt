package com.rubooks.app.data.catalog

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogSearchResult
import com.rubooks.app.data.model.CatalogSearchScope
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.SoftReference
import java.util.concurrent.ConcurrentHashMap

data class CatalogRawFields(
    val topicId: String,
    val rawTitle: String,
    val rawDescription: String,
    val registered: String,
    val genres: String,
    val series: String,
    val performer: String,
    val audioCodec: String,
)

class CatalogRepository(private val context: Context) {
    private val dbMutex = Mutex()
    private val folderIndexMutex = Mutex()
    private val coversMutex = Any()
    private var db: SQLiteDatabase? = null
    private var coversDb: SQLiteDatabase? = null
    private var activeDbFile: File? = null
    private var activeCoversDbFile: File? = null
    private var hasDetailsTable: Boolean = false
    private var hasMetaTable: Boolean = false
    private var lastError: String? = null
    @Volatile
    private var coversDbIds: Set<String> = emptySet()
    @Volatile
    private var folderMatchIndexRef: SoftReference<FolderMatchIndex>? = null
    private val folderMatchCache = ConcurrentHashMap<String, CachedFolderMatch>()

    private data class FolderIndexRow(
        val topicId: String,
        val title: String,
        val author: String,
        val seeders: Int,
    )

    private class FolderMatchIndex(
        val rows: List<FolderIndexRow>,
        val postings: Map<String, IntArray>,
    )

    private class CachedFolderMatch(val book: CatalogBook?)

    private fun invalidateFolderMatchCache() {
        folderMatchIndexRef = null
        folderMatchCache.clear()
    }

    private val coverExtensions = listOf("webp", "jpg", "jpeg", "png", "gif")

    fun catalogDir(): File = File(context.filesDir, "catalog").apply { mkdirs() }

    fun findCoverDirs(): List<File> {
        val candidates = buildList {
            add(File(context.filesDir, "catalog/covers"))
            context.getExternalFilesDir(null)?.let { add(File(it, "catalog/covers")) }
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RuBooks/covers"))
        }
        return candidates.filter { it.exists() && it.isDirectory }.distinctBy { it.absolutePath }
    }

    private fun discoverCoversDbFile(): File? {
        val candidates = buildList {
            add(File(context.filesDir, "catalog/covers.db"))
            context.getExternalFilesDir(null)?.let { add(File(it, "catalog/covers.db")) }
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RuBooks/covers.db"))
        }
        return candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0 && it.canRead() }
    }

    private fun ensureCoversOpenLocked(): SQLiteDatabase? = synchronized(coversMutex) {
        val current = coversDb
        if (current != null && current.isOpen) return current
        val file = discoverCoversDbFile() ?: return null
        return try {
            val opened = SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            if (!checkTableExists(opened, "covers")) {
                opened.close()
                return null
            }
            val idSet = HashSet<String>(32_000)
            opened.rawQuery("SELECT topic_id FROM covers", null).use { c ->
                while (c.moveToNext()) {
                    idSet.add(c.getString(0))
                }
            }
            coversDbIds = idSet
            activeCoversDbFile = file
            coversDb = opened
            opened
        } catch (e: Exception) {
            Log.e("RuBooksCatalog", "Failed to open covers DB at ${file.absolutePath}", e)
            null
        }
    }

    fun getCoverBytes(topicId: String): ByteArray? = synchronized(coversMutex) {
        val database = ensureCoversOpenLocked() ?: return null
        return runCatching {
            database.rawQuery(
                "SELECT webp FROM covers WHERE topic_id = ? LIMIT 1",
                arrayOf(topicId),
            ).use { c ->
                if (c.moveToFirst()) c.getBlob(0) else null
            }
        }.getOrNull()
    }

    fun hasCoversDbEntry(topicId: String): Boolean = coversDbIds.contains(topicId)

    fun resolveLocalCoverModel(topicId: String): Any? {
        resolveLocalCover(topicId)?.let { return it }
        if (hasCoversDbEntry(topicId)) return com.rubooks.app.data.model.CoversDbKey(topicId)
        return null
    }

    fun saveCoverJpgToBookFolder(topicId: String?, destDir: File): File? {
        val cleanId = topicId?.trim().orEmpty()
        if (cleanId.isEmpty()) return null
        if (AudioFileFormats.findFolderCover(destDir) != null) return null
        val bytes = resolveLocalCover(cleanId)?.takeIf { it.length() > 0L }?.let { file ->
            runCatching { file.readBytes() }.getOrNull()
        } ?: getCoverBytes(cleanId) ?: return null
        return writeCoverJpgBytesToFolder(bytes, destDir)
    }

    fun resolveLocalCover(topicId: String): File? {
        val cleanId = topicId.trim()
        if (cleanId.isEmpty()) return null
        for (dir in findCoverDirs()) {
            for (ext in coverExtensions) {
                val f = File(dir, "$cleanId.$ext")
                if (f.exists() && f.isFile && f.length() > 0) {
                    return f
                }
            }
        }
        return null
    }

    private fun discoverDatabaseFile(): File? {
        val candidates = buildList {
            add(File(context.filesDir, "catalog/rubooks_catalog.db"))
            context.getExternalFilesDir(null)?.let { add(File(it, "catalog/rubooks_catalog.db")) }
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RuBooks/rubooks_catalog.db"))
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RuBooks/jabook_catalog_portable.db"))
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RuBooks/jabook_cached_topics.db"))
        }
        return candidates.firstOrNull { it.exists() && it.isFile && it.length() > 0 && it.canRead() }
    }

    private fun ensureOpenLocked(): SQLiteDatabase? {
        ensureCoversOpenLocked()
        val current = db
        if (current != null && current.isOpen) {
            return current
        }
        val file = discoverDatabaseFile()
        if (file == null) {
            lastError = "Файл rubooks_catalog.db не найден"
            return null
        }
        return try {
            val opened = SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            hasDetailsTable = checkTableExists(opened, "topic_details")
            hasMetaTable = checkTableExists(opened, "catalog_meta")
            activeDbFile = file
            lastError = null
            db = opened
            opened
        } catch (e: Exception) {
            Log.e("RuBooksCatalog", "Failed to open DB at ${file.absolutePath}", e)
            lastError = "${file.name}: ${e.message}"
            null
        }
    }

    private fun checkTableExists(database: SQLiteDatabase, tableName: String): Boolean {
        return database.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(tableName),
        ).use { cursor -> cursor.moveToFirst() }
    }

    suspend fun reload() = withContext(Dispatchers.IO) {
        invalidateFolderMatchCache()
        dbMutex.withLock {
            runCatching { db?.close() }
            db = null
            activeDbFile = null
            synchronized(coversMutex) {
                runCatching { coversDb?.close() }
                coversDb = null
                activeCoversDbFile = null
                coversDbIds = emptySet()
            }
            ensureOpenLocked()
        }
    }

    suspend fun importDatabaseFromUri(uri: Uri): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val targetDir = catalogDir()
            val tempFile = File(targetDir, "rubooks_catalog.tmp.db")
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: error("Не удалось открыть выбранный файл")

            installCatalogDbFile(tempFile).getOrThrow()
        }
    }

    suspend fun importCoversDbFromUri(uri: Uri): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val targetDir = catalogDir()
            val tempFile = File(targetDir, "covers.tmp.db")
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            } ?: error("Не удалось открыть файл обложек")

            installCoversDbFile(tempFile).getOrThrow()
        }
    }

    suspend fun installCatalogDbFile(tempFile: File): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val testDb = SQLiteDatabase.openDatabase(
                tempFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            val valid = try {
                checkTableExists(testDb, "cached_topics")
            } finally {
                testDb.close()
            }
            require(valid) { "В файле нет таблицы cached_topics" }

            val destFile = File(catalogDir(), "rubooks_catalog.db")
            invalidateFolderMatchCache()
            dbMutex.withLock {
                runCatching { db?.close() }
                db = null
                if (destFile.exists()) destFile.delete()
                check(tempFile.renameTo(destFile)) { "Не удалось сохранить файл базы" }
                ensureOpenLocked()
            }
            getStats()
        }.onFailure { runCatching { tempFile.delete() } }
    }

    suspend fun installCoversDbFile(tempFile: File): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val testDb = SQLiteDatabase.openDatabase(
                tempFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            val valid = try {
                checkTableExists(testDb, "covers")
            } finally {
                testDb.close()
            }
            require(valid) { "В файле нет таблицы covers" }

            val destFile = File(catalogDir(), "covers.db")
            synchronized(coversMutex) {
                runCatching { coversDb?.close() }
                coversDb = null
                coversDbIds = emptySet()
                if (destFile.exists()) destFile.delete()
                check(tempFile.renameTo(destFile)) { "Не удалось сохранить covers.db" }
                ensureCoversOpenLocked()
            }
            getStats()
        }.onFailure { runCatching { tempFile.delete() } }
    }

    suspend fun deleteCoversDb(): CatalogStats = withContext(Dispatchers.IO) {
        synchronized(coversMutex) {
            runCatching { coversDb?.close() }
            coversDb = null
            coversDbIds = emptySet()
            activeCoversDbFile?.let { runCatching { it.delete() } }
            val internal = File(catalogDir(), "covers.db")
            if (internal.exists()) runCatching { internal.delete() }
            activeCoversDbFile = null
        }
        getStats()
    }

    suspend fun getStats(): CatalogStats = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val database = ensureOpenLocked()
            val coverDirs = findCoverDirs()
            val localCovers = coverDirs.firstOrNull()?.listFiles()?.count { it.isFile } ?: 0
            val coversInDb = coversDbIds.size
            if (database == null) {
                return@withContext CatalogStats(
                    coversDirPath = coverDirs.firstOrNull()?.absolutePath,
                    coversDbPath = activeCoversDbFile?.absolutePath,
                    localCoversCount = localCovers,
                    coversDbCount = coversInDb,
                    lastError = lastError,
                )
            }
            val total = database.rawQuery("SELECT COUNT(*) FROM cached_topics", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
            val withMagnet = database.rawQuery(
                "SELECT COUNT(*) FROM cached_topics WHERE magnet_url IS NOT NULL AND magnet_url != ''",
                null,
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            val withCoverUrl = database.rawQuery(
                "SELECT COUNT(*) FROM cached_topics WHERE cover_url IS NOT NULL AND cover_url != ''",
                null,
            ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            val builtAt = if (hasMetaTable) {
                runCatching {
                    database.rawQuery("SELECT value FROM catalog_meta WHERE key='built_at' LIMIT 1", null).use { c ->
                        if (c.moveToFirst()) c.getString(0) else ""
                    }
                }.getOrDefault("")
            } else {
                ""
            }
            val categories = mutableListOf<String>()
            database.rawQuery(
                "SELECT DISTINCT category FROM cached_topics WHERE category != '' ORDER BY category ASC",
                null,
            ).use { c ->
                while (c.moveToNext()) {
                    categories.add(c.getString(0))
                }
            }

            CatalogStats(
                dbPath = activeDbFile?.absolutePath,
                coversDirPath = coverDirs.firstOrNull()?.absolutePath,
                coversDbPath = activeCoversDbFile?.absolutePath,
                totalBooks = total,
                withMagnet = withMagnet,
                withCoverUrl = withCoverUrl,
                localCoversCount = localCovers,
                coversDbCount = coversInDb,
                builtAt = builtAt,
                categories = categories,
            )
        }
    }

    suspend fun searchBooks(
        query: String,
        category: String? = null,
        onlyWithMagnet: Boolean = false,
        onlyWithCover: Boolean = false,
        sortOrder: SortOrder = SortOrder.SEEDERS,
        sortAscending: Boolean = false,
        searchScope: CatalogSearchScope = CatalogSearchScope.ALL,
        limit: Int = 80,
        offset: Int = 0,
        knownTotalCount: Int? = null,
    ): CatalogSearchResult = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext CatalogSearchResult(emptyList(), 0)
            val whereClauses = mutableListOf<String>()
            val args = mutableListOf<String>()

            val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            for (token in tokens) {
                val pattern = buildCaseInsensitiveGlobPattern(token)
                if (hasDetailsTable) {
                    when (searchScope) {
                        CatalogSearchScope.ALL -> {
                            whereClauses.add("(c.title GLOB ? OR c.author GLOB ? OR COALESCE(d.performer, '') GLOB ? OR COALESCE(d.series, '') GLOB ? OR COALESCE(d.raw_title, '') GLOB ?)")
                            repeat(5) { args.add(pattern) }
                        }
                        CatalogSearchScope.PERFORMER -> {
                            whereClauses.add("COALESCE(d.performer, '') GLOB ?")
                            args.add(pattern)
                        }
                        CatalogSearchScope.AUTHOR -> {
                            whereClauses.add("c.author GLOB ?")
                            args.add(pattern)
                        }
                        CatalogSearchScope.TITLE -> {
                            whereClauses.add("c.title GLOB ?")
                            args.add(pattern)
                        }
                    }
                } else {
                    when (searchScope) {
                        CatalogSearchScope.AUTHOR -> {
                            whereClauses.add("c.author GLOB ?")
                            args.add(pattern)
                        }
                        CatalogSearchScope.TITLE -> {
                            whereClauses.add("c.title GLOB ?")
                            args.add(pattern)
                        }
                        CatalogSearchScope.ALL,
                        CatalogSearchScope.PERFORMER,
                        -> {
                            whereClauses.add("(c.title GLOB ? OR c.author GLOB ?)")
                            args.add(pattern)
                            args.add(pattern)
                        }
                    }
                }
            }

            if (!category.isNullOrBlank()) {
                whereClauses.add("c.category = ?")
                args.add(category)
            }
            if (onlyWithMagnet) {
                whereClauses.add("c.magnet_url IS NOT NULL AND c.magnet_url != ''")
            }
            if (onlyWithCover) {
                whereClauses.add("c.cover_url IS NOT NULL AND c.cover_url != ''")
            }

            val whereSql = if (whereClauses.isEmpty()) "1=1" else whereClauses.joinToString(" AND ")
            val orderSql = buildOrderSql(sortOrder, sortAscending, hasDetailsTable)

            val needDetailsJoinForCount = hasDetailsTable && tokens.isNotEmpty() &&
                (searchScope == CatalogSearchScope.ALL || searchScope == CatalogSearchScope.PERFORMER)
            val totalCount = knownTotalCount ?: run {
                val countSql = if (needDetailsJoinForCount) {
                    """
                    SELECT COUNT(*)
                    FROM cached_topics c
                    LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                    WHERE $whereSql
                    """.trimIndent()
                } else {
                    "SELECT COUNT(*) FROM cached_topics c WHERE $whereSql"
                }
                database.rawQuery(countSql, args.toTypedArray()).use { c ->
                    if (c.moveToFirst()) c.getInt(0) else 0
                }
            }

            val sql = if (hasDetailsTable) {
                """
                SELECT c.topic_id, c.title, c.author, c.category, c.size, c.seeders, c.leechers,
                       c.magnet_url, c.torrent_url, c.cover_url,
                       COALESCE(d.performer, ''), COALESCE(d.series, ''), COALESCE(d.genres, ''),
                       COALESCE(d.duration, ''), COALESCE(d.bitrate, ''), COALESCE(d.audio_codec, ''),
                       COALESCE(d.description, ''), d.downloads, COALESCE(d.registered, ''),
                       COALESCE(d.raw_title, '')
                FROM cached_topics c
                LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                WHERE $whereSql
                ORDER BY $orderSql
                LIMIT $limit OFFSET $offset
                """.trimIndent()
            } else {
                """
                SELECT c.topic_id, c.title, c.author, c.category, c.size, c.seeders, c.leechers,
                       c.magnet_url, c.torrent_url, c.cover_url,
                       '', '', '', '', '', '', '', NULL, '', ''
                FROM cached_topics c
                WHERE $whereSql
                ORDER BY $orderSql
                LIMIT $limit OFFSET $offset
                """.trimIndent()
            }

            val result = mutableListOf<CatalogBook>()
            database.rawQuery(sql, args.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) {
                    val topicId = cursor.getString(0)
                    val rawDuration = cursor.getString(13)
                    val description = cursor.getString(16)
                    val registered = cursor.getString(18)
                    val rawTitle = cursor.getString(19)
                    result.add(
                        CatalogBook(
                            topicId = topicId,
                            title = cursor.getString(1),
                            author = cursor.getString(2),
                            category = cursor.getString(3),
                            size = cursor.getString(4),
                            seeders = cursor.getInt(5),
                            leechers = cursor.getInt(6),
                            magnetUrl = cursor.getString(7),
                            torrentUrl = cursor.getString(8),
                            coverUrl = cursor.getString(9),
                            localCoverFile = resolveLocalCover(topicId),
                            hasCoversDbEntry = hasCoversDbEntry(topicId),
                            performer = cursor.getString(10),
                            series = cursor.getString(11),
                            genres = cursor.getString(12),
                            duration = cleanDuration(rawDuration),
                            bitrate = cursor.getString(14),
                            audioCodec = cursor.getString(15),
                            description = formatDescription(description),
                            downloadsCount = if (cursor.isNull(17)) null else cursor.getInt(17),
                            registered = formatRegistered(registered),
                            releaseYear = extractFourDigitYear(rawTitle, description, registered),
                        ),
                    )
                }
            }
            CatalogSearchResult(result, totalCount)
        }
    }

    suspend fun getBookById(topicId: String): CatalogBook? = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext null
            val sql = if (hasDetailsTable) {
                """
                SELECT c.topic_id, c.title, c.author, c.category, c.size, c.seeders, c.leechers,
                       c.magnet_url, c.torrent_url, c.cover_url,
                       COALESCE(d.performer, ''), COALESCE(d.series, ''), COALESCE(d.genres, ''),
                       COALESCE(d.duration, ''), COALESCE(d.bitrate, ''), COALESCE(d.audio_codec, ''),
                       COALESCE(d.description, ''), d.downloads, COALESCE(d.registered, ''),
                       COALESCE(d.raw_title, '')
                FROM cached_topics c
                LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                WHERE c.topic_id = ?
                LIMIT 1
                """.trimIndent()
            } else {
                """
                SELECT c.topic_id, c.title, c.author, c.category, c.size, c.seeders, c.leechers,
                       c.magnet_url, c.torrent_url, c.cover_url,
                       '', '', '', '', '', '', '', NULL, '', ''
                FROM cached_topics c
                WHERE c.topic_id = ?
                LIMIT 1
                """.trimIndent()
            }
            database.rawQuery(sql, arrayOf(topicId)).use { cursor ->
                if (!cursor.moveToFirst()) return@withContext null
                val rawDuration = cursor.getString(13)
                val description = cursor.getString(16)
                val registered = cursor.getString(18)
                val rawTitle = cursor.getString(19)
                CatalogBook(
                    topicId = cursor.getString(0),
                    title = cursor.getString(1),
                    author = cursor.getString(2),
                    category = cursor.getString(3),
                    size = cursor.getString(4),
                    seeders = cursor.getInt(5),
                    leechers = cursor.getInt(6),
                    magnetUrl = cursor.getString(7),
                    torrentUrl = cursor.getString(8),
                    coverUrl = cursor.getString(9),
                    localCoverFile = resolveLocalCover(topicId),
                    hasCoversDbEntry = hasCoversDbEntry(topicId),
                    performer = cursor.getString(10),
                    series = cursor.getString(11),
                    genres = cursor.getString(12),
                    duration = cleanDuration(rawDuration),
                    bitrate = cursor.getString(14),
                    audioCodec = cursor.getString(15),
                    description = formatDescription(description),
                    downloadsCount = if (cursor.isNull(17)) null else cursor.getInt(17),
                    registered = formatRegistered(registered),
                    releaseYear = extractFourDigitYear(rawTitle, description, registered),
                )
            }
        }
    }

    /**
     * Возвращает необработанные поля карточки для [MetadataResolver] (без потери тех-строк описания).
     */
    suspend fun getRawFieldsById(topicId: String): CatalogRawFields? = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext null
            if (!hasDetailsTable) return@withContext null
            val sql = """
                SELECT c.topic_id,
                       COALESCE(NULLIF(d.raw_title, ''), c.title),
                       COALESCE(d.description, ''),
                       COALESCE(d.registered, ''),
                       COALESCE(d.genres, ''),
                       COALESCE(d.series, ''),
                       COALESCE(d.performer, ''),
                       COALESCE(d.audio_codec, '')
                FROM cached_topics c
                LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                WHERE c.topic_id = ?
                LIMIT 1
            """.trimIndent()
            database.rawQuery(sql, arrayOf(topicId)).use { cursor ->
                if (!cursor.moveToFirst()) return@withContext null
                CatalogRawFields(
                    topicId = cursor.getString(0),
                    rawTitle = cursor.getString(1),
                    rawDescription = cursor.getString(2),
                    registered = cursor.getString(3),
                    genres = cursor.getString(4),
                    series = cursor.getString(5),
                    performer = cursor.getString(6),
                    audioCodec = cursor.getString(7),
                )
            }
        }
    }

    suspend fun resolveCoverUrl(topicId: String): String? = withContext(Dispatchers.IO) {
        val cleanId = topicId.trim()
        if (cleanId.isEmpty()) return@withContext null
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext null
            database.rawQuery(
                "SELECT cover_url FROM cached_topics WHERE topic_id = ? LIMIT 1",
                arrayOf(cleanId),
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }
    }

    suspend fun resolveBestCoverModel(topicId: String?, fallbackUrl: String? = null): Any? {
        val cleanId = topicId?.trim().orEmpty()
        if (cleanId.isNotEmpty()) {
            resolveLocalCoverModel(cleanId)?.let { return it }
            fallbackUrl?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            resolveCoverUrl(cleanId)?.let { return it }
            return null
        }
        return fallbackUrl?.trim()?.takeIf { it.isNotBlank() }
    }

    private suspend fun getOrCreateFolderMatchIndex(): FolderMatchIndex? = withContext(Dispatchers.IO) {
        folderMatchIndexRef?.get()?.let { return@withContext it }
        folderIndexMutex.withLock {
            folderMatchIndexRef?.get()?.let { return@withContext it }
            val loaded = dbMutex.withLock {
                val database = ensureOpenLocked() ?: return@withContext null
                val list = ArrayList<FolderIndexRow>(105_000)
                database.rawQuery(
                    "SELECT topic_id, title, author, seeders FROM cached_topics",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        val tid = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                        list += FolderIndexRow(
                            topicId = tid,
                            title = c.getString(1) ?: "",
                            author = c.getString(2) ?: "",
                            seeders = c.getInt(3),
                        )
                    }
                }
                list
            }
            val postingsLists = HashMap<String, MutableList<Int>>(65_536)
            for (idx in loaded.indices) {
                val row = loaded[idx]
                val seen = HashSet<String>(10)
                val rowTokens = com.rubooks.app.data.torrent.BookFolderMatcher.tokenize("${row.title} ${row.author}")
                for (rawTok in rowTokens) {
                    val tok = rawTok.replace('ё', 'е')
                    if (tok.length >= 3 && seen.add(tok)) {
                        postingsLists.getOrPut(tok) { ArrayList(2) }.add(idx)
                    }
                }
            }
            val postings = HashMap<String, IntArray>(postingsLists.size)
            for ((tok, ids) in postingsLists) {
                postings[tok] = ids.toIntArray()
            }
            FolderMatchIndex(loaded, postings).also {
                folderMatchIndexRef = SoftReference(it)
            }
        }
    }

    suspend fun findBestMatchByFolderName(
        folderName: String,
        relativePath: String = "",
    ): CatalogBook? = withContext(Dispatchers.IO) {
        val topicPrefixRegex = Regex("(?:^|[\\\\/_])(\\d{4,9})(?:[\\s_.-]|$)")
        val explicitId = topicPrefixRegex.find(folderName)?.groupValues?.get(1)
            ?: topicPrefixRegex.find(relativePath)?.groupValues?.get(1)
        if (!explicitId.isNullOrBlank()) {
            getBookById(explicitId)?.let { return@withContext it }
        }

        val cleanTokens = com.rubooks.app.data.torrent.BookFolderMatcher.tokenize(folderName)
            .map { it.replace('ё', 'е') }
            .filter { it.length >= 3 }
            .distinct()
            .sortedByDescending { it.length }
        if (cleanTokens.isEmpty()) return@withContext null

        val cacheKey = "$relativePath|$folderName"
        folderMatchCache[cacheKey]?.let { return@withContext it.book }

        val index = getOrCreateFolderMatchIndex() ?: return@withContext null
        val combined = "$relativePath $folderName"
        val folderTokenSet = cleanTokens.toHashSet()
        val extraTokens = com.rubooks.app.data.torrent.BookFolderMatcher.tokenize(relativePath)
            .map { it.replace('ё', 'е') }
            .filter { it.length >= 3 && it !in folderTokenSet }
            .distinct()
            .sortedByDescending { it.length }
            .take(3)
        val lookupTokens = (cleanTokens.take(5) + extraTokens).distinct()
            .sortedBy { tok -> index.postings[tok]?.size ?: Int.MAX_VALUE }

        val hitScores = HashMap<Int, Int>(256)
        for (tok in lookupTokens) {
            val posting = index.postings[tok] ?: continue
            // Skip massive ultra-common tokens once narrower tokens already produced candidates
            if (posting.size > 12_000 && hitScores.isNotEmpty()) continue
            val weight = if (tok in folderTokenSet) 2 else 1
            for (rowIdx in posting) {
                hitScores[rowIdx] = (hitScores[rowIdx] ?: 0) + weight
            }
        }
        if (hitScores.isEmpty()) {
            if (folderMatchCache.size < 4000) folderMatchCache[cacheKey] = CachedFolderMatch(null)
            return@withContext null
        }

        val candidateIndices = hitScores.entries
            .sortedWith(
                compareByDescending<Map.Entry<Int, Int>> { it.value }
                    .thenByDescending { index.rows[it.key].seeders },
            )
            .take(40)
            .map { it.key }

        var bestRow: FolderIndexRow? = null
        var bestScore = 0.0
        for (rowIdx in candidateIndices) {
            val row = index.rows[rowIdx]
            val score = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
                bookTitle = row.title,
                bookAuthor = row.author,
                folderName = folderName,
                fullHint = combined,
            )
            if (score > bestScore) {
                bestScore = score
                bestRow = row
            }
        }
        val matched = if (bestRow != null && bestScore >= 0.55) {
            getBookById(bestRow.topicId)
        } else {
            null
        }
        if (folderMatchCache.size >= 4000) folderMatchCache.clear()
        folderMatchCache[cacheKey] = CachedFolderMatch(matched)
        matched
    }

    /**
     * Подбирает несколько разнообразных реальных книг с заполненными полями для тестирования конструктора путей.
     */
    suspend fun getSamplePreviewBooks(limit: Int = 12): List<CatalogBook> = withContext(Dispatchers.IO) {
        searchBooks(
            query = "",
            category = null,
            onlyWithMagnet = true,
            sortOrder = SortOrder.SEEDERS,
            sortAscending = false,
            limit = limit.coerceIn(1, 30),
        ).books
    }

    companion object {
        internal fun buildCaseInsensitiveGlobPattern(token: String): String = buildString {
            append('*')
            for (ch in token) {
                when (ch) {
                    '*', '?', '[' -> append('[').append(ch).append(']')
                    ']' -> append('?')
                    else -> {
                        val lo = ch.lowercaseChar()
                        val up = ch.uppercaseChar()
                        when {
                            lo == 'е' || lo == 'ё' -> append("[еёЕЁ]")
                            lo != up -> append('[').append(lo).append(up).append(']')
                            else -> append(ch)
                        }
                    }
                }
            }
            append('*')
        }

        internal fun buildOrderSql(
            sortOrder: SortOrder,
            sortAscending: Boolean,
            hasDetailsTable: Boolean = true,
        ): String {
            val dir = if (sortAscending) "ASC" else "DESC"
            return when (sortOrder) {
                SortOrder.SEEDERS ->
                    "CASE WHEN c.magnet_url IS NOT NULL AND c.magnet_url != '' THEN 0 ELSE 1 END ASC, c.seeders $dir, CAST(c.topic_id AS INTEGER) $dir"
                SortOrder.TITLE -> "c.title COLLATE NOCASE $dir"
                SortOrder.RECENT -> "CAST(c.topic_id AS INTEGER) $dir"
                SortOrder.PERFORMER -> if (hasDetailsTable) {
                    "CASE WHEN COALESCE(d.performer, '') = '' THEN 1 ELSE 0 END ASC, COALESCE(d.performer, '') COLLATE NOCASE $dir, CAST(c.topic_id AS INTEGER) DESC"
                } else {
                    "c.title COLLATE NOCASE $dir, CAST(c.topic_id AS INTEGER) DESC"
                }
            }
        }

        internal fun cleanDuration(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val cut = trimmed.substringBefore("Описание").substringBefore("Доп.").trim()
            val timeMatch = Regex("\\b\\d{1,3}:\\d{2}(?::\\d{2})?\\b").find(cut)
            if (timeMatch != null) return timeMatch.value
            return cut.take(24).trim()
        }

        internal fun expandTwoDigitYear(twoDigits: Int): String {
            val full = if (twoDigits <= 35) 2000 + twoDigits else 1900 + twoDigits
            return full.toString()
        }

        internal fun formatRegistered(raw: String): String {
            val text = raw.trim()
            if (text.isEmpty()) return ""
            // Convert DD-Ммм-YY -> DD-Ммм-YYYY (e.g. 21-Май-05 -> 21-Май-2005)
            return Regex("(\\d{1,2}-[А-Яа-яA-Za-z]+-)(\\d{2})(?!\\d)").replace(text) { m ->
                val y = m.groupValues[2].toIntOrNull() ?: return@replace m.value
                "${m.groupValues[1]}${expandTwoDigitYear(y)}"
            }
        }

        internal fun extractFourDigitYear(rawTitle: String, description: String, registered: String): String {
            // 1. Explicit "Год выпуска : 2005" or "'05" in description
            val descMatch4 = Regex("Год(?:\\s+выпуска|\\s+издания)?\\s*[:\\-]\\s*((?:19|20)\\d{2})\\b", RegexOption.IGNORE_CASE).find(description)
            if (descMatch4 != null) return descMatch4.groupValues[1]

            val descMatch2 = Regex("Год(?:\\s+выпуска|\\s+издания)?\\s*[:\\-]\\s*'?(\\d{2})\\b", RegexOption.IGNORE_CASE).find(description)
            if (descMatch2 != null) {
                descMatch2.groupValues[1].toIntOrNull()?.let { return expandTwoDigitYear(it) }
            }

            // 2. Bracketed metadata in rawTitle: [..., 2005, ...]
            val brackets = Regex("\\[(.*?)\\]").find(rawTitle)?.groupValues?.get(1).orEmpty()
            val titleYear4 = Regex("\\b((?:19|20)\\d{2})\\b").find(brackets)
                ?: Regex("\\b((?:19|20)\\d{2})\\b").find(rawTitle)
            if (titleYear4 != null) return titleYear4.groupValues[1]

            // 3. Date DD-Ммм-YY in registered
            val regMatch = Regex("\\d{1,2}-[А-Яа-яA-Za-z]+-(\\d{2,4})").find(registered)
            if (regMatch != null) {
                val rawY = regMatch.groupValues[1]
                if (rawY.length == 4) return rawY
                rawY.toIntOrNull()?.let { return expandTwoDigitYear(it) }
            }

            // 4. Relative age in registered ("19 лет", "5 лет 7 месяцев")
            val ageYears = Regex("(\\d{1,2})\\s+(?:год|года|лет)").find(registered)?.groupValues?.get(1)?.toIntOrNull()
            if (ageYears != null) {
                val approx = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) - ageYears
                if (approx in 1995..2035) return approx.toString()
            }
            return ""
        }

        /**
         * Turns a flat RuTracker topic_details description into clean, readable sections:
         * drops duplicate leading tech header and trailing tracker footer, and breaks out
         * Описание / Содержание / Треклист / Доп. информация onto separate paragraphs.
         */
        internal fun formatDescription(raw: String): String {
            var text = raw.replace("\r\n", "\n").trim()
            if (text.isEmpty()) return ""

            // Clean LM artifact "Метка: ..." if present from earlier cache batches
            text = RichDescriptionParser.normalizeForDisplay(text)

            // If description is already pre-formatted (contains Markdown or structured bullets), preserve layout.
            if (text.contains("**") || text.contains("\n• ")) {
                return text
            }

            // Remove trailing RuTracker boilerplate
            val footerMarkers = listOf(
                "Набор в группу «Хранители»",
                "Набор в группу \"Хранители\"",
                "Помогите сохранить редкие раздачи",
                "Альтернативные начитки",
                "Помощь | Донаты",
                "Скриншоты окна",
                "Время звучания файла:",
            )
            for (marker in footerMarkers) {
                val idx = text.indexOf(marker, ignoreCase = true)
                if (idx > 0) {
                    text = text.substring(0, idx).trim()
                }
            }

            // If "Описание :" marker exists, extract optional издательство/переводчик/режиссер + main synopsis
            val descMatch = Regex("(?:^|\\s)Описание\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE).find(text)
            if (descMatch != null) {
                val beforeDesc = text.substring(0, descMatch.range.first).trim()
                val afterDesc = text.substring(descMatch.range.last + 1).trim()
                val extraLines = mutableListOf<String>()
                for (label in listOf("Издательство", "Переводчик", "Перевод", "Режиссёр", "Режиссер", "В ролях")) {
                    val m = Regex(
                        "$label\\s*[:\\-]\\s*(.+?)(?=\\s+(?:Год|Автор|Фамилия|Имя|Исполнитель|Жанр|Цикл|Номер|Издательство|Аудиокодек|Битрейт|Вид|Частота|Количество|Время|Описание)(?:\\s|:|$)|$)",
                        RegexOption.IGNORE_CASE,
                    ).find(beforeDesc)
                    val valText = m?.groupValues?.get(1)?.trim()
                    if (!valText.isNullOrBlank()) {
                        extraLines += "**$label:** $valText"
                    }
                }
                text = buildString {
                    if (afterDesc.isNotEmpty()) append(afterDesc)
                    if (extraLines.isNotEmpty()) {
                        if (isNotEmpty()) append("\n\n")
                        append(extraLines.joinToString("\n"))
                    }
                }.ifBlank { text }
            }

            // Break major sections onto their own paragraphs cleanly
            text = Regex("\\s+(Содержание|Треклист|Список произведений|Доп\\.? информация|Примечание)\\s*:?\\s+", RegexOption.IGNORE_CASE)
                .replace(text) { m -> "\n\n**${m.groupValues[1]}:**\n" }

            return text.replace(Regex("\\n{3,}"), "\n\n").trim()
        }

        fun writeCoverJpgBytesToFolder(imageBytes: ByteArray, destDir: File): File? {
            if (imageBytes.isEmpty()) return null
            if (AudioFileFormats.findFolderCover(destDir) != null) return null
            return runCatching {
                if (!destDir.exists()) destDir.mkdirs()
                val target = File(destDir, "cover.jpg")
                if (target.exists() && target.length() > 0L) return@runCatching target
                val bmp = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                    ?: return@runCatching null
                try {
                    val tmp = File(destDir, ".cover.jpg.tmp")
                    tmp.outputStream().buffered().use { out ->
                        if (!bmp.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                            error("Bitmap.compress JPEG failed")
                        }
                        out.flush()
                    }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    target
                } finally {
                    bmp.recycle()
                }
            }.onFailure { err ->
                AppDebugLog.w("RuBooksCatalog", "Unable to write cover.jpg to ${destDir.absolutePath}: ${err.message}")
            }.getOrNull()
        }
    }
}
