package com.rubooks.app.data.library

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Environment
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.LocalChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

object AudioFileFormats {
    val AUDIO_EXTENSIONS = setOf("mp3", "m4b", "m4a", "ogg", "opus", "flac", "wav", "aac", "wma")
    private val COVER_NAMES = listOf("cover", "folder", "front", "art", "poster")
    private val COVER_EXTS = listOf("webp", "jpg", "jpeg", "png")
    val PART_DIR_REGEX = Regex(
        "^(?:cd|disc|disk|part|диск|часть|том)\\s*[-_.]?\\s*\\d+|\\d{1,3}$",
        RegexOption.IGNORE_CASE,
    )

    fun isArtworkDirName(name: String): Boolean {
        val clean = name.trim()
        return clean.equals("covers", ignoreCase = true) ||
            clean.equals("artwork", ignoreCase = true) ||
            clean.equals("обложка", ignoreCase = true)
    }

    fun isAudioFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTENSIONS
    }

    fun isImageFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in COVER_EXTS
    }

    fun coverPriorityScore(name: String): Int {
        val base = name.substringBeforeLast('.', "").lowercase()
        val ext = name.substringAfterLast('.', "").lowercase()
        val nameScore = when {
            base in COVER_NAMES || base == "обложка" -> 0
            base.contains("cover") || base.contains("облож") || base.contains("front") -> 1
            base.contains("back") || base.contains("cd") || base.contains("disc") -> 3
            else -> 2
        }
        val extScore = when (ext) {
            "jpg", "jpeg" -> 0
            "png" -> 1
            else -> 2
        }
        return nameScore * 10 + extScore
    }

    fun findFolderCover(dir: File): File? {
        if (!dir.exists() || !dir.isDirectory) return null
        for (name in COVER_NAMES) {
            for (ext in COVER_EXTS) {
                val f = File(dir, "$name.$ext")
                if (f.exists() && f.isFile && f.length() > 0) return f
            }
        }
        val entries = dir.listFiles().orEmpty()
        entries
            .filter { it.isFile && isImageFile(it.name) && it.length() > 512L }
            .minByOrNull { coverPriorityScore(it.name) }
            ?.let { return it }

        // Look inside depth-1 cover subfolders (e.g. Covers/, Оформление/) without audio tracks
        val subDirs = entries.filter { it.isDirectory && !it.name.startsWith(".") }
        for (sub in subDirs) {
            val subChildren = sub.listFiles().orEmpty()
            val hasAudio = subChildren.any { it.isFile && isAudioFile(it.name) }
            if (!hasAudio) {
                subChildren
                    .filter { it.isFile && isImageFile(it.name) && it.length() > 512L }
                    .minByOrNull { coverPriorityScore(it.name) }
                    ?.let { return it }
            }
        }
        return null
    }

    fun naturalCompare(a: String, b: String): Int {
        val chunkA = splitNatural(a.lowercase())
        val chunkB = splitNatural(b.lowercase())
        val count = minOf(chunkA.size, chunkB.size)
        for (i in 0 until count) {
            val partA = chunkA[i]
            val partB = chunkB[i]
            val numA = partA.toLongOrNull()
            val numB = partB.toLongOrNull()
            val cmp = if (numA != null && numB != null) {
                numA.compareTo(numB)
            } else {
                partA.compareTo(partB)
            }
            if (cmp != 0) return cmp
        }
        return chunkA.size.compareTo(chunkB.size)
    }

    private fun splitNatural(text: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < text.length) {
            val isDigit = text[i].isDigit()
            val start = i
            while (i < text.length && text[i].isDigit() == isDigit) {
                i++
            }
            out.add(text.substring(start, i))
        }
        return out
    }

    fun relativeParentDir(rootDir: File, file: File): String {
        val parent = file.parentFile ?: return ""
        val rootNorm = rootDir.absolutePath.replace('\\', '/').trimEnd('/')
        val parentNorm = parent.absolutePath.replace('\\', '/').trimEnd('/')
        if (parentNorm == rootNorm) return ""
        val prefix = "$rootNorm/"
        if (parentNorm.startsWith(prefix)) {
            return parentNorm.removePrefix(prefix).trim('/')
        }
        val rootCanon = runCatching { rootDir.canonicalPath.replace('\\', '/').trimEnd('/') }.getOrNull()
        val parentCanon = runCatching { parent.canonicalPath.replace('\\', '/').trimEnd('/') }.getOrNull()
        if (rootCanon != null && parentCanon != null) {
            if (parentCanon == rootCanon) return ""
            val canonPrefix = "$rootCanon/"
            if (parentCanon.startsWith(canonPrefix)) {
                return parentCanon.removePrefix(canonPrefix).trim('/')
            }
        }
        return ""
    }

    fun chapterDisplayTitle(bookDir: File, file: File): String {
        val relDir = relativeParentDir(bookDir, file)
        val baseName = file.nameWithoutExtension
        return if (relDir.isEmpty()) baseName else "$relDir / $baseName"
    }
}

