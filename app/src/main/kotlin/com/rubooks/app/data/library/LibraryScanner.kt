package com.rubooks.app.data.library

import android.content.Context
import android.os.Environment
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.LocalChapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object AudioFileFormats {
    val AUDIO_EXTENSIONS = setOf("mp3", "m4b", "m4a", "ogg", "opus", "flac", "wav", "aac", "wma")
    private val COVER_NAMES = listOf("cover", "folder", "front", "art", "poster")
    private val COVER_EXTS = listOf("webp", "jpg", "jpeg", "png")

    fun isAudioFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTENSIONS
    }

    fun findFolderCover(dir: File): File? {
        for (name in COVER_NAMES) {
            for (ext in COVER_EXTS) {
                val f = File(dir, "$name.$ext")
                if (f.exists() && f.isFile && f.length() > 0) return f
            }
        }
        return dir.listFiles()?.firstOrNull {
            it.isFile && it.extension.lowercase() in COVER_EXTS && it.length() > 0
        }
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
    ): List<LocalBook> = withContext(Dispatchers.IO) {
        val progressMap = userDatabase.getAllProgress()
        val savedTorrents = userDatabase.getSavedTorrents()
        val homeBooks = userDatabase.getHomeBooks()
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

        val books = mutableListOf<LocalBook>()
        for (dir in bookDirs) {
            val audioFiles = dir.listFiles()
                ?.filter { it.isFile && AudioFileFormats.isAudioFile(it.name) && it.length() > 0 }
                ?.sortedWith { f1, f2 -> AudioFileFormats.naturalCompare(f1.name, f2.name) }
                .orEmpty()

            if (audioFiles.isEmpty()) continue

            val dirName = dir.name
            val topicRegex = Regex("^(\\d{4,9})_(.+)$")
            val selfMatch = topicRegex.matchEntire(dirName)
            val parentMatch = dir.parentFile?.name?.let { topicRegex.matchEntire(it) }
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

            val topicId = selfMatch?.groupValues?.get(1)
                ?: parentMatch?.groupValues?.get(1)
                ?: savedMatch?.topicId
                ?: homeMatch?.topicId
            val rawTitle = selfMatch?.groupValues?.get(2)?.replace('_', ' ')
                ?: savedMatch?.title
                ?: homeMatch?.title
                ?: parentMatch?.groupValues?.get(2)?.replace('_', ' ')
                ?: dirName

            val catalogMatch = if (topicId != null) catalogRepository.getBookById(topicId) else null
            val coverFile = AudioFileFormats.findFolderCover(dir)
                ?: dir.parentFile?.let { AudioFileFormats.findFolderCover(it) }
                ?: topicId?.let { catalogRepository.resolveLocalCoverModel(it) }

            val bookId = topicId ?: dir.absolutePath
            val savedProgress = progressMap[bookId] ?: progressMap[dir.absolutePath]

            val chapters = audioFiles.mapIndexed { idx, file ->
                LocalChapter(
                    index = idx,
                    title = file.nameWithoutExtension,
                    filePath = file.absolutePath,
                    sizeBytes = file.length(),
                )
            }

            books.add(
                LocalBook(
                    id = bookId,
                    title = catalogMatch?.title ?: rawTitle,
                    author = catalogMatch?.author ?: "",
                    performer = catalogMatch?.performer ?: "",
                    folderPath = dir.absolutePath,
                    coverModel = coverFile ?: catalogMatch?.coverModel,
                    chapters = chapters,
                    lastChapterIndex = savedProgress?.lastChapterIndex?.coerceIn(0, (chapters.size - 1).coerceAtLeast(0)) ?: 0,
                    lastPositionMs = savedProgress?.lastPositionMs ?: 0L,
                    updatedAtMs = savedProgress?.updatedAtMs ?: dir.lastModified(),
                ),
            )
        }

        books.sortedByDescending { it.updatedAtMs }
    }

    private fun collectAudioDirectories(dir: File, depth: Int, out: MutableSet<File>) {
        if (depth > 3) return
        val children = dir.listFiles() ?: return
        val hasDirectAudio = children.any { it.isFile && AudioFileFormats.isAudioFile(it.name) }
        if (hasDirectAudio) {
            out.add(dir)
        }
        for (child in children) {
            if (child.isDirectory && !child.name.startsWith(".")) {
                collectAudioDirectories(child, depth + 1, out)
            }
        }
    }
}
