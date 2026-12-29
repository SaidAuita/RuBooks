package com.rubooks.app.torrent

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import org.libtorrent4j.swig.settings_pack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
import org.libtorrent4j.swig.torrent_flags_t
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

internal object TorrentPauseStateHelper {
    fun isExplicitlyPaused(
        isPausedFlagSet: Boolean,
        isAutoManagedFlagSet: Boolean,
    ): Boolean = isPausedFlagSet && !isAutoManagedFlagSet

    fun shouldEnforcePause(
        isManualPaused: Boolean,
        isPolicyPaused: Boolean,
        isPausedFlagSet: Boolean,
        isAutoManagedFlagSet: Boolean,
    ): Boolean = (isManualPaused || isPolicyPaused) &&
        !isExplicitlyPaused(isPausedFlagSet, isAutoManagedFlagSet)

    fun resolveStateLabel(
        isTorrentFinished: Boolean,
        allowSeeding: Boolean,
        isManualPaused: Boolean,
        hasMetadata: Boolean,
        isCheckingFiles: Boolean,
    ): TorrentStateLabel = when {
        isTorrentFinished && !allowSeeding -> TorrentStateLabel.COMPLETED
        isManualPaused -> TorrentStateLabel.PAUSED
        !hasMetadata -> TorrentStateLabel.METADATA
        isCheckingFiles -> TorrentStateLabel.CHECKING
        isTorrentFinished -> TorrentStateLabel.SEEDING
        else -> TorrentStateLabel.DOWNLOADING
    }

