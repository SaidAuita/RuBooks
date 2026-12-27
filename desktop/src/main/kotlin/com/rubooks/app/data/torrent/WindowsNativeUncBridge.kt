package com.rubooks.app.data.torrent

import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.model.RemoteServerAudioFile
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.settings.SmbWatchConfig
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

/**
 * Нативный мост к ядру SMB3 Windows 11 (UNC `\\host\share`), использующий текущую авторизованную сессию
 * пользователя Windows (SSPI / Kerberos / NTLMv2) без необходимости передачи пароля учётной записи Windows в SMBJ.
 */
object WindowsNativeUncBridge {

    private fun normalizeSubPath(raw: String): String =
        raw.trim().trim('\\', '/').replace('/', '\\')

    private fun joinRel(dir: String, child: String): String =
        if (dir.isBlank()) child else "$dir\\$child"

    private fun isArtworkDirName(name: String): Boolean {
        val lower = name.trim().lowercase()
        return lower in setOf("covers", "cover", "artwork", "scans", "scan", "images", "art", "booklet")
    }

    /**
     * Возвращает корневую директорию UNC-шары `\\host\share`, если Windows уже имеет к ней прямой доступ.
     */
    fun resolveAccessibleShareRoot(config: SmbWatchConfig): File? {
        if (!config.isValid) return null
        val host = config.host.trim().trim('\\', '/')
        val share = config.share.trim().trim('\\', '/')
        if (host.isEmpty() || share.isEmpty()) return null
        val shareRoot = File("\\\\$host\\$share")
        return runCatching {
            if (shareRoot.exists() && shareRoot.isDirectory) shareRoot else null
        }.getOrNull()
    }

    fun shouldPreferNativeUnc(config: SmbWatchConfig): Boolean {
        // Если логин/пароль пустые (доступ через учётную запись Windows) и шара открывается ядром Windows — используем UNC сразу
        return (config.username.isBlank() && config.password.isEmpty()) && resolveAccessibleShareRoot(config) != null
    }

