package com.rubooks.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.settings.RemoteLibraryProfile
import com.rubooks.app.data.torrent.RemoteLibraryState
import com.rubooks.app.ui.components.BookCoverImage
import com.rubooks.app.ui.components.ServerBooksFilterBar
import com.rubooks.app.ui.components.formatBytes
import com.rubooks.app.ui.components.formatDurationMs
import com.rubooks.app.ui.components.formatSmbCopyStatus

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
    serverOnlyFolders: Boolean,
    enabledLibraries: List<RemoteLibraryProfile> = emptyList(),
    libraryStates: Map<String, RemoteLibraryState> = emptyMap(),
    knownMoveDestinations: List<String> = emptyList(),
    onServerSortOrderChange: (ServerBookSortOrder) -> Unit,
    onServerOnlyFoldersChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onAddFolder: () -> Unit,
    onPlayBook: (LocalBook) -> Unit,
    onDeleteLocalBooks: (List<LocalBook>) -> Unit = {},
    onMoveLocalBooksToPath: (List<LocalBook>, String) -> Unit = { _, _ -> },
    onPickMoveFolderForBooks: (List<LocalBook>) -> Unit = {},
    onRefreshServer: (forceFullScan: Boolean) -> Unit,
    onRefreshLibraryServer: (libraryId: String, forceFullScan: Boolean) -> Unit = { _, _ -> },
    onPlayRemoteBook: (RemoteServerBook) -> Unit,
    onCopyRemoteBook: (RemoteServerBook) -> Unit,
    onRemoveHomeTracked: (String) -> Unit,
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedLibraryId by rememberSaveable { mutableStateOf<String?>(null) }
    var librarySearchQuery by rememberSaveable { mutableStateOf("") }
    var isEditMode by rememberSaveable { mutableStateOf(false) }
    var selectedBookIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }

    val hasLibraries = enabledLibraries.isNotEmpty()
    LaunchedEffect(hasLibraries) {
        if (!hasLibraries && selectedSubTab == 2) {
            selectedSubTab = 0
        }
    }
    val activeLibraryProfile = remember(enabledLibraries, selectedLibraryId) {
        enabledLibraries.firstOrNull { it.id == selectedLibraryId } ?: enabledLibraries.firstOrNull()
    }
    LaunchedEffect(activeLibraryProfile?.id) {
        val resolved = activeLibraryProfile?.id
        if (resolved != null && selectedLibraryId != resolved) {
            selectedLibraryId = resolved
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
    val displayedRemoteBooks = remember(remoteServerBooks, serverOnlyFolders, serverSortOrder) {
        RemoteServerBooksHelper.filterAndSort(
            books = remoteServerBooks,
            onlyFolders = serverOnlyFolders,
            sortOrder = serverSortOrder,
        )
    }
    val displayedLibraryBooks = remember(
        activeLibraryState?.books,
        serverOnlyFolders,
        serverSortOrder,
        librarySearchQuery,
    ) {
        RemoteServerBooksHelper.filterAndSort(
            books = activeLibraryState?.books.orEmpty(),
            onlyFolders = serverOnlyFolders,
            sortOrder = serverSortOrder,
            query = librarySearchQuery,
        )
    }
    val totalLibraryBooksCount = remember(enabledLibraries, libraryStates) {
        enabledLibraries.sumOf { libraryStates[it.id]?.books?.size ?: 0 }
    }

    val topTabs = remember(
        books.size,
        serverTabLabel,
        displayedRemoteBooks.size,
        enabledLibraries,
        totalLibraryBooksCount,
        libraryStates,
    ) {
        buildList {
            add(0 to "Телефон (${books.size})")
            add(1 to "$serverTabLabel (${displayedRemoteBooks.size})")
            if (enabledLibraries.size == 1) {
                val lib = enabledLibraries[0]
                val count = libraryStates[lib.id]?.books?.size ?: 0
                add(2 to "${lib.name} ($count)")
            } else if (enabledLibraries.size >= 2) {
                add(2 to "Полки ($totalLibraryBooksCount)")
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
                .padding(horizontal = 16.dp, vertical = 8.dp),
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
                            .clickable { selectedSubTab = tabIdx },
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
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
                        onClick = { selectedLibraryId = lib.id },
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Книги на устройстве (${books.size})",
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
                                Spacer(Modifier.width(6.dp))
                                Text("Переместить", maxLines = 1)
                            }
                            Button(
                                onClick = { showDeleteConfirm = true },
                                enabled = selectedBooks.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Удалить", maxLines = 1)
                            }
                        }
                    }
                }
            }

            if (books.isEmpty()) {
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
                    items(books, key = { it.id }) { book ->
                        val isChecked = selectedSet.contains(book.id)
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (isEditMode) {
                                        selectedBookIds = if (isChecked) {
                                            selectedBookIds - book.id
                                        } else {
                                            selectedBookIds + book.id
                                        }
                                    } else {
                                        onPlayBook(book)
                                    }
                                },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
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
                                    }
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = book.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (book.author.isNotBlank()) {
                                        Text(
                                            text = book.author,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                        )
                                    }
                                    val posText = if (book.lastPositionMs > 0L) {
                                        "Глава ${book.lastChapterIndex + 1}/${book.totalChapters} • ${formatDurationMs(book.lastPositionMs)}"
                                    } else {
                                        "Глав: ${book.totalChapters}"
                                    }
                                    Text(
                                        text = posText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { onPlayBook(book) }) {
                                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Открыть плеер")
                                }
                            }
                        }
                    }
                }
            }
        } else if (selectedSubTab == 1) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Lan, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = serverTabLabel,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (!completedSmbConfigured) {
                                Text(
                                    text = "Укажите «Папку готовых книг» в профиле сервера (Настройки -> Серверы), чтобы видеть скачанные книги на $serverTabLabel, слушать их по Wi-Fi или забирать на телефон.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                if (smbCompletedUnc.isNotBlank()) {
                                    Text(
                                        text = smbCompletedUnc,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                val statusLine = when {
                                    isCheckingHomeServer -> "Проверяю папку готовых книг..."
                                    homeServerError != null -> homeServerError
                                    lastHomeCheckedAtMs > 0L -> {
                                        val timeStr = SeederFreshnessHelper.formatDateTime(lastHomeCheckedAtMs)
                                        val prefix = if (isServerBooksFromCache) "Кэш от $timeStr" else "Обновлено $timeStr"
                                        "$prefix • книг: ${displayedRemoteBooks.size}/${remoteServerBooks.size}"
                                    }
                                    else -> "Нажмите «Обновить список», чтобы загрузить книги с $serverTabLabel"
                                }
                                Text(
                                    text = statusLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (homeServerError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = { onRefreshServer(false) },
                                        enabled = !isCheckingHomeServer,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        if (isCheckingHomeServer) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            Spacer(Modifier.width(8.dp))
                                            Text("Обновление...")
                                        } else {
                                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Обновить", maxLines = 1)
                                        }
                                    }
                                    if (remoteServerBooks.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = { onRefreshServer(true) },
                                            enabled = !isCheckingHomeServer,
                                        ) {
                                            Text("Перескан.", maxLines = 1)
                                        }
                                    }
                                }
                                ServerBooksFilterBar(
                                    onlyFolders = serverOnlyFolders,
                                    sortOrder = serverSortOrder,
                                    onOnlyFoldersChange = onServerOnlyFoldersChange,
                                    onSortOrderChange = onServerSortOrderChange,
                                )
                            }
                        }
                    }
                }

                val pendingTracked = homeTrackedBooks.filter { t ->
                    remoteServerBooks.none { it.matchedTopicId == t.topicId }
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
                                BookCoverImage(
                                    model = tracked.coverModel,
                                    contentDescription = tracked.title,
                                    modifier = Modifier.size(width = 48.dp, height = 68.dp),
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

                if (displayedRemoteBooks.isNotEmpty()) {
                    item {
                        Text(
                            text = "Доступно на $serverTabLabel (${displayedRemoteBooks.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(displayedRemoteBooks, key = { "srv_ready_${it.sourceId.orEmpty()}_${it.relativePath}" }) { remote ->
                        val job = copyByKey[RemoteServerBooksHelper.copyJobKey(remote)]
                        RemoteBookCard(
                            remote = remote,
                            sourceLabel = serverTabLabel,
                            job = job,
                            onPlayRemoteBook = { onPlayRemoteBook(remote) },
                            onCopyRemoteBook = { onCopyRemoteBook(remote) },
                            onGoToPhone = { selectedSubTab = 0 },
                        )
                    }
                } else if (completedSmbConfigured && !isCheckingHomeServer && homeServerError == null) {
                    item {
                        Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "В папке готовых книг на $serverTabLabel пока нет завершённых аудиокниг.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        } else if (activeLibraryState != null) {
            val libProfile = activeLibraryState.profile
            val libBooks = activeLibraryState.books
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Lan, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    text = libProfile.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = libProfile.formattedUnc(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val statusLine = when {
                                activeLibraryState.isScanning -> {
                                    val folders = activeLibraryState.scanFoldersCount
                                    val found = activeLibraryState.scanBooksCount
                                    if (folders > 0 || found > 0) {
                                        "Сканирование: папок $folders, книг $found..."
                                    } else {
                                        "Сканирую сетевую библиотеку..."
                                    }
                                }
                                activeLibraryState.errorMessage != null -> activeLibraryState.errorMessage
                                activeLibraryState.lastCheckedAtMs > 0L -> {
                                    val timeStr = SeederFreshnessHelper.formatDateTime(activeLibraryState.lastCheckedAtMs)
                                    val prefix = if (activeLibraryState.isFromCache) "Кэш от $timeStr" else "Обновлено $timeStr"
                                    "$prefix • книг: ${displayedLibraryBooks.size}/${libBooks.size}"
                                }
                                else -> "Нажмите «Обновить», чтобы просканировать книги на «${libProfile.name}»"
                            }
                            Text(
                                text = statusLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (activeLibraryState.errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onRefreshLibraryServer(libProfile.id, false) },
                                    enabled = !activeLibraryState.isScanning,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (activeLibraryState.isScanning) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Сканирую...", maxLines = 1)
                                    } else {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Обновить", maxLines = 1)
                                    }
                                }
                                if (libBooks.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { onRefreshLibraryServer(libProfile.id, true) },
                                        enabled = !activeLibraryState.isScanning,
                                    ) {
                                        Text("Перескан.", maxLines = 1)
                                    }
                                }
                            }
                            if (libBooks.isNotEmpty() || librarySearchQuery.isNotBlank()) {
                                OutlinedTextField(
                                    value = librarySearchQuery,
                                    onValueChange = { librarySearchQuery = it },
                                    singleLine = true,
                                    placeholder = { Text("Поиск по названию, автору или папке...") },
                                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                    trailingIcon = if (librarySearchQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { librarySearchQuery = "" }) {
                                                Icon(Icons.Rounded.Clear, contentDescription = "Очистить")
                                            }
                                        }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                )
                            }
                            ServerBooksFilterBar(
                                onlyFolders = serverOnlyFolders,
                                sortOrder = serverSortOrder,
                                onOnlyFoldersChange = onServerOnlyFoldersChange,
                                onSortOrderChange = onServerSortOrderChange,
                            )
                        }
                    }
                }

                if (displayedLibraryBooks.isNotEmpty()) {
                    items(
                        displayedLibraryBooks,
                        key = { "lib_${libProfile.id}_${it.relativePath}" },
                    ) { remote ->
                        val job = copyByKey[RemoteServerBooksHelper.copyJobKey(remote)]
                        RemoteBookCard(
                            remote = remote,
                            sourceLabel = libProfile.name,
                            job = job,
                            onPlayRemoteBook = { onPlayRemoteBook(remote) },
                            onCopyRemoteBook = { onCopyRemoteBook(remote) },
                            onGoToPhone = { selectedSubTab = 0 },
                        )
                    }
                } else if (!activeLibraryState.isScanning && activeLibraryState.errorMessage == null) {
                    item {
                        Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = when {
                                    librarySearchQuery.isNotBlank() && libBooks.isNotEmpty() ->
                                        "По запросу «$librarySearchQuery» ничего не найдено."
                                    activeLibraryState.lastCheckedAtMs == 0L ->
                                        "Список кэша для «${libProfile.name}» пока пуст. Нажмите «Обновить», чтобы просканировать папку."
                                    else ->
                                        "В выбранной библиотеке «${libProfile.name}» аудиокниги не найдены."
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
}

@Composable
private fun RemoteBookCard(
    remote: RemoteServerBook,
    sourceLabel: String,
    job: SmbCopyProgress?,
    onPlayRemoteBook: () -> Unit,
    onCopyRemoteBook: () -> Unit,
    onGoToPhone: () -> Unit,
) {
    val isCopying = job != null && !job.isFinished && job.errorMessage == null
    val isCopied = remote.trackedStatus == HomeBookStatus.COPIED_TO_PHONE || job?.isFinished == true
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BookCoverImage(
                    model = remote.coverModel,
                    contentDescription = remote.matchedTitle ?: remote.name,
                    modifier = Modifier.size(width = 52.dp, height = 74.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = remote.matchedTitle ?: remote.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!remote.matchedAuthor.isNullOrBlank()) {
                        Text(
                            text = remote.matchedAuthor,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (remote.folderLabel.isNotBlank()) {
                        Text(
                            text = remote.folderLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val dtPart = if (remote.modifiedAtMs > 0L) {
                        "${SeederFreshnessHelper.formatDateTime(remote.modifiedAtMs)} • "
                    } else {
                        ""
                    }
                    Text(
                        text = "${dtPart}${formatBytes(remote.totalSizeBytes)} • глав: ${remote.files.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (isCopying && job != null) {
                Text(
                    text = formatSmbCopyStatus(job),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
            }
            job?.errorMessage?.let { errMsg ->
                Text(
                    text = errMsg,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onPlayRemoteBook,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Слушать с $sourceLabel (Wi-Fi)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (isCopied) {
                    OutlinedButton(
                        onClick = onGoToPhone,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("На телефоне (перейти)")
                    }
                } else {
                    OutlinedButton(
                        onClick = onCopyRemoteBook,
                        enabled = !isCopying,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isCopying) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Копируется на телефон...")
                        } else {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Скачать на телефон")
                        }
                    }
                }
            }
        }
    }
}