    fun parseSelectedChaptersCsv(csv: String?): Set<Int>? {
        val raw = csv?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val parsed = raw.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it >= 0 }
            .toSet()
        return parsed.takeIf { it.isNotEmpty() }
    }

    fun encodeSelectedChaptersCsv(indices: Set<Int>?): String? {
        if (indices == null || indices.isEmpty()) return null
        return indices.filter { it >= 0 }.sorted().joinToString(",")
    }

    val PREVIEW_CHAPTER_INDICES: Set<Int> = setOf(0, 1)

    fun resolveSelectedChapters(
        selectedChaptersCsv: String?,
        firstChapterOnly: Boolean,
    ): Set<Int>? = parseSelectedChaptersCsv(selectedChaptersCsv)
        ?: if (firstChapterOnly) PREVIEW_CHAPTER_INDICES else null

    fun computeFilePrioritySwigValues(
        fileNames: List<String>,
        filePaths: List<String>,
        selectedAudioOrderIndices: Set<Int>?,
    ): IntArray {
        val n = fileNames.size
        if (n <= 0) return IntArray(0)
        val audioIndices = (0 until n)
            .filter { AudioFileFormats.isAudioFile(fileNames[it]) }
            .sortedWith { a, b ->
                AudioFileFormats.naturalCompare(filePaths[a], filePaths[b])
            }
        if (selectedAudioOrderIndices != null && audioIndices.size > 1) {
            val validOrders = selectedAudioOrderIndices.filter { it in audioIndices.indices }.sorted()
            if (validOrders.isNotEmpty() && validOrders.size < audioIndices.size) {
                val out = IntArray(n) { Priority.IGNORE.swig().toInt() }
                validOrders.forEachIndexed { rank, orderIdx ->
                    val fileIdx = audioIndices[orderIdx]
                    out[fileIdx] = when {
                        rank == 0 -> 7
                        rank == 1 -> 6
                        rank in 2..3 -> 5
                        else -> 4
                    }
                }
                return out
            }
        }
        val out = IntArray(n) { Priority.DEFAULT.swig().toInt() }
        audioIndices.forEachIndexed { order, fileIdx ->
            out[fileIdx] = when {
                order == 0 -> 7
                order == 1 -> 6
                order in 2..3 -> 5
                else -> 4
            }
        }
        return out
    }

    fun computeFilePrioritySwigValues(
        fileNames: List<String>,
        filePaths: List<String>,
        firstChapterOnly: Boolean,
    ): IntArray = computeFilePrioritySwigValues(
        fileNames = fileNames,
        filePaths = filePaths,
        selectedAudioOrderIndices = if (firstChapterOnly) PREVIEW_CHAPTER_INDICES else null,
    )

    fun shouldAutoPauseAfterPartialSelection(
        selectedAudioOrderIndices: Set<Int>?,
        audioCount: Int,
        completedAudioOrderIndices: Set<Int>,
    ): Boolean {
        if (selectedAudioOrderIndices == null || audioCount <= 1) return false
        val valid = selectedAudioOrderIndices.filter { it in 0 until audioCount }
        if (valid.isEmpty() || valid.size >= audioCount) return false
        return valid.all { it in completedAudioOrderIndices }
    }

    fun shouldAutoPauseAfterFirstChapter(
        firstChapterOnly: Boolean,
        audioCount: Int,
        firstAudioComplete: Boolean,
    ): Boolean = shouldAutoPauseAfterPartialSelection(
        selectedAudioOrderIndices = if (firstChapterOnly) setOf(0) else null,
        audioCount = audioCount,
        completedAudioOrderIndices = if (firstAudioComplete) setOf(0) else emptySet(),
    )

    fun isEffectivelyFinished(
        selectedAudioOrderIndices: Set<Int>?,
        audioCount: Int,
        recFinished: Boolean,
        statusFinished: Boolean,
        allAudioComplete: Boolean = true,
    ): Boolean {
        if (recFinished) return true
        if (selectedAudioOrderIndices != null && audioCount != 1 && selectedAudioOrderIndices.size < audioCount) {
            return false
        }
        if (audioCount > 0 && !allAudioComplete) {
            return false
        }
        return statusFinished
    }

    fun isEffectivelyFinished(
        firstChapterOnly: Boolean,
        audioCount: Int,
        recFinished: Boolean,
        statusFinished: Boolean,
        allAudioComplete: Boolean = true,
    ): Boolean = isEffectivelyFinished(
        selectedAudioOrderIndices = if (firstChapterOnly) setOf(0) else null,
        audioCount = audioCount,
        recFinished = recFinished,
        statusFinished = statusFinished,
        allAudioComplete = allAudioComplete,
    )
}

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
    private val manifestAttemptedHashes = ConcurrentHashMap.newKeySet<String>()
    private val prioritizedHashes = ConcurrentHashMap.newKeySet<String>()
    private val exportedCoverHashes = ConcurrentHashMap.newKeySet<String>()
    private val refreshSignal = Channel<Unit>(Channel.CONFLATED)
    private val manifestJson = Json { ignoreUnknownKeys = true }
    private val manifestDir by lazy { File(context.filesDir, "torrent_meta").apply { mkdirs() } }
    private val dhtStateFile by lazy { File(context.filesDir, "libtorrent_dht_state.bin") }
    private val metaHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile
    private var lastDhtSaveAtMs: Long = 0L

    @Volatile
    private var currentWarmUpDht: Boolean = true

    @Volatile
    private var currentSeedingMode: TorrentSeedingMode = TorrentSeedingMode.STOP_AFTER_DOWNLOAD

    @Volatile
    private var currentWifiOnly: Boolean = false

    private val _downloads = MutableStateFlow<List<TorrentDownloadItem>>(emptyList())
    val downloads: StateFlow<List<TorrentDownloadItem>> = _downloads.asStateFlow()

    @Volatile
    private var initialized = false

    @Volatile
    private var networkCallbackRegistered = false

    private val networkReconnectSignal = Channel<Unit>(Channel.CONFLATED)

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            networkReconnectSignal.trySend(Unit)
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            networkReconnectSignal.trySend(Unit)
        }

        override fun onLost(network: Network) {
            onPolicyChanged()
        }
    }

    // Alert listener NEVER touches TorrentHandle/SWIG objects synchronously on the alert thread.
    private val alertListener = object : AlertListener {
        override fun types(): IntArray = intArrayOf(
            AlertType.ADD_TORRENT.swig(),
            AlertType.METADATA_RECEIVED.swig(),
            AlertType.STATE_CHANGED.swig(),
            AlertType.TORRENT_PAUSED.swig(),
            AlertType.TORRENT_RESUMED.swig(),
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
            currentWarmUpDht = snap.warmUpLocalDhtOnStart
            if (currentWarmUpDht || userDatabase.getSavedTorrents().any { !it.isPaused && !it.isFinished }) {
                startSessionInternal()
            }
            registerNetworkCallbackIfNeeded()
            restoreSavedTorrents()
            launch {
                for (ignored in networkReconnectSignal) {
                    delay(1_500L)
                    handleNetworkReconnectOnTorrentThread()
                }
            }
            launch(Dispatchers.IO) {
                settingsRepository.settingsFlow.collectLatest { updated ->
                    val changed = updated.torrentSeedingMode != currentSeedingMode || updated.wifiOnly != currentWifiOnly
                    val dhtChanged = updated.warmUpLocalDhtOnStart != currentWarmUpDht
                    currentSeedingMode = updated.torrentSeedingMode
                    currentWifiOnly = updated.wifiOnly
                    currentWarmUpDht = updated.warmUpLocalDhtOnStart
                    if (changed) {
                        onPolicyChanged()
                    }
                    if (dhtChanged) {
                        if (currentWarmUpDht) {
                            scope.launch {
                                startSessionInternal()
                                session?.let { if (it.isRunning && it.isPaused) it.resume() }
                            }
                        } else {
                            stopSessionIfIdle()
                        }
                    }
                }
            }
            launch {
                for (ignored in refreshSignal) {
                    applyPolicyChecksOnTorrentThread()
                    refreshSnapshotsOnTorrentThread()
                    delay(350L)
                }
            }
            while (isActive) {
                if (metadataMap.isNotEmpty()) {
                    applyPolicyChecksOnTorrentThread()
                    refreshSnapshotsOnTorrentThread()
                }
                maybeSaveDhtStateOnTorrentThread()
                delay(1200L)
            }
        }
    }

    private fun buildOptimizedSettingsPack(): SettingsPack = SettingsPack().apply {
        connectionsLimit(200)
        activeDownloads(3)
        activeSeeds(3)
        activeLimit(8)
        setEnableDht(true)
        setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
        setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
        setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
        setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
        setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
        setString(
            settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
            "router.bittorrent.com:6881,router.utorrent.com:6881,dht.transmissionbt.com:6881,dht.aelitis.com:6881,dht.libtorrent.org:25401",
        )
    }

    private fun maybeSaveDhtStateOnTorrentThread(force: Boolean = false) {
        val mgr = session ?: return
        if (!mgr.isRunning) return
        val now = System.currentTimeMillis()
        if (!force && now - lastDhtSaveAtMs < 60_000L) return
        runCatching {
            if (mgr.stats().dhtNodes() >= 15L) {
                val bytes = mgr.saveState()
                if (bytes != null && bytes.isNotEmpty()) {
                    val tmp = File(dhtStateFile.parentFile, "${dhtStateFile.name}.tmp")
                    tmp.writeBytes(bytes)
                    tmp.renameTo(dhtStateFile)
                    lastDhtSaveAtMs = now
                }
            }
        }
    }

    fun getDhtStatus(): Pair<Boolean, Int> {
        val mgr = session ?: return false to 0
        if (!mgr.isRunning || mgr.isPaused) return false to 0
        return true to runCatching { mgr.stats().dhtNodes().toInt() }.getOrDefault(0)
    }

    private fun hasAnyActiveDownloadOrSeed(): Boolean {
        return metadataMap.keys.any { hash ->
            !pausedHashes.contains(hash) && !policyPausedHashes.contains(hash) && !markedFinishedHashes.contains(hash)
        }
    }

    fun pauseDhtIfIdle() {
        scope.launch {
            val mgr = session ?: return@launch
            if (!mgr.isRunning || mgr.isPaused) return@launch
            if (hasAnyActiveDownloadOrSeed()) return@launch
            maybeSaveDhtStateOnTorrentThread(force = true)
            runCatching {
                mgr.pause()
                Log.i("RuBooksTorrent", "Paused idle DHT session while app is in background")
            }
        }
    }

    fun resumeDhtIfRunning() {
        scope.launch {
            if (!currentWarmUpDht) return@launch
            val mgr = session
            if (mgr == null) {
                startSessionInternal()
            } else if (mgr.isRunning && mgr.isPaused) {
                runCatching {
                    mgr.resume()
                    Log.i("RuBooksTorrent", "Resumed DHT session on app foreground")
                }
            }
        }
    }

    internal suspend fun getOrStartSessionForDbSync(): SessionManager = withContext(torrentDispatcher) {
        startSessionInternal()
        session ?: error("Не удалось запустить локальную BitTorrent-сессию")
    }

    fun stopSessionIfIdle() {
        scope.launch {
            val mgr = session ?: return@launch
            if (hasAnyActiveDownloadOrSeed()) return@launch
            maybeSaveDhtStateOnTorrentThread(force = true)
            runCatching {
                if (mgr.isRunning) mgr.stop()
            }
            session = null
            Log.i("RuBooksTorrent", "Stopped idle libtorrent4j session")
        }
    }

    private fun startSessionInternal() {
        if (session != null) {
            session?.let { if (it.isRunning && it.isPaused) runCatching { it.resume() } }
            return
        }
        runCatching {
            val pack = buildOptimizedSettingsPack()
            val mgr = SessionManager(false)
            mgr.addListener(alertListener)
            val savedBytes = runCatching {
                if (dhtStateFile.isFile && dhtStateFile.length() > 32L) dhtStateFile.readBytes() else null
            }.getOrNull()
            if (savedBytes != null) {
                runCatching {
                    mgr.start(SessionParams(savedBytes))
                    mgr.applySettings(pack)
                }.onFailure {
                    mgr.start(SessionParams(pack))
                }
            } else {
                mgr.start(SessionParams(pack))
            }
            session = mgr
            Log.i("RuBooksTorrent", "libtorrent4j session started (warmDHT=${savedBytes != null})")
        }.onFailure { err ->
            Log.e("RuBooksTorrent", "Failed to start libtorrent4j session", err)
        }
    }

    private suspend fun restoreSavedTorrents() {
        val saved = userDatabase.getSavedTorrents()
        val allowSeeding = isSeedingAllowedNow()
        var hasActiveRestored = false
        for (rec in saved) {
            val key = rec.infoHash.lowercase()
            metadataMap[key] = rec
            if (rec.isFinished) {
                markedFinishedHashes.add(key)
                if (!allowSeeding) {
                    policyPausedHashes.add(key)
                    continue
                }
            } else if (rec.isPaused || pausedHashes.contains(key)) {
                pausedHashes.add(key)
                continue
            }
            val dir = File(rec.savePath).apply { mkdirs() }
            runCatching {
                val existing = findHandle(key)
                if (existing == null) {
                    session?.download(rec.magnetUrl, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                }
                hasActiveRestored = true
            }.onFailure { err ->
                Log.w("RuBooksTorrent", "Restore torrent failed for $key", err)
            }
        }
        refreshSnapshotsOnTorrentThread()
        if (hasActiveRestored) {
            startForegroundService()
        }
    }

    private fun registerNetworkCallbackIfNeeded() {
        if (networkCallbackRegistered) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        }.onFailure { err ->
            Log.w("RuBooksTorrent", "Failed to register NetworkCallback", err)
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching {
            cm.unregisterNetworkCallback(networkCallback)
        }
        networkCallbackRegistered = false
    }

    private fun handleNetworkReconnectOnTorrentThread() {
        if (metadataMap.isEmpty()) return
        val mgr = session ?: return
        runCatching { mgr.reopenNetworkSockets() }
        applyPolicyChecksOnTorrentThread()
        var hasActive = false
        for ((hash, _) in metadataMap) {
            if (pausedHashes.contains(hash) || policyPausedHashes.contains(hash)) continue
            val handle = findHandle(hash) ?: continue
            val status = runCatching { handle.status() }.getOrNull() ?: continue
            if (!isHandleExplicitlyPaused(status)) {
                hasActive = true
                runCatching {
                    handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL)
                    handle.forceDHTAnnounce()
                }
            }
        }
        refreshSnapshotsOnTorrentThread()
        if (hasActive) {
            startForegroundService()
        }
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

    private fun isFlagsExplicitlyPaused(flags: torrent_flags_t): Boolean =
        TorrentPauseStateHelper.isExplicitlyPaused(
            isPausedFlagSet = flags.and_(TorrentFlags.PAUSED).non_zero(),
            isAutoManagedFlagSet = flags.and_(TorrentFlags.AUTO_MANAGED).non_zero(),
        )

    private fun isHandleExplicitlyPaused(status: TorrentStatus): Boolean =
        isFlagsExplicitlyPaused(status.flags())

    private fun pauseHandle(handle: TorrentHandle) {
        runCatching {
            // Unset AUTO_MANAGED first; otherwise libtorrent's auto-manage tick automatically resumes the torrent.
            handle.unsetFlags(TorrentFlags.AUTO_MANAGED)
            handle.pause()
        }
    }

    private fun resumeHandle(handle: TorrentHandle) {
        runCatching {
            handle.setFlags(TorrentFlags.AUTO_MANAGED)
            handle.resume()
            handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL)
            handle.forceDHTAnnounce()
        }
    }

    private fun applyPolicyChecksOnTorrentThread() {
        val allowSeeding = isSeedingAllowedNow()
        val allowDownloadByWifi = !currentWifiOnly || isWifiConnected()
        var resumedAny = false

        for ((hash, rec) in metadataMap) {
            val handle = findHandle(hash)
            if (pausedHashes.contains(hash)) {
                if (handle != null) {
                    val status = runCatching { handle.status() }.getOrNull()
                    if (status != null && !isHandleExplicitlyPaused(status)) {
                        pauseHandle(handle)
                    }
                }
                continue
            }

            if (handle == null) {
                if (rec.isFinished && allowSeeding) {
                    val dir = File(rec.savePath)
                    if (dir.exists()) {
                        policyPausedHashes.remove(hash)
                        startSessionInternal()
                        runCatching {
                            session?.download(rec.magnetUrl, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                            resumedAny = true
                        }
                    }
                }
                continue
            }

            val status = runCatching { handle.status() }.getOrNull() ?: continue
            val selectedOrders = TorrentPauseStateHelper.resolveSelectedChapters(rec.selectedChaptersCsv, rec.firstChapterOnly)
            applySequentialAndPrioritiesIfNeeded(hash, handle, selectedOrders)
            val audioStats = inspectHandleAudioProgress(handle, rec.savePath)
            val rawStatusFinished = status.isFinished ||
                status.state() == TorrentStatus.State.SEEDING ||
                status.state() == TorrentStatus.State.FINISHED

            if (TorrentPauseStateHelper.shouldAutoPauseAfterPartialSelection(
                    selectedAudioOrderIndices = selectedOrders,
                    audioCount = audioStats.audioCount,
                    completedAudioOrderIndices = audioStats.completedOrderIndices,
                )
            ) {
                if (pausedHashes.add(hash)) {
                    metadataMap[hash] = rec.copy(isPaused = true, isFinished = false)
                    scope.launch(Dispatchers.IO) {
                        userDatabase.setTorrentPaused(hash, true)
                    }
                }
                if (!isHandleExplicitlyPaused(status)) {
                    pauseHandle(handle)
                }
                continue
            }

            val isFinished = TorrentPauseStateHelper.isEffectivelyFinished(
                selectedAudioOrderIndices = selectedOrders,
                audioCount = audioStats.audioCount,
                recFinished = rec.isFinished,
                statusFinished = rawStatusFinished,
                allAudioComplete = audioStats.audioCount > 0 && audioStats.completedOrderIndices.size >= audioStats.audioCount,
            )

            if (isFinished) {
                if (!rec.isFinished) {
                    metadataMap[hash] = rec.copy(
                        isFinished = true,
                        isPaused = false,
                        firstChapterOnly = false,
                        selectedChaptersCsv = null,
                    )
                }
                if (markedFinishedHashes.add(hash)) {
                    scope.launch(Dispatchers.IO) {
                        userDatabase.markTorrentFinished(hash)
                    }
                }
                if (allowSeeding) {
                    if (policyPausedHashes.remove(hash)) {
                        resumeHandle(handle)
                        resumedAny = true
                    }
                } else {
                    if (policyPausedHashes.add(hash) || !isHandleExplicitlyPaused(status)) {
                        pauseHandle(handle)
                    }
                }
            } else {
                if (!allowDownloadByWifi) {
                    if (policyPausedHashes.add(hash) || !isHandleExplicitlyPaused(status)) {
                        pauseHandle(handle)
                    }
                } else if (policyPausedHashes.remove(hash)) {
                    resumeHandle(handle)
                    resumedAny = true
                }
            }
        }
        if (resumedAny) {
            startForegroundService()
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

    suspend fun startBookDownload(
        book: CatalogBook,
        firstChapterOnly: Boolean = false,
        selectedChaptersOverride: Set<Int>? = null,
    ): Result<String> {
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
        val existingRecordForHash = metadataMap[hash]
        val baseBookDir = if (existingRecordForHash != null && existingRecordForHash.savePath.isNotBlank()) {
            File(existingRecordForHash.savePath)
        } else {
            val candidate = PhoneBookPathHelper.resolveDirectory(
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
            )
            val cleanTopicId = book.topicId.trim()
            PhoneBookPathHelper.disambiguateExistingDirectoryIfNeeded(
                candidateDir = candidate,
                topicId = cleanTopicId,
                performer = book.performer,
                isSameBookDirectory = { dir ->
                    metadataMap.values.any { rec ->
                        rec.savePath == dir.absolutePath &&
                            (rec.infoHash.equals(hash, ignoreCase = true) ||
                                (cleanTopicId.isNotEmpty() && rec.topicId == cleanTopicId))
                    }
                },
                isOccupiedByAnotherRecord = { dir ->
                    metadataMap.values.any { rec ->
                        rec.savePath == dir.absolutePath &&
                            !rec.infoHash.equals(hash, ignoreCase = true) &&
                            (cleanTopicId.isEmpty() || rec.topicId != cleanTopicId)
                    }
                },
            )
        }
        val bookDir = baseBookDir.apply {
            mkdirs()
        }

        val effectiveSelected = selectedChaptersOverride?.filter { it >= 0 }?.toSet()?.takeIf { it.isNotEmpty() }
            ?: if (firstChapterOnly) TorrentPauseStateHelper.PREVIEW_CHAPTER_INDICES else null
        val record = SavedTorrentRecord(
            infoHash = hash,
            topicId = book.topicId,
            title = book.title,
            author = book.author,
            coverUrl = book.coverUrl,
            magnetUrl = magnet,
            savePath = bookDir.absolutePath,
            firstChapterOnly = firstChapterOnly && selectedChaptersOverride == null,
            selectedChaptersCsv = effectiveSelected?.let { TorrentPauseStateHelper.encodeSelectedChaptersCsv(it) },
        )
        metadataMap[hash] = record
        pausedHashes.remove(hash)
        policyPausedHashes.remove(hash)
        markedFinishedHashes.remove(hash)
        prioritizedHashes.remove(hash)
        localAudioCache.remove(hash)
        userDatabase.saveTorrent(record)

        withContext(torrentDispatcher) {
            startSessionInternal()
            val mgr = session ?: error("Торрент-сессия не запущена")
            val existing = findHandle(hash)
            if (existing == null) {
                mgr.download(magnet, bookDir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
            } else {
                applySequentialAndPrioritiesIfNeeded(
                    hash,
                    existing,
                    effectiveSelected,
                )
                resumeHandle(existing)
            }
            refreshSnapshotsOnTorrentThread()
        }

        startForegroundService()
        return Result.success(hash)
    }

    private suspend fun fetchTorrentFromPublicCache(hashHex: String): ByteArray? = coroutineScope {
        val upper = hashHex.trim().uppercase()
        if (upper.length != 40) return@coroutineScope null
        val urls = listOf(
            "https://itorrents.org/torrent/$upper.torrent",
            "https://torrage.info/torrent.php?h=$upper",
        )
        val results = urls.map { url ->
            async(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0 (Android 14; Mobile) RuBooks/1.0")
                        .build()
                    metaHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@runCatching null
                        val bytes = resp.body.bytes()
                        if (bytes.size > 64 && bytes[0] == 'd'.code.toByte()) {
                            val ti = TorrentInfo.bdecode(bytes)
                            if (ti.infoHash().toHex().equals(hashHex, ignoreCase = true)) {
                                Log.i("RuBooksTorrent", "Fetched .torrent metadata from cache: $url (${bytes.size} bytes)")
                                bytes
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }
                }.getOrNull()
            }
        }.awaitAll()
        results.firstOrNull { it != null }
    }

    suspend fun fetchTorrentFileBytes(magnet: String, timeoutSec: Int = 45): Result<ByteArray> {
        ensureStarted()
        val hashHint = extractInfoHash(magnet)?.lowercase().orEmpty()
        if (hashHint.length == 40) {
            val cachedFile = File(manifestDir, "$hashHint.torrent")
            if (cachedFile.isFile && cachedFile.length() > 64L) {
                runCatching { cachedFile.readBytes() }.getOrNull()?.let { return Result.success(it) }
            }
            val webBytes = fetchTorrentFromPublicCache(hashHint)
            if (webBytes != null && webBytes.isNotEmpty()) {
                runCatching { cachedFile.writeBytes(webBytes) }
                return Result.success(webBytes)
            }
        }
        withContext(torrentDispatcher) { startSessionInternal() }
        val mgr = session ?: return Result.failure(IllegalStateException("Торрент-сессия не запущена"))
        return withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val tmpDir = File(context.cacheDir, "magnet_meta_${System.currentTimeMillis()}").apply { mkdirs() }
                try {
                    val bytes = mgr.fetchMagnet(magnet, timeoutSec.coerceAtLeast(35), tmpDir)
                    if (bytes == null || bytes.isEmpty()) {
                        error("Не удалось получить .torrent метаданные (нет пиров или таймаут)")
                    }
                    if (hashHint.length == 40) {
                        runCatching { File(manifestDir, "$hashHint.torrent").writeBytes(bytes) }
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
        metadataMap[key]?.let { metadataMap[key] = it.copy(isPaused = true) }
        scope.launch(Dispatchers.IO) {
            runCatching { userDatabase.setTorrentPaused(key, pausedHashes.contains(key)) }
        }
        scope.launch {
            findHandle(key)?.let { pauseHandle(it) }
            refreshSnapshotsOnTorrentThread()
        }
    }

    fun resume(hash: String) {
        ensureStarted()
        val key = hash.lowercase()
        val rec = metadataMap[key]
        val selectedOrders = rec?.let {
            TorrentPauseStateHelper.resolveSelectedChapters(it.selectedChaptersCsv, it.firstChapterOnly)
        }
        if (rec != null && selectedOrders != null && areSelectedChaptersAlreadyComplete(key, rec, selectedOrders)) {
            resumeFullDownload(key)
            return
        }
        pausedHashes.remove(key)
        policyPausedHashes.remove(key)
        metadataMap[key]?.let { metadataMap[key] = it.copy(isPaused = false) }
        scope.launch(Dispatchers.IO) {
            runCatching { userDatabase.setTorrentPaused(key, pausedHashes.contains(key)) }
        }
        scope.launch {
            startSessionInternal()
            val existing = findHandle(key)
            val curSelected = metadataMap[key]?.let {
                TorrentPauseStateHelper.resolveSelectedChapters(it.selectedChaptersCsv, it.firstChapterOnly)
            }
            if (existing != null) {
                applySequentialAndPrioritiesIfNeeded(key, existing, curSelected, force = true)
                resumeHandle(existing)
            } else {
                val cur = metadataMap[key]
                if (cur != null) {
                    val dir = File(cur.savePath).apply { mkdirs() }
                    runCatching {
                        session?.download(cur.magnetUrl, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                    }
                }
            }
            refreshSnapshotsOnTorrentThread()
        }
        startForegroundService()
    }

    fun resumeFullDownload(hash: String) {
        ensureStarted()
        val key = hash.lowercase()
        pausedHashes.remove(key)
        policyPausedHashes.remove(key)
        markedFinishedHashes.remove(key)
        prioritizedHashes.remove(key)
        localAudioCache.remove(key)
        metadataMap[key]?.let {
            metadataMap[key] = it.copy(
                firstChapterOnly = false,
                selectedChaptersCsv = null,
                isPaused = false,
                isFinished = false,
            )
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                userDatabase.setTorrentChapterSelection(key, firstChapterOnly = false, selectedChaptersCsv = null)
                userDatabase.setTorrentPaused(key, false)
            }
        }
        scope.launch {
            startSessionInternal()
            val existing = findHandle(key)
            if (existing != null) {
                applySequentialAndPrioritiesIfNeeded(key, existing, null, force = true)
                resumeHandle(existing)
            } else {
                val cur = metadataMap[key]
                if (cur != null) {
                    val dir = File(cur.savePath).apply { mkdirs() }
                    runCatching {
                        session?.download(cur.magnetUrl, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                    }
                }
            }
            refreshSnapshotsOnTorrentThread()
        }
        startForegroundService()
    }

    fun updateSelectedChapters(hash: String, selectedAudioOrderIndices: Set<Int>?) {
        if (selectedAudioOrderIndices == null) {
            resumeFullDownload(hash)
            return
        }
        val clean = selectedAudioOrderIndices.filter { it >= 0 }.toSet()
        if (clean.isEmpty()) return
        ensureStarted()
        val key = hash.lowercase()
        val csv = TorrentPauseStateHelper.encodeSelectedChaptersCsv(clean)
        val isPreviewOnly = clean == TorrentPauseStateHelper.PREVIEW_CHAPTER_INDICES || clean == setOf(0)

        // Update in-memory state synchronously BEFORE any coroutine suspend point so the 1200ms policy loop
        // cannot re-pause the torrent while DB writes are in flight!
        pausedHashes.remove(key)
        policyPausedHashes.remove(key)
        markedFinishedHashes.remove(key)
        prioritizedHashes.remove(key)
        localAudioCache.remove(key)
        metadataMap[key]?.let {
            metadataMap[key] = it.copy(
                firstChapterOnly = isPreviewOnly,
                selectedChaptersCsv = csv,
                isPaused = false,
                isFinished = false,
            )
        }
        scope.launch(Dispatchers.IO) {
            runCatching {
                userDatabase.setTorrentChapterSelection(key, isPreviewOnly, csv)
                userDatabase.setTorrentPaused(key, false)
            }
        }

        scope.launch {
            startSessionInternal()
            val existing = findHandle(key)
            val stats = existing?.let { inspectHandleAudioProgress(it, metadataMap[key]?.savePath.orEmpty()) }
            if (stats != null && stats.audioCount > 0 && clean.size >= stats.audioCount) {
                resumeFullDownload(key)
                return@launch
            }
            Log.i(
                "RuBooksTorrent",
                "updateSelectedChapters: hash=$key, existing=${existing != null}, clean=$clean",
            )
            if (existing != null) {
                applySequentialAndPrioritiesIfNeeded(key, existing, clean, force = true)
                val updatedStats = inspectHandleAudioProgress(existing, metadataMap[key]?.savePath.orEmpty())
                val alreadyDone = TorrentPauseStateHelper.shouldAutoPauseAfterPartialSelection(
                    selectedAudioOrderIndices = clean,
                    audioCount = updatedStats.audioCount,
                    completedAudioOrderIndices = updatedStats.completedOrderIndices,
                )
                Log.i(
                    "RuBooksTorrent",
                    "updateSelectedChapters applied: hash=$key, audioCount=${updatedStats.audioCount}, completed=${updatedStats.completedOrderIndices}, alreadyDone=$alreadyDone",
                )
                if (alreadyDone) {
                    pausedHashes.add(key)
                    metadataMap[key]?.let { metadataMap[key] = it.copy(isPaused = true) }
                    pauseHandle(existing)
                    scope.launch(Dispatchers.IO) { runCatching { userDatabase.setTorrentPaused(key, true) } }
                } else {
                    runCatching { existing.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
                    resumeHandle(existing)
                    startForegroundService()
                    // Re-verify after libtorrent processes async file priority change out of FINISHED state
                    delay(350L)
                    if (!pausedHashes.contains(key) && !policyPausedHashes.contains(key)) {
                        findHandle(key)?.let { h ->
                            applySequentialAndPrioritiesIfNeeded(key, h, clean, force = true)
                            resumeHandle(h)
                        }
                    }
                }
            } else {
                val cur = metadataMap[key]
                if (cur != null) {
                    val dir = File(cur.savePath).apply { mkdirs() }
                    val cachedTorrent = File(manifestDir, "$key.torrent")
                    runCatching {
                        if (cachedTorrent.isFile && cachedTorrent.length() > 64L) {
                            val ti = TorrentInfo(cachedTorrent)
                            session?.download(ti, dir, null, null, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                        } else {
                            session?.download(cur.magnetUrl, dir, TorrentFlags.SEQUENTIAL_DOWNLOAD)
                        }
                    }
                    delay(300L)
                    findHandle(key)?.let { h ->
                        applySequentialAndPrioritiesIfNeeded(key, h, clean, force = true)
                        resumeHandle(h)
                    }
                    startForegroundService()
                }
            }
            refreshSnapshotsOnTorrentThread()
        }
    }

    private fun areSelectedChaptersAlreadyComplete(
        hash: String,
        rec: SavedTorrentRecord,
        selectedOrders: Set<Int>,
    ): Boolean {
        val handle = findHandle(hash)
        if (handle != null) {
            val stats = inspectHandleAudioProgress(handle, rec.savePath)
            if (stats.audioCount > 0) {
                val valid = selectedOrders.filter { it in 0 until stats.audioCount }
                return valid.isNotEmpty() && valid.all { it in stats.completedOrderIndices }
            }
        }
        val local = localAudioFilesFor(hash, rec.savePath)
        return local.isNotEmpty() && selectedOrders.all { idx -> local.getOrNull(idx)?.isComplete == true }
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
            runCatching { File(manifestDir, "$key.json").delete() }
            manifestAttemptedHashes.remove(key)
            userDatabase.deleteTorrent(key)
            refreshSnapshotsOnTorrentThread()
        }
    }

    fun shutdown() {
        unregisterNetworkCallback()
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

    private data class HandleAudioStats(
        val audioCount: Int,
        val completedOrderIndices: Set<Int>,
    )

    private fun inspectHandleAudioProgress(handle: TorrentHandle, savePath: String): HandleAudioStats {
        val ti = runCatching { handle.torrentFile() }.getOrNull() ?: return HandleAudioStats(0, emptySet())
        val fs = ti.files() ?: return HandleAudioStats(0, emptySet())
        val n = fs.numFiles()
        if (n <= 0) return HandleAudioStats(0, emptySet())
        val audioIndices = (0 until n)
            .filter { AudioFileFormats.isAudioFile(fs.fileName(it) ?: "") }
            .sortedWith { a, b ->
                AudioFileFormats.naturalCompare(fs.filePath(a) ?: "", fs.filePath(b) ?: "")
            }
        if (audioIndices.isEmpty()) return HandleAudioStats(0, emptySet())
        val progressArr = runCatching { handle.fileProgress() }.getOrDefault(longArrayOf())
        val completedOrders = HashSet<Int>()
        audioIndices.forEachIndexed { orderIdx, fileIdx ->
            val relPath = fs.filePath(fileIdx) ?: return@forEachIndexed
            val size = fs.fileSize(fileIdx).coerceAtLeast(0L)
            val done = if (fileIdx < progressArr.size) progressArr[fileIdx].coerceAtLeast(0L) else 0L
            if (size > 0L && done >= size && File(savePath, relPath).exists()) {
                completedOrders.add(orderIdx)
            }
        }
        return HandleAudioStats(audioIndices.size, completedOrders)
    }

    private fun applySequentialAndPrioritiesIfNeeded(
        hash: String,
        handle: TorrentHandle,
        selectedAudioOrderIndices: Set<Int>? = metadataMap[hash]?.let {
            TorrentPauseStateHelper.resolveSelectedChapters(it.selectedChaptersCsv, it.firstChapterOnly)
        },
        force: Boolean = false,
    ) {
        if (!force && prioritizedHashes.contains(hash)) return
        runCatching {
            val ti = handle.torrentFile() ?: return
            val fs = ti.files() ?: return
            val n = fs.numFiles()
            if (n <= 0) return

            val names = List(n) { fs.fileName(it) ?: "" }
            val paths = List(n) { fs.filePath(it) ?: "" }
            val swigValues = TorrentPauseStateHelper.computeFilePrioritySwigValues(
                fileNames = names,
                filePaths = paths,
                selectedAudioOrderIndices = selectedAudioOrderIndices,
            )
            val priorities = Array(n) { idx -> Priority.fromSwig(swigValues[idx]) }
            handle.prioritizeFiles(priorities)
            prioritizedHashes.add(hash)
            val actualFirst = runCatching { handle.filePriorities().take(5).map { it.swig().toInt() } }.getOrNull()
            Log.i(
                "RuBooksTorrent",
                "prioritized hash=$hash, n=$n, selected=$selectedAudioOrderIndices, target5=${swigValues.take(5)}, actual5=$actualFirst",
            )
        }.onFailure { err ->
            Log.e("RuBooksTorrent", "applySequentialAndPrioritiesIfNeeded failed for $hash", err)
        }
    }

    @Serializable
    private data class CachedTorrentFileEntry(
        val index: Int,
        val name: String,
        val relativePath: String,
        val sizeBytes: Long,
    )

    private fun saveTorrentManifest(hash: String, files: List<TorrentFileItem>) {
        if (files.isEmpty()) return
        val file = File(manifestDir, "$hash.json")
        if (file.exists() && file.length() > 0L) return
        runCatching {
            val entries = files.map {
                CachedTorrentFileEntry(
                    index = it.index,
                    name = it.name,
                    relativePath = it.relativePath,
                    sizeBytes = it.sizeBytes,
                )
            }
            file.writeText(manifestJson.encodeToString(entries))
        }
    }

    private fun loadCachedTorrentFiles(hash: String, savePath: String): List<TorrentFileItem> {
        val file = File(manifestDir, "$hash.json")
        if (!file.exists() || file.length() <= 0L) return emptyList()
        return runCatching {
            val entries = manifestJson.decodeFromString<List<CachedTorrentFileEntry>>(file.readText())
            entries.map { entry ->
                val absFile = File(savePath, entry.relativePath)
                val onDiskLen = if (absFile.exists() && absFile.isFile) absFile.length().coerceAtLeast(0L) else 0L
                val done = if (entry.sizeBytes > 0L) onDiskLen.coerceAtMost(entry.sizeBytes) else onDiskLen
                TorrentFileItem(
                    index = entry.index,
                    name = entry.name,
                    relativePath = entry.relativePath,
                    absolutePath = absFile.absolutePath,
                    sizeBytes = entry.sizeBytes,
                    downloadedBytes = done,
                    isAudio = AudioFileFormats.isAudioFile(entry.name),
                )
            }.sortedWith { a, b -> AudioFileFormats.naturalCompare(a.relativePath, b.relativePath) }
        }.getOrDefault(emptyList())
    }

    suspend fun ensureTorrentManifest(hash: String): Boolean {
        val key = hash.lowercase()
        val rec = metadataMap[key] ?: return false
        val file = File(manifestDir, "$key.json")
        if (file.exists() && file.length() > 0L) return true
        if (!manifestAttemptedHashes.add(key)) return false
        val res = resolveTorrentStructure(
            magnet = rec.magnetUrl,
            infoHashHint = key,
            requireTorrentBytes = false,
            timeoutSec = 20,
        )
        val parsed = res.getOrElse { err ->
            Log.w("RuBooksTorrent", "ensureTorrentManifest failed for $key: ${err.message}")
            return false
        }
        val mapped = parsed.files.mapIndexed { idx, entry ->
            val rel = entry.relativePath.replace('\\', '/').trim('/')
            val name = rel.substringAfterLast('/')
            val absFile = File(rec.savePath, rel)
            TorrentFileItem(
                index = idx,
                name = name,
                relativePath = rel,
                absolutePath = absFile.absolutePath,
                sizeBytes = entry.sizeBytes,
                downloadedBytes = if (absFile.exists() && absFile.isFile) absFile.length().coerceAtMost(entry.sizeBytes) else 0L,
                isAudio = AudioFileFormats.isAudioFile(name),
            )
        }.sortedWith { a, b -> AudioFileFormats.naturalCompare(a.relativePath, b.relativePath) }
        if (mapped.isNotEmpty()) {
            saveTorrentManifest(key, mapped)
            refreshSignal.trySend(Unit)
            Log.i("RuBooksTorrent", "Cached torrent manifest for $key: ${mapped.size} files")
            return true
        }
        return false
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
                    val selectedOrders = TorrentPauseStateHelper.resolveSelectedChapters(rec.selectedChaptersCsv, rec.firstChapterOnly)
                    val isPartial = selectedOrders != null
                    val cachedFiles = if (isPartial) loadCachedTorrentFiles(hash, rec.savePath) else emptyList()
                    val effectiveFiles = cachedFiles.ifEmpty {
                        if (isPartial) localAudioFilesFor(hash, rec.savePath) else emptyList()
                    }
                    val totalTargetBytes = if (cachedFiles.isNotEmpty() && selectedOrders != null) {
                        val audioOnly = cachedFiles.filter { it.isAudio }
                        selectedOrders.sumOf { idx -> audioOnly.getOrNull(idx)?.sizeBytes ?: 0L }
                    } else {
                        effectiveFiles.sumOf { it.sizeBytes }
                    }
                    val doneTargetBytes = if (cachedFiles.isNotEmpty() && selectedOrders != null) {
                        val audioOnly = cachedFiles.filter { it.isAudio }
                        selectedOrders.sumOf { idx -> audioOnly.getOrNull(idx)?.downloadedBytes ?: 0L }
                    } else {
                        effectiveFiles.sumOf { it.downloadedBytes }
                    }
                    val prog = if (totalTargetBytes > 0L) {
                        (doneTargetBytes.toFloat() / totalTargetBytes.toFloat()).coerceIn(0f, 1f)
                    } else if (isPartial && effectiveFiles.isNotEmpty()) {
                        1f
                    } else {
                        0f
                    }
                    TorrentDownloadItem(
                        infoHash = hash,
                        topicId = topicId,
                        title = rec.title,
                        author = rec.author,
                        coverModel = coverModel,
                        savePath = rec.savePath,
                        state = if (pausedHashes.contains(hash)) TorrentStateLabel.PAUSED else TorrentStateLabel.METADATA,
                        progress = prog,
                        downloadSpeedBytesPerSec = 0L,
                        uploadSpeedBytesPerSec = 0L,
                        numPeers = 0,
                        numSeeds = 0,
                        totalBytes = totalTargetBytes,
                        downloadedBytes = doneTargetBytes,
                        files = effectiveFiles,
                        firstChapterOnly = selectedOrders == setOf(0),
                        selectedChapterIndices = selectedOrders,
                    )
                }
            } else {
                runCatching {
                    val selectedOrders = rec?.let {
                        TorrentPauseStateHelper.resolveSelectedChapters(it.selectedChaptersCsv, it.firstChapterOnly)
                    }
                    applySequentialAndPrioritiesIfNeeded(hash, handle, selectedOrders)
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
        if (files.isNotEmpty()) {
            saveTorrentManifest(hash, files)
        }

        val selectedOrders = rec?.let {
            TorrentPauseStateHelper.resolveSelectedChapters(it.selectedChaptersCsv, it.firstChapterOnly)
        }
        val audioFiles = files.filter { it.isAudio }
        val completedOrders = audioFiles.mapIndexedNotNull { idx, f -> if (f.isComplete) idx else null }.toSet()
        val rawStatusFinished = status.state() == TorrentStatus.State.SEEDING ||
            status.state() == TorrentStatus.State.FINISHED ||
            status.isFinished

        if (TorrentPauseStateHelper.shouldAutoPauseAfterPartialSelection(
                selectedAudioOrderIndices = selectedOrders,
                audioCount = audioFiles.size,
                completedAudioOrderIndices = completedOrders,
            )
        ) {
            if (pausedHashes.add(hash)) {
                if (rec != null) {
                    metadataMap[hash] = rec.copy(isPaused = true, isFinished = false)
                }
                scope.launch(Dispatchers.IO) {
                    userDatabase.setTorrentPaused(hash, true)
                }
            }
            if (!isHandleExplicitlyPaused(status)) {
                pauseHandle(handle)
            }
        }

        val isTorrentFinished = TorrentPauseStateHelper.isEffectivelyFinished(
            selectedAudioOrderIndices = selectedOrders,
            audioCount = audioFiles.size,
            recFinished = rec?.isFinished == true,
            statusFinished = rawStatusFinished,
            allAudioComplete = audioFiles.isNotEmpty() && completedOrders.size >= audioFiles.size,
        )

        if (isTorrentFinished && rec != null && !rec.isFinished) {
            metadataMap[hash] = rec.copy(
                isFinished = true,
                isPaused = false,
                firstChapterOnly = false,
                selectedChaptersCsv = null,
            )
            if (markedFinishedHashes.add(hash)) {
                scope.launch(Dispatchers.IO) {
                    userDatabase.markTorrentFinished(hash)
                }
            }
        }

        val allowSeeding = isSeedingAllowedNow()
        val isManualPaused = pausedHashes.contains(hash)
        if (isManualPaused && !isHandleExplicitlyPaused(status)) {
            pauseHandle(handle)
        } else if (isTorrentFinished && !allowSeeding && !isManualPaused) {
            if (policyPausedHashes.add(hash) || !isHandleExplicitlyPaused(status)) {
                pauseHandle(handle)
            }
        }

        val stateLabel = TorrentPauseStateHelper.resolveStateLabel(
            isTorrentFinished = isTorrentFinished,
            allowSeeding = allowSeeding,
            isManualPaused = isManualPaused,
            hasMetadata = status.hasMetadata(),
            isCheckingFiles = status.state() == TorrentStatus.State.CHECKING_FILES,
        )

        val topicId = rec?.topicId
        if (isTorrentFinished && !topicId.isNullOrBlank() && exportedCoverHashes.add(hash)) {
            val audioDirs = audioFiles.mapNotNull { File(it.absolutePath).parentFile }.distinct()
            val coverDest = if (audioDirs.size == 1) audioDirs.first() else File(savePath)
            scope.launch(Dispatchers.IO) {
                catalogRepository.saveCoverJpgToBookFolder(topicId, coverDest)
            }
        }
        val coverModel: Any? = topicId?.let { catalogRepository.resolveLocalCoverModel(it) } ?: rec?.coverUrl
        val isInactive = stateLabel == TorrentStateLabel.PAUSED || stateLabel == TorrentStateLabel.COMPLETED
        val activeSelectedOrders = if (isTorrentFinished) null else selectedOrders
        val activeFirstChapterOnly = activeSelectedOrders == TorrentPauseStateHelper.PREVIEW_CHAPTER_INDICES ||
            activeSelectedOrders == setOf(0)
        if (activeSelectedOrders != null) {
            val prioPreview = runCatching { handle.filePriorities().take(5).map { it.swig().toInt() } }.getOrNull()
            Log.i(
                "RuBooksTorrent",
                "buildItem partial hash=$hash state=${status.state()} isPaused=${status.flags().and_(TorrentFlags.PAUSED).non_zero()} auto=${status.flags().and_(TorrentFlags.AUTO_MANAGED).non_zero()} wanted=${status.totalWanted()} done=${status.totalWantedDone()} peers=${status.numPeers()} seeds=${status.numSeeds()} prio5=$prioPreview",
            )
        }

        return TorrentDownloadItem(
            infoHash = hash,
            topicId = topicId,
            title = rec?.title ?: status.name().ifBlank { hash },
            author = rec?.author ?: "",
            coverModel = coverModel,
            savePath = savePath,
            state = stateLabel,
            progress = status.progress().coerceIn(0f, 1f),
            downloadSpeedBytesPerSec = if (isInactive) 0L else status.downloadRate().toLong().coerceAtLeast(0L),
            uploadSpeedBytesPerSec = if (isInactive) 0L else status.uploadRate().toLong().coerceAtLeast(0L),
            numPeers = status.numPeers(),
            numSeeds = status.numSeeds(),
            totalBytes = status.totalWanted().coerceAtLeast(0L),
            downloadedBytes = status.totalWantedDone().coerceAtLeast(0L),
            files = files,
            firstChapterOnly = activeFirstChapterOnly,
            selectedChapterIndices = activeSelectedOrders,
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
