package com.rubooks.app.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.LibraryBrowserMode
import com.rubooks.app.data.model.RemoteFolderNode
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SmbCopyProgress

@Composable
fun ExpandTitlesTopBarButton(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onToggle,
        modifier = modifier.size(34.dp),
    ) {
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = if (expanded) "Свернуть названия" else "Раскрывать названия полностью",
            tint = if (expanded) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
fun ExpandableBookTitle(
    title: String,
    titleKey: String,
    expandByDefault: Boolean = false,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleSmall,
    fontWeight: FontWeight = FontWeight.SemiBold,
    collapsedMaxLines: Int = 2,
) {
    var isTitleExpanded by rememberSaveable(titleKey, title, expandByDefault) { mutableStateOf(expandByDefault) }
    var canToggle by remember(titleKey, title, expandByDefault) { mutableStateOf(false) }

    val textModifier = if (canToggle || isTitleExpanded != expandByDefault) {
        modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable { isTitleExpanded = !isTitleExpanded }
    } else {
        modifier
            .fillMaxWidth()
            .animateContentSize()
    }

    Text(
        text = title,
        style = style,
        fontWeight = fontWeight,
        maxLines = if (isTitleExpanded) Int.MAX_VALUE else collapsedMaxLines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layoutResult ->
            if (!isTitleExpanded) {
                if (layoutResult.hasVisualOverflow) {
                    canToggle = true
                }
            } else if (layoutResult.lineCount > collapsedMaxLines) {
                canToggle = true
            }
        },
        modifier = textModifier,
    )
}

