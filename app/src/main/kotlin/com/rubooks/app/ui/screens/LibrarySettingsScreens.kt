package com.rubooks.app.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.BuildConfig
import com.rubooks.app.data.model.CatalogDownloadState
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.model.SmbTestState
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.WatchExportFormat
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.ui.components.BookCoverImage
import com.rubooks.app.ui.components.formatBytes
import com.rubooks.app.ui.components.formatDurationMs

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
    homeServerError: String?,
    onRefresh: () -> Unit,
    onAddFolder: () -> Unit,
    onPlayBook: (LocalBook) -> Unit,
    onRefreshServer: () -> Unit,
    onPlayRemoteBook: (RemoteServerBook) -> Unit,
    onCopyRemoteBook: (RemoteServerBook) -> Unit,
    onRemoveHomeTracked: (String) -> Unit,
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }
    val copyByPath = remember(smbCopyJobs) { smbCopyJobs.associateBy { it.key } }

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
                    1 to "$serverTabLabel (${remoteServerBooks.size})",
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
                                    text = "Укажите «Папку готовых книг (SMB)» в Настройках, чтобы видеть скачанные книги на $serverTabLabel, слушать их по Wi-Fi или забирать на телефон.",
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
                                        val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
                                        "Проверено в ${fmt.format(java.util.Date(lastHomeCheckedAtMs))} • готовых книг: ${remoteServerBooks.size}"
                                    }
                                    else -> "Нажмите «Обновить список», чтобы загрузить книги с $serverTabLabel"
                                }
                                Text(
                                    text = statusLine,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (homeServerError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = onRefreshServer,
                                    enabled = !isCheckingHomeServer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    if (isCheckingHomeServer) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Обновление...")
                                    } else {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Обновить список с $serverTabLabel")
                                    }
                                }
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

                if (remoteServerBooks.isNotEmpty()) {
                    item {
                        Text(
                            text = "Доступно на $serverTabLabel (${remoteServerBooks.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    items(remoteServerBooks, key = { "srv_ready_${it.relativePath}" }) { remote ->
                        val job = copyByPath[remote.relativePath]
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
                                        Text(
                                            text = "${formatBytes(remote.totalSizeBytes)} • глав: ${remote.files.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                if (job != null && !job.isFinished && job.errorMessage == null) {
                                    val pct = (job.progress * 100).toInt()
                                    Text(
                                        text = "Скачивание: $pct% • ${formatBytes(job.speedBytesPerSec)}/с",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    LinearProgressIndicator(progress = { job.progress }, modifier = Modifier.fillMaxWidth())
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
                                            enabled = job == null || job.errorMessage != null,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Скачать на телефон")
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    stats: CatalogStats,
    settings: AppSettings,
    downloadState: CatalogDownloadState,
    smbTestStatus: SmbTestState,
    completedSmbTestStatus: SmbTestState,
    hasAllFilesAccess: Boolean,
    onImportDatabase: () -> Unit,
    onImportCoversDb: () -> Unit,
    onCheckCatalogUpdate: () -> Unit,
    onDownloadCatalogWithCovers: () -> Unit,
    onDownloadCatalogOnly: () -> Unit,
    onDownloadCoversOnly: () -> Unit,
    onDeleteCoversDb: () -> Unit,
    onToggleShowCovers: (Boolean) -> Unit,
    onReloadCatalog: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemoveLibraryFolder: (String) -> Unit,
    onPickWatchFolder: () -> Unit,
    onWatchModeChange: (WatchTargetMode) -> Unit,
    onWatchFormatChange: (WatchExportFormat) -> Unit,
    onSaveSmbConfig: (SmbWatchConfig) -> Unit,
    onTestSmbConnection: (SmbWatchConfig) -> Unit,
    onClearSmbTestStatus: () -> Unit,
    onSaveCompletedSmbPath: (String) -> Unit,
    onTestCompletedSmbPath: (String) -> Unit,
    onClearCompletedSmbTestStatus: () -> Unit,
    onToggleHomeAutoCheck: (Boolean) -> Unit,
    onSeederFreshnessChange: (Int) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
) {
    var showSmbDialog by remember { mutableStateOf(false) }
    var showCompletedSmbDialog by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!hasAllFilesAccess) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Доступ ко всем файлам",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Нужен для чтения базы и обложек из Download/RuBooks и сохранения книг в общую папку Загрузки.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = onRequestAllFilesAccess) {
                        Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Разрешить доступ")
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("База каталога и обложки", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                val coversSummary = when {
                    stats.coversDbCount > 0 -> "обложек в covers.db: ${stats.coversDbCount}"
                    stats.localCoversCount > 0 -> "локальных обложек: ${stats.localCoversCount}"
                    else -> "без локальных обложек"
                }
                Text(
                    text = "Книг: ${stats.totalBooks} • с magnet: ${stats.withMagnet} • $coversSummary",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "Файл БД: ${stats.dbPath ?: "не найден"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (stats.builtAt.isNotBlank()) {
                    Text(
                        text = "Сборка базы: ${stats.builtAt}${if (settings.catalogReleaseTag.isNotBlank()) " (${settings.catalogReleaseTag})" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (downloadState.isDownloading) {
                    Text(downloadState.stageLabel, style = MaterialTheme.typography.labelMedium)
                    LinearProgressIndicator(progress = { downloadState.progress }, modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "${(downloadState.progress * 100).toInt()}% • ${formatBytes(downloadState.downloadedBytes)} / ${formatBytes(downloadState.totalBytes)} • ${formatBytes(downloadState.speedBytesPerSec)}/с",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val hasUpdate = downloadState.hasCatalogUpdate || downloadState.hasCoversUpdate
                    val updateGreenBg = Color(0xFF1B5E20).copy(alpha = 0.22f)
                    val updateGreenBorder = Color(0xFF4CAF50)
                    val updateGreenText = Color(0xFF66BB6A)
                    val updateBtnColor = Color(0xFF2E7D32)

                    if (hasUpdate && !downloadState.statusMessage.isNullOrBlank()) {
                        Surface(
                            color = updateGreenBg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, updateGreenBorder),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = downloadState.statusMessage,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = updateGreenText,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    } else {
                        downloadState.statusMessage?.let { msg ->
                            Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    downloadState.errorMessage?.let { err ->
                        Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                    downloadState.availableRelease?.let { rel ->
                        val catSz = if (rel.catalogSizeBytes > 0) formatBytes(rel.catalogSizeBytes) else "?"
                        val covSz = if (rel.coversSizeBytes > 0) formatBytes(rel.coversSizeBytes) else "—"
                        Text(
                            text = "Релиз ${rel.tagName}: база $catSz • обложки $covSz",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (hasUpdate) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (hasUpdate) updateGreenText else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onCheckCatalogUpdate,
                            enabled = !downloadState.isCheckingUpdate,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (downloadState.isCheckingUpdate) "Проверка..." else "Проверить обновление")
                        }
                        if (downloadState.hasCatalogUpdate) {
                            Button(
                                onClick = onDownloadCatalogWithCovers,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = updateBtnColor,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Скачать базу + обложки (${downloadState.availableRelease?.tagName ?: "обновление"})")
                            }
                            OutlinedButton(
                                onClick = onDownloadCatalogOnly,
                                border = BorderStroke(1.5.dp, updateGreenBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = updateGreenText),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Скачать только базу (без обложек)")
                            }
                        } else {
                            OutlinedButton(
                                onClick = onDownloadCatalogWithCovers,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Скачать базу + обложки")
                            }
                            OutlinedButton(
                                onClick = onDownloadCatalogOnly,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Скачать только базу (без обложек)")
                            }
                        }
                        if (downloadState.hasCoversUpdate && downloadState.availableRelease?.coversUrl != null) {
                            Button(
                                onClick = onDownloadCoversOnly,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = updateBtnColor,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Обновить / докачать обложки (covers.db)")
                            }
                        } else if (stats.coversDbCount == 0 && downloadState.availableRelease?.coversUrl != null) {
                            OutlinedButton(
                                onClick = onDownloadCoversOnly,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Докачать только обложки (covers.db)")
                            }
                        } else if (stats.coversDbCount > 0) {
                            OutlinedButton(
                                onClick = onDeleteCoversDb,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Удалить covers.db (освободить место)")
                            }
                        }
                        OutlinedButton(
                            onClick = onImportDatabase,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Импорт .db с устройства")
                        }
                        OutlinedButton(
                            onClick = onImportCoversDb,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Импорт covers.db с устройства")
                        }
                        OutlinedButton(
                            onClick = onReloadCatalog,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Перечитать локальную базу")
                        }
                    }
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Показывать обложки", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("Если отключено, вместо картинок отображается компактная заглушка без трафика", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.showCovers, onCheckedChange = onToggleShowCovers)
                }

                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Актуальность сидов",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Через сколько часов бейдж сидов становится серым (устаревшим) до следующей проверки",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            12 to "12 ч",
                            24 to "1 день",
                            72 to "3 дня",
                            168 to "7 дней",
                        ).forEach { (hours, title) ->
                            FilterChip(
                                selected = settings.seederFreshnessHours == hours,
                                onClick = { onSeederFreshnessChange(hours) },
                                label = { Text(title) },
                            )
                        }
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Папки для книг", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "Куда качать торренты: ${settings.downloadFolderPath}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onPickDownloadFolder,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Выбрать папку загрузок")
                    }
                    OutlinedButton(
                        onClick = onAddLibraryFolder,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("+ Добавить папку библиотеки")
                    }
                }
                if (settings.extraLibraryFolders.isNotEmpty()) {
                    HorizontalDivider()
                    settings.extraLibraryFolders.forEach { folder ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(folder, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onRemoveLibraryFolder(folder) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Удалить")
                            }
                        }
                    }
                }
            }
        }

        Card(shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Сервер раздачи (Watch Folder)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    text = "При нажатии «На ${settings.watchTargetHostLabel()}» файл раздачи отправляется в локальную папку или по SMB на сервер / NAS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FilterChip(
                        selected = settings.watchTargetMode == WatchTargetMode.SMB,
                        onClick = { onWatchModeChange(WatchTargetMode.SMB) },
                        label = { Text("SMB (сеть)") },
                    )
                    FilterChip(
                        selected = settings.watchTargetMode == WatchTargetMode.LOCAL,
                        onClick = { onWatchModeChange(WatchTargetMode.LOCAL) },
                        label = { Text("Локальная папка") },
                    )
                }

                Text(
                    text = "Формат файла раздачи:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WatchExportFormat.entries.forEach { fmt ->
                        FilterChip(
                            selected = settings.watchExportFormat == fmt,
                            onClick = { onWatchFormatChange(fmt) },
                            label = { Text(fmt.title) },
                        )
                    }
                }

                if (settings.watchTargetMode == WatchTargetMode.SMB) {
                    val smbConfig = settings.toSmbConfig()
                    val targetDesc = smbConfig.formattedUncPath().ifBlank { "Не настроен (например \\\\server\\torrent_inbox)" }
                    val authDesc = when {
                        smbConfig.anonymous -> "Анонимный вход"
                        smbConfig.username.isNotBlank() -> "Пользователь: ${smbConfig.username}"
                        else -> "Гость / без логина"
                    }
                    Text(
                        text = "Путь SMB: $targetDesc",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = authDesc,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!smbTestStatus.message.isNullOrBlank()) {
                        Text(
                            text = smbTestStatus.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = when (smbTestStatus.isSuccess) {
                                true -> MaterialTheme.colorScheme.primary
                                false -> MaterialTheme.colorScheme.error
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                onClearSmbTestStatus()
                                showSmbDialog = true
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Lan, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Настроить SMB")
                        }
                        OutlinedButton(
                            onClick = { onTestSmbConnection(smbConfig) },
                            enabled = smbConfig.isValid && !smbTestStatus.isTesting,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (smbTestStatus.isTesting) "Проверка..." else "Проверить подключение SMB")
                        }
                    }
                } else {
                    Text(
                        text = "Текущая папка: ${settings.homeWatchFolderLabel.ifBlank { settings.homeWatchFolderUri.ifBlank { "Не выбрана" } }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (settings.homeWatchFolderUri.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                    OutlinedButton(
                        onClick = onPickWatchFolder,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Выбрать папку для раздачи")
                    }
                }

                HorizontalDivider()
                Text(
                    text = "Папка с готовыми книгами на сервере (SMB)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Когда торрент-клиент на сервере завершит скачивание в эту папку, RuBooks отследит книгу и позволит скопировать её на телефон.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val completedTarget = settings.toCompletedSmbConfig()?.formattedUncPath()
                    ?: settings.smbCompletedPath.ifBlank { "Не задана (например \\\\server\\torrent_done)" }
                Text(
                    text = "Путь готовых книг: $completedTarget",
                    style = MaterialTheme.typography.labelMedium,
                )
                if (!completedSmbTestStatus.message.isNullOrBlank()) {
                    Text(
                        text = completedSmbTestStatus.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = when (completedSmbTestStatus.isSuccess) {
                            true -> MaterialTheme.colorScheme.primary
                            false -> MaterialTheme.colorScheme.error
                            null -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onClearCompletedSmbTestStatus()
                            showCompletedSmbDialog = true
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Задать папку готовых книг")
                    }
                    OutlinedButton(
                        onClick = { onTestCompletedSmbPath(settings.smbCompletedPath) },
                        enabled = settings.smbCompletedPath.isNotBlank() && !completedSmbTestStatus.isTesting,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (completedSmbTestStatus.isTesting) "Проверка..." else "Проверить папку готовых книг")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Автоотслеживание готовых книг", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text("Проверять папку сервера и уведомлять о готовности", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.homeSyncAutoCheck, onCheckedChange = onToggleHomeAutoCheck)
                }
            }
        }

        Card(shape = RoundedCornerShape(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Только Wi-Fi для скачивания", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("Ограничение мобильного трафика", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = settings.wifiOnly, onCheckedChange = onToggleWifiOnly)
            }
        }

        Text(
            text = "RuBooks v${BuildConfig.VERSION_NAME} (сборка ${BuildConfig.VERSION_CODE})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
        )
    }

    if (showSmbDialog) {
        SmbConfigDialog(
            initial = settings.toSmbConfig(),
            testState = smbTestStatus,
            onDismiss = { showSmbDialog = false },
            onTest = onTestSmbConnection,
            onSave = { cfg ->
                onSaveSmbConfig(cfg)
                showSmbDialog = false
            },
        )
    }

    if (showCompletedSmbDialog) {
        CompletedSmbDialog(
            initialPath = settings.smbCompletedPath,
            baseSmbHost = settings.smbHost,
            testState = completedSmbTestStatus,
            onDismiss = { showCompletedSmbDialog = false },
            onTest = onTestCompletedSmbPath,
            onSave = { path ->
                onSaveCompletedSmbPath(path)
                showCompletedSmbDialog = false
            },
        )
    }
}

