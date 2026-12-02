package com.rubooks.app.data.torrent

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.rubooks.app.data.diagnostics.AppDebugLog
import com.rubooks.app.data.settings.StorageAccessHelper
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mserref.NtStatus
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.hierynomus.smbj.share.File as SmbFile
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.model.RemoteServerAudioFile
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.settings.SmbWatchConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.EnumSet
import java.util.concurrent.TimeUnit

private const val TAG = "RuBooksSmb"

object SmbStreamUri {
    const val SCHEME = "rubooks-smb"

    fun buildString(
        relativePath: String,
        fileName: String,
        sizeBytes: Long,
        sourceId: String? = null,
    ): String {
        val p = java.net.URLEncoder.encode(relativePath, "UTF-8")
        val n = java.net.URLEncoder.encode(fileName, "UTF-8")
        val srcParam = if (!sourceId.isNullOrBlank()) {
            "&src=${java.net.URLEncoder.encode(sourceId, "UTF-8")}"
        } else {
            ""
        }
        return "$SCHEME://stream?path=$p&name=$n&size=$sizeBytes$srcParam"
    }

    fun build(
        relativePath: String,
        fileName: String,
        sizeBytes: Long,
        sourceId: String? = null,
    ): Uri = Uri.parse(buildString(relativePath, fileName, sizeBytes, sourceId))

    fun isSmbUri(pathOrUri: String): Boolean = pathOrUri.startsWith("$SCHEME://")

    fun parseRelativePath(uri: Uri): String? = parseQueryParam(uri.toString(), "path")

    fun parseRelativePath(uriString: String): String? = parseQueryParam(uriString, "path")

    fun parseSourceId(uri: Uri): String? = parseQueryParam(uri.toString(), "src")

    fun parseSourceId(uriString: String): String? = parseQueryParam(uriString, "src")

    private fun parseQueryParam(uriString: String, key: String): String? {
        val qIdx = uriString.indexOf('?')
        if (qIdx < 0) return null
        val query = uriString.substring(qIdx + 1)
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            if (eq > 0 && part.substring(0, eq) == key) {
                return java.net.URLDecoder.decode(part.substring(eq + 1), "UTF-8")
            }
        }
        return null
    }
}

data class SmbStreamTelemetry(
    val isConnecting: Boolean = false,
    val isTransferring: Boolean = false,
    val fileName: String = "",
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String? = null,
)

class SmbOpenedFile(
    val file: SmbFile,
    val length: Long,
) : Closeable {
    override fun close() {
        runCatching { file.close() }
    }
}

/**
 * Sends `.magnet` files to a home SMB/CIFS share (e.g. `\\server\torrent_inbox`) using SMB2/SMB3
 * via SMBJ and resolves local NetBIOS / `.local` hostnames when Android DNS does not know them.
 */
class SmbWatchClient {
    private val streamPoolLock = Any()
    private var pooledKey: String? = null
    private var pooledClient: SMBClient? = null
    private var pooledConnection: Connection? = null
    private var pooledSession: Session? = null
    private var pooledDisk: DiskShare? = null

    private val _streamTelemetry = MutableStateFlow(SmbStreamTelemetry())
    val streamTelemetry: StateFlow<SmbStreamTelemetry> = _streamTelemetry.asStateFlow()

    internal fun updateStreamTelemetry(telemetry: SmbStreamTelemetry) {
        _streamTelemetry.value = telemetry
    }

    private fun buildClient(): SMBClient {
        val cfg = SmbConfig.builder()
            .withSecurityProvider(BCSecurityProvider())
            .withTimeout(8, TimeUnit.SECONDS)
            .withSoTimeout(12, TimeUnit.SECONDS)
            .withMultiProtocolNegotiate(true)
            .build()
        return SMBClient(cfg)
    }

    private fun buildAuth(config: SmbWatchConfig): AuthenticationContext {
        if (config.anonymous || (config.username.isBlank() && config.password.isEmpty())) {
            return AuthenticationContext.anonymous()
        }
        return AuthenticationContext(
            config.username.trim(),
            config.password.toCharArray(),
            config.domain.trim(),
        )
    }

    private inline fun <T> withDiskShare(
        config: SmbWatchConfig,
        block: (disk: DiskShare, subDir: String, resolvedHost: String) -> T,
    ): T {
        require(config.isValid) { "SMB не настроен: укажите сервер и общую папку в Настройках" }
        val resolvedHost = resolveHostAddress(config.host.trim())
        val auth = buildAuth(config)
        val shareName = config.share.trim().trim('\\', '/')
        val subDir = normalizeSubPath(config.subPath)
        val client = buildClient()
        var connection: Connection? = null
        var session: Session? = null
        var share: DiskShare? = null
        return try {
            connection = client.connect(resolvedHost)
            session = connection.authenticate(auth)
            share = session.connectShare(shareName) as? DiskShare
                ?: error("Ресурс «$shareName» не является файловой SMB-шарой")
            block(share, subDir, resolvedHost)
        } finally {
            // Ignore SMB2_LOGOFF / socket teardown errors after the SMB operation has already finished
            runCatching { share?.close() }
            runCatching { session?.close() }
            runCatching { connection?.close() }
            runCatching { client.close() }
        }
    }

