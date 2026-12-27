package com.rubooks.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.BookRatingsExportFormat
import com.rubooks.app.data.model.LibraryBrowserMode
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.TorrentStateLabel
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
import com.rubooks.app.ui.screens.CatalogUpdateHistoryDialog
import com.rubooks.app.ui.screens.CatalogScreen
import com.rubooks.app.ui.screens.DownloadsScreen
import com.rubooks.app.ui.screens.FullPlayerSheet
import com.rubooks.app.ui.screens.LibraryScreen
import com.rubooks.app.ui.screens.MiniPlayerBar
import com.rubooks.app.ui.screens.PlaybackHistorySheet
import com.rubooks.app.ui.screens.onboarding.OnboardingFlowScreen
import com.rubooks.app.ui.screens.settings.SettingsNavRoot
import com.rubooks.app.ui.screens.settings.SettingsSection
import com.rubooks.app.ui.theme.RuBooksTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RuBooksTheme {
                RuBooksRoot(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onActivityResumed(com.rubooks.app.data.settings.StorageAccessHelper.hasAllFilesAccess(this))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun RuBooksRoot(viewModel: MainViewModel) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val stats by viewModel.catalogStats.collectAsStateWithLifecycle()
    val isCatalogInitializing by viewModel.isCatalogInitializing.collectAsStateWithLifecycle()
    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
    val sortOrder by viewModel.sortOrder.collectAsStateWithLifecycle()
    val sortAscending by viewModel.sortAscending.collectAsStateWithLifecycle()
    val searchScope by viewModel.searchScope.collectAsStateWithLifecycle()
    val books by viewModel.catalogBooks.collectAsStateWithLifecycle()
    val alertHits by viewModel.alertHits.collectAsStateWithLifecycle()
    val alertBooks by viewModel.alertBooks.collectAsStateWithLifecycle()
    val catalogUpdateLogs by viewModel.catalogUpdateLogs.collectAsStateWithLifecycle()
    val filteredCatalogCount by viewModel.filteredCatalogCount.collectAsStateWithLifecycle()
    val isSearching by viewModel.isSearching.collectAsStateWithLifecycle()
    val isLoadingMoreCatalog by viewModel.isLoadingMoreCatalog.collectAsStateWithLifecycle()
    val selectedBook by viewModel.selectedBook.collectAsStateWithLifecycle()
    val liveSeeders by viewModel.liveSeeders.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val localBooks by viewModel.localBooks.collectAsStateWithLifecycle()
    val isLibraryLoading by viewModel.isLibraryLoading.collectAsStateWithLifecycle()
    val libraryLoadingStage by viewModel.libraryLoadingStage.collectAsStateWithLifecycle()
    val libraryScanProgress by viewModel.libraryScanProgress.collectAsStateWithLifecycle()
    val playbackHistory by viewModel.playbackHistory.collectAsStateWithLifecycle()
    val bookRatings by viewModel.bookRatings.collectAsStateWithLifecycle()
    val bookRatingLookup by viewModel.bookRatingLookup.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val serverVerification by viewModel.serverVerificationState.collectAsStateWithLifecycle()
    val verifyingServerId by viewModel.verifyingServerId.collectAsStateWithLifecycle()
    val libraryVerification by viewModel.libraryVerificationState.collectAsStateWithLifecycle()
    val verifyingLibraryId by viewModel.verifyingLibraryId.collectAsStateWithLifecycle()
    val libraryStates by viewModel.libraryStates.collectAsStateWithLifecycle()
    val onboardingReopened by viewModel.onboardingReopened.collectAsStateWithLifecycle()
    val homeTrackedBooks by viewModel.homeTrackedBooks.collectAsStateWithLifecycle()
    val remoteServerBooks by viewModel.remoteServerBooks.collectAsStateWithLifecycle()
    val managedTasks by viewModel.managedTasks.collectAsStateWithLifecycle()
    val liveServerTasks by viewModel.liveServerTasks.collectAsStateWithLifecycle()
    val isSyncingManagedTasks by viewModel.isSyncingManagedTasks.collectAsStateWithLifecycle()
    val uploadProgressState by viewModel.uploadProgressState.collectAsStateWithLifecycle()
    val smbCopyJobs by viewModel.smbCopyJobs.collectAsStateWithLifecycle()
    val isCheckingHomeServer by viewModel.isCheckingHomeServer.collectAsStateWithLifecycle()
    val homeServerError by viewModel.homeServerError.collectAsStateWithLifecycle()
    val lastHomeCheckedAtMs by viewModel.lastHomeCheckedAtMs.collectAsStateWithLifecycle()
    val isServerBooksFromCache by viewModel.isServerBooksFromCache.collectAsStateWithLifecycle()
    val sendingToHomeTopicIds by viewModel.sendingToHomeTopicIds.collectAsStateWithLifecycle()
    val sendingErrorsByTopic by viewModel.sendingErrorsByTopic.collectAsStateWithLifecycle()
    val fetchingFromServerTopicIds by viewModel.fetchingFromServerTopicIds.collectAsStateWithLifecycle()
    val catalogDownloadState by viewModel.catalogDownloadState.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val liveSeederChecks by viewModel.liveSeederChecks.collectAsStateWithLifecycle()
    val checkingTopicIds by viewModel.checkingTopicIds.collectAsStateWithLifecycle()
    val batchCheckState by viewModel.batchCheckState.collectAsStateWithLifecycle()
    val linkTorrentDialogState by viewModel.linkTorrentDialogState.collectAsStateWithLifecycle()
    val batchTorrentLinkState by viewModel.batchTorrentLinkState.collectAsStateWithLifecycle()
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
    var pendingMoveBooks by remember { mutableStateOf<List<com.rubooks.app.data.model.LocalBook>>(emptyList()) }
    var requestedSettingsSection by remember { mutableStateOf<SettingsSection?>(null) }
    var ratingDialogTarget by remember { mutableStateOf<BookRatingTarget?>(null) }

    val hasConfiguredAlerts = remember(settings.alertRules) {
        settings.alertRules.any { it.enabled }
    }
    val unseenAlertHitsCount = remember(alertHits) {
        alertHits.count { !it.isSeen }
    }
    val alertRuleLabelByTopicId = remember(alertHits) {
        alertHits.associate { it.topicId to it.matchedRuleLabel }
    }
    val alertBooksById = remember(alertBooks) {
        alertBooks.associateBy { it.topicId }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    var hasAllFilesAccess by remember {
        mutableStateOf(com.rubooks.app.data.settings.StorageAccessHelper.hasAllFilesAccess(context))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    hasAllFilesAccess = com.rubooks.app.data.settings.StorageAccessHelper.hasAllFilesAccess(context)
                }
                Lifecycle.Event.ON_START -> viewModel.onAppForegrounded()
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        hasAllFilesAccess = com.rubooks.app.data.settings.StorageAccessHelper.hasAllFilesAccess(context)
        viewModel.onActivityResumed(hasAllFilesAccess)
    }

    val openAllFilesPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            context.startActivity(intent)
        } else {
            val legacyPerms = arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            )
            val alreadyGranted = legacyPerms.all {
                ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
            }
            if (alreadyGranted) {
                hasAllFilesAccess = true
            } else {
                permissionLauncher.launch(legacyPerms)
            }
        }
    }

    LaunchedEffect(settings.isLoaded, settings.onboardingCompleted, onboardingReopened) {
        if (!settings.isLoaded || !settings.onboardingCompleted || onboardingReopened) {
            return@LaunchedEffect
        }
        val needed = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.READ_MEDIA_AUDIO)
                }
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.READ_MEDIA_IMAGES)
                }
            } else {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    add(Manifest.permission.READ_EXTERNAL_STORAGE)
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    var activeMediaDeletePrompt by remember { mutableStateOf<MainViewModel.MediaDeletePrompt?>(null) }
    val mediaDeleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val prompt = activeMediaDeletePrompt
        activeMediaDeletePrompt = null
        if (prompt != null) {
            viewModel.onMediaDeleteResult(result.resultCode == Activity.RESULT_OK, prompt)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.mediaDeletePrompts.collect { prompt ->
            activeMediaDeletePrompt = prompt
            mediaDeleteLauncher.launch(IntentSenderRequest.Builder(prompt.intentSender).build())
        }
    }

    val dbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importCatalogDb(uri)
    }

    val coversDbPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importCoversDb(uri)
    }

    val exportSettingsPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) viewModel.exportSettingsToUri(uri)
    }

    val importSettingsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importSettingsFromUri(uri)
    }

    val exportDebugLogPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) viewModel.exportDebugLogToUri(uri)
    }

    val launchExportSettings: () -> Unit = {
        val dateTag = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        exportSettingsPicker.launch("rubooks-settings-$dateTag.json")
    }

    val launchImportSettings: () -> Unit = {
        importSettingsPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
    }

    val launchExportDebugLog: () -> Unit = {
        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", java.util.Locale.US).format(java.util.Date())
        exportDebugLogPicker.launch("rubooks-debug-log-$stamp.txt")
    }

    val exportRatingsMdPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BookRatingsExportFormat.MARKDOWN.mimeType),
    ) { uri ->
        if (uri != null) viewModel.exportBookRatingsForLlmToUri(uri, BookRatingsExportFormat.MARKDOWN)
    }

    val exportRatingsGzPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BookRatingsExportFormat.JSON_GZIP.mimeType),
    ) { uri ->
        if (uri != null) viewModel.exportBookRatingsForLlmToUri(uri, BookRatingsExportFormat.JSON_GZIP)
    }

    val launchSaveRatingsLlmExport: (BookRatingsExportFormat) -> Unit = { format ->
        val dateTag = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        val fileName = format.buildFileName(dateTag)
        when (format) {
            BookRatingsExportFormat.MARKDOWN -> exportRatingsMdPicker.launch(fileName)
            BookRatingsExportFormat.JSON_GZIP -> exportRatingsGzPicker.launch(fileName)
        }
    }

    val launchShareRatingsLlmExport: (BookRatingsExportFormat) -> Unit = { format ->
        viewModel.prepareBookRatingsShareFile(format) { file, fmt ->
            runCatching {
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = fmt.mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "RuBooks — мои книжные оценки для подбора книг")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(sendIntent, "Поделиться рейтингом книг"))
            }
        }
    }

    val downloadFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            viewModel.setDownloadFolderFromTreeUri(uri)
        }
    }

    val libraryFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            viewModel.addExtraLibraryFolderFromTreeUri(uri)
        }
    }

    val moveDestinationPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val booksToMove = pendingMoveBooks
        pendingMoveBooks = emptyList()
        if (uri != null && booksToMove.isNotEmpty()) {
            viewModel.moveLocalBooksFromTreeUri(booksToMove, uri)
        }
    }

    val watchFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            viewModel.setWatchFolderUri(uri)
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
                hasAllFilesAccess = hasAllFilesAccess,
                serverVerification = serverVerification,
                initialServerDraft = remember(settings.activeServerId, onboardingReopened) {
                    viewModel.getServerDraft(settings.activeServerId)
                },
                isDownloadFolderWritable = viewModel::isDownloadFolderWritable,
                onStepChange = viewModel::setOnboardingStep,
                onDismissReopened = viewModel::cancelReopenedOnboarding,
                onPickDownloadFolder = { downloadFolderPicker.launch(null) },
                onResetDownloadFolderDefault = viewModel::resetDownloadFolderToDefault,
                onAddLibraryFolder = { libraryFolderPicker.launch(null) },
                onRemoveLibraryFolder = viewModel::removeExtraLibraryFolder,
                onRequestAllFilesAccess = openAllFilesPermission,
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

        Scaffold(
            topBar = {
                if (selectedTab != 3) {
                    TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = tabTitles[selectedTab],
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(6.dp))
                            TopBarHistoryButton(
                                viewModel = viewModel,
                                onClick = {
                                    viewModel.markHistorySyncSeen()
                                    viewModel.refreshPlaybackHistory()
                                    showHistorySheet = true
                                },
                            )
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
                            val numFmt = remember { java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("ru-RU")) }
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
                                                color = androidx.compose.ui.graphics.Color(0xFF66BB6A),
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.ArrowDownward,
                                                contentDescription = "Доступно обновление базы",
                                                tint = androidx.compose.ui.graphics.Color(0xFF66BB6A),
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
                                                color = androidx.compose.ui.graphics.Color(0xFF43A047),
                                                maxLines = 1,
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = if (batchCheckState.isRunning) "Отменить проверку" else "Скрыть",
                                                tint = androidx.compose.ui.graphics.Color(0xFF43A047),
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        } else if (selectedTab == 1) {
                            val hasRemoteBrowser = settings.toCompletedSmbConfig() != null || remoteServerBooks.isNotEmpty()
                            val numFmt = remember { java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("ru-RU")) }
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
                            val numFmt = remember { java.text.NumberFormat.getIntegerInstance(java.util.Locale.forLanguageTag("ru-RU")) }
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
            Column {
                MiniPlayerBar(
                    state = playerState,
                    onTogglePlay = viewModel::togglePlayPause,
                    onOpenFullPlayer = { showFullPlayer = true },
                )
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
                    onPickDatabase = { dbPicker.launch(arrayOf("*/*")) },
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
                    canUploadToServer = if (settings.integrationMode == com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                        settings.activeManagedServer != null
                    } else {
                        settings.hasActiveWatchTarget || settings.toCompletedSmbConfig() != null
                    },
                    uploadTargetLabel = if (settings.integrationMode == com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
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
                    val canUpload = if (settings.integrationMode == com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                        activeManaged != null && activeManaged.smbShareUnc.isNotBlank()
                    } else {
                        settings.toCompletedSmbConfig() != null
                    }
                    val uploadTarget = if (settings.integrationMode == com.rubooks.app.data.torrents.DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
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
                        hasAllFilesAccess = hasAllFilesAccess,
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
                        onAddFolder = { libraryFolderPicker.launch(null) },
                        onPlayBook = { book ->
                            viewModel.playLocalBook(book)
                            showFullPlayer = true
                        },
                        onUploadLocalBooksToServer = viewModel::uploadLocalBooksToServer,
                        onDeleteLocalBooks = viewModel::deleteLocalBooks,
                    onMoveLocalBooksToPath = viewModel::moveLocalBooksToPath,
                    onPickMoveFolderForBooks = { toMove ->
                        pendingMoveBooks = toMove
                        moveDestinationPicker.launch(null)
                    },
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
                3 -> RuBooksSettingsTabHost(
                    viewModel = viewModel,
                    historyCoverResolver = historyCoverResolver,
                    unseenAlertHitsCount = unseenAlertHitsCount,
                    totalAlertHitsCount = alertHits.size,
                    hasAllFilesAccess = hasAllFilesAccess,
                    onOpenPlayer = { showFullPlayer = true },
                    onOpenEditBookRatingDialog = { rec, coverModel ->
                        ratingDialogTarget = BookRatingTarget.fromRatingRecord(rec, coverModel)
                    },
                    onSaveRatingsLlmExport = launchSaveRatingsLlmExport,
                    onShareRatingsLlmExport = launchShareRatingsLlmExport,
                    onPickWatchFolder = { watchFolderPicker.launch(null) },
                    onImportDatabase = { dbPicker.launch(arrayOf("*/*")) },
                    onImportCoversDb = { coversDbPicker.launch(arrayOf("*/*")) },
                    onPickDownloadFolder = { downloadFolderPicker.launch(null) },
                    onAddLibraryFolder = { libraryFolderPicker.launch(null) },
                    onRequestAllFilesAccess = openAllFilesPermission,
                    onGoToPhoneLibrary = {
                        librarySubTab = 0
                        selectedTab = 2
                        viewModel.refreshLibrary()
                    },
                    onExportSettings = launchExportSettings,
                    onImportSettings = launchImportSettings,
                    onExportDebugLog = launchExportDebugLog,
                    requestedSection = requestedSettingsSection,
                    onConsumeRequestedSection = { requestedSettingsSection = null },
                )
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

    RuBooksMissingSyncedBookHost(
        viewModel = viewModel,
        onOpenPlayer = { showFullPlayer = true },
    )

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

@Composable
private fun TopBarHistoryButton(
    viewModel: MainViewModel,
    onClick: () -> Unit,
) {
    val syncStatus by viewModel.historySyncStatus.collectAsStateWithLifecycle()
    val highlightYellow = Color(0xFFFFC107)
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(32.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.History,
                contentDescription = if (syncStatus.hasUnseenRemoteUpdate) {
                    "История прослушиваний (получены обновления по синхронизации)"
                } else {
                    "История прослушиваний"
                },
                tint = if (syncStatus.hasUnseenRemoteUpdate) highlightYellow else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(21.dp),
            )
            if (syncStatus.hasUnseenRemoteUpdate) {
                androidx.compose.material3.Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = highlightYellow,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(7.dp),
                ) {}
            }
        }
    }
}