class LibraryScanner(
    private val context: Context,
    private val catalogRepository: CatalogRepository,
    private val userDatabase: UserDatabase,
) {
    fun defaultDownloadRoot(): File {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, "RuBooks/Books").apply { mkdirs() }
    }

    suspend fun scanBooks(
        extraFolders: List<String>,
        downloadFolderPath: String? = null,
        matchWithCatalog: Boolean = true,
        onProgress: ((current: Int, total: Int) -> Unit)? = null,
    ): List<LocalBook> = withContext(Dispatchers.IO) {
        val progressMap = userDatabase.getAllProgress()
        val savedTorrents = userDatabase.getSavedTorrents()
        val homeBooks = userDatabase.getHomeBooks()
        val managedTasks = runCatching { userDatabase.getManagedTasks() }.getOrDefault(emptyList())
        val roots = buildList {
            if (!downloadFolderPath.isNullOrBlank()) {
                add(File(downloadFolderPath))
            }
            add(defaultDownloadRoot())
            context.getExternalFilesDir("Books")?.let { add(it) }
            add(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "JabookAudio"))
            extraFolders.map { File(it) }.forEach { add(it) }
        }.filter { it.exists() && it.isDirectory }.distinctBy { it.absolutePath }

        val bookDirs = linkedSetOf<File>()
        for (root in roots) {
            collectAudioDirectories(root, depth = 0, out = bookDirs)
        }

        val seenBookIds = HashSet<String>()
        val books = mutableListOf<LocalBook>()
        val totalDirs = bookDirs.size
        var processedDirs = 0
        for (dir in bookDirs) {
            processedDirs++
            onProgress?.invoke(processedDirs, totalDirs)
            val audioFiles = collectLocalBookAudioFiles(dir)
            if (audioFiles.isEmpty()) continue

            val dirName = dir.name
            val selfMatch = TOPIC_DIR_REGEX.matchEntire(dirName)
            val bracketTopicId = TOPIC_BRACKET_SUFFIX_REGEX.find(dirName)?.groupValues?.get(1)
            val parentMatch = dir.parentFile?.name?.let { TOPIC_DIR_REGEX.matchEntire(it) }
            val dirReaderHint = com.rubooks.app.data.model.LocalBookMatcher.extractReaderHintFromPath(dirName)
            val savedMatch = savedTorrents.firstOrNull { rec ->
                rec.savePath == dir.absolutePath ||
                    dir.absolutePath.startsWith(rec.savePath.trimEnd(File.separatorChar) + File.separatorChar)
            }
            val homeMatch = homeBooks.firstOrNull { hb ->
                !hb.localPath.isNullOrBlank() && (
                    hb.localPath == dir.absolutePath ||
                        dir.absolutePath.startsWith(hb.localPath.trimEnd(File.separatorChar) + File.separatorChar)
                    )
            }
            val cleanDirLeaf = dirName.replace(BRACKET_TAIL_REGEX, "").trim()
            val managedMatch = managedTasks.firstOrNull { mt ->
                val localMatchOk = mt.localPath.isNotBlank() && (
                    dir.absolutePath == mt.localPath ||
                        dir.absolutePath.startsWith(mt.localPath.trimEnd(File.separatorChar) + File.separatorChar)
                    )
                val smbLeaf = mt.smbRelativePath.substringAfterLast('/').substringAfterLast('\\').trim()
                val titleClean = mt.title.trim()
                val allowStripBrackets = dirReaderHint.isBlank()
                localMatchOk ||
                    (smbLeaf.isNotEmpty() && (
                        dir.name.equals(smbLeaf, ignoreCase = true) ||
                            (allowStripBrackets && cleanDirLeaf.equals(smbLeaf, ignoreCase = true))
                        )) ||
                    (allowStripBrackets && titleClean.isNotEmpty() && cleanDirLeaf.equals(titleClean, ignoreCase = true))
            }

            val explicitTopicId = selfMatch?.groupValues?.get(1)
                ?: bracketTopicId
                ?: parentMatch?.groupValues?.get(1)
                ?: savedMatch?.topicId
                ?: homeMatch?.topicId
                ?: managedMatch?.topicId
            val rawTitle = selfMatch?.groupValues?.get(2)?.replace('_', ' ')
                ?: savedMatch?.title
                ?: homeMatch?.title
                ?: managedMatch?.title
                ?: parentMatch?.groupValues?.get(2)?.replace('_', ' ')
                ?: dirName

            val firstAudioPath = audioFiles.firstOrNull()?.absolutePath
            var tagAuthor = ""
            var tagAlbum = ""
            var catalogMatch = if (matchWithCatalog && explicitTopicId != null) {
                catalogRepository.getBookById(explicitTopicId)
            } else {
                null
            }
            if (matchWithCatalog && catalogMatch == null) {
                catalogMatch = catalogRepository.findBestMatchForLocalBook(
                    title = rawTitle,
                    author = managedMatch?.author.orEmpty(),
                    folderPath = dir.absolutePath,
                )
                if (catalogMatch == null && !firstAudioPath.isNullOrBlank()) {
                    val tags = EmbeddedCoverExtractor.readAudioMetadataHint(firstAudioPath)
                    tagAuthor = tags.first
                    tagAlbum = tags.second
                    if (tagAuthor.isNotBlank() || tagAlbum.isNotBlank()) {
                        catalogMatch = catalogRepository.findBestMatchForLocalBook(
                            title = tagAlbum.ifBlank { rawTitle },
                            author = tagAuthor,
                            folderPath = dir.absolutePath,
                        )
                    }
                }
            }

            val resolvedTopicId = explicitTopicId ?: catalogMatch?.topicId
            val bookId = resolveUniqueBookId(explicitTopicId, dir.absolutePath, seenBookIds)
            val localCoverFile = EmbeddedCoverExtractor.resolveLocalOrEmbeddedCover(
                context = context,
                bookDir = dir,
                firstAudioPath = firstAudioPath,
                bookKey = bookId,
            )
            val catalogCover = if (matchWithCatalog) {
                resolvedTopicId?.let { catalogRepository.resolveLocalCoverModel(it) }
                    ?: catalogMatch?.coverModel
                    ?: resolvedTopicId?.let { catalogRepository.resolveBestCoverModel(it, catalogMatch?.coverUrl) }
            } else {
                null
            }

            val savedProgress = progressMap[bookId] ?: progressMap[dir.absolutePath]

            val chapters = audioFiles.mapIndexed { idx, file ->
                LocalChapter(
                    index = idx,
                    title = AudioFileFormats.chapterDisplayTitle(dir, file),
                    filePath = file.absolutePath,
                    sizeBytes = file.length(),
                )
            }

            val latestFileMtime = audioFiles.maxOfOrNull { it.lastModified() } ?: 0L
            books.add(
                LocalBook(
                    id = bookId,
                    title = catalogMatch?.title ?: rawTitle,
                    author = catalogMatch?.author?.takeIf { it.isNotBlank() } ?: managedMatch?.author ?: tagAuthor,
                    performer = catalogMatch?.performer?.takeIf { it.isNotBlank() } ?: dirReaderHint,
                    folderPath = dir.absolutePath,
                    coverModel = localCoverFile ?: catalogCover,
                    chapters = chapters,
                    lastChapterIndex = savedProgress?.lastChapterIndex?.coerceIn(0, (chapters.size - 1).coerceAtLeast(0)) ?: 0,
                    lastPositionMs = savedProgress?.lastPositionMs ?: 0L,
                    updatedAtMs = savedProgress?.updatedAtMs ?: maxOf(dir.lastModified(), latestFileMtime),
                    isIncompleteTorrent = savedMatch != null && !savedMatch.isFinished,
                    matchedTopicId = resolvedTopicId,
                ),
            )
        }

        books.sortedByDescending { it.updatedAtMs }
    }

    companion object {
        private val TOPIC_DIR_REGEX = Regex("^(\\d{4,9})_(.+)$")
        private val TOPIC_BRACKET_SUFFIX_REGEX = Regex("\\s\\[(\\d{5,9})]\\s*$")
        private val BRACKET_TAIL_REGEX = Regex("\\s*\\[[^\\]]*]\\s*$")

        internal fun resolveUniqueBookId(
            explicitTopicId: String?,
            folderPath: String,
            seenBookIds: MutableSet<String>,
        ): String {
            if (!explicitTopicId.isNullOrBlank() && seenBookIds.add(explicitTopicId)) {
                return explicitTopicId
            }
            seenBookIds.add(folderPath)
            return folderPath
        }

        private fun hasAudioInside(dir: File, maxDepth: Int): Boolean {
            if (maxDepth < 0 || !dir.isDirectory) return false
            val children = dir.listFiles() ?: return false
            if (children.any { it.isFile && AudioFileFormats.isAudioFile(it.name) && it.length() > 0 }) {
                return true
            }
            if (maxDepth == 0) return false
            return children.any { child ->
                child.isDirectory &&
                    !child.name.startsWith(".") &&
                    hasAudioInside(child, maxDepth - 1)
            }
        }

        internal fun collectAudioDirectories(dir: File, depth: Int, out: MutableSet<File>) {
            if (depth > 4) return
            val children = dir.listFiles() ?: return
            val hasDirectAudio = children.any {
                it.isFile && AudioFileFormats.isAudioFile(it.name) && it.length() > 0
            }
            val subDirs = children.filter {
                it.isDirectory && !it.name.startsWith(".") && !it.name.equals("@eaDir", ignoreCase = true)
            }
            val partSubs = subDirs.filter { AudioFileFormats.PART_DIR_REGEX.matches(it.name.trim()) }
            val nonPartSubs = subDirs.filterNot {
                AudioFileFormats.PART_DIR_REGEX.matches(it.name.trim()) || AudioFileFormats.isArtworkDirName(it.name)
            }
            val treatAsMultiDiscBook = depth >= 1 &&
                !hasDirectAudio &&
                partSubs.isNotEmpty() &&
                nonPartSubs.isEmpty() &&
                partSubs.any { hasAudioInside(it, maxDepth = 2) }

            if (hasDirectAudio || treatAsMultiDiscBook) {
                out.add(dir)
                for (sub in nonPartSubs) {
                    collectAudioDirectories(sub, depth + 1, out)
                }
            } else {
                for (sub in subDirs) {
                    if (AudioFileFormats.isArtworkDirName(sub.name)) continue
                    collectAudioDirectories(sub, depth + 1, out)
                }
            }
        }

        internal fun collectLocalBookAudioFiles(bookDir: File): List<File> {
            val children = bookDir.listFiles() ?: return emptyList()
            val collected = mutableListOf<File>()
            children.filterTo(collected) {
                it.isFile && AudioFileFormats.isAudioFile(it.name) && it.length() > 0
            }
            val partSubs = children.filter {
                it.isDirectory &&
                    !it.name.startsWith(".") &&
                    AudioFileFormats.PART_DIR_REGEX.matches(it.name.trim())
            }
            for (sub in partSubs) {
                collectSubAudioFiles(sub, maxDepth = 2, out = collected)
            }
            val rootPrefix = bookDir.absolutePath.trimEnd(File.separatorChar) + File.separatorChar
            return collected
                .distinctBy { it.absolutePath }
                .sortedWith { f1, f2 ->
                    val r1 = f1.absolutePath.removePrefix(rootPrefix)
                    val r2 = f2.absolutePath.removePrefix(rootPrefix)
                    AudioFileFormats.naturalCompare(r1, r2)
                }
        }

        private fun collectSubAudioFiles(dir: File, maxDepth: Int, out: MutableList<File>) {
            val children = dir.listFiles() ?: return
            children.filterTo(out) {
                it.isFile && AudioFileFormats.isAudioFile(it.name) && it.length() > 0
            }
            if (maxDepth <= 0) return
            for (child in children) {
                if (child.isDirectory && !child.name.startsWith(".") && !AudioFileFormats.isArtworkDirName(child.name)) {
                    collectSubAudioFiles(child, maxDepth - 1, out)
                }
            }
        }
    }
}