@Composable
private fun CompletedSmbDialog(
    initialPath: String,
    baseSmbHost: String,
    testState: SmbTestState,
    onDismiss: () -> Unit,
    onTest: (String) -> Unit,
    onSave: (String) -> Unit,
) {
    var pathInput by remember { mutableStateOf(initialPath) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Папка готовых книг (SMB)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (baseSmbHost.isNotBlank()) {
                        "Укажите полный путь (\\\\$baseSmbHost\\Audiobooks) или имя шары/подпапки на сервере $baseSmbHost."
                    } else {
                        "Укажите полный SMB-путь, например \\\\server\\torrent_done или smb://server/Audiobooks."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    label = { Text("Путь SMB / Шара") },
                    placeholder = { Text("\\\\server\\torrent_done") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (testState.isTesting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(testState.message ?: "Проверка...", style = MaterialTheme.typography.labelSmall)
                    }
                } else if (!testState.message.isNullOrBlank()) {
                    Text(
                        text = testState.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (testState.isSuccess == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = { onTest(pathInput.trim()) },
                    enabled = pathInput.isNotBlank() && !testState.isTesting,
                ) {
                    Text("Проверить")
                }
                Button(onClick = { onSave(pathInput.trim()) }) {
                    Text("Сохранить")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        },
    )
}

@Composable
private fun SmbConfigDialog(
    initial: SmbWatchConfig,
    testState: SmbTestState,
    onDismiss: () -> Unit,
    onTest: (SmbWatchConfig) -> Unit,
    onSave: (SmbWatchConfig) -> Unit,
) {
    var uncInput by remember { mutableStateOf(initial.formattedUncPath()) }
    var host by remember { mutableStateOf(initial.host) }
    var share by remember { mutableStateOf(initial.share) }
    var subPath by remember { mutableStateOf(initial.subPath) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }
    var domain by remember { mutableStateOf(initial.domain) }
    var anonymous by remember { mutableStateOf(initial.anonymous) }
    var showPassword by remember { mutableStateOf(false) }

    fun currentConfig(): SmbWatchConfig = SmbWatchConfig(
        host = host.trim(),
        share = share.trim(),
        subPath = subPath.trim(),
        username = username.trim(),
        password = password,
        domain = domain.trim(),
        anonymous = anonymous,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Подключение SMB") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = uncInput,
                    onValueChange = { raw ->
                        uncInput = raw
                        SmbWatchConfig.parsePath(raw)?.let { (parsedHost, parsedShare, parsedSub) ->
                            host = parsedHost
                            share = parsedShare
                            subPath = parsedSub
                        }
                    },
                    label = { Text("Путь SMB / UNC") },
                    placeholder = { Text("\\\\server\\torrent_inbox") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("Сервер / IP") },
                        placeholder = { Text("server") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = share,
                        onValueChange = { share = it },
                        label = { Text("Общая папка") },
                        placeholder = { Text("torrent_inbox") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = subPath,
                    onValueChange = { subPath = it },
                    label = { Text("Подпапка (необязательно)") },
                    placeholder = { Text("audiobooks") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { anonymous = !anonymous },
                ) {
                    Checkbox(
                        checked = anonymous,
                        onCheckedChange = { anonymous = it },
                    )
                    Text("Анонимный вход", style = MaterialTheme.typography.bodyMedium)
                }
                if (!anonymous) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Имя пользователя") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Пароль") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showPassword) "Скрыть пароль" else "Показать пароль",
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = domain,
                        onValueChange = { domain = it },
                        label = { Text("Домен (необязательно)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (testState.isTesting) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(testState.message ?: "Проверка...", style = MaterialTheme.typography.labelSmall)
                    }
                } else if (!testState.message.isNullOrBlank()) {
                    Text(
                        text = testState.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (testState.isSuccess == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = { onTest(currentConfig()) },
                    enabled = host.isNotBlank() && share.isNotBlank() && !testState.isTesting,
                ) {
                    Text("Проверить")
                }
                Button(
                    onClick = { onSave(currentConfig()) },
                    enabled = host.isNotBlank() && share.isNotBlank(),
                ) {
                    Text("Сохранить")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        },
    )
}
