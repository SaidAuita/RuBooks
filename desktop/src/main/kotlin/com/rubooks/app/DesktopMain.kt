package com.rubooks.app

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdateAlt
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.BookRatingsExportFormat
import com.rubooks.app.data.model.LibraryBrowserMode
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.TorrentStateLabel
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.desktop.DesktopBackDispatcher
import com.rubooks.app.desktop.Windows11WindowIntegration
import com.rubooks.app.ui.MainViewModel
import com.rubooks.app.ui.components.BatchTorrentLinkDialog
import com.rubooks.app.ui.components.BookRatingsUiContext
import com.rubooks.app.ui.components.BrowserModeTopBarActions
import com.rubooks.app.ui.components.ExpandTitlesTopBarButton
import com.rubooks.app.ui.components.LinkRemoteTorrentDialog
import com.rubooks.app.ui.components.LocalBookRatingsUi
import com.rubooks.app.ui.components.LocalShowCovers
import com.rubooks.app.ui.components.RateBookDialog
import com.rubooks.app.ui.screens.AlertHitsHistoryDialog
import com.rubooks.app.ui.screens.BookDetailSheet
import com.rubooks.app.ui.screens.CatalogScreen
import com.rubooks.app.ui.screens.CatalogUpdateHistoryDialog
import com.rubooks.app.ui.screens.DownloadsScreen
import com.rubooks.app.ui.screens.FullPlayerSheet
import com.rubooks.app.ui.screens.LibraryScreen
import com.rubooks.app.ui.screens.MiniPlayerBar
import com.rubooks.app.ui.screens.PlaybackHistorySheet
import com.rubooks.app.ui.screens.onboarding.OnboardingFlowScreen
import com.rubooks.app.ui.screens.settings.SettingsNavRoot
import com.rubooks.app.ui.screens.settings.SettingsSection
import com.rubooks.app.ui.theme.RuBooksTheme
import kotlinx.coroutines.runBlocking
import java.awt.Desktop
import java.awt.Dimension
import java.awt.KeyboardFocusManager
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.swing.text.JTextComponent