    fun testConnection(config: SmbWatchConfig): Result<String>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val subDir = normalizeSubPath(config.subPath)
            val targetDir = if (subDir.isEmpty()) shareRoot else File(shareRoot, subDir)
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                error("Папка «$subDir» не найдена внутри ${config.share}")
            }
            val probe = File(targetDir, ".rubooks_probe_${System.currentTimeMillis()}.tmp")
            FileOutputStream(probe).use { out ->
                out.write("ok".toByteArray(Charsets.UTF_8))
                out.flush()
            }
            probe.delete()
            val count = targetDir.list()?.size ?: 0
            "Подключено к ${config.formattedUncPath()} • файлов: $count • запись доступна"
        }
    }

    fun testReadFolder(config: SmbWatchConfig): Result<String>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val subDir = normalizeSubPath(config.subPath)
            val targetDir = if (subDir.isEmpty()) shareRoot else File(shareRoot, subDir)
            if (!targetDir.exists() || !targetDir.isDirectory) {
                error("Папка «$subDir» не найдена внутри ${config.share}")
            }
            val list = targetDir.list() ?: error("Нет прав чтения ${targetDir.path}")
            "Подключено к ${config.formattedUncPath()} • элементов: ${list.size}"
        }
    }

    fun ensureDirectory(config: SmbWatchConfig, extraSubPath: String): Boolean? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val full = listOf(normalizeSubPath(config.subPath), normalizeSubPath(extraSubPath))
                .filter { it.isNotEmpty() }
                .joinToString("\\")
            val dir = if (full.isEmpty()) shareRoot else File(shareRoot, full)
            dir.exists() || dir.mkdirs()
        }.getOrDefault(false)
    }

    fun writeMagnetFile(config: SmbWatchConfig, fileName: String, payload: ByteArray): Result<String>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val subDir = normalizeSubPath(config.subPath)
            val dir = if (subDir.isEmpty()) shareRoot else File(shareRoot, subDir).apply { mkdirs() }
            val target = File(dir, fileName)
            target.writeBytes(payload)
            "${config.formattedUncPath()}\\$fileName"
        }
    }

    fun uploadFilesToShare(
        config: SmbWatchConfig,
        files: List<SmbUploadFileSpec>,
        skipIfSameSize: Boolean,
        parentJob: Job?,
        onProgress: (uploadedBytes: Long, totalBytes: Long, filesDone: Int, totalFiles: Int, speedBps: Long, currentFileName: String) -> Unit,
    ): Result<Long>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val totalBytes = files.sumOf { it.localFile.length().coerceAtLeast(0L) }.coerceAtLeast(1L)
            var uploaded = 0L
            var done = 0
            val buf = ByteArray(64 * 1024)
            val startNs = System.nanoTime()
            var lastReportMs = 0L
            if (files.isNotEmpty()) {
                onProgress(0L, totalBytes, 0, files.size, 0L, files.first().localFile.name)
            }

            for (spec in files) {
                parentJob?.ensureActive()
                val curName = spec.localFile.name
                val rel = normalizeSubPath(spec.remoteRelativePath)
                val dst = File(shareRoot, rel)
                dst.parentFile?.mkdirs()
                val srcLen = spec.localFile.length()
                if (skipIfSameSize && dst.exists() && dst.length() == srcLen && srcLen > 0L) {
                    uploaded += srcLen
                    done++
                    onProgress(uploaded, totalBytes, done, files.size, 0L, curName)
                    continue
                }
                FileInputStream(spec.localFile).use { inp ->
                    FileOutputStream(dst).use { out ->
                        while (true) {
                            parentJob?.ensureActive()
                            val r = inp.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                            uploaded += r
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 250L) {
                                lastReportMs = now
                                val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                                onProgress(uploaded, totalBytes, done, files.size, (uploaded / sec).toLong(), curName)
                            }
                        }
                        out.flush()
                    }
                }
                done++
                val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                onProgress(uploaded, totalBytes, done, files.size, (uploaded / sec).toLong(), curName)
            }
            uploaded
        }
    }

    fun scanDirectoryTree(
        config: SmbWatchConfig,
        sourceId: String?,
        cachedByRelPath: Map<String, RemoteServerBook>,
        forceFullScan: Boolean,
        skipTempFiles: Boolean,
        parentJob: Job?,
        onProgress: (foldersScanned: Int, booksFound: Int) -> Unit,
    ): Result<List<RemoteServerBook>>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val normalizedRoot = normalizeSubPath(config.subPath)
            val rootDir = if (normalizedRoot.isEmpty()) shareRoot else File(shareRoot, normalizedRoot)
            if (!rootDir.exists() || !rootDir.isDirectory) {
                error("Папка «$normalizedRoot» не найдена на ${config.host}")
            }

            val partDirRegex = AudioFileFormats.PART_DIR_REGEX
            val results = mutableListOf<RemoteServerBook>()
            var foldersScanned = 0

            fun folderLabelFor(bookRel: String): String {
                val trimmedBook = normalizeSubPath(bookRel)
                val relFromRoot = if (normalizedRoot.isNotEmpty() && trimmedBook.startsWith("$normalizedRoot\\")) {
                    trimmedBook.substring(normalizedRoot.length + 1)
                } else if (trimmedBook == normalizedRoot) {
                    ""
                } else {
                    trimmedBook
                }
                val parent = relFromRoot.substringBeforeLast('\\', "")
                return if (parent.isBlank() || parent == relFromRoot) "" else parent.replace("\\", " / ")
            }

            fun collectSubAudio(
                dirFile: File,
                dirRelPath: String,
                depth: Int,
                out: MutableList<RemoteServerAudioFile>,
                maxModifiedOut: LongArray,
                bestCoverOut: Array<String?>,
                bestCoverScoreOut: IntArray,
            ): Boolean {
                if (depth > 3) return false
                val children = dirFile.listFiles() ?: return false
                for (child in children) {
                    val name = child.name
                    if (name == "." || name == "..") continue
                    val lower = name.lowercase()
                    if (lower.endsWith(".!qb") || lower.endsWith(".part") || lower.endsWith(".!ut") || lower.endsWith(".crdownload")) {
                        return true
                    }
                    val mtime = child.lastModified()
                    if (mtime > maxModifiedOut[0]) maxModifiedOut[0] = mtime
                    val childRel = joinRel(dirRelPath, name)
                    if (child.isDirectory) {
                        if (collectSubAudio(child, childRel, depth + 1, out, maxModifiedOut, bestCoverOut, bestCoverScoreOut)) {
                            return true
                        }
                    } else {
                        val len = child.length()
                        if (AudioFileFormats.isAudioFile(name) && len > 0L) {
                            out.add(RemoteServerAudioFile(relativePath = childRel, name = name, sizeBytes = len))
                        } else if (AudioFileFormats.isImageFile(name) && len > 512L) {
                            val score = AudioFileFormats.coverPriorityScore(name) + depth * 5
                            if (score < bestCoverScoreOut[0]) {
                                bestCoverScoreOut[0] = score
                                bestCoverOut[0] = childRel
                            }
                        }
                    }
                }
                return false
            }

            fun walkDir(
                dirFile: File,
                dirRel: String,
                dirName: String,
                dirMtime: Long,
                depth: Int,
                inheritedCover: String?,
            ) {
                parentJob?.ensureActive()
                if (depth > 5) return
                val cached = if (!forceFullScan && depth > 0) cachedByRelPath[dirRel] else null
                if (cached != null &&
                    cached.isDirectory &&
                    cached.dirModifiedAtMs > 0L &&
                    cached.dirModifiedAtMs == dirMtime &&
                    cached.files.isNotEmpty()
                ) {
                    results.add(cached.copy(sourceId = sourceId))
                    foldersScanned++
                    if (foldersScanned % 5 == 0) onProgress(foldersScanned, results.size)
                    return
                }

                val entries = (dirFile.listFiles()?.asList() ?: emptyList()).filter {
                    !it.name.startsWith(".") && !it.name.equals("@eaDir", ignoreCase = true)
                }
                foldersScanned++

                val directAudio = mutableListOf<RemoteServerAudioFile>()
                val subDirs = mutableListOf<File>()
                var bestCover: String? = null
                var bestCoverScore = Int.MAX_VALUE
                var maxMtime = dirMtime
                var hasDirectTemp = false

                for (e in entries) {
                    val name = e.name
                    val lower = name.lowercase()
                    if (skipTempFiles &&
                        (lower.endsWith(".!qb") || lower.endsWith(".part") || lower.endsWith(".!ut") || lower.endsWith(".crdownload"))
                    ) {
                        hasDirectTemp = true
                    }
                    val mtime = e.lastModified()
                    if (mtime > maxMtime) maxMtime = mtime
                    val childRel = joinRel(dirRel, name)
                    if (e.isDirectory) {
                        subDirs.add(e)
                    } else {
                        val len = e.length()
                        if (AudioFileFormats.isAudioFile(name) && len > 0L) {
                            directAudio.add(RemoteServerAudioFile(relativePath = childRel, name = name, sizeBytes = len))
                        } else if (AudioFileFormats.isImageFile(name) && len > 512L) {
                            val score = AudioFileFormats.coverPriorityScore(name)
                            if (score < bestCoverScore) {
                                bestCoverScore = score
                                bestCover = childRel
                            }
                        }
                    }
                }
                if (bestCover == null) bestCover = inheritedCover

                val partSubs = subDirs.filter { partDirRegex.matches(it.name.trim()) }
                val nonPartSubs = subDirs.filterNot { partDirRegex.matches(it.name.trim()) || isArtworkDirName(it.name) }

                if (depth == 0) {
                    for (audio in directAudio) {
                        results.add(
                            RemoteServerBook(
                                name = audio.name.substringBeforeLast('.'),
                                relativePath = audio.relativePath,
                                isDirectory = false,
                                totalSizeBytes = audio.sizeBytes,
                                files = listOf(audio),
                                modifiedAtMs = maxMtime,
                                dirModifiedAtMs = dirMtime,
                                sourceId = sourceId,
                            ),
                        )
                    }
                    for (sub in subDirs) {
                        if (isArtworkDirName(sub.name)) continue
                        walkDir(sub, joinRel(dirRel, sub.name), sub.name, sub.lastModified(), depth + 1, bestCover)
                    }
                    onProgress(foldersScanned, results.size)
                    return
                }

                val treatAsMultiDiscBook = directAudio.isEmpty() && partSubs.isNotEmpty() && nonPartSubs.isEmpty()
                if (directAudio.isNotEmpty() || treatAsMultiDiscBook) {
                    val combinedAudio = directAudio.toMutableList()
                    val maxAudioMtime = longArrayOf(maxMtime)
                    val coverHolder = arrayOf(bestCover)
                    val coverScoreHolder = intArrayOf(bestCoverScore)
                    var hasTemp = hasDirectTemp

                    for (sub in subDirs) {
                        val subName = sub.name.trim()
                        val isDiscOrCovers = partDirRegex.matches(subName) || isArtworkDirName(subName)
                        if (isDiscOrCovers || (directAudio.isNotEmpty() && subDirs.size <= 3 && !nonPartSubs.contains(sub))) {
                            if (collectSubAudio(
                                    dirFile = sub,
                                    dirRelPath = joinRel(dirRel, sub.name),
                                    depth = 0,
                                    out = combinedAudio,
                                    maxModifiedOut = maxAudioMtime,
                                    bestCoverOut = coverHolder,
                                    bestCoverScoreOut = coverScoreHolder,
                                )
                            ) {
                                hasTemp = true
                            }
                        }
                    }

                    if ((!skipTempFiles || !hasTemp) && combinedAudio.isNotEmpty()) {
                        val sorted = combinedAudio.sortedWith { a, b ->
                            AudioFileFormats.naturalCompare(a.relativePath, b.relativePath)
                        }
                        results.add(
                            RemoteServerBook(
                                name = dirName,
                                relativePath = dirRel,
                                isDirectory = true,
                                totalSizeBytes = sorted.sumOf { it.sizeBytes },
                                files = sorted,
                                modifiedAtMs = maxOf(dirMtime, maxAudioMtime[0]),
                                dirModifiedAtMs = dirMtime,
                                coverRelativePath = coverHolder[0],
                                folderLabel = folderLabelFor(dirRel),
                                sourceId = sourceId,
                            ),
                        )
                    }

                    for (sub in nonPartSubs) {
                        walkDir(sub, joinRel(dirRel, sub.name), sub.name, sub.lastModified(), depth + 1, coverHolder[0])
                    }
                } else if (!hasDirectTemp) {
                    for (sub in subDirs) {
                        if (isArtworkDirName(sub.name)) continue
                        walkDir(sub, joinRel(dirRel, sub.name), sub.name, sub.lastModified(), depth + 1, bestCover)
                    }
                }

                if (foldersScanned % 5 == 0) {
                    onProgress(foldersScanned, results.size)
                }
            }

            walkDir(rootDir, normalizedRoot, config.share, 0L, 0, null)
            onProgress(foldersScanned, results.size)
            results
        }
    }

    fun resolveBookFolderFiles(config: SmbWatchConfig): Result<Pair<List<RemoteServerAudioFile>, String?>>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val normalizedRoot = normalizeSubPath(config.subPath)
            val rootDir = if (normalizedRoot.isEmpty()) shareRoot else File(shareRoot, normalizedRoot)
            if (!rootDir.exists() || !rootDir.isDirectory) {
                error("Папка «$normalizedRoot» не найдена на ${config.host}")
            }
            val audioFiles = mutableListOf<RemoteServerAudioFile>()
            var bestCover: String? = null
            var bestCoverScore = Int.MAX_VALUE

            fun collectDir(dirFile: File, dirRel: String, depth: Int) {
                if (depth > 5) return
                val entries = (dirFile.listFiles()?.asList() ?: emptyList()).filter {
                    !it.name.startsWith(".") && !it.name.equals("@eaDir", ignoreCase = true)
                }
                val subDirs = mutableListOf<Pair<File, String>>()
                for (e in entries) {
                    val childRel = joinRel(dirRel, e.name)
                    if (e.isDirectory) {
                        subDirs += e to childRel
                    } else {
                        val len = e.length()
                        if (AudioFileFormats.isAudioFile(e.name) && len > 0L) {
                            audioFiles += RemoteServerAudioFile(relativePath = childRel, name = e.name, sizeBytes = len)
                        } else if (AudioFileFormats.isImageFile(e.name) && len > 512L) {
                            val score = AudioFileFormats.coverPriorityScore(e.name)
                            if (score < bestCoverScore) {
                                bestCoverScore = score
                                bestCover = childRel
                            }
                        }
                    }
                }
                subDirs.sortedBy { it.second }.forEach { (f, rel) -> collectDir(f, rel, depth + 1) }
            }

            collectDir(rootDir, normalizedRoot, 0)
            val sorted = audioFiles.sortedWith { a, b -> AudioFileFormats.naturalCompare(a.relativePath, b.relativePath) }
            sorted to bestCover
        }
    }

    fun copyRemoteBook(
        config: SmbWatchConfig,
        remoteBook: RemoteServerBook,
        destDir: File,
        parentJob: Job?,
        onProgress: (copiedBytes: Long, totalBytes: Long, filesDone: Int, totalFiles: Int, speedBps: Long, readyAudioCount: Int) -> Unit,
    ): Result<File>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            destDir.mkdirs()
            val files = remoteBook.files
            require(files.isNotEmpty()) { "В выбранной папке нет аудиофайлов" }
            val unwrappedRelPaths = if (remoteBook.isDirectory) {
                SmbWatchClient.unwrapRedundantWrapperFolders(
                    files.map { f -> f.relativePath.removePrefix(remoteBook.relativePath).trimStart('\\', '/') },
                )
            } else {
                files.map { it.name }
            }
            val totalBytes = files.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            var copiedTotal = 0L
            var filesDone = 0
            var readyAudio = 0
            val buf = ByteArray(64 * 1024)
            val startNs = System.nanoTime()
            var lastReportMs = 0L
            onProgress(0L, totalBytes, 0, files.size, 0L, 0)

            for ((index, remoteFile) in files.withIndex()) {
                parentJob?.ensureActive()
                val relInsideBook = unwrappedRelPaths.getOrElse(index) { remoteFile.name }
                    .replace('/', File.separatorChar)
                    .replace('\\', File.separatorChar)
                    .ifBlank { remoteFile.name }
                val target = File(destDir, relInsideBook)
                if (target.exists() && target.length() == remoteFile.sizeBytes && remoteFile.sizeBytes > 0L) {
                    copiedTotal += remoteFile.sizeBytes
                    filesDone++
                    readyAudio++
                    onProgress(copiedTotal, totalBytes, filesDone, files.size, 0L, readyAudio)
                    continue
                }
                val srcFile = File(shareRoot, normalizeSubPath(remoteFile.relativePath))
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, "${target.name}.rubooks.tmp")
                try {
                    FileInputStream(srcFile).use { inp ->
                        FileOutputStream(tmp).use { out ->
                            while (true) {
                                parentJob?.ensureActive()
                                val r = inp.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                                copiedTotal += r
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 250L) {
                                    lastReportMs = now
                                    val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                                    onProgress(copiedTotal, totalBytes, filesDone, files.size, (copiedTotal / sec).toLong(), readyAudio)
                                }
                            }
                            out.flush()
                        }
                    }
                    if (target.exists()) target.delete()
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
                filesDone++
                readyAudio++
                val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                onProgress(copiedTotal, totalBytes, filesDone, files.size, (copiedTotal / sec).toLong(), readyAudio)
            }
            destDir
        }
    }

    fun listFilesInDirectory(config: SmbWatchConfig, extraSubDir: String): Result<List<SmbApkCandidate>>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val baseSub = normalizeSubPath(config.subPath)
            val targetRel = if (extraSubDir.isBlank()) baseSub else joinRel(baseSub, normalizeSubPath(extraSubDir))
            val dir = if (targetRel.isEmpty()) shareRoot else File(shareRoot, targetRel)
            if (!dir.exists() || !dir.isDirectory) return@runCatching emptyList()
            (dir.listFiles()?.asList() ?: emptyList())
                .filter { it.isFile && it.length() > 0L }
                .map { f ->
                    SmbApkCandidate(
                        fileName = f.name,
                        relativePath = joinRel(targetRel, f.name),
                        sizeBytes = f.length(),
                        modifiedAtMs = f.lastModified(),
                    )
                }
        }
    }

    fun readTextFileFromShare(config: SmbWatchConfig, remoteRelativePath: String, maxBytes: Int): Result<String>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val norm = normalizeSubPath(remoteRelativePath)
            val f = File(shareRoot, norm)
            require(f.exists() && f.isFile) { "Файл «$norm» не найден на ${config.host}" }
            FileInputStream(f).use { inp ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0
                while (total < maxBytes) {
                    val r = inp.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    total += r
                }
                out.toString(Charsets.UTF_8.name())
            }
        }
    }

    fun downloadFileFromShare(
        config: SmbWatchConfig,
        remoteRelativePath: String,
        destFile: File,
        expectedSize: Long,
        parentJob: Job?,
        onProgress: (downloaded: Long, total: Long, speedBps: Long) -> Unit,
    ): Result<File>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val src = File(shareRoot, normalizeSubPath(remoteRelativePath))
            require(src.exists() && src.isFile) { "Файл не найден: ${src.path}" }
            val total = src.length().takeIf { it > 0L } ?: expectedSize
            destFile.parentFile?.mkdirs()
            val tmp = File(destFile.parentFile, "${destFile.name}.dl.tmp")
            val buf = ByteArray(64 * 1024)
            var dl = 0L
            val startNs = System.nanoTime()
            var lastReportMs = 0L
            FileInputStream(src).use { inp ->
                FileOutputStream(tmp).use { out ->
                    while (true) {
                        parentJob?.ensureActive()
                        val r = inp.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        dl += r
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 250L) {
                            lastReportMs = now
                            val sec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                            onProgress(dl, total.coerceAtLeast(dl), (dl / sec).toLong())
                        }
                    }
                    out.flush()
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!tmp.renameTo(destFile)) {
                tmp.copyTo(destFile, overwrite = true)
                tmp.delete()
            }
            onProgress(dl, total.coerceAtLeast(dl), 0L)
            destFile
        }
    }

    fun readSmallFileBytes(config: SmbWatchConfig, relativePath: String, maxBytes: Int): ByteArray? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        val f = File(shareRoot, normalizeSubPath(relativePath))
        if (!f.exists() || !f.isFile) return null
        return runCatching {
            FileInputStream(f).use { inp ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (out.size() < maxBytes) {
                    val r = inp.read(buf)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    fun findCoverInRemoteFolder(config: SmbWatchConfig, folderRelPath: String): String? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        val normFolder = normalizeSubPath(folderRelPath)
        if (normFolder.isEmpty()) return null
        val dir = File(shareRoot, normFolder)
        if (!dir.exists() || !dir.isDirectory) return null
        var bestCover: String? = null
        var bestScore = Int.MAX_VALUE
        fun walk(curDir: File, curRel: String, depth: Int) {
            if (depth > 3) return
            for (child in curDir.listFiles().orEmpty()) {
                val childRel = joinRel(curRel, child.name)
                if (child.isDirectory) {
                    walk(child, childRel, depth + 1)
                } else if (AudioFileFormats.isImageFile(child.name) && child.length() > 512L) {
                    val score = AudioFileFormats.coverPriorityScore(child.name) + depth * 5
                    if (score < bestScore) {
                        bestScore = score
                        bestCover = childRel
                    }
                }
            }
        }
        walk(dir, normFolder, 0)
        return bestCover
    }

    fun renameDirectory(config: SmbWatchConfig, oldRel: String, newRel: String): Result<String>? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        return runCatching {
            val oldClean = normalizeSubPath(oldRel)
            val newClean = normalizeSubPath(newRel)
            val oldDir = File(shareRoot, oldClean)
            val newDir = File(shareRoot, newClean)
            require(oldDir.exists()) { "Исходная папка не найдена: $oldClean" }
            newDir.parentFile?.mkdirs()
            check(oldDir.renameTo(newDir)) { "Не удалось переименовать папку $oldClean -> $newClean" }
            newClean
        }
    }

    fun resolveDirectUncFile(config: SmbWatchConfig, relativePath: String): File? {
        val shareRoot = resolveAccessibleShareRoot(config) ?: return null
        val f = File(shareRoot, normalizeSubPath(relativePath))
        return if (f.exists() && f.isFile) f else null
    }
}
