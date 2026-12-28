package com.rubooks.app.ui

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rubooks.app.BuildConfig
import com.rubooks.app.RuBooksApp
import com.rubooks.app.data.catalog.CatalogRawFields
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.PlaybackProgressMigrationHelper
import com.rubooks.app.data.library.SavedSeederCheck
import com.rubooks.app.data.torrents.BatchTorrentLinkPreviewItem
import com.rubooks.app.data.torrents.BookToServerUploader
import com.rubooks.app.data.torrents.BookUploadProgressState
import com.rubooks.app.data.torrents.ClientDiagnostics
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.data.torrents.DuplicateInLegacyException
import com.rubooks.app.data.torrents.ManagedServerProfile
import com.rubooks.app.data.torrents.MissingValuePolicyConfig
import com.rubooks.app.data.torrents.PathTemplate
import com.rubooks.app.data.torrents.PendingLocalDeleteTarget
import com.rubooks.app.data.torrents.RemoteTorrentLinker
import com.rubooks.app.data.torrents.ServerDiagnosticsReport
import com.rubooks.app.data.torrents.TorrentLinkCandidate
import com.rubooks.app.data.torrents.TorrentLinkMatchConfidence
import com.rubooks.app.ui.components.BatchTorrentLinkState
import com.rubooks.app.ui.components.LinkTorrentDialogState
import com.rubooks.app.data.model.BatchAvailabilityState
import com.rubooks.app.data.model.BookRatingLookup
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.BookRatingResolver
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.BookRatingsExportFormat
import com.rubooks.app.data.model.BookRatingsLlmExporter
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogBookExportEnrichment
import com.rubooks.app.data.model.CoversDbKey
import com.rubooks.app.data.model.CatalogDownloadState
import com.rubooks.app.data.model.CatalogMirrorMode
import com.rubooks.app.data.model.CatalogSearchScope
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.CatalogUpdateInterval
import com.rubooks.app.data.model.CatalogUpdateScheduleHelper
import com.rubooks.app.data.model.CoversQualityPreset
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LiveSeedersResult
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.LocalChapter
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.model.SmbTestState
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.model.TorrentDownloadItem
import com.rubooks.app.data.model.TorrentSeedingMode
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.OnboardingStep
import com.rubooks.app.data.settings.RemoteLibraryDraft
import com.rubooks.app.data.settings.RemoteLibraryProfile
import com.rubooks.app.data.settings.RemoteLibraryVerificationState
import com.rubooks.app.data.settings.ServerConnectionStatus
import com.rubooks.app.data.settings.ServerDraft
import com.rubooks.app.data.settings.ServerProfile
import com.rubooks.app.data.settings.ServerVerificationState
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.StorageAccessHelper
import com.rubooks.app.data.settings.WatchExportFormat
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.data.torrent.RemoteLibraryState
import com.rubooks.app.data.torrent.SmbStreamUri
import com.rubooks.app.player.PlayerUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as RuBooksApp).container

    val settings: StateFlow<AppSettings> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val downloads: StateFlow<List<TorrentDownloadItem>> = container.torrentEngine.downloads
    val playerState: StateFlow<PlayerUiState> = container.playerController.state

    private val _catalogStats = MutableStateFlow(CatalogStats())
    val catalogStats: StateFlow<CatalogStats> = _catalogStats.asStateFlow()

    private val _isCatalogInitializing = MutableStateFlow(true)
    val isCatalogInitializing: StateFlow<Boolean> = _isCatalogInitializing.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory: StateFlow<String?> = _selectedCategory.asStateFlow()

    private val _onlyWithMagnet = MutableStateFlow(true)
    val onlyWithMagnet: StateFlow<Boolean> = _onlyWithMagnet.asStateFlow()

    private val _onlyWithCover = MutableStateFlow(false)
    val onlyWithCover: StateFlow<Boolean> = _onlyWithCover.asStateFlow()

    private val _sortOrder = MutableStateFlow(SortOrder.RECENT)
    val sortOrder: StateFlow<SortOrder> = _sortOrder.asStateFlow()

    private val _sortAscending = MutableStateFlow(false)
    val sortAscending: StateFlow<Boolean> = _sortAscending.asStateFlow()

    private val _searchScope = MutableStateFlow(CatalogSearchScope.ALL)
    val searchScope: StateFlow<CatalogSearchScope> = _searchScope.asStateFlow()

    private var catalogPrefsRestored = false

    private val _catalogBooks = MutableStateFlow<List<CatalogBook>>(emptyList())
    val catalogBooks: StateFlow<List<CatalogBook>> = _catalogBooks.asStateFlow()

    private val _alertHits = MutableStateFlow<List<com.rubooks.app.data.model.CatalogAlertHit>>(emptyList())
    val alertHits: StateFlow<List<com.rubooks.app.data.model.CatalogAlertHit>> = _alertHits.asStateFlow()

    private val _alertBooks = MutableStateFlow<List<CatalogBook>>(emptyList())
    val alertBooks: StateFlow<List<CatalogBook>> = _alertBooks.asStateFlow()

    private val _catalogUpdateLogs = MutableStateFlow<List<com.rubooks.app.data.library.CatalogUpdateLogEntry>>(emptyList())
    val catalogUpdateLogs: StateFlow<List<com.rubooks.app.data.library.CatalogUpdateLogEntry>> = _catalogUpdateLogs.asStateFlow()

    private val _filteredCatalogCount = MutableStateFlow(0)
    val filteredCatalogCount: StateFlow<Int> = _filteredCatalogCount.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _isLoadingMoreCatalog = MutableStateFlow(false)
    val isLoadingMoreCatalog: StateFlow<Boolean> = _isLoadingMoreCatalog.asStateFlow()

    private val _selectedBook = MutableStateFlow<CatalogBook?>(null)
    val selectedBook: StateFlow<CatalogBook?> = _selectedBook.asStateFlow()

    private val _liveSeeders = MutableStateFlow<LiveSeedersResult?>(null)
    val liveSeeders: StateFlow<LiveSeedersResult?> = _liveSeeders.asStateFlow()

    private val _localBooks = MutableStateFlow<List<LocalBook>>(emptyList())
    val localBooks: StateFlow<List<LocalBook>> = _localBooks.asStateFlow()

    private val _isLibraryLoading = MutableStateFlow(true)
    val isLibraryLoading: StateFlow<Boolean> = _isLibraryLoading.asStateFlow()

    private val _libraryLoadingStage = MutableStateFlow<String?>("Подключаем базу книг, подождите…")
    val libraryLoadingStage: StateFlow<String?> = _libraryLoadingStage.asStateFlow()

    private val _libraryScanProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val libraryScanProgress: StateFlow<Pair<Int, Int>?> = _libraryScanProgress.asStateFlow()

    private val _playbackHistory = MutableStateFlow<List<BookProgressRecord>>(emptyList())
    val playbackHistory: StateFlow<List<BookProgressRecord>> = _playbackHistory.asStateFlow()

    private val _bookRatings = MutableStateFlow<List<BookRatingRecord>>(emptyList())
    val bookRatings: StateFlow<List<BookRatingRecord>> = _bookRatings.asStateFlow()

    private val _bookRatingLookup = MutableStateFlow(BookRatingLookup.EMPTY)
    val bookRatingLookup: StateFlow<BookRatingLookup> = _bookRatingLookup.asStateFlow()

    private val _smbTestStatus = MutableStateFlow(SmbTestState())
    val smbTestStatus: StateFlow<SmbTestState> = _smbTestStatus.asStateFlow()

    private val _completedSmbTestStatus = MutableStateFlow(SmbTestState())
    val completedSmbTestStatus: StateFlow<SmbTestState> = _completedSmbTestStatus.asStateFlow()

    private val _serverVerificationState = MutableStateFlow(ServerVerificationState())
    val serverVerificationState: StateFlow<ServerVerificationState> = _serverVerificationState.asStateFlow()

    private val _verifyingServerId = MutableStateFlow<String?>(null)
    val verifyingServerId: StateFlow<String?> = _verifyingServerId.asStateFlow()

    private val _libraryVerificationState = MutableStateFlow(RemoteLibraryVerificationState())
    val libraryVerificationState: StateFlow<RemoteLibraryVerificationState> = _libraryVerificationState.asStateFlow()

    private val _verifyingLibraryId = MutableStateFlow<String?>(null)
    val verifyingLibraryId: StateFlow<String?> = _verifyingLibraryId.asStateFlow()

    private val _onboardingReopened = MutableStateFlow(false)
    val onboardingReopened: StateFlow<Boolean> = _onboardingReopened.asStateFlow()

    private val _sendingToHomeTopicIds = MutableStateFlow<Set<String>>(emptySet())
    val sendingToHomeTopicIds: StateFlow<Set<String>> = _sendingToHomeTopicIds.asStateFlow()

    private val _sendingErrorsByTopic = MutableStateFlow<Map<String, String>>(emptyMap())
    val sendingErrorsByTopic: StateFlow<Map<String, String>> = _sendingErrorsByTopic.asStateFlow()

    private val _fetchingFromServerTopicIds = MutableStateFlow<Set<String>>(emptySet())
    val fetchingFromServerTopicIds: StateFlow<Set<String>> = _fetchingFromServerTopicIds.asStateFlow()

    private val _catalogDownloadState = MutableStateFlow(CatalogDownloadState())
    val catalogDownloadState: StateFlow<CatalogDownloadState> = _catalogDownloadState.asStateFlow()
    private var catalogDownloadJob: kotlinx.coroutines.Job? = null

    private val _appUpdateState = MutableStateFlow(com.rubooks.app.data.model.AppUpdateState())
    val appUpdateState: StateFlow<com.rubooks.app.data.model.AppUpdateState> = _appUpdateState.asStateFlow()
    data class MissingSyncedBookPrompt(
        val record: BookProgressRecord,
        val catalogBook: CatalogBook?,
        val hasServerConfigured: Boolean,
    )

    private val _missingSyncedBookPrompt = MutableStateFlow<MissingSyncedBookPrompt?>(null)
    val missingSyncedBookPrompt: StateFlow<MissingSyncedBookPrompt?> = _missingSyncedBookPrompt.asStateFlow()

    private var pendingSyncedAutoPlayJob: Job? = null
    private val autoPrefetchedTopicIdsThisSession = java.util.Collections.synchronizedSet(HashSet<String>())

    val historySyncStatus: StateFlow<com.rubooks.app.data.sync.HistorySyncStatus> =
        container.historySyncManager.status

    private val _liveSeederChecks = MutableStateFlow<Map<String, SavedSeederCheck>>(emptyMap())
    val liveSeederChecks: StateFlow<Map<String, SavedSeederCheck>> = _liveSeederChecks.asStateFlow()

    private val _checkingTopicIds = MutableStateFlow<Set<String>>(emptySet())
    val checkingTopicIds: StateFlow<Set<String>> = _checkingTopicIds.asStateFlow()

    private val _batchCheckState = MutableStateFlow(BatchAvailabilityState())
    val batchCheckState: StateFlow<BatchAvailabilityState> = _batchCheckState.asStateFlow()

    val homeTrackedBooks: StateFlow<List<HomeTrackedBook>> = container.homeServerManager.trackedBooks
    val remoteServerBooks: StateFlow<List<RemoteServerBook>> = container.homeServerManager.remoteBooks
    val smbCopyJobs: StateFlow<List<SmbCopyProgress>> = container.homeServerManager.copyJobs
    val isCheckingHomeServer: StateFlow<Boolean> = container.homeServerManager.isChecking
    val homeServerError: StateFlow<String?> = container.homeServerManager.lastError
    val lastHomeCheckedAtMs: StateFlow<Long> = container.homeServerManager.lastCheckedAtMs
    val isServerBooksFromCache: StateFlow<Boolean> = container.homeServerManager.isFromCache
    val libraryStates: StateFlow<Map<String, RemoteLibraryState>> = container.homeServerManager.libraryStates
    val managedTasks: StateFlow<List<ManagedTorrentTaskRecord>> = container.torrentStorageManager.tasks
    val liveServerTasks: StateFlow<Map<String, List<com.rubooks.app.data.torrents.ManagedRemoteTaskInfo>>> =
        container.torrentStorageManager.liveServerTasks
    val isSyncingManagedTasks: StateFlow<Boolean> = container.torrentStorageManager.isSyncing
    val uploadProgressState: StateFlow<BookUploadProgressState> = container.bookToServerUploader.progressState

    private val _linkTorrentDialogState = MutableStateFlow(LinkTorrentDialogState())
    val linkTorrentDialogState: StateFlow<LinkTorrentDialogState> = _linkTorrentDialogState.asStateFlow()

    private val _batchTorrentLinkState = MutableStateFlow(BatchTorrentLinkState())
    val batchTorrentLinkState: StateFlow<BatchTorrentLinkState> = _batchTorrentLinkState.asStateFlow()

    private var linkSearchJob: Job? = null
    private var batchLinkJob: Job? = null
    private var batchLinkUnlinkedPool: List<RemoteServerBook> = emptyList()

    data class MediaDeletePrompt(
        val intentSender: IntentSender,
        val targets: List<PendingLocalDeleteTarget>,
        val successPrefixMessage: String? = null,
    )

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _mediaDeletePrompts = MutableSharedFlow<MediaDeletePrompt>(extraBufferCapacity = 4)
    val mediaDeletePrompts: SharedFlow<MediaDeletePrompt> = _mediaDeletePrompts.asSharedFlow()

    private val capturedCoverAttempts = java.util.Collections.synchronizedSet(HashSet<String>())

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var batchCheckJob: Job? = null
    private var autoCheckAttemptedThisSession = false
    private var appAutoCheckAttemptedThisSession = false
    private var initialResumeHandled = false
    private var lastKnownAllFilesAccess = StorageAccessHelper.hasAllFilesAccess(application)
    private val libraryRefreshMutex = Mutex()

    init {
        container.homeServerManager.setOnLibraryUpdatedListener { refreshLibrary() }
        container.homeServerManager.start()
        container.torrentStorageManager.start()
        runInitialQuickLibraryScan()
        refreshAll()
        viewModelScope.launch {
            _liveSeederChecks.value = container.userDatabase.getAllSeederChecks()
            refreshCatalogAlerts()
            refreshCatalogUpdateLogs()
        }
        viewModelScope.launch {
            refreshPlaybackHistory()
            container.userDatabase.progressChanged.collect {
                refreshPlaybackHistory()
                val pState = playerState.value
                if (pState.hasActiveBook && pState.title.isNotBlank()) {
                    val activeTopic = BookRatingResolver.canonicalNumericTopicId(pState.activeBookId)
                    val existing = _bookRatingLookup.value.resolve(activeTopic, pState.author, pState.title)
                    if (existing != null && existing.listenedAtMs <= 0L) {
                        container.userDatabase.updateListenedAtIfRated(
                            topicId = existing.topicId ?: activeTopic,
                            author = pState.author,
                            title = pState.title,
                            listenedAtMs = System.currentTimeMillis(),
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            refreshBookRatings()
            container.userDatabase.ratingsChanged.collect {
                refreshBookRatings()
            }
        }
        container.playerController.onCoverResolved = { localBook, topicId, coverModel ->
            handleResolvedPlayerCover(localBook, topicId, coverModel)
        }
        container.playerController.onPlaybackPausedOrPersisted = {
            container.historySyncManager.scheduleAutoPush()
        }
        container.historySyncManager.onRemoteChangesApplied = { latestRemote ->
            refreshPlaybackHistory()
            refreshBookRatings()
            syncPausedActivePlayerWithDatabase()
            if (latestRemote != null) {
                maybeAutoPrefetchLatestSyncedBook(latestRemote)
            }
        }
        container.historySyncManager.triggerAutoPullIfDue(minIntervalMs = 0L)
        container.torrentEngine.ensureStarted()
        observeActiveTorrentForStreaming()
        onAppResumed()
    }

    private fun syncPausedActivePlayerWithDatabase() {
        val pState = playerState.value
        if (!pState.hasActiveBook || pState.isPlaying) return
        viewModelScope.launch {
            val all = container.userDatabase.getAllProgress().values
            if (all.isEmpty()) return@launch
            val activeId = pState.activeBookId.orEmpty()
            val best = all.filter { rec ->
                PlaybackProgressMigrationHelper.areSameBook(
                    bookIdA = activeId,
                    authorA = pState.author,
                    titleA = pState.title,
                    bookIdB = rec.bookId,
                    authorB = rec.author,
                    titleB = rec.title,
                    folderPathB = rec.folderPath,
                )
            }.maxByOrNull { it.updatedAtMs } ?: return@launch

            container.playerController.applySyncedPositionIfPaused(
                matchesBook = { book ->
                    PlaybackProgressMigrationHelper.areSameBook(
                        bookIdA = book.id,
                        topicIdA = book.matchedTopicId.orEmpty(),
                        authorA = book.author,
                        titleA = book.title,
                        folderPathA = book.folderPath,
                        bookIdB = best.bookId,
                        authorB = best.author,
                        titleB = best.title,
                        folderPathB = best.folderPath,
                    )
                },
                chapterIndex = best.lastChapterIndex,
                positionMs = best.lastPositionMs,
            )
        }
    }

    private fun observeActiveTorrentForStreaming() {
        viewModelScope.launch {
            downloads.collectLatest { items ->
                val activeId = playerState.value.activeBookId ?: return@collectLatest
                val matching = items.firstOrNull { (it.topicId ?: it.infoHash) == activeId } ?: return@collectLatest
                if (matching.readyAudioFiles.isNotEmpty() && playerState.value.isIncompleteTorrent) {
                    container.playerController.playOrUpdateFromTorrent(matching)
                }
            }
        }
    }

    private fun runInitialQuickLibraryScan() {
        viewModelScope.launch {
            _isLibraryLoading.value = true
            _libraryLoadingStage.value = "Поиск книг на устройстве…"
            runCatching {
                libraryRefreshMutex.withLock {
                    if (_localBooks.value.isNotEmpty()) return@withLock
                    val snap = container.settingsRepository.getSnapshot()
                    val quickScanned = container.libraryScanner.scanBooks(
                        extraFolders = snap.extraLibraryFolders.toList(),
                        downloadFolderPath = snap.downloadFolderPath,
                        matchWithCatalog = false,
                        onProgress = { cur, total ->
                            if (total > 0) _libraryScanProgress.value = cur to total
                        },
                    )
                    if (quickScanned.isNotEmpty() && _localBooks.value.isEmpty()) {
                        _localBooks.value = quickScanned
                        container.playerController.refreshActiveBookFromLibrary(quickScanned)
                    }
                }
            }
            if (_isCatalogInitializing.value) {
                _libraryLoadingStage.value = "Подключаем базу каталога, подождите…"
                _libraryScanProgress.value = null
            }
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            if (_catalogStats.value.dbPath == null) {
                _isCatalogInitializing.value = true
            }
            _isLibraryLoading.value = true
            _libraryLoadingStage.value = "Подключаем базу каталога, подождите…"
            try {
                val snap = container.settingsRepository.getSnapshot()
                if (!catalogPrefsRestored) {
                    catalogPrefsRestored = true
                    _selectedCategory.value = snap.catalogSelectedCategory
                    _onlyWithMagnet.value = snap.catalogOnlyWithMagnet
                    _onlyWithCover.value = snap.catalogOnlyWithCover
                    _sortOrder.value = snap.catalogSortOrder
                    _sortAscending.value = snap.catalogSortAscending
                    _searchScope.value = snap.catalogSearchScope
                }
                val preferredQuality = snap.preferredCoversQuality
                container.catalogRepository.setPreferredCoversQuality(preferredQuality)
                container.catalogRepository.reload()
                _catalogStats.value = container.catalogRepository.getStats()
                container.imageLoader.memoryCache?.clear()
                refreshCatalogLinkedUi()
            } finally {
                _isCatalogInitializing.value = false
            }
        }
    }

    private suspend fun refreshCatalogLinkedUi() {
        container.torrentStorageManager.reloadTasksFromDb()
        container.homeServerManager.reloadTrackedFromDb()
        runSearch(immediate = true)
        scanLibraryAndUpdateState()
        container.homeServerManager.reloadCoversForAllSources()
    }

    fun updateSearchQuery(q: String) {
        _searchQuery.value = q
        runSearch(immediate = false)
    }

    private fun persistCatalogPreferences() {
        val cat = _selectedCategory.value
        val magnet = _onlyWithMagnet.value
        val cover = _onlyWithCover.value
        val order = _sortOrder.value
        val asc = _sortAscending.value
        val scope = _searchScope.value
        viewModelScope.launch {
            container.settingsRepository.setCatalogFilterPreferences(
                selectedCategory = cat,
                onlyWithMagnet = magnet,
                onlyWithCover = cover,
                sortOrder = order,
                sortAscending = asc,
                searchScope = scope,
            )
        }
    }

    fun selectCategory(cat: String?) {
        _selectedCategory.value = cat
        persistCatalogPreferences()
        runSearch(immediate = true)
    }

    fun toggleCategoryVisibility(category: String) {
        val currentHidden = settings.value.catalogHiddenCategories
        val willHide = category !in currentHidden
        val updatedHidden = if (willHide) currentHidden + category else currentHidden - category
        viewModelScope.launch {
            container.settingsRepository.setCatalogHiddenCategories(updatedHidden)
        }
        if (willHide && _selectedCategory.value == category) {
            _selectedCategory.value = null
            persistCatalogPreferences()
            runSearch(immediate = true)
        }
    }

    fun toggleOnlyWithMagnet() {
        _onlyWithMagnet.value = !_onlyWithMagnet.value
        persistCatalogPreferences()
        runSearch(immediate = true)
    }

    fun toggleOnlyWithCover() {
        _onlyWithCover.value = !_onlyWithCover.value
        persistCatalogPreferences()
        runSearch(immediate = true)
    }

    fun setSortOrder(order: SortOrder) {
        _sortOrder.value = order
        _sortAscending.value = (order == SortOrder.TITLE || order == SortOrder.PERFORMER)
        persistCatalogPreferences()
        runSearch(immediate = true)
    }

    fun toggleSortDirection() {
        _sortAscending.value = !_sortAscending.value
        persistCatalogPreferences()
        runSearch(immediate = true)
    }

    fun setSearchScope(scope: CatalogSearchScope) {
        _searchScope.value = scope
        persistCatalogPreferences()
        runSearch(immediate = true)
    }

    fun searchByPerformer(performer: String) {
        searchByCatalogScope(CatalogSearchScope.PERFORMER, performer)
    }

    fun searchByAuthor(author: String) {
        val cleanAuthor = extractPrimaryAuthorQuery(author)
        searchByCatalogScope(CatalogSearchScope.AUTHOR, cleanAuthor)
    }

    private fun searchByCatalogScope(scope: CatalogSearchScope, query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) return
        _searchScope.value = scope
        _searchQuery.value = clean
        _sortOrder.value = SortOrder.RECENT
        _sortAscending.value = false
        _selectedBook.value = null
        runSearch(immediate = true)
    }

    companion object {
        internal fun extractPrimaryAuthorQuery(rawAuthor: String): String {
            val firstPart = rawAuthor
                .substringBefore(';')
                .substringBefore(',')
                .trim()
            val cleanedTokens = firstPart
                .replace('.', ' ')
                .split(Regex("\\s+"))
                .map { it.trim() }
                .filter { tok -> tok.length >= 2 }
            return if (cleanedTokens.isNotEmpty()) {
                cleanedTokens.joinToString(" ")
            } else {
                firstPart.ifBlank { rawAuthor.trim() }
            }
        }
    }

    private fun runSearch(immediate: Boolean) {
        searchJob?.cancel()
        loadMoreJob?.cancel()
        _isLoadingMoreCatalog.value = false
        searchJob = viewModelScope.launch {
            if (!immediate) delay(220L)
            _isSearching.value = true
            try {
                val pageSize = 120
                val stats = _catalogStats.value
                val fastKnownTotal = if (
                    _searchQuery.value.isBlank() &&
                    _selectedCategory.value == null &&
                    !_onlyWithCover.value &&
                    stats.totalBooks > 0
                ) {
                    if (_onlyWithMagnet.value) stats.withMagnet else stats.totalBooks
                } else {
                    null
                }
                val res = container.catalogRepository.searchBooks(
                    query = _searchQuery.value,
                    category = _selectedCategory.value,
                    onlyWithMagnet = _onlyWithMagnet.value,
                    onlyWithCover = _onlyWithCover.value,
                    sortOrder = _sortOrder.value,
                    sortAscending = _sortAscending.value,
                    searchScope = _searchScope.value,
                    limit = pageSize,
                    offset = 0,
                    knownTotalCount = fastKnownTotal,
                )
                _catalogBooks.value = res.books.distinctBy { it.topicId }
                _filteredCatalogCount.value = res.totalCount
            } finally {
                _isSearching.value = false
            }
        }
    }

    fun loadMoreCatalogBooks() {
        if (_isSearching.value || _isLoadingMoreCatalog.value) return
        val current = _catalogBooks.value
        val total = _filteredCatalogCount.value
        if (current.size >= total) return
        loadMoreJob = viewModelScope.launch {
            _isLoadingMoreCatalog.value = true
            try {
                val res = container.catalogRepository.searchBooks(
                    query = _searchQuery.value,
                    category = _selectedCategory.value,
                    onlyWithMagnet = _onlyWithMagnet.value,
                    onlyWithCover = _onlyWithCover.value,
                    sortOrder = _sortOrder.value,
                    sortAscending = _sortAscending.value,
                    searchScope = _searchScope.value,
                    limit = 120,
                    offset = current.size,
                    knownTotalCount = total,
                )
                if (res.books.isNotEmpty()) {
                    val existingIds = current.asSequence().map { it.topicId }.toHashSet()
                    val nextPage = res.books
                        .filterNot { existingIds.contains(it.topicId) }
                        .distinctBy { it.topicId }
                    _catalogBooks.value = current + nextPage
                }
            } finally {
                _isLoadingMoreCatalog.value = false
            }
        }
    }

    fun openBookDetails(book: CatalogBook) {
        _selectedBook.value = book
        _liveSeeders.value = null
        _sendingErrorsByTopic.value = _sendingErrorsByTopic.value - book.topicId
        if (book.description.isEmpty()) {
            val targetId = book.topicId
            viewModelScope.launch {
                val loadedDesc = container.catalogRepository.getBookDescription(targetId)
                if (loadedDesc.isNotEmpty() && _selectedBook.value?.topicId == targetId) {
                    _selectedBook.value = _selectedBook.value?.copy(description = loadedDesc)
                }
            }
        }
    }

    fun closeBookDetails() {
        _selectedBook.value = null
        _liveSeeders.value = null
    }

    fun checkLiveSeeders(book: CatalogBook) {
        val magnet = book.magnetUrl
        if (magnet.isNullOrBlank()) {
            if (_selectedBook.value?.topicId == book.topicId) {
                _liveSeeders.value = LiveSeedersResult(0, 0, error = "У книги нет magnet-ссылки в базе")
            }
            return
        }
        if (_checkingTopicIds.value.contains(book.topicId)) return
        viewModelScope.launch {
            _checkingTopicIds.value = _checkingTopicIds.value + book.topicId
            if (_selectedBook.value?.topicId == book.topicId) {
                _liveSeeders.value = LiveSeedersResult(0, 0, isChecking = true)
            }
            try {
                val result = container.seederChecker.checkMagnetSeeders(magnet)
                if (_selectedBook.value?.topicId == book.topicId) {
                    _liveSeeders.value = result
                }
                if (result.error == null) {
                    persistLiveSeederCheck(book.topicId, result)
                } else if (_selectedBook.value?.topicId != book.topicId) {
                    _messages.tryEmit("Не удалось проверить «${book.title.take(28)}»: трекеры не ответили")
                }
            } finally {
                _checkingTopicIds.value = _checkingTopicIds.value - book.topicId
            }
        }
    }

    private suspend fun persistLiveSeederCheck(topicId: String, result: LiveSeedersResult) {
        val saved = SavedSeederCheck(
            topicId = topicId,
            seeders = result.seeders,
            leechers = if (result.isPeersOnly) -1 else result.leechers,
            source = result.source,
            checkedAtMs = System.currentTimeMillis(),
            hasError = false,
        )
        container.userDatabase.saveSeederCheck(saved)
        _liveSeederChecks.value = _liveSeederChecks.value + (topicId to saved)
    }

    fun startOrCancelBatchAvailabilityCheck() {
        val existing = batchCheckJob
        if (existing != null && existing.isActive) {
            existing.cancel()
            batchCheckJob = null
            _batchCheckState.value = BatchAvailabilityState(isRunning = false)
            _messages.tryEmit("Массовая проверка доступности отменена")
            return
        }
        val targets = _catalogBooks.value.filter { !it.magnetUrl.isNullOrBlank() }
        if (targets.isEmpty()) {
            _messages.tryEmit("В текущем списке нет книг для проверки")
            return
        }
        batchCheckJob = viewModelScope.launch {
            _batchCheckState.value = BatchAvailabilityState(isRunning = true, total = targets.size, checked = 0)
            var done = 0
            try {
                for (book in targets) {
                    val magnet = book.magnetUrl ?: continue
                    _checkingTopicIds.value = _checkingTopicIds.value + book.topicId
                    try {
                        val result = container.seederChecker.checkMagnetSeeders(magnet)
                        if (result.error == null) {
                            persistLiveSeederCheck(book.topicId, result)
                        }
                        done++
                        _batchCheckState.value = BatchAvailabilityState(isRunning = true, total = targets.size, checked = done)
                    } finally {
                        _checkingTopicIds.value = _checkingTopicIds.value - book.topicId
                    }
                }
                _messages.tryEmit("Проверка доступности завершена: $done / ${targets.size}")
            } finally {
                _batchCheckState.value = _batchCheckState.value.copy(isRunning = false)
                batchCheckJob = null
            }
        }
    }

    fun dismissBatchAvailabilityStatus() {
        if (_batchCheckState.value.isRunning) {
            startOrCancelBatchAvailabilityCheck()
        } else {
            _batchCheckState.value = BatchAvailabilityState()
        }
    }

    fun setSeederFreshnessHours(hours: Int) {
        viewModelScope.launch { container.settingsRepository.setSeederFreshnessHours(hours) }
    }

    fun setHistoryFilterMonths(months: Int) {
        viewModelScope.launch { container.settingsRepository.setHistoryFilterMonths(months) }
    }

    suspend fun suggestAlertValues(
        type: com.rubooks.app.data.model.CatalogAlertRuleType,
        query: String,
    ): List<String> = container.catalogRepository.suggestAlertValues(type, query)

    fun addAlertRule(
        type: com.rubooks.app.data.model.CatalogAlertRuleType,
        value: String,
    ) {
        viewModelScope.launch {
            val added = container.settingsRepository.addAlertRule(type, value)
            if (added) {
                _messages.tryEmit("Добавлено оповещение: ${type.labelRu} — ${value.trim()}")
            } else {
                _messages.tryEmit("Такое правило уже есть")
            }
        }
    }

    fun toggleAlertRule(ruleId: String, enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.toggleAlertRule(ruleId, enabled)
        }
    }

    fun removeAlertRule(ruleId: String) {
        viewModelScope.launch {
            container.settingsRepository.removeAlertRule(ruleId)
        }
    }

    fun applyBookAlertRules(
        toAdd: List<Pair<com.rubooks.app.data.model.CatalogAlertRuleType, String>>,
        toRemoveIds: Set<String>,
    ) {
        viewModelScope.launch {
            var addedCount = 0
            toAdd.forEach { (type, value) ->
                if (container.settingsRepository.addAlertRule(type, value)) {
                    addedCount++
                }
            }
            toRemoveIds.forEach { id ->
                container.settingsRepository.removeAlertRule(id)
            }
            when {
                addedCount > 0 && toRemoveIds.isNotEmpty() ->
                    _messages.tryEmit("Оповещения обновлены (+$addedCount / -${toRemoveIds.size})")
                addedCount > 0 ->
                    _messages.tryEmit("Добавлено оповещений: $addedCount")
                toRemoveIds.isNotEmpty() ->
                    _messages.tryEmit("Удалено оповещений: ${toRemoveIds.size}")
            }
        }
    }

    fun refreshCatalogAlerts() {
        viewModelScope.launch {
            val hits = container.userDatabase.getCatalogAlertHits(limit = 300)
            _alertHits.value = hits
            val ids = hits.map { it.topicId }
            _alertBooks.value = if (ids.isEmpty()) emptyList() else container.catalogRepository.getBooksByIds(ids)
        }
    }

    fun refreshCatalogUpdateLogs() {
        viewModelScope.launch {
            _catalogUpdateLogs.value = container.userDatabase.getCatalogUpdateLogs(limit = 50)
        }
    }

    suspend fun loadBooksByIds(ids: List<String>): List<CatalogBook> =
        container.catalogRepository.getBooksByIds(ids)

    suspend fun loadLatestBaseBooks(limit: Int = 100): List<CatalogBook> =
        container.catalogRepository.getLatestCatalogBooks(limit)

    private suspend fun evaluateMergedCatalogAlerts(totalBooksAfterMerge: Int = _catalogStats.value.totalBooks) {
        val merged = container.catalogRepository.consumeMergedNewTopicIds()
        if (merged.isEmpty()) return
        for ((patchId, ids) in merged) {
            container.userDatabase.insertCatalogUpdateLog(
                updateTag = patchId,
                addedCount = ids.size,
                totalBooks = totalBooksAfterMerge,
                sampleTopicIds = ids,
            )
        }
        refreshCatalogUpdateLogs()
        val rules = container.settingsRepository.getSnapshot().alertRules
        if (rules.none { it.enabled }) return
        var totalInserted = 0
        for ((patchId, ids) in merged) {
            val hits = container.catalogRepository.findAlertHitsForTopicIds(
                topicIds = ids,
                rules = rules,
                updateTag = patchId,
            )
            if (hits.isNotEmpty()) {
                totalInserted += container.userDatabase.saveCatalogAlertHits(hits)
            }
        }
        if (totalInserted > 0) {
            refreshCatalogAlerts()
        }
    }

    fun checkRecentAlertsNow(days: Int = 30) {
        viewModelScope.launch {
            val rules = container.settingsRepository.getSnapshot().alertRules
            if (rules.none { it.enabled }) {
                _messages.tryEmit("Нет активных правил оповещений")
                return@launch
            }
            val hits = container.catalogRepository.findRecentAlertHits(days, rules)
            if (hits.isEmpty()) {
                _messages.tryEmit("За последние $days дн. совпадений не найдено")
            } else {
                val inserted = container.userDatabase.saveCatalogAlertHits(hits)
                refreshCatalogAlerts()
                if (inserted > 0) {
                    _messages.tryEmit("Найдено новинок за $days дн.: $inserted (всего совпадений: ${hits.size})")
                } else {
                    _messages.tryEmit("Найдено совпадений: ${hits.size} (уже были в списке)")
                }
            }
        }
    }

    fun markAllAlertHitsSeen() {
        viewModelScope.launch {
            container.userDatabase.markAllCatalogAlertHitsSeen()
            refreshCatalogAlerts()
        }
    }

    fun startDownload(book: CatalogBook, firstChapterOnly: Boolean = false) {
        viewModelScope.launch {
            val res = container.torrentEngine.startBookDownload(book, firstChapterOnly = firstChapterOnly)
            if (res.isSuccess) {
                val msg = if (firstChapterOnly) {
                    "Загрузка первых 2 глав «${book.title.take(28)}» начата. После скачивания встанет на паузу."
                } else {
                    "Загрузка «${book.title.take(32)}» начата. Когда 1-й файл скачается, можно сразу слушать!"
                }
                _messages.tryEmit(msg)
            } else {
                _messages.tryEmit(res.exceptionOrNull()?.message ?: "Не удалось запустить торрент")
            }
        }
    }

    fun sendToHomeWatchFolder(book: CatalogBook) {
        viewModelScope.launch {
            _sendingErrorsByTopic.value = _sendingErrorsByTopic.value - book.topicId
            _sendingToHomeTopicIds.value = _sendingToHomeTopicIds.value + book.topicId
            try {
                val res = container.watchFolderExporter.exportToWatchFolder(book)
                if (res.isSuccess) {
                    container.homeServerManager.reloadTrackedFromDb()
                    val snap = container.settingsRepository.getSnapshot()
                    val destLabel = snap.smbHost.trim().ifBlank { "сервер" }
                    _messages.tryEmit("Отправлено на $destLabel: ${res.getOrNull()}")
                } else {
                    val err = res.exceptionOrNull()?.message ?: "Не удалось отправить в папку обмена"
                    _sendingErrorsByTopic.value = _sendingErrorsByTopic.value + (book.topicId to err)
                    _messages.tryEmit("Ошибка: $err")
                }
            } finally {
                _sendingToHomeTopicIds.value = _sendingToHomeTopicIds.value - book.topicId
            }
        }
    }

    fun setWatchExportFormat(format: WatchExportFormat) {
        viewModelScope.launch { container.settingsRepository.setWatchExportFormat(format) }
    }

    fun fetchReadyBookFromServer(book: CatalogBook) {
        if (_fetchingFromServerTopicIds.value.contains(book.topicId)) return
        viewModelScope.launch {
            _fetchingFromServerTopicIds.value = _fetchingFromServerTopicIds.value + book.topicId
            try {
                val remote = remoteServerBooks.value.firstOrNull { it.matchedTopicId == book.topicId }
                if (remote != null) {
                    copyRemoteBookToPhone(remote)
                    return@launch
                }
                _messages.tryEmit("Ищу «${book.title.take(26)}» на сервере...")
                val checkRes = container.homeServerManager.checkCompletedFolder(notifyNewReady = false, waitIfRunning = true)
                if (checkRes.isFailure) {
                    _messages.tryEmit(checkRes.exceptionOrNull()?.message ?: "Не удалось проверить сервер")
                    return@launch
                }
                val matched = remoteServerBooks.value.firstOrNull { it.matchedTopicId == book.topicId }
                if (matched != null) {
                    copyRemoteBookToPhone(matched)
                } else {
                    _messages.tryEmit("Книга ещё не появилась в папке готовых книг на сервере")
                }
            } finally {
                _fetchingFromServerTopicIds.value = _fetchingFromServerTopicIds.value - book.topicId
            }
        }
    }

    fun copyRemoteBookToPhone(remote: RemoteServerBook) {
        _messages.tryEmit("Копирование «${(remote.matchedTitle ?: remote.name).take(28)}» начато")
        container.homeServerManager.copyRemoteBookToPhone(remote) { res ->
            if (res.isSuccess) {
                _messages.tryEmit("Скопировано в Мои книги: ${res.getOrNull()?.name}")
            } else {
                _messages.tryEmit("Ошибка копирования: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun refreshHomeServer(forceFullScan: Boolean = false) {
        viewModelScope.launch {
            settings.value.activeManagedServer?.id?.let { activeId ->
                launch { container.torrentStorageManager.refreshLiveServerTasks(activeId) }
            }
            val res = container.homeServerManager.checkCompletedFolder(
                notifyNewReady = false,
                waitIfRunning = true,
                forceFullScan = forceFullScan,
            )
            if (res.isSuccess) {
                _messages.tryEmit("На сервере найдено книг: ${res.getOrDefault(0)}")
            } else {
                _messages.tryEmit(res.exceptionOrNull()?.message ?: "Ошибка проверки сервера")
            }
        }
    }

    fun setServerSortOrder(order: ServerBookSortOrder) {
        val snap = settings.value
        val nextAsc = if (snap.serverSortOrder == order) !snap.serverSortAscending else false
        viewModelScope.launch { container.settingsRepository.setServerSortOrder(order, nextAsc) }
    }

    fun setServerOnlyFolders(onlyFolders: Boolean) {
        viewModelScope.launch { container.settingsRepository.setServerOnlyFolders(onlyFolders) }
    }

    fun setExpandBookTitles(expanded: Boolean) {
        viewModelScope.launch { container.settingsRepository.setExpandBookTitles(expanded) }
    }

    fun setAutoSwitchServersByNetwork(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setAutoSwitchServersByNetwork(enabled)
            if (enabled) {
                val switched = container.homeServerManager.autoSwitchServersIfNeeded(force = true)
                _messages.tryEmit(switched ?: "Автопереключение включено")
            } else {
                _messages.tryEmit("Автопереключение по сети отключено")
            }
        }
    }

    fun runAutoSwitchNow() {
        viewModelScope.launch {
            val switched = container.homeServerManager.autoSwitchServersIfNeeded(force = true)
            _messages.tryEmit(switched ?: "Текущий набор серверов соответствует сети")
        }
    }

    fun onActivityResumed(currentAllFilesAccess: Boolean) {
        if (!initialResumeHandled) {
            initialResumeHandled = true
            lastKnownAllFilesAccess = currentAllFilesAccess
            return
        }
        val accessChanged = currentAllFilesAccess != lastKnownAllFilesAccess
        lastKnownAllFilesAccess = currentAllFilesAccess
        if (accessChanged || (_catalogStats.value.dbPath == null && !_isCatalogInitializing.value)) {
            refreshAll()
        } else {
            refreshLibrary()
        }
        onAppResumed()
    }

    fun onAppResumed() {
        viewModelScope.launch {
            val switched = container.homeServerManager.autoSwitchServersIfNeeded(force = false)
            if (!switched.isNullOrBlank()) {
                _messages.tryEmit(switched)
            }
            settings.value.activeManagedServer?.id?.let { activeId ->
                launch { container.torrentStorageManager.refreshLiveServerTasks(activeId) }
            }
            maybeAutoCheckCatalogUpdates()
            maybeAutoCheckAppUpdate()
        }
    }

    private suspend fun maybeAutoCheckAppUpdate() {
        if (appAutoCheckAttemptedThisSession) return
        val snap = container.settingsRepository.getSnapshot()
        val now = System.currentTimeMillis()
        if (snap.lastAppUpdateCheckMs > 0L && now - snap.lastAppUpdateCheckMs < 24L * 60L * 60L * 1000L) {
            return
        }
        appAutoCheckAttemptedThisSession = true
        checkAppUpdate(isAutomatic = true)
    }

    fun checkAppUpdate(isAutomatic: Boolean = false) {
        val current = _appUpdateState.value
        if (current.isChecking || current.isDownloading) return
        viewModelScope.launch {
            val devSmbCfg = container.settingsRepository.resolveDeveloperApkSmbConfig()
            val sourceLabel = if (devSmbCfg != null) "SMB-папке" else "GitHub"
            _appUpdateState.value = current.copy(
                isChecking = true,
                errorMessage = null,
                statusMessage = if (isAutomatic) current.statusMessage else "Проверяю версию в $sourceLabel...",
            )
            val res = if (devSmbCfg != null) {
                container.appUpdater.fetchLatestSmbRelease(container.smbWatchClient, devSmbCfg)
            } else {
                container.appUpdater.fetchLatestAppRelease()
            }
            if (res.isSuccess) {
                container.settingsRepository.setLastAppUpdateCheckMs(System.currentTimeMillis())
                val rel = res.getOrNull()
                if (rel == null) {
                    _appUpdateState.value = _appUpdateState.value.copy(
                        isChecking = false,
                        hasUpdate = false,
                        availableRelease = null,
                        downloadedApkPath = null,
                        statusMessage = if (isAutomatic) null else "В $sourceLabel пока нет APK-файла",
                    )
                    return@launch
                }
                val cmp = com.rubooks.app.data.model.AppVersionComparator.compareVersions(
                    rel.tagName,
                    com.rubooks.app.BuildConfig.VERSION_NAME,
                )
                val isNewer = com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer(
                    remoteTagOrVersion = rel.tagName,
                    currentVersionName = com.rubooks.app.BuildConfig.VERSION_NAME,
                )
                // In developer SMB mode allow manual update/reinstall of the same version too (when not automatic)
                val offerAction = isNewer || (rel.isFromDevSmb && !isAutomatic && cmp >= 0)
                val cachedApk = _appUpdateState.value.downloadedApkPath?.takeIf { path ->
                    val f = File(path)
                    f.exists() && f.name == rel.apkName &&
                        (rel.apkSizeBytes <= 0L || f.length() == rel.apkSizeBytes) &&
                        (!rel.isFromDevSmb || rel.modifiedAtMs <= 0L || f.lastModified() >= rel.modifiedAtMs)
                }
                _appUpdateState.value = _appUpdateState.value.copy(
                    isChecking = false,
                    availableRelease = rel,
                    hasUpdate = offerAction,
                    downloadedApkPath = if (offerAction) cachedApk else null,
                    statusMessage = when {
                        isNewer -> "Доступно обновление ${rel.tagName}"
                        offerAction -> "Найден локальный билд ${rel.apkName} (та же версия — можно переустановить)"
                        isAutomatic -> null
                        else -> "Установлена актуальная версия ${com.rubooks.app.BuildConfig.VERSION_NAME}"
                    },
                )
            } else {
                _appUpdateState.value = _appUpdateState.value.copy(
                    isChecking = false,
                    errorMessage = if (isAutomatic) null else (res.exceptionOrNull()?.message ?: "Не удалось проверить $sourceLabel"),
                    statusMessage = if (isAutomatic) _appUpdateState.value.statusMessage else null,
                )
            }
        }
    }

    fun downloadAndInstallAppUpdate() {
        val cur = _appUpdateState.value
        if (cur.isDownloading) return
        val existingPath = cur.downloadedApkPath
        val existingRel = cur.availableRelease
        val existingValid = !existingPath.isNullOrBlank() && File(existingPath).let { f ->
            f.exists() && (existingRel == null || !existingRel.isFromDevSmb || existingRel.modifiedAtMs <= 0L || f.lastModified() >= existingRel.modifiedAtMs)
        }
        if (existingValid) {
            installDownloadedApk()
            return
        }
        viewModelScope.launch {
            val devSmbCfg = container.settingsRepository.resolveDeveloperApkSmbConfig()
            val rel = _appUpdateState.value.availableRelease ?: run {
                _appUpdateState.value = _appUpdateState.value.copy(isChecking = true, errorMessage = null)
                val fetchedRes = if (devSmbCfg != null) {
                    container.appUpdater.fetchLatestSmbRelease(container.smbWatchClient, devSmbCfg)
                } else {
                    container.appUpdater.fetchLatestAppRelease()
                }
                val fetched = fetchedRes.getOrElse { err ->
                    _appUpdateState.value = _appUpdateState.value.copy(
                        isChecking = false,
                        errorMessage = err.message ?: "Не удалось получить релиз",
                    )
                    return@launch
                }
                _appUpdateState.value = _appUpdateState.value.copy(isChecking = false)
                fetched
            }
            if (rel == null) {
                _appUpdateState.value = _appUpdateState.value.copy(
                    errorMessage = "APK-файл не найден",
                )
                return@launch
            }
            _appUpdateState.value = _appUpdateState.value.copy(
                isDownloading = true,
                downloadedBytes = 0L,
                totalBytes = rel.apkSizeBytes,
                speedBytesPerSec = 0L,
                errorMessage = null,
                statusMessage = "Скачивание ${rel.apkName}...",
            )
            val dlRes = if (rel.isFromDevSmb) {
                val cfg = devSmbCfg ?: run {
                    _appUpdateState.value = _appUpdateState.value.copy(
                        isDownloading = false,
                        errorMessage = "SMB-папка разработчика не настроена",
                    )
                    return@launch
                }
                container.appUpdater.downloadSmbApk(container.smbWatchClient, cfg, rel) { dl, total, speed ->
                    _appUpdateState.value = _appUpdateState.value.copy(
                        isDownloading = true,
                        downloadedBytes = dl,
                        totalBytes = total,
                        speedBytesPerSec = speed,
                        availableRelease = rel,
                    )
                }
            } else {
                container.appUpdater.downloadApk(rel) { dl, total, speed ->
                    _appUpdateState.value = _appUpdateState.value.copy(
                        isDownloading = true,
                        downloadedBytes = dl,
                        totalBytes = total,
                        speedBytesPerSec = speed,
                        availableRelease = rel,
                    )
                }
            }
            if (dlRes.isSuccess) {
                val apkFile = dlRes.getOrThrow()
                _appUpdateState.value = _appUpdateState.value.copy(
                    isDownloading = false,
                    downloadedApkPath = apkFile.absolutePath,
                    statusMessage = "Файл ${apkFile.name} скачан — запускаю установку...",
                )
                launchInstallerForFile(apkFile)
            } else {
                _appUpdateState.value = _appUpdateState.value.copy(
                    isDownloading = false,
                    errorMessage = dlRes.exceptionOrNull()?.message ?: "Ошибка скачивания APK",
                )
            }
        }
    }

    fun setDeveloperModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setDeveloperModeEnabled(enabled)
            _appUpdateState.value = com.rubooks.app.data.model.AppUpdateState()
            _messages.tryEmit(if (enabled) "Режим разработчика включён" else "Режим разработчика выключен")
        }
    }

    fun saveDeveloperApkSmbConfig(
        useSmb: Boolean,
        uncPath: String,
        username: String,
        password: String,
        anonymous: Boolean,
    ) {
        viewModelScope.launch {
            container.settingsRepository.saveDeveloperApkSmbConfig(
                useSmb = useSmb,
                uncPath = uncPath,
                username = username,
                password = password,
                anonymous = anonymous,
            )
            _appUpdateState.value = com.rubooks.app.data.model.AppUpdateState()
            _messages.tryEmit("Настройки источника обновлений сохранены")
        }
    }

    fun getDeveloperApkSmbPassword(): String = container.settingsRepository.getDeveloperApkSmbPassword()

    fun testDeveloperApkSmbFolder(
        uncPath: String,
        username: String,
        password: String,
        anonymous: Boolean,
        onResult: (Boolean, String) -> Unit,
    ) {
        val parsed = SmbWatchConfig.parsePath(uncPath)
        if (parsed == null) {
            onResult(false, "Укажите корректный SMB-путь (например, \\\\PC\\share\\releases)")
            return
        }
        val cfg = SmbWatchConfig(
            host = parsed.first,
            share = parsed.second,
            subPath = parsed.third,
            username = username.trim(),
            password = password,
            anonymous = anonymous,
        )
        viewModelScope.launch {
            val res = container.appUpdater.fetchLatestSmbRelease(container.smbWatchClient, cfg)
            res.fold(
                onSuccess = { rel ->
                    if (rel == null) {
                        onResult(true, "Папка доступна, но .apk файлов в ней пока нет")
                    } else {
                        val sizeMb = String.format(java.util.Locale.US, "%.2f", rel.apkSizeBytes / 1024.0 / 1024.0)
                        onResult(true, "ОК: найден ${rel.apkName} ($sizeMb МБ, версия ${rel.tagName})")
                    }
                },
                onFailure = { err ->
                    onResult(false, err.message ?: "Не удалось подключиться к SMB-папке")
                },
            )
        }
    }

    fun installDownloadedApk() {
        val path = _appUpdateState.value.downloadedApkPath ?: return
        launchInstallerForFile(File(path))
    }

    private fun launchInstallerForFile(apkFile: File) {
        when (val res = container.appUpdater.launchApkInstaller(apkFile)) {
            com.rubooks.app.data.catalog.AppInstallLaunchResult.Launched -> {
                _appUpdateState.value = _appUpdateState.value.copy(
                    errorMessage = null,
                    statusMessage = "Открыт системный установщик для ${apkFile.name}",
                )
            }
            com.rubooks.app.data.catalog.AppInstallLaunchResult.NeedsInstallPermission -> {
                _appUpdateState.value = _appUpdateState.value.copy(
                    statusMessage = "Разрешите установку из этого источника и нажмите «Установить» ещё раз",
                )
                _messages.tryEmit("Разрешите установку APK для RuBooks в настройках Android")
            }
            is com.rubooks.app.data.catalog.AppInstallLaunchResult.Failed -> {
                _appUpdateState.value = _appUpdateState.value.copy(
                    errorMessage = res.message,
                )
            }
        }
    }

    private suspend fun maybeAutoCheckCatalogUpdates() {
        if (autoCheckAttemptedThisSession) return
        val snap = container.settingsRepository.getSnapshot()
        if (!snap.catalogAutoCheckEnabled) return
        val currentStats = if (_catalogStats.value.dbPath != null) {
            _catalogStats.value
        } else {
            container.catalogRepository.getStats().also { _catalogStats.value = it }
        }
        if (currentStats.dbPath == null) return
        if (!CatalogUpdateScheduleHelper.isCheckDue(snap.catalogAutoCheckEnabled, snap.catalogUpdateInterval, snap.lastCatalogUpdateCheckMs)) {
            return
        }
        autoCheckAttemptedThisSession = true
        checkCatalogReleaseUpdate(isAutomatic = true)
    }

    fun setCatalogAutoCheckEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setCatalogAutoCheckEnabled(enabled)
            if (enabled) {
                autoCheckAttemptedThisSession = false
                maybeAutoCheckCatalogUpdates()
            }
        }
    }

    fun setCatalogUpdateInterval(interval: CatalogUpdateInterval) {
        viewModelScope.launch { container.settingsRepository.setCatalogUpdateInterval(interval) }
    }

    fun setCatalogAutoApplyUpdates(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setCatalogAutoApplyUpdates(enabled) }
    }

    fun setCatalogMirrorMode(mode: CatalogMirrorMode) {
        viewModelScope.launch {
            container.settingsRepository.setCatalogMirrorMode(mode)
            _catalogDownloadState.value = _catalogDownloadState.value.copy(availableRelease = null)
        }
    }

    fun playRemoteServerBook(
        remote: RemoteServerBook,
        overrideChapterIndex: Int? = null,
        overridePositionMs: Long? = null,
    ) {
        if (remote.files.isEmpty()) {
            _messages.tryEmit("В этой папке нет аудиофайлов")
            return
        }
        viewModelScope.launch {
            val bookId = if (remote.sourceId.isNullOrBlank()) {
                "smb:${remote.relativePath}"
            } else {
                "smb:${remote.sourceId}:${remote.relativePath}"
            }
            val allProgress = container.userDatabase.getAllProgress()
            val saved = PlaybackProgressMigrationHelper.findProgressForRemoteBook(remote, allProgress)
            val catPerformer = remote.matchedPerformer
                ?: remote.matchedTopicId?.let { container.catalogRepository.getBookById(it)?.performer }
                ?: extractPerformerHint(remote.name)
            val chapters = remote.files.mapIndexed { idx, file ->
                LocalChapter(
                    index = idx,
                    title = file.name.substringBeforeLast('.'),
                    filePath = SmbStreamUri.buildString(file.relativePath, file.name, file.sizeBytes, remote.sourceId),
                    sizeBytes = file.sizeBytes,
                )
            }
            val targetChapter = overrideChapterIndex ?: saved?.lastChapterIndex ?: 0
            val targetPos = overridePositionMs ?: saved?.lastPositionMs ?: 0L
            val book = LocalBook(
                id = bookId,
                title = remote.matchedTitle ?: remote.name,
                author = remote.matchedAuthor.orEmpty(),
                performer = catPerformer,
                folderPath = remote.relativePath,
                coverModel = remote.coverModel ?: remote.coverRelativePath?.takeIf { it.isNotBlank() }?.let {
                    com.rubooks.app.data.model.SmbCoverKey(it, remote.sourceId)
                },
                chapters = chapters,
                lastChapterIndex = targetChapter.coerceIn(0, (chapters.size - 1).coerceAtLeast(0)),
                lastPositionMs = targetPos.coerceAtLeast(0L),
                matchedTopicId = remote.matchedTopicId,
            )
            container.playerController.playLocalBook(book, book.lastChapterIndex, book.lastPositionMs)
        }
    }

    fun refreshPlaybackHistory() {
        viewModelScope.launch {
            _playbackHistory.value = container.userDatabase.getPlaybackHistory()
        }
    }

    suspend fun loadPositionCheckpoints(bookId: String): List<com.rubooks.app.data.library.BookPositionCheckpoint> =
        container.userDatabase.getPositionCheckpoints(bookId)

    fun playFromHistoryAtPosition(
        record: BookProgressRecord,
        chapterIndex: Int,
        positionMs: Long,
        onReady: () -> Unit = {},
    ) {
        playFromHistory(
            record = record.copy(
                lastChapterIndex = chapterIndex.coerceAtLeast(0),
                lastPositionMs = positionMs.coerceAtLeast(0L),
            ),
            onReady = onReady,
        )
    }

    fun playFromHistory(record: BookProgressRecord, onReady: () -> Unit = {}) {
        viewModelScope.launch {
            if (record.bookId.startsWith("smb:")) {
                val rest = record.bookId.removePrefix("smb:")
                val colonIdx = rest.indexOf(':')
                val parsedSourceId = if (colonIdx > 0) rest.substring(0, colonIdx) else null
                val parsedRelPath = if (colonIdx > 0) rest.substring(colonIdx + 1) else rest

                val exactLibraryRemote = parsedSourceId?.let { srcId ->
                    libraryStates.value[srcId]?.books?.firstOrNull { it.relativePath == parsedRelPath }
                }
                val exactHomeRemote = if (parsedSourceId == null) {
                    remoteServerBooks.value.firstOrNull { it.relativePath == rest }
                } else {
                    null
                }
                val fallbackRemote = exactLibraryRemote
                    ?: exactHomeRemote
                    ?: remoteServerBooks.value.firstOrNull {
                        PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, record.folderPath) ||
                            PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, parsedRelPath)
                    }
                    ?: libraryStates.value.values.asSequence()
                        .flatMap { it.books.asSequence() }
                        .firstOrNull {
                            PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, record.folderPath) ||
                                PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, parsedRelPath)
                        }

                if (fallbackRemote != null) {
                    playRemoteServerBook(
                        remote = fallbackRemote,
                        overrideChapterIndex = record.lastChapterIndex,
                        overridePositionMs = record.lastPositionMs,
                    )
                    onReady()
                    return@launch
                }

                val managedMatch = managedTasks.value.firstOrNull { task ->
                    val matchesSource = parsedSourceId == null || task.serverId == parsedSourceId
                    matchesSource && (
                        PlaybackProgressMigrationHelper.pathsOverlapOrMatch(task.smbRelativePath, record.folderPath) ||
                            PlaybackProgressMigrationHelper.pathsOverlapOrMatch(task.smbRelativePath, parsedRelPath)
                        )
                }
                if (managedMatch != null) {
                    val res = container.torrentStorageManager.buildRemoteBookForTask(managedMatch.taskUid)
                    if (res.isSuccess) {
                        playRemoteServerBook(
                            remote = res.getOrThrow(),
                            overrideChapterIndex = record.lastChapterIndex,
                            overridePositionMs = record.lastPositionMs,
                        )
                        onReady()
                        return@launch
                    }
                }

                val localFallback = findMatchingLocalBook(record)
                if (localFallback != null) {
                    val chapterIdx = record.lastChapterIndex.coerceIn(0, (localFallback.chapters.size - 1).coerceAtLeast(0))
                    container.playerController.playLocalBook(
                        book = localFallback,
                        startChapter = chapterIdx,
                        startPositionMs = record.lastPositionMs.coerceAtLeast(0L),
                        autoPlay = true,
                    )
                    onReady()
                    return@launch
                }

                showMissingSyncedBookPrompt(record)
                return@launch
            }

            val localMatch = findMatchingLocalBook(record)
            // Если локальная копия содержит нужную главу — запускаем её сразу
            if (localMatch != null && localMatch.chapters.size > record.lastChapterIndex) {
                val chapterIdx = record.lastChapterIndex.coerceIn(0, (localMatch.chapters.size - 1).coerceAtLeast(0))
                val posMs = record.lastPositionMs.coerceAtLeast(0L)
                container.playerController.playLocalBook(
                    book = localMatch,
                    startChapter = chapterIdx,
                    startPositionMs = posMs,
                    autoPlay = true,
                )
                onReady()
                return@launch
            }

            // 1. Автопоиск на подключённом SMB-сервере (Готовые книги / Полки) —
            //    особенно важно, если локально скачана только 1–2 пробные главы, а на сервере вся книга!
            val remoteMatch = findMatchingRemoteBook(record)
            if (remoteMatch != null && (localMatch == null || remoteMatch.files.size > localMatch.chapters.size)) {
                playRemoteServerBook(
                    remote = remoteMatch,
                    overrideChapterIndex = record.lastChapterIndex,
                    overridePositionMs = record.lastPositionMs,
                )
                onReady()
                return@launch
            }

            // Если локальная копия есть, но в ней меньше глав, чем в синхронизированной позиции —
            // не сбрасываем тихо на главу 1 (чтобы не затереть прогресс!), а предлагаем докачать нужную главу.
            if (localMatch != null && record.lastChapterIndex == 0) {
                container.playerController.playLocalBook(
                    book = localMatch,
                    startChapter = 0,
                    startPositionMs = record.lastPositionMs.coerceAtLeast(0L),
                    autoPlay = true,
                )
                onReady()
                return@launch
            }

            // 2. Если книга уже в активных торрентах и нужная глава готова — запускаем сразу
            val topicId = extractTopicIdForHistory(record)
            val activeTorrent = downloads.value.firstOrNull { item ->
                (topicId != null && item.topicId == topicId) ||
                    (record.title.isNotBlank() && item.title.equals(record.title, ignoreCase = true))
            }
            if (activeTorrent != null &&
                (activeTorrent.state == com.rubooks.app.data.model.TorrentStateLabel.COMPLETED ||
                    activeTorrent.audioFiles.getOrNull(record.lastChapterIndex)?.isComplete == true)
            ) {
                playFromTorrent(activeTorrent)
                onReady()
                return@launch
            }

            // 3. Показываем умный диалог докачки именно с нужной главы
            showMissingSyncedBookPrompt(record)
        }
    }

    private suspend fun findMatchingLocalBook(record: BookProgressRecord): LocalBook? {
        if (_localBooks.value.isEmpty()) {
            val snap = container.settingsRepository.getSnapshot()
            _localBooks.value = container.libraryScanner.scanBooks(
                extraFolders = snap.extraLibraryFolders.toList(),
                downloadFolderPath = snap.downloadFolderPath,
            )
        }
        val currentLocal = _localBooks.value
        val topicId = extractTopicIdForHistory(record)
        val normTitle = BookRatingResolver.normalizeToken(record.title)
        val normAuthor = BookRatingResolver.normalizeToken(record.author)
        return currentLocal.firstOrNull {
            it.id == record.bookId ||
                (record.folderPath.isNotBlank() && it.folderPath == record.folderPath) ||
                (topicId != null && it.matchedTopicId == topicId)
        } ?: currentLocal.firstOrNull {
            normTitle.isNotBlank() &&
                BookRatingResolver.normalizeToken(it.title) == normTitle &&
                (normAuthor.isBlank() || BookRatingResolver.normalizeToken(it.author) == normAuthor)
        }
    }

    private fun findMatchingRemoteBook(record: BookProgressRecord): RemoteServerBook? {
        val topicId = extractTopicIdForHistory(record)
        val normTitle = BookRatingResolver.normalizeToken(record.title)
        val normAuthor = BookRatingResolver.normalizeToken(record.author)
        val allRemotes = buildList {
            addAll(remoteServerBooks.value)
            libraryStates.value.values.forEach { addAll(it.books) }
        }
        return allRemotes.firstOrNull { r ->
            (topicId != null && r.matchedTopicId == topicId)
        } ?: allRemotes.firstOrNull { r ->
            val rTitle = r.matchedTitle?.takeIf { it.isNotBlank() } ?: r.name
            val rAuthor = r.matchedAuthor.orEmpty()
            normTitle.isNotBlank() &&
                BookRatingResolver.normalizeToken(rTitle) == normTitle &&
                (normAuthor.isBlank() || rAuthor.isBlank() || BookRatingResolver.normalizeToken(rAuthor) == normAuthor)
        }
    }

    private fun extractTopicIdForHistory(record: BookProgressRecord): String? {
        val id = record.bookId.trim()
        if (id.isNotEmpty() && id.all(Char::isDigit)) return id
        return BookRatingResolver.canonicalTopicId(id)
    }

    private suspend fun resolveCatalogBookForHistory(record: BookProgressRecord): CatalogBook? {
        val topicId = extractTopicIdForHistory(record)
        if (!topicId.isNullOrBlank()) {
            container.catalogRepository.getBookById(topicId)?.let { return it }
        }
        if (record.title.isNotBlank()) {
            val candidates: List<CatalogBook> = runCatching {
                container.catalogRepository.searchBooks(query = record.title, limit = 8).books
            }.getOrDefault(emptyList())
            val normTitle = BookRatingResolver.normalizeToken(record.title)
            val normAuthor = BookRatingResolver.normalizeToken(record.author)
            return candidates.firstOrNull { b ->
                BookRatingResolver.normalizeToken(b.title) == normTitle &&
                    (normAuthor.isBlank() || BookRatingResolver.normalizeToken(b.author) == normAuthor)
            } ?: candidates.firstOrNull()
        }
        return null
    }

    private suspend fun showMissingSyncedBookPrompt(record: BookProgressRecord) {
        val snap = container.settingsRepository.getSnapshot()
        val hasServer = snap.managedServers.isNotEmpty() || snap.smbHost.isNotBlank()
        val catalogBook = resolveCatalogBookForHistory(record)
        _missingSyncedBookPrompt.value = MissingSyncedBookPrompt(
            record = record,
            catalogBook = catalogBook,
            hasServerConfigured = hasServer,
        )
    }

    fun dismissMissingSyncedBookPrompt() {
        _missingSyncedBookPrompt.value = null
    }

    fun downloadSyncedBookFromChapter(
        prompt: MissingSyncedBookPrompt,
        fullBook: Boolean,
        onReady: () -> Unit = {},
    ) {
        val book = prompt.catalogBook ?: return
        _missingSyncedBookPrompt.value = null
        val targetChapter = prompt.record.lastChapterIndex.coerceAtLeast(0)
        val targetPosMs = prompt.record.lastPositionMs.coerceAtLeast(0L)
        viewModelScope.launch {
            val selected = if (fullBook) null else setOf(targetChapter, targetChapter + 1)
            val res = container.torrentEngine.startBookDownload(
                book = book,
                firstChapterOnly = false,
                selectedChaptersOverride = selected,
            )
            if (res.isFailure) {
                _messages.tryEmit(res.exceptionOrNull()?.message ?: "Не удалось запустить загрузку")
                return@launch
            }
            val hash = res.getOrThrow()
            container.userDatabase.savePlaybackProgress(
                bookId = book.topicId,
                title = book.title,
                author = book.author,
                folderPath = "",
                coverPath = null,
                chapterIndex = targetChapter,
                positionMs = targetPosMs,
                totalChapters = prompt.record.totalChapters,
                updatedAtMs = prompt.record.updatedAtMs.coerceAtLeast(System.currentTimeMillis()),
                checkpointSource = "sync",
            )
            val modeMsg = if (fullBook) {
                "Загрузка «${book.title.take(26)}» начата — плеер запустится с главы ${targetChapter + 1}, как только она будет готова"
            } else {
                "Докачиваю главы ${targetChapter + 1}–${targetChapter + 2} «${book.title.take(26)}» — плеер запустится автоматически"
            }
            _messages.tryEmit(modeMsg)
            watchAndAutoPlaySyncedChapter(
                infoHash = hash,
                topicId = book.topicId,
                performer = book.performer,
                targetChapter = targetChapter,
                onReady = onReady,
            )
        }
    }

    fun sendSyncedBookToServer(prompt: MissingSyncedBookPrompt) {
        val book = prompt.catalogBook ?: return
        _missingSyncedBookPrompt.value = null
        viewModelScope.launch {
            val snap = container.settingsRepository.getSnapshot()
            if (snap.managedServers.isNotEmpty()) {
                dispatchBookToManagedServer(book)
            } else {
                sendToHomeWatchFolder(book)
            }
        }
    }

    private fun watchAndAutoPlaySyncedChapter(
        infoHash: String,
        topicId: String,
        performer: String,
        targetChapter: Int,
        onReady: () -> Unit,
    ) {
        pendingSyncedAutoPlayJob?.cancel()
        pendingSyncedAutoPlayJob = viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            downloads.collect { items ->
                if (System.currentTimeMillis() - startedAt > 15 * 60_000L) {
                    pendingSyncedAutoPlayJob?.cancel()
                    return@collect
                }
                val item = items.firstOrNull {
                    it.infoHash.equals(infoHash, ignoreCase = true) || it.topicId == topicId
                } ?: return@collect
                val targetReady = item.state == com.rubooks.app.data.model.TorrentStateLabel.COMPLETED ||
                    item.audioFiles.getOrNull(targetChapter)?.isComplete == true
                if (targetReady) {
                    container.playerController.playOrUpdateFromTorrent(item, performer)
                    onReady()
                    pendingSyncedAutoPlayJob?.cancel()
                }
            }
        }
    }

    private fun isUnmeteredOrDesktopNetwork(): Boolean {
        val os = System.getProperty("os.name").orEmpty()
        if (os.contains("win", ignoreCase = true)) return true
        return runCatching {
            val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager ?: return@runCatching false
            !cm.isActiveNetworkMetered
        }.getOrDefault(false)
    }

    private fun maybeAutoPrefetchLatestSyncedBook(pos: com.rubooks.app.data.sync.SyncedBookPosition) {
        viewModelScope.launch {
            val snap = container.settingsRepository.getSnapshot()
            if (!snap.historySyncEnabled || !snap.historySyncAutoPrefetchLatest) return@launch
            if (!isUnmeteredOrDesktopNetwork()) return@launch
            val topicId = pos.topicId.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return@launch
            if (!autoPrefetchedTopicIdsThisSession.add(topicId)) return@launch

            val record = BookProgressRecord(
                bookId = topicId,
                title = pos.title,
                author = pos.author,
                folderPath = "",
                coverPath = null,
                lastChapterIndex = pos.chapterIndex,
                lastPositionMs = pos.positionMs,
                totalChapters = pos.totalChapters,
                updatedAtMs = pos.updatedAtMs,
            )
            // Если книга уже есть локально, на SMB или уже качается — не трогаем
            if (findMatchingLocalBook(record) != null) return@launch
            if (findMatchingRemoteBook(record) != null) return@launch
            if (downloads.value.any { it.topicId == topicId }) return@launch

            val book = container.catalogRepository.getBookById(topicId) ?: return@launch
            if (book.magnetUrl.isNullOrBlank()) return@launch

            val ch = pos.chapterIndex.coerceAtLeast(0)
            val res = container.torrentEngine.startBookDownload(
                book = book,
                firstChapterOnly = false,
                selectedChaptersOverride = setOf(ch, ch + 1),
            )
            if (res.isSuccess) {
                _messages.tryEmit("Автодокачка по синхронизации: «${book.title.take(26)}» (главы ${ch + 1}–${ch + 2})")
            }
        }
    }

    fun setHistorySyncAutoPrefetchLatest(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setHistorySyncAutoPrefetchLatest(enabled)
        }
    }

    fun markHistorySyncSeen() {
        container.historySyncManager.markRemoteSyncSeen()
    }

    fun deleteHistoryItem(bookId: String) {
        viewModelScope.launch {
            container.userDatabase.deleteProgressByBookId(bookId)
        }
    }

    fun clearHistoryOlderThanDays(days: Int) {
        viewModelScope.launch {
            val cutoffMs = System.currentTimeMillis() - days.coerceAtLeast(1).toLong() * 24L * 60L * 60L * 1000L
            val deleted = container.userDatabase.clearProgressOlderThan(cutoffMs)
            if (deleted > 0) {
                _messages.tryEmit("Удалено записей старше $days дн.: $deleted")
            } else {
                _messages.tryEmit("Нет записей старше $days дн.")
            }
        }
    }

    fun clearHistoryOlderThanMonths(months: Int) {
        viewModelScope.launch {
            val m = months.coerceIn(1, 12)
            val cal = java.util.Calendar.getInstance().apply {
                add(java.util.Calendar.MONTH, -m)
            }
            val deleted = container.userDatabase.clearProgressOlderThan(cal.timeInMillis)
            if (deleted > 0) {
                _messages.tryEmit("Удалено записей старше $m мес.: $deleted")
            } else {
                _messages.tryEmit("Нет записей старше $m мес.")
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            val deleted = container.userDatabase.clearAllProgress()
            if (deleted > 0) {
                _messages.tryEmit("История прослушиваний очищена ($deleted)")
            }
        }
    }

    fun resolveCoverModelForHistory(record: BookProgressRecord): Any? {
        if (!record.bookId.startsWith("smb:") && record.bookId.all(Char::isDigit)) {
            container.catalogRepository.resolveLocalCoverModel(record.bookId)?.let { return it }
        }
        val localMatch = _localBooks.value.firstOrNull {
            it.id == record.bookId || it.folderPath == record.folderPath
        }
        if (localMatch?.coverModel != null) return localMatch.coverModel

        if (record.bookId.startsWith("smb:")) {
            val rest = record.bookId.removePrefix("smb:")
            val colonIdx = rest.indexOf(':')
            val srcId = if (colonIdx > 0) rest.substring(0, colonIdx) else null
            val relPath = if (colonIdx > 0) rest.substring(colonIdx + 1) else rest
            val remote = srcId?.let { id ->
                libraryStates.value[id]?.books?.firstOrNull {
                    PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, relPath) ||
                        PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, record.folderPath)
                }
            } ?: remoteServerBooks.value.firstOrNull {
                PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, rest) ||
                    PlaybackProgressMigrationHelper.pathsOverlapOrMatch(it.relativePath, record.folderPath)
            }
            if (remote != null) {
                remote.matchedTopicId?.let { tId ->
                    container.catalogRepository.resolveLocalCoverModel(tId)?.let { return it }
                }
                remote.coverModel?.let { return it }
                remote.coverRelativePath?.takeIf { it.isNotBlank() }?.let {
                    return com.rubooks.app.data.model.SmbCoverKey(it, remote.sourceId)
                }
            }
            val managedTopic = managedTasks.value.firstOrNull {
                PlaybackProgressMigrationHelper.pathsOverlapOrMatch(record.folderPath, it.smbRelativePath)
            }?.topicId
            if (!managedTopic.isNullOrBlank()) {
                container.catalogRepository.resolveLocalCoverModel(managedTopic)?.let { return it }
            }
        }
        return null
    }

    fun moveTorrentBookToServer(
        item: TorrentDownloadItem,
        uploadLocalFiles: Boolean,
        connectTorrent: Boolean,
        deleteLocal: Boolean,
    ) {
        if (uploadProgressState.value.isRunning) return
        viewModelScope.launch {
            container.playerController.persistCurrentPositionNow()
            val snap = container.settingsRepository.getSnapshot()

            if (!uploadLocalFiles) {
                val savedMagnet = runCatching {
                    container.userDatabase.getSavedTorrents()
                        .firstOrNull { it.infoHash.equals(item.infoHash, ignoreCase = true) }
                        ?.magnetUrl
                }.getOrNull().orEmpty().ifBlank { "magnet:?xt=urn:btih:${item.infoHash}" }
                val catBook = item.topicId?.takeIf { it.isNotBlank() }?.let {
                    container.catalogRepository.getBookById(it)
                } ?: CatalogBook(
                    topicId = item.topicId ?: item.infoHash,
                    title = item.title,
                    author = item.author,
                    category = "",
                    size = "",
                    seeders = item.numSeeds,
                    leechers = item.numPeers,
                    registered = "",
                    magnetUrl = savedMagnet,
                    torrentUrl = null,
                    coverUrl = null,
                )

                val sentOk = if (snap.integrationMode == com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                    val srv = snap.activeManagedServer
                    if (srv == null) {
                        _messages.tryEmit("Не выбран активный торрент-сервер в Настройках")
                        false
                    } else {
                        val res = container.torrentStorageManager.dispatchBook(
                            book = catBook,
                            serverId = srv.id,
                            allowIfAlreadyInLegacy = true,
                        )
                        if (res.isSuccess) {
                            val label = srv.name.ifBlank { srv.host }
                            _messages.tryEmit(
                                if (deleteLocal) "Отправлено на $label (локальные главы удалены)" else "Отправлено на $label",
                            )
                            true
                        } else {
                            _messages.tryEmit("Ошибка отправки на сервер: ${res.exceptionOrNull()?.message ?: "неизвестно"}")
                            false
                        }
                    }
                } else {
                    val res = container.watchFolderExporter.exportToWatchFolder(catBook)
                    if (res.isSuccess) {
                        _messages.tryEmit("Отправлено на ${snap.watchTargetHostLabel()}")
                        true
                    } else {
                        _messages.tryEmit("Ошибка отправки: ${res.exceptionOrNull()?.message ?: "неизвестно"}")
                        false
                    }
                }

                if (sentOk && deleteLocal) {
                    val activeSt = playerState.value
                    val isPlayingThis = activeSt.hasActiveBook && !activeSt.isSmbStream && (
                        activeSt.activeBookId == item.topicId ||
                            activeSt.activeBookId == item.infoHash ||
                            activeSt.title.equals(item.title, ignoreCase = true)
                        )
                    if (isPlayingThis) {
                        container.playerController.persistCurrentPositionNow()
                        container.playerController.stopPlaybackForDelete()
                    }
                    container.torrentEngine.remove(item.infoHash, deleteFiles = true)
                    refreshLibrary()
                }
                return@launch
            }

            // Перенос локально скачанных файлов торрента на сервер по SMB + рехеш
            container.torrentEngine.pause(item.infoHash)
            val chapters = item.readyAudioFiles.mapIndexed { idx, f ->
                LocalChapter(
                    index = idx,
                    title = f.name.substringBeforeLast('.'),
                    filePath = f.absolutePath,
                    sizeBytes = f.sizeBytes,
                )
            }
            if (chapters.isEmpty()) {
                _messages.tryEmit("Нет готовых аудиофайлов для переноса на сервер")
                return@launch
            }
            val localBook = LocalBook(
                id = item.topicId ?: item.infoHash,
                title = item.title,
                author = item.author,
                folderPath = item.savePath,
                coverModel = item.coverModel,
                chapters = chapters,
                matchedTopicId = item.topicId,
            )
            val protectedRoots = buildProtectedRoots(snap)
            val results = container.bookToServerUploader.uploadBooks(
                books = listOf(localBook),
                connectTorrent = connectTorrent,
                deleteFromPhone = deleteLocal,
                protectedRoots = protectedRoots,
                onBeforeDeleteLocal = { uploadedBook, smbBookId, smbFolderPath, smbChapters, resolvedTopicId ->
                    seamlessSwitchActivePlayerToSmb(
                        localBook = uploadedBook,
                        smbBookId = smbBookId,
                        smbFolderPath = smbFolderPath,
                        smbChapters = smbChapters,
                        topicId = resolvedTopicId,
                    )
                },
            )
            val r = results.firstOrNull()
            if (r != null && r.success) {
                if (deleteLocal) {
                    container.torrentEngine.remove(item.infoHash, deleteFiles = true)
                }
                refreshLibrary()
                refreshPlaybackHistory()
                container.homeServerManager.reloadCoversForAllSources()
                refreshActivePlayerCoverAfterUpload(results)
                r.serverId?.let { srvId ->
                    viewModelScope.launch { container.torrentStorageManager.syncTasks(srvId) }
                }
                r.smbShareUnc?.takeIf { it.isNotBlank() }?.let { unc ->
                    viewModelScope.launch { container.homeServerManager.refreshMatchingSourcesAfterUpload(setOf(unc)) }
                }
                val extras = buildList {
                    if (r.torrentConnected) add("раздача подключена")
                    if (deleteLocal) add("с телефона удалено")
                }.joinToString(", ")
                val suffix = if (extras.isNotEmpty()) " ($extras)" else ""
                _messages.tryEmit("Перенесено на ${r.targetLabel}$suffix")
            } else {
                _messages.tryEmit("Ошибка переноса: ${r?.errorMessage ?: "неизвестно"}")
            }
        }
    }

    private suspend fun seamlessSwitchActivePlayerToSmb(
        localBook: LocalBook,
        smbBookId: String,
        smbFolderPath: String,
        smbChapters: List<LocalChapter>,
        topicId: String?,
    ) {
        if (smbChapters.isEmpty()) return
        val st = playerState.value
        if (!st.hasActiveBook || st.isSmbStream) return
        val activeId = st.activeBookId.orEmpty()
        val matches = activeId == localBook.id ||
            (!topicId.isNullOrBlank() && activeId == topicId) ||
            (!localBook.matchedTopicId.isNullOrBlank() && activeId == localBook.matchedTopicId) ||
            (st.title.isNotBlank() && st.title.equals(localBook.title, ignoreCase = true) &&
                (st.author.isBlank() || localBook.author.isBlank() || st.author.equals(localBook.author, ignoreCase = true)))
        if (!matches) return

        val wasPlaying = st.isPlaying
        val curChapter = st.currentChapterIndex.coerceIn(0, smbChapters.lastIndex)
        val curPosMs = st.positionMs.coerceAtLeast(0L)
        val curSpeed = st.playbackSpeed

        val smbLocalBook = LocalBook(
            id = smbBookId,
            title = st.title.ifBlank { localBook.title },
            author = st.author.ifBlank { localBook.author },
            performer = st.performer.ifBlank { localBook.performer },
            folderPath = smbFolderPath,
            coverModel = st.coverModel ?: localBook.coverModel,
            chapters = smbChapters,
            lastChapterIndex = curChapter,
            lastPositionMs = curPosMs,
            isIncompleteTorrent = false,
            matchedTopicId = topicId ?: localBook.matchedTopicId,
        )

        withContext(Dispatchers.Main) {
            container.playerController.playLocalBook(
                book = smbLocalBook,
                startChapter = curChapter,
                startPositionMs = curPosMs,
                autoPlay = wasPlaying,
            )
            if (kotlin.math.abs(curSpeed - 1.0f) >= 0.05f) {
                container.playerController.setPlaybackSpeed(curSpeed)
            }
        }
        container.userDatabase.savePlaybackProgress(
            bookId = smbBookId,
            title = smbLocalBook.title,
            author = smbLocalBook.author,
            folderPath = smbFolderPath,
            coverPath = null,
            chapterIndex = curChapter,
            positionMs = curPosMs,
            totalChapters = smbChapters.size,
        )
        container.historySyncManager.scheduleAutoPush()
        // Даём ОС 150 мс на освобождение файлового дескриптора старого локального файла перед удалением
        delay(150L)
    }

    fun uploadLocalBooksToServer(
        books: List<LocalBook>,
        connectTorrent: Boolean,
        deleteFromPhone: Boolean,
    ) {
        if (books.isEmpty() || uploadProgressState.value.isRunning) return
        viewModelScope.launch {
            container.playerController.persistCurrentPositionNow()
            val snap = container.settingsRepository.getSnapshot()
            val protectedRoots = buildProtectedRoots(snap)
            val results = container.bookToServerUploader.uploadBooks(
                books = books,
                connectTorrent = connectTorrent,
                deleteFromPhone = deleteFromPhone,
                protectedRoots = protectedRoots,
                onBeforeDeleteLocal = { uploadedBook, smbBookId, smbFolderPath, smbChapters, resolvedTopicId ->
                    seamlessSwitchActivePlayerToSmb(
                        localBook = uploadedBook,
                        smbBookId = smbBookId,
                        smbFolderPath = smbFolderPath,
                        smbChapters = smbChapters,
                        topicId = resolvedTopicId,
                    )
                },
            )
            refreshLibrary()
            refreshPlaybackHistory()
            container.homeServerManager.reloadCoversForAllSources()
            refreshActivePlayerCoverAfterUpload(results)
            val uploadedServerIds = results.mapNotNull { it.serverId }.toSet()
            val uploadedUncs = results.mapNotNull { it.smbShareUnc?.takeIf(String::isNotBlank) }.toSet()
            val hasCheckingOrQueued = results.any {
                it.success && it.torrentConnected && (
                    it.taskStatus == com.rubooks.app.data.torrents.ManagedTaskStatus.DOWNLOADING ||
                        it.taskStatus == com.rubooks.app.data.torrents.ManagedTaskStatus.QUEUED
                    )
            }
            viewModelScope.launch {
                uploadedServerIds.forEach { srvId ->
                    container.torrentStorageManager.syncTasks(srvId)
                }
                if (uploadedUncs.isNotEmpty() || results.any { it.success }) {
                    container.homeServerManager.refreshMatchingSourcesAfterUpload(uploadedUncs)
                }
                if (hasCheckingOrQueued && uploadedServerIds.isNotEmpty()) {
                    delay(2_500L)
                    uploadedServerIds.forEach { srvId ->
                        container.torrentStorageManager.syncTasks(srvId)
                    }
                    delay(4_500L)
                    uploadedServerIds.forEach { srvId ->
                        container.torrentStorageManager.syncTasks(srvId)
                    }
                }
            }
            val summaryMsg = if (results.size == 1) {
                val r = results.first()
                if (r.success) {
                    val extras = buildList {
                        if (r.torrentConnected) add("раздача подключена")
                        if (r.deletedFromPhone) add("с телефона удалено")
                        if (!r.errorMessage.isNullOrBlank()) add("заметка: ${r.errorMessage}")
                    }.joinToString(", ")
                    val suffix = if (extras.isNotEmpty()) " ($extras)" else ""
                    "Перенесено на ${r.targetLabel}$suffix"
                } else {
                    "Ошибка переноса: ${r.errorMessage}"
                }
            } else {
                val ok = results.count { it.success }
                val fail = results.size - ok
                if (fail == 0) {
                    "Перенесено книг на сервер: $ok"
                } else {
                    "Перенесено: $ok, с ошибкой: $fail (${results.firstOrNull { !it.success }?.errorMessage.orEmpty()})"
                }
            }

            val pendingDeletes = if (deleteFromPhone) {
                results.mapNotNull { it.pendingDeleteTarget }
            } else {
                emptyList()
            }
            if (pendingDeletes.isNotEmpty()) {
                val promptSent = requestMediaStoreDelete(
                    targets = pendingDeletes,
                    successPrefixMessage = summaryMsg,
                )
                if (!promptSent) {
                    _messages.tryEmit(
                        "$summaryMsg, но Android запретил удаление с телефона — выдайте «Доступ ко всем файлам» в Настройках",
                    )
                } else {
                    _messages.tryEmit(summaryMsg)
                }
            } else {
                _messages.tryEmit(summaryMsg)
            }
        }
    }

    private suspend fun refreshActivePlayerCoverAfterUpload(
        results: List<com.rubooks.app.data.torrents.BookUploadItemResult>,
    ) {
        val activeId = container.playerController.state.value.activeBookId ?: return
        for (item in results) {
            if (!item.success) continue
            val keys = buildSet {
                item.localBookId?.let(::add)
                item.localFolderPath?.let(::add)
                item.topicId?.let(::add)
            }
            if (activeId !in keys && item.localFolderPath == null) continue
            val tId = item.topicId?.takeIf { it.isNotBlank() }
            val catBook = tId?.let { runCatching { container.catalogRepository.getBookById(it) }.getOrNull() }
            val dbCover = tId?.let { runCatching { container.catalogRepository.resolveLocalCoverModel(it) }.getOrNull() }
            val resolvedCover = dbCover ?: catBook?.coverModel
            if (resolvedCover != null) {
                container.playerController.updateActiveBookCoverIfMatches(
                    matchingIdsOrPaths = keys,
                    topicId = tId,
                    coverModel = resolvedCover,
                    author = catBook?.author.orEmpty(),
                    performer = catBook?.performer.orEmpty(),
                )
            }
        }
    }

    fun onMediaDeleteResult(granted: Boolean, prompt: MediaDeletePrompt) {
        viewModelScope.launch {
            if (!granted) {
                _messages.tryEmit("Удаление с телефона отменено (книги остались на устройстве)")
                return@launch
            }
            val snap = container.settingsRepository.getSnapshot()
            val deletedCount = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                val protectedRoots = buildProtectedRoots(snap)
                var count = 0
                for (target in prompt.targets) {
                    target.files.forEach { file ->
                        StorageAccessHelper.deleteFileRobust(app, file)
                    }
                    val localDir = File(target.folderPath)
                    val localCanon = runCatching { localDir.canonicalPath }.getOrDefault(localDir.absolutePath)
                    if (localDir.exists() && localCanon !in protectedRoots) {
                        StorageAccessHelper.cleanupBookDirIfEmptyOfAudio(app, localDir, protectedRoots)
                    }
                    if (!target.savedMatchSavePath.isNullOrBlank()) {
                        val savedDir = File(target.savedMatchSavePath)
                        val savedCanon = runCatching { savedDir.canonicalPath }.getOrDefault(savedDir.absolutePath)
                        if (savedDir.exists() && savedCanon !in protectedRoots && savedDir.absolutePath != localDir.absolutePath) {
                            StorageAccessHelper.cleanupBookDirIfEmptyOfAudio(app, savedDir, protectedRoots)
                        }
                    }
                    if (target.files.none { it.exists() }) {
                        container.userDatabase.onLocalBookDeleted(target.bookId, target.folderPath)
                        count++
                    }
                }
                count
            }
            container.torrentStorageManager.reloadTasksFromDb()
            refreshLibrary()
            container.homeServerManager.reloadTrackedFromDb()
            if (deletedCount > 0) {
                _messages.tryEmit("Удалено книг с телефона: $deletedCount")
            } else {
                _messages.tryEmit("Не удалось удалить часть файлов с телефона — выдайте «Доступ ко всем файлам» в Настройках")
            }
        }
    }

    private suspend fun requestMediaStoreDelete(
        targets: List<PendingLocalDeleteTarget>,
        successPrefixMessage: String? = null,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || targets.isEmpty()) return false
        val app = getApplication<Application>()
        val uris = withContext(Dispatchers.IO) {
            StorageAccessHelper.collectMediaStoreUrisForFiles(app, targets.flatMap { it.files })
        }
        if (uris.isEmpty()) return false
        val pi = runCatching {
            MediaStore.createDeleteRequest(app.contentResolver, uris)
        }.getOrNull() ?: return false
        _mediaDeletePrompts.tryEmit(
            MediaDeletePrompt(
                intentSender = pi.intentSender,
                targets = targets,
                successPrefixMessage = successPrefixMessage,
            ),
        )
        return true
    }

    fun captureBookCoverIfMissing(topicId: String) {
        val cleanId = topicId.trim()
        if (cleanId.isEmpty()) return
        if (container.catalogRepository.hasCoversDbEntry(cleanId)) return
        if (!capturedCoverAttempts.add(cleanId)) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                var rawBytes: ByteArray? = null

                // 1. Try local copy if available
                val localMatch = _localBooks.value.firstOrNull {
                    it.matchedTopicId == cleanId || it.id == cleanId
                }
                if (localMatch != null) {
                    val localCover = com.rubooks.app.data.library.EmbeddedCoverExtractor.resolveLocalOrEmbeddedCover(
                        context = getApplication(),
                        bookDir = localMatch.folderPath.takeIf { it.isNotBlank() }?.let(::File),
                        firstAudioPath = localMatch.chapters.firstOrNull()?.filePath,
                        bookKey = cleanId,
                    )
                    if (localCover != null && localCover.exists() && localCover.length() > 0L) {
                        rawBytes = runCatching { localCover.readBytes() }.getOrNull()
                    }
                }

                // 2. Try managed server SMB folder (Synology / qBittorrent)
                if (rawBytes == null) {
                    val activeTask = managedTasks.value.firstOrNull {
                        it.topicId == cleanId &&
                            it.isDispatched &&
                            (
                                it.status == com.rubooks.app.data.torrents.ManagedTaskStatus.COMPLETED ||
                                    it.status == com.rubooks.app.data.torrents.ManagedTaskStatus.SEEDING
                                )
                    }
                    if (activeTask != null) {
                        val profile = settings.value.managedServers.firstOrNull { it.id == activeTask.serverId }
                        val smbCfg = profile?.let { container.settingsRepository.resolveManagedServerSmbConfig(it) }
                        if (profile != null && smbCfg != null) {
                            val bookSubPath = activeTask.smbRelativePath.ifBlank {
                                com.rubooks.app.data.torrents.TorrentStorageManager.computeSmbBookRelativePath(
                                    profile = profile,
                                    targetSavePath = activeTask.targetSavePath,
                                    contentPath = activeTask.contentPath,
                                    renderedRelative = activeTask.relativePath,
                                )
                            }.trim('\\', '/')
                            val baseSub = smbCfg.subPath.trim('\\', '/').replace('/', '\\')
                            val fullRel = listOf(baseSub, bookSubPath).filter { it.isNotEmpty() }.joinToString("\\")
                            val coverRel = container.smbWatchClient.findCoverInRemoteFolder(smbCfg, fullRel)
                            if (!coverRel.isNullOrBlank()) {
                                rawBytes = container.smbWatchClient.readSmallFileBytes(smbCfg, coverRel)
                            }
                        }
                    }
                }

                // 3. Try legacy SMB Watch Folder / remoteServerBooks
                if (rawBytes == null) {
                    val remoteBook = remoteServerBooks.value.firstOrNull { it.matchedTopicId == cleanId }
                    val homeTracked = homeTrackedBooks.value.firstOrNull { it.topicId == cleanId }
                    val folderRel = remoteBook?.relativePath ?: homeTracked?.remotePath
                    val cfg = settings.value.toCompletedSmbConfig()
                    if (cfg != null && !folderRel.isNullOrBlank()) {
                        val coverRel = remoteBook?.coverRelativePath
                            ?: container.smbWatchClient.findCoverInRemoteFolder(cfg, folderRel)
                        if (!coverRel.isNullOrBlank()) {
                            rawBytes = container.smbWatchClient.readSmallFileBytes(cfg, coverRel)
                        }
                    }
                }

                val bytes = rawBytes
                if (bytes != null && bytes.isNotEmpty()) {
                    saveCapturedCoverToDb(cleanId, bytes)
                } else {
                    // Allow retry later if book finishes downloading or SMB reconnects
                    capturedCoverAttempts.remove(cleanId)
                }
            } catch (_: Throwable) {
                capturedCoverAttempts.remove(cleanId)
            }
        }
    }

    private suspend fun handleResolvedPlayerCover(localBook: LocalBook, topicId: String?, coverModel: Any) {
        val cleanId = topicId?.trim().orEmpty()
        val currentLocal = _localBooks.value
        if (currentLocal.any { (it.id == localBook.id || it.folderPath == localBook.folderPath) && it.coverModel == null }) {
            _localBooks.value = currentLocal.map { b ->
                if ((b.id == localBook.id || b.folderPath == localBook.folderPath) && b.coverModel == null) {
                    b.copy(coverModel = coverModel, matchedTopicId = b.matchedTopicId ?: topicId)
                } else {
                    b
                }
            }
        }
        if (cleanId.isEmpty()) return
        if (container.catalogRepository.hasCoversDbEntry(cleanId)) return

        val rawBytes: ByteArray? = when (coverModel) {
            is File -> if (coverModel.exists() && coverModel.length() > 0L) {
                runCatching { coverModel.readBytes() }.getOrNull()
            } else {
                null
            }
            is com.rubooks.app.data.model.SmbCoverKey -> {
                val cfg = container.settingsRepository.resolveSmbConfigBySourceId(coverModel.sourceId)
                if (cfg != null) {
                    container.smbWatchClient.readSmallFileBytes(cfg, coverModel.relativePath)
                } else {
                    null
                }
            }
            else -> null
        }
        if (rawBytes != null && rawBytes.isNotEmpty()) {
            saveCapturedCoverToDb(cleanId, rawBytes)
        }
    }

    private suspend fun saveCapturedCoverToDb(topicId: String, rawBytes: ByteArray) {
        val inserted = container.catalogRepository.upsertCoverToCoversDb(topicId, rawBytes)
        if (!inserted) return
        val curSelected = _selectedBook.value
        if (curSelected != null && curSelected.topicId == topicId) {
            _selectedBook.value = curSelected.copy(localCoverFile = null, hasCoversDbEntry = true)
        }
        val curList = _catalogBooks.value
        if (curList.any { it.topicId == topicId }) {
            _catalogBooks.value = curList.map { b ->
                if (b.topicId == topicId) b.copy(localCoverFile = null, hasCoversDbEntry = true) else b
            }
        }
        _catalogStats.value = container.catalogRepository.getStats()
        container.homeServerManager.reloadCoversForAllSources()
        container.catalogRepository.resolveLocalCoverModel(topicId)?.let { liveCover ->
            container.playerController.updateActiveBookCoverIfMatches(
                matchingIdsOrPaths = setOf(topicId),
                topicId = topicId,
                coverModel = liveCover,
            )
        }
    }

    private fun extractPerformerHint(folderName: String): String {
        val bracket = Regex("\\[([^\\]]+)]").find(folderName)?.groupValues?.get(1) ?: return ""
        val firstPart = bracket.split(',').firstOrNull()?.trim().orEmpty()
        return if (firstPart.length in 3..45 && !firstPart.all { it.isDigit() }) firstPart else ""
    }

    fun removeTrackedHomeBook(topicId: String) {
        viewModelScope.launch { container.homeServerManager.removeTrackedBook(topicId) }
    }

    fun pauseTorrent(hash: String) = container.torrentEngine.pause(hash)
    fun resumeTorrent(hash: String) = container.torrentEngine.resume(hash)
    fun resumeFullTorrent(hash: String) = container.torrentEngine.resumeFullDownload(hash)
    fun updateTorrentSelectedChapters(hash: String, selectedIndices: Set<Int>?) =
        container.torrentEngine.updateSelectedChapters(hash, selectedIndices)
    fun ensureTorrentManifest(hash: String) {
        viewModelScope.launch {
            container.torrentEngine.ensureTorrentManifest(hash)
        }
    }
    fun deleteTorrent(hash: String, deleteFiles: Boolean = true) {
        container.torrentEngine.remove(hash, deleteFiles = deleteFiles)
        viewModelScope.launch {
            delay(400L)
            refreshLibrary()
        }
    }

    fun playFromTorrent(item: TorrentDownloadItem) {
        if (!item.firstAudioReady) {
            _messages.tryEmit("Подождите завершения первого аудиофайла")
            return
        }
        viewModelScope.launch {
            val performer = item.topicId?.let { container.catalogRepository.getBookById(it)?.performer }.orEmpty()
            container.playerController.playOrUpdateFromTorrent(item, performer)
        }
    }

    private suspend fun scanLibraryAndUpdateState() {
        libraryRefreshMutex.withLock {
            _isLibraryLoading.value = true
            _libraryLoadingStage.value = "Сканирование локальных книг и сопоставление с базой…"
            _libraryScanProgress.value = null
            try {
                val snap = container.settingsRepository.getSnapshot()
                val scanned = container.libraryScanner.scanBooks(
                    extraFolders = snap.extraLibraryFolders.toList(),
                    downloadFolderPath = snap.downloadFolderPath,
                    matchWithCatalog = true,
                    onProgress = { cur, total ->
                        if (total > 0) _libraryScanProgress.value = cur to total
                    },
                )
                _localBooks.value = scanned
                container.playerController.refreshActiveBookFromLibrary(scanned)
            } finally {
                _libraryScanProgress.value = null
                _libraryLoadingStage.value = null
                _isLibraryLoading.value = false
            }
        }
    }

    fun refreshLibrary() {
        viewModelScope.launch {
            scanLibraryAndUpdateState()
        }
    }

    fun playLocalBook(book: LocalBook, chapterIndex: Int = book.lastChapterIndex, autoPlay: Boolean = false) {
        val pos = if (chapterIndex == book.lastChapterIndex) book.lastPositionMs else 0L
        container.playerController.playLocalBook(book, chapterIndex, pos, autoPlay = autoPlay)
    }

    fun togglePlayPause() = container.playerController.togglePlayPause()
    fun seekTo(ms: Long) = container.playerController.seekTo(ms)
    fun seekRelative(deltaMs: Long) = container.playerController.seekRelative(deltaMs)
    fun selectChapter(idx: Int) = container.playerController.selectChapter(idx)

    fun setPlaybackSpeed(speed: Float) {
        container.playerController.setPlaybackSpeed(speed)
        viewModelScope.launch { container.settingsRepository.setPlaybackSpeed(speed) }
    }

    fun cyclePlaybackSpeed() {
        val speed = container.playerController.cyclePlaybackSpeed()
        viewModelScope.launch { container.settingsRepository.setPlaybackSpeed(speed) }
    }

    fun setSleepTimerMinutes(minutes: Int) = container.playerController.setSleepTimerMinutes(minutes)
    fun setSleepEndOfChapter(enabled: Boolean) = container.playerController.setSleepEndOfChapter(enabled)
    fun setVolumePercent(percent: Int) = container.playerController.setVolumePercent(percent)
    fun refreshPlayerVolume() = container.playerController.refreshVolume()

    fun importCatalogDb(uri: Uri) {
        viewModelScope.launch {
            _messages.tryEmit("Импортирую базу данных...")
            val res = container.catalogRepository.importDatabaseFromUri(uri)
            if (res.isSuccess) {
                _catalogStats.value = res.getOrThrow()
                refreshCatalogLinkedUi()
                _messages.tryEmit("База импортирована: ${res.getOrThrow().totalBooks} книг")
            } else {
                _messages.tryEmit("Ошибка импорта: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    private suspend fun applyCoversDbChange(stats: CatalogStats, qualityOverride: CoversQualityPreset? = null) {
        _catalogStats.value = stats
        container.settingsRepository.setShowCovers(true)
        val detectedQuality = qualityOverride ?: when {
            stats.coversMaxPx >= 360 -> CoversQualityPreset.HIGH_RES
            stats.coversDbCount > 0 -> CoversQualityPreset.STANDARD
            else -> null
        }
        if (detectedQuality != null) {
            container.catalogRepository.setPreferredCoversQuality(detectedQuality)
            container.settingsRepository.setPreferredCoversQuality(detectedQuality)
        }
        container.imageLoader.memoryCache?.clear()
        refreshCatalogLinkedUi()
    }

    fun importCoversDb(uri: Uri) {
        viewModelScope.launch {
            _messages.tryEmit("Импортирую обложки...")
            val res = container.catalogRepository.importCoversDbFromUri(uri)
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                applyCoversDbChange(stats)
                val resTag = if (stats.coversMaxPx > 0) " (${stats.coversMaxPx} px)" else ""
                _messages.tryEmit("Обложки подключены: ${stats.coversDbCount} шт.$resTag")
            } else {
                _messages.tryEmit("Ошибка импорта обложек: ${res.exceptionOrNull()?.message}")
            }
        }
    }

    fun setShowCovers(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setShowCovers(enabled) }
    }

    fun setNetworkCoverBypass(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setNetworkCoverBypass(enabled)
            container.imageLoader.memoryCache?.clear()
            container.imageLoader.diskCache?.clear()
            refreshCatalogLinkedUi()
        }
    }

    fun setPreferredCoversQuality(preset: CoversQualityPreset) {
        viewModelScope.launch {
            container.settingsRepository.setPreferredCoversQuality(preset)
            container.catalogRepository.setPreferredCoversQuality(preset)
            container.catalogRepository.reload()
            _catalogStats.value = container.catalogRepository.getStats()
            container.imageLoader.memoryCache?.clear()
            refreshCatalogLinkedUi()
        }
    }

    fun deleteCoversDb() {
        viewModelScope.launch {
            _catalogStats.value = container.catalogRepository.deleteCoversDb()
            container.imageLoader.memoryCache?.clear()
            refreshCatalogLinkedUi()
            _messages.tryEmit("Локальная база обложек удалена")
        }
    }

    fun checkCatalogReleaseUpdate(isAutomatic: Boolean = false) {
        if (_catalogDownloadState.value.isCheckingUpdate || _catalogDownloadState.value.isDownloading) return
        viewModelScope.launch {
            _catalogDownloadState.value = _catalogDownloadState.value.copy(
                isCheckingUpdate = true,
                errorMessage = null,
                statusMessage = "Проверяю обновления (UPDATES)...",
            )
            val currentStats = _catalogStats.value
            val snap = settings.value
            val res = container.catalogUpdater.fetchLatestDatabaseRelease(currentStats, snap.catalogMirrorMode)
            if (res.isSuccess) {
                val rel = res.getOrThrow()
                container.settingsRepository.setLastCatalogUpdateCheckMs(System.currentTimeMillis())
                val hasDb = currentStats.dbPath != null
                val hasFullBaseUpdate = rel.isNewerBaseThan(currentStats)
                val hasIncrementalUpdates = hasDb && !hasFullBaseUpdate && rel.hasPendingPatches
                val hasCoversUpdate = rel.isNewerCoversThan(currentStats, snap.preferredCoversQuality)
                val msg = when {
                    hasFullBaseUpdate && hasDb ->
                        "Доступна обновлённая база книг (${rel.tagName})"
                    hasIncrementalUpdates -> {
                        val ids = rel.pendingPatches.joinToString(", ") { it.entry.id }
                        val booksPart = if (rel.pendingTopicsCount > 0) " (+${rel.pendingTopicsCount} кн.)" else ""
                        "Доступно обновление (UPDATES): $ids$booksPart"
                    }
                    hasFullBaseUpdate -> "Доступна полная база (${rel.tagName})"
                    hasCoversUpdate && currentStats.coversDbCount in 1..999 ->
                        "Неполная база обложек (${currentStats.coversDbCount} шт.) — обновите обложки (${rel.tagName})"
                    hasCoversUpdate && currentStats.coversDbCount > 0 ->
                        "Доступна обновлённая база обложек (${rel.tagName})"
                    hasCoversUpdate -> "Доступны обложки (${rel.tagName})"
                    else -> {
                        val label = currentStats.baseEpoch.ifBlank { rel.tagName }
                        "Установлена актуальная база ($label)"
                    }
                }
                _catalogDownloadState.value = _catalogDownloadState.value.copy(
                    isCheckingUpdate = false,
                    availableRelease = rel,
                    hasCatalogUpdate = hasFullBaseUpdate,
                    hasCoversUpdate = hasCoversUpdate,
                    hasIncrementalUpdates = hasIncrementalUpdates,
                    statusMessage = msg,
                )
                if (isAutomatic && hasIncrementalUpdates && snap.catalogAutoApplyUpdates) {
                    applyIncrementalCatalogUpdates()
                }
            } else {
                _catalogDownloadState.value = _catalogDownloadState.value.copy(
                    isCheckingUpdate = false,
                    errorMessage = if (isAutomatic) null else (res.exceptionOrNull()?.message ?: "Не удалось проверить GitHub"),
                    statusMessage = if (isAutomatic) null else _catalogDownloadState.value.statusMessage,
                )
            }
        }
    }

    /**
     * Универсальное 1-кнопочное обновление всех баз (книги BASE + обложки + патчи UPDATES)
     * из активного источника (локальная SMB-шара releases либо GitHub / Hugging Face).
     */
    fun syncAllDatabasesOneClick() {
        if (_catalogDownloadState.value.isDownloading || _catalogDownloadState.value.isCheckingUpdate) return
        viewModelScope.launch {
            val snap = settings.value
            val preferredQuality = snap.preferredCoversQuality
            val initialStats = _catalogStats.value
            _catalogDownloadState.value = CatalogDownloadState(
                isDownloading = true,
                stageLabel = "Проверка баз книг и обложек...",
                availableRelease = _catalogDownloadState.value.availableRelease,
            )

            val rel = container.catalogUpdater.fetchLatestDatabaseRelease(initialStats, snap.catalogMirrorMode)
                .getOrElse { err ->
                    _catalogDownloadState.value = CatalogDownloadState(
                        errorMessage = err.message ?: "Не удалось подключиться к источнику обновлений",
                    )
                    return@launch
                }

            container.settingsRepository.setLastCatalogUpdateCheckMs(System.currentTimeMillis())

            val wantCovers = snap.showCovers || initialStats.coversDbCount > 0 || initialStats.dbPath == null
            val needBaseCatalog = rel.isNewerBaseThan(initialStats)
            val needFullCovers = wantCovers && rel.isNewerCoversThan(initialStats, preferredQuality)
            val needPatches = !needBaseCatalog && initialStats.dbPath != null && rel.hasPendingPatches

            if (!needBaseCatalog && !needFullCovers && !needPatches) {
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    hasCatalogUpdate = false,
                    hasCoversUpdate = false,
                    hasIncrementalUpdates = false,
                    statusMessage = "Все базы и обложки уже актуальны (${initialStats.totalBooks} книг • ${initialStats.coversDbCount} обложек)",
                )
                _messages.tryEmit("Все базы и обложки уже актуальны")
                return@launch
            }

            val completedParts = mutableListOf<String>()
            var latestStats = initialStats

            try {
                if (needBaseCatalog) {
                    val installRes = container.catalogUpdater.downloadAndInstallCatalog(
                        release = rel,
                        includeCovers = needFullCovers,
                        coversQuality = preferredQuality,
                    ) { stage, dl, total, speed ->
                        _catalogDownloadState.value = CatalogDownloadState(
                            isDownloading = true,
                            stageLabel = stage,
                            downloadedBytes = dl,
                            totalBytes = total,
                            speedBytesPerSec = speed,
                            availableRelease = rel,
                        )
                    }
                    latestStats = installRes.getOrThrow()
                    container.settingsRepository.setCatalogReleaseTag(rel.tagName)
                    completedParts += if (needFullCovers) "база + обложки" else "база книг"

                    // Re-evaluate pending patches on top of the freshly installed BASE
                    val postBaseRel = container.catalogUpdater.fetchLatestDatabaseRelease(latestStats, snap.catalogMirrorMode)
                        .getOrDefault(rel.copy(pendingPatches = emptyList()))
                    if (postBaseRel.hasPendingPatches) {
                        val includeCov = latestStats.coversDbCount > 0
                        latestStats = container.catalogUpdater.downloadAndApplyIncrementalUpdates(
                            release = postBaseRel,
                            includeCovers = includeCov,
                            coversQuality = preferredQuality,
                        ) { stage, dl, total, speed ->
                            _catalogDownloadState.value = CatalogDownloadState(
                                isDownloading = true,
                                stageLabel = stage,
                                downloadedBytes = dl,
                                totalBytes = total,
                                speedBytesPerSec = speed,
                                availableRelease = postBaseRel,
                            )
                        }.getOrThrow()
                        completedParts += "патчи (${postBaseRel.pendingPatches.joinToString(", ") { it.entry.id }})"
                    }
                } else {
                    if (needFullCovers) {
                        latestStats = container.catalogUpdater.downloadAndInstallCoversOnly(
                            release = rel,
                            coversQuality = preferredQuality,
                        ) { stage, dl, total, speed ->
                            _catalogDownloadState.value = CatalogDownloadState(
                                isDownloading = true,
                                stageLabel = stage,
                                downloadedBytes = dl,
                                totalBytes = total,
                                speedBytesPerSec = speed,
                                availableRelease = rel,
                            )
                        }.getOrThrow()
                        completedParts += "обложки"
                    }
                    if (needPatches) {
                        val includeCov = latestStats.coversDbCount > 0
                        latestStats = container.catalogUpdater.downloadAndApplyIncrementalUpdates(
                            release = rel,
                            includeCovers = includeCov,
                            coversQuality = preferredQuality,
                        ) { stage, dl, total, speed ->
                            _catalogDownloadState.value = CatalogDownloadState(
                                isDownloading = true,
                                stageLabel = stage,
                                downloadedBytes = dl,
                                totalBytes = total,
                                speedBytesPerSec = speed,
                                availableRelease = rel,
                            )
                        }.getOrThrow()
                        completedParts += "патчи (${rel.pendingPatches.joinToString(", ") { it.entry.id }})"
                    }
                }

                if (needFullCovers || latestStats.coversDbCount > 0) {
                    applyCoversDbChange(latestStats, if (needFullCovers) preferredQuality else null)
                } else {
                    _catalogStats.value = latestStats
                    refreshCatalogLinkedUi()
                }
                if (needPatches) {
                    evaluateMergedCatalogAlerts(latestStats.totalBooks)
                }

                val summaryWhat = completedParts.joinToString(" + ")
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel.copy(pendingPatches = emptyList()),
                    hasCatalogUpdate = false,
                    hasCoversUpdate = false,
                    hasIncrementalUpdates = false,
                    statusMessage = "Обновлено ($summaryWhat) • книг: ${latestStats.totalBooks}, обложек: ${latestStats.coversDbCount}",
                )
                _messages.tryEmit("Обновлено ($summaryWhat): ${latestStats.totalBooks} книг")
            } catch (err: Exception) {
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    errorMessage = err.message ?: "Ошибка обновления баз",
                )
            }
        }
    }

    fun applyIncrementalCatalogUpdates() {
        if (_catalogDownloadState.value.isDownloading) return
        viewModelScope.launch {
            val snap = settings.value
            val currentStats = _catalogStats.value
            _catalogDownloadState.value = _catalogDownloadState.value.copy(
                isDownloading = true,
                stageLabel = "Поиск обновлений каталога на GitHub...",
                errorMessage = null,
            )
            val rel = _catalogDownloadState.value.availableRelease?.takeIf { it.hasPendingPatches }
                ?: container.catalogUpdater.fetchLatestDatabaseRelease(currentStats, snap.catalogMirrorMode).getOrElse { err ->
                    _catalogDownloadState.value = _catalogDownloadState.value.copy(
                        isDownloading = false,
                        errorMessage = err.message ?: "Не удалось получить обновления с GitHub",
                    )
                    return@launch
                }

            if (!rel.hasPendingPatches) {
                _catalogDownloadState.value = _catalogDownloadState.value.copy(
                    isDownloading = false,
                    availableRelease = rel,
                    hasIncrementalUpdates = false,
                    statusMessage = "Все актуальные обновления уже установлены",
                )
                return@launch
            }

            val includeCovers = currentStats.coversDbCount > 0
            val res = container.catalogUpdater.downloadAndApplyIncrementalUpdates(
                release = rel,
                includeCovers = includeCovers,
                coversQuality = snap.preferredCoversQuality,
            ) { stage, dl, total, speed ->
                _catalogDownloadState.value = CatalogDownloadState(
                    isDownloading = true,
                    stageLabel = stage,
                    downloadedBytes = dl,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    availableRelease = rel,
                )
            }
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                if (includeCovers) {
                    container.settingsRepository.setShowCovers(true)
                }
                _catalogStats.value = stats
                container.imageLoader.memoryCache?.clear()
                refreshCatalogLinkedUi()
                evaluateMergedCatalogAlerts(stats.totalBooks)
                val appliedLabel = rel.pendingPatches.joinToString(", ") { it.entry.id }
                val hasIncompleteCovers = stats.coversDbCount in 1..999
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel.copy(pendingPatches = emptyList()),
                    hasCatalogUpdate = false,
                    hasCoversUpdate = hasIncompleteCovers && rel.hasAnyCovers,
                    hasIncrementalUpdates = false,
                    statusMessage = "Установлено обновление $appliedLabel • всего книг: ${stats.totalBooks}",
                )
                _messages.tryEmit("База обновлена ($appliedLabel): ${stats.totalBooks} книг")
            } else {
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    hasIncrementalUpdates = true,
                    errorMessage = res.exceptionOrNull()?.message ?: "Ошибка применения обновления",
                )
            }
        }
    }

    fun cancelCatalogDownload() {
        catalogDownloadJob?.cancel()
        catalogDownloadJob = null
        if (_catalogDownloadState.value.isDownloading) {
            _catalogDownloadState.value = _catalogDownloadState.value.copy(
                isDownloading = false,
                stageLabel = "",
                statusMessage = "Загрузка базы остановлена",
            )
            _messages.tryEmit("Загрузка базы остановлена")
        }
    }

    fun downloadCatalogFromTorrent(
        magnetOverride: String = "",
        includeCovers: Boolean = true,
        coversQuality: CoversQualityPreset = settings.value.preferredCoversQuality,
    ) {
        if (_catalogDownloadState.value.isDownloading) return
        catalogDownloadJob = viewModelScope.launch {
            if (includeCovers) {
                container.settingsRepository.setPreferredCoversQuality(coversQuality)
                container.catalogRepository.setPreferredCoversQuality(coversQuality)
            }
            _catalogDownloadState.value = CatalogDownloadState(
                isDownloading = true,
                stageLabel = "Торрент (P2P): подготовка…",
                availableRelease = _catalogDownloadState.value.availableRelease,
            )
            val overrideTrim = magnetOverride.trim()
            var rel = _catalogDownloadState.value.availableRelease
            if (overrideTrim.isBlank() && (rel == null || rel.torrentMagnet.isBlank())) {
                rel = container.catalogUpdater.fetchLatestDatabaseRelease(
                    _catalogStats.value,
                    settings.value.catalogMirrorMode,
                ).getOrNull() ?: rel
            }

            val resolvedMagnet = overrideTrim.ifBlank { rel?.torrentMagnet.orEmpty().trim() }
            if (resolvedMagnet.isBlank()) {
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    errorMessage = "Не найдена magnet-ссылка в манифесте — вставьте magnet или info_hash вручную",
                )
                return@launch
            }

            val useManifestTorrentUrl = overrideTrim.isBlank() ||
                overrideTrim.equals(rel?.torrentMagnet.orEmpty().trim(), ignoreCase = true)
            val resolvedTorrentUrl = if (useManifestTorrentUrl) rel?.torrentFileUrl.orEmpty() else ""

            val res = container.catalogUpdater.downloadDatabasesViaTorrent(
                torrentEngine = container.torrentEngine,
                magnetOrHash = resolvedMagnet,
                torrentFileUrl = resolvedTorrentUrl,
                includeCovers = includeCovers,
                coversQuality = coversQuality,
            ) { stage, dl, total, speed ->
                _catalogDownloadState.value = CatalogDownloadState(
                    isDownloading = true,
                    stageLabel = stage,
                    downloadedBytes = dl,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    availableRelease = rel,
                )
            }
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                if (includeCovers) {
                    applyCoversDbChange(stats, coversQuality)
                } else {
                    _catalogStats.value = stats
                    container.settingsRepository.setShowCovers(false)
                    refreshCatalogLinkedUi()
                }
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    hasCatalogUpdate = false,
                    hasCoversUpdate = !includeCovers && stats.coversDbCount == 0,
                    statusMessage = "База установлена через Торрент (P2P): ${stats.totalBooks} книг",
                )
                _messages.tryEmit("База установлена через Торрент: ${stats.totalBooks} книг")
            } else {
                val err = res.exceptionOrNull()
                if (err is kotlinx.coroutines.CancellationException) throw err
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    errorMessage = err?.message ?: "Ошибка P2P-загрузки базы",
                )
            }
        }
    }

    fun downloadCatalogFromGitHub(
        includeCovers: Boolean,
        coversQuality: CoversQualityPreset = settings.value.preferredCoversQuality,
    ) {
        if (_catalogDownloadState.value.isDownloading) return
        viewModelScope.launch {
            if (includeCovers) {
                container.settingsRepository.setPreferredCoversQuality(coversQuality)
                container.catalogRepository.setPreferredCoversQuality(coversQuality)
            }
            _catalogDownloadState.value = CatalogDownloadState(
                isDownloading = true,
                stageLabel = "Поиск релиза базы на GitHub...",
                availableRelease = _catalogDownloadState.value.availableRelease,
            )
            val rel = _catalogDownloadState.value.availableRelease
                ?: container.catalogUpdater.fetchLatestDatabaseRelease(_catalogStats.value, settings.value.catalogMirrorMode).getOrElse { err ->
                    _catalogDownloadState.value = CatalogDownloadState(
                        errorMessage = err.message ?: "Не удалось получить релиз с GitHub / Hugging Face",
                    )
                    return@launch
                }

            val res = container.catalogUpdater.downloadAndInstallCatalog(
                release = rel,
                includeCovers = includeCovers,
                coversQuality = coversQuality,
            ) { stage, dl, total, speed ->
                _catalogDownloadState.value = CatalogDownloadState(
                    isDownloading = true,
                    stageLabel = stage,
                    downloadedBytes = dl,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    availableRelease = rel,
                )
            }
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                container.settingsRepository.setCatalogReleaseTag(rel.tagName)
                if (includeCovers) {
                    applyCoversDbChange(stats, coversQuality)
                } else {
                    _catalogStats.value = stats
                    container.settingsRepository.setShowCovers(false)
                    refreshCatalogLinkedUi()
                }
                val refreshedRel = container.catalogUpdater.fetchLatestDatabaseRelease(
                    stats,
                    settings.value.catalogMirrorMode,
                ).getOrDefault(rel)
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = refreshedRel,
                    hasCatalogUpdate = false,
                    hasCoversUpdate = !includeCovers && refreshedRel.hasAnyCovers && stats.coversDbCount == 0,
                    hasIncrementalUpdates = refreshedRel.hasPendingPatches,
                    statusMessage = "База ${rel.tagName} установлена: ${stats.totalBooks} книг",
                )
                _messages.tryEmit("База установлена: ${stats.totalBooks} книг")
            } else {
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    errorMessage = res.exceptionOrNull()?.message ?: "Ошибка загрузки базы",
                )
            }
        }
    }

    fun downloadCoversOnlyFromGitHub(
        coversQuality: CoversQualityPreset = settings.value.preferredCoversQuality,
    ) {
        if (_catalogDownloadState.value.isDownloading) return
        viewModelScope.launch {
            container.settingsRepository.setPreferredCoversQuality(coversQuality)
            container.catalogRepository.setPreferredCoversQuality(coversQuality)
            _catalogDownloadState.value = _catalogDownloadState.value.copy(
                isDownloading = true,
                stageLabel = "Поиск обложек на GitHub...",
                errorMessage = null,
            )
            val cachedRel = _catalogDownloadState.value.availableRelease
            val needsCatchupFetch = cachedRel == null ||
                (_catalogStats.value.appliedPatches.isNotEmpty() && cachedRel.coverCatchupPatches.isEmpty())
            val rel = if (!needsCatchupFetch) {
                cachedRel
            } else {
                container.catalogUpdater.fetchLatestDatabaseRelease(_catalogStats.value, settings.value.catalogMirrorMode).getOrElse { err ->
                    _catalogDownloadState.value = _catalogDownloadState.value.copy(
                        isDownloading = false,
                        errorMessage = err.message ?: "Не удалось получить релиз с GitHub / Hugging Face",
                    )
                    return@launch
                }
            }

            val res = container.catalogUpdater.downloadAndInstallCoversOnly(
                release = rel,
                coversQuality = coversQuality,
            ) { stage, dl, total, speed ->
                _catalogDownloadState.value = CatalogDownloadState(
                    isDownloading = true,
                    stageLabel = stage,
                    downloadedBytes = dl,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    availableRelease = rel,
                )
            }
            if (res.isSuccess) {
                val stats = res.getOrThrow()
                applyCoversDbChange(stats, coversQuality)
                val resTag = if (stats.coversMaxPx > 0) " (${stats.coversMaxPx} px)" else ""
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    hasCatalogUpdate = false,
                    hasCoversUpdate = false,
                    statusMessage = "Обложки установлены: ${stats.coversDbCount} шт.$resTag",
                )
                _messages.tryEmit("Обложки подключены: ${stats.coversDbCount} шт.$resTag")
            } else {
                _catalogDownloadState.value = CatalogDownloadState(
                    availableRelease = rel,
                    errorMessage = res.exceptionOrNull()?.message ?: "Ошибка загрузки обложек",
                )
            }
        }
    }

    fun setWatchFolderUri(uri: Uri) {
        viewModelScope.launch {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrDefault(uri.lastPathSegment ?: "Папка")
            container.settingsRepository.setWatchFolder(uri.toString(), docId)
            _messages.tryEmit("Папка для домашней раздачи сохранена")
        }
    }

    fun setWatchTargetMode(mode: WatchTargetMode) {
        viewModelScope.launch {
            container.settingsRepository.setWatchTargetMode(mode)
        }
    }

    fun saveSmbConfig(config: SmbWatchConfig) {
        viewModelScope.launch {
            container.settingsRepository.setSmbConfig(config, activateSmbMode = true)
            _messages.tryEmit("SMB сохранён: ${config.formattedUncPath()}")
        }
    }

    fun testSmbConnection(config: SmbWatchConfig) {
        viewModelScope.launch {
            _smbTestStatus.value = SmbTestState(isTesting = true, message = "Подключаюсь к ${config.formattedUncPath()}...")
            val res = container.smbWatchClient.testConnection(config)
            _smbTestStatus.value = if (res.isSuccess) {
                SmbTestState(isTesting = false, isSuccess = true, message = res.getOrNull())
            } else {
                SmbTestState(isTesting = false, isSuccess = false, message = res.exceptionOrNull()?.message ?: "Ошибка SMB")
            }
        }
    }

    fun clearSmbTestStatus() {
        _smbTestStatus.value = SmbTestState()
    }

    fun saveCompletedSmbPath(path: String) {
        viewModelScope.launch {
            container.settingsRepository.setSmbCompletedPath(path)
            _messages.tryEmit(
                if (path.isBlank()) "Папка готовых книг очищена" else "Папка готовых книг сохранена: $path",
            )
            if (path.isNotBlank()) {
                container.homeServerManager.checkCompletedFolder(notifyNewReady = false)
            }
        }
    }

    fun testCompletedSmbPath(path: String) {
        viewModelScope.launch {
            val base = container.settingsRepository.getSnapshot().toSmbConfig()
            val target = SmbWatchConfig.resolveCompletedTarget(base, path)
            if (target == null) {
                _completedSmbTestStatus.value = SmbTestState(
                    isTesting = false,
                    isSuccess = false,
                    message = "Укажите полный SMB-путь (например \\\\server\\torrent_done) или сначала настройте сервер SMB",
                )
                return@launch
            }
            _completedSmbTestStatus.value = SmbTestState(isTesting = true, message = "Проверяю ${target.formattedUncPath()}...")
            val res = container.smbWatchClient.testReadFolder(target)
            _completedSmbTestStatus.value = if (res.isSuccess) {
                SmbTestState(isTesting = false, isSuccess = true, message = res.getOrNull())
            } else {
                SmbTestState(isTesting = false, isSuccess = false, message = res.exceptionOrNull()?.message ?: "Ошибка SMB")
            }
        }
    }

    fun clearCompletedSmbTestStatus() {
        _completedSmbTestStatus.value = SmbTestState()
    }

    fun setHomeSyncAutoCheck(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setHomeSyncAutoCheck(enabled) }
    }

    fun setDownloadFolderPath(path: String) {
        val clean = path.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            container.settingsRepository.setDownloadFolder(clean)
            _messages.tryEmit("Папка загрузок: $clean")
        }
    }

    fun setDownloadFolderFromTreeUri(uri: Uri) {
        val resolved = resolvePrimaryStoragePath(uri)
        if (resolved == null) {
            _messages.tryEmit("Выберите папку во внутренней памяти устройства")
            return
        }
        setDownloadFolderPath(resolved)
    }

    fun addExtraLibraryFolderPath(path: String) {
        val clean = path.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            container.settingsRepository.addExtraLibraryFolder(clean)
            refreshLibrary()
            _messages.tryEmit("Папка добавлена: $clean")
        }
    }

    fun addExtraLibraryFolderFromTreeUri(uri: Uri) {
        val resolved = resolvePrimaryStoragePath(uri)
        if (resolved == null) {
            _messages.tryEmit("Не удалось получить путь к папке")
            return
        }
        addExtraLibraryFolderPath(resolved)
    }

    fun removeExtraLibraryFolder(path: String) {
        viewModelScope.launch {
            container.settingsRepository.removeExtraLibraryFolder(path)
            refreshLibrary()
        }
    }

    fun deleteLocalBooks(books: List<LocalBook>) {
        if (books.isEmpty()) return
        viewModelScope.launch {
            val snap = container.settingsRepository.getSnapshot()
            val (deleted, pendingTargets) = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                val protectedRoots = buildProtectedRoots(snap)
                var count = 0
                val pending = mutableListOf<PendingLocalDeleteTarget>()
                for (book in books) {
                    val bookDir = File(book.folderPath)
                    val isRoot = runCatching { bookDir.canonicalPath }.getOrDefault(bookDir.absolutePath) in protectedRoots
                    val targetFiles = buildList {
                        book.chapters.forEach { add(File(it.filePath)) }
                        if (!isRoot && bookDir.exists() && bookDir.isDirectory) {
                            bookDir.walkTopDown().filter { it.isFile }.forEach { add(it) }
                        } else if (book.coverModel is File && book.coverModel.parentFile?.absolutePath == bookDir.absolutePath) {
                            add(book.coverModel)
                        }
                    }.distinctBy { it.absolutePath }

                    for (file in targetFiles) {
                        StorageAccessHelper.deleteFileRobust(app, file)
                    }
                    if (!isRoot && bookDir.exists() && bookDir.isDirectory) {
                        StorageAccessHelper.cleanupBookDirIfEmptyOfAudio(app, bookDir, protectedRoots)
                    }
                    val remaining = targetFiles.filter { it.exists() }
                    if (remaining.isEmpty()) {
                        container.userDatabase.onLocalBookDeleted(book.id, book.folderPath)
                        count++
                    } else {
                        pending += PendingLocalDeleteTarget(
                            bookId = book.id,
                            folderPath = book.folderPath,
                            savedMatchSavePath = null,
                            files = remaining,
                        )
                    }
                }
                count to pending
            }
            refreshLibrary()
            container.homeServerManager.reloadTrackedFromDb()
            if (pendingTargets.isNotEmpty()) {
                val promptSent = requestMediaStoreDelete(pendingTargets)
                if (!promptSent) {
                    _messages.tryEmit(
                        if (deleted > 0) {
                            "Удалено книг: $deleted. Часть файлов не удалена — разрешите «Доступ ко всем файлам» в Настройках"
                        } else {
                            "Android запретил удаление — выдайте «Доступ ко всем файлам» в Настройках"
                        },
                    )
                } else if (deleted > 0) {
                    _messages.tryEmit("Удалено книг: $deleted")
                }
            } else {
                _messages.tryEmit(if (deleted > 0) "Удалено книг: $deleted" else "Не удалось удалить выбранные книги")
            }
        }
    }

    fun moveLocalBooksFromTreeUri(books: List<LocalBook>, treeUri: Uri) {
        val resolved = resolvePrimaryStoragePath(treeUri)
        if (resolved == null) {
            _messages.tryEmit("Выберите папку во внутренней памяти устройства")
            return
        }
        moveLocalBooksToPath(books, resolved)
    }

    fun moveLocalBooksToPath(books: List<LocalBook>, targetRootPath: String) {
        if (books.isEmpty() || targetRootPath.isBlank()) return
        viewModelScope.launch {
            val snap = container.settingsRepository.getSnapshot()
            val targetRoot = File(targetRootPath.trim())
            val directTarget = com.rubooks.app.data.settings.StorageAccessHelper.isDirectoryActuallyWritable(targetRoot)
            val mediaTarget = com.rubooks.app.data.settings.StorageAccessHelper.resolveMediaStoreSpec(targetRoot)
            if (!directTarget && mediaTarget == null) {
                _messages.tryEmit("Нет прав записи в $targetRootPath. Разрешите «Доступ ко всем файлам» в Настройках.")
                return@launch
            }

            val movedCount = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                val protectedRoots = buildProtectedRoots(snap)
                var count = 0

                for (book in books) {
                    val srcDir = File(book.folderPath)
                    val srcCanon = runCatching { srcDir.canonicalPath }.getOrDefault(srcDir.absolutePath)
                    val destFolderName = if (srcCanon !in protectedRoots && srcDir.name.isNotBlank()) {
                        srcDir.name
                    } else {
                        book.title
                            .replace(Regex("[<>:\"/\\\\|?*]"), "_")
                            .replace(Regex("\\s+"), "_")
                            .take(70)
                            .trim('_')
                            .ifEmpty { "book_${System.currentTimeMillis()}" }
                    }
                    val destDir = File(targetRoot, destFolderName)
                    val destCanon = runCatching { destDir.canonicalPath }.getOrDefault(destDir.absolutePath)
                    if (srcCanon == destCanon) continue

                    val canDirectDest = com.rubooks.app.data.settings.StorageAccessHelper.isDirectoryActuallyWritable(destDir)
                    val destMediaSpec = if (!canDirectDest) {
                        com.rubooks.app.data.settings.StorageAccessHelper.resolveMediaStoreSpec(destDir)
                    } else {
                        null
                    }
                    if (!canDirectDest && destMediaSpec == null) continue

                    var allOk = true
                    for (ch in book.chapters) {
                        val srcFile = File(ch.filePath)
                        if (!srcFile.exists() || !srcFile.isFile) continue
                        val relSubDir = if (srcCanon !in protectedRoots) {
                            com.rubooks.app.data.library.AudioFileFormats.relativeParentDir(srcDir, srcFile)
                        } else {
                            ""
                        }
                        val movedOk = runCatching {
                            if (canDirectDest) {
                                val targetSubDir = if (relSubDir.isEmpty()) destDir else File(destDir, relSubDir)
                                targetSubDir.mkdirs()
                                val dstFile = File(targetSubDir, srcFile.name)
                                if (!srcFile.renameTo(dstFile)) {
                                    srcFile.inputStream().buffered().use { inp ->
                                        dstFile.outputStream().buffered().use { out ->
                                            inp.copyTo(out)
                                            out.flush()
                                        }
                                    }
                                    StorageAccessHelper.deleteFileRobust(app, srcFile)
                                }
                            } else {
                                StorageAccessHelper.writeFileViaMediaStore(
                                    context = app,
                                    rootSpec = destMediaSpec!!,
                                    relSubDir = relSubDir,
                                    fileName = srcFile.name,
                                ) { out ->
                                    srcFile.inputStream().buffered().use { inp ->
                                        inp.copyTo(out)
                                    }
                                }
                                StorageAccessHelper.deleteFileRobust(app, srcFile)
                            }
                            true
                        }.getOrDefault(false)
                        if (!movedOk) {
                            allOk = false
                        }
                    }

                    // Move folder cover image as cover.jpg (if writable directly)
                    val srcCover = if (srcCanon !in protectedRoots) {
                        com.rubooks.app.data.library.AudioFileFormats.findFolderCover(srcDir)
                    } else {
                        book.coverModel as? File
                    }
                    if (srcCover != null && srcCover.exists() && canDirectDest) {
                        runCatching {
                            val coverTargetName = if (srcCover.extension.equals("jpg", true) || srcCover.extension.equals("jpeg", true)) {
                                srcCover.name
                            } else {
                                srcCover.name
                            }
                            val dstCover = File(destDir, coverTargetName)
                            if (!dstCover.exists()) {
                                srcCover.copyTo(dstCover, overwrite = false)
                            }
                            if (srcCanon !in protectedRoots) {
                                StorageAccessHelper.deleteFileRobust(app, srcCover)
                            }
                        }
                    }

                    if (srcCanon !in protectedRoots) {
                        StorageAccessHelper.cleanupBookDirIfEmptyOfAudio(app, srcDir, protectedRoots)
                    }
                    container.userDatabase.onLocalBookMoved(book.folderPath, destDir.absolutePath)
                    if (allOk) count++
                }
                count
            }

            // Ensure target root is visible in Library if outside currently scanned folders
            val alreadyScanned = listOfNotNull(
                snap.downloadFolderPath.takeIf { it.isNotBlank() },
                container.settingsRepository.defaultDownloadDir().absolutePath,
            ).any { root ->
                targetRootPath.equals(root, ignoreCase = true) ||
                    targetRootPath.startsWith(root.trimEnd(File.separatorChar) + File.separatorChar)
            } || snap.extraLibraryFolders.any { root ->
                targetRootPath.equals(root, ignoreCase = true) ||
                    targetRootPath.startsWith(root.trimEnd(File.separatorChar) + File.separatorChar)
            }
            if (!alreadyScanned && movedCount > 0) {
                container.settingsRepository.addExtraLibraryFolder(targetRootPath)
            }

            refreshLibrary()
            container.homeServerManager.reloadTrackedFromDb()
            _messages.tryEmit(
                if (movedCount > 0) "Перемещено книг: $movedCount" else "Не удалось переместить выбранные книги",
            )
        }
    }

    private fun buildProtectedRoots(snap: AppSettings): Set<String> {
        val raw = buildList {
            add(android.os.Environment.getExternalStorageDirectory().absolutePath)
            add(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).absolutePath)
            add(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_AUDIOBOOKS).absolutePath)
            add(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC).absolutePath)
            add(File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "RuBooks/Books").absolutePath)
            add(File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "JabookAudio").absolutePath)
            getApplication<Application>().getExternalFilesDir("Books")?.let { add(it.absolutePath) }
            if (snap.downloadFolderPath.isNotBlank()) add(snap.downloadFolderPath)
            snap.extraLibraryFolders.forEach { add(it) }
        }
        return raw.mapTo(HashSet()) { p ->
            runCatching { File(p).canonicalPath }.getOrDefault(File(p).absolutePath)
        }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setWifiOnly(enabled)
            container.torrentEngine.onPolicyChanged()
        }
    }

    fun setWarmUpLocalDhtOnStart(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setWarmUpLocalDhtOnStart(enabled)
        }
    }

    fun getLocalDhtStatus(): Pair<Boolean, Int> = container.torrentEngine.getDhtStatus()

    fun onAppBackgrounded() {
        container.torrentEngine.pauseDhtIfIdle()
    }

    fun onAppForegrounded() {
        container.torrentEngine.resumeDhtIfRunning()
        container.historySyncManager.triggerAutoPullIfDue()
    }

    fun getHistorySyncPassword(): String = container.settingsRepository.getHistorySyncPassword()
    fun getHistorySyncWebDavPassword(): String = container.settingsRepository.getHistorySyncWebDavPassword()
    fun getHistorySyncGoogleClientSecret(): String = container.settingsRepository.getHistorySyncGoogleClientSecret()

    fun saveHistorySyncConfig(
        enabled: Boolean,
        primaryUnc: String,
        secondaryUnc: String,
        username: String,
        password: String,
        anonymous: Boolean,
    ) {
        viewModelScope.launch {
            container.settingsRepository.saveHistorySyncConfig(
                enabled = enabled,
                primaryUnc = primaryUnc,
                secondaryUnc = secondaryUnc,
                username = username,
                password = password,
                anonymous = anonymous,
            )
            _messages.tryEmit(
                if (enabled) "Автосинхронизация истории (SMB) сохранена" else "Автосинхронизация истории отключена",
            )
            if (enabled) {
                container.historySyncManager.syncNow(pushLocal = true, pullRemote = true, forceHostProbe = true)
            }
        }
    }

    fun saveHistorySyncWebDavConfig(
        enabled: Boolean,
        url: String,
        username: String,
        password: String,
    ) {
        viewModelScope.launch {
            container.settingsRepository.saveHistorySyncWebDavConfig(
                enabled = enabled,
                url = url,
                username = username,
                password = password,
            )
            _messages.tryEmit(
                if (enabled) "Автосинхронизация истории (WebDAV) сохранена" else "Автосинхронизация истории отключена",
            )
            if (enabled) {
                container.historySyncManager.syncNow(pushLocal = true, pullRemote = true, forceHostProbe = true)
            }
        }
    }

    fun testHistorySyncWebDav(
        url: String,
        username: String,
        password: String,
        onResult: (Boolean, String) -> Unit,
    ) {
        viewModelScope.launch {
            val res = container.historySyncManager.testWebDav(url, username, password)
            if (res.isSuccess) {
                onResult(true, res.getOrDefault("WebDAV доступен"))
            } else {
                onResult(false, res.exceptionOrNull()?.message ?: "WebDAV недоступен")
            }
        }
    }

    fun saveHistorySyncGoogleConfig(
        enabled: Boolean,
        clientId: String,
        clientSecret: String,
    ) {
        viewModelScope.launch {
            container.settingsRepository.saveHistorySyncGoogleConfig(
                enabled = enabled,
                clientId = clientId,
                clientSecret = clientSecret,
            )
            _messages.tryEmit(
                if (enabled) "Настройки Google Drive сохранены" else "Автосинхронизация истории отключена",
            )
            if (enabled && container.settingsRepository.getHistorySyncGoogleRefreshToken().isNotBlank()) {
                container.historySyncManager.syncNow(pushLocal = true, pullRemote = true, forceHostProbe = true)
            }
        }
    }

    fun signInHistorySyncGoogle(
        clientId: String,
        clientSecret: String,
        openBrowser: (String) -> Unit,
        onResult: (Boolean, String) -> Unit,
    ) {
        viewModelScope.launch {
            val res = container.historySyncManager.signInGoogleDrive(
                clientId = clientId,
                clientSecret = clientSecret,
                openBrowser = openBrowser,
            )
            if (res.isSuccess) {
                val session = res.getOrThrow()
                val label = session.email.ifBlank { "Google Account" }
                onResult(true, "Вход выполнен: $label")
                _messages.tryEmit("Google Drive подключён ($label)")
                container.historySyncManager.syncNow(pushLocal = true, pullRemote = true, forceHostProbe = true)
            } else {
                val msg = res.exceptionOrNull()?.message ?: "Не удалось войти в Google"
                onResult(false, msg)
                _messages.tryEmit(msg)
            }
        }
    }

    fun signOutHistorySyncGoogle() {
        viewModelScope.launch {
            container.historySyncManager.signOutGoogleDrive()
            _messages.tryEmit("Вышли из Google аккаунта")
        }
    }

    fun testHistorySyncGoogle(
        clientId: String,
        clientSecret: String,
        onResult: (Boolean, String) -> Unit,
    ) {
        viewModelScope.launch {
            val res = container.historySyncManager.testGoogleDrive(clientId, clientSecret)
            if (res.isSuccess) {
                onResult(true, res.getOrDefault("Google Drive доступен"))
            } else {
                onResult(false, res.exceptionOrNull()?.message ?: "Google Drive недоступен")
            }
        }
    }

    fun testHistorySyncFolder(
        primaryUnc: String,
        secondaryUnc: String,
        username: String,
        password: String,
        anonymous: Boolean,
        onResult: (Boolean, String) -> Unit,
    ) {
        viewModelScope.launch {
            val res = container.historySyncManager.testSyncFolder(
                primaryUnc = primaryUnc,
                secondaryUnc = secondaryUnc,
                username = username,
                password = password,
                anonymous = anonymous,
            )
            if (res.isSuccess) {
                onResult(true, res.getOrDefault("Папка доступна"))
            } else {
                onResult(false, res.exceptionOrNull()?.message ?: "Папка недоступна")
            }
        }
    }

    fun syncHistoryNow() {
        viewModelScope.launch {
            val res = container.historySyncManager.syncNow(
                pushLocal = true,
                pullRemote = true,
                forceHostProbe = true,
            )
            if (res.isSuccess) {
                val r = res.getOrThrow()
                val note = if (r.pulledPositions > 0 || r.pulledRatings > 0) {
                    " (обновлено: поз. ${r.pulledPositions}, оц. ${r.pulledRatings})"
                } else {
                    ""
                }
                _messages.tryEmit("История синхронизирована (${r.hostLabel})$note")
            } else {
                _messages.tryEmit(res.exceptionOrNull()?.message ?: "Ошибка синхронизации истории")
            }
        }
    }

    fun setTorrentSeedingMode(mode: TorrentSeedingMode) {
        viewModelScope.launch {
            container.settingsRepository.setTorrentSeedingMode(mode)
            container.torrentEngine.onPolicyChanged()
        }
    }

    fun setDownloadIntegrationMode(mode: DownloadIntegrationMode) {
        viewModelScope.launch {
            container.settingsRepository.setDownloadIntegrationMode(mode)
            _messages.tryEmit(mode.titleRu)
        }
    }

    fun savePathTemplate(template: PathTemplate) {
        viewModelScope.launch {
            val saved = container.settingsRepository.savePathTemplate(template)
            _messages.tryEmit("Шаблон «${saved.name}» сохранён")
        }
    }

    fun deletePathTemplate(templateId: String) {
        viewModelScope.launch {
            container.settingsRepository.deletePathTemplate(templateId)
            _messages.tryEmit("Шаблон удалён")
        }
    }

    fun setDefaultAudioTemplateId(templateId: String) {
        viewModelScope.launch { container.settingsRepository.setDefaultAudioTemplateId(templateId) }
    }

    fun setPhoneAudioTemplateId(templateId: String) {
        viewModelScope.launch { container.settingsRepository.setPhoneAudioTemplateId(templateId) }
    }

    fun setMissingValuePolicy(policy: MissingValuePolicyConfig) {
        viewModelScope.launch { container.settingsRepository.setMissingValuePolicy(policy) }
    }

    suspend fun loadSampleCatalogBooksForPreview(): List<CatalogBook> =
        container.catalogRepository.getSamplePreviewBooks(limit = 15)

    suspend fun searchCatalogBooksForPreview(query: String): List<CatalogBook> =
        container.catalogRepository.searchBooks(
            query = query,
            sortOrder = SortOrder.SEEDERS,
            limit = 25,
        ).books

    suspend fun loadRawFieldsForPreview(topicId: String): CatalogRawFields? =
        container.catalogRepository.getRawFieldsById(topicId)

    fun getManagedServerApiPassword(serverId: String): String =
        container.settingsRepository.getManagedServerApiPassword(serverId)

    fun getManagedServerSmbPassword(serverId: String): String =
        container.settingsRepository.getManagedServerSmbPassword(serverId)

    fun saveManagedServer(
        profile: ManagedServerProfile,
        apiPassword: String,
        smbPassword: String,
        setAsActive: Boolean,
    ) {
        viewModelScope.launch {
            val saved = container.settingsRepository.saveManagedServer(profile, apiPassword, smbPassword, setAsActive)
            if (setAsActive || settings.value.activeManagedServer?.id == saved.id) {
                container.homeServerManager.onActiveServerChanged()
            }
            _messages.tryEmit("Локация «${saved.name}» сохранена")
        }
    }

    fun deleteManagedServer(serverId: String) {
        viewModelScope.launch {
            container.settingsRepository.deleteManagedServer(serverId)
            container.homeServerManager.onActiveServerChanged()
            _messages.tryEmit("Сервер удалён")
        }
    }

    fun setActiveManagedServer(serverId: String?) {
        viewModelScope.launch {
            container.settingsRepository.setActiveManagedServer(serverId)
            container.homeServerManager.onActiveServerChanged()
            if (!serverId.isNullOrBlank()) {
                launch { container.torrentStorageManager.refreshLiveServerTasks(serverId) }
            }
        }
    }

    suspend fun testManagedServerConnection(
        profile: ManagedServerProfile,
        apiPassword: String,
    ): Result<ClientDiagnostics> {
        val res = if (profile.dispatchMode == com.rubooks.app.data.torrents.LocationDispatchMode.WATCH_FOLDER) {
            val wfParsed = com.rubooks.app.data.settings.SmbWatchConfig.parsePath(profile.watchFolderUnc)
            if (wfParsed == null) {
                Result.failure(IllegalStateException("Укажите путь к горячей папке (\\\\сервер\\папка)"))
            } else {
                val smbPwd = if (profile.id.isNotBlank()) {
                    container.settingsRepository.getManagedServerSmbPassword(profile.id).ifEmpty { apiPassword }
                } else {
                    apiPassword
                }
                val cfg = com.rubooks.app.data.settings.SmbWatchConfig(
                    host = wfParsed.first,
                    share = wfParsed.second,
                    subPath = wfParsed.third,
                    username = profile.smbUsername.ifBlank { profile.username }.trim(),
                    password = smbPwd,
                    domain = profile.smbDomain.trim(),
                    anonymous = profile.smbAnonymous,
                )
                container.smbWatchClient.testConnection(cfg).map { msg ->
                    ClientDiagnostics(
                        ok = true,
                        clientVersion = "Горячая папка (SMB)",
                        apiVersion = if (profile.sendAsTorrentFile) ".torrent" else ".magnet",
                        message = "Горячая папка доступна: $msg",
                    )
                }
            }
        } else {
            val adapter = container.torrentClientAdapter(profile.clientType)
                ?: return Result.failure(
                    IllegalStateException("Адаптер для ${profile.clientType.titleRu} будет подключён на следующем этапе"),
                )
            adapter.testConnection(profile, apiPassword)
        }
        if (profile.id.isNotBlank()) {
            val msg = res.fold(
                onSuccess = { it.message },
                onFailure = { it.message ?: "Ошибка подключения" },
            )
            container.settingsRepository.updateManagedServerCheckResult(profile.id, res.isSuccess, msg)
        }
        return res
    }

    fun dispatchBookToManagedServer(
        book: CatalogBook,
        serverId: String? = null,
        templateId: String? = null,
        allowIfAlreadyInLegacy: Boolean = false,
        onDuplicateLegacyNeedConfirm: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _sendingErrorsByTopic.value = _sendingErrorsByTopic.value - book.topicId
            _sendingToHomeTopicIds.value = _sendingToHomeTopicIds.value + book.topicId
            try {
                val snap = container.settingsRepository.getSnapshot()
                val targetProfile = if (serverId.isNullOrBlank()) {
                    snap.activeManagedServer
                } else {
                    snap.managedServers.firstOrNull { it.id == serverId } ?: snap.activeManagedServer
                }
                if (targetProfile?.dispatchMode == com.rubooks.app.data.torrents.LocationDispatchMode.WATCH_FOLDER) {
                    val smbPwd = container.settingsRepository.getManagedServerSmbPassword(targetProfile.id)
                        .ifEmpty { container.settingsRepository.getManagedServerApiPassword(targetProfile.id) }
                    val res = container.watchFolderExporter.exportToWatchFolderForManaged(book, targetProfile, smbPwd)
                    if (res.isSuccess) {
                        container.homeServerManager.reloadTrackedFromDb()
                        _messages.tryEmit("Отправлено в горячую папку (${targetProfile.name}): ${res.getOrNull()}")
                    } else {
                        val msg = res.exceptionOrNull()?.message ?: "Не удалось отправить в горячую папку"
                        _sendingErrorsByTopic.value = _sendingErrorsByTopic.value + (book.topicId to msg)
                        _messages.tryEmit("Ошибка: $msg")
                    }
                } else {
                    val res = container.torrentStorageManager.dispatchBook(
                        book = book,
                        serverId = serverId,
                        templateIdOverride = templateId,
                        allowIfAlreadyInLegacy = allowIfAlreadyInLegacy,
                    )
                    if (res.isSuccess) {
                        val rec = res.getOrThrow()
                        _messages.tryEmit("Отправлено в «${rec.relativePath}»")
                    } else {
                        val err = res.exceptionOrNull()
                        if (err is DuplicateInLegacyException) {
                            onDuplicateLegacyNeedConfirm()
                        } else {
                            val msg = err?.message ?: "Ошибка отправки на сервер"
                            _sendingErrorsByTopic.value = _sendingErrorsByTopic.value + (book.topicId to msg)
                            _messages.tryEmit(msg)
                        }
                    }
                }
            } finally {
                _sendingToHomeTopicIds.value = _sendingToHomeTopicIds.value - book.topicId
            }
        }
    }

    fun retryManagedTask(taskUid: String) {
        viewModelScope.launch {
            val res = container.torrentStorageManager.retryTask(taskUid)
            _messages.tryEmit(
                res.fold(
                    onSuccess = { "Повторно отправлено: ${it.title}" },
                    onFailure = { it.message ?: "Сервер всё ещё недоступен" },
                ),
            )
        }
    }

    fun syncManagedTasks(serverId: String? = null) {
        viewModelScope.launch {
            val res = container.torrentStorageManager.syncTasks(serverId)
            res.onFailure { _messages.tryEmit(it.message ?: "Не удалось синхронизировать задачи") }
        }
    }

    fun pauseManagedTask(taskUid: String) {
        viewModelScope.launch {
            container.torrentStorageManager.pauseRemoteTask(taskUid)
                .onFailure { _messages.tryEmit(it.message ?: "Не удалось поставить на паузу") }
        }
    }

    fun resumeManagedTask(taskUid: String) {
        viewModelScope.launch {
            container.torrentStorageManager.resumeRemoteTask(taskUid)
                .onFailure { _messages.tryEmit(it.message ?: "Не удалось возобновить раздачу") }
        }
    }

    fun removeManagedTaskRecord(taskUid: String) {
        viewModelScope.launch {
            container.torrentStorageManager.removeTaskRecord(taskUid)
            _messages.tryEmit("Запись убрана из списка RuBooks (файлы и раздача на сервере сохранены)")
        }
    }

    private val pendingManagedCopyJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()

    fun copyManagedTaskToPhone(taskUid: String) {
        val taskTopicId = container.torrentStorageManager.tasks.value
            .firstOrNull { it.taskUid == taskUid }
            ?.topicId
            ?.takeIf { it.isNotBlank() }
        val key = taskTopicId ?: taskUid
        pendingManagedCopyJobs.remove(key)?.cancel()
        lateinit var prepJob: kotlinx.coroutines.Job
        prepJob = viewModelScope.launch {
            if (taskTopicId != null) {
                _sendingErrorsByTopic.value = _sendingErrorsByTopic.value - taskTopicId
                _fetchingFromServerTopicIds.value = _fetchingFromServerTopicIds.value + taskTopicId
            }
            try {
                _messages.tryEmit("Подготовка загрузки файлов по SMB...")
                val res = container.torrentStorageManager.buildRemoteBookForTask(taskUid)
                if (res.isSuccess) {
                    copyRemoteBookToPhone(res.getOrThrow())
                } else {
                    val err = res.exceptionOrNull()?.message ?: "Не удалось найти файлы книги на SMB"
                    if (taskTopicId != null) {
                        _sendingErrorsByTopic.value = _sendingErrorsByTopic.value + (taskTopicId to err)
                    }
                    _messages.tryEmit(err)
                }
            } finally {
                if (taskTopicId != null) {
                    _fetchingFromServerTopicIds.value = _fetchingFromServerTopicIds.value - taskTopicId
                }
                pendingManagedCopyJobs.remove(key, prepJob)
            }
        }
        pendingManagedCopyJobs[key] = prepJob
    }

    fun cancelCopyBookToPhone(topicId: String? = null, jobKey: String? = null) {
        if (!topicId.isNullOrBlank()) {
            pendingManagedCopyJobs.remove(topicId)?.cancel()
            _fetchingFromServerTopicIds.value = _fetchingFromServerTopicIds.value - topicId
        }
        val cancelled = container.homeServerManager.cancelCopyJob(jobKey = jobKey, topicId = topicId)
        if (cancelled) {
            _messages.tryEmit("Копирование отменено, загруженные файлы удалены")
        }
    }

    fun playManagedTaskFromSmb(taskUid: String, onReadyToOpenPlayer: () -> Unit = {}) {
        viewModelScope.launch {
            val res = container.torrentStorageManager.buildRemoteBookForTask(taskUid)
            if (res.isSuccess) {
                playRemoteServerBook(res.getOrThrow())
                onReadyToOpenPlayer()
            } else {
                _messages.tryEmit(res.exceptionOrNull()?.message ?: "Не удалось открыть аудиофайлы по SMB")
            }
        }
    }

    suspend fun runManagedServerDiagnostics(
        profile: ManagedServerProfile,
        previewBook: CatalogBook,
    ): ServerDiagnosticsReport = container.torrentStorageManager.runDiagnostics(
        profile = profile,
        apiPassword = container.settingsRepository.getManagedServerApiPassword(profile.id),
        smbPassword = container.settingsRepository.getManagedServerSmbPassword(profile.id),
        previewBook = previewBook,
    )

    fun clearLocalWatchFolder() {
        viewModelScope.launch {
            container.settingsRepository.clearLocalWatchFolder()
            _messages.tryEmit("Локальная папка для отправки очищена")
        }
    }

    fun resetDownloadFolderToDefault() {
        viewModelScope.launch {
            val def = container.settingsRepository.defaultDownloadDir().absolutePath
            container.settingsRepository.setDownloadFolder(def)
            _messages.tryEmit("Папка загрузок: $def")
        }
    }

    fun isDownloadFolderWritable(path: String): Boolean {
        if (path.isBlank()) return false
        val dir = File(path)
        return com.rubooks.app.data.settings.StorageAccessHelper.isDirectoryActuallyWritable(dir) ||
            com.rubooks.app.data.settings.StorageAccessHelper.canWriteViaMediaStore(dir)
    }

    fun getServerDraft(serverId: String?): ServerDraft {
        val currentSettings = settings.value
        val profile = serverId?.let { id -> currentSettings.servers.firstOrNull { it.id == id } }
        if (profile != null) {
            val pwd = container.settingsRepository.getServerPassword(profile.id)
            return ServerDraft.fromProfile(
                profile = profile,
                password = pwd,
                isActive = currentSettings.activeServerId == profile.id,
            )
        }
        val defaultName = when (currentSettings.servers.size) {
            0 -> "Дом"
            1 -> "Работа"
            else -> "Сервер ${currentSettings.servers.size + 1}"
        }
        return ServerDraft(
            name = defaultName,
            setAsActive = currentSettings.activeServerId == null,
        )
    }

    fun clearServerVerificationStatus() {
        _serverVerificationState.value = ServerVerificationState()
    }

    fun clearInboxVerificationStatus() {
        _serverVerificationState.value = _serverVerificationState.value.copy(
            isTestingInbox = false,
            inboxOk = null,
            inboxMessage = null,
        )
    }

    fun clearCompletedVerificationStatus() {
        _serverVerificationState.value = _serverVerificationState.value.copy(
            isTestingCompleted = false,
            completedOk = null,
            completedMessage = null,
            hasCompletedTarget = false,
        )
    }

    private suspend fun runInboxCheck(draft: ServerDraft) {
        val inboxCfg = draft.toSmbConfig()
        if (!inboxCfg.isValid) {
            _serverVerificationState.value = _serverVerificationState.value.copy(
                isTestingInbox = false,
                inboxOk = false,
                inboxMessage = "Укажите полный путь вида \\\\сервер\\папка",
            )
            return
        }
        _serverVerificationState.value = _serverVerificationState.value.copy(
            isTestingInbox = true,
            inboxOk = null,
            inboxMessage = "Проверяю ${inboxCfg.formattedUncPath()}...",
        )
        val res = container.smbWatchClient.testConnection(inboxCfg)
        _serverVerificationState.value = _serverVerificationState.value.copy(
            isTestingInbox = false,
            inboxOk = res.isSuccess,
            inboxMessage = res.getOrNull() ?: res.exceptionOrNull()?.message ?: "Ошибка подключения SMB",
        )
    }

    private suspend fun runCompletedCheck(draft: ServerDraft) {
        val hasCompleted = draft.completedPath.isNotBlank()
        if (!hasCompleted) {
            _serverVerificationState.value = _serverVerificationState.value.copy(
                isTestingCompleted = false,
                completedOk = null,
                completedMessage = null,
                hasCompletedTarget = false,
            )
            return
        }
        val completedCfg = draft.toCompletedSmbConfig()
        if (completedCfg == null || !completedCfg.isValid) {
            _serverVerificationState.value = _serverVerificationState.value.copy(
                isTestingCompleted = false,
                completedOk = false,
                completedMessage = "Укажите полный путь вида \\\\сервер\\папка",
                hasCompletedTarget = true,
            )
            return
        }
        _serverVerificationState.value = _serverVerificationState.value.copy(
            isTestingCompleted = true,
            completedOk = null,
            completedMessage = "Проверяю ${completedCfg.formattedUncPath()}...",
            hasCompletedTarget = true,
        )
        val res = container.smbWatchClient.testReadFolder(completedCfg)
        _serverVerificationState.value = _serverVerificationState.value.copy(
            isTestingCompleted = false,
            completedOk = res.isSuccess,
            completedMessage = res.getOrNull() ?: res.exceptionOrNull()?.message ?: "Папка готовых книг недоступна",
            hasCompletedTarget = true,
        )
    }

    private suspend fun persistDraftVerificationIfSaved(draft: ServerDraft) {
        val id = draft.id
        val state = _serverVerificationState.value
        if (!id.isNullOrBlank() && state.isOverallSuccess != null) {
            val status = if (state.isOverallSuccess == true) {
                ServerConnectionStatus.CONNECTED
            } else {
                ServerConnectionStatus.ERROR
            }
            container.settingsRepository.updateServerStatus(id, status, state.summaryMessage())
        }
    }

    fun testServerInboxDraft(draft: ServerDraft) {
        viewModelScope.launch {
            runInboxCheck(draft)
            persistDraftVerificationIfSaved(draft)
        }
    }

    fun testServerCompletedDraft(draft: ServerDraft) {
        viewModelScope.launch {
            runCompletedCheck(draft)
            persistDraftVerificationIfSaved(draft)
        }
    }

    fun testServerDraft(draft: ServerDraft) {
        if (!draft.isValid) {
            _serverVerificationState.value = ServerVerificationState(
                inboxOk = false,
                inboxMessage = "Укажите название и полный путь для .torrent (\\\\сервер\\папка)",
                completedOk = if (draft.completedPath.isNotBlank() && !draft.isCompletedSyntaxValid) false else null,
                completedMessage = if (draft.completedPath.isNotBlank() && !draft.isCompletedSyntaxValid) {
                    "Укажите полный путь вида \\\\сервер\\папка"
                } else {
                    null
                },
                hasCompletedTarget = draft.completedPath.isNotBlank(),
            )
            return
        }
        viewModelScope.launch {
            runInboxCheck(draft)
            runCompletedCheck(draft)
            persistDraftVerificationIfSaved(draft)
        }
    }

    fun verifyServerProfile(serverId: String) {
        val profile = settings.value.servers.firstOrNull { it.id == serverId } ?: return
        viewModelScope.launch {
            _verifyingServerId.value = serverId
            try {
                val pwd = container.settingsRepository.getServerPassword(serverId)
                val inboxRes = container.smbWatchClient.testConnection(profile.toInboxSmbConfig(pwd))
                val hasCompleted = profile.completedPath.isNotBlank()
                val completedRes = if (hasCompleted) {
                    val cfg = profile.toCompletedSmbConfig(pwd)
                    if (cfg == null || !cfg.isValid) {
                        Result.failure(IllegalStateException("Некорректный путь: ${profile.completedPath}"))
                    } else {
                        container.smbWatchClient.testReadFolder(cfg)
                    }
                } else {
                    null
                }
                val ok = inboxRes.isSuccess && (completedRes == null || completedRes.isSuccess)
                val msg = buildString {
                    append("Входящие: ")
                    append(inboxRes.getOrNull() ?: inboxRes.exceptionOrNull()?.message ?: "Ошибка SMB")
                    if (completedRes != null) {
                        append('\n').append("Готовые: ")
                        append(completedRes.getOrNull() ?: completedRes.exceptionOrNull()?.message ?: "ошибка")
                    }
                }
                val status = if (ok) ServerConnectionStatus.CONNECTED else ServerConnectionStatus.ERROR
                container.settingsRepository.updateServerStatus(serverId, status, msg)
                _messages.tryEmit(if (ok) "${profile.name}: соединение установлено" else "${profile.name}: ошибка подключения")
            } finally {
                _verifyingServerId.value = null
            }
        }
    }

    fun saveServerDraft(draft: ServerDraft, onSaved: (ServerProfile) -> Unit = {}) {
        viewModelScope.launch {
            val prevActiveId = settings.value.activeServerId
            val verification = _serverVerificationState.value.takeIf { it.isOverallSuccess != null }
            val saved = container.settingsRepository.saveServerProfile(draft, verification)
            if (draft.setAsActive || prevActiveId == saved.id || prevActiveId == null) {
                container.homeServerManager.onActiveServerChanged()
            }
            _serverVerificationState.value = ServerVerificationState()
            _messages.tryEmit("Сервер «${saved.name}» сохранён")
            onSaved(saved)
        }
    }

    fun setActiveServer(serverId: String?) {
        viewModelScope.launch {
            container.settingsRepository.setActiveServer(serverId)
            container.homeServerManager.onActiveServerChanged()
            val label = if (serverId.isNullOrBlank()) {
                "Режим: без удалённого сервера"
            } else {
                val name = settings.value.servers.firstOrNull { it.id == serverId }?.name ?: "сервер"
                "Активный сервер: $name"
            }
            _messages.tryEmit(label)
        }
    }

    fun deleteServerProfile(serverId: String) {
        viewModelScope.launch {
            val wasActive = settings.value.activeServerId == serverId
            container.settingsRepository.deleteServerProfile(serverId)
            if (wasActive) {
                container.homeServerManager.onActiveServerChanged()
            }
            _messages.tryEmit("Профиль сервера удалён")
        }
    }

    fun duplicateServerProfile(serverId: String) {
        viewModelScope.launch {
            val copy = container.settingsRepository.duplicateServerProfile(serverId)
            if (copy != null) {
                _messages.tryEmit("Создана копия: ${copy.name}")
            }
        }
    }

    fun getLibraryDraft(libraryId: String?): RemoteLibraryDraft {
        val currentSettings = settings.value
        val existing = libraryId?.let { id ->
            currentSettings.libraryServers.firstOrNull { it.id == id }
        }
        if (existing != null) {
            return RemoteLibraryDraft.fromProfile(
                profile = existing,
                password = container.settingsRepository.getLibraryPassword(existing.id),
            )
        }
        val defaultName = if (currentSettings.libraryServers.isEmpty()) {
            "Полка"
        } else {
            "Полка ${currentSettings.libraryServers.size + 1}"
        }
        return RemoteLibraryDraft(name = defaultName)
    }

    fun clearLibraryVerificationStatus() {
        _libraryVerificationState.value = RemoteLibraryVerificationState()
    }

    fun testLibraryDraft(draft: RemoteLibraryDraft) {
        val cfg = draft.toSmbConfig()
        if (cfg == null || !cfg.isValid) {
            _libraryVerificationState.value = RemoteLibraryVerificationState(
                isTesting = false,
                isOk = false,
                message = "Укажите название и полный SMB-путь (\\\\сервер\\папка)",
            )
            return
        }
        viewModelScope.launch {
            _libraryVerificationState.value = RemoteLibraryVerificationState(
                isTesting = true,
                isOk = null,
                message = "Проверяю ${cfg.formattedUncPath()}...",
            )
            val res = container.smbWatchClient.testReadFolder(cfg)
            val ok = res.isSuccess
            val msg = res.getOrNull() ?: res.exceptionOrNull()?.message ?: "Папка библиотеки недоступна"
            _libraryVerificationState.value = RemoteLibraryVerificationState(
                isTesting = false,
                isOk = ok,
                message = msg,
            )
            val id = draft.id
            if (!id.isNullOrBlank()) {
                val status = if (ok) ServerConnectionStatus.CONNECTED else ServerConnectionStatus.ERROR
                container.settingsRepository.updateLibraryStatus(id, status, msg)
            }
        }
    }

    fun verifyLibraryProfile(libraryId: String) {
        val profile = settings.value.libraryServers.firstOrNull { it.id == libraryId } ?: return
        viewModelScope.launch {
            _verifyingLibraryId.value = libraryId
            try {
                val pwd = container.settingsRepository.getLibraryPassword(libraryId)
                val cfg = profile.toSmbConfig(pwd)
                val res = if (cfg == null || !cfg.isValid) {
                    Result.failure(IllegalStateException("Некорректный путь: ${profile.uncPath}"))
                } else {
                    container.smbWatchClient.testReadFolder(cfg)
                }
                val ok = res.isSuccess
                val msg = res.getOrNull() ?: res.exceptionOrNull()?.message ?: "Ошибка SMB"
                val status = if (ok) ServerConnectionStatus.CONNECTED else ServerConnectionStatus.ERROR
                container.settingsRepository.updateLibraryStatus(libraryId, status, msg)
                _messages.tryEmit(if (ok) "${profile.name}: соединение установлено" else "${profile.name}: ошибка подключения")
            } finally {
                _verifyingLibraryId.value = null
            }
        }
    }

    fun saveLibraryDraft(draft: RemoteLibraryDraft, onSaved: (RemoteLibraryProfile) -> Unit = {}) {
        viewModelScope.launch {
            val verification = _libraryVerificationState.value.takeIf { it.isOk != null }
            val saved = container.settingsRepository.saveLibraryProfile(draft, verification)
            _libraryVerificationState.value = RemoteLibraryVerificationState()
            _messages.tryEmit("Библиотека «${saved.name}» сохранена")
            onSaved(saved)
            if (saved.enabled) {
                container.homeServerManager.refreshRemoteLibrary(saved.id, forceFullScan = false)
            }
        }
    }

    fun setLibraryEnabled(libraryId: String, enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setLibraryEnabled(libraryId, enabled)
            val name = settings.value.libraryServers.firstOrNull { it.id == libraryId }?.name ?: "Библиотека"
            _messages.tryEmit(if (enabled) "Включена: $name" else "Отключена: $name")
        }
    }

    fun deleteLibraryProfile(libraryId: String) {
        viewModelScope.launch {
            container.settingsRepository.deleteLibraryProfile(libraryId)
            _messages.tryEmit("Библиотека удалена")
        }
    }

    fun duplicateLibraryProfile(libraryId: String) {
        viewModelScope.launch {
            val copy = container.settingsRepository.duplicateLibraryProfile(libraryId)
            if (copy != null) {
                _messages.tryEmit("Создана копия: ${copy.name}")
            }
        }
    }

    fun refreshRemoteLibrary(libraryId: String, forceFullScan: Boolean = false) {
        viewModelScope.launch {
            settings.value.activeManagedServer?.id?.let { activeId ->
                launch { container.torrentStorageManager.refreshLiveServerTasks(activeId) }
            }
            val res = container.homeServerManager.refreshRemoteLibrary(libraryId, forceFullScan)
            res.onFailure { err ->
                _messages.tryEmit("Ошибка сканирования библиотеки: ${err.message}")
            }
        }
    }

    fun setOnboardingStep(step: OnboardingStep) {
        viewModelScope.launch {
            container.settingsRepository.setOnboardingStep(step)
        }
    }

    fun selectOnboardingNoServer() {
        viewModelScope.launch {
            container.settingsRepository.setOnboardingUseServer(false)
            container.settingsRepository.setActiveServer(null)
            container.settingsRepository.setOnboardingStep(OnboardingStep.SUMMARY)
            container.homeServerManager.onActiveServerChanged()
        }
    }

    fun selectOnboardingConfigureServer() {
        viewModelScope.launch {
            clearServerVerificationStatus()
            container.settingsRepository.setOnboardingUseServer(true)
            container.settingsRepository.setOnboardingStep(OnboardingStep.SERVER_SETUP)
        }
    }

    fun saveOnboardingServerAndContinue(draft: ServerDraft) {
        if (!draft.isValid) {
            _serverVerificationState.value = ServerVerificationState(
                inboxOk = false,
                inboxMessage = "Заполните название, адрес сервера и имя общей папки",
            )
            return
        }
        viewModelScope.launch {
            val verification = _serverVerificationState.value.takeIf { it.isOverallSuccess != null }
            container.settingsRepository.saveServerProfile(draft.copy(setAsActive = true), verification)
            container.settingsRepository.setOnboardingUseServer(true)
            container.settingsRepository.setOnboardingStep(OnboardingStep.SUMMARY)
            _serverVerificationState.value = ServerVerificationState()
            container.homeServerManager.onActiveServerChanged()
        }
    }

    fun completeOnboarding() {
        viewModelScope.launch {
            val snap = container.settingsRepository.getSnapshot()
            if (snap.downloadFolderPath.isBlank()) {
                val def = container.settingsRepository.defaultDownloadDir().absolutePath
                container.settingsRepository.setDownloadFolder(def)
            }
            container.settingsRepository.completeOnboarding()
            _onboardingReopened.value = false
            refreshLibrary()
            container.homeServerManager.onActiveServerChanged()
        }
    }

    fun reopenOnboarding() {
        viewModelScope.launch {
            clearServerVerificationStatus()
            container.settingsRepository.setOnboardingStep(OnboardingStep.WELCOME)
            _onboardingReopened.value = true
        }
    }

    fun cancelReopenedOnboarding() {
        if (settings.value.onboardingCompleted) {
            _onboardingReopened.value = false
        }
    }

    fun exportSettingsToUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val history = container.userDatabase.getPlaybackHistory()
                val ratings = container.userDatabase.getAllBookRatings()
                val jsonText = container.settingsRepository.exportSettingsToJson(
                    appVersionName = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                    playbackHistory = history,
                    bookRatings = ratings,
                )
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonText.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Не удалось открыть файл для записи")
                }
                history.size to ratings.size
            }.onSuccess { (historyCount, ratingsCount) ->
                val parts = buildList {
                    if (historyCount > 0) add("история: $historyCount")
                    if (ratingsCount > 0) add("оценки: $ratingsCount")
                }
                val msg = if (parts.isNotEmpty()) {
                    "Настройки (${parts.joinToString(", ")}) экспортированы в JSON"
                } else {
                    "Настройки экспортированы в JSON"
                }
                _messages.tryEmit(msg)
            }.onFailure { err ->
                _messages.tryEmit("Ошибка экспорта настроек: ${err.message}")
            }
        }
    }

    fun importSettingsFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val rawJson = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(Charsets.UTF_8)
                    } ?: error("Не удалось прочитать выбранный файл")
                }
                val summary = container.settingsRepository.importSettingsFromJson(rawJson).getOrThrow()
                if (summary.playbackHistory.isNotEmpty()) {
                    container.userDatabase.importPlaybackProgress(summary.playbackHistory)
                }
                if (summary.bookRatings.isNotEmpty()) {
                    container.userDatabase.importBookRatings(summary.bookRatings)
                }
                summary
            }.onSuccess { summary ->
                val updated = container.settingsRepository.getSnapshot()
                container.playerController.setPlaybackSpeed(updated.playbackSpeed)
                _onboardingReopened.value = false
                refreshLibrary()
                refreshPlaybackHistory()
                refreshBookRatings()
                container.homeServerManager.onActiveServerChanged()
                val srvPart = if (summary.serverCount > 0) "серверов: ${summary.serverCount}" else "без серверов"
                val libPart = if (summary.libraryCount > 0) ", библиотек: ${summary.libraryCount}" else ""
                val foldersPart = if (summary.extraFolderCount > 0) ", доп. папок: ${summary.extraFolderCount}" else ""
                val historyPart = if (summary.historyCount > 0) ", история: ${summary.historyCount}" else ""
                val ratingsPart = if (summary.ratingsCount > 0) ", оценки: ${summary.ratingsCount}" else ""
                _messages.tryEmit("Настройки импортированы ($srvPart$libPart$foldersPart$historyPart$ratingsPart)")
            }.onFailure { err ->
                _messages.tryEmit("Ошибка импорта настроек: ${err.message}")
            }
        }
    }

    fun exportDebugLogToUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val app = getApplication<Application>()
                val snap = container.settingsRepository.getSnapshot()
                val report = withContext(Dispatchers.IO) {
                    com.rubooks.app.data.diagnostics.AppDebugLog.buildDiagnosticReport(
                        context = app,
                        settings = snap,
                        lastHomeServerError = container.homeServerManager.lastError.value,
                        defaultDownloadDir = container.settingsRepository.defaultDownloadDir(),
                    )
                }
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(report.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Не удалось открыть файл для записи")
                }
            }.onSuccess {
                _messages.tryEmit("Отладочный лог экспортирован")
            }.onFailure { err ->
                _messages.tryEmit("Ошибка экспорта лога: ${err.message}")
            }
        }
    }

    fun openLinkTorrentDialog(remote: RemoteServerBook) {
        val snap = settings.value
        val profile = snap.activeManagedServer
        if (profile == null) {
            _messages.tryEmit("Сначала настройте торрент-сервер в Настройках → Локации")
            return
        }
        linkSearchJob?.cancel()
        val initialQuery = (remote.matchedTitle ?: remote.name)
            .replace(Regex("\\[[^\\]]*]"), " ")
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace(Regex("[._/#—–-]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        _linkTorrentDialogState.value = LinkTorrentDialogState(
            isOpen = true,
            remote = remote,
            serverName = profile.name,
            isSearching = true,
            manualQuery = initialQuery,
        )
        linkSearchJob = viewModelScope.launch {
            val found = runCatching {
                container.remoteTorrentLinker.findCandidatesForRemoteBook(
                    remote = remote,
                    targetProfile = profile,
                    maxVerifyCount = 5,
                )
            }
            found.fold(
                onSuccess = { candidates ->
                    val autoRenameIds = candidates
                        .filter { c ->
                            val plan = c.folderPlan
                            plan != null &&
                                plan.needsFolderRename &&
                                !plan.supportsAutoRename &&
                                !plan.suggestedRenameName.isNullOrBlank()
                        }
                        .map { it.catalogBook.topicId }
                        .toSet()
                    _linkTorrentDialogState.value = _linkTorrentDialogState.value.copy(
                        isSearching = false,
                        candidates = candidates,
                        showManualSearch = candidates.isEmpty(),
                        renameOnServerTopicIds = autoRenameIds,
                    )
                },
                onFailure = { err ->
                    _linkTorrentDialogState.value = _linkTorrentDialogState.value.copy(
                        isSearching = false,
                        showManualSearch = true,
                        errorMessage = err.message ?: "Ошибка поиска раздач",
                    )
                },
            )
        }
    }

    fun toggleManualTorrentSearch() {
        val cur = _linkTorrentDialogState.value
        _linkTorrentDialogState.value = cur.copy(showManualSearch = !cur.showManualSearch)
    }

    fun updateManualTorrentQuery(query: String) {
        _linkTorrentDialogState.value = _linkTorrentDialogState.value.copy(manualQuery = query)
    }

    fun runManualTorrentSearch() {
        val cur = _linkTorrentDialogState.value
        val remote = cur.remote ?: return
        val profile = settings.value.activeManagedServer ?: return
        val cleanQuery = cur.manualQuery.trim()
        if (cleanQuery.isEmpty() || cur.isLinking) return

        linkSearchJob?.cancel()
        _linkTorrentDialogState.value = cur.copy(isSearching = true, errorMessage = null)
        linkSearchJob = viewModelScope.launch {
            val found = runCatching {
                container.remoteTorrentLinker.searchAndVerifyManualCandidates(
                    remote = remote,
                    userQuery = cleanQuery,
                    targetProfile = profile,
                    maxVerifyCount = 6,
                )
            }
            found.fold(
                onSuccess = { candidates ->
                    val autoRenameIds = candidates
                        .filter { c ->
                            val plan = c.folderPlan
                            plan != null &&
                                plan.needsFolderRename &&
                                !plan.supportsAutoRename &&
                                !plan.suggestedRenameName.isNullOrBlank()
                        }
                        .map { it.catalogBook.topicId }
                        .toSet()
                    _linkTorrentDialogState.value = _linkTorrentDialogState.value.copy(
                        isSearching = false,
                        candidates = candidates,
                        renameOnServerTopicIds = autoRenameIds,
                    )
                },
                onFailure = { err ->
                    _linkTorrentDialogState.value = _linkTorrentDialogState.value.copy(
                        isSearching = false,
                        errorMessage = err.message ?: "Ошибка поиска в каталоге",
                    )
                },
            )
        }
    }

    fun toggleRenameFolderOnServer(topicId: String) {
        val cur = _linkTorrentDialogState.value
        val next = if (topicId in cur.renameOnServerTopicIds) {
            cur.renameOnServerTopicIds - topicId
        } else {
            cur.renameOnServerTopicIds + topicId
        }
        _linkTorrentDialogState.value = cur.copy(renameOnServerTopicIds = next)
    }

    fun confirmLinkTorrentCandidate(candidate: TorrentLinkCandidate) {
        val state = _linkTorrentDialogState.value
        val remote = state.remote ?: return
        val profile = settings.value.activeManagedServer ?: return
        if (state.isLinking) return
        val renameOnServer = candidate.catalogBook.topicId in state.renameOnServerTopicIds

        viewModelScope.launch {
            _linkTorrentDialogState.value = state.copy(isLinking = true, errorMessage = null)
            val res = container.remoteTorrentLinker.linkRemoteBookToCandidate(
                remote = remote,
                candidate = candidate,
                profile = profile,
                renameFolderOnSmb = renameOnServer,
            )
            res.fold(
                onSuccess = { rec ->
                    _linkTorrentDialogState.value = LinkTorrentDialogState()
                    container.torrentStorageManager.syncTasks(profile.id)
                    if (renameOnServer) {
                        container.homeServerManager.refreshMatchingSourcesAfterUpload(
                            setOf(profile.smbShareUnc).filter { it.isNotBlank() }.toSet(),
                        )
                    } else {
                        container.homeServerManager.reloadCoversForAllSources()
                    }
                    val renamedNote = if (renameOnServer) " (папка переименована)" else ""
                    _messages.tryEmit("Привязано к ${profile.name}$renamedNote: «${rec.title}» (${rec.status.titleRu})")
                },
                onFailure = { err ->
                    _linkTorrentDialogState.value = _linkTorrentDialogState.value.copy(
                        isLinking = false,
                        errorMessage = err.message ?: "Не удалось подключить раздачу",
                    )
                },
            )
        }
    }

    fun dismissLinkTorrentDialog() {
        linkSearchJob?.cancel()
        _linkTorrentDialogState.value = LinkTorrentDialogState()
    }

    private fun collectUnlinkedRemoteBooksForActiveServer(): List<RemoteServerBook> {
        val activeSrv = settings.value.activeManagedServer
        val tasks = managedTasks.value
        val activeUncParsed = activeSrv?.smbShareUnc
            ?.takeIf { it.isNotBlank() }
            ?.let { SmbWatchConfig.parsePath(it) }
        val targetHostShare = activeUncParsed?.let {
            it.first.trim().lowercase() to it.second.trim().trim('\\', '/').lowercase()
        }

        val matchingLibs = libraryStates.value.values.filter { st ->
            if (targetHostShare == null) {
                true
            } else {
                val p = SmbWatchConfig.parsePath(st.profile.uncPath)
                p != null && (p.first.trim().lowercase() to p.second.trim().trim('\\', '/').lowercase()) == targetHostShare
            }
        }
        val primaryPool = buildList {
            if (matchingLibs.isNotEmpty()) {
                matchingLibs.forEach { addAll(it.books) }
            } else {
                libraryStates.value.values.forEach { addAll(it.books) }
            }
            addAll(remoteServerBooks.value)
        }
        val seenPaths = HashSet<String>()
        val liveForActive = activeSrv?.id?.let { liveServerTasks.value[it] }.orEmpty()
        return primaryPool
            .asSequence()
            .filter { book -> seenPaths.add(book.relativePath.lowercase()) }
            .filter { book ->
                !RemoteTorrentLinker.isLinkedToManagedTasks(
                    remote = book,
                    tasks = tasks,
                    activeServerId = activeSrv?.id,
                    liveTasks = liveForActive,
                    activeProfile = activeSrv,
                )
            }
            .sortedBy { it.name.lowercase() }
            .toList()
    }

    fun openBatchTorrentLinkDialog() {
        val activeSrv = settings.value.activeManagedServer
        if (activeSrv == null) {
            _messages.tryEmit("Сначала добавьте торрент-сервер в Настройках → Локации")
            return
        }
        viewModelScope.launch {
            _batchTorrentLinkState.value = BatchTorrentLinkState(
                isOpen = true,
                serverName = activeSrv.name,
                batchSize = 15,
                offset = 0,
                isScanning = true,
                currentBookName = "Получаю список раздач с сервера...",
            )
            container.torrentStorageManager.refreshLiveServerTasks(activeSrv.id)
            val pool = collectUnlinkedRemoteBooksForActiveServer()
            batchLinkUnlinkedPool = pool
            _batchTorrentLinkState.value = BatchTorrentLinkState(
                isOpen = true,
                serverName = activeSrv.name,
                batchSize = 15,
                offset = 0,
                totalUnlinked = pool.size,
                statusMessage = if (pool.isEmpty()) {
                    "Все книги в библиотеке уже привязаны (или раздаются на сервере), либо кэш библиотеки пуст"
                } else {
                    null
                },
            )
        }
    }

    fun setBatchTorrentLinkSize(size: Int) {
        _batchTorrentLinkState.value = _batchTorrentLinkState.value.copy(
            batchSize = size.coerceIn(5, 50),
            previews = emptyList(),
            statusMessage = null,
        )
    }

    fun nextBatchTorrentLinkChunk() {
        val cur = _batchTorrentLinkState.value
        val nextOffset = cur.offset + cur.batchSize
        if (nextOffset >= batchLinkUnlinkedPool.size) return
        _batchTorrentLinkState.value = cur.copy(
            offset = nextOffset,
            previews = emptyList(),
            statusMessage = null,
        )
        scanBatchTorrentLinkChunk()
    }

    fun scanBatchTorrentLinkChunk() {
        val activeSrv = settings.value.activeManagedServer ?: return
        val cur = _batchTorrentLinkState.value
        if (cur.isScanning || cur.isApplying) return
        val chunk = batchLinkUnlinkedPool.drop(cur.offset).take(cur.batchSize)
        if (chunk.isEmpty()) return

        batchLinkJob?.cancel()
        batchLinkJob = viewModelScope.launch {
            _batchTorrentLinkState.value = cur.copy(
                isScanning = true,
                scannedInBatch = 0,
                totalInBatch = chunk.size,
                currentBookName = chunk.first().name,
                previews = emptyList(),
                statusMessage = null,
            )
            val results = ArrayList<BatchTorrentLinkPreviewItem>(chunk.size)
            for ((idx, remote) in chunk.withIndex()) {
                _batchTorrentLinkState.value = _batchTorrentLinkState.value.copy(
                    scannedInBatch = idx,
                    currentBookName = remote.matchedTitle ?: remote.name,
                )
                val cands = runCatching {
                    container.remoteTorrentLinker.findCandidatesForRemoteBook(
                        remote = remote,
                        targetProfile = activeSrv,
                        maxVerifyCount = 3,
                    )
                }.getOrDefault(emptyList())
                val best = cands.firstOrNull()
                val warnSynology = best?.folderPlan?.needsFolderRename == true && !best.folderPlan.supportsAutoRename
                val autoSelect = best != null &&
                    best.structure != null &&
                    !warnSynology &&
                    (best.confidence == TorrentLinkMatchConfidence.EXACT ||
                        (best.confidence == TorrentLinkMatchConfidence.LIKELY && best.stats.sizeMatchRatio >= 0.85f))
                results += BatchTorrentLinkPreviewItem(
                    remote = remote,
                    bestCandidate = best,
                    selected = autoSelect,
                )
            }
            val matchedCount = results.count { it.selected }
            _batchTorrentLinkState.value = _batchTorrentLinkState.value.copy(
                isScanning = false,
                scannedInBatch = chunk.size,
                currentBookName = "",
                previews = results,
                statusMessage = "Найдено точных совпадений: $matchedCount из ${chunk.size}",
            )
        }
    }

    fun toggleBatchTorrentLinkSelection(remoteRelPath: String) {
        val cur = _batchTorrentLinkState.value
        val updated = cur.previews.map { item ->
            if (item.remote.relativePath == remoteRelPath) {
                item.copy(selected = !item.selected)
            } else {
                item
            }
        }
        _batchTorrentLinkState.value = cur.copy(previews = updated)
    }

    fun applySelectedBatchTorrentLinks() {
        val activeSrv = settings.value.activeManagedServer ?: return
        val cur = _batchTorrentLinkState.value
        if (cur.isScanning || cur.isApplying) return
        val targets = cur.previews.filter { it.selected && it.bestCandidate?.structure != null }
        if (targets.isEmpty()) return

        batchLinkJob?.cancel()
        batchLinkJob = viewModelScope.launch {
            _batchTorrentLinkState.value = cur.copy(isApplying = true, appliedCount = 0, statusMessage = null)
            var linkedOk = 0
            val linkedPaths = HashSet<String>()
            for ((idx, item) in targets.withIndex()) {
                val cand = item.bestCandidate ?: continue
                val res = container.remoteTorrentLinker.linkRemoteBookToCandidate(
                    remote = item.remote,
                    candidate = cand,
                    profile = activeSrv,
                )
                if (res.isSuccess) {
                    linkedOk++
                    linkedPaths += item.remote.relativePath.lowercase()
                }
                _batchTorrentLinkState.value = _batchTorrentLinkState.value.copy(
                    appliedCount = idx + 1,
                )
            }
            container.torrentStorageManager.syncTasks(activeSrv.id)
            container.homeServerManager.reloadCoversForAllSources()
            batchLinkUnlinkedPool = batchLinkUnlinkedPool.filterNot { it.relativePath.lowercase() in linkedPaths }
            val nextTotalSuccess = cur.linkedSuccessCount + linkedOk
            _batchTorrentLinkState.value = _batchTorrentLinkState.value.copy(
                isApplying = false,
                totalUnlinked = batchLinkUnlinkedPool.size,
                offset = _batchTorrentLinkState.value.offset.coerceAtMost((batchLinkUnlinkedPool.size - 1).coerceAtLeast(0)),
                previews = _batchTorrentLinkState.value.previews.filterNot { it.remote.relativePath.lowercase() in linkedPaths },
                linkedSuccessCount = nextTotalSuccess,
                statusMessage = "Привязано к «${activeSrv.name}»: $linkedOk (всего за сеанс: $nextTotalSuccess)",
            )
            _messages.tryEmit("Привязано раздач: $linkedOk из ${targets.size}")
        }
    }

    fun closeBatchTorrentLinkDialog() {
        batchLinkJob?.cancel()
        _batchTorrentLinkState.value = BatchTorrentLinkState()
        batchLinkUnlinkedPool = emptyList()
    }

    private fun resolvePrimaryStoragePath(treeUri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val directFile = File(docId)
        if (directFile.isAbsolute || docId.startsWith("\\\\")) {
            return directFile.absolutePath
        }
        val parts = docId.split(":", limit = 2)
        if (parts.isEmpty()) return null
        val volume = parts[0]
        val rel = parts.getOrNull(1).orEmpty()
        return if (volume.equals("primary", ignoreCase = true)) {
            val base = android.os.Environment.getExternalStorageDirectory().absolutePath
            if (rel.isBlank()) base else File(base, rel).absolutePath
        } else {
            null
        }
    }

    fun refreshBookRatings() {
        viewModelScope.launch {
            val all = container.userDatabase.getAllBookRatings()
            _bookRatings.value = all
            _bookRatingLookup.value = BookRatingLookup(all)
        }
    }

    fun setShowBookRatings(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setShowBookRatings(enabled)
        }
    }

    fun findSuggestedListenedAtMs(target: BookRatingTarget): Long {
        val existing = _bookRatingLookup.value.resolve(target)
        if (existing != null && existing.listenedAtMs > 0L) return existing.listenedAtMs
        if (target.suggestedListenedAtMs > 0L) return target.suggestedListenedAtMs

        val history = _playbackHistory.value
        if (history.isEmpty()) return 0L
        val cleanTopic = BookRatingResolver.canonicalTopicId(target.topicId)
        if (cleanTopic != null) {
            history.firstOrNull { it.bookId == cleanTopic && it.updatedAtMs > 0L }?.let { return it.updatedAtMs }
        }
        val normTargetTitle = BookRatingResolver.normalizeToken(target.title)
        val normTargetAuthor = BookRatingResolver.normalizeToken(target.author)
        if (normTargetTitle.length >= 4) {
            history.firstOrNull { rec ->
                rec.updatedAtMs > 0L &&
                    BookRatingResolver.normalizeToken(rec.title) == normTargetTitle &&
                    (normTargetAuthor.isEmpty() || rec.author.isBlank() || BookRatingResolver.normalizeToken(rec.author) == normTargetAuthor)
            }?.let { return it.updatedAtMs }
        }
        return 0L
    }

    fun saveBookRating(
        target: BookRatingTarget,
        rating: Int,
        listenedAtMs: Long? = null,
    ) {
        if (target.title.isBlank() || rating !in 1..5) return
        viewModelScope.launch {
            val nowMs = System.currentTimeMillis()
            val existing = _bookRatingLookup.value.resolve(target)
            val cleanTopic = BookRatingResolver.canonicalTopicId(target.topicId ?: existing?.topicId)
            val catalogBook = if (cleanTopic != null && (target.genres.isBlank() || target.performer.isBlank() || target.author.isBlank())) {
                runCatching { container.catalogRepository.getBookById(cleanTopic) }.getOrNull()
            } else {
                null
            }
            val effectiveAuthor = target.author
                .ifBlank { catalogBook?.author.orEmpty() }
                .ifBlank { existing?.author.orEmpty() }
            val effectiveTitle = target.title
                .ifBlank { catalogBook?.title.orEmpty() }
                .ifBlank { existing?.title.orEmpty() }
            val effectiveListenedAt = listenedAtMs ?: existing?.listenedAtMs?.takeIf { it > 0L } ?: findSuggestedListenedAtMs(target)
            val canonicalKey = BookRatingResolver.buildKey(cleanTopic, effectiveAuthor, effectiveTitle)

            val record = BookRatingRecord(
                ratingKey = canonicalKey,
                topicId = cleanTopic,
                rating = rating.coerceIn(1, 5),
                title = effectiveTitle,
                author = effectiveAuthor,
                performer = target.performer
                    .ifBlank { catalogBook?.performer.orEmpty() }
                    .ifBlank { existing?.performer.orEmpty() },
                genres = target.genres
                    .ifBlank {
                        catalogBook?.genres?.ifBlank {
                            com.rubooks.app.data.model.CatalogCategoryHelper.formatDisplayName(catalogBook.category)
                        }.orEmpty()
                    }
                    .ifBlank { existing?.genres.orEmpty() },
                series = target.series
                    .ifBlank { catalogBook?.series.orEmpty() }
                    .ifBlank { existing?.series.orEmpty() },
                releaseYear = target.releaseYear
                    .ifBlank { catalogBook?.releaseYear.orEmpty() }
                    .ifBlank { existing?.releaseYear.orEmpty() },
                duration = target.duration
                    .ifBlank { catalogBook?.duration.orEmpty() }
                    .ifBlank { existing?.duration.orEmpty() },
                coverPath = target.coverPath
                    ?: catalogBook?.localCoverFile?.absolutePath
                    ?: catalogBook?.coverUrl
                    ?: existing?.coverPath,
                listenedAtMs = effectiveListenedAt.coerceAtLeast(0L),
                ratedAtMs = existing?.ratedAtMs?.takeIf { it > 0L } ?: nowMs,
                updatedAtMs = nowMs,
            )
            container.userDatabase.upsertBookRating(record)
        }
    }

    fun deleteBookRating(ratingKey: String) {
        viewModelScope.launch {
            container.userDatabase.deleteBookRating(ratingKey)
        }
    }

    fun deleteBookRatingForTarget(target: BookRatingTarget) {
        val existing = _bookRatingLookup.value.resolve(target)
        val key = existing?.ratingKey ?: BookRatingResolver.buildKey(target.topicId, target.author, target.title)
        deleteBookRating(key)
    }

    fun clearAllBookRatings() {
        viewModelScope.launch {
            container.userDatabase.clearAllBookRatings()
            _messages.tryEmit("Все оценки книг удалены")
        }
    }

    fun resolveCoverModelForRating(record: BookRatingRecord): Any? {
        record.coverPath?.takeIf { it.isNotBlank() }?.let { path ->
            if (!path.startsWith("http://", ignoreCase = true) && !path.startsWith("https://", ignoreCase = true)) {
                val file = File(path)
                if (file.exists() && file.length() > 0L) return file
            }
        }
        val tid = BookRatingResolver.canonicalTopicId(record.topicId)
        if (tid != null && _catalogStats.value.coversDbCount > 0) {
            return CoversDbKey(tid)
        }
        val normTitle = BookRatingResolver.normalizeToken(record.title)
        _localBooks.value.firstOrNull { BookRatingResolver.normalizeToken(it.title) == normTitle && it.coverModel != null }
            ?.coverModel?.let { return it }
        remoteServerBooks.value.firstOrNull {
            BookRatingResolver.normalizeToken(it.matchedTitle ?: it.name) == normTitle && it.coverModel != null
        }?.coverModel?.let { return it }
        record.coverPath?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }?.let { return it }
        if (tid != null) {
            return CoversDbKey(tid)
        }
        return null
    }

    fun openRatedBookDetails(record: BookRatingRecord, onNotFound: () -> Unit = {}) {
        viewModelScope.launch {
            val tid = BookRatingResolver.canonicalTopicId(record.topicId)
            val direct = if (tid != null) {
                runCatching { container.catalogRepository.getBookById(tid) }.getOrNull()
            } else {
                null
            }
            val found = direct ?: run {
                val q = listOf(record.author, record.title).filter { it.isNotBlank() }.joinToString(" ").trim()
                if (q.isNotEmpty()) {
                    runCatching {
                        container.catalogRepository.searchBooks(
                            query = q,
                            category = null,
                            onlyWithMagnet = false,
                            onlyWithCover = false,
                            sortOrder = SortOrder.SEEDERS,
                            limit = 5,
                        ).books.firstOrNull {
                            BookRatingResolver.normalizeToken(it.title) == BookRatingResolver.normalizeToken(record.title)
                        }
                    }.getOrNull()
                } else {
                    null
                }
            }
            if (found != null) {
                openBookDetails(found)
            } else {
                onNotFound()
                _messages.tryEmit("Эта книга оценена вне базы каталога (или база не загружена)")
            }
        }
    }

    private suspend fun buildRatingsLlmExportBytesLocked(format: BookRatingsExportFormat): Pair<ByteArray, Int> {
        val ratings = container.userDatabase.getAllBookRatings().filter { it.rating in 1..5 }
        require(ratings.isNotEmpty()) { "Нет оценённых книг для экспорта" }
        val topicIds = ratings.mapNotNull { BookRatingResolver.canonicalTopicId(it.topicId) }.distinct()
        val catalogBooks = if (topicIds.isNotEmpty()) {
            runCatching { container.catalogRepository.getBooksByIds(topicIds) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        val enrichments = catalogBooks.associate { b ->
            b.topicId to CatalogBookExportEnrichment(
                topicId = b.topicId,
                author = b.author,
                performer = b.performer,
                genres = b.genres.ifBlank { com.rubooks.app.data.model.CatalogCategoryHelper.formatDisplayName(b.category) },
                series = b.series,
                releaseYear = b.releaseYear,
                duration = b.duration,
                rawDescription = b.description,
            )
        }
        val bytes = BookRatingsLlmExporter.buildExportBytes(
            format = format,
            records = ratings,
            enrichments = enrichments,
        )
        return bytes to ratings.size
    }

    fun exportBookRatingsForLlmToUri(uri: Uri, format: BookRatingsExportFormat) {
        viewModelScope.launch {
            runCatching {
                val (bytes, count) = withContext(Dispatchers.IO) {
                    val pair = buildRatingsLlmExportBytesLocked(format)
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(pair.first)
                        out.flush()
                    } ?: error("Не удалось открыть файл для записи")
                    pair
                }
                count to bytes.size
            }.onSuccess { (count, byteSize) ->
                val kb = String.format(java.util.Locale.US, "%.1f КБ", byteSize / 1024.0)
                _messages.tryEmit("Экспортировано книг: $count (${format.extension}, $kb)")
            }.onFailure { err ->
                _messages.tryEmit("Ошибка экспорта рейтинга: ${err.message}")
            }
        }
    }

    fun prepareBookRatingsShareFile(
        format: BookRatingsExportFormat,
        onReady: (File, BookRatingsExportFormat) -> Unit,
    ) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (bytes, _) = buildRatingsLlmExportBytesLocked(format)
                    val app = getApplication<Application>()
                    val dir = File(app.cacheDir, "ratings_exports").apply {
                        mkdirs()
                        listFiles()?.forEach { runCatching { it.delete() } }
                    }
                    val dateTag = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                    val target = File(dir, format.buildFileName(dateTag))
                    target.writeBytes(bytes)
                    target
                }
            }.onSuccess { file ->
                onReady(file, format)
            }.onFailure { err ->
                _messages.tryEmit("Ошибка подготовки файла: ${err.message}")
            }
        }
    }
}
