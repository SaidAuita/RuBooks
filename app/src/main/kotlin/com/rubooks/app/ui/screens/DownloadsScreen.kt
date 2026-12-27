package com.rubooks.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import com.rubooks.app.ui.theme.isAppDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rubooks.app.torrent.BatteryOptimizationHelper
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.PlaybackProgressMigrationHelper
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LibraryBrowserMode
import com.rubooks.app.data.model.RemoteFolderBrowser
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.model.TorrentDownloadItem
import com.rubooks.app.data.model.TorrentStateLabel
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrents.ManagedServerProfile
import com.rubooks.app.ui.components.BookCoverWithRating
import com.rubooks.app.ui.components.ExpandableBookTitle
import com.rubooks.app.ui.components.FolderBreadcrumbsBar
import com.rubooks.app.ui.components.ManagedTaskCard
import com.rubooks.app.ui.components.ProgressOutlinedButton
import com.rubooks.app.ui.components.RemoteBookActionRow
import com.rubooks.app.ui.components.RemoteBookCard
import com.rubooks.app.ui.components.RemoteFolderRowCard
import com.rubooks.app.ui.components.RemoteSourceHeaderCard
import com.rubooks.app.ui.components.buildRemoteStatusLine
import com.rubooks.app.ui.components.formatBytes
import com.rubooks.app.ui.components.formatSmbCopyStatus

