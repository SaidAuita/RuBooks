package com.rubooks.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.rubooks.app.ui.components.BookCoverImage
import com.rubooks.app.ui.components.ServerBooksFilterBar
import com.rubooks.app.ui.components.formatBytes
import com.rubooks.app.ui.components.formatDurationMs
import com.rubooks.app.ui.components.formatSmbCopyStatus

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
    onServerSortOrderChange: (ServerBookSortOrder) -> Unit,
    onServerOnlyFoldersChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onAddFolder: () -> Unit,
    onPlayBook: (LocalBook) -> Unit,
    onRefreshServer: (forceFullScan: Boolean) -> Unit,
    onPlayRemoteBook: (RemoteServerBook) -> Unit,
    onCopyRemoteBook: (RemoteServerBook) -> Unit,
    onRemoveHomeTracked: (String) -> Unit,
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }
    val copyByPath = remember(smbCopyJobs) { smbCopyJobs.associateBy { it.key } }
    val displayedRemoteBooks = remember(remoteServerBooks, serverOnlyFolders, serverSortOrder) {
        RemoteServerBooksHelper.filterAndSort(
            books = remoteServerBooks,
            onlyFolders = serverOnlyFolders,
            sortOrder = serverSortOrder,
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Compact 2-pill source switcher: Телефон | <serverHost>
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
                listOf(
                    0 to "Телефон (${books.size})",
                    1 to "$serverTabLabel (${displayedRemoteBooks.size})",
                ).forEach { (tabIdx, title) ->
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
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
                        )
                    }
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
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPlayBook(book) },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                BookCoverImage(
                                    model = book.coverModel,
                                    contentDescription = book.title,
                                    modifier = Modifier.size(width = 60.dp, height = 84.dp),
                                )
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
        } else {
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
                    items(displayedRemoteBooks, key = { "srv_ready_${it.relativePath}" }) { remote ->
                        val job = copyByPath[remote.relativePath]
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
                                        onClick = { onPlayRemoteBook(remote) },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Слушать с $serverTabLabel (Wi-Fi)")
                                    }
                                    if (isCopied) {
                                        OutlinedButton(
                                            onClick = { selectedSubTab = 0 },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("На телефоне (перейти)")
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { onCopyRemoteBook(remote) },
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
        }
    }
}