fun main() {
    runCatching {
        val consoleLog = File(DesktopPaths.filesDir, "rubooks_console.log")
        if (consoleLog.exists() && consoleLog.length() > 512 * 1024L) {
            consoleLog.delete()
        }
        val ps = java.io.PrintStream(java.io.FileOutputStream(consoleLog, true), true, Charsets.UTF_8)
        System.setOut(ps)
        System.setErr(ps)
    }
    Windows11WindowIntegration.configureSystemLookAndFeel()
    val app = RuBooksApp().apply { onCreate() }
    val viewModel = MainViewModel(app)

    val mediaKeyListener = com.rubooks.app.desktop.WindowsMediaKeyListener(
        hasActiveBook = { viewModel.playerState.value.hasActiveBook },
        onPlayPause = { viewModel.togglePlayPause() },
        onStop = {
            if (viewModel.playerState.value.isPlaying) {
                viewModel.togglePlayPause()
            }
        },
        onNextTrack = {
            val st = viewModel.playerState.value
            val next = st.currentChapterIndex + 1
            if (next in st.chapters.indices) {
                viewModel.selectChapter(next)
            } else {
                viewModel.seekRelative(30_000L)
            }
        },
        onPrevTrack = {
            val st = viewModel.playerState.value
            if (st.positionMs > 5_000L) {
                viewModel.seekTo(0L)
            } else {
                val prev = st.currentChapterIndex - 1
                if (prev in st.chapters.indices) {
                    viewModel.selectChapter(prev)
                } else {
                    viewModel.seekTo(0L)
                }
            }
        },
    ).apply { start() }

    Runtime.getRuntime().addShutdownHook(
        Thread({
            runCatching { mediaKeyListener.stop() }
            runCatching {
                if (app.container.playerController.shouldPersistOnExit()) {
                    runBlocking { app.container.playerController.persistCurrentPositionNow() }
                }
            }
            runCatching { app.container.playerController.shutdown() }
            runCatching { app.container.torrentEngine.shutdown() }
        }, "RuBooks-ShutdownHook"),
    )

    application {
        val windowState = rememberWindowState(
            placement = WindowPlacement.Floating,
            position = WindowPosition.Aligned(Alignment.Center),
            size = DpSize(1280.dp, 860.dp),
        )
        val trayState = rememberTrayState()
        var isWindowVisible by remember { mutableStateOf(true) }
        val iconPainter = painterResource("rubooks_icon.png")

        val playerState by viewModel.playerState.collectAsState()
        val downloads by viewModel.downloads.collectAsState()
        val appUpdateState by viewModel.appUpdateState.collectAsState()
        val activeDownloadsCount = downloads.count {
            it.state == TorrentStateLabel.DOWNLOADING || it.state == TorrentStateLabel.METADATA
        }

        var lastNotifiedUpdateTag by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(appUpdateState.hasUpdate, appUpdateState.availableRelease?.tagName) {
            val rel = appUpdateState.availableRelease
            if (appUpdateState.hasUpdate && rel != null && lastNotifiedUpdateTag != rel.tagName) {
                lastNotifiedUpdateTag = rel.tagName
                runCatching {
                    trayState.sendNotification(
                        Notification(
                            title = "Доступно обновление RuBooks ${rel.tagName}",
                            message = "Нажмите «Обновить» в окне или в трее — приложение обновится и перезапустится автоматически.",
                            type = Notification.Type.Info,
                        ),
                    )
                }
            }
        }

        val performCleanExit: () -> Unit = {
            runCatching { mediaKeyListener.stop() }
            runCatching {
                // Сохраняем и пушим позицию при выходе ТОЛЬКО если книга реально играла или сдвинулась.
                // Если книга просто висела на паузе со вчерашнего дня — не трогаем updatedAtMs и не затираем свежую синхронизацию!
                if (app.container.playerController.shouldPersistOnExit()) {
                    runBlocking {
                        app.container.playerController.persistCurrentPositionNow()
                        if (app.container.settingsRepository.getSnapshot().historySyncEnabled) {
                            kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                                app.container.historySyncManager.syncNow(
                                    pushLocal = true,
                                    pullRemote = true,
                                    forceHostProbe = false,
                                )
                            }
                        }
                    }
                }
            }
            runCatching { app.container.playerController.shutdown() }
            runCatching { app.container.torrentEngine.shutdown() }
            exitApplication()
        }

        DisposableEffect(Unit) {
            app.container.appUpdater.onSeamlessRestartRequested = {
                javax.swing.SwingUtilities.invokeLater { performCleanExit() }
            }
            onDispose {
                app.container.appUpdater.onSeamlessRestartRequested = null
            }
        }

        Tray(
            icon = iconPainter,
            state = trayState,
            tooltip = buildString {
                append("RuBooks v${BuildConfig.VERSION_NAME}")
                if (appUpdateState.hasUpdate && appUpdateState.availableRelease != null) {
                    append(" • Доступно обновление ${appUpdateState.availableRelease!!.tagName}")
                }
                if (playerState.hasActiveBook) {
                    append(" • ")
                    append(if (playerState.isPlaying) "▶ " else "⏸ ")
                    append(playerState.title.take(40))
                }
                if (activeDownloadsCount > 0) {
                    append(" • Загрузок: $activeDownloadsCount")
                }
            },
            onAction = {
                isWindowVisible = true
            },
            menu = {
                if (appUpdateState.hasUpdate && appUpdateState.availableRelease != null) {
                    val rel = appUpdateState.availableRelease!!
                    Item(
                        if (appUpdateState.isDownloading) {
                            "Загрузка обновления ${rel.tagName} (${(appUpdateState.progress * 100f).toInt()}%)..."
                        } else {
                            "⬆ Обновить до ${rel.tagName} (автоперезапуск)"
                        },
                    ) {
                        if (!appUpdateState.isDownloading) {
                            viewModel.downloadAndInstallAppUpdate()
                        }
                    }
                    Separator()
                }
                Item("Открыть RuBooks") {
                    isWindowVisible = true
                }
                if (playerState.hasActiveBook) {
                    Item(if (playerState.isPlaying) "Пауза (${playerState.title.take(28)})" else "Продолжить прослушивание") {
                        viewModel.togglePlayPause()
                    }
                }
                Item("Открыть папку данных") {
                    runCatching {
                        if (Desktop.isDesktopSupported()) {
                            Desktop.getDesktop().open(DesktopPaths.appDataRoot)
                        }
                    }
                }
                Separator()
                Item("Выход") {
                    performCleanExit()
                }
            },
        )

        if (isWindowVisible) {
            Window(
                onCloseRequest = {
                    // Если идёт загрузка торрентов или играет аудиокнига — сворачиваем в системный трей Windows 11, иначе выходим
                    if (activeDownloadsCount > 0 || playerState.isPlaying) {
                        isWindowVisible = false
                    } else {
                        performCleanExit()
                    }
                },
                state = windowState,
                title = buildString {
                    append("RuBooks v${BuildConfig.VERSION_NAME}")
                    if (DesktopPaths.isPortable) append(" (Portable)")
                    if (playerState.hasActiveBook) {
                        append(" — ")
                        append(playerState.title)
                    }
                },
                icon = iconPainter,
                onPreviewKeyEvent = { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when {
                            event.key == Key.Escape -> {
                                DesktopBackDispatcher.dispatchBack()
                            }
                            event.isCtrlPressed && event.key == Key.Q -> {
                                performCleanExit()
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                },
            ) {
                DisposableEffect(window) {
                    window.minimumSize = Dimension(880, 620)
                    Windows11WindowIntegration.applyWindows11DarkTitleBar(window)
                    val focusAdapter = object : java.awt.event.WindowAdapter() {
                        override fun windowActivated(e: java.awt.event.WindowEvent?) {
                            viewModel.onAppForegrounded()
                        }

                        override fun windowDeiconified(e: java.awt.event.WindowEvent?) {
                            viewModel.onAppForegrounded()
                        }
                    }
                    window.addWindowListener(focusAdapter)
                    viewModel.onAppForegrounded()
                    viewModel.onActivityResumed(true)
                    onDispose {
                        window.removeWindowListener(focusAdapter)
                        if (!isWindowVisible && activeDownloadsCount == 0) {
                            viewModel.onAppBackgrounded()
                        }
                    }
                }

                RuBooksTheme(darkTheme = true) {
                    RuBooksDesktopRoot(
                        window = window,
                        viewModel = viewModel,
                        isWideWindow = windowState.size.width >= 960.dp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun RuBooksDesktopRoot(
    window: ComposeWindow,
    viewModel: MainViewModel,
    isWideWindow: Boolean,
) {
    val snackbarHostState = remember { SnackbarHostState() }

    val stats by viewModel.catalogStats.collectAsState()
    val isCatalogInitializing by viewModel.isCatalogInitializing.collectAsState()
    val query by viewModel.searchQuery.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val sortOrder by viewModel.sortOrder.collectAsState()
    val sortAscending by viewModel.sortAscending.collectAsState()
    val searchScope by viewModel.searchScope.collectAsState()
    val books by viewModel.catalogBooks.collectAsState()
    val alertHits by viewModel.alertHits.collectAsState()
    val alertBooks by viewModel.alertBooks.collectAsState()
    val catalogUpdateLogs by viewModel.catalogUpdateLogs.collectAsState()
    val filteredCatalogCount by viewModel.filteredCatalogCount.collectAsState()
    val isSearching by viewModel.isSearching.collectAsState()
    val isLoadingMoreCatalog by viewModel.isLoadingMoreCatalog.collectAsState()
    val selectedBook by viewModel.selectedBook.collectAsState()
    val liveSeeders by viewModel.liveSeeders.collectAsState()
    val downloads by viewModel.downloads.collectAsState()
    val localBooks by viewModel.localBooks.collectAsState()
    val isLibraryLoading by viewModel.isLibraryLoading.collectAsState()
    val libraryLoadingStage by viewModel.libraryLoadingStage.collectAsState()
    val libraryScanProgress by viewModel.libraryScanProgress.collectAsState()
    val playbackHistory by viewModel.playbackHistory.collectAsState()
    val bookRatings by viewModel.bookRatings.collectAsState()
    val bookRatingLookup by viewModel.bookRatingLookup.collectAsState()
    val playerState by viewModel.playerState.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val serverVerification by viewModel.serverVerificationState.collectAsState()
    val verifyingServerId by viewModel.verifyingServerId.collectAsState()
    val libraryVerification by viewModel.libraryVerificationState.collectAsState()
    val verifyingLibraryId by viewModel.verifyingLibraryId.collectAsState()
    val libraryStates by viewModel.libraryStates.collectAsState()
    val onboardingReopened by viewModel.onboardingReopened.collectAsState()
    val homeTrackedBooks by viewModel.homeTrackedBooks.collectAsState()
    val remoteServerBooks by viewModel.remoteServerBooks.collectAsState()
    val managedTasks by viewModel.managedTasks.collectAsState()
    val liveServerTasks by viewModel.liveServerTasks.collectAsState()
    val isSyncingManagedTasks by viewModel.isSyncingManagedTasks.collectAsState()
    val uploadProgressState by viewModel.uploadProgressState.collectAsState()
    val smbCopyJobs by viewModel.smbCopyJobs.collectAsState()
    val isCheckingHomeServer by viewModel.isCheckingHomeServer.collectAsState()
    val homeServerError by viewModel.homeServerError.collectAsState()
    val lastHomeCheckedAtMs by viewModel.lastHomeCheckedAtMs.collectAsState()
    val isServerBooksFromCache by viewModel.isServerBooksFromCache.collectAsState()
    val sendingToHomeTopicIds by viewModel.sendingToHomeTopicIds.collectAsState()
    val sendingErrorsByTopic by viewModel.sendingErrorsByTopic.collectAsState()
    val fetchingFromServerTopicIds by viewModel.fetchingFromServerTopicIds.collectAsState()
    val catalogDownloadState by viewModel.catalogDownloadState.collectAsState()
    val appUpdateState by viewModel.appUpdateState.collectAsState()
    val historySyncStatus by viewModel.historySyncStatus.collectAsState()
    val missingSyncedBookPrompt by viewModel.missingSyncedBookPrompt.collectAsState()
    val liveSeederChecks by viewModel.liveSeederChecks.collectAsState()
    val checkingTopicIds by viewModel.checkingTopicIds.collectAsState()
    val batchCheckState by viewModel.batchCheckState.collectAsState()
    val linkTorrentDialogState by viewModel.linkTorrentDialogState.collectAsState()
    val batchTorrentLinkState by viewModel.batchTorrentLinkState.collectAsState()

    val catalogBuiltAtMs = remember(stats.builtAt) { SeederFreshnessHelper.parseIsoTimestampMs(stats.builtAt) }
    val homeTrackedMap = remember(homeTrackedBooks) { homeTrackedBooks.associateBy { it.topicId } }
    val playbackProgressMap = remember(playbackHistory) { playbackHistory.associateBy { it.bookId } }
    val historyCoverResolver = remember(localBooks, remoteServerBooks, libraryStates) {
        val localById = localBooks.associateBy { it.id }
        val localByFolder = localBooks.associateBy { it.folderPath }
        val remoteByRel = remoteServerBooks.associateBy { it.relativePath }
        val libraryBooksById = HashMap<String, com.rubooks.app.data.model.RemoteServerBook>().apply {
            libraryStates.forEach { (libId, st) ->
                st.books.forEach { b -> put("smb:$libId:${b.relativePath}", b) }
            }
        }
        val resolver: (com.rubooks.app.data.library.BookProgressRecord) -> Any? = { rec ->
            if (rec.bookId.startsWith("smb:")) {
                val rest = rec.bookId.removePrefix("smb:")
                val remote = libraryBooksById[rec.bookId]
                    ?: remoteByRel[rest]
                    ?: remoteByRel[rec.folderPath]
                remote?.coverModel
                    ?: remote?.coverRelativePath?.takeIf { it.isNotBlank() }?.let {
                        com.rubooks.app.data.model.SmbCoverKey(it, remote.sourceId)
                    }
            } else {
                (localById[rec.bookId] ?: localByFolder[rec.folderPath])?.coverModel
            }
        }
        resolver
    }

    val watchHostLabel = settings.watchTargetHostLabel()
    val serverTabLabel = settings.serverTabLabel()
    val smbCompletedUnc = settings.toCompletedSmbConfig()?.formattedUncPath().orEmpty()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var librarySubTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedLibraryId by rememberSaveable { mutableStateOf<String?>(null) }
    var libraryRemoteQuery by rememberSaveable { mutableStateOf("") }
    var libraryBrowserMode by rememberSaveable { mutableStateOf(LibraryBrowserMode.LIST) }
    var downloadsRemoteQuery by rememberSaveable { mutableStateOf("") }
    var downloadsBrowserMode by rememberSaveable { mutableStateOf(LibraryBrowserMode.LIST) }
    var showFullPlayer by remember { mutableStateOf(false) }
    var showHistorySheet by rememberSaveable { mutableStateOf(false) }
    var isAlertsFilterActive by rememberSaveable { mutableStateOf(false) }
    var showAlertHitsHistory by rememberSaveable { mutableStateOf(false) }
    var showCatalogUpdateHistory by rememberSaveable { mutableStateOf(false) }
    var requestedSettingsSection by remember { mutableStateOf<SettingsSection?>(null) }
    var ratingDialogTarget by remember { mutableStateOf<BookRatingTarget?>(null) }

    val hasConfiguredAlerts = remember(settings.alertRules) { settings.alertRules.any { it.enabled } }
    val unseenAlertHitsCount = remember(alertHits) { alertHits.count { !it.isSeen } }
    val alertRuleLabelByTopicId = remember(alertHits) { alertHits.associate { it.topicId to it.matchedRuleLabel } }
    val alertBooksById = remember(alertBooks) { alertBooks.associateBy { it.topicId } }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Нативные диалоги Windows 11
    val pickCatalogDb: () -> Unit = {
        val picked = Windows11WindowIntegration.pickOpenFile(
            parent = window,
            title = "Выберите базу каталога RuBooks (rubooks_catalog.db)",
            extensions = setOf("db", "sqlite", "sqlite3"),
        )
        if (picked != null) {
            viewModel.importCatalogDb(Uri.fromFile(picked))
        }
    }

    val pickCoversDb: () -> Unit = {
        val picked = Windows11WindowIntegration.pickOpenFile(
            parent = window,
            title = "Выберите базу обложек (covers.db / covers_400q25.db)",
            extensions = setOf("db", "sqlite"),
        )
        if (picked != null) {
            viewModel.importCoversDb(Uri.fromFile(picked))
        }
    }

    val launchExportSettings: () -> Unit = {
        val dateTag = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val dest = Windows11WindowIntegration.pickSaveFile(
            parent = window,
            title = "Экспорт профиля и настроек RuBooks (JSON)",
            defaultFileName = "rubooks-settings-$dateTag.json",
        )
        if (dest != null) {
            viewModel.exportSettingsToUri(Uri.fromFile(dest))
        }
    }

    val launchImportSettings: () -> Unit = {
        val picked = Windows11WindowIntegration.pickOpenFile(
            parent = window,
            title = "Импорт профиля RuBooks (rubooks-settings-*.json)",
            extensions = setOf("json"),
        )
        if (picked != null) {
            viewModel.importSettingsFromUri(Uri.fromFile(picked))
        }
    }

    val launchExportDebugLog: () -> Unit = {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())
        val dest = Windows11WindowIntegration.pickSaveFile(
            parent = window,
            title = "Сохранить диагностический отчёт RuBooks",
            defaultFileName = "rubooks-debug-log-$stamp.txt",
        )
        if (dest != null) {
            viewModel.exportDebugLogToUri(Uri.fromFile(dest))
        }
    }

    val launchSaveRatingsLlmExport: (BookRatingsExportFormat) -> Unit = { format ->
        val dateTag = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val dest = Windows11WindowIntegration.pickSaveFile(
            parent = window,
            title = "Сохранить вкусовой профиль и оценки книг для ИИ",
            defaultFileName = format.buildFileName(dateTag),
        )
        if (dest != null) {
            viewModel.exportBookRatingsForLlmToUri(Uri.fromFile(dest), format)
        }
    }

    val launchShareRatingsLlmExport: (BookRatingsExportFormat) -> Unit = { format ->
        viewModel.prepareBookRatingsShareFile(format) { file, _ ->
            runCatching {
                if (Desktop.isDesktopSupported()) {
                    Desktop.getDesktop().open(file.parentFile ?: file)
                }
            }
        }
    }

    val pickDownloadFolder: () -> Unit = {
        val curDir = settings.downloadFolderPath.takeIf { it.isNotBlank() }?.let(::File)
        val dir = Windows11WindowIntegration.pickDirectory(
            parent = window,
            title = "Выберите папку загрузок книг на ПК",
            initialDir = curDir,
        )
        if (dir != null) {
            viewModel.setDownloadFolderPath(dir.absolutePath)
        }
    }

    val pickLibraryFolder: () -> Unit = {
        val dir = Windows11WindowIntegration.pickDirectory(
            parent = window,
            title = "Добавить папку локальной аудиобиблиотеки на ПК",
        )
        if (dir != null) {
            viewModel.addExtraLibraryFolderPath(dir.absolutePath)
        }
    }

    val pickMoveFolder: (List<com.rubooks.app.data.model.LocalBook>) -> Unit = { booksToMove ->
        if (booksToMove.isNotEmpty()) {
            val dir = Windows11WindowIntegration.pickDirectory(
                parent = window,
                title = "Выберите папку назначения для перемещения книг",
            )
            if (dir != null) {
                viewModel.moveLocalBooksToPath(booksToMove, dir.absolutePath)
            }
        }
    }

    val pickWatchFolder: () -> Unit = {
        val dir = Windows11WindowIntegration.pickDirectory(
            parent = window,
            title = "Выберите локальную Watch-папку для .magnet / .torrent файлов",
        )
        if (dir != null) {
            viewModel.setWatchFolderUri(Uri.fromFile(dir))
        }
    }

    val openDataFolderInExplorer: () -> Unit = {
        runCatching {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(DesktopPaths.appDataRoot)
            }
        }
    }

    val activeDownloadsCount = downloads.count {
        it.state == TorrentStateLabel.DOWNLOADING || it.state == TorrentStateLabel.METADATA
    }

    val tabTitles = listOf("Каталог", "Загрузки", "Мои книги", "Настройки")

    val ratingsUiContext = remember(settings.showBookRatings, bookRatingLookup) {
        BookRatingsUiContext(
            showRatings = settings.showBookRatings,
            lookup = bookRatingLookup,
            onOpenRateDialog = { target -> ratingDialogTarget = target },
            onSaveRating = { target, rating, listenedAtMs ->
                viewModel.saveBookRating(target, rating, listenedAtMs)
            },
            onClearRating = { target ->
                viewModel.deleteBookRatingForTarget(target)
            },
            suggestListenedAtMs = viewModel::findSuggestedListenedAtMs,
        )
    }

    CompositionLocalProvider(
        LocalShowCovers provides settings.showCovers,
        LocalBookRatingsUi provides ratingsUiContext,
    ) {
        if (!settings.isLoaded) {
            Box(modifier = Modifier.fillMaxSize())
            return@CompositionLocalProvider
        }

        if (!settings.onboardingCompleted || onboardingReopened) {
            OnboardingFlowScreen(
                settings = settings,
                canDismissReopened = onboardingReopened && settings.onboardingCompleted,
                hasAllFilesAccess = true,
                serverVerification = serverVerification,
                initialServerDraft = remember(settings.activeServerId, onboardingReopened) {
                    viewModel.getServerDraft(settings.activeServerId)
                },
                isDownloadFolderWritable = viewModel::isDownloadFolderWritable,
                onStepChange = viewModel::setOnboardingStep,
                onDismissReopened = viewModel::cancelReopenedOnboarding,
                onPickDownloadFolder = pickDownloadFolder,
                onResetDownloadFolderDefault = viewModel::resetDownloadFolderToDefault,
                onAddLibraryFolder = pickLibraryFolder,
                onRemoveLibraryFolder = viewModel::removeExtraLibraryFolder,
                onRequestAllFilesAccess = openDataFolderInExplorer,
                onChooseNoServer = viewModel::selectOnboardingNoServer,
                onChooseConfigureServer = viewModel::selectOnboardingConfigureServer,
                onTestServerDraft = viewModel::testServerDraft,
                onTestInboxDraft = viewModel::testServerInboxDraft,
                onTestCompletedDraft = viewModel::testServerCompletedDraft,
                onClearServerVerification = viewModel::clearServerVerificationStatus,
                onClearInboxVerification = viewModel::clearInboxVerificationStatus,
                onClearCompletedVerification = viewModel::clearCompletedVerificationStatus,
                onSaveServerAndContinue = viewModel::saveOnboardingServerAndContinue,
                onCompleteOnboarding = viewModel::completeOnboarding,
                onImportSettings = launchImportSettings,
            )
            return@CompositionLocalProvider
        }

        var dismissedUpdateTag by remember { mutableStateOf<String?>(null) }
        val bannerRelease = appUpdateState.availableRelease
        val showUpdateBanner = (appUpdateState.hasUpdate || appUpdateState.isDownloading) &&
            bannerRelease != null &&
            dismissedUpdateTag != bannerRelease.tagName

        Column(modifier = Modifier.fillMaxSize()) {
            if (showUpdateBanner && bannerRelease != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.SystemUpdateAlt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = if (appUpdateState.isDownloading) {
                                    val pct = (appUpdateState.progress * 100f).toInt().coerceIn(0, 100)
                                    val speedMb = if (appUpdateState.speedBytesPerSec > 0L) {
                                        String.format(java.util.Locale.US, " • %.1f МБ/с", appUpdateState.speedBytesPerSec / (1024.0 * 1024.0))
                                    } else {
                                        ""
                                    }
                                    "Загрузка обновления RuBooks ${bannerRelease.tagName}: $pct%$speedMb"
                                } else {
                                    "Доступна новая версия RuBooks ${bannerRelease.tagName} — обновится и перезапустится автоматически"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (!appUpdateState.isDownloading) {
                                TextButton(onClick = { viewModel.downloadAndInstallAppUpdate() }) {
                                    Text("Обновить сейчас", fontWeight = FontWeight.Bold)
                                }
                                IconButton(
                                    onClick = { dismissedUpdateTag = bannerRelease.tagName },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Скрыть",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        if (appUpdateState.isDownloading) {
                            LinearProgressIndicator(
                                progress = { appUpdateState.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Боковая панель навигации на широком окне Windows 11
            if (isWideWindow) {
                NavigationRail(
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    Spacer(Modifier.size(8.dp))
                    NavigationRailItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        label = { Text("Каталог") },
                    )
                    NavigationRailItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (activeDownloadsCount > 0) {
                                        Badge { Text("$activeDownloadsCount") }
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null)
                            }
                        },
                        label = { Text("Загрузки") },
                    )
                    NavigationRailItem(
                        selected = selectedTab == 2,
                        onClick = {
                            selectedTab = 2
                            viewModel.refreshLibrary()
                        },
                        icon = { Icon(Icons.Rounded.LibraryBooks, contentDescription = null) },
                        label = { Text("Книги") },
                    )
                    NavigationRailItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = {
                            BadgedBox(
                                badge = {
                                    if (appUpdateState.hasUpdate) {
                                        Badge(containerColor = Color(0xFF43A047))
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = null)
                            }
                        },
                        label = { Text("Настройки") },
                    )
                }
                VerticalDivider()
            }

            Scaffold(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                topBar = {
                    if (selectedTab != 3) {
                        TopAppBar(
                            title = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = tabTitles[selectedTab],
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    IconButton(
                                        onClick = {
                                            viewModel.markHistorySyncSeen()
                                            viewModel.refreshPlaybackHistory()
                                            showHistorySheet = true
                                        },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.History,
                                                contentDescription = if (historySyncStatus.hasUnseenRemoteUpdate) {
                                                    "История прослушиваний (получены обновления по синхронизации)"
                                                } else {
                                                    "История прослушиваний"
                                                },
                                                tint = if (historySyncStatus.hasUnseenRemoteUpdate) Color(0xFFFFC107) else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(21.dp),
                                            )
                                            if (historySyncStatus.hasUnseenRemoteUpdate) {
                                                androidx.compose.material3.Surface(
                                                    shape = androidx.compose.foundation.shape.CircleShape,
                                                    color = Color(0xFFFFC107),
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .size(7.dp),
                                                ) {}
                                            }
                                        }
                                    }
                                    if (selectedTab == 0 && hasConfiguredAlerts) {
                                        Spacer(Modifier.width(10.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .combinedClickable(
                                                    onClick = {
                                                        if (isAlertsFilterActive) {
                                                            isAlertsFilterActive = false
                                                            if (unseenAlertHitsCount > 0) {
                                                                viewModel.markAllAlertHitsSeen()
                                                            }
                                                        } else {
                                                            viewModel.refreshCatalogAlerts()
                                                            isAlertsFilterActive = true
                                                        }
                                                    },
                                                    onLongClick = {
                                                        viewModel.refreshCatalogAlerts()
                                                        showAlertHitsHistory = true
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            BadgedBox(
                                                badge = {
                                                    if (unseenAlertHitsCount > 0) {
                                                        Badge(containerColor = Color(0xFF43A047)) {
                                                            Text(
                                                                text = if (unseenAlertHitsCount > 99) "99+" else "$unseenAlertHitsCount",
                                                                color = Color.White,
                                                            )
                                                        }
                                                    }
                                                },
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.AutoStories,
                                                    contentDescription = "Оповещения о новинках",
                                                    modifier = Modifier.size(21.dp),
                                                    tint = if (unseenAlertHitsCount > 0 || isAlertsFilterActive) {
                                                        Color(0xFF66BB6A)
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                            actions = {
                                if (selectedTab == 0 && stats.dbPath != null) {
                                    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU")) }
                                    val baseTotal = if (stats.totalBooks > 0) stats.totalBooks else stats.withMagnet
                                    val totalStr = numFmt.format(baseTotal)
                                    val hasFilter = query.isNotBlank() || !selectedCategory.isNullOrBlank()
                                    val countText = when {
                                        hasFilter && books.size < filteredCatalogCount ->
                                            "$totalStr (${numFmt.format(books.size)}/${numFmt.format(filteredCatalogCount)})"
                                        hasFilter ->
                                            "$totalStr (${numFmt.format(filteredCatalogCount)})"
                                        else ->
                                            "$totalStr (${numFmt.format(books.size)})"
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(end = 10.dp),
                                    ) {
                                        ExpandTitlesTopBarButton(
                                            expanded = settings.expandBookTitles,
                                            onToggle = { viewModel.setExpandBookTitles(!settings.expandBookTitles) },
                                        )
                                        Spacer(Modifier.width(2.dp))
                                        val showUpdateArrow = (catalogDownloadState.hasIncrementalUpdates && settings.catalogAutoCheckEnabled) ||
                                            catalogDownloadState.isDownloading
                                        if (showUpdateArrow) {
                                            IconButton(
                                                onClick = {
                                                    requestedSettingsSection = SettingsSection.LIBRARY
                                                    selectedTab = 3
                                                },
                                                modifier = Modifier.size(32.dp),
                                            ) {
                                                if (catalogDownloadState.isDownloading) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(16.dp),
                                                        strokeWidth = 2.dp,
                                                        color = Color(0xFF66BB6A),
                                                    )
                                                } else {
                                                    Icon(
                                                        imageVector = Icons.Rounded.ArrowDownward,
                                                        contentDescription = "Доступно обновление базы",
                                                        tint = Color(0xFF66BB6A),
                                                        modifier = Modifier.size(20.dp),
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                text = countText,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .clickable {
                                                        viewModel.refreshCatalogUpdateLogs()
                                                        showCatalogUpdateHistory = true
                                                    }
                                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                            )
                                            if (batchCheckState.isRunning || batchCheckState.total > 0) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.clickable { viewModel.dismissBatchAvailabilityStatus() },
                                                ) {
                                                    Text(
                                                        text = "Доступность: ${batchCheckState.total} / ${batchCheckState.checked}",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = Color(0xFF43A047),
                                                        maxLines = 1,
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Icon(
                                                        imageVector = Icons.Rounded.Close,
                                                        contentDescription = if (batchCheckState.isRunning) "Отменить проверку" else "Скрыть",
                                                        tint = Color(0xFF43A047),
                                                        modifier = Modifier.size(14.dp),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else if (selectedTab == 1) {
                                    val hasRemoteBrowser = settings.toCompletedSmbConfig() != null || remoteServerBooks.isNotEmpty()
                                    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU")) }
                                    val dlCountText = remember(
                                        hasRemoteBrowser,
                                        remoteServerBooks,
                                        settings.serverOnlyFolders,
                                        settings.serverSortOrder,
                                        downloadsRemoteQuery,
                                    ) {
                                        if (!hasRemoteBrowser) {
                                            ""
                                        } else {
                                            val total = remoteServerBooks.size
                                            val filtered = RemoteServerBooksHelper.filterAndSort(
                                                books = remoteServerBooks,
                                                onlyFolders = settings.serverOnlyFolders,
                                                sortOrder = settings.serverSortOrder,
                                                query = downloadsRemoteQuery,
                                            ).size
                                            if (downloadsRemoteQuery.isNotBlank() || filtered != total) {
                                                "${numFmt.format(total)} (${numFmt.format(filtered)})"
                                            } else {
                                                numFmt.format(total)
                                            }
                                        }
                                    }
                                    BrowserModeTopBarActions(
                                        showModeSwitch = hasRemoteBrowser,
                                        browserMode = downloadsBrowserMode,
                                        countText = dlCountText,
                                        onBrowserModeChange = { downloadsBrowserMode = it },
                                        expandTitles = settings.expandBookTitles,
                                        onToggleExpandTitles = { viewModel.setExpandBookTitles(!settings.expandBookTitles) },
                                    )
                                } else if (selectedTab == 2) {
                                    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU")) }
                                    val libCountText = remember(
                                        librarySubTab,
                                        localBooks.size,
                                        isLibraryLoading,
                                        isCatalogInitializing,
                                        remoteServerBooks,
                                        libraryStates,
                                        settings.enabledLibraries,
                                        selectedLibraryId,
                                        settings.serverOnlyFolders,
                                        settings.serverSortOrder,
                                        libraryRemoteQuery,
                                    ) {
                                        when (librarySubTab) {
                                            0 -> if (localBooks.isEmpty() && (isCatalogInitializing || isLibraryLoading)) {
                                                "…"
                                            } else {
                                                numFmt.format(localBooks.size)
                                            }
                                            1 -> {
                                                val total = remoteServerBooks.size
                                                val filtered = RemoteServerBooksHelper.filterAndSort(
                                                    books = remoteServerBooks,
                                                    onlyFolders = settings.serverOnlyFolders,
                                                    sortOrder = settings.serverSortOrder,
                                                    query = libraryRemoteQuery,
                                                ).size
                                                if (libraryRemoteQuery.isNotBlank() || filtered != total) {
                                                    "${numFmt.format(total)} (${numFmt.format(filtered)})"
                                                } else {
                                                    numFmt.format(total)
                                                }
                                            }
                                            else -> {
                                                val activeLib = settings.enabledLibraries.firstOrNull { it.id == selectedLibraryId }
                                                    ?: settings.enabledLibraries.firstOrNull()
                                                val allBooks = activeLib?.let { libraryStates[it.id]?.books }.orEmpty()
                                                val filtered = RemoteServerBooksHelper.filterAndSort(
                                                    books = allBooks,
                                                    onlyFolders = settings.serverOnlyFolders,
                                                    sortOrder = settings.serverSortOrder,
                                                    query = libraryRemoteQuery,
                                                ).size
                                                if (libraryRemoteQuery.isNotBlank() || filtered != allBooks.size) {
                                                    "${numFmt.format(allBooks.size)} (${numFmt.format(filtered)})"
                                                } else {
                                                    numFmt.format(allBooks.size)
                                                }
                                            }
                                        }
                                    }
                                    BrowserModeTopBarActions(
                                        showModeSwitch = true,
                                        browserMode = libraryBrowserMode,
                                        countText = libCountText,
                                        onBrowserModeChange = { libraryBrowserMode = it },
                                        expandTitles = settings.expandBookTitles,
                                        onToggleExpandTitles = { viewModel.setExpandBookTitles(!settings.expandBookTitles) },
                                    )
                                }
                            },
                        )
                    }
                },
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MiniPlayerBar(
                            state = playerState,
                            onTogglePlay = viewModel::togglePlayPause,
                            onOpenFullPlayer = { showFullPlayer = true },
                        )
                        if (!isWideWindow) {
                            NavigationBar {
                                NavigationBarItem(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    icon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                    label = { Text("Каталог") },
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 1,
                                    onClick = { selectedTab = 1 },
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (activeDownloadsCount > 0) {
                                                    Badge { Text("$activeDownloadsCount") }
                                                }
                                            },
                                        ) {
                                            Icon(Icons.Rounded.Download, contentDescription = null)
                                        }
                                    },
                                    label = { Text("Загрузки") },
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 2,
                                    onClick = {
                                        selectedTab = 2
                                        viewModel.refreshLibrary()
                                    },
                                    icon = { Icon(Icons.Rounded.LibraryBooks, contentDescription = null) },
                                    label = { Text("Книги") },
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 3,
                                    onClick = { selectedTab = 3 },
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (appUpdateState.hasUpdate) {
                                                    Badge(containerColor = Color(0xFF43A047))
                                                }
                                            },
                                        ) {
                                            Icon(Icons.Rounded.Settings, contentDescription = null)
                                        }
                                    },
                                    label = { Text("Настройки") },
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    when (selectedTab) {
                        0 -> CatalogScreen(
                            stats = stats,
                            downloadState = catalogDownloadState,
                            query = query,
                            selectedCategory = selectedCategory,
                            hiddenCategories = settings.catalogHiddenCategories,
                            sortOrder = sortOrder,
                            sortAscending = sortAscending,
                            searchScope = searchScope,
                            books = books,
                            totalFilteredCount = filteredCatalogCount,
                            isCatalogInitializing = isCatalogInitializing,
                            isSearching = isSearching,
                            isLoadingMore = isLoadingMoreCatalog,
                            homeTrackedMap = homeTrackedMap,
                            liveSeederChecks = liveSeederChecks,
                            checkingTopicIds = checkingTopicIds,
                            catalogBuiltAtMs = catalogBuiltAtMs,
                            seederFreshnessHours = settings.seederFreshnessHours,
                            isBatchChecking = batchCheckState.isRunning,
                            onQueryChange = viewModel::updateSearchQuery,
                            onSearchScopeChange = viewModel::setSearchScope,
                            onCategorySelected = viewModel::selectCategory,
                            onToggleCategoryVisibility = viewModel::toggleCategoryVisibility,
                            onSortChange = viewModel::setSortOrder,
                            onToggleSortDirection = viewModel::toggleSortDirection,
                            onLoadMore = viewModel::loadMoreCatalogBooks,
                            onToggleBatchCheck = viewModel::startOrCancelBatchAvailabilityCheck,
                            onCheckBookSeeders = viewModel::checkLiveSeeders,
                            onBookClick = viewModel::openBookDetails,
                            onPickDatabase = pickCatalogDb,
                            preferredCoversQuality = settings.preferredCoversQuality,
                            onPreferredCoversQualityChange = viewModel::setPreferredCoversQuality,
                            expandTitlesByDefault = settings.expandBookTitles,
                            isAlertsFilterActive = isAlertsFilterActive,
                            alertBooks = alertBooks,
                            alertRuleLabelByTopicId = alertRuleLabelByTopicId,
                            unseenAlertHitsCount = unseenAlertHitsCount,
                            onExitAlertsFilter = {
                                isAlertsFilterActive = false
                                if (unseenAlertHitsCount > 0) {
                                    viewModel.markAllAlertHitsSeen()
                                }
                            },
                            onMarkAlertsSeen = viewModel::markAllAlertHitsSeen,
                            onOpenAlertsSettings = {
                                requestedSettingsSection = SettingsSection.ALERTS
                                selectedTab = 3
                            },
                            onDownloadDatabaseWithCovers = { viewModel.downloadCatalogFromGitHub(includeCovers = true) },
                            onDownloadDatabaseWithoutCovers = { viewModel.downloadCatalogFromGitHub(includeCovers = false) },
                        )
                        1 -> DownloadsScreen(
                            downloads = downloads,
                            completedSmbConfigured = settings.toCompletedSmbConfig() != null,
                            watchHostLabel = watchHostLabel,
                            smbCompletedUnc = smbCompletedUnc,
                            homeTrackedBooks = homeTrackedBooks,
                            remoteServerBooks = remoteServerBooks,
                            smbCopyJobs = smbCopyJobs,
                            isCheckingHomeServer = isCheckingHomeServer,
                            lastHomeCheckedAtMs = lastHomeCheckedAtMs,
                            isServerBooksFromCache = isServerBooksFromCache,
                            homeServerError = homeServerError,
                            serverSortOrder = settings.serverSortOrder,
                            serverSortAscending = settings.serverSortAscending,
                            serverOnlyFolders = settings.serverOnlyFolders,
                            remoteSearchQuery = downloadsRemoteQuery,
                            browserMode = downloadsBrowserMode,
                            expandTitlesByDefault = settings.expandBookTitles,
                            playbackProgressMap = playbackProgressMap,
                            managedTasks = managedTasks,
                            managedServers = settings.managedServers,
                            activeManagedServerId = settings.activeManagedServer?.id,
                            liveServerTasks = liveServerTasks,
                            fetchingFromServerTopicIds = fetchingFromServerTopicIds,
                            isSyncingManagedTasks = isSyncingManagedTasks,
                            onSyncManagedTasks = { viewModel.syncManagedTasks() },
                            onRetryManagedTask = viewModel::retryManagedTask,
                            onPauseManagedTask = viewModel::pauseManagedTask,
                            onResumeManagedTask = viewModel::resumeManagedTask,
                            onPlayManagedTask = { uid ->
                                viewModel.playManagedTaskFromSmb(uid) {
                                    showFullPlayer = true
                                }
                            },
                            onCopyManagedTask = viewModel::copyManagedTaskToPhone,
                            onRemoveManagedTask = viewModel::removeManagedTaskRecord,
                            onRemoteSearchQueryChange = { downloadsRemoteQuery = it },
                            onServerSortOrderChange = viewModel::setServerSortOrder,
                            onServerOnlyFoldersChange = viewModel::setServerOnlyFolders,
                            onPause = viewModel::pauseTorrent,
                            onResume = viewModel::resumeTorrent,
                            onResumeFull = viewModel::resumeFullTorrent,
                            onUpdateChapters = viewModel::updateTorrentSelectedChapters,
                            onEnsureManifest = viewModel::ensureTorrentManifest,
                            onDelete = { hash, deleteFiles -> viewModel.deleteTorrent(hash, deleteFiles) },
                            onPlayReady = { item ->
                                viewModel.playFromTorrent(item)
                                showFullPlayer = true
                            },
                            canUploadToServer = if (settings.integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                                settings.activeManagedServer != null
                            } else {
                                settings.hasActiveWatchTarget || settings.toCompletedSmbConfig() != null
                            },
                            uploadTargetLabel = if (settings.integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                                settings.activeManagedServer?.name.orEmpty().ifBlank { watchHostLabel }
                            } else {
                                watchHostLabel
                            },
                            onSendTorrentToServer = viewModel::moveTorrentBookToServer,
                            onRefreshHomeServer = { forceFull -> viewModel.refreshHomeServer(forceFullScan = forceFull) },
                            onCopyRemoteBook = viewModel::copyRemoteBookToPhone,
                            onPlayRemoteBook = { remote ->
                                viewModel.playRemoteServerBook(remote)
                                showFullPlayer = true
                            },
                            onRemoveHomeTracked = viewModel::removeTrackedHomeBook,
                            onCancelSmbCopy = viewModel::cancelCopyBookToPhone,
                            onLinkRemoteTorrent = viewModel::openLinkTorrentDialog,
                            onOpenLibraryTab = {
                                selectedTab = 2
                                viewModel.refreshLibrary()
                            },
                            onGoToPhoneLibrary = {
                                librarySubTab = 0
                                selectedTab = 2
                                viewModel.refreshLibrary()
                            },
                        )
                        2 -> {
                            val activeManaged = settings.activeManagedServer
                            val canUpload = if (settings.integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                                activeManaged != null && activeManaged.smbShareUnc.isNotBlank()
                            } else {
                                settings.toCompletedSmbConfig() != null
                            }
                            val uploadTarget = if (settings.integrationMode == DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                                "${activeManaged?.name ?: "сервер"} • по шаблону"
                            } else {
                                "$watchHostLabel • общая папка"
                            }
                            LibraryScreen(
                                books = localBooks,
                                serverTabLabel = serverTabLabel,
                                completedSmbConfigured = settings.toCompletedSmbConfig() != null,
                                smbCompletedUnc = smbCompletedUnc,
                                homeTrackedBooks = homeTrackedBooks,
                                remoteServerBooks = remoteServerBooks,
                                smbCopyJobs = smbCopyJobs,
                                isCheckingHomeServer = isCheckingHomeServer,
                                lastHomeCheckedAtMs = lastHomeCheckedAtMs,
                                isServerBooksFromCache = isServerBooksFromCache,
                                homeServerError = homeServerError,
                                serverSortOrder = settings.serverSortOrder,
                                serverSortAscending = settings.serverSortAscending,
                                serverOnlyFolders = settings.serverOnlyFolders,
                                enabledLibraries = settings.enabledLibraries,
                                libraryStates = libraryStates,
                                selectedSubTab = librarySubTab,
                                selectedLibraryId = selectedLibraryId,
                                remoteSearchQuery = libraryRemoteQuery,
                                browserMode = libraryBrowserMode,
                                expandTitlesByDefault = settings.expandBookTitles,
                                playbackProgressMap = playbackProgressMap,
                                knownMoveDestinations = remember(settings.downloadFolderPath, settings.extraLibraryFolders) {
                                    buildList {
                                        if (settings.downloadFolderPath.isNotBlank()) add(settings.downloadFolderPath)
                                        addAll(settings.extraLibraryFolders)
                                    }.distinct()
                                },
                                canUploadToServer = canUpload,
                                uploadTargetLabel = uploadTarget,
                                uploadProgress = uploadProgressState,
                                hasAllFilesAccess = true,
                                isLibraryLoading = isLibraryLoading,
                                isCatalogInitializing = isCatalogInitializing,
                                libraryLoadingStage = libraryLoadingStage,
                                libraryScanProgress = libraryScanProgress,
                                managedTasks = managedTasks,
                                downloads = downloads,
                                activeManagedServerId = activeManaged?.id,
                                activeManagedServer = activeManaged,
                                liveServerTasks = liveServerTasks,
                                onSubTabChange = { librarySubTab = it },
                                onSelectedLibraryIdChange = { selectedLibraryId = it },
                                onRemoteSearchQueryChange = { libraryRemoteQuery = it },
                                onServerSortOrderChange = viewModel::setServerSortOrder,
                                onServerOnlyFoldersChange = viewModel::setServerOnlyFolders,
                                onRefresh = viewModel::refreshLibrary,
                                onAddFolder = pickLibraryFolder,
                                onPlayBook = { book ->
                                    viewModel.playLocalBook(book)
                                    showFullPlayer = true
                                },
                                onUploadLocalBooksToServer = viewModel::uploadLocalBooksToServer,
                                onDeleteLocalBooks = viewModel::deleteLocalBooks,
                                onMoveLocalBooksToPath = viewModel::moveLocalBooksToPath,
                                onPickMoveFolderForBooks = pickMoveFolder,
                                onRefreshServer = { forceFull -> viewModel.refreshHomeServer(forceFullScan = forceFull) },
                                onRefreshLibraryServer = { libId, forceFull -> viewModel.refreshRemoteLibrary(libId, forceFullScan = forceFull) },
                                onPlayRemoteBook = { remote ->
                                    viewModel.playRemoteServerBook(remote)
                                    showFullPlayer = true
                                },
                                onCopyRemoteBook = viewModel::copyRemoteBookToPhone,
                                onCancelSmbCopy = viewModel::cancelCopyBookToPhone,
                                onRemoveHomeTracked = viewModel::removeTrackedHomeBook,
                                onLinkRemoteTorrent = viewModel::openLinkTorrentDialog,
                                onResumeFullTorrent = { hash ->
                                    viewModel.resumeFullTorrent(hash)
                                    selectedTab = 1
                                },
                                onUpdateTorrentChapters = { hash, selectedIndices ->
                                    viewModel.updateTorrentSelectedChapters(hash, selectedIndices)
                                    selectedTab = 1
                                },
                                onEnsureTorrentManifest = viewModel::ensureTorrentManifest,
                            )
                        }
                        3 -> SettingsNavRoot(
                            stats = stats,
                            settings = settings,
                            downloadState = catalogDownloadState,
                            playbackHistory = playbackHistory,
                            resolveHistoryCoverModel = { rec ->
                                viewModel.resolveCoverModelForHistory(rec) ?: historyCoverResolver(rec)
                            },
                            loadPositionCheckpoints = viewModel::loadPositionCheckpoints,
                            onPlayHistoryAtPosition = { rec, ch, pos ->
                                viewModel.playFromHistoryAtPosition(rec, ch, pos) {
                                    showFullPlayer = true
                                }
                            },
                            onSelectHistoryFilterMonths = viewModel::setHistoryFilterMonths,
                            onClearHistoryOlderThanDays = viewModel::clearHistoryOlderThanDays,
                            onClearHistoryOlderThanMonths = viewModel::clearHistoryOlderThanMonths,
                            onClearAllHistory = viewModel::clearAllHistory,
                            historySyncStatus = historySyncStatus,
                            getHistorySyncPassword = viewModel::getHistorySyncPassword,
                            getHistorySyncWebDavPassword = viewModel::getHistorySyncWebDavPassword,
                            getHistorySyncGoogleClientSecret = viewModel::getHistorySyncGoogleClientSecret,
                            onSaveHistorySyncConfig = viewModel::saveHistorySyncConfig,
                            onTestHistorySyncFolder = viewModel::testHistorySyncFolder,
                            onSaveHistorySyncWebDavConfig = viewModel::saveHistorySyncWebDavConfig,
                            onTestHistorySyncWebDav = viewModel::testHistorySyncWebDav,
                            onSaveHistorySyncGoogleConfig = viewModel::saveHistorySyncGoogleConfig,
                            onSignInHistorySyncGoogle = viewModel::signInHistorySyncGoogle,
                            onSignOutHistorySyncGoogle = viewModel::signOutHistorySyncGoogle,
                            onTestHistorySyncGoogle = viewModel::testHistorySyncGoogle,
                            onToggleHistorySyncAutoPrefetchLatest = viewModel::setHistorySyncAutoPrefetchLatest,
                            onSyncHistoryNow = viewModel::syncHistoryNow,
                            bookRatings = bookRatings,
                            onToggleShowBookRatings = viewModel::setShowBookRatings,
                            resolveRatingCoverModel = viewModel::resolveCoverModelForRating,
                            onChangeBookRating = { rec, newRating ->
                                viewModel.saveBookRating(
                                    target = BookRatingTarget.fromRatingRecord(rec),
                                    rating = newRating,
                                    listenedAtMs = rec.listenedAtMs,
                                )
                            },
                            onOpenEditBookRatingDialog = { rec, coverModel ->
                                ratingDialogTarget = BookRatingTarget.fromRatingRecord(rec, coverModel)
                            },
                            onDeleteBookRating = viewModel::deleteBookRating,
                            onClearAllBookRatings = viewModel::clearAllBookRatings,
                            onOpenRatedBookInCatalog = { rec ->
                                viewModel.openRatedBookDetails(rec)
                            },
                            onSaveRatingsLlmExport = launchSaveRatingsLlmExport,
                            onShareRatingsLlmExport = launchShareRatingsLlmExport,
                            unseenAlertHitsCount = unseenAlertHitsCount,
                            totalAlertHitsCount = alertHits.size,
                            onSuggestAlertValues = viewModel::suggestAlertValues,
                            onAddAlertRule = viewModel::addAlertRule,
                            onToggleAlertRule = viewModel::toggleAlertRule,
                            onRemoveAlertRule = viewModel::removeAlertRule,
                            onCheckRecentAlertsNow = viewModel::checkRecentAlertsNow,
                            appUpdateState = appUpdateState,
                            onCheckAppUpdate = { viewModel.checkAppUpdate(isAutomatic = false) },
                            onDownloadAndInstallAppUpdate = viewModel::downloadAndInstallAppUpdate,
                            onInstallDownloadedApk = viewModel::installDownloadedApk,
                            onSetDeveloperModeEnabled = viewModel::setDeveloperModeEnabled,
                            getDeveloperApkSmbPassword = viewModel::getDeveloperApkSmbPassword,
                            onSaveDeveloperApkSmbConfig = viewModel::saveDeveloperApkSmbConfig,
                            onTestDeveloperApkSmbFolder = viewModel::testDeveloperApkSmbFolder,
                            serverVerification = serverVerification,
                            verifyingServerId = verifyingServerId,
                            libraryVerification = libraryVerification,
                            verifyingLibraryId = verifyingLibraryId,
                            hasAllFilesAccess = true,
                            getServerDraft = viewModel::getServerDraft,
                            onClearServerVerification = viewModel::clearServerVerificationStatus,
                            onClearInboxVerification = viewModel::clearInboxVerificationStatus,
                            onClearCompletedVerification = viewModel::clearCompletedVerificationStatus,
                            onTestServerDraft = viewModel::testServerDraft,
                            onTestInboxDraft = viewModel::testServerInboxDraft,
                            onTestCompletedDraft = viewModel::testServerCompletedDraft,
                            onSaveServerDraft = viewModel::saveServerDraft,
                            onVerifyServerProfile = viewModel::verifyServerProfile,
                            onSelectActiveServer = viewModel::setActiveServer,
                            onDuplicateServer = viewModel::duplicateServerProfile,
                            onDeleteServer = viewModel::deleteServerProfile,
                            getLibraryDraft = viewModel::getLibraryDraft,
                            onClearLibraryVerification = viewModel::clearLibraryVerificationStatus,
                            onTestLibraryDraft = viewModel::testLibraryDraft,
                            onSaveLibraryDraft = viewModel::saveLibraryDraft,
                            onVerifyLibraryProfile = viewModel::verifyLibraryProfile,
                            onToggleLibraryEnabled = viewModel::setLibraryEnabled,
                            onDuplicateLibrary = viewModel::duplicateLibraryProfile,
                            onDeleteLibrary = viewModel::deleteLibraryProfile,
                            onToggleAutoSwitch = viewModel::setAutoSwitchServersByNetwork,
                            onRunAutoSwitchNow = viewModel::runAutoSwitchNow,
                            onPickWatchFolder = pickWatchFolder,
                            onClearWatchFolder = viewModel::clearLocalWatchFolder,
                            onImportDatabase = pickCatalogDb,
                            onImportCoversDb = pickCoversDb,
                            onSyncAllDatabasesOneClick = viewModel::syncAllDatabasesOneClick,
                            onCheckCatalogUpdate = viewModel::checkCatalogReleaseUpdate,
                            onApplyIncrementalUpdates = viewModel::applyIncrementalCatalogUpdates,
                            onDownloadCatalogWithCovers = { viewModel.downloadCatalogFromGitHub(includeCovers = true) },
                            onDownloadCatalogOnly = { viewModel.downloadCatalogFromGitHub(includeCovers = false) },
                            onDownloadCatalogFromTorrent = { magnet, withCovers ->
                                viewModel.downloadCatalogFromTorrent(magnetOverride = magnet, includeCovers = withCovers)
                            },
                            onCancelCatalogDownload = viewModel::cancelCatalogDownload,
                            onDownloadCoversOnly = viewModel::downloadCoversOnlyFromGitHub,
                            onDeleteCoversDb = viewModel::deleteCoversDb,
                            onToggleShowCovers = viewModel::setShowCovers,
                            onToggleNetworkCoverBypass = viewModel::setNetworkCoverBypass,
                            onPreferredCoversQualityChange = viewModel::setPreferredCoversQuality,
                            onToggleCatalogAutoCheck = viewModel::setCatalogAutoCheckEnabled,
                            onCatalogUpdateIntervalChange = viewModel::setCatalogUpdateInterval,
                            onToggleCatalogAutoApplyUpdates = viewModel::setCatalogAutoApplyUpdates,
                            onCatalogMirrorModeChange = viewModel::setCatalogMirrorMode,
                            onReloadCatalog = viewModel::refreshAll,
                            onPickDownloadFolder = pickDownloadFolder,
                            onResetDownloadFolderDefault = viewModel::resetDownloadFolderToDefault,
                            onAddLibraryFolder = pickLibraryFolder,
                            onRemoveLibraryFolder = viewModel::removeExtraLibraryFolder,
                            onRequestAllFilesAccess = openDataFolderInExplorer,
                            onSeederFreshnessChange = viewModel::setSeederFreshnessHours,
                            onToggleWifiOnly = viewModel::setWifiOnly,
                            onToggleWarmUpLocalDht = viewModel::setWarmUpLocalDhtOnStart,
                            getLocalDhtStatus = viewModel::getLocalDhtStatus,
                            onTorrentSeedingModeChange = viewModel::setTorrentSeedingMode,
                            onIntegrationModeChange = viewModel::setDownloadIntegrationMode,
                            onSavePathTemplate = viewModel::savePathTemplate,
                            onDeletePathTemplate = viewModel::deletePathTemplate,
                            onDefaultAudioTemplateChange = viewModel::setDefaultAudioTemplateId,
                            onPhoneAudioTemplateChange = viewModel::setPhoneAudioTemplateId,
                            onMissingPolicyChange = viewModel::setMissingValuePolicy,
                            onLoadSamplePreviewBooks = viewModel::loadSampleCatalogBooksForPreview,
                            onSearchCatalogPreviewBooks = viewModel::searchCatalogBooksForPreview,
                            onLoadRawFieldsForPreview = viewModel::loadRawFieldsForPreview,
                            onGetManagedApiPassword = viewModel::getManagedServerApiPassword,
                            onGetManagedSmbPassword = viewModel::getManagedServerSmbPassword,
                            onSaveManagedServer = viewModel::saveManagedServer,
                            onDeleteManagedServer = viewModel::deleteManagedServer,
                            onSelectActiveManagedServer = viewModel::setActiveManagedServer,
                            onTestManagedServer = viewModel::testManagedServerConnection,
                            managedTasks = managedTasks,
                            isSyncingManagedTasks = isSyncingManagedTasks,
                            onSyncManagedTasks = { viewModel.syncManagedTasks() },
                            onRetryManagedTask = viewModel::retryManagedTask,
                            onPauseManagedTask = viewModel::pauseManagedTask,
                            onResumeManagedTask = viewModel::resumeManagedTask,
                            onPlayManagedTask = { uid ->
                                viewModel.playManagedTaskFromSmb(uid) {
                                    showFullPlayer = true
                                }
                            },
                            onCopyManagedTask = viewModel::copyManagedTaskToPhone,
                            onGoToPhoneLibrary = {
                                librarySubTab = 0
                                selectedTab = 2
                                viewModel.refreshLibrary()
                            },
                            onRemoveManagedTask = viewModel::removeManagedTaskRecord,
                            onRunManagedServerDiagnostics = viewModel::runManagedServerDiagnostics,
                            onOpenBatchTorrentLink = viewModel::openBatchTorrentLinkDialog,
                            onExportSettings = launchExportSettings,
                            onImportSettings = launchImportSettings,
                            onExportDebugLog = launchExportDebugLog,
                            onReopenOnboarding = viewModel::reopenOnboarding,
                            requestedSection = requestedSettingsSection,
                            onConsumeRequestedSection = { requestedSettingsSection = null },
                        )
                    }
                }
            }
        }
        }

        selectedBook?.let { book ->
            val activeCopyJob = smbCopyJobs.firstOrNull { !it.isFinished && it.topicId == book.topicId }
                ?: smbCopyJobs.firstOrNull { it.topicId == book.topicId }
            val homeTracked = homeTrackedMap[book.topicId]
            val managedTasksForBook = remember(managedTasks, book.topicId) {
                managedTasks.filter { it.topicId == book.topicId }
            }
            val managedLocalPath = managedTasksForBook.firstOrNull { it.localPath.isNotBlank() }?.localPath
            val localMatch = remember(book.topicId, book.title, localBooks, homeTracked?.localPath, managedLocalPath) {
                com.rubooks.app.data.model.LocalBookMatcher.findMatchForCatalogBook(
                    book = book,
                    localBooks = localBooks,
                    trackedLocalPath = managedLocalPath ?: homeTracked?.localPath,
                )
            }
            val activeTorrentForBook = remember(downloads, book.topicId) {
                downloads.firstOrNull { it.topicId == book.topicId }
            }
            BookDetailSheet(
                book = book,
                liveSeeders = liveSeeders,
                savedLiveCheck = liveSeederChecks[book.topicId],
                catalogBuiltAtMs = catalogBuiltAtMs,
                seederFreshnessHours = settings.seederFreshnessHours,
                homeTracked = homeTracked,
                localMatch = localMatch,
                activeTorrent = activeTorrentForBook,
                hasWatchTarget = settings.hasActiveWatchTarget,
                watchHostLabel = watchHostLabel,
                isSendingToHome = sendingToHomeTopicIds.contains(book.topicId),
                sendingError = sendingErrorsByTopic[book.topicId],
                isFetchingFromServer = fetchingFromServerTopicIds.contains(book.topicId),
                smbCopyJob = activeCopyJob,
                integrationMode = settings.integrationMode,
                managedServers = settings.managedServers,
                activeManagedServerId = settings.activeManagedServer?.id,
                managedTasksForBook = managedTasksForBook,
                onDismiss = viewModel::closeBookDetails,
                onCheckSeeders = viewModel::checkLiveSeeders,
                onStartDownload = { targetBook, firstChapterOnly ->
                    viewModel.startDownload(targetBook, firstChapterOnly)
                    selectedTab = 1
                },
                onResumeFullTorrent = { hash ->
                    viewModel.resumeFullTorrent(hash)
                    selectedTab = 1
                },
                onUpdateTorrentChapters = { hash, selectedIndices ->
                    viewModel.updateTorrentSelectedChapters(hash, selectedIndices)
                    selectedTab = 1
                },
                onEnsureTorrentManifest = viewModel::ensureTorrentManifest,
                onPlayLocalBook = { local ->
                    viewModel.closeBookDetails()
                    selectedTab = 2
                    viewModel.playLocalBook(local, autoPlay = true)
                    showFullPlayer = true
                },
                onSendToHomeSeedbox = viewModel::sendToHomeWatchFolder,
                onFetchFromHomeServer = viewModel::fetchReadyBookFromServer,
                onDispatchManagedBook = { targetBook, serverId, allowDuplicate ->
                    viewModel.dispatchBookToManagedServer(
                        book = targetBook,
                        serverId = serverId,
                        allowIfAlreadyInLegacy = allowDuplicate,
                    )
                },
                onRetryManagedTask = viewModel::retryManagedTask,
                onCopyManagedTask = viewModel::copyManagedTaskToPhone,
                onPlayManagedTask = { uid ->
                    viewModel.closeBookDetails()
                    viewModel.playManagedTaskFromSmb(uid) {
                        showFullPlayer = true
                    }
                },
                onCancelCopy = viewModel::cancelCopyBookToPhone,
                onGoToPhoneLibrary = {
                    viewModel.closeBookDetails()
                    librarySubTab = 0
                    selectedTab = 2
                    viewModel.refreshLibrary()
                },
                onCaptureBookCoverIfMissing = viewModel::captureBookCoverIfMissing,
                onSearchByPerformer = { performer ->
                    viewModel.searchByPerformer(performer)
                    selectedTab = 0
                },
                onSearchByAuthor = { author ->
                    viewModel.searchByAuthor(author)
                    selectedTab = 0
                },
                alertRules = settings.alertRules,
                onApplyBookAlertRules = viewModel::applyBookAlertRules,
            )
        }

        if (showAlertHitsHistory) {
            AlertHitsHistoryDialog(
                hits = alertHits,
                booksById = alertBooksById,
                onOpenBook = { book -> viewModel.openBookDetails(book) },
                onOpenAlertsSettings = {
                    requestedSettingsSection = SettingsSection.ALERTS
                    selectedTab = 3
                },
                onDismiss = { showAlertHitsHistory = false },
            )
        }

        if (showCatalogUpdateHistory) {
            CatalogUpdateHistoryDialog(
                stats = stats,
                logs = catalogUpdateLogs,
                loadBooksByIds = viewModel::loadBooksByIds,
                loadLatestBaseBooks = viewModel::loadLatestBaseBooks,
                onCheckCatalogUpdate = {
                    requestedSettingsSection = SettingsSection.LIBRARY
                    selectedTab = 3
                    viewModel.checkCatalogReleaseUpdate()
                },
                onOpenBook = { book -> viewModel.openBookDetails(book) },
                onDismiss = { showCatalogUpdateHistory = false },
            )
        }

        if (showHistorySheet) {
            PlaybackHistorySheet(
                history = playbackHistory,
                expandTitlesByDefault = settings.expandBookTitles,
                resolveCoverModel = { rec ->
                    viewModel.resolveCoverModelForHistory(rec) ?: historyCoverResolver(rec)
                },
                loadCheckpoints = viewModel::loadPositionCheckpoints,
                onDismiss = { showHistorySheet = false },
                onPlayRecord = { record ->
                    viewModel.playFromHistory(record) {
                        showHistorySheet = false
                        showFullPlayer = true
                    }
                },
                onPlayRecordAtPosition = { record, ch, pos ->
                    viewModel.playFromHistoryAtPosition(record, ch, pos) {
                        showHistorySheet = false
                        showFullPlayer = true
                    }
                },
                onDeleteRecord = viewModel::deleteHistoryItem,
                onClearOlderThanDays = viewModel::clearHistoryOlderThanDays,
                onClearAll = viewModel::clearAllHistory,
            )
        }

        missingSyncedBookPrompt?.let { prompt ->
            com.rubooks.app.ui.components.MissingSyncedBookDialog(
                prompt = prompt,
                onDismiss = viewModel::dismissMissingSyncedBookPrompt,
                onDownloadFromChapterAndPlay = {
                    viewModel.downloadSyncedBookFromChapter(prompt, fullBook = false) {
                        showFullPlayer = true
                    }
                },
                onDownloadFullBookAndPlay = {
                    viewModel.downloadSyncedBookFromChapter(prompt, fullBook = true) {
                        showFullPlayer = true
                    }
                },
                onSendToServer = {
                    viewModel.sendSyncedBookToServer(prompt)
                },
            )
        }

        if (showFullPlayer && playerState.hasActiveBook) {
            FullPlayerSheet(
                state = playerState,
                onDismiss = { showFullPlayer = false },
                onTogglePlay = viewModel::togglePlayPause,
                onSeekTo = viewModel::seekTo,
                onSeekRelative = viewModel::seekRelative,
                onSelectChapter = viewModel::selectChapter,
                onCycleSpeed = viewModel::cyclePlaybackSpeed,
                onSetSleepTimerMinutes = viewModel::setSleepTimerMinutes,
                onSetSleepEndOfChapter = viewModel::setSleepEndOfChapter,
                onSetVolumePercent = viewModel::setVolumePercent,
            )
        }

        LinkRemoteTorrentDialog(
            state = linkTorrentDialogState,
            onDismiss = viewModel::dismissLinkTorrentDialog,
            onLinkCandidate = viewModel::confirmLinkTorrentCandidate,
            onToggleManualSearch = viewModel::toggleManualTorrentSearch,
            onManualQueryChange = viewModel::updateManualTorrentQuery,
            onRunManualSearch = viewModel::runManualTorrentSearch,
            onToggleRenameOnServer = viewModel::toggleRenameFolderOnServer,
        )

        BatchTorrentLinkDialog(
            state = batchTorrentLinkState,
            onDismiss = viewModel::closeBatchTorrentLinkDialog,
            onBatchSizeChange = viewModel::setBatchTorrentLinkSize,
            onScanCurrentChunk = viewModel::scanBatchTorrentLinkChunk,
            onNextChunk = viewModel::nextBatchTorrentLinkChunk,
            onToggleSelect = viewModel::toggleBatchTorrentLinkSelection,
            onApplySelected = viewModel::applySelectedBatchTorrentLinks,
        )

        ratingDialogTarget?.let { target ->
            val existing = bookRatingLookup.resolve(target)
            val initialRating = existing?.rating ?: 0
            val initialListenedAt = existing?.listenedAtMs?.takeIf { it > 0L }
                ?: viewModel.findSuggestedListenedAtMs(target)
            RateBookDialog(
                target = target,
                initialRating = initialRating,
                initialListenedAtMs = initialListenedAt,
                onSave = { rating, listenedAtMs ->
                    viewModel.saveBookRating(
                        target = target,
                        rating = rating,
                        listenedAtMs = listenedAtMs,
                    )
                },
                onClearRating = if (existing != null) {
                    { viewModel.deleteBookRating(existing.ratingKey) }
                } else {
                    null
                },
                onDismiss = { ratingDialogTarget = null },
            )
        }
    }
}
