package com.rubooks.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LibraryBrowserMode
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.LocalFolderBrowser
import com.rubooks.app.data.model.RemoteFolderBrowser
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.settings.RemoteLibraryProfile
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrent.RemoteLibraryState
import com.rubooks.app.data.torrents.BookUploadProgressState
import com.rubooks.app.ui.components.BookCoverImage
import com.rubooks.app.ui.components.BookCoverWithRating
import com.rubooks.app.ui.components.CoverRatingStarsFooter
import com.rubooks.app.ui.components.ExpandableBookTitle
import com.rubooks.app.ui.components.FolderBreadcrumbsBar
import com.rubooks.app.ui.components.RemoteBookCard
import com.rubooks.app.ui.components.RemoteFolderRowCard
import com.rubooks.app.ui.components.RemoteSourceHeaderCard
import com.rubooks.app.ui.components.buildRemoteStatusLine
import com.rubooks.app.ui.components.formatBytes
import com.rubooks.app.ui.components.formatDurationMs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    books: List<LocalBook>,
    serverTabLabel: String,
    completedSmbConfigured: Boolean,
    smbCompletedUnc: String,
    homeTrackedBooks: List<HomeTrackedBook>,
    remoteServerBooks: List<RemoteServerBook>,
    smbCopyJobs: List<SmbCopyProgress>,
    isCheckingHomeServer: Boolean,
    lastHomeCheckedAtMs: Long,
    isServerBooksFromCache: Boolean,
    homeServerError: String?,
    serverSortOrder: ServerBookSortOrder,
    serverSortAscending: Boolean = false,
    serverOnlyFolders: Boolean,
    enabledLibraries: List<RemoteLibraryProfile> = emptyList(),
    libraryStates: Map<String, RemoteLibraryState> = emptyMap(),
    selectedSubTab: Int = 0,
    selectedLibraryId: String? = null,
    remoteSearchQuery: String = "",
    browserMode: LibraryBrowserMode = LibraryBrowserMode.LIST,
    expandTitlesByDefault: Boolean = false,
    playbackProgressMap: Map<String, com.rubooks.app.data.library.BookProgressRecord> = emptyMap(),
    knownMoveDestinations: List<String> = emptyList(),
    canUploadToServer: Boolean = false,
    uploadTargetLabel: String = "",
    uploadProgress: BookUploadProgressState = BookUploadProgressState(),
    hasAllFilesAccess: Boolean = true,
    isLibraryLoading: Boolean = false,
    isCatalogInitializing: Boolean = false,
    libraryLoadingStage: String? = null,
    libraryScanProgress: Pair<Int, Int>? = null,
    managedTasks: List<com.rubooks.app.data.library.ManagedTorrentTaskRecord> = emptyList(),
    downloads: List<com.rubooks.app.data.model.TorrentDownloadItem> = emptyList(),
    activeManagedServerId: String? = null,
    activeManagedServer: com.rubooks.app.data.torrents.ManagedServerProfile? = null,
    liveServerTasks: Map<String, List<com.rubooks.app.data.torrents.ManagedRemoteTaskInfo>> = emptyMap(),
    onSubTabChange: (Int) -> Unit = {},
    onSelectedLibraryIdChange: (String?) -> Unit = {},
    onRemoteSearchQueryChange: (String) -> Unit = {},
    onServerSortOrderChange: (ServerBookSortOrder) -> Unit,
    onServerOnlyFoldersChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onAddFolder: () -> Unit,
    onPlayBook: (LocalBook) -> Unit,
    onUploadLocalBooksToServer: (books: List<LocalBook>, connectTorrent: Boolean, deleteFromPhone: Boolean) -> Unit = { _, _, _ -> },
    onDeleteLocalBooks: (List<LocalBook>) -> Unit = {},
    onMoveLocalBooksToPath: (List<LocalBook>, String) -> Unit = { _, _ -> },
    onPickMoveFolderForBooks: (List<LocalBook>) -> Unit = {},
    onRefreshServer: (forceFullScan: Boolean) -> Unit,
    onRefreshLibraryServer: (libraryId: String, forceFullScan: Boolean) -> Unit = { _, _ -> },
    onPlayRemoteBook: (RemoteServerBook) -> Unit,
    onCopyRemoteBook: (RemoteServerBook) -> Unit,
    onCancelSmbCopy: (topicId: String?, jobKey: String?) -> Unit = { _, _ -> },
    onRemoveHomeTracked: (String) -> Unit,
    onLinkRemoteTorrent: ((RemoteServerBook) -> Unit)? = null,
    onResumeFullTorrent: (String) -> Unit = {},
    onUpdateTorrentChapters: (String, Set<Int>?) -> Unit = { _, _ -> },
    onEnsureTorrentManifest: (String) -> Unit = {},
) {
    var currentTreePath by rememberSaveable(selectedSubTab, selectedLibraryId) { mutableStateOf("") }
    var localTreePath by rememberSaveable { mutableStateOf("") }
    var isEditMode by rememberSaveable { mutableStateOf(false) }
    var selectedBookIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var booksPendingUpload by remember { mutableStateOf<List<LocalBook>>(emptyList()) }
    var uploadConnectTorrent by remember { mutableStateOf(true) }
    var uploadDeleteFromPhone by remember { mutableStateOf(true) }
    var incompleteInfoBook by remember { mutableStateOf<LocalBook?>(null) }
    var editingChaptersTorrentHash by remember { mutableStateOf<String?>(null) }

    val hasLibraries = enabledLibraries.isNotEmpty()
    LaunchedEffect(hasLibraries) {
        if (!hasLibraries && selectedSubTab == 2) {
            onSubTabChange(0)
        }
    }
    val activeLibraryProfile = remember(enabledLibraries, selectedLibraryId) {
        enabledLibraries.firstOrNull { it.id == selectedLibraryId } ?: enabledLibraries.firstOrNull()
    }
    LaunchedEffect(activeLibraryProfile?.id) {
        val resolved = activeLibraryProfile?.id
        if (resolved != null && selectedLibraryId != resolved) {
            onSelectedLibraryIdChange(resolved)
        }
    }
    val activeLibraryState = remember(activeLibraryProfile, libraryStates) {
        activeLibraryProfile?.let { libraryStates[it.id] ?: RemoteLibraryState(profile = it) }
    }

    val availableBookIds = remember(books) { books.map { it.id }.toSet() }
    LaunchedEffect(availableBookIds) {
        if (selectedBookIds.isNotEmpty()) {
            val cleaned = selectedBookIds.filter { it in availableBookIds }
            if (cleaned.size != selectedBookIds.size) {
                selectedBookIds = cleaned
            }
        }
        if (books.isEmpty()) {
            isEditMode = false
        }
    }
    val selectedSet = remember(selectedBookIds) { selectedBookIds.toSet() }
    val selectedBooks = remember(books, selectedSet) { books.filter { it.id in selectedSet } }

    val copyByKey = remember(smbCopyJobs) { smbCopyJobs.associateBy { it.key } }
    val displayedRemoteBooks = remember(remoteServerBooks, serverOnlyFolders, serverSortOrder, serverSortAscending, remoteSearchQuery) {
        RemoteServerBooksHelper.filterAndSort(
            books = remoteServerBooks,
            onlyFolders = serverOnlyFolders,
            sortOrder = serverSortOrder,
            query = remoteSearchQuery,
            sortAscending = serverSortAscending,
        )
    }
    val displayedLibraryBooks = remember(
        activeLibraryState?.books,
        serverOnlyFolders,
        serverSortOrder,
        serverSortAscending,
        remoteSearchQuery,
    ) {
        RemoteServerBooksHelper.filterAndSort(
            books = activeLibraryState?.books.orEmpty(),
            onlyFolders = serverOnlyFolders,
            sortOrder = serverSortOrder,
            query = remoteSearchQuery,
            sortAscending = serverSortAscending,
        )
    }

    val localFolderLevel = remember(books, localTreePath, browserMode, selectedSubTab) {
        if (selectedSubTab == 0 && browserMode == LibraryBrowserMode.TREE && books.isNotEmpty()) {
            LocalFolderBrowser.buildLevel(books, localTreePath)
        } else {
            null
        }
    }

    BackHandler(
        enabled = browserMode == LibraryBrowserMode.TREE && (
            (selectedSubTab == 0 && localTreePath.isNotEmpty()) ||
                (selectedSubTab != 0 && remoteSearchQuery.isBlank() && currentTreePath.isNotEmpty())
            ),
    ) {
        if (selectedSubTab == 0) {
            val crumbs = localFolderLevel?.breadcrumbs.orEmpty()
            localTreePath = if (crumbs.size >= 2) crumbs[crumbs.size - 2].second else ""
        } else {
            currentTreePath = currentTreePath.substringBeforeLast('\\', "")
        }
    }

    val topTabs = remember(serverTabLabel, enabledLibraries) {
        buildList {
            add(0 to "Телефон")
            add(1 to serverTabLabel)
            if (enabledLibraries.size == 1) {
                add(2 to enabledLibraries[0].name)
            } else if (enabledLibraries.size >= 2) {
                add(2 to "Полки")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Source switcher: Телефон | <serverHost> | [Полка / Полки]
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                topTabs.forEach { (tabIdx, title) ->
                    val selected = selectedSubTab == tabIdx
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                        shape = RoundedCornerShape(9.dp),
                        shadowElevation = if (selected) 1.dp else 0.dp,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSubTabChange(tabIdx) },
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        if (selectedSubTab == 2 && enabledLibraries.size >= 2) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                enabledLibraries.forEach { lib ->
                    val count = libraryStates[lib.id]?.books?.size ?: 0
                    val isSelected = activeLibraryProfile?.id == lib.id
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectedLibraryIdChange(lib.id) },
                        label = {
                            Text(
                                text = "${lib.name} ($count)",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }

        if (selectedSubTab == 0) {
            val isBusyLoading = isCatalogInitializing || isLibraryLoading
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (books.isEmpty() && isBusyLoading) {
                        "Книги на устройстве (загрузка…)"
                    } else {
                        "Книги на устройстве (${books.size})"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Row {
                    IconButton(onClick = onAddFolder) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = "Добавить папку")
                    }
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Обновить")
                    }
                    if (books.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                isEditMode = !isEditMode
                                if (!isEditMode) selectedBookIds = emptyList()
                            },
                        ) {
                            Icon(
                                imageVector = if (isEditMode) Icons.Rounded.Close else Icons.Rounded.Edit,
                                contentDescription = if (isEditMode) "Закрыть редактирование" else "Редактировать",
                                tint = if (isEditMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = isEditMode && books.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Выбрано: ${selectedBookIds.size}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(
                                onClick = {
                                    selectedBookIds = if (selectedBookIds.size == books.size) {
                                        emptyList()
                                    } else {
                                        books.map { it.id }
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text(if (selectedBookIds.size == books.size) "Снять все" else "Выбрать все")
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { showMoveDialog = true },
                                enabled = selectedBooks.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.DriveFileMove, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Папка", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (canUploadToServer) {
                                OutlinedButton(
                                    onClick = { booksPendingUpload = selectedBooks },
                                    enabled = selectedBooks.isNotEmpty() && !uploadProgress.isRunning,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("На сервер", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Button(
                                onClick = { showDeleteConfirm = true },
                                enabled = selectedBooks.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Удалить", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            if (uploadProgress.isRunning) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Перенос на сервер (${uploadProgress.currentIndex}/${uploadProgress.totalBooks}): ${uploadProgress.currentBookTitle}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        LinearProgressIndicator(
                            progress = { uploadProgress.progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val pct = (uploadProgress.progress * 100f).toInt()
                        val speedPart = if (uploadProgress.speedBps > 0L) " • ${formatBytes(uploadProgress.speedBps)}/с" else ""
                        Text(
                            text = "${uploadProgress.stageText} $pct% (${formatBytes(uploadProgress.uploadedBytes)} / ${formatBytes(uploadProgress.totalBytes)})$speedPart",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (books.isNotEmpty() && isBusyLoading) {
                val prog = libraryScanProgress
                val stageLabel = when {
                    prog != null && prog.second > 0 ->
                        "Обновление данных из базы каталога (${prog.first}/${prog.second})…"
                    !libraryLoadingStage.isNullOrBlank() -> libraryLoadingStage
                    else -> "Загружается база книг, подождите…"
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stageLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (prog != null && prog.second > 1) {
                        LinearProgressIndicator(
                            progress = { (prog.first.toFloat() / prog.second.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        )
                    }
                }
            }

            if (books.isEmpty() && isBusyLoading) {
                val isDark = isSystemInDarkTheme()
                val greenBg = if (isDark) Color(0xFF132E22) else Color(0xFFEAF7EE)
                val greenFg = if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20)
                val greenBody = if (isDark) Color(0xFFC8E6C9) else Color(0xFF234D2C)
                val greenBorder = if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784)
                val prog = libraryScanProgress
                val titleText = when {
                    isCatalogInitializing -> "Подключаем базу книг, подождите…"
                    !libraryLoadingStage.isNullOrBlank() -> libraryLoadingStage
                    else -> "Проверяем книги на устройстве…"
                }
                val subtitleText = if (prog != null && prog.second > 0) {
                    "Обработано папок: ${prog.first} из ${prog.second}. После запуска или обновления программы загрузка базы может занять несколько секунд."
                } else {
                    "Идёт подключение базы каталога и поиск локальных аудиокниг. После запуска или обновления программы это может занять несколько секунд — пожалуйста, подождите."
                }

                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = greenBg),
                        border = BorderStroke(1.dp, greenBorder),
                    ) {
                        Column(
                            modifier = Modifier.padding(22.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(34.dp),
                                color = greenFg,
                                strokeWidth = 3.dp,
                            )
                            Text(
                                text = titleText,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = greenFg,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = subtitleText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = greenBody,
                                textAlign = TextAlign.Center,
                            )
                            if (prog != null && prog.second > 1) {
                                LinearProgressIndicator(
                                    progress = { (prog.first.toFloat() / prog.second.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                    color = greenFg,
                                    trackColor = greenBorder.copy(alpha = 0.35f),
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                    color = greenFg,
                                    trackColor = greenBorder.copy(alpha = 0.35f),
                                )
                            }
                        }
                    }
                }
            } else if (books.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Локальных аудиокниг пока нет",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Скачайте книгу из Каталога, с сервера $serverTabLabel или добавьте папку с аудиокнигами.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onAddFolder) {
                            Icon(Icons.Rounded.CreateNewFolder, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Добавить папку с книгами")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (localFolderLevel != null) {
                        item(key = "local_breadcrumbs") {
                            FolderBreadcrumbsBar(
                                rootLabel = "Телефон",
                                breadcrumbs = localFolderLevel.breadcrumbs,
                                onNavigateToPath = { localTreePath = it },
                            )
                        }
                        if (localFolderLevel.folders.isNotEmpty()) {
                            items(
                                localFolderLevel.folders,
                                key = { "local_dir_${it.path}" },
                            ) { folder ->
                                RemoteFolderRowCard(
                                    folder = folder,
                                    onClick = { localTreePath = folder.path },
                                )
                            }
                        }
                        if (localFolderLevel.folders.isEmpty() && localFolderLevel.books.isEmpty()) {
                            item {
                                Text(
                                    text = "В этой папке нет книг",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        }
                    }
                    val displayedLocalBooks = localFolderLevel?.books ?: books
                    if (displayedLocalBooks.isNotEmpty()) {
                        items(displayedLocalBooks, key = { "${it.id}|${it.folderPath}" }) { book ->
                            val torrentMatch = findMatchingTorrentForBook(book, downloads)
                            val isIncomplete = book.isIncompleteTorrent || (
                                torrentMatch != null &&
                                    torrentMatch.state != com.rubooks.app.data.model.TorrentStateLabel.COMPLETED &&
                                    torrentMatch.state != com.rubooks.app.data.model.TorrentStateLabel.SEEDING
                                )
                            LocalBookCard(
                                book = book,
                                isEditMode = isEditMode,
                                isChecked = selectedSet.contains(book.id),
                                showUploadAction = canUploadToServer && !uploadProgress.isRunning,
                                isIncomplete = isIncomplete,
                                expandTitlesByDefault = expandTitlesByDefault,
                                onIncompleteClick = { incompleteInfoBook = book },
                                onClick = {
                                    if (isEditMode) {
                                        selectedBookIds = if (selectedSet.contains(book.id)) {
                                            selectedBookIds - book.id
                                        } else {
                                            selectedBookIds + book.id
                                        }
                                    } else {
                                        onPlayBook(book)
                                    }
                                },
                                onUploadClick = { booksPendingUpload = listOf(book) },
                                onPlayClick = { onPlayBook(book) },
                            )
                        }
                    }
                }
            }
        } else {
            val isServerTab = (selectedSubTab == 1)
            val libProfile = activeLibraryState?.profile
            val sourceKey = if (isServerTab) "srv" else (libProfile?.id ?: "lib")
            val sourceTitle = if (isServerTab) serverTabLabel else (libProfile?.name ?: "Полка")
            val sourceUnc = if (isServerTab) smbCompletedUnc else libProfile?.formattedUnc().orEmpty()
            val sourceConfigured = if (isServerTab) completedSmbConfigured else (libProfile != null)
            val sourceScanning = if (isServerTab) isCheckingHomeServer else (activeLibraryState?.isScanning == true)
            val sourceLastCheckedMs = if (isServerTab) lastHomeCheckedAtMs else (activeLibraryState?.lastCheckedAtMs ?: 0L)
            val sourceFromCache = if (isServerTab) isServerBooksFromCache else (activeLibraryState?.isFromCache == true)
            val sourceError = if (isServerTab) homeServerError else activeLibraryState?.errorMessage
            val allSourceBooks = if (isServerTab) remoteServerBooks else activeLibraryState?.books.orEmpty()
            val displayedBooks = if (isServerTab) displayedRemoteBooks else displayedLibraryBooks
            val rootSubPath = remember(sourceUnc) { SmbWatchConfig.parsePath(sourceUnc)?.third.orEmpty() }
            val folderLevel = remember(allSourceBooks, rootSubPath, currentTreePath, serverSortOrder, serverSortAscending, browserMode, remoteSearchQuery) {
                if (browserMode == LibraryBrowserMode.TREE && remoteSearchQuery.isBlank()) {
                    RemoteFolderBrowser.buildLevel(
                        books = allSourceBooks,
                        rootSubPath = rootSubPath,
                        currentPath = currentTreePath,
                        sortOrder = serverSortOrder,
                        sortAscending = serverSortAscending,
                    )
                } else {
                    null
                }
            }
            val pendingTracked = remember(isServerTab, homeTrackedBooks, remoteServerBooks) {
                if (isServerTab) {
                    homeTrackedBooks.filter { t -> remoteServerBooks.none { it.matchedTopicId == t.topicId } }
                } else {
                    emptyList()
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    val scanningText = if (isServerTab) {
                        "Проверяю папку готовых книг..."
                    } else {
                        val folders = activeLibraryState?.scanFoldersCount ?: 0
                        val found = activeLibraryState?.scanBooksCount ?: 0
                        if (folders > 0 || found > 0) "Сканирование: папок $folders, книг $found..." else "Сканирую библиотеку..."
                    }
                    val statusLine = buildRemoteStatusLine(
                        configured = sourceConfigured,
                        unconfiguredHint = "Укажите «Папку готовых книг» в профиле сервера (Настройки -> Серверы), чтобы видеть скачанные книги на $serverTabLabel, слушать их по Wi-Fi или забирать на телефон.",
                        isScanning = sourceScanning,
                        scanningText = scanningText,
                        error = sourceError,
                        lastCheckedAtMs = sourceLastCheckedMs,
                        isFromCache = sourceFromCache,
                        sourceUnc = sourceUnc,
                    )
                    RemoteSourceHeaderCard(
                        title = sourceTitle,
                        configured = sourceConfigured,
                        isScanning = sourceScanning,
                        hasBooks = allSourceBooks.isNotEmpty(),
                        statusLine = statusLine,
                        isError = sourceError != null && sourceConfigured,
                        searchQuery = remoteSearchQuery,
                        onSearchQueryChange = onRemoteSearchQueryChange,
                        onlyFolders = serverOnlyFolders,
                        sortOrder = serverSortOrder,
                        sortAscending = serverSortAscending,
                        onOnlyFoldersChange = onServerOnlyFoldersChange,
                        onSortOrderChange = onServerSortOrderChange,
                        onRefresh = {
                            if (isServerTab) {
                                onRefreshServer(false)
                            } else if (libProfile != null) {
                                onRefreshLibraryServer(libProfile.id, false)
                            }
                        },
                        onRescan = {
                            if (isServerTab) {
                                onRefreshServer(true)
                            } else if (libProfile != null) {
                                onRefreshLibraryServer(libProfile.id, true)
                            }
                        },
                    )
                }

                if (pendingTracked.isNotEmpty()) {
                    item {
                        Text(
                            text = "Отправлено на закачку (${pendingTracked.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(pendingTracked, key = { "srv_tracked_${it.topicId}" }) { tracked ->
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                BookCoverWithRating(
                                    model = tracked.coverModel,
                                    contentDescription = tracked.title,
                                    width = 48.dp,
                                    height = 68.dp,
                                    ratingTarget = remember(tracked.topicId, tracked.title, tracked.author) {
                                        BookRatingTarget.fromHomeTracked(tracked)
                                    },
                                )
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = tracked.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "Скачивается на $serverTabLabel...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { onRemoveHomeTracked(tracked.topicId) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Убрать")
                                }
                            }
                        }
                    }
                }

                if (folderLevel != null && allSourceBooks.isNotEmpty()) {
                    item(key = "tree_breadcrumbs_$sourceKey") {
                        FolderBreadcrumbsBar(
                            rootLabel = sourceTitle,
                            breadcrumbs = folderLevel.breadcrumbs,
                            onNavigateToPath = { currentTreePath = it },
                        )
                    }
                    if (folderLevel.folders.isNotEmpty()) {
                        items(
                            folderLevel.folders,
                            key = { "tree_dir_${sourceKey}_${it.path}" },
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
                            key = { "tree_book_${sourceKey}_${it.relativePath}" },
                        ) { remote ->
                            val job = copyByKey[RemoteServerBooksHelper.copyJobKey(remote)]
                            val isLinked = com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(
                                remote = remote,
                                tasks = managedTasks,
                                activeServerId = activeManagedServerId,
                                liveTasks = activeManagedServerId?.let { liveServerTasks[it] }.orEmpty(),
                                activeProfile = activeManagedServer,
                            )
                            val remoteProgress = remember(remote.relativePath, remote.sourceId, remote.matchedTopicId, playbackProgressMap) {
                                val rec = com.rubooks.app.data.library.PlaybackProgressMigrationHelper.findProgressForRemoteBook(remote, playbackProgressMap)
                                com.rubooks.app.data.library.PlaybackProgressMigrationHelper.computeProgressFraction(rec)
                            }
                            RemoteBookCard(
                                remote = remote,
                                job = job,
                                expandTitlesByDefault = expandTitlesByDefault,
                                onPlayRemoteBook = { onPlayRemoteBook(remote) },
                                onCopyRemoteBook = { onCopyRemoteBook(remote) },
                                onGoToPhone = { onSubTabChange(0) },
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
                } else if (displayedBooks.isNotEmpty()) {
                    items(
                        displayedBooks,
                        key = { "list_${sourceKey}_${it.sourceId.orEmpty()}_${it.relativePath}" },
                    ) { remote ->
                        val job = copyByKey[RemoteServerBooksHelper.copyJobKey(remote)]
                        val isLinked = com.rubooks.app.data.torrents.RemoteTorrentLinker.isLinkedToManagedTasks(
                            remote = remote,
                            tasks = managedTasks,
                            activeServerId = activeManagedServerId,
                            liveTasks = activeManagedServerId?.let { liveServerTasks[it] }.orEmpty(),
                            activeProfile = activeManagedServer,
                        )
                        val remoteProgress = remember(remote.relativePath, remote.sourceId, remote.matchedTopicId, playbackProgressMap) {
                            val rec = com.rubooks.app.data.library.PlaybackProgressMigrationHelper.findProgressForRemoteBook(remote, playbackProgressMap)
                            com.rubooks.app.data.library.PlaybackProgressMigrationHelper.computeProgressFraction(rec)
                        }
                        RemoteBookCard(
                            remote = remote,
                            job = job,
                            expandTitlesByDefault = expandTitlesByDefault,
                            onPlayRemoteBook = { onPlayRemoteBook(remote) },
                            onCopyRemoteBook = { onCopyRemoteBook(remote) },
                            onGoToPhone = { onSubTabChange(0) },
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
                } else if (sourceConfigured && !sourceScanning && sourceError == null) {
                    item {
                        Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = when {
                                    remoteSearchQuery.isNotBlank() && allSourceBooks.isNotEmpty() ->
                                        "По запросу «$remoteSearchQuery» ничего не найдено."
                                    sourceLastCheckedMs == 0L ->
                                        "Кэш для «$sourceTitle» пока пуст. Нажмите «Обновить»."
                                    isServerTab ->
                                        "В папке готовых книг на $sourceTitle пока нет завершённых аудиокниг."
                                    else ->
                                        "В библиотеке «$sourceTitle» аудиокниги не найдены."
                                },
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

    if (showDeleteConfirm && selectedBooks.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Удалить выбранные книги (${selectedBooks.size})?") },
            text = { Text("Аудиофайлы и папки выбранных книг будут удалены с устройства безвозвратно.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val toDelete = selectedBooks
                        showDeleteConfirm = false
                        isEditMode = false
                        selectedBookIds = emptyList()
                        onDeleteLocalBooks(toDelete)
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showMoveDialog && selectedBooks.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showMoveDialog = false },
            title = { Text("Куда переместить (${selectedBooks.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Выберите папку на устройстве или одну из подключённых папок:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            val toMove = selectedBooks
                            showMoveDialog = false
                            isEditMode = false
                            selectedBookIds = emptyList()
                            onPickMoveFolderForBooks(toMove)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Выбрать папку на устройстве...")
                    }
                    knownMoveDestinations.distinct().forEach { path ->
                        OutlinedButton(
                            onClick = {
                                val toMove = selectedBooks
                                showMoveDialog = false
                                isEditMode = false
                                selectedBookIds = emptyList()
                                onMoveLocalBooksToPath(toMove, path)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(
                                text = path,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showMoveDialog = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (booksPendingUpload.isNotEmpty()) {
        val countLabel = if (booksPendingUpload.size == 1) {
            "«${booksPendingUpload.first().title}»"
        } else {
            "${booksPendingUpload.size} книг"
        }
        AlertDialog(
            onDismissRequest = { booksPendingUpload = emptyList() },
            title = { Text("Перенести на сервер") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Перенести $countLabel в библиотеку ($uploadTargetLabel)?",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { uploadConnectTorrent = !uploadConnectTorrent },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = uploadConnectTorrent,
                            onCheckedChange = { uploadConnectTorrent = it },
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Подключить раздачу (рехеш на сервере без перекачивания)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { uploadDeleteFromPhone = !uploadDeleteFromPhone },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = uploadDeleteFromPhone,
                            onCheckedChange = { uploadDeleteFromPhone = it },
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Удалить с телефона после успешного переноса и проверки",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        text = "Позиция прослушивания в «Истории» автоматически переедет на сервер.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (uploadDeleteFromPhone && !hasAllFilesAccess) {
                        Text(
                            text = "Доступ ко всем файлам не выдан — после переноса Android покажет системный запрос на удаление файлов с телефона.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targets = booksPendingUpload
                        booksPendingUpload = emptyList()
                        isEditMode = false
                        selectedBookIds = emptyList()
                        onUploadLocalBooksToServer(targets, uploadConnectTorrent, uploadDeleteFromPhone)
                    },
                ) {
                    Text("Перенести")
                }
            },
            dismissButton = {
                TextButton(onClick = { booksPendingUpload = emptyList() }) {
                    Text("Отмена")
                }
            },
        )
    }

    incompleteInfoBook?.let { targetBook ->
        val torrentMatch = findMatchingTorrentForBook(targetBook, downloads)
        LaunchedEffect(targetBook.id, torrentMatch?.infoHash, torrentMatch?.audioFiles?.size) {
            if (torrentMatch != null && torrentMatch.audioFiles.size <= 1) {
                onEnsureTorrentManifest(torrentMatch.infoHash)
            }
        }
        val audioFiles = torrentMatch?.audioFiles.orEmpty()
        val downloadedChapters = targetBook.totalChapters
        val totalChapters = audioFiles.size.takeIf { it > downloadedChapters }
        val downloadedBytes = targetBook.chapters.sumOf { it.sizeBytes }
        val totalBytes = audioFiles.sumOf { it.sizeBytes }
        val downloadedNames = targetBook.chapters.take(4).joinToString(", ") { it.title }
        val hasMoreDownloadedNames = targetBook.chapters.size > 4

        AlertDialog(
            onDismissRequest = { incompleteInfoBook = null },
            title = { Text("Книга скачана не полностью") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = targetBook.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Эта книга загружена в режиме частичного скачивания (для пробы качества или по выбранным главам), поэтому на устройстве сохранена только часть глав.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "Скачано глав: $downloadedChapters (${formatBytes(downloadedBytes)})",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (totalChapters != null) {
                                    "Всего глав в раздаче: $totalChapters (${formatBytes(totalBytes)})"
                                } else {
                                    "Всего глав в раздаче: больше $downloadedChapters"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (downloadedNames.isNotBlank()) {
                                Text(
                                    text = "На устройстве: $downloadedNames${if (hasMoreDownloadedNames) " и др." else ""}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (torrentMatch != null) {
                        Button(
                            onClick = {
                                onResumeFullTorrent(torrentMatch.infoHash)
                                incompleteInfoBook = null
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2E7D32),
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (totalChapters != null) {
                                    "Продолжить скачивание ($totalChapters гл.)"
                                } else {
                                    "Продолжить скачивание"
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (torrentMatch != null && audioFiles.size > 1) {
                    TextButton(
                        onClick = {
                            editingChaptersTorrentHash = torrentMatch.infoHash
                            incompleteInfoBook = null
                        },
                    ) {
                        Text("Выбрать главы")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { incompleteInfoBook = null }) {
                    Text("Закрыть")
                }
            },
        )
    }

    val editingTorrent = editingChaptersTorrentHash?.let { hash ->
        downloads.firstOrNull { it.infoHash == hash }
    }
    if (editingTorrent != null && editingTorrent.audioFiles.isNotEmpty()) {
        com.rubooks.app.ui.components.TorrentChapterPickerDialog(
            item = editingTorrent,
            onConfirmSelection = { selectedIndices ->
                onUpdateTorrentChapters(editingTorrent.infoHash, selectedIndices)
                editingChaptersTorrentHash = null
            },
            onDismiss = { editingChaptersTorrentHash = null },
        )
    }
}

private fun findMatchingTorrentForBook(
    book: LocalBook,
    downloads: List<com.rubooks.app.data.model.TorrentDownloadItem>,
): com.rubooks.app.data.model.TorrentDownloadItem? = downloads.firstOrNull { dl ->
    (book.matchedTopicId != null && dl.topicId == book.matchedTopicId) ||
        (
            dl.savePath.isNotBlank() && (
                dl.savePath == book.folderPath ||
                    book.folderPath.startsWith(dl.savePath.trimEnd('/') + '/')
                )
            )
}

@Composable
private fun LocalBookCard(
    book: LocalBook,
    isEditMode: Boolean,
    isChecked: Boolean,
    showUploadAction: Boolean = false,
    isIncomplete: Boolean = false,
    expandTitlesByDefault: Boolean = false,
    onIncompleteClick: () -> Unit = {},
    onClick: () -> Unit,
    onUploadClick: () -> Unit = {},
    onPlayClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val localRatingTarget = remember(book.id, book.matchedTopicId, book.title, book.author, book.updatedAtMs) {
                BookRatingTarget.fromLocalBook(book)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(modifier = Modifier.size(width = 60.dp, height = 84.dp)) {
                BookCoverImage(
                    model = book.coverModel,
                    contentDescription = book.title,
                    modifier = Modifier.fillMaxSize(),
                )
                if (isEditMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(3.dp)
                            .size(20.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (isChecked) Color(0xFF2E7D32) else Color.Black.copy(alpha = 0.65f),
                            )
                            .border(
                                width = 1.5.dp,
                                color = if (isChecked) Color(0xFF81C784) else Color.White,
                                shape = RoundedCornerShape(6.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isChecked) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                } else if (isIncomplete) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onIncompleteClick)
                            .padding(3.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.78f))
                                .border(
                                    width = 1.6.dp,
                                    color = Color(0xFFFF9800),
                                    shape = CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "!",
                                color = Color(0xFFFFB74D),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                lineHeight = 12.sp,
                            )
                        }
                    }
                }
            }
            CoverRatingStarsFooter(
                target = localRatingTarget,
                coverWidth = 60.dp,
                onPassThroughClick = onClick,
            )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ExpandableBookTitle(
                    title = book.title,
                    titleKey = "local_${book.id}",
                    expandByDefault = expandTitlesByDefault,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (book.author.isNotBlank()) {
                            Text(
                                text = book.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val isStarted = book.lastPositionMs > 0L || book.lastChapterIndex > 0
                        val startedGreen = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)
                        val posText = if (isStarted) {
                            "Глава ${book.lastChapterIndex + 1}/${book.totalChapters} • ${formatDurationMs(book.lastPositionMs)}"
                        } else {
                            "Глав: ${book.totalChapters}"
                        }
                        Text(
                            text = posText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isStarted) startedGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (isStarted) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!isEditMode && showUploadAction) {
                        IconButton(onClick = onUploadClick) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = "Перенести на сервер",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    IconButton(onClick = onPlayClick) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Открыть плеер")
                    }
                }
            }
        }
    }
}

