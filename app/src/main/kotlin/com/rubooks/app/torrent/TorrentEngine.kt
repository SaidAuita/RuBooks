package com.rubooks.app.torrent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.util.Log
import com.rubooks.app.data.catalog.CatalogRepository
import com.rubooks.app.data.library.AudioFileFormats
import com.rubooks.app.data.library.SavedTorrentRecord
import com.rubooks.app.data.library.UserDatabase
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.TorrentDownloadItem
import com.rubooks.app.data.model.TorrentFileItem
import com.rubooks.app.data.model.TorrentPolicyHelper
import com.rubooks.app.data.model.TorrentSeedingMode
import com.rubooks.app.data.model.TorrentStateLabel
import com.rubooks.app.data.settings.SettingsRepository
import com.rubooks.app.data.torrents.PhoneBookPathHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.libtorrent4j.AlertListener
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.swig.file_progress_flags_t
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class ParsedTorrentFileEntry(
    val relativePath: String,
    val sizeBytes: Long,
)

data class ParsedTorrentStructure(
    val infoHash: String,
    val name: String,
    val files: List<ParsedTorrentFileEntry>,
    val torrentBytes: ByteArray?,
)

class TorrentEngine(
    private val context: Context,
    private val catalogRepository: CatalogRepository,
    private val userDatabase: UserDatabase,
    private val settingsRepository: SettingsRepository,
) {
    // All libtorrent4j SWIG calls run strictly on this single thread to prevent native races/SIGSEGV.
    private val torrentDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "RuBooks-LibTorrent").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private val scope = CoroutineScope(SupervisorJob() + torrentDispatcher)
    private var session: SessionManager? = null

    private val metadataMap = ConcurrentHashMap<String, SavedTorrentRecord>()
    private val pausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val policyPausedHashes = ConcurrentHashMap.newKeySet<String>()
    private val markedFinishedHashes = ConcurrentHashMap.newKeySet<String>()
    private val localAudioCache = ConcurrentHashMap<String, List<TorrentFileItem>>()
    private val prioritizedHashes = ConcurrentHashMap.newKeySet<String>()
    private val exportedCoverHashes = ConcurrentHashMap.newKeySet<String>()
    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var currentSeedingMode: TorrentSeedingMode = TorrentSeedingMode.STOP_AFTER_DOWNLOAD

    @Volatile
    private var currentWifiOnly: Boolean = false

    private val _downloads = MutableStateFlow<List<TorrentDownloadItem>>(emptyList())
    val downloads: StateFlow<List<TorrentDownloadItem>> = _downloads.asStateFlow()

    @Volatile
    private var initialized = false

    // Alert listener NEVER touches TorrentHandle/SWIG objects synchronously on the alert thread.
    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.STATE_CHANGED.swig(),
            AlertType.PIECE_FINISHED.swig(),
            AlertType.TORRENT_FINISHED.swig(),
            AlertType.TORRENT_ERROR.swig(),
        )

        override fun alert(alert: Alert<*>) {
            refreshSignal.trySend(Unit)
        }
    }

    @Synchronized
    fun ensureStarted() {
        if (initialized && session != null) return
        initialized = true
        scope.launch {
            val snap = settingsRepository.getSnapshot()
            currentSeedingMode = snap.torrentSeedingMode
            currentWifiOnly = snap.wifiOnly
            startSessionInternal()
            restoreSavedTorrents()
            launch(Dispatchers.IO) {
                settingsRepository.settingsFlow.collectLatest { updated ->
                    val changed = updated.torrentSeedingMode != currentSeedingMode || updated.wifiOnly != currentWifiOnly
                    currentSeedingMode = updated.torrentSeedingMode
                    currentWifiOnly = updated.wifiOnly
                    if (changed) {
                        onPolicyChanged()
                    }
                }
            }
            launch {
                for (ignored in refreshSignal) {
                    refreshSnapshotsOnTorrentThread()
                    delay(350L)
                }
            }
            while (isActive) {
                if (metadataMap.isNotEmpty()) {
                    applyPolicyChecksOnTorrentThread()
                    refreshSnapshotsOnTorrentThread()
                }
                delay(1200L)
            }
        }
    }

    private fun startSessionInternal() {
        if (session != null) return
        runCatching {
            val pack = SettingsPack().apply {
                connectionsLimit(180)
                activeDownloads(3)
                activeSeeds(3)
                activeLimit(8)
            }
            val mgr = SessionManager(false)
            mgr.addListener(alertListener)
            mgr.start(SessionParams(pack))
            session = mgr
            Log.i("RuBooksTorrent", "libtorrent4j session started")
        }.onFailure { err ->
            Log.e("RuBooksTorrent", "Failed to start libtorrent4j session", err)
        }
    }

    private suspend fun restoreSavedTorrents() {
        val saved = userDatabase.getSavedTorrents()
        val allowSeeding = isSeedingAllowedNow()
        for (rec in saved) {
            val key = rec.infoHash.lowercase()
            metadataMap[key] = rec
            if (rec.isFinished) {
                markedFinishedHashes.add(key)
                if (!allowSeeding) {
                    policyPausedHashes.add(key)
                    continue
                }
            }
            val dir = File(rec.savePath).apply { mkdirs() }
            runCatching {
                val existing = findHandle(key)
                if (existing == null) {
                    session?.download(rec.magnetUrl, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                }
            }.onFailure { err ->
                Log.w("RuBooksTorrent", "Restore torrent failed for $key", err)
            }
        }
        refreshSnapshotsOnTorrentThread()
    }

    fun onPolicyChanged() {
        scope.launch {
            applyPolicyChecksOnTorrentThread()
            refreshSnapshotsOnTorrentThread()
        }
    }

    private fun isDeviceCharging(): Boolean {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return false
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        if (plugged != 0) return true
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    private fun isWifiConnected(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    private fun isSeedingAllowedNow(): Boolean = TorrentPolicyHelper.isSeedingAllowed(
        mode = currentSeedingMode,
        isCharging = isDeviceCharging(),
        isWifi = isWifiConnected(),
    )

    private fun applyPolicyChecksOnTorrentThread() {
        val allowSeeding = isSeedingAllowedNow()
        val allowDownloadByWifi = !currentWifiOnly || isWifiConnected()

        for ((hash, rec) in metadataMap) {
            if (pausedHashes.contains(hash)) continue

            val handle = findHandle(hash)
            if (handle == null) {
                if (rec.isFinished && allowSeeding) {
                    val dir = File(rec.savePath)
                    if (dir.exists()) {
                        policyPausedHashes.remove(hash)
                        startSessionInternal()
                        runCatching {
                            session?.download(rec.magnetUrl, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                        }
                    }
                }
                continue
            }

            val status = runCatching { handle.status() }.getOrNull() ?: continue
            val isFinished = rec.isFinished ||
                status.isFinished ||
                status.state() == TorrentStatus.State.SEEDING ||
                status.state() == TorrentStatus.State.FINISHED

            if (isFinished) {
                if (!rec.isFinished) {
                    metadataMap[hash] = rec.copy(isFinished = true)
                }
                if (markedFinishedHashes.add(hash)) {
                    scope.launch(Dispatchers.IO) {
                        userDatabase.markTorrentFinished(hash)
                    }
                }
                if (allowSeeding) {
                    if (policyPausedHashes.remove(hash)) {
                        runCatching { handle.resume() }
                    }
                } else {
                    if (policyPausedHashes.add(hash) || status.state() == TorrentStatus.State.SEEDING) {
                        runCatching { handle.pause() }
                    }
                }
            } else {
                if (!allowDownloadByWifi) {
                    if (policyPausedHashes.add(hash)) {
                        runCatching { handle.pause() }
                    }
                } else if (policyPausedHashes.remove(hash)) {
                    runCatching { handle.resume() }
                }
            }
        }
    }

    private fun localAudioFilesFor(hash: String, savePath: String): List<TorrentFileItem> {
        localAudioCache[hash]?.let { return it }
        val dir = File(savePath)
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        val scanned = dir.walkTopDown()
            .filter { it.isFile && AudioFileFormats.isAudioFile(it.name) }
            .sortedWith { a, b -> AudioFileFormats.naturalCompare(a.absolutePath, b.absolutePath) }
            .mapIndexed { idx, f ->
                val rel = runCatching { f.relativeTo(dir).path }.getOrDefault(f.name)
                TorrentFileItem(
                    index = idx,
                    name = f.name,
                    relativePath = rel,
                    absolutePath = f.absolutePath,
                    sizeBytes = f.length().coerceAtLeast(0L),
                    downloadedBytes = f.length().coerceAtLeast(0L),
                    isAudio = true,
                )
            }
            .toList()
        if (scanned.isNotEmpty()) {
            localAudioCache[hash] = scanned
        }
        return scanned
    }

    suspend fun startBookDownload(book: CatalogBook): Result<String> {
        val magnet = book.magnetUrl?.takeIf { it.isNotBlank() }
            ?: return Result.failure(IllegalStateException("У книги отсутствует magnet-ссылка"))
        val hash = extractInfoHash(magnet)
            ?: return Result.failure(IllegalStateException("Некорректная magnet-ссылка"))

        ensureStarted()

        val settings = settingsRepository.getSnapshot()
        val rootDir = File(settings.downloadFolderPath).let {
            if (com.rubooks.app.data.settings.StorageAccessHelper.isDirectoryActuallyWritable(it)) {
                it
            } else {
                settingsRepository.defaultDownloadDir()
            }
        }
        val rawFields = runCatching { catalogRepository.getRawFieldsById(book.topicId) }.getOrNull()
        val bookDir = PhoneBookPathHelper.resolveDirectory(
            rootDir = rootDir,
            phoneTemplateId = settings.phoneAudioTemplateId,
            customTemplates = settings.pathTemplates,
            missingPolicy = settings.missingValuePolicy,
            catalogBook = book,
            rawFields = rawFields,
            fallbackTopicId = book.topicId,
            fallbackTitle = book.title.ifBlank { hash.take(8) },
            fallbackAuthor = book.author,
            fallbackPerformer = book.performer,
        ).apply {
            mkdirs()
        }

        val record = SavedTorrentRecord(
            infoHash = hash,
            topicId = book.topicId,
            title = book.title,
            author = book.author,
            coverUrl = book.coverUrl,
            magnetUrl = magnet,
            savePath = bookDir.absolutePath,
        )
        metadataMap[hash] = record
        pausedHashes.remove(hash)
        userDatabase.saveTorrent(record)

        withContext(torrentDispatcher) {
            startSessionInternal()
            val mgr = session ?: error("Торрент-сессия не запущена")
            val existing = findHandle(hash)
            if (existing == null) {
                mgr.download(magnet, bookDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                existing.resume()
            }
            refreshSnapshotsOnTorrentThread()
        }

        startForegroundService()
        return Result.success(hash)
    }

    suspend fun fetchTorrentFileBytes(magnet: String, timeoutSec: Int = 25): Result<ByteArray> {
        ensureStarted()
        withContext(torrentDispatcher) { startSessionInternal() }
        val mgr = session ?: return Result.failure(IllegalStateException("Торрент-сессия не запущена"))
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val tmpDir = File(context.cacheDir, "magnet_meta_${System.currentTimeMillis()}").apply { mkdirs() }
                try {
                    val bytes = mgr.fetchMagnet(magnet, timeoutSec, tmpDir)
                    if (bytes == null || bytes.isEmpty()) {
                        error("Не удалось получить .torrent метаданные (нет пиров или таймаут)")
                    }
                    bytes
                } finally {
                    runCatching { tmpDir.deleteRecursively() }
                }
            }
        }
    }

    suspend fun resolveTorrentStructure(
        magnet: String,
        infoHashHint: String? = null,
        requireTorrentBytes: Boolean = false,
        timeoutSec: Int = 25,
    ): Result<ParsedTorrentStructure> {
        val hash = (infoHashHint?.takeIf { it.isNotBlank() } ?: extractInfoHash(magnet))?.lowercase().orEmpty()
        if (hash.isNotEmpty()) {
            val existingInfo = withContext(torrentDispatcher) {
                startSessionInternal()
                findHandle(hash)?.torrentFile()
            }
            if (existingInfo != null && !requireTorrentBytes) {
                return Result.success(structureFromTorrentInfo(existingInfo, torrentBytes = null))
            }
        }
        val bytesRes = fetchTorrentFileBytes(magnet, timeoutSec = timeoutSec)
        if (bytesRes.isFailure) {
            // If we at least had existingInfo in memory, fall back to it without raw bytes
            if (hash.isNotEmpty()) {
                val existingInfo = withContext(torrentDispatcher) { findHandle(hash)?.torrentFile() }
                if (existingInfo != null) {
                    return Result.success(structureFromTorrentInfo(existingInfo, torrentBytes = null))
                }
            }
            return Result.failure(bytesRes.exceptionOrNull() ?: IllegalStateException("Не удалось получить метаданные торрента"))
        }
        val bytes = bytesRes.getOrThrow()
        return withContext(Dispatchers.IO) {
            runCatching {
                val ti = TorrentInfo.bdecode(bytes)
                structureFromTorrentInfo(ti, torrentBytes = bytes)
            }
        }
    }

    private fun structureFromTorrentInfo(ti: TorrentInfo, torrentBytes: ByteArray?): ParsedTorrentStructure {
        val fs = ti.files()
        val entries = (0 until fs.numFiles()).map { idx ->
            ParsedTorrentFileEntry(
                relativePath = (fs.filePath(idx) ?: "file_$idx").replace('/', '\\').trim('\\'),
                sizeBytes = fs.fileSize(idx).coerceAtLeast(0L),
            )
        }
        return ParsedTorrentStructure(
            infoHash = ti.infoHash().toHex().lowercase(),
            name = ti.name().orEmpty(),
            files = entries,
            torrentBytes = torrentBytes,
        )
    }

    suspend fun removeTorrentOnlyKeepingHistory(hash: String) {
        val key = hash.lowercase()
        pausedHashes.remove(key)
        policyPausedHashes.remove(key)
        markedFinishedHashes.remove(key)
        localAudioCache.remove(key)
        prioritizedHashes.remove(key)
        metadataMap.remove(key)
        withContext(torrentDispatcher) {
            val h = findHandle(key)
            if (h != null) {
                runCatching { session?.remove(h) }
            }
            userDatabase.deleteTorrent(key)
            refreshSnapshotsOnTorrentThread()
        }
    }

    fun pause(hash: String) {
        val key = hash.lowercase()
        pausedHashes.add(key)
        scope.launch {
            findHandle(key)?.pause()
            refreshSnapshotsOnTorrentThread()
        }
    }

    fun resume(hash: String) {
        ensureStarted()
        val key = hash.lowercase()
        pausedHashes.remove(key)
        scope.launch {
            findHandle(key)?.resume()
            refreshSnapshotsOnTorrentThread()
        }
        startForegroundService()
    }

    fun remove(hash: String, deleteFiles: Boolean = true) {
        val key = hash.lowercase()
        pausedHashes.remove(key)
        policyPausedHashes.remove(key)
        markedFinishedHashes.remove(key)
        localAudioCache.remove(key)
        prioritizedHashes.remove(key)
        val rec = metadataMap.remove(key)
        scope.launch {
            val h = findHandle(key)
            if (h != null) {
                runCatching { session?.remove(h) }
            }
            if (deleteFiles && rec != null) {
                runCatching { File(rec.savePath).deleteRecursively() }
            }
            userDatabase.deleteTorrent(key)
            refreshSnapshotsOnTorrentThread()
        }
    }

    fun shutdown() {
        scope.launch {
            runCatching {
                session?.removeListener(alertListener)
                session?.stop()
            }
            session = null
            initialized = false
        }
    }

    private fun findHandle(hashHex: String): TorrentHandle? {
        val mgr = session ?: return null
        return runCatching {
            val sha1 = Sha1Hash.parseHex(hashHex)
            val h = mgr.find(sha1)
            if (h != null && h.isValid) h else null
        }.getOrNull()
    }

    private fun startForegroundService() {
        runCatching {
            val intent = Intent(context, TorrentDownloadService::class.java)
            context.startForegroundService(intent)
        }
    }

    private fun applySequentialAndPrioritiesIfNeeded(hash: String, handle: TorrentHandle) {
        if (prioritizedHashes.contains(hash)) return
        runCatching {
            val ti = handle.torrentFile() ?: return
            val fs = ti.files() ?: return
            val n = fs.numFiles()
            if (n <= 0) return

            val audioIndices = (0 until n)
                .filter { AudioFileFormats.isAudioFile(fs.fileName(it) ?: "") }
                .sortedWith { a, b ->
                    AudioFileFormats.naturalCompare(fs.filePath(a) ?: "", fs.filePath(b) ?: "")
                }

            val priorities = Array(n) { Priority.DEFAULT }
            audioIndices.forEachIndexed { order, fileIdx ->
                priorities[fileIdx] = when {
                    order == 0 -> Priority.fromSwig(7)
                    order == 1 -> Priority.fromSwig(6)
                    order in 2..3 -> Priority.fromSwig(5)
                    else -> Priority.fromSwig(4)
                }
            }
            handle.prioritizeFiles(priorities)
            prioritizedHashes.add(hash)
        }
    }

    private fun refreshSnapshotsOnTorrentThread() {
        val items = metadataMap.entries.mapNotNull { (hash, rec) ->
            val handle = findHandle(hash)
            if (handle == null) {
                val topicId = rec.topicId
                val coverModel: Any? = topicId?.let { catalogRepository.resolveLocalCoverModel(it) } ?: rec.coverUrl
                if (rec.isFinished) {
                    val files = localAudioFilesFor(hash, rec.savePath)
                    val totalAudio = files.sumOf { it.sizeBytes }
                    TorrentDownloadItem(
                        infoHash = hash,
                        topicId = topicId,
                        title = rec.title,
                        author = rec.author,
                        coverModel = coverModel,
                        savePath = rec.savePath,
                        state = TorrentStateLabel.COMPLETED,
                        progress = 1f,
                        downloadSpeedBytesPerSec = 0L,
                        uploadSpeedBytesPerSec = 0L,
                        numPeers = 0,
                        numSeeds = 0,
                        totalBytes = totalAudio,
                        downloadedBytes = totalAudio,
                        files = files,
                    )
                } else {
                    TorrentDownloadItem(
                        infoHash = hash,
                        topicId = topicId,
                        title = rec.title,
                        author = rec.author,
                        coverModel = coverModel,
                        savePath = rec.savePath,
                        state = if (pausedHashes.contains(hash)) TorrentStateLabel.PAUSED else TorrentStateLabel.METADATA,
                        progress = 0f,
                        downloadSpeedBytesPerSec = 0L,
                        uploadSpeedBytesPerSec = 0L,
                        numPeers = 0,
                        numSeeds = 0,
                        totalBytes = 0L,
                        downloadedBytes = 0L,
                    )
                }
            } else {
                runCatching {
                    applySequentialAndPrioritiesIfNeeded(hash, handle)
                    buildItem(hash, handle, rec)
                }.getOrNull()
            }
        }.sortedByDescending { it.state == TorrentStateLabel.DOWNLOADING }
        _downloads.value = items
    }

    private fun buildItem(
        hash: String,
        handle: TorrentHandle,
        rec: SavedTorrentRecord?,
    ): TorrentDownloadItem {
        val status = handle.status()
        val savePath = rec?.savePath ?: runCatching { handle.savePath() }.getOrDefault("")
        val ti = handle.torrentFile()

        val files = if (ti != null) {
            val fs = ti.files()
            val progressArr = runCatching { handle.fileProgress() }.getOrDefault(longArrayOf())
            (0 until fs.numFiles()).map { idx ->
                val relPath = fs.filePath(idx) ?: "file_$idx"
                val name = fs.fileName(idx) ?: relPath.substringAfterLast('/')
                val size = fs.fileSize(idx).coerceAtLeast(0L)
                val done = if (idx < progressArr.size) progressArr[idx].coerceAtLeast(0L) else 0L
                val absFile = File(savePath, relPath)
                TorrentFileItem(
                    index = idx,
                    name = name,
                    relativePath = relPath,
                    absolutePath = absFile.absolutePath,
                    sizeBytes = size,
                    downloadedBytes = done,
                    isAudio = AudioFileFormats.isAudioFile(name),
                )
            }.sortedWith { a, b -> AudioFileFormats.naturalCompare(a.relativePath, b.relativePath) }
        } else {
            emptyList()
        }

        val isTorrentFinished = rec?.isFinished == true ||
            status.state() == TorrentStatus.State.SEEDING ||
            status.state() == TorrentStatus.State.FINISHED ||
            status.isFinished

        if (isTorrentFinished && rec != null && !rec.isFinished) {
            metadataMap[hash] = rec.copy(isFinished = true)
            if (markedFinishedHashes.add(hash)) {
                scope.launch(Dispatchers.IO) {
                    userDatabase.markTorrentFinished(hash)
                }
            }
        }

        val allowSeeding = isSeedingAllowedNow()
        if (isTorrentFinished && !allowSeeding && !pausedHashes.contains(hash)) {
            if (policyPausedHashes.add(hash) || status.state() == TorrentStatus.State.SEEDING) {
                runCatching { handle.pause() }
            }
        }

        val stateLabel = when {
            isTorrentFinished && !allowSeeding -> TorrentStateLabel.COMPLETED
            pausedHashes.contains(hash) -> TorrentStateLabel.PAUSED
            !status.hasMetadata() -> TorrentStateLabel.METADATA
            status.state() == TorrentStatus.State.CHECKING_FILES -> TorrentStateLabel.CHECKING
            isTorrentFinished -> TorrentStateLabel.SEEDING
            else -> TorrentStateLabel.DOWNLOADING
        }

        val topicId = rec?.topicId
        if (isTorrentFinished && !topicId.isNullOrBlank() && exportedCoverHashes.add(hash)) {
            val audioDirs = files.filter { it.isAudio }.mapNotNull { File(it.absolutePath).parentFile }.distinct()
            val coverDest = if (audioDirs.size == 1) audioDirs.first() else File(savePath)
            scope.launch(Dispatchers.IO) {
                catalogRepository.saveCoverJpgToBookFolder(topicId, coverDest)
            }
        }
        val coverModel: Any? = topicId?.let { catalogRepository.resolveLocalCoverModel(it) } ?: rec?.coverUrl

        return TorrentDownloadItem(
            infoHash = hash,
            topicId = topicId,
            title = rec?.title ?: status.name().ifBlank { hash },
            author = rec?.author ?: "",
            coverModel = coverModel,
            savePath = savePath,
            state = stateLabel,
            progress = status.progress().coerceIn(0f, 1f),
            downloadSpeedBytesPerSec = status.downloadRate().toLong().coerceAtLeast(0L),
            uploadSpeedBytesPerSec = status.uploadRate().toLong().coerceAtLeast(0L),
            numPeers = status.numPeers(),
            numSeeds = status.numSeeds(),
            totalBytes = status.totalWanted().coerceAtLeast(0L),
            downloadedBytes = status.totalWantedDone().coerceAtLeast(0L),
            files = files,
        )
    }

    suspend fun findDhtPeersCount(hashHex: String, timeoutSec: Int = 4): Int = withContext(torrentDispatcher) {
        startSessionInternal()
        val mgr = session ?: return@withContext 0
        runCatching {
            val peers = mgr.dhtGetPeers(Sha1Hash.parseHex(hashHex), timeoutSec)
            peers?.size ?: 0
        }.getOrDefault(0)
    }

    private fun extractInfoHash(magnet: String): String? = extractInfoHashHex(magnet)

    companion object {
        fun extractInfoHashHex(magnet: String): String? {
            val hex = Regex("urn:btih:([A-Fa-f0-9]{40})", RegexOption.IGNORE_CASE).find(magnet)
            if (hex != null) return hex.groupValues[1].lowercase()
            val b32 = Regex("urn:btih:([A-Z2-7]{32})", RegexOption.IGNORE_CASE).find(magnet)
            if (b32 != null) {
                val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
                var buffer = 0
                var bits = 0
                val out = mutableListOf<Byte>()
                for (ch in b32.groupValues[1].uppercase()) {
                    val v = alphabet.indexOf(ch)
                    if (v < 0) continue
                    buffer = (buffer shl 5) or v
                    bits += 5
                    if (bits >= 8) {
                        out.add(((buffer shr (bits - 8)) and 0xFF).toByte())
                        bits -= 8
                    }
                }
                return out.joinToString("") { "%02x".format(it) }
            }
            return null
        }
    }
}