object EmbeddedCoverExtractor {
    private val PRIORITY_COVER_REGEX = Regex("^(cover|folder|front|art|poster|обложка)\\.(jpe?g|png|webp)$", RegexOption.IGNORE_CASE)

    fun resolveLocalOrEmbeddedCover(
        context: Context,
        bookDir: File?,
        firstAudioPath: String?,
        bookKey: String,
    ): File? {
        if (bookDir != null) {
            AudioFileFormats.findFolderCover(bookDir)?.let { return it }
            val parent = bookDir.parentFile
            if (parent != null) {
                // Only use parent cover if priority named (cover.jpg) or parent is clearly the single book root (e.g. parent of CD1/CD2)
                val parentPriority = parent.listFiles()?.firstOrNull {
                    it.isFile && PRIORITY_COVER_REGEX.matches(it.name) && it.length() > 512L
                }
                if (parentPriority != null) return parentPriority
            }
        }
        if (!firstAudioPath.isNullOrBlank()) {
            return extractFromAudioFile(context, firstAudioPath, bookKey)
        }
        return null
    }

    fun extractFromAudioFile(
        context: Context,
        audioPath: String,
        cacheKey: String,
    ): File? {
        val file = File(audioPath)
        if (!file.exists() || !file.isFile) return null
        val cacheDir = File(context.cacheDir, "embedded_covers").apply { mkdirs() }
        val hash = sha256Hex("${cacheKey}|${file.length()}")
        val cached = File(cacheDir, "$hash.jpg")
        if (cached.exists() && cached.length() > 0L) {
            if (isValidImageFile(cached)) return cached
            runCatching { cached.delete() }
        }

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val bytes = retriever.embeddedPicture
            if (bytes != null && bytes.size > 256 && isValidImageBytes(bytes)) {
                val tmp = File(cacheDir, "$hash.tmp")
                FileOutputStream(tmp).use { it.write(bytes) }
                if (cached.exists()) cached.delete()
                if (!tmp.renameTo(cached)) {
                    tmp.copyTo(cached, overwrite = true)
                    tmp.delete()
                }
                cached
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun isValidImageBytes(bytes: ByteArray): Boolean = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        opts.outWidth > 0 && opts.outHeight > 0
    }.getOrDefault(false)

    private fun isValidImageFile(file: File): Boolean = runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        opts.outWidth > 0 && opts.outHeight > 0
    }.getOrDefault(false)

    fun readAudioMetadataHint(audioPath: String?): Pair<String, String> {
        if (audioPath.isNullOrBlank()) return "" to ""
        val file = File(audioPath)
        if (!file.exists() || !file.isFile) return "" to ""
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val artist = (
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ).orEmpty().trim()
            val album = (
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                    ?: retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ).orEmpty().trim()
            artist to album
        } catch (_: Throwable) {
            "" to ""
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun sha256Hex(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }
}
