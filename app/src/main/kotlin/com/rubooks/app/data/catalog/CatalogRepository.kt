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
import com.rubooks.app.data.model.CatalogPatchEntry
import com.rubooks.app.data.model.CatalogSearchResult
import com.rubooks.app.data.model.CatalogSearchScope
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.CoversQualityPreset
import com.rubooks.app.data.model.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.ref.SoftReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.Inflater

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
    private var hasDescriptionsTable: Boolean = false
    private var hasInlineDescriptionCol: Boolean = false
    private var hasReleaseYearCol: Boolean = false
    private var hasTorrentUrlCol: Boolean = false
    private var hasDetailsUpdatedAt: Boolean = false
    private var hasOriginMinutes: Boolean = false
    private var hasMetaTable: Boolean = false
    private var lastError: String? = null
    private var cachedCoreStats: CachedCatalogCoreStats? = null

    private data class CachedCatalogCoreStats(
        val forDb: SQLiteDatabase,
        val totalBooks: Int,
        val withMagnet: Int,
        val withCoverUrl: Int,
        val builtAt: String,
        val baseEpoch: String,
        val schemaVersion: Int,
        val appliedPatches: List<String>,
        val categories: List<String>,
    )
    @Volatile
    private var coversDbIds: Set<String> = emptySet()
    @Volatile
    private var coversSchemaV2: Boolean = false
    @Volatile
    private var preferredCoversQuality: CoversQualityPreset = CoversQualityPreset.STANDARD
    @Volatile
    private var coversMaxPx: Int = 0
    @Volatile
    private var coversQuality: Int = 0
    @Volatile
    private var coversBuiltAt: String = ""
    private val coversCacheSeq = AtomicLong(1L)

    private fun resetCoversStateLocked() {
        runCatching { coversDb?.close() }
        coversDb = null
        activeCoversDbFile = null
        coversDbIds = emptySet()
        coversSchemaV2 = false
        coversMaxPx = 0
        coversQuality = 0
        coversBuiltAt = ""
    }
    val coversCacheVersion: Long
        get() = coversCacheSeq.get()

    fun setPreferredCoversQuality(preset: CoversQualityPreset) {
        preferredCoversQuality = preset
    }
    @Volatile
    private var folderMatchIndexRef: SoftReference<FolderMatchIndex>? = null
    private val folderMatchCache = ConcurrentHashMap<String, CachedFolderMatch>()

    private data class FolderIndexRow(
        val topicId: String,
        val title: String,
        val author: String,
        val seeders: Int,
        val performer: String = "",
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
        val preferredNames = if (preferredCoversQuality == CoversQualityPreset.HIGH_RES) {
            listOf(CoversQualityPreset.HIGH_RES.assetFileName, CoversQualityPreset.STANDARD.assetFileName)
        } else {
            listOf(CoversQualityPreset.STANDARD.assetFileName, CoversQualityPreset.HIGH_RES.assetFileName)
        }
        val baseDirs = buildList {
            add(File(context.filesDir, "catalog"))
            context.getExternalFilesDir(null)?.let { add(File(it, "catalog")) }
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "RuBooks"))
        }
        val candidates = buildList {
            for (dir in baseDirs) {
                for (name in preferredNames) {
                    add(File(dir, name))
                }
            }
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
            val isV2 = checkTableExists(opened, "cover_map") && checkTableExists(opened, "cover_blobs")
            val isV1 = !isV2 && checkTableExists(opened, "covers")
            if (!isV2 && !isV1) {
                opened.close()
                return null
            }
            val idSet = HashSet<String>(64_000)
            val idsSql = if (isV2) "SELECT topic_id FROM cover_map" else "SELECT topic_id FROM covers"
            opened.rawQuery(idsSql, null).use { c ->
                while (c.moveToNext()) {
                    idSet.add(c.getString(0))
                }
            }
            var metaMaxPx = 0
            var metaQuality = 0
            var metaBuiltAt = ""
            if (checkTableExists(opened, "covers_meta")) {
                runCatching {
                    opened.rawQuery(
                        "SELECT key, value FROM covers_meta WHERE key IN ('max_px', 'quality', 'built_at')",
                        null,
                    ).use { c ->
                        while (c.moveToNext()) {
                            when (c.getString(0)) {
                                "max_px" -> metaMaxPx = c.getString(1)?.toIntOrNull() ?: 0
                                "quality" -> metaQuality = c.getString(1)?.toIntOrNull() ?: 0
                                "built_at" -> metaBuiltAt = c.getString(1)?.trim().orEmpty()
                            }
                        }
                    }
                }
            }
            if (metaMaxPx <= 0 && file.name.contains("400q25", ignoreCase = true)) {
                metaMaxPx = 400
                if (metaQuality <= 0) metaQuality = 25
            }
            coversMaxPx = metaMaxPx
            coversQuality = metaQuality
            coversBuiltAt = metaBuiltAt
            coversDbIds = idSet
            coversSchemaV2 = isV2
            activeCoversDbFile = file
            coversDb = opened
            coversCacheSeq.incrementAndGet()
            opened
        } catch (e: Exception) {
            Log.e("RuBooksCatalog", "Failed to open covers DB at ${file.absolutePath}", e)
            null
        }
    }

    fun getCoverBytes(topicId: String): ByteArray? = synchronized(coversMutex) {
        val database = ensureCoversOpenLocked() ?: return null
        val sql = if (coversSchemaV2) {
            "SELECT b.webp FROM cover_map m JOIN cover_blobs b ON b.blob_id = m.blob_id WHERE m.topic_id = ? LIMIT 1"
        } else {
            "SELECT webp FROM covers WHERE topic_id = ? LIMIT 1"
        }
        return runCatching {
            database.rawQuery(sql, arrayOf(topicId)).use { c ->
                if (c.moveToFirst()) c.getBlob(0) else null
            }
        }.getOrNull()
    }

    fun hasCoversDbEntry(topicId: String): Boolean = coversDbIds.contains(topicId)

    fun resolveLocalCoverModel(topicId: String): Any? {
        resolveLocalCover(topicId)?.let { return it }
        if (coversDb == null) {
            ensureCoversOpenLocked()
        }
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

    fun resolveLocalCover(topicId: String, coverDirs: List<File> = findCoverDirs()): File? {
        if (coverDirs.isEmpty()) return null
        val cleanId = topicId.trim()
        if (cleanId.isEmpty()) return null
        for (dir in coverDirs) {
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

    private fun inspectSchemaFlagsLocked(database: SQLiteDatabase) {
        hasTorrentUrlCol = checkColumnExists(database, "cached_topics", "torrent_url")
        hasDetailsTable = checkTableExists(database, "topic_details")
        hasDescriptionsTable = checkTableExists(database, "topic_descriptions")
        hasInlineDescriptionCol = hasDetailsTable && checkColumnExists(database, "topic_details", "description")
        hasReleaseYearCol = hasDetailsTable && checkColumnExists(database, "topic_details", "release_year")
        hasDetailsUpdatedAt = hasDetailsTable && checkColumnExists(database, "topic_details", "details_updated_at")
        hasMetaTable = checkTableExists(database, "catalog_meta")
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
            inspectSchemaFlagsLocked(opened)
            val hasOriginCol = checkColumnExists(opened, "cached_topics", "origin_minutes")
            val hasOriginIdx = hasOriginCol && checkIndexExists(opened, "idx_rubooks_origin")
            if ((!hasOriginCol || !hasOriginIdx) && hasDetailsTable && file.canWrite()) {
                opened.close()
                buildOriginIndexLocked(file, hasDetailsUpdatedAt)
                val reopened = SQLiteDatabase.openDatabase(
                    file.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                )
                inspectSchemaFlagsLocked(reopened)
                hasOriginMinutes = checkColumnExists(reopened, "cached_topics", "origin_minutes") &&
                    checkIndexExists(reopened, "idx_rubooks_origin")
                activeDbFile = file
                lastError = null
                db = reopened
                return reopened
            }
            hasOriginMinutes = hasOriginCol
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

    private fun checkColumnExists(database: SQLiteDatabase, tableName: String, columnName: String): Boolean {
        return database.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (nameIdx >= 0 && cursor.getString(nameIdx).equals(columnName, ignoreCase = true)) {
                    return@use true
                }
            }
            false
        }
    }

    private fun checkIndexExists(database: SQLiteDatabase, indexName: String): Boolean {
        return database.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='index' AND name=?",
            arrayOf(indexName),
        ).use { cursor -> cursor.moveToFirst() }
    }

    private fun ensureOriginSchemaLocked(rw: SQLiteDatabase) {
        if (!checkColumnExists(rw, "cached_topics", "origin_minutes")) {
            rw.execSQL("ALTER TABLE cached_topics ADD COLUMN origin_minutes INTEGER NOT NULL DEFAULT 0")
        }
        rw.execSQL("CREATE INDEX IF NOT EXISTS idx_rubooks_origin ON cached_topics(origin_minutes DESC)")
        rw.execSQL("CREATE INDEX IF NOT EXISTS idx_rubooks_cat_origin ON cached_topics(category, origin_minutes DESC)")
    }

    private fun populateOriginMinutesLocked(
        rw: SQLiteDatabase,
        sourceDetailsSql: String,
    ) {
        val stmt = rw.compileStatement("UPDATE cached_topics SET origin_minutes = ? WHERE topic_id = ?")
        try {
            rw.rawQuery(sourceDetailsSql, null).use { c ->
                while (c.moveToNext()) {
                    val topicId = c.getString(0) ?: continue
                    val registered = c.getString(1).orEmpty()
                    val detailsUpdatedAt = c.getLong(2)
                    val originMin = computeOriginMinutes(registered, detailsUpdatedAt)
                    if (originMin > 0L) {
                        stmt.clearBindings()
                        stmt.bindLong(1, originMin)
                        stmt.bindString(2, topicId)
                        stmt.executeUpdateDelete()
                    }
                }
            }
        } finally {
            runCatching { stmt.close() }
        }
    }

    private fun buildOriginIndexLocked(file: File, hasDetailsUpdatedAt: Boolean): Boolean {
        return runCatching {
            val rw = SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            try {
                val duExpr = if (hasDetailsUpdatedAt) "COALESCE(details_updated_at, 0)" else "0"
                val hasCol = checkColumnExists(rw, "cached_topics", "origin_minutes")
                rw.beginTransaction()
                try {
                    ensureOriginSchemaLocked(rw)
                    if (!hasCol) {
                        populateOriginMinutesLocked(
                            rw,
                            "SELECT topic_id, COALESCE(registered, ''), $duExpr FROM topic_details WHERE COALESCE(registered, '') != ''",
                        )
                    }
                    rw.setTransactionSuccessful()
                } finally {
                    rw.endTransaction()
                }
            } finally {
                rw.close()
            }
            true
        }.getOrElse { err ->
            Log.w("RuBooksCatalog", "Cannot build origin index on ${file.name}: ${err.message}")
            false
        }
    }

    suspend fun reload() = withContext(Dispatchers.IO) {
        invalidateFolderMatchCache()
        dbMutex.withLock {
            runCatching { db?.close() }
            db = null
            activeDbFile = null
            cachedCoreStats = null
            synchronized(coversMutex) {
                resetCoversStateLocked()
                coversCacheSeq.incrementAndGet()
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
                cachedCoreStats = null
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
                (checkTableExists(testDb, "cover_map") && checkTableExists(testDb, "cover_blobs")) ||
                    checkTableExists(testDb, "covers")
            } finally {
                testDb.close()
            }
            require(valid) { "В файле нет таблиц обложек (cover_map / covers)" }

            val destFile = File(catalogDir(), "covers.db")
            val altInternal = File(catalogDir(), CoversQualityPreset.HIGH_RES.assetFileName)
            synchronized(coversMutex) {
                resetCoversStateLocked()
                if (destFile.exists()) destFile.delete()
                if (altInternal.exists()) altInternal.delete()
                check(tempFile.renameTo(destFile)) { "Не удалось сохранить covers.db" }
                ensureCoversOpenLocked()
            }
            getStats()
        }.onFailure { runCatching { tempFile.delete() } }
    }

    suspend fun deleteCoversDb(): CatalogStats = withContext(Dispatchers.IO) {
        synchronized(coversMutex) {
            val prevFile = activeCoversDbFile
            resetCoversStateLocked()
            prevFile?.let { runCatching { it.delete() } }
            val internal = File(catalogDir(), "covers.db")
            if (internal.exists()) runCatching { internal.delete() }
            val internalHiRes = File(catalogDir(), CoversQualityPreset.HIGH_RES.assetFileName)
            if (internalHiRes.exists()) runCatching { internalHiRes.delete() }
            coversCacheSeq.incrementAndGet()
        }
        getStats()
    }

    suspend fun applyCatalogDeltaDbFile(
        deltaFile: File,
        patch: CatalogPatchEntry,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val valid = SQLiteDatabase.openDatabase(
                deltaFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).use { checkTableExists(it, "cached_topics") }
            require(valid) { "В патче каталога нет таблицы cached_topics" }

            invalidateFolderMatchCache()
            dbMutex.withLock {
                val current = ensureOpenLocked()
                val sourceFile = activeDbFile ?: error("База каталога не найдена для применения патча")
                val internalDest = File(catalogDir(), "rubooks_catalog.db")
                runCatching { current?.close() }
                db = null
                cachedCoreStats = null

                if (sourceFile.absolutePath != internalDest.absolutePath) {
                    val tmpCopy = File(catalogDir(), "rubooks_catalog.copy.tmp")
                    if (tmpCopy.exists()) tmpCopy.delete()
                    sourceFile.copyTo(tmpCopy, overwrite = true)
                    if (internalDest.exists()) internalDest.delete()
                    check(tmpCopy.renameTo(internalDest)) { "Не удалось перенести базу во внутреннее хранилище" }
                }

                val rw = SQLiteDatabase.openDatabase(
                    internalDest.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                )
                try {
                    rw.execSQL("ATTACH DATABASE ? AS delta_cat", arrayOf(deltaFile.absolutePath))
                    val newlyAddedIds = mutableListOf<String>()
                    rw.rawQuery(
                        """
                        SELECT d.topic_id
                        FROM delta_cat.cached_topics d
                        LEFT JOIN main.cached_topics m ON m.topic_id = d.topic_id
                        WHERE m.topic_id IS NULL
                        """.trimIndent(),
                        null,
                    ).use { c ->
                        while (c.moveToNext()) {
                            c.getString(0)?.takeIf { it.isNotBlank() }?.let { newlyAddedIds += it }
                        }
                    }
                    rw.beginTransaction()
                    try {
                        val mainCtCols = listTableColumns(rw, "main", "cached_topics")
                        val deltaCtCols = listTableColumns(rw, "delta_cat", "cached_topics")
                        val sharedCtCols = mainCtCols.filter { it in deltaCtCols }
                        require(sharedCtCols.contains("topic_id")) { "В cached_topics отсутствует колонка topic_id" }
                        val ctColCsv = sharedCtCols.joinToString(", ")
                        rw.execSQL(
                            "INSERT OR REPLACE INTO main.cached_topics ($ctColCsv) SELECT $ctColCsv FROM delta_cat.cached_topics",
                        )

                        val mainHasDetails = checkTableExists(rw, "topic_details")
                        val deltaHasDetails = hasTableInAttached(rw, "delta_cat", "topic_details")
                        val mainHasDescTable = checkTableExists(rw, "topic_descriptions")
                        val deltaHasDescTable = hasTableInAttached(rw, "delta_cat", "topic_descriptions")

                        if (mainHasDetails && deltaHasDetails) {
                            val hadOriginCol = checkColumnExists(rw, "cached_topics", "origin_minutes")
                            val mainTdCols = listTableColumns(rw, "main", "topic_details")
                            val deltaTdCols = listTableColumns(rw, "delta_cat", "topic_details")
                            val sharedTdCols = mainTdCols.filter { it in deltaTdCols }
                            if (sharedTdCols.contains("topic_id")) {
                                val tdColCsv = sharedTdCols.joinToString(", ")
                                rw.execSQL(
                                    "INSERT OR REPLACE INTO main.topic_details ($tdColCsv) SELECT $tdColCsv FROM delta_cat.topic_details",
                                )
                            }

                            if (mainHasDescTable && deltaHasDescTable) {
                                rw.execSQL(
                                    """
                                    INSERT OR REPLACE INTO main.topic_descriptions (topic_id, desc_z)
                                    SELECT topic_id, desc_z FROM delta_cat.topic_descriptions
                                    """.trimIndent(),
                                )
                            } else if (mainHasDescTable && "description" in deltaTdCols) {
                                val stmt = rw.compileStatement("INSERT OR REPLACE INTO main.topic_descriptions(topic_id, desc_z) VALUES (?, ?)")
                                try {
                                    rw.rawQuery(
                                        "SELECT topic_id, description FROM delta_cat.topic_details WHERE COALESCE(description, '') != ''",
                                        null,
                                    ).use { c ->
                                        while (c.moveToNext()) {
                                            val tid = c.getString(0) ?: continue
                                            val txt = c.getString(1)?.trim().orEmpty()
                                            if (txt.isNotEmpty()) {
                                                stmt.clearBindings()
                                                stmt.bindString(1, tid)
                                                stmt.bindBlob(2, deflateZlibUtf8(txt))
                                                stmt.executeInsert()
                                            }
                                        }
                                    }
                                } finally {
                                    runCatching { stmt.close() }
                                }
                            } else if (!mainHasDescTable && "description" in mainTdCols && deltaHasDescTable) {
                                val stmt = rw.compileStatement("UPDATE main.topic_details SET description = ? WHERE topic_id = ?")
                                try {
                                    rw.rawQuery("SELECT topic_id, desc_z FROM delta_cat.topic_descriptions", null).use { c ->
                                        while (c.moveToNext()) {
                                            val tid = c.getString(0) ?: continue
                                            val txt = inflateZlibUtf8(c.getBlob(1))
                                            if (txt.isNotEmpty()) {
                                                stmt.clearBindings()
                                                stmt.bindString(1, txt)
                                                stmt.bindString(2, tid)
                                                stmt.executeUpdateDelete()
                                            }
                                        }
                                    }
                                } finally {
                                    runCatching { stmt.close() }
                                }
                            }

                            ensureOriginSchemaLocked(rw)
                            if (!hadOriginCol) {
                                val mainHasDu = "details_updated_at" in mainTdCols
                                val mainDuExpr = if (mainHasDu) "COALESCE(details_updated_at, 0)" else "0"
                                populateOriginMinutesLocked(
                                    rw,
                                    "SELECT topic_id, COALESCE(registered, ''), $mainDuExpr FROM main.topic_details WHERE COALESCE(registered, '') != ''",
                                )
                            } else if ("origin_minutes" !in sharedCtCols) {
                                val deltaHasDu = "details_updated_at" in deltaTdCols
                                val deltaDuExpr = if (deltaHasDu) "COALESCE(details_updated_at, 0)" else "0"
                                populateOriginMinutesLocked(
                                    rw,
                                    "SELECT topic_id, COALESCE(registered, ''), $deltaDuExpr FROM delta_cat.topic_details WHERE COALESCE(registered, '') != ''",
                                )
                            }
                        }

                        rw.execSQL(
                            "CREATE TABLE IF NOT EXISTS main.catalog_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)",
                        )
                        val existingApplied = rw.rawQuery(
                            "SELECT value FROM main.catalog_meta WHERE key='applied_patches' LIMIT 1",
                            null,
                        ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }
                            .split(',', ';', ' ')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .toMutableSet()
                        existingApplied.add(patch.id)
                        existingApplied.addAll(patch.supersedes.filter { it.isNotBlank() })

                        val existingEpoch = rw.rawQuery(
                            "SELECT value FROM main.catalog_meta WHERE key='base_epoch' LIMIT 1",
                            null,
                        ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }.trim()
                        val effectiveEpoch = existingEpoch.ifEmpty { patch.baseEpoch.trim() }

                        val total = rw.rawQuery("SELECT COUNT(*) FROM main.cached_topics", null)
                            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                        val withMagnet = rw.rawQuery(
                            "SELECT COUNT(*) FROM main.cached_topics WHERE magnet_url IS NOT NULL AND magnet_url != ''",
                            null,
                        ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                        val enriched = if (mainHasDetails) {
                            rw.rawQuery("SELECT COUNT(*) FROM main.topic_details", null)
                                .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                        } else {
                            0
                        }

                        rw.execSQL(
                            "INSERT OR REPLACE INTO main.catalog_meta(key, value) VALUES ('total_books', ?)",
                            arrayOf(total.toString()),
                        )
                        rw.execSQL(
                            "INSERT OR REPLACE INTO main.catalog_meta(key, value) VALUES ('enriched_books', ?)",
                            arrayOf(enriched.toString()),
                        )
                        rw.execSQL(
                            "INSERT OR REPLACE INTO main.catalog_meta(key, value) VALUES ('with_magnet', ?)",
                            arrayOf(withMagnet.toString()),
                        )
                        if (patch.createdAt.isNotBlank()) {
                            rw.execSQL(
                                "INSERT OR REPLACE INTO main.catalog_meta(key, value) VALUES ('built_at', ?)",
                                arrayOf(patch.createdAt),
                            )
                        }
                        if (effectiveEpoch.isNotEmpty()) {
                            rw.execSQL(
                                "INSERT OR REPLACE INTO main.catalog_meta(key, value) VALUES ('base_epoch', ?)",
                                arrayOf(effectiveEpoch),
                            )
                        }
                        if (newlyAddedIds.isNotEmpty()) {
                            recordMergedNewTopicIds(patch.id, newlyAddedIds)
                        }
                        rw.execSQL(
                            "INSERT OR REPLACE INTO main.catalog_meta(key, value) VALUES ('applied_patches', ?)",
                            arrayOf(existingApplied.sorted().joinToString(",")),
                        )
                        rw.setTransactionSuccessful()
                    } finally {
                        rw.endTransaction()
                        runCatching { rw.execSQL("DETACH DATABASE delta_cat") }
                    }
                } finally {
                    rw.close()
                    runCatching { deltaFile.delete() }
                }
                ensureOpenLocked()
            }
            getStats()
        }.onFailure { runCatching { deltaFile.delete() } }
    }

    suspend fun applyCoversDeltaDbFile(
        deltaFile: File,
        createdAt: String,
    ): Result<CatalogStats> = withContext(Dispatchers.IO) {
        runCatching {
            val valid = SQLiteDatabase.openDatabase(
                deltaFile.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).use {
                (checkTableExists(it, "cover_map") && checkTableExists(it, "cover_blobs")) ||
                    checkTableExists(it, "covers")
            }
            require(valid) { "В патче обложек нет таблиц cover_map / covers" }

            synchronized(coversMutex) {
                val existing = ensureCoversOpenLocked()
                val sourceFile = activeCoversDbFile
                if (existing == null || sourceFile == null) {
                    resetCoversStateLocked()
                    val destFile = File(catalogDir(), "covers.db")
                    if (destFile.exists()) destFile.delete()
                    check(deltaFile.renameTo(destFile)) { "Не удалось сохранить covers.db из патча" }
                    ensureCoversOpenLocked()
                    return@synchronized
                }

                val internalDest = File(catalogDir(), "covers.db")
                resetCoversStateLocked()
                if (sourceFile.absolutePath != internalDest.absolutePath) {
                    val tmpCopy = File(catalogDir(), "covers.copy.tmp")
                    if (tmpCopy.exists()) tmpCopy.delete()
                    sourceFile.copyTo(tmpCopy, overwrite = true)
                    if (internalDest.exists()) internalDest.delete()
                    check(tmpCopy.renameTo(internalDest)) { "Не удалось перенести базу обложек во внутреннее хранилище" }
                    val altInternal = File(catalogDir(), CoversQualityPreset.HIGH_RES.assetFileName)
                    if (altInternal.exists() && sourceFile.absolutePath != altInternal.absolutePath) {
                        altInternal.delete()
                    }
                }

                val rw = SQLiteDatabase.openDatabase(
                    internalDest.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                )
                try {
                    rw.execSQL("ATTACH DATABASE ? AS delta_cov", arrayOf(deltaFile.absolutePath))
                    rw.beginTransaction()
                    try {
                        val mainIsV2 = checkTableExists(rw, "cover_map") && checkTableExists(rw, "cover_blobs")
                        val deltaIsV2 = hasTableInAttached(rw, "delta_cov", "cover_map") &&
                            hasTableInAttached(rw, "delta_cov", "cover_blobs")
                        val deltaSelectSql = if (deltaIsV2) {
                            "SELECT m.topic_id, b.webp FROM delta_cov.cover_map m JOIN delta_cov.cover_blobs b ON b.blob_id = m.blob_id"
                        } else {
                            "SELECT topic_id, webp FROM delta_cov.covers"
                        }

                        if (mainIsV2) {
                            val insBlob = rw.compileStatement("INSERT INTO main.cover_blobs(webp) VALUES (?)")
                            val insMap = rw.compileStatement("INSERT OR REPLACE INTO main.cover_map(topic_id, blob_id) VALUES (?, ?)")
                            try {
                                rw.rawQuery(deltaSelectSql, null).use { c ->
                                    while (c.moveToNext()) {
                                        val tid = c.getString(0) ?: continue
                                        val blob = c.getBlob(1) ?: continue
                                        insBlob.clearBindings()
                                        insBlob.bindBlob(1, blob)
                                        val newBlobId = insBlob.executeInsert()
                                        if (newBlobId >= 0L) {
                                            insMap.clearBindings()
                                            insMap.bindString(1, tid)
                                            insMap.bindLong(2, newBlobId)
                                            insMap.executeInsert()
                                        }
                                    }
                                }
                            } finally {
                                runCatching { insBlob.close() }
                                runCatching { insMap.close() }
                            }
                        } else {
                            rw.execSQL("INSERT OR REPLACE INTO main.covers(topic_id, webp) $deltaSelectSql")
                        }

                        rw.execSQL(
                            "CREATE TABLE IF NOT EXISTS main.covers_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)",
                        )
                        val countSql = if (mainIsV2) "SELECT COUNT(*) FROM main.cover_map" else "SELECT COUNT(*) FROM main.covers"
                        val count = rw.rawQuery(countSql, null)
                            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                        rw.execSQL(
                            "INSERT OR REPLACE INTO main.covers_meta(key, value) VALUES ('count', ?)",
                            arrayOf(count.toString()),
                        )
                        if (createdAt.isNotBlank()) {
                            rw.execSQL(
                                "INSERT OR REPLACE INTO main.covers_meta(key, value) VALUES ('built_at', ?)",
                                arrayOf(createdAt),
                            )
                        }
                        rw.setTransactionSuccessful()
                    } finally {
                        rw.endTransaction()
                        runCatching { rw.execSQL("DETACH DATABASE delta_cov") }
                    }
                } finally {
                    rw.close()
                    runCatching { deltaFile.delete() }
                }
                ensureCoversOpenLocked()
            }
            getStats()
        }.onFailure { runCatching { deltaFile.delete() } }
    }

    suspend fun upsertCoverToCoversDb(
        topicId: String,
        rawImageBytes: ByteArray,
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanId = topicId.trim()
        if (cleanId.isEmpty() || rawImageBytes.isEmpty()) return@withContext false
        if (hasCoversDbEntry(cleanId)) return@withContext false

        val webpBytes = compressImageToWebp400(rawImageBytes) ?: return@withContext false
        if (webpBytes.isEmpty()) return@withContext false

        runCatching {
            synchronized(coversMutex) {
                if (hasCoversDbEntry(cleanId)) return@synchronized false

                val existing = ensureCoversOpenLocked()
                val sourceFile = activeCoversDbFile
                val prevIds = coversDbIds
                val prevMaxPx = coversMaxPx
                val prevQuality = coversQuality
                val prevBuiltAt = coversBuiltAt
                val internalDest = File(catalogDir(), "covers.db")
                resetCoversStateLocked()

                if (existing != null && sourceFile != null && sourceFile.absolutePath != internalDest.absolutePath) {
                    val tmpCopy = File(catalogDir(), "covers.copy.tmp")
                    if (tmpCopy.exists()) tmpCopy.delete()
                    sourceFile.copyTo(tmpCopy, overwrite = true)
                    if (internalDest.exists()) internalDest.delete()
                    check(tmpCopy.renameTo(internalDest)) { "Не удалось перенести базу обложек во внутреннее хранилище" }
                    val altInternal = File(catalogDir(), CoversQualityPreset.HIGH_RES.assetFileName)
                    if (altInternal.exists() && sourceFile.absolutePath != altInternal.absolutePath) {
                        altInternal.delete()
                    }
                }

                val rw = SQLiteDatabase.openOrCreateDatabase(internalDest, null)
                var newTotalCount = 0
                var finalIsV2 = false
                try {
                    rw.beginTransaction()
                    try {
                        val hasV1 = checkTableExists(rw, "covers")
                        val hasV2 = checkTableExists(rw, "cover_map") && checkTableExists(rw, "cover_blobs")
                        finalIsV2 = hasV2 || !hasV1
                        rw.execSQL("CREATE TABLE IF NOT EXISTS covers_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
                        if (finalIsV2) {
                            rw.execSQL("CREATE TABLE IF NOT EXISTS cover_blobs (blob_id INTEGER PRIMARY KEY, webp BLOB NOT NULL)")
                            rw.execSQL("CREATE TABLE IF NOT EXISTS cover_map (topic_id TEXT PRIMARY KEY NOT NULL, blob_id INTEGER NOT NULL) WITHOUT ROWID")
                            val insBlob = rw.compileStatement("INSERT INTO cover_blobs(webp) VALUES (?)")
                            val insMap = rw.compileStatement("INSERT OR IGNORE INTO cover_map(topic_id, blob_id) VALUES (?, ?)")
                            try {
                                insBlob.bindBlob(1, webpBytes)
                                val bid = insBlob.executeInsert()
                                if (bid >= 0L) {
                                    insMap.bindString(1, cleanId)
                                    insMap.bindLong(2, bid)
                                    insMap.executeInsert()
                                }
                            } finally {
                                runCatching { insBlob.close() }
                                runCatching { insMap.close() }
                            }
                            newTotalCount = if (prevIds.isNotEmpty()) {
                                prevIds.size + 1
                            } else {
                                rw.rawQuery("SELECT COUNT(*) FROM cover_map", null)
                                    .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                            }
                            rw.execSQL("INSERT OR REPLACE INTO covers_meta(key, value) VALUES ('schema_version', '2')")
                        } else {
                            rw.execSQL(
                                "INSERT OR IGNORE INTO covers(topic_id, webp) VALUES (?, ?)",
                                arrayOf<Any>(cleanId, webpBytes),
                            )
                            newTotalCount = if (prevIds.isNotEmpty()) {
                                prevIds.size + 1
                            } else {
                                rw.rawQuery("SELECT COUNT(*) FROM covers", null)
                                    .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                            }
                        }
                        rw.execSQL(
                            "INSERT OR REPLACE INTO covers_meta(key, value) VALUES ('count', ?)",
                            arrayOf(newTotalCount.toString()),
                        )
                        rw.execSQL("INSERT OR IGNORE INTO covers_meta(key, value) VALUES ('max_px', '400')")
                        rw.execSQL("INSERT OR IGNORE INTO covers_meta(key, value) VALUES ('quality', '35')")
                        rw.execSQL("INSERT OR IGNORE INTO covers_meta(key, value) VALUES ('format', 'webp')")
                        rw.setTransactionSuccessful()
                    } finally {
                        rw.endTransaction()
                    }
                } finally {
                    rw.close()
                }
                if (prevIds.isNotEmpty()) {
                    val reopened = SQLiteDatabase.openDatabase(
                        internalDest.absolutePath,
                        null,
                        SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                    )
                    val updatedIds = HashSet<String>(prevIds.size + 4).apply {
                        addAll(prevIds)
                        add(cleanId)
                    }
                    coversMaxPx = if (prevMaxPx > 0) prevMaxPx else 400
                    coversQuality = if (prevQuality > 0) prevQuality else 35
                    coversBuiltAt = prevBuiltAt
                    coversDbIds = updatedIds
                    coversSchemaV2 = finalIsV2
                    activeCoversDbFile = internalDest
                    coversDb = reopened
                } else {
                    ensureCoversOpenLocked()
                }
                hasCoversDbEntry(cleanId)
            }
        }.onFailure { err ->
            AppDebugLog.w("RuBooksCatalog", "Failed to upsert cover $cleanId into covers.db: ${err.message}")
        }.getOrDefault(false)
    }

    suspend fun getStats(): CatalogStats = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val database = ensureOpenLocked()
            val coverDirs = findCoverDirs()
            val localCovers = coverDirs.firstOrNull()?.listFiles()?.count { it.isFile } ?: 0
            val coversInDb = coversDbIds.size
            val coversSize = activeCoversDbFile?.takeIf { it.exists() }?.length() ?: 0L
            if (database == null) {
                return@withContext CatalogStats(
                    coversDirPath = coverDirs.firstOrNull()?.absolutePath,
                    coversDbPath = activeCoversDbFile?.absolutePath,
                    localCoversCount = localCovers,
                    coversDbCount = coversInDb,
                    coversMaxPx = coversMaxPx,
                    coversQuality = coversQuality,
                    coversFileSizeBytes = coversSize,
                    coversBuiltAt = coversBuiltAt,
                    lastError = lastError,
                )
            }
            val core = cachedCoreStats?.takeIf { it.forDb === database } ?: run {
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
                val metaMap = if (hasMetaTable) {
                    runCatching {
                        val out = mutableMapOf<String, String>()
                        database.rawQuery(
                            "SELECT key, value FROM catalog_meta WHERE key IN ('built_at', 'base_epoch', 'applied_patches', 'schema_version')",
                            null,
                        ).use { c ->
                            while (c.moveToNext()) {
                                out[c.getString(0)] = c.getString(1).orEmpty()
                            }
                        }
                        out
                    }.getOrDefault(emptyMap())
                } else {
                    emptyMap()
                }
                val builtAt = metaMap["built_at"].orEmpty()
                val baseEpoch = metaMap["base_epoch"].orEmpty().trim()
                val schemaVer = metaMap["schema_version"]?.trim()?.toIntOrNull() ?: if (hasDescriptionsTable) 2 else 1
                val appliedPatches = metaMap["applied_patches"].orEmpty()
                    .split(',', ';', ' ')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                val categories = mutableListOf<String>()
                database.rawQuery(
                    "SELECT DISTINCT category FROM cached_topics WHERE category != '' ORDER BY category ASC",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        categories.add(c.getString(0))
                    }
                }
                CachedCatalogCoreStats(
                    forDb = database,
                    totalBooks = total,
                    withMagnet = withMagnet,
                    withCoverUrl = withCoverUrl,
                    builtAt = builtAt,
                    baseEpoch = baseEpoch,
                    schemaVersion = schemaVer,
                    appliedPatches = appliedPatches,
                    categories = categories,
                ).also { cachedCoreStats = it }
            }

            CatalogStats(
                dbPath = activeDbFile?.absolutePath,
                coversDirPath = coverDirs.firstOrNull()?.absolutePath,
                coversDbPath = activeCoversDbFile?.absolutePath,
                totalBooks = core.totalBooks,
                withMagnet = core.withMagnet,
                withCoverUrl = core.withCoverUrl,
                localCoversCount = localCovers,
                coversDbCount = coversInDb,
                coversMaxPx = coversMaxPx,
                coversQuality = coversQuality,
                coversFileSizeBytes = coversSize,
                builtAt = core.builtAt,
                coversBuiltAt = coversBuiltAt,
                baseEpoch = core.baseEpoch,
                schemaVersion = core.schemaVersion,
                appliedPatches = core.appliedPatches,
                categories = core.categories,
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
                            whereClauses.add("(c.author GLOB ? OR c.title GLOB ?)")
                            args.add(pattern)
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
                            whereClauses.add("(c.author GLOB ? OR c.title GLOB ?)")
                            args.add(pattern)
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
            val orderSql = buildOrderSql(sortOrder, sortAscending, hasDetailsTable, hasDetailsUpdatedAt, hasOriginMinutes)
            val nowMs = System.currentTimeMillis()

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

            val sql = """
                ${buildSelectBooksQueryPrefixLocked(includeDescription = !hasDescriptionsTable || !hasReleaseYearCol)}
                WHERE $whereSql
                ORDER BY $orderSql
                LIMIT $limit OFFSET $offset
            """.trimIndent()

            val activeCoverDirs = findCoverDirs()
            val descIsZlib = (!hasDescriptionsTable || !hasReleaseYearCol) && hasDescriptionsTable
            val result = mutableListOf<CatalogBook>()
            database.rawQuery(sql, args.toTypedArray()).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(readCatalogBookRow(cursor, nowMs, activeCoverDirs, descIsZlib))
                }
            }
            CatalogSearchResult(result, totalCount)
        }
    }

    private fun hasTableInAttached(database: SQLiteDatabase, schema: String, tableName: String): Boolean {
        return database.rawQuery(
            "SELECT name FROM $schema.sqlite_master WHERE type='table' AND name=?",
            arrayOf(tableName),
        ).use { it.moveToFirst() }
    }

    private fun listTableColumns(database: SQLiteDatabase, schema: String, tableName: String): List<String> {
        val out = ArrayList<String>(16)
        database.rawQuery("PRAGMA $schema.table_info($tableName)", null).use { c ->
            val idx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (idx >= 0) {
                    c.getString(idx)?.takeIf { it.isNotBlank() }?.let { out += it }
                }
            }
        }
        return out
    }

    private fun buildSelectBooksQueryPrefixLocked(includeDescription: Boolean): String {
        val torrentUrlExpr = if (hasTorrentUrlCol) "c.torrent_url" else "NULL"
        val detailsUpdatedAtExpr = if (hasDetailsUpdatedAt) "COALESCE(d.details_updated_at, 0)" else "0"
        val releaseYearExpr = if (hasReleaseYearCol) "COALESCE(d.release_year, '')" else "''"
        return if (hasDetailsTable) {
            val descExpr = when {
                !includeDescription -> "''"
                hasDescriptionsTable -> "td_desc.desc_z"
                hasInlineDescriptionCol -> "COALESCE(d.description, '')"
                else -> "''"
            }
            val descJoin = if (includeDescription && hasDescriptionsTable) {
                "\nLEFT JOIN topic_descriptions td_desc ON td_desc.topic_id = c.topic_id"
            } else {
                ""
            }
            """
            SELECT c.topic_id, c.title, c.author, c.category, c.size, c.seeders, c.leechers,
                   c.magnet_url, $torrentUrlExpr, c.cover_url,
                   COALESCE(d.performer, ''), COALESCE(d.series, ''), COALESCE(d.genres, ''),
                   COALESCE(d.duration, ''), COALESCE(d.bitrate, ''), COALESCE(d.audio_codec, ''),
                   $descExpr, d.downloads, COALESCE(d.registered, ''),
                   COALESCE(d.raw_title, ''), $detailsUpdatedAtExpr, $releaseYearExpr
            FROM cached_topics c
            LEFT JOIN topic_details d ON d.topic_id = c.topic_id$descJoin
            """.trimIndent()
        } else {
            """
            SELECT c.topic_id, c.title, c.author, c.category, c.size, c.seeders, c.leechers,
                   c.magnet_url, $torrentUrlExpr, c.cover_url,
                   '', '', '', '', '', '', '', NULL, '', '', 0, ''
            FROM cached_topics c
            """.trimIndent()
        }
    }

    private fun readCatalogBookRow(
        cursor: android.database.Cursor,
        nowMs: Long,
        coverDirs: List<File>,
        descIsZlibBlob: Boolean,
    ): CatalogBook {
        val topicId = cursor.getString(0)
        val rawDuration = cursor.getString(13)
        val rawDescription = if (descIsZlibBlob) {
            if (cursor.isNull(16)) "" else inflateZlibUtf8(cursor.getBlob(16))
        } else {
            cursor.getString(16).orEmpty()
        }
        val registered = cursor.getString(18)
        val rawTitle = cursor.getString(19)
        val detailsUpdatedAtMs = cursor.getLong(20)
        val precomputedYear = cursor.getString(21).orEmpty()
        val formattedRegistered = formatRegistered(registered, detailsUpdatedAtMs, nowMs)
        return CatalogBook(
            topicId = topicId,
            title = cursor.getString(1),
            author = cursor.getString(2),
            category = cursor.getString(3),
            size = cursor.getString(4),
            seeders = cursor.getInt(5),
            leechers = cursor.getInt(6),
            magnetUrl = cursor.getString(7),
            torrentUrl = if (cursor.isNull(8)) null else cursor.getString(8),
            coverUrl = cursor.getString(9),
            localCoverFile = resolveLocalCover(topicId, coverDirs),
            hasCoversDbEntry = hasCoversDbEntry(topicId),
            performer = cursor.getString(10),
            series = cursor.getString(11),
            genres = cursor.getString(12),
            duration = cleanDuration(rawDuration),
            bitrate = cursor.getString(14),
            audioCodec = cursor.getString(15),
            description = if (rawDescription.isEmpty()) "" else formatDescription(rawDescription),
            downloadsCount = if (cursor.isNull(17)) null else cursor.getInt(17),
            registered = formattedRegistered,
            releaseYear = precomputedYear.ifEmpty { extractFourDigitYear(rawTitle, rawDescription, formattedRegistered) },
        )
    }

    suspend fun getBookDescription(topicId: String): String = withContext(Dispatchers.IO) {
        val cleanId = topicId.trim()
        if (cleanId.isEmpty()) return@withContext ""
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext ""
            val raw = when {
                hasDescriptionsTable -> {
                    database.rawQuery(
                        "SELECT desc_z FROM topic_descriptions WHERE topic_id = ? LIMIT 1",
                        arrayOf(cleanId),
                    ).use { c -> if (c.moveToFirst() && !c.isNull(0)) inflateZlibUtf8(c.getBlob(0)) else "" }
                }
                hasInlineDescriptionCol -> {
                    database.rawQuery(
                        "SELECT COALESCE(description, '') FROM topic_details WHERE topic_id = ? LIMIT 1",
                        arrayOf(cleanId),
                    ).use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }
                }
                else -> ""
            }
            if (raw.isEmpty()) "" else formatDescription(raw)
        }
    }

    suspend fun getBookById(topicId: String): CatalogBook? = withContext(Dispatchers.IO) {
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext null
            val nowMs = System.currentTimeMillis()
            val activeCoverDirs = findCoverDirs()
            val sql = "${buildSelectBooksQueryPrefixLocked(includeDescription = true)} WHERE c.topic_id = ? LIMIT 1"
            database.rawQuery(sql, arrayOf(topicId)).use { cursor ->
                if (!cursor.moveToFirst()) return@withContext null
                readCatalogBookRow(cursor, nowMs, activeCoverDirs, descIsZlibBlob = hasDescriptionsTable)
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
            val nowMs = System.currentTimeMillis()
            val detailsUpdatedAtExpr = if (hasDetailsUpdatedAt) "COALESCE(d.details_updated_at, 0)" else "0"
            val descSelect = when {
                hasDescriptionsTable -> "td_desc.desc_z"
                hasInlineDescriptionCol -> "COALESCE(d.description, '')"
                else -> "''"
            }
            val descJoin = if (hasDescriptionsTable) {
                "\nLEFT JOIN topic_descriptions td_desc ON td_desc.topic_id = c.topic_id"
            } else {
                ""
            }
            val sql = """
                SELECT c.topic_id,
                       COALESCE(NULLIF(d.raw_title, ''), c.title),
                       $descSelect,
                       COALESCE(d.registered, ''),
                       COALESCE(d.genres, ''),
                       COALESCE(d.series, ''),
                       COALESCE(d.performer, ''),
                       COALESCE(d.audio_codec, ''),
                       $detailsUpdatedAtExpr
                FROM cached_topics c
                LEFT JOIN topic_details d ON d.topic_id = c.topic_id$descJoin
                WHERE c.topic_id = ?
                LIMIT 1
            """.trimIndent()
            database.rawQuery(sql, arrayOf(topicId)).use { cursor ->
                if (!cursor.moveToFirst()) return@withContext null
                val rawDesc = if (hasDescriptionsTable) {
                    if (cursor.isNull(2)) "" else inflateZlibUtf8(cursor.getBlob(2))
                } else {
                    cursor.getString(2).orEmpty()
                }
                CatalogRawFields(
                    topicId = cursor.getString(0),
                    rawTitle = cursor.getString(1),
                    rawDescription = rawDesc,
                    registered = formatRegistered(cursor.getString(3), cursor.getLong(8), nowMs),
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
                val querySql = if (hasDetailsTable) {
                    """
                    SELECT c.topic_id, c.title, c.author, c.seeders, COALESCE(d.performer, '')
                    FROM cached_topics c
                    LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                    """.trimIndent()
                } else {
                    "SELECT topic_id, title, author, seeders, '' FROM cached_topics"
                }
                database.rawQuery(querySql, null).use { c ->
                    while (c.moveToNext()) {
                        val tid = c.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                        list += FolderIndexRow(
                            topicId = tid,
                            title = c.getString(1) ?: "",
                            author = c.getString(2) ?: "",
                            seeders = c.getInt(3),
                            performer = c.getString(4) ?: "",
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
        val explicitId = TOPIC_PREFIX_REGEX.find(folderName)?.groupValues?.get(1)
            ?: TOPIC_BRACKET_SUFFIX_REGEX.find(folderName)?.groupValues?.get(1)
            ?: TOPIC_PREFIX_REGEX.find(relativePath)?.groupValues?.get(1)
            ?: TOPIC_BRACKET_SUFFIX_REGEX.find(relativePath)?.groupValues?.get(1)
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

        val folderReaderHint = com.rubooks.app.data.model.LocalBookMatcher.extractReaderHintFromPath(folderName)
        var bestRow: FolderIndexRow? = null
        var bestRank = -1.0
        for (rowIdx in candidateIndices) {
            val row = index.rows[rowIdx]
            val baseScore = com.rubooks.app.data.torrent.BookFolderMatcher.scoreBookAgainstFolder(
                bookTitle = row.title,
                bookAuthor = row.author,
                folderName = folderName,
                fullHint = combined,
            )
            if (baseScore >= 0.55) {
                val performerAdjust = when {
                    folderReaderHint.isNotBlank() -> {
                        if (row.performer.isNotBlank() &&
                            com.rubooks.app.data.model.LocalBookMatcher.performersMatch(row.performer, folderReaderHint)
                        ) {
                            0.25
                        } else {
                            -0.50
                        }
                    }
                    row.performer.isNotBlank() &&
                        com.rubooks.app.data.model.LocalBookMatcher.performersMatch(row.performer, combined) -> 0.20
                    else -> 0.0
                }
                val effectiveScore = baseScore + performerAdjust
                if (effectiveScore >= 0.55) {
                    val coverBonus = if (hasCoversDbEntry(row.topicId) || resolveLocalCover(row.topicId) != null) 0.08 else 0.0
                    val seedBonus = minOf(0.03, kotlin.math.log10((row.seeders + 1).toDouble()) * 0.01)
                    val rank = effectiveScore + coverBonus + seedBonus
                    if (rank > bestRank) {
                        bestRank = rank
                        bestRow = row
                    }
                }
            }
        }
        val matched = bestRow?.let { getBookById(it.topicId) }
        if (folderMatchCache.size >= 4000) folderMatchCache.clear()
        folderMatchCache[cacheKey] = CachedFolderMatch(matched)
        matched
    }

    suspend fun findBestMatchForLocalBook(
        title: String,
        author: String = "",
        folderPath: String = "",
    ): CatalogBook? {
        val ignoredSegments = setOf(
            "storage", "emulated", "0", "sdcard",
            "download", "downloads", "rubooks", "books",
            "audiobooks", "jabookaudio", "music",
            "отдельные произведения",
        )
        val pathSegments = folderPath
            .replace('\\', '/')
            .split('/')
            .map { it.trim() }
            .filter { it.isNotBlank() && it.lowercase() !in ignoredSegments }
        val folderName = pathSegments.lastOrNull().orEmpty()
        val parentHint = pathSegments.dropLast(1).takeLast(2).joinToString(" ")

        if (folderName.isNotBlank()) {
            findBestMatchByFolderName(folderName = folderName, relativePath = parentHint)?.let { return it }
        }
        val cleanTitle = title.trim()
        val cleanAuthor = author.trim()
        val explicitQuery = listOf(cleanAuthor, cleanTitle).filter { it.isNotBlank() }.joinToString(" ").trim()
        if (explicitQuery.isNotBlank() && explicitQuery != folderName) {
            findBestMatchByFolderName(folderName = explicitQuery, relativePath = parentHint)?.let { return it }
        }
        return null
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

    private val mergedNewTopicsLock = Any()
    private val pendingMergedTopics = mutableListOf<Pair<String, List<String>>>()

    private fun recordMergedNewTopicIds(patchId: String, ids: List<String>) {
        synchronized(mergedNewTopicsLock) {
            pendingMergedTopics += patchId to ids
        }
    }

    fun consumeMergedNewTopicIds(): List<Pair<String, List<String>>> {
        synchronized(mergedNewTopicsLock) {
            if (pendingMergedTopics.isEmpty()) return emptyList()
            val copy = pendingMergedTopics.toList()
            pendingMergedTopics.clear()
            return copy
        }
    }

    suspend fun findAlertHitsForTopicIds(
        topicIds: List<String>,
        rules: List<com.rubooks.app.data.model.CatalogAlertRule>,
        updateTag: String,
    ): List<com.rubooks.app.data.model.CatalogAlertHit> = withContext(Dispatchers.IO) {
        val activeRules = rules.filter { it.enabled && it.value.isNotBlank() }
        if (topicIds.isEmpty() || activeRules.isEmpty()) return@withContext emptyList()
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext emptyList()
            val hasDetails = checkTableExists(database, "topic_details")
            val hits = mutableListOf<com.rubooks.app.data.model.CatalogAlertHit>()
            val nowMs = System.currentTimeMillis()
            topicIds.distinct().chunked(400).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                val sql = if (hasDetails) {
                    """
                    SELECT c.topic_id, c.author, c.category, COALESCE(d.performer, ''), COALESCE(d.genres, '')
                    FROM cached_topics c
                    LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                    WHERE c.topic_id IN ($placeholders)
                    """.trimIndent()
                } else {
                    """
                    SELECT c.topic_id, c.author, c.category, '', ''
                    FROM cached_topics c
                    WHERE c.topic_id IN ($placeholders)
                    """.trimIndent()
                }
                database.rawQuery(sql, chunk.toTypedArray()).use { cursor ->
                    while (cursor.moveToNext()) {
                        val tid = cursor.getString(0).orEmpty()
                        val author = cursor.getString(1).orEmpty()
                        val category = cursor.getString(2).orEmpty()
                        val performer = cursor.getString(3).orEmpty()
                        val genres = cursor.getString(4).orEmpty()
                        val matchedLabel = com.rubooks.app.data.model.CatalogAlertMatcher.findMatchingRuleLabel(
                            rules = activeRules,
                            author = author,
                            performer = performer,
                            category = category,
                            genres = genres,
                        )
                        if (matchedLabel != null) {
                            hits += com.rubooks.app.data.model.CatalogAlertHit(
                                topicId = tid,
                                matchedRuleLabel = matchedLabel,
                                updateTag = updateTag,
                                detectedAtMs = nowMs,
                                isSeen = false,
                            )
                        }
                    }
                }
            }
            hits
        }
    }

    suspend fun findRecentAlertHits(
        days: Int,
        rules: List<com.rubooks.app.data.model.CatalogAlertRule>,
    ): List<com.rubooks.app.data.model.CatalogAlertHit> = withContext(Dispatchers.IO) {
        val activeRules = rules.filter { it.enabled && it.value.isNotBlank() }
        if (activeRules.isEmpty()) return@withContext emptyList()
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext emptyList()
            val hasDetails = checkTableExists(database, "topic_details")
            val hasOrigin = checkColumnExists(database, "cached_topics", "origin_minutes")
            val hits = mutableListOf<com.rubooks.app.data.model.CatalogAlertHit>()
            val nowMs = System.currentTimeMillis()
            val minOrigin = if (hasOrigin) {
                val maxOrigin = database.rawQuery(
                    "SELECT MAX(origin_minutes) FROM cached_topics WHERE origin_minutes > 0",
                    null,
                ).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
                if (maxOrigin > 0L) (maxOrigin - days.coerceAtLeast(1) * 1440L).coerceAtLeast(1L) else 0L
            } else {
                0L
            }
            val sql = when {
                hasOrigin && minOrigin > 0L && hasDetails -> """
                    SELECT c.topic_id, c.author, c.category, COALESCE(d.performer, ''), COALESCE(d.genres, '')
                    FROM cached_topics c
                    LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                    WHERE c.origin_minutes >= $minOrigin
                    ORDER BY c.origin_minutes DESC, CAST(c.topic_id AS INTEGER) DESC
                    LIMIT 6000
                """.trimIndent()
                hasDetails -> """
                    SELECT c.topic_id, c.author, c.category, COALESCE(d.performer, ''), COALESCE(d.genres, '')
                    FROM cached_topics c
                    LEFT JOIN topic_details d ON d.topic_id = c.topic_id
                    ORDER BY CAST(c.topic_id AS INTEGER) DESC
                    LIMIT 3000
                """.trimIndent()
                else -> """
                    SELECT c.topic_id, c.author, c.category, '', ''
                    FROM cached_topics c
                    ORDER BY CAST(c.topic_id AS INTEGER) DESC
                    LIMIT 3000
                """.trimIndent()
            }
            database.rawQuery(sql, null).use { cursor ->
                while (cursor.moveToNext()) {
                    val tid = cursor.getString(0).orEmpty()
                    val author = cursor.getString(1).orEmpty()
                    val category = cursor.getString(2).orEmpty()
                    val performer = cursor.getString(3).orEmpty()
                    val genres = cursor.getString(4).orEmpty()
                    val matchedLabel = com.rubooks.app.data.model.CatalogAlertMatcher.findMatchingRuleLabel(
                        rules = activeRules,
                        author = author,
                        performer = performer,
                        category = category,
                        genres = genres,
                    )
                    if (matchedLabel != null) {
                        hits += com.rubooks.app.data.model.CatalogAlertHit(
                            topicId = tid,
                            matchedRuleLabel = matchedLabel,
                            updateTag = "Проверка ($days дн.)",
                            detectedAtMs = nowMs,
                            isSeen = false,
                        )
                    }
                }
            }
            hits
        }
    }

    suspend fun getBooksByIds(topicIds: List<String>): List<CatalogBook> = withContext(Dispatchers.IO) {
        if (topicIds.isEmpty()) return@withContext emptyList()
        val uniqueOrdered = topicIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (uniqueOrdered.isEmpty()) return@withContext emptyList()
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext emptyList()
            val nowMs = System.currentTimeMillis()
            val activeCoverDirs = findCoverDirs()
            val queryPrefix = buildSelectBooksQueryPrefixLocked(includeDescription = true)
            val byId = HashMap<String, CatalogBook>(uniqueOrdered.size)
            for (chunk in uniqueOrdered.chunked(400)) {
                val placeholders = chunk.joinToString(",") { "?" }
                val sql = "$queryPrefix WHERE c.topic_id IN ($placeholders)"
                database.rawQuery(sql, chunk.toTypedArray()).use { cursor ->
                    while (cursor.moveToNext()) {
                        val book = readCatalogBookRow(cursor, nowMs, activeCoverDirs, descIsZlibBlob = hasDescriptionsTable)
                        byId[book.topicId] = book
                    }
                }
            }
            uniqueOrdered.mapNotNull { byId[it] }
        }
    }

    suspend fun getLatestCatalogBooks(limit: Int = 100): List<CatalogBook> = withContext(Dispatchers.IO) {
        searchBooks(
            query = "",
            category = null,
            onlyWithMagnet = false,
            sortOrder = SortOrder.RECENT,
            sortAscending = false,
            limit = limit.coerceIn(1, 200),
            offset = 0,
        ).books
    }

    suspend fun suggestAlertValues(
        type: com.rubooks.app.data.model.CatalogAlertRuleType,
        query: String,
        limit: Int = 25,
    ): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        dbMutex.withLock {
            val database = ensureOpenLocked() ?: return@withContext emptyList()
            val results = LinkedHashSet<String>()
            when (type) {
                com.rubooks.app.data.model.CatalogAlertRuleType.GENRE -> {
                    database.rawQuery(
                        "SELECT DISTINCT category FROM cached_topics WHERE category != '' ORDER BY category ASC",
                        null,
                    ).use { c ->
                        while (c.moveToNext()) {
                            val label = com.rubooks.app.data.model.CatalogCategoryHelper.formatDisplayName(c.getString(0).orEmpty())
                            if (label.isNotBlank() && (clean.isEmpty() || com.rubooks.app.data.model.CatalogAlertMatcher.normalize(label).contains(com.rubooks.app.data.model.CatalogAlertMatcher.normalize(clean)))) {
                                results += label
                            }
                        }
                    }
                }
                com.rubooks.app.data.model.CatalogAlertRuleType.AUTHOR -> {
                    val sql = if (clean.isEmpty()) {
                        "SELECT author, COUNT(*) AS cnt FROM cached_topics WHERE author != '' GROUP BY author ORDER BY cnt DESC LIMIT $limit"
                    } else {
                        val pat = buildCaseInsensitiveGlobPattern(clean)
                        "SELECT author, COUNT(*) AS cnt FROM cached_topics WHERE author GLOB ? GROUP BY author ORDER BY cnt DESC LIMIT $limit"
                    }
                    val args = if (clean.isEmpty()) null else arrayOf(buildCaseInsensitiveGlobPattern(clean))
                    database.rawQuery(sql, args).use { c ->
                        while (c.moveToNext()) {
                            c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { results += it }
                        }
                    }
                }
                com.rubooks.app.data.model.CatalogAlertRuleType.PERFORMER -> {
                    if (!checkTableExists(database, "topic_details")) return@withContext emptyList()
                    val sql = if (clean.isEmpty()) {
                        "SELECT performer, COUNT(*) AS cnt FROM topic_details WHERE performer != '' GROUP BY performer ORDER BY cnt DESC LIMIT $limit"
                    } else {
                        "SELECT performer, COUNT(*) AS cnt FROM topic_details WHERE performer GLOB ? GROUP BY performer ORDER BY cnt DESC LIMIT $limit"
                    }
                    val args = if (clean.isEmpty()) null else arrayOf(buildCaseInsensitiveGlobPattern(clean))
                    database.rawQuery(sql, args).use { c ->
                        while (c.moveToNext()) {
                            c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { results += it }
                        }
                    }
                }
            }
            results.take(limit)
        }
    }

    companion object {
        internal fun inflateZlibUtf8(blob: ByteArray?): String {
            if (blob == null || blob.isEmpty()) return ""
            val inflater = Inflater()
            return try {
                inflater.setInput(blob)
                val out = ByteArrayOutputStream((blob.size * 3).coerceAtLeast(256))
                val buf = ByteArray(4096)
                while (!inflater.finished()) {
                    val count = inflater.inflate(buf)
                    if (count > 0) {
                        out.write(buf, 0, count)
                    } else if (inflater.needsInput() || inflater.needsDictionary()) {
                        break
                    }
                }
                out.toString(Charsets.UTF_8.name())
            } catch (_: Exception) {
                ""
            } finally {
                inflater.end()
            }
        }

        internal fun deflateZlibUtf8(text: String, level: Int = Deflater.BEST_COMPRESSION): ByteArray {
            val input = text.toByteArray(Charsets.UTF_8)
            if (input.isEmpty()) return ByteArray(0)
            val deflater = Deflater(level)
            return try {
                deflater.setInput(input)
                deflater.finish()
                val out = ByteArrayOutputStream(input.size / 2 + 64)
                val buf = ByteArray(4096)
                while (!deflater.finished()) {
                    val count = deflater.deflate(buf)
                    if (count > 0) out.write(buf, 0, count)
                }
                out.toByteArray()
            } finally {
                deflater.end()
            }
        }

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
            hasDetailsUpdatedAt: Boolean = false,
            hasOriginMinutes: Boolean = false,
        ): String {
            val dir = if (sortAscending) "ASC" else "DESC"
            return when (sortOrder) {
                SortOrder.SEEDERS ->
                    "CASE WHEN c.magnet_url IS NOT NULL AND c.magnet_url != '' THEN 0 ELSE 1 END ASC, c.seeders $dir, CAST(c.topic_id AS INTEGER) $dir"
                SortOrder.TITLE -> "c.title COLLATE NOCASE $dir"
                SortOrder.RECENT -> when {
                    hasOriginMinutes -> if (sortAscending) {
                        "CASE WHEN c.origin_minutes > 0 THEN 0 ELSE 1 END ASC, c.origin_minutes ASC, CAST(c.topic_id AS INTEGER) ASC"
                    } else {
                        "c.origin_minutes DESC, CAST(c.topic_id AS INTEGER) DESC"
                    }
                    hasDetailsTable -> {
                        val ageExpr = buildRegisteredAgeMinutesSql("d.registered")
                        val ageDir = if (sortAscending) "DESC" else "ASC"
                        if (hasDetailsUpdatedAt) {
                            val parsedMinExpr = "(CASE WHEN COALESCE(d.details_updated_at, 0) > 100000000000 THEN d.details_updated_at / 60000 ELSE COALESCE(d.details_updated_at, 0) / 60 END)"
                            val originDir = if (sortAscending) "ASC" else "DESC"
                            "CASE WHEN COALESCE(d.details_updated_at, 0) > 0 AND ($ageExpr) > 0 THEN 0 WHEN ($ageExpr) > 0 THEN 1 ELSE 2 END ASC, " +
                                "CASE WHEN COALESCE(d.details_updated_at, 0) > 0 AND ($ageExpr) > 0 THEN ($parsedMinExpr - ($ageExpr)) ELSE 0 END $originDir, " +
                                "($ageExpr) $ageDir, CAST(c.topic_id AS INTEGER) $dir"
                        } else {
                            "CASE WHEN ($ageExpr) > 0 THEN 0 ELSE 1 END ASC, ($ageExpr) $ageDir, CAST(c.topic_id AS INTEGER) $dir"
                        }
                    }
                    else -> "CAST(c.topic_id AS INTEGER) $dir"
                }
                SortOrder.SIZE -> {
                    val textBytesExpr = """
                        CASE
                          WHEN UPPER(c.size) LIKE '%GB%' OR UPPER(c.size) LIKE '%ГБ%' THEN CAST(c.size AS REAL) * 1073741824.0
                          WHEN UPPER(c.size) LIKE '%MB%' OR UPPER(c.size) LIKE '%МБ%' THEN CAST(c.size AS REAL) * 1048576.0
                          WHEN UPPER(c.size) LIKE '%KB%' OR UPPER(c.size) LIKE '%КБ%' THEN CAST(c.size AS REAL) * 1024.0
                          ELSE CAST(c.size AS REAL)
                        END
                    """.trimIndent()
                    val sizeExpr = if (hasDetailsTable) {
                        "COALESCE(NULLIF(d.size_bytes, 0), $textBytesExpr)"
                    } else {
                        textBytesExpr
                    }
                    "CASE WHEN ($sizeExpr) > 0 THEN 0 ELSE 1 END ASC, ($sizeExpr) $dir, c.seeders DESC"
                }
                SortOrder.BITRATE -> if (hasDetailsTable) {
                    val brExpr = """
                        CASE
                          WHEN CAST(COALESCE(d.bitrate, '') AS INTEGER) BETWEEN 8 AND 1500 THEN CAST(COALESCE(d.bitrate, '') AS INTEGER)
                          WHEN d.bitrate LIKE '%320%' THEN 320
                          WHEN d.bitrate LIKE '%256%' THEN 256
                          WHEN d.bitrate LIKE '%224%' THEN 224
                          WHEN d.bitrate LIKE '%192%' THEN 192
                          WHEN d.bitrate LIKE '%160%' THEN 160
                          WHEN d.bitrate LIKE '%144%' THEN 144
                          WHEN d.bitrate LIKE '%128%' THEN 128
                          WHEN d.bitrate LIKE '%112%' THEN 112
                          WHEN d.bitrate LIKE '%96%' THEN 96
                          WHEN d.bitrate LIKE '%80%' THEN 80
                          WHEN d.bitrate LIKE '%64%' THEN 64
                          WHEN d.bitrate LIKE '%56%' THEN 56
                          WHEN d.bitrate LIKE '%48%' THEN 48
                          WHEN d.bitrate LIKE '%32%' THEN 32
                          ELSE 0
                        END
                    """.trimIndent()
                    "CASE WHEN ($brExpr) > 0 THEN 0 ELSE 1 END ASC, ($brExpr) $dir, c.seeders DESC"
                } else {
                    "c.title COLLATE NOCASE $dir, CAST(c.topic_id AS INTEGER) DESC"
                }
                SortOrder.PERFORMER -> if (hasDetailsTable) {
                    "CASE WHEN COALESCE(d.performer, '') = '' THEN 1 ELSE 0 END ASC, COALESCE(d.performer, '') COLLATE NOCASE $dir, CAST(c.topic_id AS INTEGER) DESC"
                } else {
                    "c.title COLLATE NOCASE $dir, CAST(c.topic_id AS INTEGER) DESC"
                }
            }
        }

        private fun buildRegisteredAgeMinutesSql(column: String): String {
            val c = "TRIM(COALESCE($column, ''))"
            val s1 = "SUBSTR($c, INSTR($c, ' ') + 1)"
            val s2 = "CASE WHEN INSTR($c, ' ') > 0 AND INSTR($s1, ' ') > 0 THEN TRIM(SUBSTR($s1, INSTR($s1, ' ') + 1)) ELSE '' END"
            val u2Rest = "CASE WHEN INSTR($s2, ' ') > 0 THEN TRIM(SUBSTR($s2, INSTR($s2, ' ') + 1)) ELSE '' END"
            val m1 = """
                (CASE
                  WHEN $s1 LIKE 'год%' OR $s1 LIKE 'лет%' THEN 525600
                  WHEN $s1 LIKE 'месяц%' THEN 43200
                  WHEN $s1 LIKE 'недел%' THEN 10080
                  WHEN $s1 LIKE 'ден%' OR $s1 LIKE 'дня%' OR $s1 LIKE 'дне%' THEN 1440
                  WHEN $s1 LIKE 'час%' THEN 60
                  WHEN $s1 LIKE 'мин%' THEN 1
                  ELSE 0
                END)
            """.trimIndent()
            val m2 = """
                (CASE
                  WHEN $u2Rest LIKE 'месяц%' THEN 43200
                  WHEN $u2Rest LIKE 'недел%' THEN 10080
                  WHEN $u2Rest LIKE 'ден%' OR $u2Rest LIKE 'дня%' OR $u2Rest LIKE 'дне%' THEN 1440
                  WHEN $u2Rest LIKE 'час%' THEN 60
                  WHEN $u2Rest LIKE 'мин%' THEN 1
                  ELSE 0
                END)
            """.trimIndent()
            return "(CAST($c AS INTEGER) * $m1 + CAST($s2 AS INTEGER) * $m2)"
        }

        private val TOPIC_PREFIX_REGEX = Regex("(?:^|[\\\\/_])(\\d{4,9})(?:[\\s_.-]|$)")
        private val TOPIC_BRACKET_SUFFIX_REGEX = Regex("\\[(\\d{5,9})]\\s*$")
        private val DURATION_TIME_REGEX = Regex("\\b\\d{1,3}:\\d{2}(?::\\d{2})?\\b")
        private val EXPLICIT_REG_DATE_REGEX = Regex("^\\d{1,2}-[А-Яа-яA-Za-z]+-\\d{2,4}")
        private val AGE_UNIT_PAIR_REGEX = Regex("(\\d+)\\s*([А-Яа-яA-Za-z]+\\.?)")
        private val SHORT_REG_DATE_EXPAND_REGEX = Regex("(\\d{1,2}-[А-Яа-яA-Za-z]+-)(\\d{2})(?!\\d)")
        private val DESC_YEAR_4_REGEX = Regex("Год(?:\\s+выпуска|\\s+издания)?\\s*[:\\-]\\s*((?:19|20)\\d{2})\\b", RegexOption.IGNORE_CASE)
        private val DESC_YEAR_2_REGEX = Regex("Год(?:\\s+выпуска|\\s+издания)?\\s*[:\\-]\\s*'?(\\d{2})\\b", RegexOption.IGNORE_CASE)
        private val BRACKETS_CAPTURE_REGEX = Regex("\\[(.*?)\\]")
        private val FOUR_DIGIT_YEAR_REGEX = Regex("\\b((?:19|20)\\d{2})\\b")
        private val REG_DATE_YEAR_REGEX = Regex("\\d{1,2}-[А-Яа-яA-Za-z]+-(\\d{2,4})")
        private val AGE_YEARS_REGEX = Regex("(\\d{1,2})\\s+(?:год|года|лет)")
        private val DESC_HEADER_REGEX = Regex("(?:^|\\s)Описание\\s*[:\\-]\\s*", RegexOption.IGNORE_CASE)
        private val SECTION_BREAK_REGEX = Regex("\\s+(Содержание|Треклист|Список произведений|Доп\\.? информация|Примечание)\\s*:?\\s+", RegexOption.IGNORE_CASE)
        private val MULTI_NEWLINE_REGEX = Regex("\\n{3,}")
        private val EXTRA_LABEL_REGEXES: List<Pair<String, Regex>> = listOf(
            "Издательство",
            "Переводчик",
            "Перевод",
            "Режиссёр",
            "Режиссер",
            "В ролях",
        ).map { label ->
            label to Regex(
                "$label\\s*[:\\-]\\s*(.+?)(?=\\s+(?:Год|Автор|Фамилия|Имя|Исполнитель|Жанр|Цикл|Номер|Издательство|Аудиокодек|Битрейт|Вид|Частота|Количество|Время|Описание)(?:\\s|:|$)|$)",
                RegexOption.IGNORE_CASE,
            )
        }

        internal fun cleanDuration(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val cut = trimmed.substringBefore("Описание").substringBefore("Доп.").trim()
            val timeMatch = DURATION_TIME_REGEX.find(cut)
            if (timeMatch != null) return timeMatch.value
            return cut.take(24).trim()
        }

        internal fun expandTwoDigitYear(twoDigits: Int): String {
            val full = if (twoDigits <= 35) 2000 + twoDigits else 1900 + twoDigits
            return full.toString()
        }

        internal fun normalizeEpochMillis(rawTimestamp: Long): Long = when {
            rawTimestamp <= 0L -> 0L
            rawTimestamp < 100_000_000_000L -> rawTimestamp * 1000L
            else -> rawTimestamp
        }

        internal fun computeOriginMinutes(registered: String, detailsUpdatedAtMs: Long): Long {
            val parsedAtMs = normalizeEpochMillis(detailsUpdatedAtMs)
            if (parsedAtMs <= 0L) return 0L
            val ageMin = parseRegisteredAgeMinutes(registered) ?: return 0L
            return ((parsedAtMs / 60_000L) - ageMin).coerceAtLeast(1L)
        }

        internal fun parseRegisteredAgeMinutes(raw: String): Long? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            if (EXPLICIT_REG_DATE_REGEX.containsMatchIn(text)) return null
            val matches = AGE_UNIT_PAIR_REGEX.findAll(text).toList()
            if (matches.isEmpty()) return null
            var totalMinutes = 0L
            var matchedAnyUnit = false
            for (m in matches) {
                val value = m.groupValues[1].toLongOrNull() ?: continue
                val unit = m.groupValues[2].lowercase()
                val mult = when {
                    unit.startsWith("год") || unit.startsWith("лет") -> 525_600L
                    unit.startsWith("месяц") -> 43_200L
                    unit.startsWith("недел") -> 10_080L
                    unit.startsWith("ден") || unit.startsWith("дня") || unit.startsWith("дне") -> 1_440L
                    unit.startsWith("час") -> 60L
                    unit.startsWith("мин") -> 1L
                    unit.startsWith("сек") -> 0L
                    else -> continue
                }
                totalMinutes += value * mult
                matchedAnyUnit = true
            }
            return if (matchedAnyUnit) totalMinutes else null
        }

        private fun pluralRu(n: Long, one: String, few: String, many: String): String {
            val mod100 = n % 100L
            val mod10 = n % 10L
            return when {
                mod100 in 11L..19L -> many
                mod10 == 1L -> one
                mod10 in 2L..4L -> few
                else -> many
            }
        }

        internal fun formatElapsedAge(totalMinutes: Long): String {
            if (totalMinutes < 1L) return "меньше минуты"
            if (totalMinutes < 60L) return "$totalMinutes мин."
            if (totalMinutes < 1_440L) {
                val hours = totalMinutes / 60L
                val mins = totalMinutes % 60L
                val hText = "$hours ${pluralRu(hours, "час", "часа", "часов")}"
                return if (mins > 0L) "$hText $mins мин." else hText
            }
            if (totalMinutes < 43_200L) {
                val days = totalMinutes / 1_440L
                val hours = (totalMinutes % 1_440L) / 60L
                val dText = "$days ${pluralRu(days, "день", "дня", "дней")}"
                return if (hours > 0L) "$dText $hours ${pluralRu(hours, "час", "часа", "часов")}" else dText
            }
            if (totalMinutes < 518_400L) {
                val months = totalMinutes / 43_200L
                val days = (totalMinutes % 43_200L) / 1_440L
                val mText = "$months ${pluralRu(months, "месяц", "месяца", "месяцев")}"
                return if (days > 0L) "$mText $days ${pluralRu(days, "день", "дня", "дней")}" else mText
            }
            val years = if (totalMinutes < 525_600L) 1L else totalMinutes / 525_600L
            val months = if (totalMinutes < 525_600L) 0L else ((totalMinutes % 525_600L) / 43_200L).coerceAtMost(11L)
            val yText = "$years ${pluralRu(years, "год", "года", "лет")}"
            return if (months > 0L) "$yText $months ${pluralRu(months, "месяц", "месяца", "месяцев")}" else yText
        }

        internal fun formatRegistered(
            raw: String,
            detailsUpdatedAtMs: Long = 0L,
            nowMillis: Long = System.currentTimeMillis(),
        ): String {
            val text = raw.trim()
            if (text.isEmpty()) return ""
            // Convert DD-Ммм-YY -> DD-Ммм-YYYY (e.g. 21-Май-05 -> 21-Май-2005)
            val expandedDate = SHORT_REG_DATE_EXPAND_REGEX.replace(text) { m ->
                val y = m.groupValues[2].toIntOrNull() ?: return@replace m.value
                "${m.groupValues[1]}${expandTwoDigitYear(y)}"
            }
            val parsedAtMs = normalizeEpochMillis(detailsUpdatedAtMs)
            if (parsedAtMs > 0L && nowMillis > parsedAtMs) {
                val parsedAgeMinutes = parseRegisteredAgeMinutes(text)
                if (parsedAgeMinutes != null) {
                    val elapsedMinutes = (nowMillis - parsedAtMs) / 60_000L
                    if (elapsedMinutes > 0L) {
                        return formatElapsedAge(parsedAgeMinutes + elapsedMinutes)
                    }
                }
            }
            return expandedDate
        }

        internal fun extractFourDigitYear(rawTitle: String, description: String, registered: String): String {
            // 1. Explicit "Год выпуска : 2005" or "'05" in description
            val descMatch4 = DESC_YEAR_4_REGEX.find(description)
            if (descMatch4 != null) return descMatch4.groupValues[1]

            val descMatch2 = DESC_YEAR_2_REGEX.find(description)
            if (descMatch2 != null) {
                descMatch2.groupValues[1].toIntOrNull()?.let { return expandTwoDigitYear(it) }
            }

            // 2. Bracketed metadata in rawTitle: [..., 2005, ...]
            val brackets = BRACKETS_CAPTURE_REGEX.find(rawTitle)?.groupValues?.get(1).orEmpty()
            val titleYear4 = FOUR_DIGIT_YEAR_REGEX.find(brackets)
                ?: FOUR_DIGIT_YEAR_REGEX.find(rawTitle)
            if (titleYear4 != null) return titleYear4.groupValues[1]

            // 3. Date DD-Ммм-YY in registered
            val regMatch = REG_DATE_YEAR_REGEX.find(registered)
            if (regMatch != null) {
                val rawY = regMatch.groupValues[1]
                if (rawY.length == 4) return rawY
                rawY.toIntOrNull()?.let { return expandTwoDigitYear(it) }
            }

            // 4. Relative age in registered ("19 лет", "5 лет 7 месяцев")
            val ageYears = AGE_YEARS_REGEX.find(registered)?.groupValues?.get(1)?.toIntOrNull()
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
            val descMatch = DESC_HEADER_REGEX.find(text)
            if (descMatch != null) {
                val beforeDesc = text.substring(0, descMatch.range.first).trim()
                val afterDesc = text.substring(descMatch.range.last + 1).trim()
                val extraLines = mutableListOf<String>()
                for ((label, regex) in EXTRA_LABEL_REGEXES) {
                    val m = regex.find(beforeDesc)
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
            text = SECTION_BREAK_REGEX
                .replace(text) { m -> "\n\n**${m.groupValues[1]}:**\n" }

            return text.replace(MULTI_NEWLINE_REGEX, "\n\n").trim()
        }

        fun compressImageToWebp400(rawBytes: ByteArray, maxPx: Int = 400, quality: Int = 35): ByteArray? {
            if (rawBytes.isEmpty()) return null
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
                val srcW = bounds.outWidth
                val srcH = bounds.outHeight
                if (srcW <= 0 || srcH <= 0) return@runCatching null

                var sample = 1
                while (maxOf(srcW / sample, srcH / sample) > maxPx * 2) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                    ?: return@runCatching null

                var scaled: Bitmap = decoded
                try {
                    val maxSide = maxOf(decoded.width, decoded.height)
                    if (maxSide > maxPx) {
                        val scale = maxPx.toFloat() / maxSide.toFloat()
                        val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
                        val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
                        scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                    }
                    val out = java.io.ByteArrayOutputStream()
                    val ok = scaled.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality.coerceIn(1, 100), out)
                    if (!ok) return@runCatching null
                    out.toByteArray()
                } finally {
                    if (scaled !== decoded) {
                        scaled.recycle()
                    }
                    decoded.recycle()
                }
            }.getOrNull()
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
