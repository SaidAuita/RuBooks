package com.rubooks.app.ui

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.rubooks.app.RuBooksApp
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LiveSeedersResult
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.model.SmbTestState
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.model.TorrentDownloadItem
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.player.PlayerUiState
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

    private val _catalogBooks = MutableStateFlow<List<CatalogBook>>(emptyList())
    val catalogBooks: StateFlow<List<CatalogBook>> = _catalogBooks.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _selectedBook = MutableStateFlow<CatalogBook?>(null)
    val selectedBook: StateFlow<CatalogBook?> = _selectedBook.asStateFlow()

    private val _liveSeeders = MutableStateFlow<LiveSeedersResult?>(null)
    val liveSeeders: StateFlow<LiveSeedersResult?> = _liveSeeders.asStateFlow()

    private val _localBooks = MutableStateFlow<List<LocalBook>>(emptyList())
    val localBooks: StateFlow<List<LocalBook>> = _localBooks.asStateFlow()

    private val _smbTestStatus = MutableStateFlow(SmbTestState())
    val smbTestStatus: StateFlow<SmbTestState> = _smbTestStatus.asStateFlow()

    private val _completedSmbTestStatus = MutableStateFlow(SmbTestState())
    val completedSmbTestStatus: StateFlow<SmbTestState> = _completedSmbTestStatus.asStateFlow()

    private val _sendingToHomeTopicIds = MutableStateFlow<Set<String>>(emptySet())
    val sendingToHomeTopicIds: StateFlow<Set<String>> = _sendingToHomeTopicIds.asStateFlow()

    val homeTrackedBooks: StateFlow<List<HomeTrackedBook>> = container.homeServerManager.trackedBooks
    val remoteServerBooks: StateFlow<List<RemoteServerBook>> = container.homeServerManager.remoteBooks
    val smbCopyJobs: StateFlow<List<SmbCopyProgress>> = container.homeServerManager.copyJobs
    val isCheckingHomeServer: StateFlow<Boolean> = container.homeServerManager.isChecking
    val homeServerError: StateFlow<String?> = container.homeServerManager.lastError

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var searchJob: Job? = null

    init {
        container.homeServerManager.setOnLibraryUpdatedListener { refreshLibrary() }
        container.homeServerManager.start()
        refreshAll()
        container.torrentEngine.ensureStarted()
        observeActiveTorrentForStreaming()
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
            container.catalogRepository.reload()
            _catalogStats.value = container.catalogRepository.getStats()
            runSearch(immediate = true)
            refreshLibrary()
        }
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
        runSearch(immediate = true)
    }

    private fun runSearch(immediate: Boolean) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (!immediate) delay(220L)
            _isSearching.value = true
            try {
                _catalogBooks.value = container.catalogRepository.searchBooks(
                    query = _searchQuery.value,
                    category = _selectedCategory.value,
                    onlyWithMagnet = _onlyWithMagnet.value,
                    onlyWithCover = _onlyWithCover.value,
                    sortOrder = _sortOrder.value,
                    limit = 100,
                )
            } finally {
                _isSearching.value = false
            }
        }
    }

    fun openBookDetails(book: CatalogBook) {
        _selectedBook.value = book
        _liveSeeders.value = null
    }

    fun closeBookDetails() {
        _selectedBook.value = null
        _liveSeeders.value = null
    }

    fun checkLiveSeeders(book: CatalogBook) {
        val magnet = book.magnetUrl
        if (magnet.isNullOrBlank()) {
            _liveSeeders.value = LiveSeedersResult(0, 0, error = "У книги нет magnet-ссылки в базе")
            return
        }
        viewModelScope.launch {
            _liveSeeders.value = LiveSeedersResult(0, 0, isChecking = true)
            _liveSeeders.value = container.seederChecker.checkMagnetSeeders(magnet)
        }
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
            _sendingToHomeTopicIds.value = _sendingToHomeTopicIds.value + book.topicId
            try {
                val res = container.watchFolderExporter.exportToWatchFolder(book)
                if (res.isSuccess) {
                    container.homeServerManager.reloadTrackedFromDb()
                    _messages.tryEmit("Отправлено на домашнюю раздачу: ${res.getOrNull()}")
                } else {
                    _messages.tryEmit("Ошибка отправки: ${res.exceptionOrNull()?.message}")
                }
            } finally {
                _sendingToHomeTopicIds.value = _sendingToHomeTopicIds.value - book.topicId
            }
        }
    }

    fun fetchReadyBookFromServer(book: CatalogBook) {
        viewModelScope.launch {
            val remote = remoteServerBooks.value.firstOrNull { it.matchedTopicId == book.topicId }
            if (remote != null) {
                copyRemoteBookToPhone(remote)
                return@launch
            }
            val checkRes = container.homeServerManager.checkCompletedFolder(notifyNewReady = false)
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

    fun refreshHomeServer() {
        viewModelScope.launch {
            val res = container.homeServerManager.checkCompletedFolder(notifyNewReady = false)
            if (res.isSuccess) {
                _messages.tryEmit("Проверено книг на сервере: ${res.getOrDefault(0)}")
            } else {
                _messages.tryEmit(res.exceptionOrNull()?.message ?: "Ошибка проверки сервера")
            }
        }
    }

    fun removeTrackedHomeBook(topicId: String) {
        viewModelScope.launch { container.homeServerManager.removeTrackedBook(topicId) }
    }

    fun pauseTorrent(hash: String) = container.torrentEngine.pause(hash)
    fun resumeTorrent(hash: String) = container.torrentEngine.resume(hash)
    fun deleteTorrent(hash: String) {
        container.torrentEngine.remove(hash, deleteFiles = true)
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
        container.playerController.playOrUpdateFromTorrent(item)
    }

    fun refreshLibrary() {
        viewModelScope.launch {
            val extra = container.settingsRepository.getSnapshot().extraLibraryFolders.toList()
            _localBooks.value = container.libraryScanner.scanBooks(extra)
        }
    }

    fun playLocalBook(book: LocalBook, chapterIndex: Int = book.lastChapterIndex) {
        val pos = if (chapterIndex == book.lastChapterIndex) book.lastPositionMs else 0L
        container.playerController.playLocalBook(book, chapterIndex, pos)
    }

    fun togglePlayPause() = container.playerController.togglePlayPause()
    fun seekTo(ms: Long) = container.playerController.seekTo(ms)
    fun seekRelative(deltaMs: Long) = container.playerController.seekRelative(deltaMs)
    fun selectChapter(idx: Int) = container.playerController.selectChapter(idx)

    fun setPlaybackSpeed(speed: Float) {
        container.playerController.setPlaybackSpeed(speed)
        viewModelScope.launch { container.settingsRepository.setPlaybackSpeed(speed) }
    }

    fun importCatalogDb(uri: Uri) {
        viewModelScope.launch {
            _messages.tryEmit("Импортирую базу данных...")
            val res = container.catalogRepository.importDatabaseFromUri(uri)
            if (res.isSuccess) {
                _catalogStats.value = res.getOrThrow()
                runSearch(immediate = true)
                _messages.tryEmit("База импортирована: ${res.getOrThrow().totalBooks} книг")
            } else {
                _messages.tryEmit("Ошибка импорта: ${res.exceptionOrNull()?.message}")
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

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch { container.settingsRepository.setWifiOnly(enabled) }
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