@Composable
fun BrowserModeTopBarActions(
    showModeSwitch: Boolean,
    browserMode: LibraryBrowserMode,
    countText: String,
    onBrowserModeChange: (LibraryBrowserMode) -> Unit,
    expandTitles: Boolean = false,
    onToggleExpandTitles: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.padding(end = 16.dp),
    ) {
        if (onToggleExpandTitles != null) {
            ExpandTitlesTopBarButton(
                expanded = expandTitles,
                onToggle = onToggleExpandTitles,
            )
        }
        if (showModeSwitch) {
            IconButton(
                onClick = { onBrowserModeChange(LibraryBrowserMode.LIST) },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ViewList,
                    contentDescription = "Список",
                    tint = if (browserMode == LibraryBrowserMode.LIST) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = { onBrowserModeChange(LibraryBrowserMode.TREE) },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccountTree,
                    contentDescription = "Папки",
                    tint = if (browserMode == LibraryBrowserMode.TREE) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(19.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        if (countText.isNotEmpty()) {
            Text(
                text = countText,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

fun buildRemoteStatusLine(
    configured: Boolean,
    unconfiguredHint: String,
    isScanning: Boolean,
    scanningText: String,
    error: String?,
    lastCheckedAtMs: Long,
    isFromCache: Boolean,
    sourceUnc: String,
): String = when {
    !configured -> unconfiguredHint
    isScanning -> scanningText
    error != null -> error
    lastCheckedAtMs > 0L -> {
        val timeStr = SeederFreshnessHelper.formatDateTime(lastCheckedAtMs)
        val prefix = if (isFromCache) "Кэш от $timeStr" else "Обновлено $timeStr"
        if (sourceUnc.isNotBlank()) "$sourceUnc • $prefix" else prefix
    }
    sourceUnc.isNotBlank() -> "$sourceUnc • нажмите «Обновить» для сканирования"
    else -> "Нажмите «Обновить», чтобы загрузить книги"
}

@Composable
fun RemoteSourceHeaderCard(
    title: String,
    configured: Boolean,
    isScanning: Boolean,
    hasBooks: Boolean,
    statusLine: String,
    isError: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onlyFolders: Boolean,
    sortOrder: ServerBookSortOrder,
    sortAscending: Boolean = false,
    onOnlyFoldersChange: (Boolean) -> Unit,
    onSortOrderChange: (ServerBookSortOrder) -> Unit,
    onRefresh: () -> Unit,
    onRescan: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lan,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (configured) {
                    OutlinedButton(
                        onClick = onRefresh,
                        enabled = !isScanning,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        if (isScanning) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(4.dp))
                            Text("Скан...", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Обновить", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                    if (hasBooks) {
                        OutlinedButton(
                            onClick = onRescan,
                            enabled = !isScanning,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Перескан.", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }

            Text(
                text = statusLine,
                style = MaterialTheme.typography.labelSmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (configured) {
                if (hasBooks || searchQuery.isNotBlank()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = "Название / автор",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                IconButton(onClick = { onSearchQueryChange("") }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "Очистить", modifier = Modifier.size(18.dp))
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
                    onlyFolders = onlyFolders,
                    sortOrder = sortOrder,
                    sortAscending = sortAscending,
                    onOnlyFoldersChange = onOnlyFoldersChange,
                    onSortOrderChange = onSortOrderChange,
                )
            }
        }
    }
}

@Composable
fun FolderBreadcrumbsBar(
    rootLabel: String,
    breadcrumbs: List<Pair<String, String>>,
    onNavigateToPath: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (breadcrumbs.isEmpty()) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent,
                    modifier = Modifier.clickable { onNavigateToPath("") },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = "Корень",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = rootLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
                breadcrumbs.forEachIndexed { idx, (label, targetPath) ->
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    val isLast = idx == breadcrumbs.lastIndex
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isLast) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else Color.Transparent,
                        modifier = Modifier.clickable { onNavigateToPath(targetPath) },
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isLast) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (breadcrumbs.isNotEmpty()) {
                val parentPath = breadcrumbs.getOrNull(breadcrumbs.lastIndex - 1)?.second.orEmpty()
                IconButton(
                    onClick = { onNavigateToPath(parentPath) },
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowUpward,
                        contentDescription = "Наверх",
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun RemoteFolderRowCard(
    folder: RemoteFolderNode,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = Color(0xFFFFB74D),
                modifier = Modifier.size(32.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val dt = if (folder.modifiedAtMs > 0L) " • ${SeederFreshnessHelper.formatShortDate(folder.modifiedAtMs)}" else ""
                Text(
                    text = "Книг: ${folder.bookCount} • ${formatBytes(folder.totalSizeBytes)}$dt",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun RemoteBookActionRow(
    isCopying: Boolean,
    isCopied: Boolean,
    onPlayRemoteBook: () -> Unit,
    onCopyRemoteBook: () -> Unit,
    onGoToPhone: () -> Unit,
    onCancelCopy: (() -> Unit)? = null,
    isLinkedToTorrent: Boolean = false,
    onLinkTorrent: (() -> Unit)? = null,
    listenProgressFraction: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val wifiGreen = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProgressOutlinedButton(
            onClick = onPlayRemoteBook,
            progressFraction = listenProgressFraction,
            contentColor = wifiGreen,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Слушать Wi-Fi", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (isCopied) {
            OutlinedButton(
                onClick = onGoToPhone,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("На телефоне", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else if (isCopying && onCancelCopy != null) {
            OutlinedButton(
                onClick = onCancelCopy,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.width(6.dp))
                Text("Отмена", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            OutlinedButton(
                onClick = onCopyRemoteBook,
                enabled = !isCopying,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (isCopying) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("Копирую...", maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("На телефон", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (onLinkTorrent != null && !isLinkedToTorrent) {
            IconButton(
                onClick = onLinkTorrent,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AllInclusive,
                    contentDescription = "Привязать к раздаче",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
fun RemoteBookCard(
    remote: RemoteServerBook,
    job: SmbCopyProgress?,
    expandTitlesByDefault: Boolean = false,
    onPlayRemoteBook: () -> Unit,
    onCopyRemoteBook: () -> Unit,
    onGoToPhone: () -> Unit,
    onCancelCopy: (() -> Unit)? = null,
    isLinkedToTorrent: Boolean = false,
    onLinkTorrent: (() -> Unit)? = null,
    listenProgressFraction: Float = 0f,
) {
    val activeCopyJob = job?.takeIf { !it.isFinished && it.errorMessage == null }
    val isCopying = activeCopyJob != null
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
                BookCoverWithRating(
                    model = remote.coverModel,
                    contentDescription = remote.matchedTitle ?: remote.name,
                    width = 52.dp,
                    height = 74.dp,
                    ratingTarget = remember(remote.matchedTopicId, remote.matchedTitle, remote.name, remote.matchedAuthor) {
                        BookRatingTarget.fromRemoteBook(remote)
                    },
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    ExpandableBookTitle(
                        title = remote.matchedTitle ?: remote.name,
                        titleKey = "remote_${remote.sourceId.orEmpty()}_${remote.relativePath}",
                        expandByDefault = expandTitlesByDefault,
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
            if (activeCopyJob != null) {
                Text(
                    text = formatSmbCopyStatus(activeCopyJob),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                LinearProgressIndicator(progress = { activeCopyJob.progress }, modifier = Modifier.fillMaxWidth())
            }
            job?.errorMessage?.let { errMsg ->
                Text(
                    text = errMsg,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            RemoteBookActionRow(
                isCopying = isCopying,
                isCopied = isCopied,
                onPlayRemoteBook = onPlayRemoteBook,
                onCopyRemoteBook = onCopyRemoteBook,
                onGoToPhone = onGoToPhone,
                onCancelCopy = onCancelCopy,
                isLinkedToTorrent = isLinkedToTorrent,
                onLinkTorrent = onLinkTorrent,
                listenProgressFraction = listenProgressFraction,
            )
        }
    }
}
