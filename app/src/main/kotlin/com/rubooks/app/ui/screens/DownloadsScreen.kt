package com.rubooks.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.RemoteServerBooksHelper
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.model.TorrentDownloadItem
import com.rubooks.app.data.model.TorrentStateLabel
import com.rubooks.app.ui.components.BookCoverImage
import com.rubooks.app.ui.components.ServerBooksFilterBar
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
    homeServerError: String?,
    serverSortOrder: ServerBookSortOrder,
    serverOnlyFolders: Boolean,
    onServerSortOrderChange: (ServerBookSortOrder) -> Unit,
    onServerOnlyFoldersChange: (Boolean) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onDelete: (String) -> Unit,
    onPlayReady: (TorrentDownloadItem) -> Unit,
    onRefreshHomeServer: () -> Unit,
    onCopyRemoteBook: (RemoteServerBook) -> Unit,
    onPlayRemoteBook: (RemoteServerBook) -> Unit,
    onRemoveHomeTracked: (String) -> Unit,
    onOpenLibraryTab: () -> Unit,
) {
    var showAllServerBooks by remember(remoteServerBooks.size) { mutableStateOf(true) }
    val unlinkedRemotes = remember(remoteServerBooks, serverOnlyFolders, serverSortOrder) {
        RemoteServerBooksHelper.filterAndSort(
            books = remoteServerBooks.filter { it.matchedTopicId == null },
            onlyFolders = serverOnlyFolders,
            sortOrder = serverSortOrder,
        )
    }
    val copyByPath = remember(smbCopyJobs) { smbCopyJobs.associateBy { it.key } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (downloads.isEmpty() && homeTrackedBooks.isEmpty() && smbCopyJobs.isEmpty() && remoteServerBooks.isEmpty()) {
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

        if (downloads.isNotEmpty()) {
            item {
                Text(
                    text = "Торренты на телефоне",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            items(downloads, key = { it.infoHash }) { item ->
                DownloadCard(
                    item = item,
                    onPause = { onPause(item.infoHash) },
                    onResume = { onResume(item.infoHash) },
                    onDelete = { onDelete(item.infoHash) },
                    onPlayReady = { onPlayReady(item) },
                )
            }
        }

        if (smbCopyJobs.isNotEmpty()) {
            item {
                Text(
                    text = "Копирование с сервера (SMB)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            items(smbCopyJobs, key = { it.key }) { job ->
                SmbCopyCard(job = job, onOpenLibraryTab = onOpenLibraryTab)
            }
        }

        if (completedSmbConfigured || homeTrackedBooks.isNotEmpty() || remoteServerBooks.isNotEmpty()) {
            item {
                HomeServerSectionHeader(
                    completedSmbConfigured = completedSmbConfigured,
                    hostLabel = watchHostLabel,
                    smbCompletedUnc = smbCompletedUnc,
                    foundCount = remoteServerBooks.size,
                    lastCheckedAtMs = lastHomeCheckedAtMs,
                    isChecking = isCheckingHomeServer,
                    error = homeServerError,
                    onRefresh = onRefreshHomeServer,
                )
            }
        }

        items(homeTrackedBooks, key = { "tracked_${it.topicId}" }) { tracked ->
            val remoteMatch = remoteServerBooks.firstOrNull { it.matchedTopicId == tracked.topicId }
            HomeTrackedCard(
                tracked = tracked,
                remoteMatch = remoteMatch,
                onCopy = {
                    if (remoteMatch != null) {
                        onCopyRemoteBook(remoteMatch)
                    } else {
                        onRefreshHomeServer()
                    }
                },
                onStream = { remoteMatch?.let(onPlayRemoteBook) },
                onOpenLibraryTab = onOpenLibraryTab,
                onRemove = { onRemoveHomeTracked(tracked.topicId) },
            )
        }

        if (remoteServerBooks.any { it.matchedTopicId == null }) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { showAllServerBooks = !showAllServerBooks }) {
                        Icon(
                            imageVector = if (showAllServerBooks) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Готовые книги на $watchHostLabel (${unlinkedRemotes.size})")
                    }
                    if (showAllServerBooks) {
                        ServerBooksFilterBar(
                            onlyFolders = serverOnlyFolders,
                            sortOrder = serverSortOrder,
                            onOnlyFoldersChange = onServerOnlyFoldersChange,
                            onSortOrderChange = onServerSortOrderChange,
                        )
                    }
                }
            }
            if (showAllServerBooks) {
                items(unlinkedRemotes, key = { "remote_${it.relativePath}" }) { remote ->
                    RemoteServerBookCard(
                        remote = remote,
                        copyJob = copyByPath[RemoteServerBooksHelper.copyJobKey(remote)],
                        onCopy = { onCopyRemoteBook(remote) },
                        onStream = { onPlayRemoteBook(remote) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeServerSectionHeader(
    completedSmbConfigured: Boolean,
    hostLabel: String,
    smbCompletedUnc: String,
    foundCount: Int,
    lastCheckedAtMs: Long,
    isChecking: Boolean,
    error: String?,
    onRefresh: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Lan, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "Сервер: $hostLabel",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (!completedSmbConfigured) {
                Text(
                    text = "Укажите «Папку готовых книг (SMB)» в Настройках, чтобы отслеживать скачанные на сервере книги, слушать их по Wi-Fi или забирать на телефон.",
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
                val statusSummary = when {
                    isChecking -> "Сканирую папку на $hostLabel..."
                    error != null -> error
                    lastCheckedAtMs > 0L -> {
                        val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                        "Проверено в ${fmt.format(java.util.Date(lastCheckedAtMs))} • найдено книг: $foundCount"
                    }
                    else -> "Нажмите «Проверить», чтобы обновить список книг на $hostLabel"
                }
                Text(
                    text = statusSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !isChecking,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isChecking) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Проверка $hostLabel...")
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Проверить $hostLabel")
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeTrackedCard(
    tracked: HomeTrackedBook,
    remoteMatch: RemoteServerBook?,
    onCopy: () -> Unit,
    onStream: () -> Unit,
    onOpenLibraryTab: () -> Unit,
    onRemove: () -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val isReady = tracked.status == HomeBookStatus.READY_ON_SERVER || remoteMatch != null
    val isHighlighted = isReady || tracked.status == HomeBookStatus.COPIED_TO_PHONE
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
                BookCoverImage(
                    model = tracked.coverModel,
                    contentDescription = tracked.title,
                    modifier = Modifier.size(width = 48.dp, height = 68.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = tracked.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val statusText = when {
                        tracked.status == HomeBookStatus.COPIED_TO_PHONE -> "Скопировано в «Книги»"
                        tracked.status == HomeBookStatus.COPYING -> "Копируется на телефон..."
                        isReady -> {
                            val size = remoteMatch?.totalSizeBytes ?: tracked.remoteSizeBytes
                            val cnt = remoteMatch?.files?.size ?: tracked.remoteFilesCount
                            "Готово на сервере • ${formatBytes(size)} • файлов: $cnt"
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

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (tracked.status) {
                    HomeBookStatus.COPIED_TO_PHONE -> {
                        OutlinedButton(
                            onClick = onOpenLibraryTab,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Открыть в Книгах")
                        }
                    }
                    HomeBookStatus.READY_ON_SERVER -> {
                        if (remoteMatch != null) {
                            Button(
                                onClick = onStream,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Слушать с сервера")
                            }
                        }
                        OutlinedButton(
                            onClick = onCopy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Скачать на телефон")
                        }
                    }
                    else -> {
                        if (remoteMatch != null) {
                            Button(
                                onClick = onStream,
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Слушать с сервера")
                            }
                            OutlinedButton(
                                onClick = onCopy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Скачать на телефон")
                            }
                        } else {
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
    }
}

@Composable
private fun SmbCopyCard(
    job: SmbCopyProgress,
    onOpenLibraryTab: () -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val pct = (job.progress * 100).toInt()
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = job.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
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
                }
            }
        }
    }
}

@Composable
private fun RemoteServerBookCard(
    remote: RemoteServerBook,
    copyJob: SmbCopyProgress?,
    onCopy: () -> Unit,
    onStream: () -> Unit,
) {
    val isCopying = copyJob != null && !copyJob.isFinished && copyJob.errorMessage == null
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = remote.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val dtPart = if (remote.modifiedAtMs > 0L) {
                "${SeederFreshnessHelper.formatDateTime(remote.modifiedAtMs)} • "
            } else {
                ""
            }
            Text(
                text = "${dtPart}${formatBytes(remote.totalSizeBytes)} • файлов: ${remote.files.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isCopying && copyJob != null) {
                Text(
                    text = formatSmbCopyStatus(copyJob),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                LinearProgressIndicator(progress = { copyJob.progress }, modifier = Modifier.fillMaxWidth())
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = onStream,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Слушать (Wi-Fi)")
                }
                OutlinedButton(
                    onClick = onCopy,
                    enabled = !isCopying,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isCopying) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Копируется...")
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

@Composable
private fun DownloadCard(
    item: TorrentDownloadItem,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
    onPlayReady: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val pct = (item.progress * 100).toInt()
    val readyCount = item.readyAudioFiles.size
    val audioCount = item.audioFiles.size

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
                BookCoverImage(
                    model = item.coverModel,
                    contentDescription = item.title,
                    modifier = Modifier.size(width = 56.dp, height = 78.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${item.state.title} • $pct% • ↓ ${formatBytes(item.downloadSpeedBytesPerSec)}/с • сиды ${item.numSeeds} / пиры ${item.numPeers}",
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (item.firstAudioReady) {
                    Button(
                        onClick = onPlayReady,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6E65)),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (pct < 100) "Слушать ($readyCount/$audioCount гл.)" else "Слушать")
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
                    } else {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Пауза")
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