@Composable
private fun RuBooksMissingSyncedBookHost(
    viewModel: MainViewModel,
    onOpenPlayer: () -> Unit,
) {
    val missingSyncedBookPrompt by viewModel.missingSyncedBookPrompt.collectAsStateWithLifecycle()
    missingSyncedBookPrompt?.let { prompt ->
        com.rubooks.app.ui.components.MissingSyncedBookDialog(
            prompt = prompt,
            onDismiss = viewModel::dismissMissingSyncedBookPrompt,
            onDownloadFromChapterAndPlay = {
                viewModel.downloadSyncedBookFromChapter(prompt, fullBook = false, onReady = onOpenPlayer)
            },
            onDownloadFullBookAndPlay = {
                viewModel.downloadSyncedBookFromChapter(prompt, fullBook = true, onReady = onOpenPlayer)
            },
            onSendToServer = {
                viewModel.sendSyncedBookToServer(prompt)
            },
        )
    }
}

@Composable
private fun RuBooksSettingsTabHost(
    viewModel: MainViewModel,
    historyCoverResolver: (com.rubooks.app.data.library.BookProgressRecord) -> Any?,
    unseenAlertHitsCount: Int,
    totalAlertHitsCount: Int,
    hasAllFilesAccess: Boolean,
    onOpenPlayer: () -> Unit,
    onOpenEditBookRatingDialog: (com.rubooks.app.data.model.BookRatingRecord, Any?) -> Unit,
    onSaveRatingsLlmExport: (com.rubooks.app.data.model.BookRatingsExportFormat) -> Unit,
    onShareRatingsLlmExport: (com.rubooks.app.data.model.BookRatingsExportFormat) -> Unit,
    onPickWatchFolder: () -> Unit,
    onImportDatabase: () -> Unit,
    onImportCoversDb: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onGoToPhoneLibrary: () -> Unit,
    onExportSettings: () -> Unit,
    onImportSettings: () -> Unit,
    onExportDebugLog: () -> Unit,
    requestedSection: SettingsSection?,
    onConsumeRequestedSection: () -> Unit,
) {
    val stats by viewModel.catalogStats.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val downloadState by viewModel.catalogDownloadState.collectAsStateWithLifecycle()
    val playbackHistory by viewModel.playbackHistory.collectAsStateWithLifecycle()
    val bookRatings by viewModel.bookRatings.collectAsStateWithLifecycle()
    val appUpdateState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    val serverVerification by viewModel.serverVerificationState.collectAsStateWithLifecycle()
    val verifyingServerId by viewModel.verifyingServerId.collectAsStateWithLifecycle()
    val libraryVerification by viewModel.libraryVerificationState.collectAsStateWithLifecycle()
    val verifyingLibraryId by viewModel.verifyingLibraryId.collectAsStateWithLifecycle()
    val managedTasks by viewModel.managedTasks.collectAsStateWithLifecycle()
    val isSyncingManagedTasks by viewModel.isSyncingManagedTasks.collectAsStateWithLifecycle()
    val historySyncStatus by viewModel.historySyncStatus.collectAsStateWithLifecycle()
    SettingsNavRoot(
        stats = stats,
        settings = settings,
        downloadState = downloadState,
        playbackHistory = playbackHistory,
        resolveHistoryCoverModel = { rec ->
            viewModel.resolveCoverModelForHistory(rec) ?: historyCoverResolver(rec)
        },
        loadPositionCheckpoints = viewModel::loadPositionCheckpoints,
        onPlayHistoryAtPosition = { rec, ch, pos ->
            viewModel.playFromHistoryAtPosition(rec, ch, pos, onReady = onOpenPlayer)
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
        onOpenEditBookRatingDialog = onOpenEditBookRatingDialog,
        onDeleteBookRating = viewModel::deleteBookRating,
        onClearAllBookRatings = viewModel::clearAllBookRatings,
        onOpenRatedBookInCatalog = { rec -> viewModel.openRatedBookDetails(rec) },
        onSaveRatingsLlmExport = onSaveRatingsLlmExport,
        onShareRatingsLlmExport = onShareRatingsLlmExport,
        unseenAlertHitsCount = unseenAlertHitsCount,
        totalAlertHitsCount = totalAlertHitsCount,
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
        hasAllFilesAccess = hasAllFilesAccess,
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
        onPickWatchFolder = onPickWatchFolder,
        onClearWatchFolder = viewModel::clearLocalWatchFolder,
        onImportDatabase = onImportDatabase,
        onImportCoversDb = onImportCoversDb,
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
        onPickDownloadFolder = onPickDownloadFolder,
        onResetDownloadFolderDefault = viewModel::resetDownloadFolderToDefault,
        onAddLibraryFolder = onAddLibraryFolder,
        onRemoveLibraryFolder = viewModel::removeExtraLibraryFolder,
        onRequestAllFilesAccess = onRequestAllFilesAccess,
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
                onOpenPlayer()
            }
        },
        onCopyManagedTask = viewModel::copyManagedTaskToPhone,
        onGoToPhoneLibrary = onGoToPhoneLibrary,
        onRemoveManagedTask = viewModel::removeManagedTaskRecord,
        onRunManagedServerDiagnostics = viewModel::runManagedServerDiagnostics,
        onOpenBatchTorrentLink = viewModel::openBatchTorrentLinkDialog,
        onExportSettings = onExportSettings,
        onImportSettings = onImportSettings,
        onExportDebugLog = onExportDebugLog,
        onReopenOnboarding = viewModel::reopenOnboarding,
        requestedSection = requestedSection,
        onConsumeRequestedSection = onConsumeRequestedSection,
    )
}
