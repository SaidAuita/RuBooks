package com.rubooks.app.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.BuildConfig
import com.rubooks.app.data.catalog.CatalogRawFields
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.BookRatingsExportFormat
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogDownloadState
import com.rubooks.app.data.model.CatalogMirrorMode
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.CatalogUpdateInterval
import com.rubooks.app.data.model.TorrentSeedingMode
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.RemoteLibraryDraft
import com.rubooks.app.data.settings.RemoteLibraryProfile
import com.rubooks.app.data.settings.RemoteLibraryVerificationState
import com.rubooks.app.data.settings.ServerDraft
import com.rubooks.app.data.settings.ServerProfile
import com.rubooks.app.data.settings.ServerVerificationState
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.data.torrents.ClientDiagnostics
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.data.torrents.ManagedServerProfile
import com.rubooks.app.data.torrents.MissingValuePolicyConfig
import com.rubooks.app.data.torrents.PathTemplate
import com.rubooks.app.data.torrents.ServerDiagnosticsReport
import java.text.NumberFormat
import java.util.Locale

enum class SettingsSection {
    HOME,
    SERVERS,
    SERVER_EDITOR,
    LIBRARY_SERVER_EDITOR,
    LIBRARY,
    FOLDERS,
    TORRENT,
    TORRENT_STORAGE,
    PLAYBACK_HISTORY,
    RATINGS,
    ALERTS,
    GENERAL,
    ABOUT,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsNavRoot(
    stats: CatalogStats,
    settings: AppSettings,
    downloadState: CatalogDownloadState,
    playbackHistory: List<com.rubooks.app.data.library.BookProgressRecord> = emptyList(),
    resolveHistoryCoverModel: (com.rubooks.app.data.library.BookProgressRecord) -> Any? = { null },
    loadPositionCheckpoints: suspend (String) -> List<com.rubooks.app.data.library.BookPositionCheckpoint> = { emptyList() },
    onPlayHistoryAtPosition: (com.rubooks.app.data.library.BookProgressRecord, Int, Long) -> Unit = { _, _, _ -> },
    onSelectHistoryFilterMonths: (Int) -> Unit = {},
    onClearHistoryOlderThanDays: (Int) -> Unit = {},
    onClearHistoryOlderThanMonths: (Int) -> Unit = {},
    onClearAllHistory: () -> Unit = {},
    historySyncStatus: com.rubooks.app.data.sync.HistorySyncStatus = com.rubooks.app.data.sync.HistorySyncStatus(),
    getHistorySyncPassword: () -> String = { "" },
    getHistorySyncWebDavPassword: () -> String = { "" },
    getHistorySyncGoogleClientSecret: () -> String = { "" },
    onSaveHistorySyncConfig: (Boolean, String, String, String, String, Boolean) -> Unit = { _, _, _, _, _, _ -> },
    onTestHistorySyncFolder: (String, String, String, String, Boolean, (Boolean, String) -> Unit) -> Unit = { _, _, _, _, _, _ -> },
    onSaveHistorySyncWebDavConfig: (Boolean, String, String, String) -> Unit = { _, _, _, _ -> },
    onTestHistorySyncWebDav: (String, String, String, (Boolean, String) -> Unit) -> Unit = { _, _, _, _ -> },
    onSaveHistorySyncGoogleConfig: (Boolean, String, String) -> Unit = { _, _, _ -> },
    onSignInHistorySyncGoogle: (String, String, (String) -> Unit, (Boolean, String) -> Unit) -> Unit = { _, _, _, _ -> },
    onSignOutHistorySyncGoogle: () -> Unit = {},
    onTestHistorySyncGoogle: (String, String, (Boolean, String) -> Unit) -> Unit = { _, _, _ -> },
    onToggleHistorySyncAutoPrefetchLatest: (Boolean) -> Unit = {},
    onSyncHistoryNow: () -> Unit = {},
    bookRatings: List<BookRatingRecord> = emptyList(),
    onToggleShowBookRatings: (Boolean) -> Unit = {},
    resolveRatingCoverModel: (BookRatingRecord) -> Any? = { null },
    onChangeBookRating: (BookRatingRecord, Int) -> Unit = { _, _ -> },
    onOpenEditBookRatingDialog: (BookRatingRecord, Any?) -> Unit = { _, _ -> },
    onDeleteBookRating: (String) -> Unit = {},
    onClearAllBookRatings: () -> Unit = {},
    onOpenRatedBookInCatalog: (BookRatingRecord) -> Unit = {},
    onSaveRatingsLlmExport: (BookRatingsExportFormat) -> Unit = {},
    onShareRatingsLlmExport: (BookRatingsExportFormat) -> Unit = {},
    unseenAlertHitsCount: Int = 0,
    totalAlertHitsCount: Int = 0,
    onSuggestAlertValues: suspend (com.rubooks.app.data.model.CatalogAlertRuleType, String) -> List<String> = { _, _ -> emptyList() },
    onAddAlertRule: (com.rubooks.app.data.model.CatalogAlertRuleType, String) -> Unit = { _, _ -> },
    onToggleAlertRule: (String, Boolean) -> Unit = { _, _ -> },
    onRemoveAlertRule: (String) -> Unit = {},
    onCheckRecentAlertsNow: (Int) -> Unit = {},
    appUpdateState: com.rubooks.app.data.model.AppUpdateState = com.rubooks.app.data.model.AppUpdateState(),
    onCheckAppUpdate: () -> Unit = {},
    onDownloadAndInstallAppUpdate: () -> Unit = {},
    onInstallDownloadedApk: () -> Unit = {},
    onSetDeveloperModeEnabled: (Boolean) -> Unit = {},
    getDeveloperApkSmbPassword: () -> String = { "" },
    onSaveDeveloperApkSmbConfig: (useSmb: Boolean, uncPath: String, username: String, password: String, anonymous: Boolean) -> Unit = { _, _, _, _, _ -> },
    onTestDeveloperApkSmbFolder: (uncPath: String, username: String, password: String, anonymous: Boolean, onResult: (Boolean, String) -> Unit) -> Unit = { _, _, _, _, cb -> cb(false, "Недоступно") },
    serverVerification: ServerVerificationState,
    verifyingServerId: String?,
    libraryVerification: RemoteLibraryVerificationState,
    verifyingLibraryId: String?,
    hasAllFilesAccess: Boolean,
    getServerDraft: (String?) -> ServerDraft,
    onClearServerVerification: () -> Unit,
    onClearInboxVerification: () -> Unit,
    onClearCompletedVerification: () -> Unit,
    onTestServerDraft: (ServerDraft) -> Unit,
    onTestInboxDraft: (ServerDraft) -> Unit,
    onTestCompletedDraft: (ServerDraft) -> Unit,
    onSaveServerDraft: (ServerDraft, onSaved: (ServerProfile) -> Unit) -> Unit,
    onVerifyServerProfile: (String) -> Unit,
    onSelectActiveServer: (String?) -> Unit,
    onDuplicateServer: (String) -> Unit,
    onDeleteServer: (String) -> Unit,
    getLibraryDraft: (String?) -> RemoteLibraryDraft,
    onClearLibraryVerification: () -> Unit,
    onTestLibraryDraft: (RemoteLibraryDraft) -> Unit,
    onSaveLibraryDraft: (RemoteLibraryDraft, onSaved: (RemoteLibraryProfile) -> Unit) -> Unit,
    onVerifyLibraryProfile: (String) -> Unit,
    onToggleLibraryEnabled: (String, Boolean) -> Unit,
    onDuplicateLibrary: (String) -> Unit,
    onDeleteLibrary: (String) -> Unit,
    onToggleAutoSwitch: (Boolean) -> Unit = {},
    onRunAutoSwitchNow: () -> Unit = {},
    onPickWatchFolder: () -> Unit,
    onClearWatchFolder: () -> Unit,
    onImportDatabase: () -> Unit,
    onImportCoversDb: () -> Unit,
    onSyncAllDatabasesOneClick: () -> Unit = {},
    onCheckCatalogUpdate: () -> Unit,
    onApplyIncrementalUpdates: () -> Unit = {},
    onDownloadCatalogWithCovers: () -> Unit,
    onDownloadCatalogOnly: () -> Unit,
    onDownloadCatalogFromTorrent: (magnetOverride: String, includeCovers: Boolean) -> Unit = { _, _ -> },
    onCancelCatalogDownload: () -> Unit = {},
    onDownloadCoversOnly: () -> Unit,
    onDeleteCoversDb: () -> Unit,
    onToggleShowCovers: (Boolean) -> Unit,
    onToggleNetworkCoverBypass: (Boolean) -> Unit = {},
    onPreferredCoversQualityChange: (com.rubooks.app.data.model.CoversQualityPreset) -> Unit = {},
    onToggleCatalogAutoCheck: (Boolean) -> Unit = {},
    onCatalogUpdateIntervalChange: (CatalogUpdateInterval) -> Unit = {},
    onToggleCatalogAutoApplyUpdates: (Boolean) -> Unit = {},
    onCatalogMirrorModeChange: (CatalogMirrorMode) -> Unit = {},
    onReloadCatalog: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onResetDownloadFolderDefault: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemoveLibraryFolder: (String) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onSeederFreshnessChange: (Int) -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleWarmUpLocalDht: (Boolean) -> Unit = {},
    getLocalDhtStatus: () -> Pair<Boolean, Int> = { false to 0 },
    onTorrentSeedingModeChange: (TorrentSeedingMode) -> Unit = {},
    onIntegrationModeChange: (DownloadIntegrationMode) -> Unit = {},
    onSavePathTemplate: (PathTemplate) -> Unit = {},
    onDeletePathTemplate: (String) -> Unit = {},
    onDefaultAudioTemplateChange: (String) -> Unit = {},
    onPhoneAudioTemplateChange: (String) -> Unit = {},
    onMissingPolicyChange: (MissingValuePolicyConfig) -> Unit = {},
    onLoadSamplePreviewBooks: suspend () -> List<CatalogBook> = { emptyList() },
    onSearchCatalogPreviewBooks: suspend (String) -> List<CatalogBook> = { emptyList() },
    onLoadRawFieldsForPreview: suspend (String) -> CatalogRawFields? = { null },
    onGetManagedApiPassword: (String) -> String = { "" },
    onGetManagedSmbPassword: (String) -> String = { "" },
    onSaveManagedServer: (ManagedServerProfile, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onDeleteManagedServer: (String) -> Unit = {},
    onSelectActiveManagedServer: (String?) -> Unit = {},
    onTestManagedServer: suspend (ManagedServerProfile, String) -> Result<ClientDiagnostics> = { _, _ -> Result.failure(UnsupportedOperationException()) },
    managedTasks: List<ManagedTorrentTaskRecord> = emptyList(),
    isSyncingManagedTasks: Boolean = false,
    onSyncManagedTasks: () -> Unit = {},
    onRetryManagedTask: (String) -> Unit = {},
    onPauseManagedTask: (String) -> Unit = {},
    onResumeManagedTask: (String) -> Unit = {},
    onPlayManagedTask: (String) -> Unit = {},
    onCopyManagedTask: (String) -> Unit = {},
    onGoToPhoneLibrary: () -> Unit = {},
    onRemoveManagedTask: (String) -> Unit = {},
    onRunManagedServerDiagnostics: suspend (ManagedServerProfile, CatalogBook) -> ServerDiagnosticsReport? = { _, _ -> null },
    onOpenBatchTorrentLink: () -> Unit = {},
    onExportSettings: () -> Unit,
    onImportSettings: () -> Unit,
    onExportDebugLog: () -> Unit,
    onReopenOnboarding: () -> Unit,
    requestedSection: SettingsSection? = null,
    onConsumeRequestedSection: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var section by rememberSaveable { mutableStateOf(SettingsSection.HOME) }
    LaunchedEffect(requestedSection) {
        if (requestedSection != null) {
            section = requestedSection
            onConsumeRequestedSection()
        }
    }
    var editingServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingLibraryId by rememberSaveable { mutableStateOf<String?>(null) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    var editorDraft by remember(section, editingServerId) {
        mutableStateOf(
            if (section == SettingsSection.SERVER_EDITOR) {
                getServerDraft(editingServerId)
            } else {
                ServerDraft()
            },
        )
    }

    var libraryDraft by remember(section, editingLibraryId) {
        mutableStateOf(
            if (section == SettingsSection.LIBRARY_SERVER_EDITOR) {
                getLibraryDraft(editingLibraryId)
            } else {
                RemoteLibraryDraft()
            },
        )
    }

    val navigateBack: () -> Unit = {
        when (section) {
            SettingsSection.SERVER_EDITOR -> {
                onClearServerVerification()
                section = SettingsSection.SERVERS
            }
            SettingsSection.LIBRARY_SERVER_EDITOR -> {
                onClearLibraryVerification()
                section = SettingsSection.SERVERS
            }
            SettingsSection.SERVERS,
            SettingsSection.LIBRARY,
            SettingsSection.FOLDERS,
            SettingsSection.TORRENT,
            SettingsSection.TORRENT_STORAGE,
            SettingsSection.PLAYBACK_HISTORY,
            SettingsSection.RATINGS,
            SettingsSection.ALERTS,
            SettingsSection.GENERAL,
            SettingsSection.ABOUT,
            -> {
                section = SettingsSection.HOME
            }
            SettingsSection.HOME -> Unit
        }
    }

    BackHandler(enabled = section != SettingsSection.HOME) {
        navigateBack()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    val title = when (section) {
                        SettingsSection.HOME -> "Настройки"
                        SettingsSection.SERVERS -> "Сетевые полки и SMB"
                        SettingsSection.SERVER_EDITOR -> if (editingServerId == null) "Новый сервер" else "Настройка сервера"
                        SettingsSection.LIBRARY_SERVER_EDITOR -> if (editingLibraryId == null) "Новая библиотека" else "Настройка библиотеки"
                        SettingsSection.LIBRARY -> "Библиотека"
                        SettingsSection.FOLDERS -> "Папки и загрузки"
                        SettingsSection.TORRENT -> "Раздача на телефоне"
                        SettingsSection.TORRENT_STORAGE -> "Локации и серверы"
                        SettingsSection.PLAYBACK_HISTORY -> "История прослушивания"
                        SettingsSection.RATINGS -> "Рейтинг книг"
                        SettingsSection.ALERTS -> "Оповещения о новинках"
                        SettingsSection.GENERAL -> "Общие настройки"
                        SettingsSection.ABOUT -> "О приложении"
                    }
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    if (section != SettingsSection.HOME) {
                        IconButton(onClick = navigateBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                        }
                    }
                },
                actions = {
                    when (section) {
                        SettingsSection.HOME -> {
                            IconButton(
                                onClick = {
                                    searchOpen = !searchOpen
                                    if (!searchOpen) searchQuery = ""
                                },
                            ) {
                                Icon(
                                    imageVector = if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                                    contentDescription = "Поиск по настройкам",
                                )
                            }
                        }
                        SettingsSection.SERVERS -> {
                            IconButton(
                                onClick = {
                                    onClearServerVerification()
                                    editingServerId = null
                                    editorDraft = getServerDraft(null)
                                    section = SettingsSection.SERVER_EDITOR
                                },
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "Добавить сервер")
                            }
                        }
                        SettingsSection.SERVER_EDITOR -> {
                            IconButton(
                                enabled = editorDraft.isValid,
                                onClick = {
                                    onSaveServerDraft(editorDraft) {
                                        section = SettingsSection.SERVERS
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = "Сохранить")
                            }
                        }
                        SettingsSection.LIBRARY_SERVER_EDITOR -> {
                            IconButton(
                                enabled = libraryDraft.isValid,
                                onClick = {
                                    onSaveLibraryDraft(libraryDraft) {
                                        section = SettingsSection.SERVERS
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.Check, contentDescription = "Сохранить")
                            }
                        }
                        else -> Unit
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (section) {
                SettingsSection.HOME -> SettingsHomeScreen(
                    stats = stats,
                    settings = settings,
                    downloadState = downloadState,
                    playbackHistoryCount = playbackHistory.size,
                    ratedBooksCount = bookRatings.size,
                    unseenAlertHitsCount = unseenAlertHitsCount,
                    appUpdateState = appUpdateState,
                    searchOpen = searchOpen,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    onOpenSection = { target -> section = target },
                )
                SettingsSection.SERVERS -> ServersListScreen(
                    settings = settings,
                    verifyingServerId = verifyingServerId,
                    verifyingLibraryId = verifyingLibraryId,
                    onSelectActiveServer = onSelectActiveServer,
                    onVerifyServer = onVerifyServerProfile,
                    onAddServer = {
                        onClearServerVerification()
                        editingServerId = null
                        editorDraft = getServerDraft(null)
                        section = SettingsSection.SERVER_EDITOR
                    },
                    onEditServer = { serverId ->
                        onClearServerVerification()
                        editingServerId = serverId
                        editorDraft = getServerDraft(serverId)
                        section = SettingsSection.SERVER_EDITOR
                    },
                    onDuplicateServer = onDuplicateServer,
                    onDeleteServer = onDeleteServer,
                    onToggleLibraryEnabled = onToggleLibraryEnabled,
                    onVerifyLibrary = onVerifyLibraryProfile,
                    onAddLibrary = {
                        onClearLibraryVerification()
                        editingLibraryId = null
                        libraryDraft = getLibraryDraft(null)
                        section = SettingsSection.LIBRARY_SERVER_EDITOR
                    },
                    onEditLibrary = { libId ->
                        onClearLibraryVerification()
                        editingLibraryId = libId
                        libraryDraft = getLibraryDraft(libId)
                        section = SettingsSection.LIBRARY_SERVER_EDITOR
                    },
                    onDuplicateLibrary = onDuplicateLibrary,
                    onDeleteLibrary = onDeleteLibrary,
                    onToggleAutoSwitch = onToggleAutoSwitch,
                    onRunAutoSwitchNow = onRunAutoSwitchNow,
                    onPickWatchFolder = onPickWatchFolder,
                    onClearWatchFolder = onClearWatchFolder,
                )
                SettingsSection.SERVER_EDITOR -> ServerEditorScreen(
                    draft = editorDraft,
                    verification = serverVerification,
                    isExisting = editingServerId != null,
                    onDraftChange = { editorDraft = it },
                    onTestConnection = { onTestServerDraft(editorDraft) },
                    onTestInbox = { onTestInboxDraft(editorDraft) },
                    onTestCompleted = { onTestCompletedDraft(editorDraft) },
                    onClearInboxVerification = onClearInboxVerification,
                    onClearCompletedVerification = onClearCompletedVerification,
                    onClearAllVerification = onClearServerVerification,
                    onSave = {
                        onSaveServerDraft(editorDraft) {
                            section = SettingsSection.SERVERS
                        }
                    },
                    onDelete = {
                        editingServerId?.let { id ->
                            onDeleteServer(id)
                            section = SettingsSection.SERVERS
                        }
                    },
                )
                SettingsSection.LIBRARY_SERVER_EDITOR -> RemoteLibraryEditorScreen(
                    draft = libraryDraft,
                    verification = libraryVerification,
                    isExisting = editingLibraryId != null,
                    onDraftChange = { libraryDraft = it },
                    onTestConnection = { onTestLibraryDraft(libraryDraft) },
                    onClearVerification = onClearLibraryVerification,
                    onSave = {
                        onSaveLibraryDraft(libraryDraft) {
                            section = SettingsSection.SERVERS
                        }
                    },
                    onDelete = {
                        editingLibraryId?.let { id ->
                            onDeleteLibrary(id)
                            section = SettingsSection.SERVERS
                        }
                    },
                )
                SettingsSection.LIBRARY -> LibrarySettingsSubScreen(
                    stats = stats,
                    settings = settings,
                    downloadState = downloadState,
                    preferredCoversQuality = settings.preferredCoversQuality,
                    onPreferredCoversQualityChange = onPreferredCoversQualityChange,
                    onToggleCatalogAutoCheck = onToggleCatalogAutoCheck,
                    onCatalogUpdateIntervalChange = onCatalogUpdateIntervalChange,
                    onToggleCatalogAutoApplyUpdates = onToggleCatalogAutoApplyUpdates,
                    onCatalogMirrorModeChange = onCatalogMirrorModeChange,
                    onImportDatabase = onImportDatabase,
                    onImportCoversDb = onImportCoversDb,
                    onSyncAllDatabasesOneClick = onSyncAllDatabasesOneClick,
                    onCheckCatalogUpdate = onCheckCatalogUpdate,
                    onApplyIncrementalUpdates = onApplyIncrementalUpdates,
                    onDownloadCatalogWithCovers = onDownloadCatalogWithCovers,
                    onDownloadCatalogOnly = onDownloadCatalogOnly,
                    onDownloadCatalogFromTorrent = onDownloadCatalogFromTorrent,
                    onCancelCatalogDownload = onCancelCatalogDownload,
                    onDownloadCoversOnly = onDownloadCoversOnly,
                    onDeleteCoversDb = onDeleteCoversDb,
                    onReloadCatalog = onReloadCatalog,
                )
                SettingsSection.FOLDERS -> FoldersSettingsSubScreen(
                    settings = settings,
                    hasAllFilesAccess = hasAllFilesAccess,
                    onPickDownloadFolder = onPickDownloadFolder,
                    onResetDownloadFolderDefault = onResetDownloadFolderDefault,
                    onAddLibraryFolder = onAddLibraryFolder,
                    onRemoveLibraryFolder = onRemoveLibraryFolder,
                    onRequestAllFilesAccess = onRequestAllFilesAccess,
                    onPhoneAudioTemplateChange = onPhoneAudioTemplateChange,
                )
                SettingsSection.TORRENT -> TorrentSettingsSubScreen(
                    settings = settings,
                    onToggleWifiOnly = onToggleWifiOnly,
                    onToggleWarmUpLocalDht = onToggleWarmUpLocalDht,
                    getLocalDhtStatus = getLocalDhtStatus,
                    onSeedingModeChange = onTorrentSeedingModeChange,
                )
                SettingsSection.TORRENT_STORAGE -> TorrentStorageSettingsScreen(
                    settings = settings,
                    onIntegrationModeChange = onIntegrationModeChange,
                    onSaveTemplate = onSavePathTemplate,
                    onDeleteTemplate = onDeletePathTemplate,
                    onDefaultAudioTemplateChange = onDefaultAudioTemplateChange,
                    onPhoneAudioTemplateChange = onPhoneAudioTemplateChange,
                    onMissingPolicyChange = onMissingPolicyChange,
                    onLoadSampleBooks = onLoadSamplePreviewBooks,
                    onSearchCatalogBooks = onSearchCatalogPreviewBooks,
                    onLoadRawFields = onLoadRawFieldsForPreview,
                    onGetManagedApiPassword = onGetManagedApiPassword,
                    onGetManagedSmbPassword = onGetManagedSmbPassword,
                    onSaveManagedServer = onSaveManagedServer,
                    onDeleteManagedServer = onDeleteManagedServer,
                    onSelectActiveManagedServer = onSelectActiveManagedServer,
                    onTestManagedServer = onTestManagedServer,
                    onRunDiagnostics = onRunManagedServerDiagnostics,
                    onToggleAutoSwitch = onToggleAutoSwitch,
                    onRunAutoSwitchNow = onRunAutoSwitchNow,
                    onOpenShelvesAndLegacy = { section = SettingsSection.SERVERS },
                    onOpenBatchTorrentLink = onOpenBatchTorrentLink,
                )
                SettingsSection.PLAYBACK_HISTORY -> PlaybackHistorySettingsSubScreen(
                    history = playbackHistory,
                    selectedFilterMonths = settings.historyFilterMonths,
                    onSelectFilterMonths = onSelectHistoryFilterMonths,
                    onClearOlderThanDays = onClearHistoryOlderThanDays,
                    onClearOlderThanMonths = onClearHistoryOlderThanMonths,
                    onClearAll = onClearAllHistory,
                    expandTitlesByDefault = settings.expandBookTitles,
                    resolveCoverModel = resolveHistoryCoverModel,
                    loadCheckpoints = loadPositionCheckpoints,
                    onPlayAtPosition = onPlayHistoryAtPosition,
                    historySyncEnabled = settings.historySyncEnabled,
                    historySyncTransport = settings.historySyncTransport,
                    historySyncPrimaryUnc = settings.historySyncPrimaryUnc,
                    historySyncSecondaryUnc = settings.historySyncSecondaryUnc,
                    historySyncUsername = settings.historySyncUsername,
                    historySyncAnonymous = settings.historySyncAnonymous,
                    historySyncWebDavUrl = settings.historySyncWebDavUrl,
                    historySyncWebDavUsername = settings.historySyncWebDavUsername,
                    historySyncGoogleClientId = settings.historySyncGoogleClientId,
                    historySyncGoogleEmail = settings.historySyncGoogleEmail,
                    historySyncAutoPrefetchLatest = settings.historySyncAutoPrefetchLatest,
                    onToggleHistorySyncAutoPrefetchLatest = onToggleHistorySyncAutoPrefetchLatest,
                    getHistorySyncPassword = getHistorySyncPassword,
                    getHistorySyncWebDavPassword = getHistorySyncWebDavPassword,
                    getHistorySyncGoogleClientSecret = getHistorySyncGoogleClientSecret,
                    historySyncStatus = historySyncStatus,
                    onSaveHistorySyncConfig = onSaveHistorySyncConfig,
                    onTestHistorySyncFolder = onTestHistorySyncFolder,
                    onSaveHistorySyncWebDavConfig = onSaveHistorySyncWebDavConfig,
                    onTestHistorySyncWebDav = onTestHistorySyncWebDav,
                    onSaveHistorySyncGoogleConfig = onSaveHistorySyncGoogleConfig,
                    onSignInHistorySyncGoogle = onSignInHistorySyncGoogle,
                    onSignOutHistorySyncGoogle = onSignOutHistorySyncGoogle,
                    onTestHistorySyncGoogle = onTestHistorySyncGoogle,
                    onSyncHistoryNow = onSyncHistoryNow,
                )
                SettingsSection.RATINGS -> BookRatingsSettingsSubScreen(
                    ratings = bookRatings,
                    showBookRatings = settings.showBookRatings,
                    expandTitlesByDefault = settings.expandBookTitles,
                    onToggleShowBookRatings = onToggleShowBookRatings,
                    resolveCoverModel = resolveRatingCoverModel,
                    onChangeRating = onChangeBookRating,
                    onOpenEditRatingDialog = onOpenEditBookRatingDialog,
                    onDeleteRating = onDeleteBookRating,
                    onClearAllRatings = onClearAllBookRatings,
                    onOpenBookInCatalog = onOpenRatedBookInCatalog,
                    onSaveLlmExport = onSaveRatingsLlmExport,
                    onShareLlmExport = onShareRatingsLlmExport,
                )
                SettingsSection.ALERTS -> CatalogAlertsSettingsSubScreen(
                    rules = settings.alertRules,
                    unseenHitsCount = unseenAlertHitsCount,
                    totalHitsCount = totalAlertHitsCount,
                    suggestValues = onSuggestAlertValues,
                    onAddRule = onAddAlertRule,
                    onToggleRule = onToggleAlertRule,
                    onRemoveRule = onRemoveAlertRule,
                    onCheckRecentNow = onCheckRecentAlertsNow,
                )
                SettingsSection.GENERAL -> GeneralSettingsSubScreen(
                    settings = settings,
                    onToggleShowCovers = onToggleShowCovers,
                    onToggleNetworkCoverBypass = onToggleNetworkCoverBypass,
                    onToggleWifiOnly = onToggleWifiOnly,
                    onSeederFreshnessChange = onSeederFreshnessChange,
                    onExportSettings = onExportSettings,
                    onImportSettings = onImportSettings,
                    onExportDebugLog = onExportDebugLog,
                    onReopenOnboarding = onReopenOnboarding,
                )
                SettingsSection.ABOUT -> AboutSettingsSubScreen(
                    stats = stats,
                    settings = settings,
                    appUpdateState = appUpdateState,
                    onCheckAppUpdate = onCheckAppUpdate,
                    onDownloadAndInstallAppUpdate = onDownloadAndInstallAppUpdate,
                    onInstallDownloadedApk = onInstallDownloadedApk,
                    onSetDeveloperModeEnabled = onSetDeveloperModeEnabled,
                    getDeveloperApkSmbPassword = getDeveloperApkSmbPassword,
                    onSaveDeveloperApkSmbConfig = onSaveDeveloperApkSmbConfig,
                    onTestDeveloperApkSmbFolder = onTestDeveloperApkSmbFolder,
                )
            }
        }
    }
}

@Composable
private fun SettingsHomeScreen(
    stats: CatalogStats,
    settings: AppSettings,
    downloadState: CatalogDownloadState,
    playbackHistoryCount: Int = 0,
    ratedBooksCount: Int = 0,
    unseenAlertHitsCount: Int = 0,
    appUpdateState: com.rubooks.app.data.model.AppUpdateState,
    searchOpen: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onOpenSection: (SettingsSection) -> Unit,
) {
    val nf = remember { NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU")) }
    val q = searchQuery.trim().lowercase()
    fun matches(vararg keywords: String): Boolean {
        if (q.isEmpty()) return true
        return keywords.any { it.contains(q) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (searchOpen) {
            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    placeholder = { Text("Поиск: сервер, smb, обложки, папки, wifi...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
            }
        }

        val libNames = settings.libraryServers.joinToString(" ") { it.name.lowercase() }
        if (matches("сервер", "локац", "smb", "торрент", "дом", "работа", "watch", "torrent", "magnet", "полк", "папк", "qbittorrent", "synology", settings.activeManagedServer?.name.orEmpty().lowercase(), settings.activeServer?.name.orEmpty().lowercase(), libNames)) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSection(SettingsSection.TORRENT_STORAGE) },
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val locCount = settings.managedServers.size
                        SettingsSectionRowHeader(
                            icon = Icons.Rounded.Dns,
                            iconBg = Color(0xFF153B5E),
                            iconTint = Color(0xFF5FB3FF),
                            title = "Локации и серверы",
                            subtitle = "Дом / Работа, горячая папка, клиент + папки и полки",
                            badgeText = if (locCount > 0) "$locCount" else null,
                        )
                        val activeManaged = settings.activeManagedServer
                        val activeLegacy = settings.activeServer
                        val isRemoteActive = settings.integrationMode != DownloadIntegrationMode.DISABLED_REMOTE &&
                            (activeManaged != null || (activeLegacy != null && settings.watchTargetMode == WatchTargetMode.SMB))
                        val statusBg = if (isRemoteActive) {
                            Color(0xFF132E22)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)
                        }
                        val statusBorder = if (isRemoteActive) {
                            Color(0xFF2E6F4E)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = statusBg,
                            border = BorderStroke(1.dp, statusBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                when {
                                    settings.integrationMode != DownloadIntegrationMode.DISABLED_REMOTE && activeManaged != null -> {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF4CAF50)),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Локация: ${activeManaged.name}  •  ${activeManaged.dispatchMode.shortRu}",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFFE0F2E9),
                                            )
                                            val secondary = if (activeManaged.dispatchMode == com.rubooks.app.data.torrents.LocationDispatchMode.WATCH_FOLDER) {
                                                activeManaged.watchFolderUnc.ifBlank { activeManaged.smbShareUnc }
                                            } else {
                                                "${activeManaged.clientType.titleRu}  •  ${activeManaged.baseUrl()}"
                                            }
                                            Text(
                                                text = secondary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFFA7D3BA),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    settings.integrationMode != DownloadIntegrationMode.DISABLED_REMOTE && activeLegacy != null && settings.watchTargetMode == WatchTargetMode.SMB -> {
                                        Box(
                                            modifier = Modifier
                                                .size(10.dp)
                                                .clip(CircleShape)
                                                .background(Color(0xFF4CAF50)),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Активный: ${activeLegacy.name}",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                color = Color(0xFFE0F2E9),
                                            )
                                            Text(
                                                text = "${activeLegacy.host}  •  .${activeLegacy.exportFormat.ext}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color(0xFFA7D3BA),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    else -> {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Только телефон (без сервера)",
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                            Text(
                                                text = "Книги скачиваются напрямую в память устройства",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        val enabledLibs = settings.enabledLibraries
                        if (enabledLibs.isNotEmpty()) {
                            Text(
                                text = "Сетевые полки (${enabledLibs.size}): ${enabledLibs.joinToString(", ") { it.name }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (matches("библиотека", "база", "каталог", "обложк", "github", "covers", "sqlite")) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSection(SettingsSection.LIBRARY) },
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        val updateBadge = if (
                            downloadState.hasCatalogUpdate ||
                            downloadState.hasCoversUpdate ||
                            downloadState.hasIncrementalUpdates
                        ) {
                            "Обн."
                        } else {
                            null
                        }
                        SettingsSectionRowHeader(
                            icon = Icons.Rounded.LibraryBooks,
                            iconBg = Color(0xFF33275E),
                            iconTint = Color(0xFFB39DFF),
                            title = "Библиотека",
                            subtitle = "База книг и обложек",
                            badgeText = updateBadge,
                            badgeGreen = updateBadge != null,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            LibraryStatMiniTile(
                                icon = Icons.Rounded.MenuBook,
                                value = if (stats.totalBooks > 0) nf.format(stats.totalBooks) else "Нет",
                                label = "книг",
                                modifier = Modifier.weight(1f),
                            )
                            LibraryStatMiniTile(
                                icon = Icons.Rounded.PhotoLibrary,
                                value = if (stats.coversDbCount > 0) nf.format(stats.coversDbCount) else "0",
                                label = "обложек",
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        if (matches("папк", "загрузк", "хранилищ", "доступ", "файлы")) {
            item {
                val extraCount = settings.extraLibraryFolders.size
                val summary = buildString {
                    append(settings.downloadFolderPath)
                    if (extraCount > 0) append("  •  +$extraCount доп.")
                }
                SettingsMenuCard(
                    icon = Icons.Rounded.Folder,
                    iconBg = Color(0xFF423615),
                    iconTint = Color(0xFFF3C64F),
                    title = "Папки и загрузки",
                    subtitle = summary,
                    onClick = { onOpenSection(SettingsSection.FOLDERS) },
                )
            }
        }

        if (matches("торрент", "раздач", "сид", "заряд", "батаре", "трафик", "wifi", "телефон")) {
            item {
                val subtitle = buildString {
                    append(settings.torrentSeedingMode.title)
                    if (settings.wifiOnly) append("  •  только Wi-Fi")
                }
                SettingsMenuCard(
                    icon = Icons.Rounded.Download,
                    iconBg = Color(0xFF28334A),
                    iconTint = Color(0xFF7CB4FF),
                    title = "Раздача на телефоне",
                    subtitle = subtitle,
                    onClick = { onOpenSection(SettingsSection.TORRENT) },
                )
            }
        }

        if (matches("оповещ", "подписк", "новинк", "автор", "чтец", "жанр", "уведомл")) {
            item {
                val activeRules = settings.alertRules.count { it.enabled }
                val alertsSub = if (activeRules > 0) {
                    "Подписок: $activeRules" + if (unseenAlertHitsCount > 0) "  •  новых книг: $unseenAlertHitsCount" else "  •  любимые авторы, чтецы и жанры"
                } else {
                    "Любимые авторы, чтецы и жанры при обновлениях"
                }
                SettingsMenuCard(
                    icon = Icons.Rounded.NotificationsActive,
                    iconBg = Color(0xFF1F3D2B),
                    iconTint = Color(0xFF66BB6A),
                    title = "Оповещения",
                    subtitle = alertsSub,
                    badgeText = if (unseenAlertHitsCount > 0) "+$unseenAlertHitsCount" else null,
                    badgeGreen = unseenAlertHitsCount > 0,
                    onClick = { onOpenSection(SettingsSection.ALERTS) },
                )
            }
        }

        if (matches("рейтинг", "оценк", "звезд", "звёзд", "вкус", "ии", "llm", "chatgpt", "экспорт", "прослушан")) {
            item {
                val visibilityLabel = if (settings.showBookRatings) "звёздочки вкл." else "звёздочки скрыты"
                val ratingSub = if (ratedBooksCount > 0) {
                    "Оценено книг: $ratedBooksCount  •  $visibilityLabel  •  экспорт для ИИ"
                } else {
                    "Звёздочки под обложками ($visibilityLabel) и экспорт для ИИ"
                }
                SettingsMenuCard(
                    icon = Icons.Rounded.Star,
                    iconBg = Color(0xFF423615),
                    iconTint = Color(0xFFFFC107),
                    title = "Рейтинг книг",
                    subtitle = ratingSub,
                    badgeText = if (ratedBooksCount > 0) "$ratedBooksCount" else null,
                    onClick = { onOpenSection(SettingsSection.RATINGS) },
                )
            }
        }

        if (matches("истор", "прослуш", "позиц", "глав", "чекпоинт", "восстанов", "бэкап")) {
            item {
                val histSub = if (playbackHistoryCount > 0) {
                    "Книг: $playbackHistoryCount  •  сохранённые позиции и восстановление"
                } else {
                    "Сохранённые позиции прослушивания книг"
                }
                SettingsMenuCard(
                    icon = Icons.Rounded.History,
                    iconBg = Color(0xFF1F3D2B),
                    iconTint = Color(0xFF81C784),
                    title = "История прослушивания",
                    subtitle = histSub,
                    onClick = { onOpenSection(SettingsSection.PLAYBACK_HISTORY) },
                )
            }
        }

        if (matches("общие", "wifi", "сеть", "сид", "обложк", "мастер", "настройк", "экспорт", "импорт", "бэкап", "резерв", "json", "перенос", "лог", "отлад", "диагност", "ошиб")) {
            item {
                SettingsMenuCard(
                    icon = Icons.Rounded.Settings,
                    iconBg = Color(0xFF1F3846),
                    iconTint = Color(0xFF7AD7F0),
                    title = "Общие настройки",
                    subtitle = "Обложки, сеть, бэкап JSON, отладочный лог и мастер",
                    onClick = { onOpenSection(SettingsSection.GENERAL) },
                )
            }
        }

        if (matches("о прилож", "версия", "обновлен", "apk", "rubooks", BuildConfig.VERSION_NAME.lowercase())) {
            item {
                val updateSub = if (appUpdateState.hasUpdate && appUpdateState.availableRelease != null) {
                    "Доступно обновление: ${appUpdateState.availableRelease.tagName}  •  текущая v${BuildConfig.VERSION_NAME}"
                } else {
                    "RuBooks v${BuildConfig.VERSION_NAME} (сборка ${BuildConfig.VERSION_CODE})"
                }
                SettingsMenuCard(
                    icon = Icons.Rounded.Info,
                    iconBg = if (appUpdateState.hasUpdate) Color(0xFF1B4332) else Color(0xFF2B2F36),
                    iconTint = if (appUpdateState.hasUpdate) Color(0xFF66BB6A) else Color(0xFFB8C0CC),
                    title = "О приложении",
                    subtitle = updateSub,
                    badgeText = if (appUpdateState.hasUpdate) appUpdateState.availableRelease?.tagName else null,
                    badgeGreen = appUpdateState.hasUpdate,
                    onClick = { onOpenSection(SettingsSection.ABOUT) },
                )
            }
        }
    }
}

@Composable
private fun SettingsSectionRowHeader(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    badgeText: String? = null,
    badgeGreen: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!badgeText.isNullOrBlank()) {
            Surface(
                shape = CircleShape,
                color = if (badgeGreen) Color(0xFF2E7D32) else MaterialTheme.colorScheme.surface,
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (badgeGreen) Color.White else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsMenuCard(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    badgeText: String? = null,
    badgeGreen: Boolean = false,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        ),
    ) {
        Box(modifier = Modifier.padding(16.dp)) {
            SettingsSectionRowHeader(
                icon = icon,
                iconBg = iconBg,
                iconTint = iconTint,
                title = title,
                subtitle = subtitle,
                badgeText = badgeText,
                badgeGreen = badgeGreen,
            )
        }
    }
}

@Composable
private fun LibraryStatMiniTile(
    icon: ImageVector,
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Column {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