@Composable
fun DownloadsScreen(
    downloads: List<TorrentDownloadItem>,
    completedSmbConfigured: Boolean,
    watchHostLabel: String,
    smbCompletedUnc: String,
    homeTrackedBooks: List<HomeTrackedBook>,
    remoteServerBooks: List<RemoteServerBook>,
    smbCopyJobs: List<SmbCopyProgress>,
    isCheckingHomeServer: Boolean,
    lastHomeCheckedAtMs: Long,
    isServerBooksFromCache: Boolean = false,
    homeServerError: String?,
    serverSortOrder: ServerBookSortOrder,
    serverSortAscending: Boolean = false,
    serverOnlyFolders: Boolean,
    remoteSearchQuery: String = "",
    browserMode: LibraryBrowserMode = LibraryBrowserMode.LIST,
    expandTitlesByDefault: Boolean = false,
    playbackProgressMap: Map<String, BookProgressRecord> = emptyMap(),
    managedTasks: List<ManagedTorrentTaskRecord> = emptyList(),
    managedServers: List<ManagedServerProfile> = emptyList(),
    activeManagedServerId: String? = null,
    liveServerTasks: Map<String, List<com.rubooks.app.data.torrents.ManagedRemoteTaskInfo>> = emptyMap(),
    fetchingFromServerTopicIds: Set<String> = emptySet(),
    isSyncingManagedTasks: Boolean = false,
    onSyncManagedTasks: () -> Unit = {},
    onRetryManagedTask: (String) -> Unit = {},
    onPauseManagedTask: (String) -> Unit = {},
    onResumeManagedTask: (String) -> Unit = {},
    onPlayManagedTask: (String) -> Unit = {},
    onCopyManagedTask: (String) -> Unit = {},
    onRemoveManagedTask: (String) -> Unit = {},
    onRemoteSearchQueryChange: (String) -> Unit = {},
    onServerSortOrderChange: (ServerBookSortOrder) -> Unit,
    onServerOnlyFoldersChange: (Boolean) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onResumeFull: (String) -> Unit = onResume,
    onUpdateChapters: (String, Set<Int>?) -> Unit = { _, _ -> },
    onEnsureManifest: (String) -> Unit = {},
    onDelete: (String, Boolean) -> Unit,
    onPlayReady: (TorrentDownloadItem) -> Unit,
    canUploadToServer: Boolean = false,
    uploadTargetLabel: String = "",
    onSendTorrentToServer: (item: TorrentDownloadItem, uploadLocalFiles: Boolean, connectTorrent: Boolean, deleteLocal: Boolean) -> Unit = { _, _, _, _ -> },
    onRefreshHomeServer: (forceFullScan: Boolean) -> Unit,
    onCopyRemoteBook: (RemoteServerBook) -> Unit,
    onPlayRemoteBook: (RemoteServerBook) -> Unit,
    onRemoveHomeTracked: (String) -> Unit,
    onCancelSmbCopy: (topicId: String?, jobKey: String?) -> Unit = { _, _ -> },
    onLinkRemoteTorrent: ((RemoteServerBook) -> Unit)? = null,
    onOpenLibraryTab: () -> Unit,
    onGoToPhoneLibrary: () -> Unit = onOpenLibraryTab,
) {
    var showManagedTasks by rememberSaveable { mutableStateOf(true) }
    var showPhoneTorrents by rememberSaveable { mutableStateOf(true) }
    var showAllServerBooks by remember(remoteServerBooks.size) { mutableStateOf(true) }
    var pendingDeleteTorrent by remember { mutableStateOf<TorrentDownloadItem?>(null) }
    var pendingSendToServerTorrent by remember { mutableStateOf<TorrentDownloadItem?>(null) }
    var sendToServerUploadFiles by remember { mutableStateOf(false) }
    var sendToServerConnectTorrent by remember { mutableStateOf(true) }
    var sendToServerDeleteLocal by remember { mutableStateOf(true) }
    var editingChaptersTorrentHash by remember { mutableStateOf<String?>(null) }
    var currentTreePath by rememberSaveable(smbCompletedUnc) { mutableStateOf("") }
    var batteryBannerDismissed by rememberSaveable { mutableStateOf(false) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isIgnoringBatteryOpt by remember {
        mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isIgnoringBatteryOpt = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val hasActivePhoneDownloads = remember(downloads) {
        downloads.any {
            it.state == TorrentStateLabel.DOWNLOADING ||
                it.state == TorrentStateLabel.METADATA ||
                it.state == TorrentStateLabel.CHECKING
        }
    }

    val unlinkedAll = remember(remoteServerBooks) {
        remoteServerBooks.filter { it.matchedTopicId == null }
    }
    val unlinkedRemotes = remember(unlinkedAll, serverOnlyFolders, serverSortOrder, serverSortAscending, remoteSearchQuery) {
        RemoteServerBooksHelper.filterAndSort(
            books = unlinkedAll,
            onlyFolders = serverOnlyFolders,
            sortOrder = serverSortOrder,
            query = remoteSearchQuery,
            sortAscending = serverSortAscending,
        )
    }
    val rootSubPath = remember(smbCompletedUnc) {
        SmbWatchConfig.parsePath(smbCompletedUnc)?.third.orEmpty()
    }
    val folderLevel = remember(unlinkedAll, rootSubPath, currentTreePath, serverSortOrder, serverSortAscending, browserMode, remoteSearchQuery) {
        if (browserMode == LibraryBrowserMode.TREE && remoteSearchQuery.isBlank() && unlinkedAll.isNotEmpty()) {
            RemoteFolderBrowser.buildLevel(
                books = unlinkedAll,
                rootSubPath = rootSubPath,
                currentPath = currentTreePath,
                sortOrder = serverSortOrder,
                sortAscending = serverSortAscending,
            )
        } else {
            null
        }
    }
    val copyByPath = remember(smbCopyJobs) { smbCopyJobs.associateBy { it.key } }

    BackHandler(
        enabled = showAllServerBooks &&
            folderLevel != null &&
            currentTreePath.isNotEmpty(),
    ) {
        currentTreePath = currentTreePath.substringBeforeLast('\\', "")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (downloads.isEmpty() && homeTrackedBooks.isEmpty() && smbCopyJobs.isEmpty() && remoteServerBooks.isEmpty() && managedTasks.isEmpty() && !completedSmbConfigured) {
            item {
                Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Активных загрузок нет",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Найдите книгу в Каталоге и нажмите «Скачать» на телефон или «На $watchHostLabel» для скачивания на сервере.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (managedTasks.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showManagedTasks = !showManagedTasks }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (showManagedTasks) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (showManagedTasks) "Свернуть" else "Развернуть",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Книги на сервере (${managedTasks.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(
                        onClick = onSyncManagedTasks,
                        enabled = !isSyncingManagedTasks,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isSyncingManagedTasks) "Синк..." else "Обновить",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            if (showManagedTasks) {
                items(managedTasks, key = { "tsm_${it.taskUid}" }) { mTask ->
                    val srv = managedServers.firstOrNull { it.id == mTask.serverId }
                    val jobForTask = smbCopyJobs.firstOrNull { !it.isFinished && it.topicId == mTask.topicId }
                        ?: smbCopyJobs.firstOrNull { it.topicId == mTask.topicId }
                    val isActiveServer = activeManagedServerId == null || mTask.serverId == activeManagedServerId
                    val taskProgress = remember(mTask.topicId, mTask.smbRelativePath, playbackProgressMap) {
                        val rec = playbackProgressMap[mTask.topicId]
                            ?: PlaybackProgressMigrationHelper.selectBestProgressCandidate(
                                all = playbackProgressMap,
                                oldBookIds = listOfNotNull(
                                    mTask.topicId.takeIf { it.isNotBlank() },
                                    mTask.smbRelativePath.takeIf { it.isNotBlank() }?.let { "smb:$it" },
                                ),
                                oldFolderPath = mTask.smbRelativePath,
                            )
                        PlaybackProgressMigrationHelper.computeProgressFraction(rec)
                    }
                    ManagedTaskCard(
                        task = mTask,
                        serverName = srv?.name ?: "Сервер",
                        isActiveServer = isActiveServer,
                        hasSmbShare = srv?.smbShareUnc?.isNotBlank() == true,
                        isCopiedOnPhone = jobForTask?.isFinished == true && jobForTask.errorMessage == null,
                        smbCopyJob = jobForTask,
                        isPreparingCopy = mTask.topicId in fetchingFromServerTopicIds,
                        expandTitlesByDefault = expandTitlesByDefault,
                        listenProgressFraction = taskProgress,
                        onRetry = { onRetryManagedTask(mTask.taskUid) },
                        onPause = { onPauseManagedTask(mTask.taskUid) },
                        onResume = { onResumeManagedTask(mTask.taskUid) },
                        onPlaySmb = { onPlayManagedTask(mTask.taskUid) },
                        onCopyToPhone = { onCopyManagedTask(mTask.taskUid) },
                        onCancelCopy = { onCancelSmbCopy(mTask.topicId, jobForTask?.key) },
                        onGoToPhone = onGoToPhoneLibrary,
                        onRemoveRecord = { onRemoveManagedTask(mTask.taskUid) },
                    )
                }
            }
        }

        if (downloads.isNotEmpty()) {
            if (hasActivePhoneDownloads && !isIgnoringBatteryOpt && !batteryBannerDismissed) {
                item(key = "battery_opt_banner") {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Чтобы загрузки не останавливались при выключенном экране",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Отключите оптимизацию батареи для RuBooks, иначе система может прерывать скачивание торрентов в спящем режиме.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            ) {
                                TextButton(onClick = { batteryBannerDismissed = true }) {
                                    Text("Позже")
                                }
                                Button(
                                    onClick = { BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context) },
                                ) {
                                    Text("Разрешить")
                                }
                            }
                        }
                    }
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showPhoneTorrents = !showPhoneTorrents }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (showPhoneTorrents) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showPhoneTorrents) "Свернуть" else "Развернуть",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Торренты на телефоне (${downloads.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showPhoneTorrents) {
                items(downloads, key = { it.infoHash }) { item ->
                    val listenProgress = remember(item.infoHash, item.topicId, item.savePath, playbackProgressMap) {
                        val rec = PlaybackProgressMigrationHelper.findProgressForTorrent(
                            topicId = item.topicId,
                            infoHash = item.infoHash,
                            savePath = item.savePath,
                            allProgress = playbackProgressMap,
                        )
                        PlaybackProgressMigrationHelper.computeProgressFraction(rec)
                    }
                    DownloadCard(
                        item = item,
                        expandTitlesByDefault = expandTitlesByDefault,
                        listenProgressFraction = listenProgress,
                        canUploadToServer = canUploadToServer,
                        onPause = { onPause(item.infoHash) },
                        onResume = { onResume(item.infoHash) },
                        onResumeFull = { onResumeFull(item.infoHash) },
                        onEditChapters = { editingChaptersTorrentHash = item.infoHash },
                        onSendToServer = {
                            val isFull = (item.progress * 100).toInt() >= 100 && !item.isPartialSelection
                            sendToServerUploadFiles = isFull
                            sendToServerConnectTorrent = true
                            sendToServerDeleteLocal = true
                            pendingSendToServerTorrent = item
                        },
                        onDelete = {
                            if (item.state == TorrentStateLabel.COMPLETED || item.state == TorrentStateLabel.SEEDING) {
                                pendingDeleteTorrent = item
                            } else {
                                onDelete(item.infoHash, true)
                            }
                        },
                        onPlayReady = { onPlayReady(item) },
                    )
                }
            }
        }

        val standaloneSmbCopyJobs = smbCopyJobs.filter { job ->
            managedTasks.none { it.topicId == job.topicId }
        }
        if (standaloneSmbCopyJobs.isNotEmpty()) {
            item {
                Text(
                    text = "Копирование с сервера (SMB)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            items(standaloneSmbCopyJobs, key = { it.key }) { job ->
                SmbCopyCard(
                    job = job,
                    expandTitlesByDefault = expandTitlesByDefault,
                    onCancel = { onCancelSmbCopy(job.topicId, job.key) },
                    onOpenLibraryTab = onGoToPhoneLibrary,
                )
            }
        }

        if (completedSmbConfigured || homeTrackedBooks.isNotEmpty() || remoteServerBooks.isNotEmpty()) {
            item {
                val statusLine = buildRemoteStatusLine(
                    configured = completedSmbConfigured,
                    unconfiguredHint = "Укажите «Папку готовых книг (SMB)» в Настройках, чтобы отслеживать скачанные на сервере книги, слушать их по Wi-Fi или забирать на телефон.",
                    isScanning = isCheckingHomeServer,
                    scanningText = "Проверяю папку готовых книг...",
                    error = homeServerError,
                    lastCheckedAtMs = lastHomeCheckedAtMs,
                    isFromCache = isServerBooksFromCache,
                    sourceUnc = smbCompletedUnc,
                )
                RemoteSourceHeaderCard(
                    title = watchHostLabel,
                    configured = completedSmbConfigured,
                    isScanning = isCheckingHomeServer,
                    hasBooks = remoteServerBooks.isNotEmpty(),
                    statusLine = statusLine,
                    isError = homeServerError != null && completedSmbConfigured,
                    searchQuery = remoteSearchQuery,
                    onSearchQueryChange = onRemoteSearchQueryChange,
                    onlyFolders = serverOnlyFolders,
                    sortOrder = serverSortOrder,
                    sortAscending = serverSortAscending,
                    onOnlyFoldersChange = onServerOnlyFoldersChange,
                    onSortOrderChange = onServerSortOrderChange,
                    onRefresh = { onRefreshHomeServer(false) },
                    onRescan = { onRefreshHomeServer(true) },
                )
            }
        }

        items(homeTrackedBooks, key = { "tracked_${it.topicId}" }) { tracked ->
            val remoteMatch = remoteServerBooks.firstOrNull { it.matchedTopicId == tracked.topicId }
            val copyJob = remoteMatch?.let { copyByPath[RemoteServerBooksHelper.copyJobKey(it)] }
            HomeTrackedCard(
                tracked = tracked,
                remoteMatch = remoteMatch,
                copyJob = copyJob,
                expandTitlesByDefault = expandTitlesByDefault,
                onCopy = {
                    if (remoteMatch != null) {
                        onCopyRemoteBook(remoteMatch)
                    } else {
                        onRefreshHomeServer(false)
                    }
                },
                onStream = { remoteMatch?.let(onPlayRemoteBook) },
                onGoToPhone = onGoToPhoneLibrary,
                onCancelCopy = {
                    val key = remoteMatch?.let { RemoteServerBooksHelper.copyJobKey(it) } ?: copyJob?.key
                    onCancelSmbCopy(tracked.topicId, key)
                },
                onRemove = { onRemoveHomeTracked(tracked.topicId) },
            )
        }

        if (unlinkedAll.isNotEmpty()) {
            item {
                val countLabel = if (folderLevel != null) unlinkedAll.size else unlinkedRemotes.size
                TextButton(onClick = { showAllServerBooks = !showAllServerBooks }) {
                    Icon(
                        imageVector = if (showAllServerBooks) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Готовые книги на $watchHostLabel ($countLabel)")
                }
            }
            if (showAllServerBooks) {
                if (folderLevel != null) {
                    item(key = "dl_tree_breadcrumbs") {
                        FolderBreadcrumbsBar(
                            rootLabel = watchHostLabel,
                            breadcrumbs = folderLevel.breadcrumbs,
                            onNavigateToPath = { currentTreePath = it },
                        )
                    }
                    if (folderLevel.folders.isNotEmpty()) {
                        items(
                            folderLevel.folders,
                            key = { "dl_tree_dir_${it.path}" },
                        ) { folder ->
                            RemoteFolderRowCard(
                                folder = folder,
                                onClick = { currentTreePath = folder.path },
                            )
                        }
                    }
                    if (folderLevel.books.isNotEmpty()) {
                        items(
                            folderLevel.books,
                            key = { "dl_tree_book_${it.relativePath}" },
                        ) { remote ->
                            val activeProfile = managedServers.firstOrNull { it.id == activeManagedServerId }
                            val isLinked = com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(
                                remote = remote,
                                tasks = managedTasks,
                                activeServerId = activeManagedServerId,
                                liveTasks = activeManagedServerId?.let { liveServerTasks[it] }.orEmpty(),
                                activeProfile = activeProfile,
                            )
                            val remoteProgress = remember(remote.relativePath, remote.sourceId, remote.matchedTopicId, playbackProgressMap) {
                                val rec = PlaybackProgressMigrationHelper.findProgressForRemoteBook(remote, playbackProgressMap)
                                PlaybackProgressMigrationHelper.computeProgressFraction(rec)
                            }
                            RemoteBookCard(
                                remote = remote,
                                job = copyByPath[RemoteServerBooksHelper.copyJobKey(remote)],
                                expandTitlesByDefault = expandTitlesByDefault,
                                onPlayRemoteBook = { onPlayRemoteBook(remote) },
                                onCopyRemoteBook = { onCopyRemoteBook(remote) },
                                onGoToPhone = onGoToPhoneLibrary,
                                onCancelCopy = { onCancelSmbCopy(remote.matchedTopicId, RemoteServerBooksHelper.copyJobKey(remote)) },
                                isLinkedToTorrent = isLinked,
                                onLinkTorrent = if (onLinkRemoteTorrent != null && activeManagedServerId != null) {
                                    { onLinkRemoteTorrent(remote) }
                                } else {
                                    null
                                },
                                listenProgressFraction = remoteProgress,
                            )
                        }
                    }
                    if (folderLevel.folders.isEmpty() && folderLevel.books.isEmpty()) {
                        item {
                            Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "В этой папке книг нет.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                    }
                } else if (unlinkedRemotes.isNotEmpty()) {
                    items(unlinkedRemotes, key = { "remote_${it.relativePath}" }) { remote ->
                        val activeProfile = managedServers.firstOrNull { it.id == activeManagedServerId }
                        val isLinked = com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(
                            remote = remote,
                            tasks = managedTasks,
                            activeServerId = activeManagedServerId,
                            liveTasks = activeManagedServerId?.let { liveServerTasks[it] }.orEmpty(),
                            activeProfile = activeProfile,
                        )
                        val remoteProgress = remember(remote.relativePath, remote.sourceId, remote.matchedTopicId, playbackProgressMap) {
                            val rec = PlaybackProgressMigrationHelper.findProgressForRemoteBook(remote, playbackProgressMap)
                            PlaybackProgressMigrationHelper.computeProgressFraction(rec)
                        }
                        RemoteBookCard(
                            remote = remote,
                            job = copyByPath[RemoteServerBooksHelper.copyJobKey(remote)],
                            expandTitlesByDefault = expandTitlesByDefault,
                            onPlayRemoteBook = { onPlayRemoteBook(remote) },
                            onCopyRemoteBook = { onCopyRemoteBook(remote) },
                            onGoToPhone = onGoToPhoneLibrary,
                            onCancelCopy = { onCancelSmbCopy(remote.matchedTopicId, RemoteServerBooksHelper.copyJobKey(remote)) },
                            isLinkedToTorrent = isLinked,
                            onLinkTorrent = if (onLinkRemoteTorrent != null && activeManagedServerId != null) {
                                { onLinkRemoteTorrent(remote) }
                            } else {
                                null
                            },
                            listenProgressFraction = remoteProgress,
                        )
                    }
                } else if (remoteSearchQuery.isNotBlank()) {
                    item {
                        Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "По запросу «$remoteSearchQuery» ничего не найдено.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    pendingSendToServerTorrent?.let { target ->
        val isFull = (target.progress * 100).toInt() >= 100 && !target.isPartialSelection
        val hasReadyFiles = target.readyAudioFiles.isNotEmpty()
        AlertDialog(
            onDismissRequest = { pendingSendToServerTorrent = null },
            title = { Text("Перенести на сервер") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = target.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (uploadTargetLabel.isNotBlank()) {
                        Text(
                            text = "Сервер: $uploadTargetLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (!isFull) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { sendToServerUploadFiles = false },
                        ) {
                            RadioButton(
                                selected = !sendToServerUploadFiles,
                                onClick = { sendToServerUploadFiles = false },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Отправить раздачу на сервер", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Сервер скачает всю книгу целиком по шаблону папок",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (hasReadyFiles) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { sendToServerUploadFiles = true },
                            ) {
                                RadioButton(
                                    selected = sendToServerUploadFiles,
                                    onClick = { sendToServerUploadFiles = true },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Перенести уже скачанные файлы (${target.readyAudioFiles.size} гл.)", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "Скопировать готовые файлы на сервер по SMB",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "Готовые аудиофайлы будут скопированы на сервер по SMB, а позиция прослушивания сохранится.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (sendToServerUploadFiles) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { sendToServerConnectTorrent = !sendToServerConnectTorrent },
                        ) {
                            Checkbox(
                                checked = sendToServerConnectTorrent,
                                onCheckedChange = { sendToServerConnectTorrent = it },
                            )
                            Text(
                                text = "Подключить раздачу (рехеш на сервере без перекачивания)",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { sendToServerDeleteLocal = !sendToServerDeleteLocal },
                    ) {
                        Checkbox(
                            checked = sendToServerDeleteLocal,
                            onCheckedChange = { sendToServerDeleteLocal = it },
                        )
                        Text(
                            text = "Удалить с телефона после переноса",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val item = target
                        val uploadFiles = sendToServerUploadFiles
                        val conn = sendToServerConnectTorrent
                        val del = sendToServerDeleteLocal
                        pendingSendToServerTorrent = null
                        onSendTorrentToServer(item, uploadFiles, conn, del)
                    },
                ) {
                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("На сервер")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSendToServerTorrent = null }) {
                    Text("Отмена")
                }
            },
        )
    }

    pendingDeleteTorrent?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTorrent = null },
            title = { Text("Убрать «${target.title}»?") },
            text = { Text("Можно убрать задачу из списка загрузок (аудиофайлы останутся в «Моих книгах») или удалить книгу вместе с файлами.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val hash = target.infoHash
                        pendingDeleteTorrent = null
                        onDelete(hash, false)
                    },
                ) {
                    Text("Оставить книгу")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        val hash = target.infoHash
                        pendingDeleteTorrent = null
                        onDelete(hash, true)
                    },
                ) {
                    Text("Удалить с файлами", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }

    val editingTorrent = editingChaptersTorrentHash?.let { hash ->
        downloads.firstOrNull { it.infoHash == hash }
    }
    if (editingTorrent != null && editingTorrent.audioFiles.isNotEmpty()) {
        LaunchedEffect(editingTorrent.infoHash, editingTorrent.audioFiles.size) {
            if (editingTorrent.audioFiles.size <= 1) {
                onEnsureManifest(editingTorrent.infoHash)
            }
        }
        com.rubooks.app.ui.components.TorrentChapterPickerDialog(
            item = editingTorrent,
            onConfirmSelection = { selectedIndices ->
                onUpdateChapters(editingTorrent.infoHash, selectedIndices)
                editingChaptersTorrentHash = null
            },
            onDismiss = { editingChaptersTorrentHash = null },
        )
    }
}

@Composable
private fun HomeTrackedCard(
    tracked: HomeTrackedBook,
    remoteMatch: RemoteServerBook?,
    copyJob: SmbCopyProgress?,
    expandTitlesByDefault: Boolean = false,
    onCopy: () -> Unit,
    onStream: () -> Unit,
    onGoToPhone: () -> Unit,
    onCancelCopy: () -> Unit = {},
    onRemove: () -> Unit,
) {
    val isDark = isAppDarkTheme()
    val isReady = tracked.status == HomeBookStatus.READY_ON_SERVER || remoteMatch != null
    val isCopied = tracked.status == HomeBookStatus.COPIED_TO_PHONE || copyJob?.isFinished == true
    val isHighlighted = isReady || isCopied
    val activeCopyJob = copyJob?.takeIf { !it.isFinished && it.errorMessage == null }
    val cardBg = if (isHighlighted) {
        if (isDark) Color(0xFF13261E).copy(alpha = 0.85f) else Color(0xFFEAF7ED)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    }
    val cardBorder = if (isHighlighted) {
        BorderStroke(1.dp, if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784))
    } else {
        null
    }
    val greenAccent = if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        border = cardBorder,
        colors = CardDefaults.cardColors(containerColor = cardBg),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                BookCoverWithRating(
                    model = tracked.coverModel,
                    contentDescription = tracked.title,
                    width = 48.dp,
                    height = 68.dp,
                    ratingTarget = remember(tracked.topicId, tracked.title, tracked.author) {
                        BookRatingTarget.fromHomeTracked(tracked)
                    },
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ExpandableBookTitle(
                        title = tracked.title,
                        titleKey = "tracked_${tracked.topicId}",
                        expandByDefault = expandTitlesByDefault,
                    )
                    val statusText = when {
                        isCopied -> "Скопировано в «Книги»"
                        tracked.status == HomeBookStatus.COPYING || activeCopyJob != null -> "Копируется на телефон..."
                        isReady -> {
                            val size = remoteMatch?.totalSizeBytes ?: tracked.remoteSizeBytes
                            val cnt = remoteMatch?.files?.size ?: tracked.remoteFilesCount
                            "Готово на сервере • ${formatBytes(size)} • глав: $cnt"
                        }
                        else -> "Отправлено на сервер (ожидаем завершение)"
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isReady) greenAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRemove) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Убрать из списка")
                }
            }

            if (activeCopyJob != null) {
                Text(
                    text = formatSmbCopyStatus(activeCopyJob),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                LinearProgressIndicator(progress = { activeCopyJob.progress }, modifier = Modifier.fillMaxWidth())
            }
            copyJob?.errorMessage?.let { errMsg ->
                Text(
                    text = errMsg,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            when {
                remoteMatch != null -> {
                    RemoteBookActionRow(
                        isCopying = activeCopyJob != null,
                        isCopied = isCopied,
                        onPlayRemoteBook = onStream,
                        onCopyRemoteBook = onCopy,
                        onGoToPhone = onGoToPhone,
                        onCancelCopy = onCancelCopy,
                    )
                }
                isCopied -> {
                    OutlinedButton(
                        onClick = onGoToPhone,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Открыть в Книгах")
                    }
                }
                else -> {
                    Surface(
                        color = if (isDark) Color(0xFF132E22) else Color(0xFFDFF5E3),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = "Отправлено • ${tracked.magnetFileName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = greenAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmbCopyCard(
    job: SmbCopyProgress,
    expandTitlesByDefault: Boolean = false,
    onCancel: () -> Unit = {},
    onOpenLibraryTab: () -> Unit,
) {
    val isDark = isAppDarkTheme()
    val pct = (job.progress * 100).toInt()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ExpandableBookTitle(
                title = job.title,
                titleKey = "smb_${job.key}",
                expandByDefault = expandTitlesByDefault,
            )
            when {
                !job.errorMessage.isNullOrBlank() -> {
                    Text(job.errorMessage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                job.isFinished -> {
                    Text(
                        text = "Скопировано: ${formatBytes(job.totalBytes)} (${job.totalFiles} файлов)",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20),
                    )
                    Button(onClick = onOpenLibraryTab) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Перейти в Книги")
                    }
                }
                else -> {
                    Text(
                        text = "$pct% • ${formatBytes(job.copiedBytes)} / ${formatBytes(job.totalBytes)} • ${formatBytes(job.speedBytesPerSec)}/с • гл. ${job.filesDone}/${job.totalFiles}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                    ) {
                        Text("Отменить и удалить")
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadCard(
    item: TorrentDownloadItem,
    expandTitlesByDefault: Boolean = false,
    listenProgressFraction: Float = 0f,
    canUploadToServer: Boolean = false,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onResumeFull: () -> Unit = onResume,
    onEditChapters: () -> Unit = {},
    onSendToServer: () -> Unit = {},
    onDelete: () -> Unit,
    onPlayReady: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val pct = (item.progress * 100).toInt()
    val readyCount = item.readyAudioFiles.size
    val audioCount = item.audioFiles.size
    val showBottomPartialRow = item.isFirstChapterTrialPaused ||
        (item.isPartialSelection && item.state != TorrentStateLabel.COMPLETED && item.state != TorrentStateLabel.SEEDING && audioCount > 1)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BookCoverWithRating(
                    model = item.coverModel,
                    contentDescription = item.title,
                    width = 56.dp,
                    height = 78.dp,
                    ratingTarget = remember(item.topicId, item.title, item.author) {
                        BookRatingTarget.fromTorrentDownload(item)
                    },
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ExpandableBookTitle(
                        title = item.title,
                        titleKey = "dl_${item.infoHash}",
                        expandByDefault = expandTitlesByDefault,
                    )
                    val speedStatus = when {
                        item.isFirstChapterTrialPaused && item.areAllSelectedAudioReady -> {
                            val readyLabel = if (audioCount > 1) "$readyCount/$audioCount гл." else "$readyCount гл."
                            if (item.selectedChapterIndices == setOf(0, 1)) {
                                "2 главы готовы • Пауза ($readyLabel)"
                            } else if (item.selectedChapterIndices == setOf(0) || item.firstChapterOnly) {
                                "Первые главы готовы • Пауза ($readyLabel)"
                            } else {
                                "Выбранные готовы • Пауза ($readyLabel)"
                            }
                        }
                        item.state == TorrentStateLabel.COMPLETED -> "${item.state.title} • $pct%"
                        item.state == TorrentStateLabel.SEEDING -> "${item.state.title} • ↑ ${formatBytes(item.uploadSpeedBytesPerSec)}/с • пиры ${item.numPeers}"
                        item.isPartialSelection -> {
                            val selCount = item.selectedAudioCount.coerceAtMost(audioCount.coerceAtLeast(item.selectedAudioCount))
                            val prefix = if (audioCount > 0) "Выбрано $selCount/$audioCount гл." else "2 главы"
                            if (item.state == TorrentStateLabel.PAUSED) {
                                "$prefix • Пауза • $pct%"
                            } else {
                                "$prefix • ${item.state.title} • $pct% • ↓ ${formatBytes(item.downloadSpeedBytesPerSec)}/с • сиды ${item.numSeeds} / пиры ${item.numPeers}"
                            }
                        }
                        else -> "${item.state.title} • $pct% • ↓ ${formatBytes(item.downloadSpeedBytesPerSec)}/с • сиды ${item.numSeeds} / пиры ${item.numPeers}"
                    }
                    Text(
                        text = speedStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "${formatBytes(item.downloadedBytes)} / ${formatBytes(item.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            LinearProgressIndicator(
                progress = { item.progress },
                modifier = Modifier.fillMaxWidth(),
            )

            val isDark = isAppDarkTheme()
            val listenGreen = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
            val partialWarmYellow = if (isDark) Color(0xFFFFB74D) else Color(0xFFC67C00)
            val isPartialBook = pct < 100 || item.isPartialSelection

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.firstAudioReady) {
                    ProgressOutlinedButton(
                        onClick = onPlayReady,
                        progressFraction = listenProgressFraction,
                        contentColor = if (isPartialBook) partialWarmYellow else listenGreen,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isPartialBook) "Слушать ($readyCount/${audioCount.coerceAtLeast(readyCount)} гл.)" else "Слушать",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = if (audioCount > 0) "Ждём 1-й аудиофайл..." else "Получение списка файлов...",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (item.state == TorrentStateLabel.PAUSED) {
                        IconButton(onClick = onResume) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Возобновить")
                        }
                    } else if (item.state != TorrentStateLabel.COMPLETED) {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Пауза")
                        }
                    }
                    if (!showBottomPartialRow && audioCount > 1 && item.state != TorrentStateLabel.COMPLETED && item.state != TorrentStateLabel.SEEDING) {
                        IconButton(onClick = onEditChapters) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Выбрать главы")
                        }
                    }
                    if (canUploadToServer) {
                        IconButton(onClick = onSendToServer) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = "Перенести на сервер",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Удалить")
                    }
                    if (audioCount > 0) {
                        IconButton(onClick = { expanded = !expanded }) {
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = "Файлы",
                            )
                        }
                    }
                }
            }

            if (showBottomPartialRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onResumeFull,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = listenGreen),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (audioCount > 1) "Вся книга ($audioCount гл.)" else "Скачать всю книгу",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (audioCount > 1 || item.isPartialSelection) {
                        IconButton(onClick = onEditChapters) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Выбрать главы",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item.audioFiles.take(30).forEach { file ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (file.isComplete) {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = Color(0xFF2E7D32),
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (file.isComplete) "Готов" else "${(file.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (file.isComplete) Color(0xFF2E7D32) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (item.audioFiles.size > 30) {
                        Text(
                            text = "И ещё ${item.audioFiles.size - 30} файлов...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
