package com.rubooks.app.ui

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rubooks.app.BuildConfig
import com.rubooks.app.RuBooksApp
import com.rubooks.app.data.catalog.CatalogRawFields
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.SavedSeederCheck
import com.rubooks.app.data.torrents.ClientDiagnostics
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.data.torrents.DuplicateInLegacyException
import com.rubooks.app.data.torrents.ManagedServerProfile
import com.rubooks.app.data.torrents.MissingValuePolicyConfig
import com.rubooks.app.data.torrents.PathTemplate
import com.rubooks.app.data.torrents.ServerDiagnosticsReport
import com.rubooks.app.data.model.BatchAvailabilityState
import com.rubooks.app.data.model.CatalogBook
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

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory: StateFlow<String?> = _selectedCategory.asStateFlow()

    private val _onlyWithMagnet = MutableStateFlow(true)
    val onlyWithMagnet: StateFlow<Boolean> = _onlyWithMagnet.asStateFlow()

    private val _onlyWithCover = MutableStateFlow(false)
    val onlyWithCover: StateFlow<Boolean> = _onlyWithCover.asStateFlow()

    private val _sortOrder = MutableStateFlow(SortOrder.SEEDERS)
    val sortOrder: StateFlow<SortOrder> = _sortOrder.asStateFlow()

    private val _sortAscending = MutableStateFlow(false)
    val sortAscending: StateFlow<Boolean> = _sortAscending.asStateFlow()

    private val _searchScope = MutableStateFlow(CatalogSearchScope.ALL)
    val searchScope: StateFlow<CatalogSearchScope> = _searchScope.asStateFlow()

    private val _catalogBooks = MutableStateFlow<List<CatalogBook>>(emptyList())
    val catalogBooks: StateFlow<List<CatalogBook>> = _catalogBooks.asStateFlow()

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

    private val _playbackHistory = MutableStateFlow<List<BookProgressRecord>>(emptyList())
    val playbackHistory: StateFlow<List<BookProgressRecord>> = _playbackHistory.asStateFlow()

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

    private val _appUpdateState = MutableStateFlow(com.rubooks.app.data.model.AppUpdateState())
    val appUpdateState: StateFlow<com.rubooks.app.data.model.AppUpdateState> = _appUpdateState.asStateFlow()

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
    val isSyncingManagedTasks: StateFlow<Boolean> = container.torrentStorageManager.isSyncing

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var searchJob: Job? = null
    private var loadMoreJob: Job? = null
    private var batchCheckJob: Job? = null
    private var autoCheckAttemptedThisSession = false
    private var appAutoCheckAttemptedThisSession = false

    init {
        container.homeServerManager.setOnLibraryUpdatedListener { refreshLibrary() }
        container.homeServerManager.start()
        container.torrentStorageManager.start()
        refreshAll()
        viewModelScope.launch {
            _liveSeederChecks.value = container.userDatabase.getAllSeederChecks()
        }
        viewModelScope.launch {
            refreshPlaybackHistory()
            container.userDatabase.progressChanged.collect {
                refreshPlaybackHistory()
            }
        }
        container.torrentEngine.ensureStarted()
        observeActiveTorrentForStreaming()
        onAppResumed()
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

    fun refreshAll() {
        viewModelScope.launch {
            val preferredQuality = container.settingsRepository.getSnapshot().preferredCoversQuality
            container.catalogRepository.setPreferredCoversQuality(preferredQuality)
            container.catalogRepository.reload()
            _catalogStats.value = container.catalogRepository.getStats()
            container.imageLoader.memoryCache?.clear()
            refreshCatalogLinkedUi()
        }
    }

    private suspend fun refreshCatalogLinkedUi() {
        container.torrentStorageManager.reloadTasksFromDb()
        container.homeServerManager.reloadTrackedFromDb()
        runSearch(immediate = true)
        refreshLibrary()
        container.homeServerManager.reloadCoversForAllSources()
    }

    fun updateSearchQuery(q: String) {
        _searchQuery.value = q
        runSearch(immediate = false)
    }

    fun selectCategory(cat: String?) {
        _selectedCategory.value = cat
        runSearch(immediate = true)
    }

    fun toggleOnlyWithMagnet() {
        _onlyWithMagnet.value = !_onlyWithMagnet.value
        runSearch(immediate = true)
    }

    fun toggleOnlyWithCover() {
        _onlyWithCover.value = !_onlyWithCover.value
        runSearch(immediate = true)
    }

    fun setSortOrder(order: SortOrder) {
        _sortOrder.value = order
        _sortAscending.value = (order == SortOrder.TITLE || order == SortOrder.PERFORMER)
        runSearch(immediate = true)
    }

    fun toggleSortDirection() {
        _sortAscending.value = !_sortAscending.value
        runSearch(immediate = true)
    }

    fun setSearchScope(scope: CatalogSearchScope) {
        _searchScope.value = scope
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
                )
                _catalogBooks.value = res.books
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
                    val nextPage = res.books.filterNot { existingIds.contains(it.topicId) }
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

    fun startDownload(book: CatalogBook) {
        viewModelScope.launch {
            val res = container.torrentEngine.startBookDownload(book)
            if (res.isSuccess) {
                _messages.tryEmit("Загрузка «${book.title.take(32)}» начата. Когда 1-й файл скачается, можно сразу слушать!")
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

    fun onAppResumed() {
        viewModelScope.launch {
            val switched = container.homeServerManager.autoSwitchServersIfNeeded(force = false)
            if (!switched.isNullOrBlank()) {
                _messages.tryEmit(switched)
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
            _appUpdateState.value = current.copy(
                isChecking = true,
                errorMessage = null,
                statusMessage = if (isAutomatic) current.statusMessage else "Проверяю версию на GitHub...",
            )
            val res = container.appUpdater.fetchLatestAppRelease()
            if (res.isSuccess) {
                container.settingsRepository.setLastAppUpdateCheckMs(System.currentTimeMillis())
                val rel = res.getOrNull()
                if (rel == null) {
                    _appUpdateState.value = _appUpdateState.value.copy(
                        isChecking = false,
                        hasUpdate = false,
                        statusMessage = if (isAutomatic) null else "На GitHub пока нет опубликованного APK-релиза",
                    )
                    return@launch
                }
                val isNewer = com.rubooks.app.data.model.AppVersionComparator.isRemoteNewer(
                    remoteTagOrVersion = rel.tagName,
                    currentVersionName = com.rubooks.app.BuildConfig.VERSION_NAME,
                )
                val cachedApk = _appUpdateState.value.downloadedApkPath?.takeIf { path ->
                    val f = File(path)
                    f.exists() && f.name.contains(rel.versionName)
                }
                _appUpdateState.value = _appUpdateState.value.copy(
                    isChecking = false,
                    availableRelease = rel,
                    hasUpdate = isNewer,
                    downloadedApkPath = if (isNewer) cachedApk else null,
                    statusMessage = if (isNewer) {
                        "Доступно обновление ${rel.tagName}"
                    } else if (isAutomatic) {
                        null
                    } else {
                        "Установлена актуальная версия ${com.rubooks.app.BuildConfig.VERSION_NAME}"
                    },
                )
            } else {
                _appUpdateState.value = _appUpdateState.value.copy(
                    isChecking = false,
                    errorMessage = if (isAutomatic) null else (res.exceptionOrNull()?.message ?: "Не удалось проверить GitHub"),
                    statusMessage = if (isAutomatic) _appUpdateState.value.statusMessage else null,
                )
            }
        }
    }

    fun downloadAndInstallAppUpdate() {
        val cur = _appUpdateState.value
        if (cur.isDownloading) return
        val existingPath = cur.downloadedApkPath
        if (!existingPath.isNullOrBlank() && File(existingPath).exists()) {
            installDownloadedApk()
            return
        }
        viewModelScope.launch {
            val rel = _appUpdateState.value.availableRelease ?: run {
                _appUpdateState.value = _appUpdateState.value.copy(isChecking = true, errorMessage = null)
                val fetched = container.appUpdater.fetchLatestAppRelease().getOrElse { err ->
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
                    errorMessage = "APK-файл в релизах GitHub не найден",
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
            val dlRes = container.appUpdater.downloadApk(rel) { dl, total, speed ->
                _appUpdateState.value = _appUpdateState.value.copy(
                    isDownloading = true,
                    downloadedBytes = dl,
                    totalBytes = total,
                    speedBytesPerSec = speed,
                    availableRelease = rel,
                )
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
            val saved = container.userDatabase.getAllProgress()[bookId]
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
            )
            container.playerController.playLocalBook(book, book.lastChapterIndex, book.lastPositionMs)
        }
    }

    fun refreshPlaybackHistory() {
        viewModelScope.launch {
            _playbackHistory.value = container.userDatabase.getPlaybackHistory()
        }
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
                        it.relativePath == record.folderPath || it.relativePath == parsedRelPath
                    }
                    ?: libraryStates.value.values.asSequence()
                        .flatMap { it.books.asSequence() }
                        .firstOrNull { it.relativePath == record.folderPath || it.relativePath == parsedRelPath }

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
                        task.smbRelativePath == record.folderPath ||
                            task.smbRelativePath == parsedRelPath ||
                            record.folderPath.endsWith(task.smbRelativePath.ifBlank { "\u0000" })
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

                _messages.tryEmit("Книга не найдена на сервере или в кэше. Подключитесь к Wi-Fi и обновите список")
                return@launch
            }

            if (_localBooks.value.isEmpty()) {
                val snap = container.settingsRepository.getSnapshot()
                _localBooks.value = container.libraryScanner.scanBooks(
                    extraFolders = snap.extraLibraryFolders.toList(),
                    downloadFolderPath = snap.downloadFolderPath,
                )
            }
            val currentLocal = _localBooks.value
            val localMatch = currentLocal.firstOrNull {
                it.id == record.bookId || it.folderPath == record.folderPath || it.matchedTopicId == record.bookId
            } ?: currentLocal.firstOrNull {
                record.title.isNotBlank() &&
                    it.title.equals(record.title, ignoreCase = true) &&
                    (record.author.isBlank() || it.author.equals(record.author, ignoreCase = true))
            }

            if (localMatch == null) {
                _messages.tryEmit("Книга не найдена на устройстве")
                return@launch
            }
            val chapterIdx = record.lastChapterIndex.coerceIn(0, (localMatch.chapters.size - 1).coerceAtLeast(0))
            val posMs = record.lastPositionMs.coerceAtLeast(0L)
            container.playerController.playLocalBook(
                book = localMatch,
                startChapter = chapterIdx,
                startPositionMs = posMs,
                autoPlay = true,
            )
            onReady()
        }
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

    fun clearAllHistory() {
        viewModelScope.launch {
            val deleted = container.userDatabase.clearAllProgress()
            if (deleted > 0) {
                _messages.tryEmit("История прослушиваний очищена ($deleted)")
            }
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

    fun refreshLibrary() {
        viewModelScope.launch {
            val snap = container.settingsRepository.getSnapshot()
            val scanned = container.libraryScanner.scanBooks(
                extraFolders = snap.extraLibraryFolders.toList(),
                downloadFolderPath = snap.downloadFolderPath,
            )
            _localBooks.value = scanned
            container.playerController.refreshActiveBookFromLibrary(scanned)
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
                val hasIncrementalUpdates = hasDb && rel.hasPendingPatches
                // When the base database is already installed, catalog update checks target UPDATES, not BASE re-downloads.
                val hasFullBaseUpdate = !hasDb && rel.catalogUrl.isNotBlank()
                val hasSelectedCovers = rel.coversAssetFor(snap.preferredCoversQuality) != null
                val hasIncompleteCovers = hasDb && currentStats.coversDbCount in 1..999
                val hasCoversUpdate = (hasSelectedCovers || rel.hasAnyCovers) && (!hasDb || currentStats.coversDbCount == 0 || hasIncompleteCovers)
                val msg = when {
                    hasIncrementalUpdates -> {
                        val ids = rel.pendingPatches.joinToString(", ") { it.entry.id }
                        val booksPart = if (rel.pendingTopicsCount > 0) " (+${rel.pendingTopicsCount} кн.)" else ""
                        "Доступно обновление (UPDATES): $ids$booksPart"
                    }
                    hasFullBaseUpdate -> "Доступна полная база (${rel.tagName})"
                    hasIncompleteCovers && hasCoversUpdate -> "Неполная база обложек (${currentStats.coversDbCount} шт.) — скачайте обложки (${rel.tagName})"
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

    fun setDownloadFolderFromTreeUri(uri: Uri) {
        val resolved = resolvePrimaryStoragePath(uri)
        if (resolved == null) {
            _messages.tryEmit("Выберите папку во внутренней памяти устройства")
            return
        }
        viewModelScope.launch {
            container.settingsRepository.setDownloadFolder(resolved)
            _messages.tryEmit("Папка загрузок: $resolved")
        }
    }

    fun addExtraLibraryFolderFromTreeUri(uri: Uri) {
        val resolved = resolvePrimaryStoragePath(uri)
        if (resolved == null) {
            _messages.tryEmit("Не удалось получить путь к папке")
            return
        }
        viewModelScope.launch {
            container.settingsRepository.addExtraLibraryFolder(resolved)
            refreshLibrary()
            _messages.tryEmit("Папка добавлена: $resolved")
        }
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
            val deleted = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                val protectedRoots = buildProtectedRoots(snap)
                var count = 0
                for (book in books) {
                    var bookDeletedAny = false
                    for (ch in book.chapters) {
                        if (deleteFileRobust(app, File(ch.filePath))) {
                            bookDeletedAny = true
                        }
                    }
                    val bookDir = File(book.folderPath)
                    val isRoot = runCatching { bookDir.canonicalPath }.getOrDefault(bookDir.absolutePath) in protectedRoots
                    if (!isRoot && bookDir.exists() && bookDir.isDirectory) {
                        cleanupBookDirIfEmptyOfAudio(app, bookDir)
                        bookDeletedAny = true
                    } else if (book.coverModel is File && book.coverModel.parentFile?.absolutePath == bookDir.absolutePath) {
                        runCatching { book.coverModel.delete() }
                    }
                    if (bookDeletedAny) {
                        container.userDatabase.onLocalBookDeleted(book.id, book.folderPath)
                        count++
                    }
                }
                count
            }
            refreshLibrary()
            container.homeServerManager.reloadTrackedFromDb()
            _messages.tryEmit(if (deleted > 0) "Удалено книг: $deleted" else "Не удалось удалить выбранные книги")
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
                        val movedOk = runCatching {
                            if (canDirectDest) {
                                destDir.mkdirs()
                                val dstFile = File(destDir, srcFile.name)
                                if (!srcFile.renameTo(dstFile)) {
                                    srcFile.inputStream().buffered().use { inp ->
                                        dstFile.outputStream().buffered().use { out ->
                                            inp.copyTo(out)
                                            out.flush()
                                        }
                                    }
                                    deleteFileRobust(app, srcFile)
                                }
                            } else {
                                com.rubooks.app.data.settings.StorageAccessHelper.writeFileViaMediaStore(
                                    context = app,
                                    rootSpec = destMediaSpec!!,
                                    relSubDir = "",
                                    fileName = srcFile.name,
                                ) { out ->
                                    srcFile.inputStream().buffered().use { inp ->
                                        inp.copyTo(out)
                                    }
                                }
                                deleteFileRobust(app, srcFile)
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
                                deleteFileRobust(app, srcCover)
                            }
                        }
                    }

                    if (srcCanon !in protectedRoots) {
                        cleanupBookDirIfEmptyOfAudio(app, srcDir)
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

    private fun deleteFileRobust(app: Application, file: File): Boolean {
        if (!file.exists()) return true
        if (runCatching { file.delete() }.getOrDefault(false)) return true
        if (!file.exists()) return true
        // Scoped Storage fallback via MediaStore
        val path = file.absolutePath
        for (uri in listOf(
            android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            android.provider.MediaStore.Files.getContentUri("external"),
        )) {
            val rows = runCatching {
                app.contentResolver.delete(uri, "_data = ?", arrayOf(path))
            }.getOrDefault(0)
            if (rows > 0 || !file.exists()) return true
        }
        return !file.exists()
    }

    private fun cleanupBookDirIfEmptyOfAudio(app: Application, dir: File) {
        if (!dir.exists() || !dir.isDirectory) return
        val hasAudio = dir.walkTopDown().any { it.isFile && com.rubooks.app.data.library.AudioFileFormats.isAudioFile(it.name) }
        if (hasAudio) return
        dir.listFiles()?.forEach { child ->
            if (child.isFile) {
                deleteFileRobust(app, child)
            } else if (child.isDirectory) {
                cleanupBookDirIfEmptyOfAudio(app, child)
            }
        }
        runCatching { dir.delete() }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            container.settingsRepository.setWifiOnly(enabled)
            container.torrentEngine.onPolicyChanged()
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
                val jsonText = container.settingsRepository.exportSettingsToJson(
                    appVersionName = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                    playbackHistory = history,
                )
                withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(jsonText.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("Не удалось открыть файл для записи")
                }
                history.size
            }.onSuccess { historyCount ->
                val msg = if (historyCount > 0) {
                    "Настройки и история ($historyCount) экспортированы в JSON"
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
                summary
            }.onSuccess { summary ->
                val updated = container.settingsRepository.getSnapshot()
                container.playerController.setPlaybackSpeed(updated.playbackSpeed)
                _onboardingReopened.value = false
                refreshLibrary()
                refreshPlaybackHistory()
                container.homeServerManager.onActiveServerChanged()
                val srvPart = if (summary.serverCount > 0) "серверов: ${summary.serverCount}" else "без серверов"
                val libPart = if (summary.libraryCount > 0) ", библиотек: ${summary.libraryCount}" else ""
                val foldersPart = if (summary.extraFolderCount > 0) ", доп. папок: ${summary.extraFolderCount}" else ""
                val historyPart = if (summary.historyCount > 0) ", история: ${summary.historyCount}" else ""
                _messages.tryEmit("Настройки импортированы ($srvPart$libPart$foldersPart$historyPart)")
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

    private fun resolvePrimaryStoragePath(treeUri: Uri): String? {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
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
}