    suspend fun isHostReachable(host: String, port: Int = 445, timeoutMs: Int = 750): Boolean =
        withContext(Dispatchers.IO) {
            val clean = host.trim()
            if (clean.isEmpty()) return@withContext false
            runCatching {
                val resolved = resolveHostAddress(clean, timeoutMs = timeoutMs.toLong().coerceIn(700L, 1800L))
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(resolved, port), timeoutMs)
                }
                true
            }.getOrDefault(false)
        }

    suspend fun testConnection(config: SmbWatchConfig): Result<String> = withContext(Dispatchers.IO) {
        clearNegativeHostCache(config.host)
        runCatching {
            withDiskShare(config) { disk, subDir, resolvedHost ->
                if (subDir.isNotEmpty()) {
                    ensureDirectoryHierarchy(disk, subDir)
                }
                val entriesCount = disk.list(subDir).count {
                    it.fileName != "." && it.fileName != ".."
                }

                // Verify actual write + delete permission cleanly.
                val probeName = joinSmbPath(subDir, ".rubooks_write_probe.tmp")
                disk.openFile(
                    probeName,
                    EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_TEMPORARY),
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                ).use { file ->
                    file.getOutputStream().use { out ->
                        out.write("rubooks-ok\n".toByteArray(Charsets.UTF_8))
                    }
                }
                runCatching { disk.rm(probeName) }

                val target = config.formattedUncPath()
                val ipNote = if (!resolvedHost.equals(config.host.trim(), ignoreCase = true)) {
                    " ($resolvedHost)"
                } else {
                    ""
                }
                "Подключено к $target$ipNote • файлов: $entriesCount • запись доступна"
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(IllegalStateException(formatError(config, it), it)) },
        )
    }

    suspend fun testReadFolder(config: SmbWatchConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withDiskShare(config) { disk, subDir, _ ->
                if (subDir.isNotEmpty() && !disk.folderExists(subDir)) {
                    error("Папка «$subDir» не найдена внутри ${config.share}")
                }
                val entriesCount = disk.list(subDir).count {
                    it.fileName != "." && it.fileName != ".."
                }
                "Подключено к ${config.formattedUncPath()} • элементов: $entriesCount"
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(IllegalStateException(formatError(config, it), it)) },
        )
    }

    suspend fun ensureDirectory(config: SmbWatchConfig, extraSubPath: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            withDiskShare(config) { disk, baseSubDir, _ ->
                val full = listOf(normalizeSubPath(baseSubDir), normalizeSubPath(extraSubPath))
                    .filter { it.isNotEmpty() }
                    .joinToString("\\")
                if (full.isNotEmpty()) {
                    ensureDirectoryHierarchy(disk, full)
                }
                true
            }
        }.getOrDefault(false)
    }

    suspend fun writeMagnetFile(
        config: SmbWatchConfig,
        fileName: String,
        payload: ByteArray,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            withDiskShare(config) { disk, subDir, _ ->
                if (subDir.isNotEmpty()) {
                    ensureDirectoryHierarchy(disk, subDir)
                }
                val targetPath = joinSmbPath(subDir, fileName)
                disk.openFile(
                    targetPath,
                    EnumSet.of(AccessMask.GENERIC_WRITE),
                    EnumSet.of(FileAttributes.FILE_ATTRIBUTE_NORMAL),
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OVERWRITE_IF,
                    EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
                ).use { file ->
                    file.getOutputStream().use { out ->
                        out.write(payload)
                        out.flush()
                    }
                }
                "${config.formattedUncPath()}\\$fileName"
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(IllegalStateException(formatError(config, it), it)) },
        )
    }

    suspend fun scanCompletedBooks(
        config: SmbWatchConfig,
        cachedByRelPath: Map<String, RemoteServerBook> = emptyMap(),
        forceFullScan: Boolean = false,
    ): Result<List<RemoteServerBook>> = withContext(Dispatchers.IO) {
        runCatching {
            withDiskShare(config) { disk, subDir, _ ->
                if (subDir.isNotEmpty() && !disk.folderExists(subDir)) {
                    error("Папка «$subDir» не найдена на ${config.host}")
                }
                val topEntries = disk.list(subDir)
                    .filter { it.fileName != "." && it.fileName != ".." && !it.fileName.startsWith(".") }

                val results = mutableListOf<RemoteServerBook>()
                for (entry in topEntries) {
                    val isDir = (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                    val entryRel = joinSmbPath(subDir, entry.fileName)
                    val entryMtime = extractEntryModifiedMs(entry)

                    if (isDir) {
                        val cachedDirect = if (!forceFullScan) cachedByRelPath[entryRel] else null
                        if (cachedDirect != null &&
                            cachedDirect.isDirectory &&
                            cachedDirect.dirModifiedAtMs > 0L &&
                            cachedDirect.dirModifiedAtMs == entryMtime &&
                            cachedDirect.files.isNotEmpty()
                        ) {
                            results.add(cachedDirect)
                            continue
                        }

                        val subEntries = runCatching {
                            disk.list(entryRel).filter { it.fileName != "." && it.fileName != ".." && !it.fileName.startsWith(".") }
                        }.getOrDefault(emptyList())
                        val directAudio = subEntries.any {
                            val subDirFlag = (it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                            !subDirFlag && AudioFileFormats.isAudioFile(it.fileName) && it.endOfFile > 0L
                        }
                        val subDirs = subEntries.filter {
                            (it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L &&
                                !it.fileName.equals("@eaDir", ignoreCase = true)
                        }
                        val looksLikeCollectionFolder = !directAudio && subDirs.size >= 2 && subDirs.none { PART_DIR_REGEX.matches(it.fileName.trim()) }

                        if (looksLikeCollectionFolder) {
                            for (child in subDirs) {
                                val childRel = joinSmbPath(entryRel, child.fileName)
                                val childMtime = extractEntryModifiedMs(child)
                                val cachedChild = if (!forceFullScan) cachedByRelPath[childRel] else null
                                if (cachedChild != null &&
                                    cachedChild.isDirectory &&
                                    cachedChild.dirModifiedAtMs > 0L &&
                                    cachedChild.dirModifiedAtMs == childMtime &&
                                    cachedChild.files.isNotEmpty()
                                ) {
                                    results.add(cachedChild)
                                    continue
                                }
                                val collected = mutableListOf<RemoteServerAudioFile>()
                                val maxAudioMtime = LongArray(1)
                                val bestCover = arrayOfNulls<String>(1)
                                val bestCoverScore = intArrayOf(Int.MAX_VALUE)
                                val hasTemp = collectRemoteAudioFiles(
                                    disk = disk,
                                    dirRelPath = childRel,
                                    baseRelPath = childRel,
                                    depth = 0,
                                    out = collected,
                                    maxModifiedOut = maxAudioMtime,
                                    bestCoverOut = bestCover,
                                    bestCoverScoreOut = bestCoverScore,
                                )
                                if (!hasTemp && collected.isNotEmpty()) {
                                    val sorted = collected.sortedWith { a, b ->
                                        AudioFileFormats.naturalCompare(a.relativePath, b.relativePath)
                                    }
                                    results.add(
                                        RemoteServerBook(
                                            name = child.fileName,
                                            relativePath = childRel,
                                            isDirectory = true,
                                            totalSizeBytes = sorted.sumOf { it.sizeBytes },
                                            files = sorted,
                                            modifiedAtMs = maxOf(childMtime, maxAudioMtime[0]),
                                            dirModifiedAtMs = childMtime,
                                            coverRelativePath = bestCover[0],
                                        ),
                                    )
                                }
                            }
                        } else {
                            val collected = mutableListOf<RemoteServerAudioFile>()
                            val maxAudioMtime = LongArray(1)
                            val bestCover = arrayOfNulls<String>(1)
                            val bestCoverScore = intArrayOf(Int.MAX_VALUE)
                            val hasTemp = collectRemoteAudioFiles(
                                disk = disk,
                                dirRelPath = entryRel,
                                baseRelPath = entryRel,
                                depth = 0,
                                out = collected,
                                maxModifiedOut = maxAudioMtime,
                                bestCoverOut = bestCover,
                                bestCoverScoreOut = bestCoverScore,
                            )
                            if (!hasTemp && collected.isNotEmpty()) {
                                val sorted = collected.sortedWith { a, b ->
                                    AudioFileFormats.naturalCompare(a.relativePath, b.relativePath)
                                }
                                results.add(
                                    RemoteServerBook(
                                        name = entry.fileName,
                                        relativePath = entryRel,
                                        isDirectory = true,
                                        totalSizeBytes = sorted.sumOf { it.sizeBytes },
                                        files = sorted,
                                        modifiedAtMs = maxOf(entryMtime, maxAudioMtime[0]),
                                        dirModifiedAtMs = entryMtime,
                                        coverRelativePath = bestCover[0],
                                    ),
                                )
                            }
                        }
                    } else if (AudioFileFormats.isAudioFile(entry.fileName) && entry.endOfFile > 0L) {
                        results.add(
                            RemoteServerBook(
                                name = entry.fileName.substringBeforeLast('.'),
                                relativePath = entryRel,
                                isDirectory = false,
                                totalSizeBytes = entry.endOfFile,
                                files = listOf(
                                    RemoteServerAudioFile(
                                        relativePath = entryRel,
                                        name = entry.fileName,
                                        sizeBytes = entry.endOfFile,
                                    ),
                                ),
                                modifiedAtMs = entryMtime,
                                dirModifiedAtMs = entryMtime,
                            ),
                        )
                    }
                }
                results
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(IllegalStateException(formatError(config, it), it)) },
        )
    }

    /**
     * Deeply scans a read-only SMB audiobook library tree (up to 5 folder levels, e.g. `Genre/Author/Series/Book/CD1`),
     * reusing unchanged cached book subtrees via [dirModifiedAtMs] and picking folder cover images along the way.
     */
    suspend fun scanLibraryBooks(
        config: SmbWatchConfig,
        sourceId: String,
        cachedByRelPath: Map<String, RemoteServerBook> = emptyMap(),
        forceFullScan: Boolean = false,
        onProgress: (foldersScanned: Int, booksFound: Int) -> Unit = { _, _ -> },
    ): Result<List<RemoteServerBook>> = withContext(Dispatchers.IO) {
        runCatching {
            withDiskShare(config) { disk, rootSubDir, _ ->
                if (rootSubDir.isNotEmpty() && !disk.folderExists(rootSubDir)) {
                    error("Папка «$rootSubDir» не найдена на ${config.host}")
                }
                val partDirRegex = PART_DIR_REGEX
                val results = mutableListOf<RemoteServerBook>()
                var foldersScanned = 0
                val normalizedRoot = normalizeSubPath(rootSubDir)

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

                fun walkDir(dirRel: String, dirName: String, dirMtime: Long, depth: Int) {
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

                    val entries = runCatching {
                        disk.list(dirRel).filter {
                            it.fileName != "." && it.fileName != ".." &&
                                !it.fileName.startsWith(".") &&
                                !it.fileName.equals("@eaDir", ignoreCase = true)
                        }
                    }.getOrDefault(emptyList())
                    foldersScanned++

                    val directAudio = mutableListOf<RemoteServerAudioFile>()
                    val subDirs = mutableListOf<FileIdBothDirectoryInformation>()
                    var bestCover: String? = null
                    var bestCoverScore = Int.MAX_VALUE
                    var maxMtime = dirMtime

                    for (e in entries) {
                        val name = e.fileName
                        val mtime = extractEntryModifiedMs(e)
                        if (mtime > maxMtime) maxMtime = mtime
                        val isDir = (e.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                        val childRel = joinSmbPath(dirRel, name)
                        if (isDir) {
                            subDirs.add(e)
                        } else if (AudioFileFormats.isAudioFile(name) && e.endOfFile > 0L) {
                            directAudio.add(RemoteServerAudioFile(relativePath = childRel, name = name, sizeBytes = e.endOfFile))
                        } else if (AudioFileFormats.isImageFile(name) && e.endOfFile > 512L) {
                            val score = AudioFileFormats.coverPriorityScore(name)
                            if (score < bestCoverScore) {
                                bestCoverScore = score
                                bestCover = childRel
                            }
                        }
                    }

                    val partSubs = subDirs.filter { partDirRegex.matches(it.fileName.trim()) }
                    val nonPartSubs = subDirs.filterNot { partDirRegex.matches(it.fileName.trim()) }

                    if (depth == 0) {
                        // Top root: standalone audio files become root items; recurse into all subfolders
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
                            walkDir(joinSmbPath(dirRel, sub.fileName), sub.fileName, extractEntryModifiedMs(sub), depth + 1)
                        }
                        onProgress(foldersScanned, results.size)
                        return
                    }

                    // Treat current directory as a single book if it contains direct audio tracks OR looks like a multi-disc container (CD1/CD2 only)
                    val treatAsMultiDiscBook = directAudio.isEmpty() && partSubs.isNotEmpty() && nonPartSubs.isEmpty()
                    if (directAudio.isNotEmpty() || treatAsMultiDiscBook) {
                        val combinedAudio = directAudio.toMutableList()
                        val maxAudioMtime = longArrayOf(maxMtime)
                        val coverHolder = arrayOf(bestCover)
                        val coverScoreHolder = intArrayOf(bestCoverScore)
                        var hasTemp = false

                        // Collect audio inside disc subfolders + covers subfolder (e.g. Covers/)
                        for (sub in subDirs) {
                            val subName = sub.fileName.trim()
                            val isDiscOrCovers = partDirRegex.matches(subName) ||
                                subName.equals("covers", true) ||
                                subName.equals("artwork", true) ||
                                subName.equals("обложка", true)
                            if (isDiscOrCovers || (directAudio.isNotEmpty() && subDirs.size <= 3 && !nonPartSubs.contains(sub))) {
                                if (collectRemoteAudioFiles(
                                        disk = disk,
                                        dirRelPath = joinSmbPath(dirRel, sub.fileName),
                                        baseRelPath = dirRel,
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

                        if (!hasTemp && combinedAudio.isNotEmpty()) {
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

                        // If directory mixed loose tracks AND other nested book folders, still walk non-part/non-cover subdirs
                        for (sub in nonPartSubs) {
                            val subName = sub.fileName.trim()
                            if (!subName.equals("covers", true) && !subName.equals("artwork", true) && !subName.equals("обложка", true)) {
                                walkDir(joinSmbPath(dirRel, sub.fileName), sub.fileName, extractEntryModifiedMs(sub), depth + 1)
                            }
                        }
                    } else {
                        for (sub in subDirs) {
                            walkDir(joinSmbPath(dirRel, sub.fileName), sub.fileName, extractEntryModifiedMs(sub), depth + 1)
                        }
                    }

                    if (foldersScanned % 5 == 0) {
                        onProgress(foldersScanned, results.size)
                    }
                }

                walkDir(dirRel = normalizedRoot, dirName = config.share, dirMtime = 0L, depth = 0)
                onProgress(foldersScanned, results.size)
                results
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(IllegalStateException(formatError(config, it), it)) },
        )
    }

    /**
     * Собирает реальные аудиофайлы и обложку в целевой папке одной книги ([config.subPath]),
     * корректно обходя вложенную корневую папку торрента (как при загрузке в Synology Download Station).
     */
    suspend fun resolveBookFolderFiles(
        config: SmbWatchConfig,
    ): Result<Pair<List<RemoteServerAudioFile>, String?>> = withContext(Dispatchers.IO) {
        runCatching {
            withDiskShare(config) { disk, rootSubDir, _ ->
                val normalizedRoot = normalizeSubPath(rootSubDir)
                if (normalizedRoot.isNotEmpty() && !disk.folderExists(normalizedRoot)) {
                    error("Папка «$normalizedRoot» не найдена на ${config.host}")
                }
                val audioFiles = mutableListOf<RemoteServerAudioFile>()
                var bestCover: String? = null
                var bestCoverScore = Int.MAX_VALUE

                fun collectDir(dirRel: String, depth: Int) {
                    if (depth > 5) return
                    val entries = runCatching {
                        disk.list(dirRel).filter {
                            it.fileName != "." && it.fileName != ".." &&
                                !it.fileName.startsWith(".") &&
                                !it.fileName.equals("@eaDir", ignoreCase = true)
                        }
                    }.getOrDefault(emptyList())
                    val subDirs = mutableListOf<String>()
                    for (e in entries) {
                        val name = e.fileName
                        val isDir = (e.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                        val childRel = joinSmbPath(dirRel, name)
                        if (isDir) {
                            subDirs += childRel
                        } else if (AudioFileFormats.isAudioFile(name) && e.endOfFile > 0L) {
                            audioFiles += RemoteServerAudioFile(
                                relativePath = childRel,
                                name = name,
                                sizeBytes = e.endOfFile,
                            )
                        } else if (AudioFileFormats.isImageFile(name) && e.endOfFile > 512L) {
                            val score = AudioFileFormats.coverPriorityScore(name)
                            if (score < bestCoverScore) {
                                bestCoverScore = score
                                bestCover = childRel
                            }
                        }
                    }
                    subDirs.sorted().forEach { collectDir(it, depth + 1) }
                }

                collectDir(normalizedRoot, depth = 0)
                val sorted = audioFiles.sortedWith { a, b ->
                    AudioFileFormats.naturalCompare(a.relativePath, b.relativePath)
                }
                sorted to bestCover
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { Result.failure(IllegalStateException(formatError(config, it), it)) },
        )
    }

    private fun closePooledLocked() {
        runCatching { pooledDisk?.close() }
        runCatching { pooledSession?.close() }
        runCatching { pooledConnection?.close() }
        runCatching { pooledClient?.close() }
        pooledDisk = null
        pooledSession = null
        pooledConnection = null
        pooledClient = null
        pooledKey = null
    }

    private fun ensurePooledDiskLocked(config: SmbWatchConfig): DiskShare {
        val shareName = config.share.trim().trim('\\', '/')
        val key = "${config.host.trim()}|$shareName|${config.username.trim()}|${config.anonymous}|${config.domain.trim()}"
        val currentDisk = pooledDisk
        val currentConn = pooledConnection
        if (pooledKey == key && currentDisk != null && currentConn != null && currentDisk.isConnected && currentConn.isConnected) {
            return currentDisk
        }
        closePooledLocked()

        val resolvedHost = resolveHostAddress(config.host.trim())
        val auth = buildAuth(config)
        val client = buildClient()
        try {
            val connection = client.connect(resolvedHost)
            val session = connection.authenticate(auth)
            val disk = session.connectShare(shareName) as? DiskShare
                ?: error("Ресурс «$shareName» не является файловой SMB-шарой")
            pooledKey = key
            pooledClient = client
            pooledConnection = connection
            pooledSession = session
            pooledDisk = disk
            return disk
        } catch (t: Throwable) {
            runCatching { client.close() }
            closePooledLocked()
            throw t
        }
    }

    fun openFileReader(config: SmbWatchConfig, relativePath: String): SmbOpenedFile {
        require(config.isValid) { "SMB не настроен" }
        val normPath = normalizeSubPath(relativePath)
        return synchronized(streamPoolLock) {
            var lastErr: Throwable? = null
            for (attempt in 0..1) {
                try {
                    val disk = ensurePooledDiskLocked(config)
                    val f = disk.openFile(
                        normPath,
                        EnumSet.of(AccessMask.GENERIC_READ),
                        null,
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OPEN,
                        null,
                    )
                    val len = runCatching { f.getLength() }.getOrDefault(-1L)
                    return@synchronized SmbOpenedFile(f, len)
                } catch (t: Throwable) {
                    lastErr = t
                    closePooledLocked()
                }
            }
            throw (lastErr ?: IllegalStateException("Не удалось открыть SMB-файл"))
        }
    }

    /**
     * Copies all audio files (preserving subfolder structure when nested) of [remoteBook] into [destDir].
     * Returns `true` via [hasPartialMarker] if torrent client temporary files exist inside.
     */
    suspend fun copyRemoteBook(
        config: SmbWatchConfig,
        remoteBook: RemoteServerBook,
        destDir: File,
        context: Context? = null,
        stopAtRoot: File? = null,
        onProgress: (copiedBytes: Long, totalBytes: Long, filesDone: Int, totalFiles: Int, speedBps: Long, readyAudioCount: Int) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val createdFiles = mutableListOf<File>()
        val createdMediaUris = mutableListOf<android.net.Uri>()
        var activeTmp: File? = null
        try {
            val canDirectWrite = StorageAccessHelper.isDirectoryActuallyWritable(destDir)
            val mediaStoreSpec = if (!canDirectWrite && context != null) {
                StorageAccessHelper.resolveMediaStoreSpec(destDir)
            } else {
                null
            }
            AppDebugLog.i(
                TAG,
                "copyRemoteBook start: src=${remoteBook.relativePath}, files=${remoteBook.files.size}, " +
                    "dest=${destDir.absolutePath}, directWrite=$canDirectWrite, mediaStore=${mediaStoreSpec != null}, " +
                    "allFilesAccess=${Environment.isExternalStorageManager()}",
            )
            if (!canDirectWrite && mediaStoreSpec == null) {
                throw IllegalStateException(
                    "Нет прав на запись в ${destDir.absolutePath}. Включите «Доступ ко всем файлам» в Настройках → Папки и загрузки или выберите стандартную папку.",
                )
            }
            if (canDirectWrite) {
                destDir.mkdirs()
            }
            val files = remoteBook.files
            require(files.isNotEmpty()) { "В выбранной папке нет аудиофайлов" }
            val unwrappedRelPaths = if (remoteBook.isDirectory) {
                unwrapRedundantWrapperFolders(
                    files.map { f ->
                        f.relativePath
                            .removePrefix(remoteBook.relativePath)
                            .trimStart('\\', '/')
                    },
                )
            } else {
                files.map { it.name }
            }
            val totalBytes = files.sumOf { it.sizeBytes }.coerceAtLeast(1L)
            val parentJob = kotlin.coroutines.coroutineContext[Job]

            withDiskShare(config) { disk, _, _ ->
                var copiedTotal = 0L
                var filesDone = 0
                var readyAudio = 0
                val buffer = ByteArray(64 * 1024)
                val startedNs = System.nanoTime()
                var lastReportMs = 0L

                onProgress(0L, totalBytes, 0, files.size, 0L, 0)

                fun streamWithProgress(input: java.io.InputStream, out: java.io.OutputStream) {
                    while (true) {
                        parentJob?.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        copiedTotal += read
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastReportMs >= 250L) {
                            lastReportMs = nowMs
                            val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                            val speed = (copiedTotal / elapsedSec).toLong()
                            onProgress(copiedTotal, totalBytes, filesDone, files.size, speed, readyAudio)
                        }
                    }
                    out.flush()
                }

                for ((index, remoteFile) in files.withIndex()) {
                    parentJob?.ensureActive()
                    val relInsideBook = unwrappedRelPaths.getOrElse(index) { remoteFile.name }
                        .replace('/', File.separatorChar)
                        .replace('\\', File.separatorChar)
                        .ifBlank { remoteFile.name }
                    val target = File(destDir, relInsideBook)

                    // Skip re-downloading identical already-copied chapter.
                    if (target.exists() && target.length() == remoteFile.sizeBytes && remoteFile.sizeBytes > 0L) {
                        copiedTotal += remoteFile.sizeBytes
                        filesDone++
                        readyAudio++
                        onProgress(copiedTotal, totalBytes, filesDone, files.size, 0L, readyAudio)
                        continue
                    }

                    disk.openFile(
                        remoteFile.relativePath,
                        EnumSet.of(AccessMask.GENERIC_READ),
                        null,
                        SMB2ShareAccess.ALL,
                        SMB2CreateDisposition.FILE_OPEN,
                        null,
                    ).use { smbFile ->
                        smbFile.getInputStream().use { input ->
                            if (canDirectWrite) {
                                target.parentFile?.mkdirs()
                                val tmp = File(target.parentFile, "${target.name}.rubooks.tmp")
                                activeTmp = tmp
                                try {
                                    FileOutputStream(tmp).use { out ->
                                        streamWithProgress(input, out)
                                    }
                                    if (target.exists()) target.delete()
                                    if (!tmp.renameTo(target)) {
                                        tmp.copyTo(target, overwrite = true)
                                        tmp.delete()
                                    }
                                    createdFiles += target
                                } finally {
                                    if (tmp.exists()) tmp.delete()
                                    activeTmp = null
                                }
                            } else {
                                val relParent = relInsideBook
                                    .replace('\\', '/')
                                    .substringBeforeLast('/', "")
                                val createdUri = StorageAccessHelper.writeFileViaMediaStore(
                                    context = context!!,
                                    rootSpec = mediaStoreSpec!!,
                                    relSubDir = relParent,
                                    fileName = target.name,
                                ) { out ->
                                    streamWithProgress(input, out)
                                }
                                createdMediaUris += createdUri
                                createdFiles += target
                            }
                        }
                    }
                    filesDone++
                    readyAudio++
                    val elapsedSec = ((System.nanoTime() - startedNs) / 1_000_000_000.0).coerceAtLeast(0.1)
                    val speed = (copiedTotal / elapsedSec).toLong()
                    onProgress(copiedTotal, totalBytes, filesDone, files.size, speed, readyAudio)
                }
                AppDebugLog.i(TAG, "copyRemoteBook completed: ${destDir.absolutePath}, files=$filesDone")
                Result.success(destDir)
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            AppDebugLog.i(TAG, "copyRemoteBook cancelled, cleaning up ${destDir.absolutePath} (uris=${createdMediaUris.size}, files=${createdFiles.size})")
            activeTmp?.let { runCatching { if (it.exists()) it.delete() } }
            StorageAccessHelper.cleanupCancelledCopy(
                context = context,
                destDir = destDir,
                stopAtRoot = stopAtRoot,
                mediaUris = createdMediaUris,
                createdFiles = createdFiles,
            )
            throw ce
        } catch (t: Throwable) {
            AppDebugLog.e(TAG, "copyRemoteBook failed for dest=${destDir.absolutePath}", t)
            Result.failure(IllegalStateException(formatError(config, t), t))
        }
    }

    private fun extractEntryModifiedMs(entry: FileIdBothDirectoryInformation): Long {
        val writeMs = runCatching { entry.lastWriteTime.toEpochMillis() }.getOrDefault(0L).coerceAtLeast(0L)
        val changeMs = runCatching { entry.changeTime.toEpochMillis() }.getOrDefault(0L).coerceAtLeast(0L)
        return maxOf(writeMs, changeMs)
    }

    private fun collectRemoteAudioFiles(
        disk: DiskShare,
        dirRelPath: String,
        baseRelPath: String,
        depth: Int,
        out: MutableList<RemoteServerAudioFile>,
        maxModifiedOut: LongArray = LongArray(1),
        bestCoverOut: Array<String?> = arrayOfNulls(1),
        bestCoverScoreOut: IntArray = intArrayOf(Int.MAX_VALUE),
    ): Boolean {
        if (depth > 3) return false
        val entries = runCatching { disk.list(dirRelPath) }.getOrNull() ?: return false
        for (entry in entries) {
            val name = entry.fileName
            if (name == "." || name == "..") continue
            val lower = name.lowercase()
            if (lower.endsWith(".!qb") || lower.endsWith(".part") || lower.endsWith(".!ut") || lower.endsWith(".crdownload")) {
                return true // Torrent client has not finished downloading this folder yet.
            }
            val mtime = extractEntryModifiedMs(entry)
            if (mtime > maxModifiedOut[0]) maxModifiedOut[0] = mtime
            val isDir = (entry.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
            val childPath = "$dirRelPath\\$name"
            if (isDir) {
                if (collectRemoteAudioFiles(disk, childPath, baseRelPath, depth + 1, out, maxModifiedOut, bestCoverOut, bestCoverScoreOut)) {
                    return true
                }
            } else if (AudioFileFormats.isAudioFile(name) && entry.endOfFile > 0L) {
                out.add(
                    RemoteServerAudioFile(
                        relativePath = childPath,
                        name = name,
                        sizeBytes = entry.endOfFile,
                    ),
                )
            } else if (AudioFileFormats.isImageFile(name) && entry.endOfFile > 512L) {
                val score = AudioFileFormats.coverPriorityScore(name) + depth * 5
                if (score < bestCoverScoreOut[0]) {
                    bestCoverScoreOut[0] = score
                    bestCoverOut[0] = childPath
                }
            }
        }
        return false
    }

    suspend fun readSmallFileBytes(
        config: SmbWatchConfig,
        relativePath: String,
        maxBytes: Int = 8 * 1024 * 1024,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val normPath = normalizeSubPath(relativePath)
        if (normPath.isBlank()) return@withContext null
        runCatching {
            withDiskShare(config) { disk, _, _ ->
                disk.openFile(
                    normPath,
                    EnumSet.of(AccessMask.GENERIC_READ),
                    null,
                    SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN,
                    null,
                ).use { smbFile ->
                    smbFile.getInputStream().use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        while (out.size() < maxBytes) {
                            val r = input.read(buf)
                            if (r <= 0) break
                            out.write(buf, 0, r)
                        }
                        out.toByteArray()
                    }
                }
            }
        }.getOrNull()
    }

    suspend fun findCoverInRemoteFolder(
        config: SmbWatchConfig,
        folderRelPath: String,
    ): String? = withContext(Dispatchers.IO) {
        val normFolder = normalizeSubPath(folderRelPath)
        if (normFolder.isBlank()) return@withContext null
        runCatching {
            withDiskShare(config) { disk, _, _ ->
                if (!disk.folderExists(normFolder)) return@withDiskShare null
                val audio = mutableListOf<RemoteServerAudioFile>()
                val bestCover = arrayOfNulls<String>(1)
                collectRemoteAudioFiles(
                    disk = disk,
                    dirRelPath = normFolder,
                    baseRelPath = normFolder,
                    depth = 0,
                    out = audio,
                    bestCoverOut = bestCover,
                )
                bestCover[0]
            }
        }.getOrNull()
    }

    private fun ensureDirectoryHierarchy(share: DiskShare, subDir: String) {
        val parts = subDir.split('\\').filter { it.isNotBlank() }
        var current = ""
        for (part in parts) {
            current = if (current.isEmpty()) part else "$current\\$part"
            if (!share.folderExists(current)) {
                share.mkdir(current)
            }
        }
    }

    private fun normalizeSubPath(raw: String): String =
        raw.trim().trim('\\', '/').replace('/', '\\')

    private fun joinSmbPath(dir: String, file: String): String =
        if (dir.isBlank()) file else "$dir\\$file"

    private fun formatError(config: SmbWatchConfig, err: Throwable): String {
        val root = generateSequence(err) { it.cause }.lastOrNull() ?: err
        AppDebugLog.w(TAG, "SMB operation failed for ${config.formattedUncPath()}: ${root.message}", err)
        if (root is SMBApiException) {
            return when (root.status) {
                NtStatus.STATUS_LOGON_FAILURE -> "Неверный логин или пароль SMB"
                NtStatus.STATUS_ACCESS_DENIED -> "Доступ к папке «${config.share}» запрещён (проверьте права на запись)"
                NtStatus.STATUS_BAD_NETWORK_NAME -> "Общая папка «${config.share}» не найдена на ${config.host}"
                else -> "Ошибка SMB (${root.status.name}): ${root.message ?: "неизвестно"}"
            }
        }
        return when (root) {
            is UnknownHostException -> "Не удалось найти сервер «${config.host}» в сети (попробуйте IP-адрес)"
            is ConnectException -> "Сервер «${config.host}» отклонил подключение на порт 445 (проверьте SMB / фаервол)"
            is SocketTimeoutException -> "Таймаут подключения к «${config.host}» (проверьте Wi-Fi и адрес)"
            else -> root.message ?: err.message ?: "Ошибка подключения по SMB"
        }
    }

    companion object {
        private const val NEGATIVE_HOST_CACHE_TTL_MS = 30_000L
        private val negativeHostCache = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val resolverExecutor = java.util.concurrent.Executors.newCachedThreadPool { r ->
            Thread(r, "rubooks-host-resolve").apply { isDaemon = true }
        }

        internal fun clearNegativeHostCache(host: String = "") {
            val key = host.trim().lowercase()
            if (key.isEmpty()) negativeHostCache.clear() else negativeHostCache.remove(key)
        }

        internal fun resolveHostAddress(host: String, timeoutMs: Long = 1600L): String {
            val clean = host.trim()
            if (clean.isEmpty()) return clean
            if (isIpv4Literal(clean)) return clean

            val cacheKey = clean.lowercase()
            val cachedFailAt = negativeHostCache[cacheKey]
            if (cachedFailAt != null && (System.currentTimeMillis() - cachedFailAt) < NEGATIVE_HOST_CACHE_TTL_MS) {
                return clean
            }

            // Probe DNS, mDNS (.local) and NetBIOS concurrently with bounded wait so offline LAN hosts don't stall for 25s+
            val winner = java.util.concurrent.atomic.AtomicReference<String?>(null)
            val tasks = buildList<() -> String?> {
                add { runCatching { InetAddress.getByName(clean).hostAddress }.getOrNull()?.takeIf { it.isNotBlank() } }
                if (!clean.contains('.')) {
                    add { runCatching { InetAddress.getByName("$clean.local").hostAddress }.getOrNull()?.takeIf { it.isNotBlank() } }
                    add { resolveViaNetBios(clean)?.takeIf { it.isNotBlank() } }
                }
            }
            val doneSignal = java.util.concurrent.CountDownLatch(1)
            val remaining = java.util.concurrent.atomic.AtomicInteger(tasks.size)
            val futures = tasks.map { probe ->
                resolverExecutor.submit {
                    try {
                        val ip = probe()
                        if (!ip.isNullOrBlank() && winner.compareAndSet(null, ip)) {
                            doneSignal.countDown()
                        }
                    } finally {
                        if (remaining.decrementAndGet() == 0) {
                            doneSignal.countDown()
                        }
                    }
                }
            }
            runCatching { doneSignal.await(timeoutMs, TimeUnit.MILLISECONDS) }
            val resolved = winner.get()
            if (!resolved.isNullOrBlank()) {
                negativeHostCache.remove(cacheKey)
                return resolved
            }
            futures.forEach { it.cancel(true) }
            negativeHostCache[cacheKey] = System.currentTimeMillis()
            return clean
        }

        internal fun isIpv4Literal(host: String): Boolean {
            val parts = host.split('.')
            if (parts.size != 4) return false
            return parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
        }

        /**
         * Encodes a short NetBIOS name (up to 15 chars, uppercased & space-padded to 15 + 0x00 suffix)
         * into RFC 1001/1002 32-byte first-level encoded label (`'A' + nibble`).
         */
        internal fun encodeNetBiosName(name: String): ByteArray {
            val upper = name.trim().uppercase().take(15).padEnd(15, ' ')
            val raw16 = ByteArray(16)
            for (i in 0 until 15) {
                raw16[i] = upper[i].code.toByte()
            }
            raw16[15] = 0x00 // Workstation / File Server service suffix
            val out = ByteArray(34)
            out[0] = 32 // length of encoded name
            var idx = 1
            for (b in raw16) {
                val v = b.toInt() and 0xFF
                out[idx++] = ('A'.code + ((v ushr 4) and 0x0F)).toByte()
                out[idx++] = ('A'.code + (v and 0x0F)).toByte()
            }
            out[33] = 0x00 // root terminator
            return out
        }

        internal fun buildNbnsQueryPacket(name: String, txId: Int = 0x5242): ByteArray {
            val encoded = encodeNetBiosName(name)
            val pkt = ByteArray(12 + encoded.size + 4)
            pkt[0] = ((txId ushr 8) and 0xFF).toByte()
            pkt[1] = (txId and 0xFF).toByte()
            pkt[2] = 0x01 // recursion desired + standard query
            pkt[3] = 0x10 // broadcast flag
            pkt[4] = 0x00
            pkt[5] = 0x01 // QDCOUNT = 1
            System.arraycopy(encoded, 0, pkt, 12, encoded.size)
            val tail = 12 + encoded.size
            pkt[tail] = 0x00
            pkt[tail + 1] = 0x20 // QTYPE = NB (0x0020)
            pkt[tail + 2] = 0x00
            pkt[tail + 3] = 0x01 // QCLASS = IN (0x0001)
            return pkt
        }

        internal val PART_DIR_REGEX = Regex(
            "^(?:cd|disc|disk|part|диск|часть|том)\\s*[-_.]?\\s*\\d+|\\d{1,3}$",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Strips redundant top-level single-folder wrappers inside a remote release directory
         * (e.g. `Author - Title/001.mp3` -> `001.mp3`), while preserving disc subfolders (`CD1`, `CD2`)
         * and multi-subfolder hierarchies.
         */
        internal fun unwrapRedundantWrapperFolders(relativePaths: List<String>): List<String> {
            if (relativePaths.isEmpty()) return emptyList()
            var current = relativePaths.map { it.trimStart('\\', '/').replace('\\', '/') }
            while (true) {
                if (current.any { !it.contains('/') }) break
                val firstSegs = current.mapTo(hashSetOf()) { it.substringBefore('/') }
                if (firstSegs.size != 1) break
                val wrapper = firstSegs.first()
                if (wrapper.isBlank() || PART_DIR_REGEX.matches(wrapper.trim())) break
                current = current.map { it.substringAfter('/') }
            }
            return current
        }

        private fun resolveViaNetBios(host: String): String? {
            if (host.length > 15) return null
            val query = buildNbnsQueryPacket(host)
            val targets = linkedSetOf<InetAddress>()
            runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    for (addr in iface.interfaceAddresses) {
                        val bcast = addr.broadcast
                        if (bcast is Inet4Address) {
                            targets += bcast
                        }
                    }
                }
            }
            runCatching { targets += InetAddress.getByName("255.255.255.255") }

            return runCatching {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 1200
                    for (target in targets) {
                        runCatching {
                            socket.send(DatagramPacket(query, query.size, target, 137))
                        }
                    }
                    val buf = ByteArray(512)
                    val resp = DatagramPacket(buf, buf.size)
                    socket.receive(resp)
                    // Verify NBNS response RDATA ends with 6 bytes per entry: [2B flags][4B IPv4]
                    val len = resp.length
                    if (len >= 56 && buf[0] == query[0] && buf[1] == query[1] && (buf[3].toInt() and 0x0F) == 0) {
                        val b1 = buf[len - 4].toInt() and 0xFF
                        val b2 = buf[len - 3].toInt() and 0xFF
                        val b3 = buf[len - 2].toInt() and 0xFF
                        val b4 = buf[len - 1].toInt() and 0xFF
                        if (b1 != 0) "$b1.$b2.$b3.$b4" else null
                    } else {
                        resp.address?.hostAddress
                    }
                }
            }.getOrNull()
        }
    }
}
