package com.rubooks.app.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.library.SavedSeederCheck
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.CatalogAlertMatcher
import com.rubooks.app.data.model.CatalogAlertRule
import com.rubooks.app.data.model.CatalogAlertRuleType
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogCategoryHelper
import com.rubooks.app.data.model.CatalogDownloadState
import com.rubooks.app.data.model.CatalogSearchScope
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.CoversQualityPreset
import com.rubooks.app.data.model.HomeBookStatus
import com.rubooks.app.data.model.HomeTrackedBook
import com.rubooks.app.data.model.LiveSeedersResult
import com.rubooks.app.data.model.LocalBook
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.model.SortOrder
import com.rubooks.app.data.model.TorrentDownloadItem
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.data.torrents.ManagedServerProfile
import com.rubooks.app.data.torrents.ManagedTaskStatus
import com.rubooks.app.ui.components.BookCoverWithRating
import com.rubooks.app.ui.components.InteractiveStarRatingRow
import com.rubooks.app.ui.components.LocalBookRatingsUi
import com.rubooks.app.ui.components.CoversQualitySelector
import com.rubooks.app.ui.components.ExpandableBookTitle
import com.rubooks.app.ui.components.RemoteBookActionRow
import com.rubooks.app.ui.components.SeedersBadge
import com.rubooks.app.ui.components.formatSmbCopyStatus
import com.rubooks.app.ui.components.formatBytes

@Composable
fun CatalogScreen(
    stats: CatalogStats,
    downloadState: CatalogDownloadState,
    query: String,
    selectedCategory: String?,
    hiddenCategories: Set<String> = emptySet(),
    sortOrder: SortOrder,
    sortAscending: Boolean,
    searchScope: CatalogSearchScope = CatalogSearchScope.ALL,
    books: List<CatalogBook>,
    totalFilteredCount: Int = books.size,
    isCatalogInitializing: Boolean = false,
    isSearching: Boolean,
    isLoadingMore: Boolean = false,
    homeTrackedMap: Map<String, HomeTrackedBook>,
    liveSeederChecks: Map<String, SavedSeederCheck>,
    checkingTopicIds: Set<String>,
    catalogBuiltAtMs: Long,
    seederFreshnessHours: Int,
    isBatchChecking: Boolean,
    onQueryChange: (String) -> Unit,
    onSearchScopeChange: (CatalogSearchScope) -> Unit = {},
    onCategorySelected: (String?) -> Unit,
    onToggleCategoryVisibility: (String) -> Unit = {},
    onSortChange: (SortOrder) -> Unit,
    onToggleSortDirection: () -> Unit,
    onLoadMore: () -> Unit = {},
    onToggleBatchCheck: () -> Unit,
    onCheckBookSeeders: (CatalogBook) -> Unit,
    onBookClick: (CatalogBook) -> Unit,
    onPickDatabase: () -> Unit,
    preferredCoversQuality: CoversQualityPreset = CoversQualityPreset.STANDARD,
    onPreferredCoversQualityChange: (CoversQualityPreset) -> Unit = {},
    expandTitlesByDefault: Boolean = false,
    isAlertsFilterActive: Boolean = false,
    alertBooks: List<CatalogBook> = emptyList(),
    alertRuleLabelByTopicId: Map<String, String> = emptyMap(),
    unseenAlertHitsCount: Int = 0,
    onExitAlertsFilter: () -> Unit = {},
    onMarkAlertsSeen: () -> Unit = {},
    onOpenAlertsSettings: () -> Unit = {},
    onDownloadDatabaseWithCovers: () -> Unit,
    onDownloadDatabaseWithoutCovers: () -> Unit,
) {
    var showScopeMenu by remember { mutableStateOf(false) }
    var showCategoryMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val activeFilterKey = "$query|${selectedCategory.orEmpty()}|${sortOrder.name}|$sortAscending|${searchScope.name}"
    var prevFilterKey by rememberSaveable { mutableStateOf(activeFilterKey) }
    var scrollResetPending by rememberSaveable { mutableStateOf(false) }
    var snapshotBooksRef by remember { mutableStateOf(books) }
    if (prevFilterKey != activeFilterKey) {
        prevFilterKey = activeFilterKey
        scrollResetPending = true
        snapshotBooksRef = books
    }

    LaunchedEffect(books, isSearching, scrollResetPending) {
        if (scrollResetPending && !isSearching && books !== snapshotBooksRef) {
            scrollResetPending = false
            listState.scrollToItem(0)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (isAlertsFilterActive) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF43A047).copy(alpha = 0.16f),
                border = BorderStroke(1.dp, Color(0xFF66BB6A).copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = Color(0xFF66BB6A),
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Новинки по подпискам (${alertBooks.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(
                            onClick = onExitAlertsFilter,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text("Весь каталог")
                        }
                    }
                    if (unseenAlertHitsCount > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Непросмотренных: $unseenAlertHitsCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF66BB6A),
                            )
                            TextButton(
                                onClick = onMarkAlertsSeen,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text("Отметить просмотренным")
                            }
                        }
                    }
                }
            }

            if (alertBooks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "По вашим подпискам пока нет новинок.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        OutlinedButton(onClick = onOpenAlertsSettings) {
                            Text("Открыть настройки оповещений")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(alertBooks, key = { "alert_${it.topicId}" }) { book ->
                        val ruleLabel = alertRuleLabelByTopicId[book.topicId]
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (!ruleLabel.isNullOrBlank()) {
                                Text(
                                    text = ruleLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF66BB6A),
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                            }
                            val effective = remember(book.topicId, book.seeders, book.leechers, liveSeederChecks[book.topicId], catalogBuiltAtMs, seederFreshnessHours) {
                                SeederFreshnessHelper.resolve(
                                    bookSeeders = book.seeders,
                                    bookLeechers = book.leechers,
                                    catalogBuiltAtMs = catalogBuiltAtMs,
                                    liveCheck = liveSeederChecks[book.topicId],
                                    freshnessHours = seederFreshnessHours,
                                )
                            }
                            CatalogBookCard(
                                book = book,
                                showRegisteredAge = true,
                                expandTitlesByDefault = expandTitlesByDefault,
                                effectiveSeeders = effective.seeders,
                                effectiveLeechers = if (effective.isPeersOnly) null else effective.leechers,
                                isSeedersFresh = effective.isFresh,
                                isCheckingSeeders = checkingTopicIds.contains(book.topicId),
                                homeStatus = homeTrackedMap[book.topicId]?.status,
                                onCheckSeeders = { onCheckBookSeeders(book) },
                                onClick = { onBookClick(book) },
                            )
                        }
                    }
                }
            }
            return
        }

        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("Книга, автор, чтец...", maxLines = 1) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Очистить")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                FilterChip(
                    selected = searchScope != CatalogSearchScope.ALL,
                    onClick = { showScopeMenu = true },
                    label = {
                        Text(
                            if (searchScope == CatalogSearchScope.ALL) {
                                "Искать: везде"
                            } else {
                                "Искать: ${searchScope.label.lowercase()}"
                            },
                        )
                    },
                )
                DropdownMenu(
                    expanded = showScopeMenu,
                    onDismissRequest = { showScopeMenu = false },
                ) {
                    CatalogSearchScope.entries.forEach { scope ->
                        DropdownMenuItem(
                            text = { Text(scope.label) },
                            onClick = {
                                onSearchScopeChange(scope)
                                showScopeMenu = false
                            },
                        )
                    }
                }
            }
            Box {
                FilterChip(
                    selected = selectedCategory != null,
                    onClick = { showCategoryMenu = true },
                    label = {
                        Text(
                            selectedCategory?.let { CatalogCategoryHelper.formatDisplayName(it).take(22) } ?: "Все жанры",
                        )
                    },
                )
                if (showCategoryMenu) {
                    CategoryPickerDialog(
                        categories = stats.categories,
                        selectedCategory = selectedCategory,
                        hiddenCategories = hiddenCategories,
                        onSelectCategory = { cat ->
                            onCategorySelected(cat)
                            showCategoryMenu = false
                        },
                        onToggleCategoryVisibility = onToggleCategoryVisibility,
                        onDismiss = { showCategoryMenu = false },
                    )
                }
            }
            Box {
                FilterChip(
                    selected = false,
                    onClick = { showSortMenu = true },
                    leadingIcon = { Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(sortOrder.label) },
                )
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false },
                ) {
                    SortOrder.entries.forEach { order ->
                        DropdownMenuItem(
                            text = { Text(order.label) },
                            onClick = {
                                onSortChange(order)
                                showSortMenu = false
                            },
                        )
                    }
                }
            }
            FilterChip(
                selected = false,
                onClick = onToggleSortDirection,
                label = {
                    Icon(
                        imageVector = if (sortAscending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                        contentDescription = if (sortAscending) "По возрастанию" else "По убыванию",
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
            FilterChip(
                selected = isBatchChecking,
                onClick = onToggleBatchCheck,
                label = {
                    if (isBatchChecking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF43A047),
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.SwapVert,
                            contentDescription = "Проверить доступность списка",
                            tint = Color(0xFF43A047),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            )
        }

        if (isSearching) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
        }

        if (stats.dbPath != null && (query.isNotBlank() || selectedCategory != null || books.size < totalFilteredCount)) {
            Text(
                text = if (books.size < totalFilteredCount) {
                    "Найдено: $totalFilteredCount • показано ${books.size}"
                } else {
                    "Найдено: $totalFilteredCount"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp),
            )
        }

        if (stats.dbPath == null && isCatalogInitializing && !downloadState.isDownloading) {
            val isDark = isSystemInDarkTheme()
            val greenBg = if (isDark) Color(0xFF132E22) else Color(0xFFEAF7EE)
            val greenFg = if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20)
            val greenBody = if (isDark) Color(0xFFC8E6C9) else Color(0xFF234D2C)
            val greenBorder = if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784)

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
                            text = "Подключаем базу каталога...",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = greenFg,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "Идёт загрузка и проверка локальной базы книг. После обновления программы это может занять несколько секунд — пожалуйста, немного подождите, переустанавливать базу не нужно.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = greenBody,
                            textAlign = TextAlign.Center,
                        )
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                            color = greenFg,
                            trackColor = greenBorder.copy(alpha = 0.35f),
                        )
                    }
                }
            }
        } else if (stats.dbPath == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = "База книг ещё не подключена",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Скачайте базу напрямую с GitHub (с обложками или облегчённый вариант без обложек) либо выберите файл .db вручную.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (downloadState.isDownloading) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = downloadState.stageLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                LinearProgressIndicator(
                                    progress = { downloadState.progress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                val pct = (downloadState.progress * 100).toInt()
                                Text(
                                    text = "$pct% • ${formatBytes(downloadState.downloadedBytes)} / ${formatBytes(downloadState.totalBytes)} • ${formatBytes(downloadState.speedBytesPerSec)}/с",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            if (!downloadState.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = downloadState.errorMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else if (!stats.lastError.isNullOrBlank()) {
                                Text(
                                    text = stats.lastError,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            CoversQualitySelector(
                                selected = preferredCoversQuality,
                                release = downloadState.availableRelease,
                                onSelect = onPreferredCoversQualityChange,
                            )
                            Button(
                                onClick = onDownloadDatabaseWithCovers,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Скачать базу + ${preferredCoversQuality.shortTitleRu}")
                            }
                            OutlinedButton(
                                onClick = onDownloadDatabaseWithoutCovers,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Скачать только базу (без обложек)")
                            }
                            TextButton(onClick = onPickDatabase) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Выбрать файл базы (.db)")
                            }
                        }
                    }
                }
            }
        } else if (books.isEmpty() && !isSearching) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Ничего не найдено. Попробуйте другой запрос или снимите фильтры.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(books, key = { it.topicId }) { book ->
                    val effective = remember(book.topicId, book.seeders, book.leechers, liveSeederChecks[book.topicId], catalogBuiltAtMs, seederFreshnessHours) {
                        SeederFreshnessHelper.resolve(
                            bookSeeders = book.seeders,
                            bookLeechers = book.leechers,
                            catalogBuiltAtMs = catalogBuiltAtMs,
                            liveCheck = liveSeederChecks[book.topicId],
                            freshnessHours = seederFreshnessHours,
                        )
                    }
                    CatalogBookCard(
                        book = book,
                        showRegisteredAge = sortOrder == SortOrder.RECENT,
                        expandTitlesByDefault = expandTitlesByDefault,
                        effectiveSeeders = effective.seeders,
                        effectiveLeechers = if (effective.isPeersOnly) null else effective.leechers,
                        isSeedersFresh = effective.isFresh,
                        isCheckingSeeders = checkingTopicIds.contains(book.topicId),
                        homeStatus = homeTrackedMap[book.topicId]?.status,
                        onCheckSeeders = { onCheckBookSeeders(book) },
                        onClick = { onBookClick(book) },
                    )
                }
                if (books.size < totalFilteredCount) {
                    item(key = "catalog_load_more") {
                        LaunchedEffect(books.size, totalFilteredCount) {
                            if (!isSearching && !isLoadingMore) {
                                onLoadMore()
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            OutlinedButton(
                                onClick = onLoadMore,
                                enabled = !isLoadingMore && !isSearching,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                if (isLoadingMore) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Загружаю ещё...")
                                } else {
                                    Text("Показать ещё (${books.size} из $totalFilteredCount)")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogBookCard(
    book: CatalogBook,
    showRegisteredAge: Boolean = false,
    expandTitlesByDefault: Boolean = false,
    effectiveSeeders: Int,
    effectiveLeechers: Int?,
    isSeedersFresh: Boolean,
    isCheckingSeeders: Boolean,
    homeStatus: HomeBookStatus?,
    onCheckSeeders: () -> Unit,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BookCoverWithRating(
                model = book.coverModel,
                contentDescription = book.title,
                width = 70.dp,
                height = 98.dp,
                ratingTarget = remember(book.topicId, book.title, book.author) {
                    BookRatingTarget.fromCatalogBook(book)
                },
                onPassThroughClick = onClick,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .animateContentSize(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ExpandableBookTitle(
                    title = book.title,
                    titleKey = book.topicId,
                    expandByDefault = expandTitlesByDefault,
                )
                if (book.author.isNotBlank()) {
                    Text(
                        text = book.author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (book.performer.isNotBlank()) {
                    Text(
                        text = "Читает: ${book.performer}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (showRegisteredAge && book.registered.isNotBlank()) {
                    Text(
                        text = "Раздача: ${book.registered}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val metaText = buildList {
                        if (book.releaseYear.isNotBlank()) add(book.releaseYear)
                        if (book.size.isNotBlank()) add(book.size)
                        if (book.duration.isNotBlank()) add(book.duration)
                    }.joinToString(" • ")
                    Text(
                        text = metaText.ifBlank { CatalogCategoryHelper.formatDisplayName(book.category).take(24) },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    SeedersBadge(
                        seeders = effectiveSeeders,
                        leechers = effectiveLeechers,
                        isFresh = isSeedersFresh,
                        isChecking = isCheckingSeeders,
                        onClick = if (book.hasMagnet) onCheckSeeders else null,
                    )
                }
                if (homeStatus != null) {
                    val statusLabel = when (homeStatus) {
                        HomeBookStatus.SENT -> "Отправлено на сервер"
                        HomeBookStatus.READY_ON_SERVER -> "Готово на сервере"
                        HomeBookStatus.COPYING -> "Копируется с сервера"
                        HomeBookStatus.COPIED_TO_PHONE -> "Скопировано с сервера"
                    }
                    Surface(
                        color = Color(0xFFDFF5E3),
                        shape = RoundedCornerShape(6.dp),
                    ) {
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF1B5E20),
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun formatPeersCountLabel(seeders: Int, source: String): String =
    if (seeders >= 30 && !source.equals("DHT", ignoreCase = true)) "30+ пиров" else "пиров $seeders"

private fun formatPeersSourceNote(seeders: Int, source: String): String = when {
    source.equals("DHT", ignoreCase = true) -> " (DHT)"
    seeders >= 30 -> " (лимит анонса $source)"
    else -> " ($source)"
}

@Composable
private fun ClickableSearchFieldRow(
    text: String,
    textStyle: androidx.compose.ui.text.TextStyle,
    searchContentDescription: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = textStyle,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = searchContentDescription,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookDetailSheet(
    book: CatalogBook,
    liveSeeders: LiveSeedersResult?,
    savedLiveCheck: SavedSeederCheck?,
    catalogBuiltAtMs: Long,
    seederFreshnessHours: Int,
    homeTracked: HomeTrackedBook?,
    localMatch: LocalBook?,
    activeTorrent: TorrentDownloadItem? = null,
    hasWatchTarget: Boolean,
    watchHostLabel: String,
    isSendingToHome: Boolean,
    sendingError: String?,
    isFetchingFromServer: Boolean,
    smbCopyJob: SmbCopyProgress?,
    integrationMode: DownloadIntegrationMode = DownloadIntegrationMode.LEGACY_WATCH_FOLDER,
    managedServers: List<ManagedServerProfile> = emptyList(),
    activeManagedServerId: String? = null,
    managedTasksForBook: List<ManagedTorrentTaskRecord> = emptyList(),
    onDismiss: () -> Unit,
    onCheckSeeders: (CatalogBook) -> Unit,
    onStartDownload: (CatalogBook, Boolean) -> Unit,
    onResumeFullTorrent: (String) -> Unit = {},
    onUpdateTorrentChapters: (String, Set<Int>?) -> Unit = { _, _ -> },
    onEnsureTorrentManifest: (String) -> Unit = {},
    onPlayLocalBook: (LocalBook) -> Unit,
    onSendToHomeSeedbox: (CatalogBook) -> Unit,
    onFetchFromHomeServer: (CatalogBook) -> Unit,
    onDispatchManagedBook: (CatalogBook, String, Boolean) -> Unit = { _, _, _ -> },
    onRetryManagedTask: (String) -> Unit = {},
    onCopyManagedTask: (String) -> Unit = {},
    onPlayManagedTask: (String) -> Unit = {},
    onCancelCopy: (topicId: String?, jobKey: String?) -> Unit = { _, _ -> },
    onGoToPhoneLibrary: () -> Unit = {},
    onCaptureBookCoverIfMissing: (String) -> Unit = {},
    onSearchByPerformer: (String) -> Unit = {},
    onSearchByAuthor: (String) -> Unit = {},
    alertRules: List<CatalogAlertRule> = emptyList(),
    onApplyBookAlertRules: (toAdd: List<Pair<CatalogAlertRuleType, String>>, toRemoveIds: Set<String>) -> Unit = { _, _ -> },
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedManagedServerId by remember(book.topicId, activeManagedServerId, managedServers) {
        mutableStateOf(activeManagedServerId ?: managedServers.firstOrNull()?.id)
    }
    var showDuplicateLegacyConfirm by remember { mutableStateOf(false) }
    var firstChapterOnly by remember(book.topicId) { mutableStateOf(false) }
    var showFirstChapterInfo by remember { mutableStateOf(false) }
    var showEditTorrentChapters by remember { mutableStateOf(false) }
    var showBookAlertsDialog by remember { mutableStateOf(false) }
    val hasReadyManaged = managedTasksForBook.any {
        it.isDispatched && (it.status == ManagedTaskStatus.COMPLETED || it.status == ManagedTaskStatus.SEEDING)
    }
    val hasReadyLegacy = homeTracked?.status == HomeBookStatus.READY_ON_SERVER ||
        homeTracked?.status == HomeBookStatus.COPIED_TO_PHONE ||
        !homeTracked?.remotePath.isNullOrBlank()
    LaunchedEffect(book.topicId, hasReadyManaged, hasReadyLegacy, localMatch?.folderPath) {
        if (hasReadyManaged || hasReadyLegacy || localMatch != null) {
            onCaptureBookCoverIfMissing(book.topicId)
        }
    }
    val effective = remember(book.topicId, book.seeders, book.leechers, savedLiveCheck, catalogBuiltAtMs, seederFreshnessHours) {
        SeederFreshnessHelper.resolve(
            bookSeeders = book.seeders,
            bookLeechers = book.leechers,
            catalogBuiltAtMs = catalogBuiltAtMs,
            liveCheck = savedLiveCheck,
            freshnessHours = seederFreshnessHours,
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(
                    modifier = Modifier.width(104.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    com.rubooks.app.ui.components.BookCoverImage(
                        model = book.coverModel,
                        contentDescription = book.title,
                        modifier = Modifier.size(width = 104.dp, height = 148.dp),
                        cornerRadius = 12.dp,
                    )
                    val ratingsUi = LocalBookRatingsUi.current
                    if (ratingsUi.showRatings) {
                        val detailTarget = remember(book.topicId, book.title, book.author) {
                            BookRatingTarget.fromCatalogBook(book)
                        }
                        val currentRating = ratingsUi.lookup.resolve(detailTarget)?.rating ?: 0
                        InteractiveStarRatingRow(
                            rating = currentRating,
                            onSelectRating = { star ->
                                if (star == currentRating) {
                                    ratingsUi.onOpenRateDialog(detailTarget)
                                } else {
                                    ratingsUi.onSaveRating(detailTarget, star, null)
                                }
                            },
                            onLongClick = { ratingsUi.onOpenRateDialog(detailTarget) },
                            starSize = 17.dp,
                            itemPadding = 1.dp,
                            spaceBetween = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SeedersBadge(
                        seeders = effective.seeders,
                        leechers = if (effective.isPeersOnly) null else effective.leechers,
                        isFresh = effective.isFresh,
                        isChecking = liveSeeders?.isChecking == true,
                        onClick = if (book.hasMagnet) ({ onCheckSeeders(book) }) else null,
                    )
                    if (effective.timestampMs > 0L) {
                        Text(
                            text = SeederFreshnessHelper.formatShortDate(effective.timestampMs),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    if (book.author.isNotBlank()) {
                        ClickableSearchFieldRow(
                            text = book.author,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            searchContentDescription = "Найти книги этого автора",
                            onClick = { onSearchByAuthor(book.author) },
                        )
                    }
                    Text(
                        text = CatalogCategoryHelper.formatDisplayName(book.category),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (book.performer.isNotBlank()) {
                        ClickableSearchFieldRow(
                            text = "Читает: ${book.performer}",
                            textStyle = MaterialTheme.typography.bodySmall,
                            searchContentDescription = "Найти книги этого чтеца",
                            onClick = { onSearchByPerformer(book.performer) },
                        )
                    }
                    if (book.size.isNotBlank()) {
                        Text(
                            text = book.size,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // Live seeder check block
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Доступность раздачи",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val greenSeedColor = Color(0xFF43A047)
                        val redSeedColor = Color(0xFFE53935)
                        val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant
                        val infoAnnotated = buildAnnotatedString {
                            when {
                                liveSeeders != null && liveSeeders.isChecking -> {
                                    withStyle(SpanStyle(color = mutedColor)) {
                                        append("Опрос трекеров и DHT...")
                                    }
                                }
                                liveSeeders != null && liveSeeders.error != null -> {
                                    withStyle(SpanStyle(color = redSeedColor, fontWeight = FontWeight.Bold)) {
                                        append("Сидов 0")
                                    }
                                    withStyle(SpanStyle(color = mutedColor)) {
                                        append(" • ${liveSeeders.error}")
                                    }
                                }
                                liveSeeders != null && liveSeeders.isPeersOnly -> {
                                    withStyle(SpanStyle(color = mutedColor)) { append("Сейчас онлайн: ") }
                                    if (liveSeeders.seeders > 0) {
                                        withStyle(SpanStyle(color = greenSeedColor, fontWeight = FontWeight.Bold)) {
                                            append(formatPeersCountLabel(liveSeeders.seeders, liveSeeders.source))
                                        }
                                        withStyle(SpanStyle(color = mutedColor)) {
                                            append(formatPeersSourceNote(liveSeeders.seeders, liveSeeders.source))
                                        }
                                    } else {
                                        withStyle(SpanStyle(color = redSeedColor, fontWeight = FontWeight.Bold)) {
                                            append("Пиров 0")
                                        }
                                        withStyle(SpanStyle(color = mutedColor)) { append(" (${liveSeeders.source})") }
                                    }
                                }
                                liveSeeders != null -> {
                                    withStyle(SpanStyle(color = mutedColor)) { append("Сейчас онлайн: ") }
                                    if (liveSeeders.seeders > 0) {
                                        withStyle(SpanStyle(color = greenSeedColor, fontWeight = FontWeight.Bold)) {
                                            append("сидов ${liveSeeders.seeders}")
                                        }
                                    } else {
                                        withStyle(SpanStyle(color = redSeedColor, fontWeight = FontWeight.Bold)) {
                                            append("Сидов 0")
                                        }
                                    }
                                    withStyle(SpanStyle(color = mutedColor)) {
                                        append(", личей ${liveSeeders.leechers} (${liveSeeders.source})")
                                    }
                                }
                                effective.isFromLiveCheck -> {
                                    val dtStr = SeederFreshnessHelper.formatDateTime(effective.timestampMs)
                                    withStyle(SpanStyle(color = mutedColor)) {
                                        append("Проверено ($dtStr): ")
                                    }
                                    if (effective.hasError || effective.seeders == 0) {
                                        withStyle(SpanStyle(color = redSeedColor, fontWeight = FontWeight.Bold)) {
                                            append("Сидов 0")
                                        }
                                    } else if (effective.isPeersOnly) {
                                        withStyle(SpanStyle(color = greenSeedColor, fontWeight = FontWeight.Bold)) {
                                            append(formatPeersCountLabel(effective.seeders, effective.source))
                                        }
                                    } else {
                                        withStyle(SpanStyle(color = greenSeedColor, fontWeight = FontWeight.Bold)) {
                                            append("сидов ${effective.seeders}")
                                        }
                                    }
                                    if (!effective.hasError && effective.source.isNotBlank()) {
                                        val tail = if (effective.isPeersOnly) {
                                            formatPeersSourceNote(effective.seeders, effective.source)
                                        } else {
                                            ", личей ${effective.leechers} (${effective.source})"
                                        }
                                        withStyle(SpanStyle(color = mutedColor)) {
                                            append(tail)
                                        }
                                    }
                                }
                                else -> {
                                    val dtNote = if (catalogBuiltAtMs > 0L) " от ${SeederFreshnessHelper.formatShortDate(catalogBuiltAtMs)}" else ""
                                    withStyle(SpanStyle(color = mutedColor)) {
                                        append("В базе$dtNote: сидов ${effective.seeders}, личей ${effective.leechers}")
                                    }
                                }
                            }
                        }
                        Text(
                            text = infoAnnotated,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (liveSeeders?.isChecking == true) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = { onCheckSeeders(book) },
                            enabled = book.hasMagnet,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Проверить")
                        }
                    }
                }
            }

            if (localMatch != null) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val isPartialLocal = localMatch.isIncompleteTorrent ||
                        (activeTorrent != null && activeTorrent.state != com.rubooks.app.data.model.TorrentStateLabel.COMPLETED && activeTorrent.state != com.rubooks.app.data.model.TorrentStateLabel.SEEDING)
                    Button(
                        onClick = { onPlayLocalBook(localMatch) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2E7D32),
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        val totalAudio = activeTorrent?.audioFiles?.size ?: 0
                        Text(
                            if (isPartialLocal && totalAudio > localMatch.totalChapters) {
                                "Воспроизвести (${localMatch.totalChapters}/$totalAudio гл.)"
                            } else if (isPartialLocal) {
                                "Воспроизвести (скачана не полностью)"
                            } else {
                                "Воспроизвести"
                            },
                        )
                    }
                    if (activeTorrent?.isFirstChapterTrialPaused == true) {
                        val audioCount = activeTorrent.audioFiles.size
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onResumeFullTorrent(activeTorrent.infoHash)
                                    onDismiss()
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2E7D32)),
                                border = BorderStroke(1.dp, Color(0xFF2E7D32)),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (audioCount > 1) "Скачать всю книгу ($audioCount гл.)" else "Скачать всю книгу",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (audioCount > 1 || activeTorrent.isPartialSelection) {
                                IconButton(onClick = { showEditTorrentChapters = true }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Выбрать главы",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            } else if (book.hasMagnet) {
                val isDark = isSystemInDarkTheme()
                val sentGreenBg = if (isDark) Color(0xFF132E22) else Color(0xFFDFF5E3)
                val sentGreenFg = if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20)
                val sentGreenBorder = if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784)
                val activeGreenPill = Color(0xFF2E7D32)
                val errRedBg = Color(0xFFFFEBEE)
                val errRedFg = Color(0xFFB71C1C)
                val errRedBorder = Color(0xFFE57373)

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (activeTorrent?.isFirstChapterTrialPaused == true) {
                        val audioCount = activeTorrent.audioFiles.size
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    onResumeFullTorrent(activeTorrent.infoHash)
                                    onDismiss()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = activeGreenPill,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (audioCount > 1) "Скачать всю книгу ($audioCount гл.)" else "Скачать всю книгу",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (audioCount > 1 || activeTorrent.isPartialSelection) {
                                IconButton(onClick = { showEditTorrentChapters = true }) {
                                    Icon(
                                        imageVector = Icons.Rounded.Edit,
                                        contentDescription = "Выбрать главы",
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (firstChapterOnly) activeGreenPill else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (firstChapterOnly) activeGreenPill else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { firstChapterOnly = !firstChapterOnly },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = if (firstChapterOnly) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (firstChapterOnly) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "1 глава",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (firstChapterOnly) Color.White else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                    )
                                }
                            }
                            Text(
                                text = "скачать 2 главы + пауза",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (firstChapterOnly) sentGreenFg else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { firstChapterOnly = !firstChapterOnly },
                            )
                            IconButton(
                                onClick = { showFirstChapterInfo = true },
                                modifier = Modifier.size(28.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Info,
                                    contentDescription = "О режиме 1 глава",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                onStartDownload(book, firstChapterOnly)
                                onDismiss()
                            },
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (firstChapterOnly) sentGreenBg else Color.Transparent,
                                contentColor = sentGreenFg,
                            ),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (firstChapterOnly) sentGreenBorder else MaterialTheme.colorScheme.outline,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (firstChapterOnly) "Скачать 2 главы на телефон" else "Скачать на телефон")
                        }
                    }

                    when {
                        integrationMode == DownloadIntegrationMode.DISABLED_REMOTE -> Unit
                        managedServers.isNotEmpty() -> {
                            val selectedSrv = managedServers.firstOrNull { it.id == selectedManagedServerId }
                                ?: managedServers.firstOrNull()
                            val activeTask = managedTasksForBook.firstOrNull { it.serverId == selectedSrv?.id }
                                ?: managedTasksForBook.firstOrNull()
                            val isSelectedWatchFolder = selectedSrv?.dispatchMode == com.rubooks.app.data.torrents.LocationDispatchMode.WATCH_FOLDER

                            if (managedServers.size >= 2) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    managedServers.forEach { srv ->
                                        FilterChip(
                                            selected = selectedSrv?.id == srv.id,
                                            onClick = { selectedManagedServerId = srv.id },
                                            label = { Text(srv.name, maxLines = 1) },
                                        )
                                    }
                                }
                            }

                            when {
                                isSendingToHome -> {
                                    OutlinedButton(
                                        onClick = {},
                                        enabled = false,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Отправка на сервер...")
                                    }
                                }
                                isSelectedWatchFolder && selectedSrv != null && (activeTask == null || !activeTask.isDispatched) -> {
                                    val locLabel = selectedSrv.name.ifBlank { watchHostLabel }
                                    when {
                                        sendingError != null -> {
                                            OutlinedButton(
                                                onClick = { onDispatchManagedBook(book, selectedSrv.id, false) },
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    containerColor = errRedBg,
                                                    contentColor = errRedFg,
                                                ),
                                                border = BorderStroke(1.dp, errRedBorder),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Повторить (${selectedSrv.name})")
                                            }
                                            Text(sendingError, style = MaterialTheme.typography.labelSmall, color = errRedFg)
                                        }
                                        isFetchingFromServer || (smbCopyJob != null && !smbCopyJob.isFinished && smbCopyJob.errorMessage == null) || homeTracked?.status == HomeBookStatus.COPYING -> {
                                            val activeLabel = when {
                                                smbCopyJob != null && smbCopyJob.copiedBytes > 0L ->
                                                    "Копируется: ${(smbCopyJob.progress * 100).toInt()}%"
                                                smbCopyJob != null -> "Подключаюсь к $locLabel..."
                                                isFetchingFromServer -> "Поиск книги на $locLabel..."
                                                else -> "Копируется на телефон..."
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                OutlinedButton(
                                                    onClick = {},
                                                    enabled = false,
                                                    colors = ButtonDefaults.outlinedButtonColors(
                                                        containerColor = sentGreenBg,
                                                        disabledContainerColor = sentGreenBg,
                                                        disabledContentColor = sentGreenFg,
                                                    ),
                                                    border = BorderStroke(1.dp, sentGreenBorder),
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = sentGreenFg)
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(activeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                OutlinedButton(
                                                    onClick = { onCancelCopy(book.topicId, smbCopyJob?.key) },
                                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = errRedFg),
                                                    border = BorderStroke(1.dp, errRedBorder),
                                                ) {
                                                    Text("Отмена")
                                                }
                                            }
                                            if (smbCopyJob != null && smbCopyJob.errorMessage == null) {
                                                LinearProgressIndicator(progress = { smbCopyJob.progress }, modifier = Modifier.fillMaxWidth())
                                                Text(formatSmbCopyStatus(smbCopyJob), style = MaterialTheme.typography.labelSmall, color = sentGreenFg)
                                            }
                                        }
                                        homeTracked?.status == HomeBookStatus.READY_ON_SERVER -> {
                                            Button(
                                                onClick = { onFetchFromHomeServer(book) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = Color(0xFFC8E6C9),
                                                    contentColor = sentGreenFg,
                                                ),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Забрать с $locLabel")
                                            }
                                            smbCopyJob?.errorMessage?.let { copyErr ->
                                                Text(copyErr, style = MaterialTheme.typography.labelSmall, color = errRedFg)
                                            }
                                        }
                                        homeTracked != null -> {
                                            val label = when (homeTracked.status) {
                                                HomeBookStatus.SENT -> "Отправлено на $locLabel (горячая папка)"
                                                HomeBookStatus.COPYING -> "Копируется на телефон..."
                                                HomeBookStatus.COPIED_TO_PHONE -> "На телефоне"
                                                HomeBookStatus.READY_ON_SERVER -> "Забрать с $locLabel"
                                            }
                                            OutlinedButton(
                                                onClick = { onDispatchManagedBook(book, selectedSrv.id, false) },
                                                colors = ButtonDefaults.outlinedButtonColors(
                                                    containerColor = sentGreenBg,
                                                    contentColor = sentGreenFg,
                                                ),
                                                border = BorderStroke(1.dp, sentGreenBorder),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Icon(
                                                    imageVector = if (homeTracked.status == HomeBookStatus.COPIED_TO_PHONE) Icons.Rounded.CheckCircle else Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(label)
                                            }
                                        }
                                        else -> {
                                            OutlinedButton(
                                                onClick = { onDispatchManagedBook(book, selectedSrv.id, false) },
                                                colors = ButtonDefaults.outlinedButtonColors(contentColor = sentGreenFg),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("На ${selectedSrv.name} (горячая папка)")
                                            }
                                        }
                                    }
                                }
                                activeTask != null && (activeTask.status == ManagedTaskStatus.COMPLETED || activeTask.status == ManagedTaskStatus.SEEDING) && activeTask.isDispatched -> {
                                    Surface(
                                        color = sentGreenBg,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, sentGreenBorder),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = "${activeTask.status.titleRu} • ${activeTask.relativePath}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = sentGreenFg,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        )
                                    }
                                    if (selectedSrv?.smbShareUnc?.isNotBlank() == true) {
                                        val isManagedCopying = isFetchingFromServer ||
                                            (smbCopyJob != null && !smbCopyJob.isFinished && smbCopyJob.errorMessage == null)
                                        val managedCopyErr = smbCopyJob?.errorMessage ?: sendingError
                                        RemoteBookActionRow(
                                            isCopying = isManagedCopying,
                                            isCopied = smbCopyJob?.isFinished == true && smbCopyJob.errorMessage == null,
                                            onPlayRemoteBook = { onPlayManagedTask(activeTask.taskUid) },
                                            onCopyRemoteBook = { onCopyManagedTask(activeTask.taskUid) },
                                            onGoToPhone = {
                                                onDismiss()
                                                onGoToPhoneLibrary()
                                            },
                                            onCancelCopy = { onCancelCopy(book.topicId, smbCopyJob?.key) },
                                        )
                                        if (isManagedCopying) {
                                            if (smbCopyJob != null) {
                                                LinearProgressIndicator(
                                                    progress = { smbCopyJob.progress },
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                                Text(
                                                    text = formatSmbCopyStatus(smbCopyJob),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = sentGreenFg,
                                                )
                                            } else {
                                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                                Text(
                                                    text = "Подключение к SMB и подготовка файлов...",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = sentGreenFg,
                                                )
                                            }
                                        } else if (managedCopyErr != null) {
                                            Text(
                                                text = managedCopyErr,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = errRedFg,
                                            )
                                        }
                                    }
                                }
                                activeTask != null && (activeTask.status == ManagedTaskStatus.ERROR || !activeTask.isDispatched) -> {
                                    OutlinedButton(
                                        onClick = { onRetryManagedTask(activeTask.taskUid) },
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = errRedBg,
                                            contentColor = errRedFg,
                                        ),
                                        border = BorderStroke(1.dp, errRedBorder),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Повторить отправку (${selectedSrv?.name ?: "сервер"})")
                                    }
                                    activeTask.errorMessage?.let { err ->
                                        Text(err, style = MaterialTheme.typography.labelSmall, color = errRedFg)
                                    }
                                }
                                activeTask != null -> {
                                    Surface(
                                        color = sentGreenBg,
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, sentGreenBorder),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                            Text(
                                                text = "${activeTask.status.titleRu} (${(activeTask.progress * 100).toInt()}%) • ${activeTask.relativePath}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = sentGreenFg,
                                            )
                                            if (activeTask.status == ManagedTaskStatus.DOWNLOADING) {
                                                Spacer(Modifier.height(4.dp))
                                                LinearProgressIndicator(
                                                    progress = { activeTask.progress.coerceIn(0f, 1f) },
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }
                                        }
                                    }
                                }
                                selectedSrv != null -> {
                                    OutlinedButton(
                                        onClick = {
                                            if (homeTracked != null) {
                                                showDuplicateLegacyConfirm = true
                                            } else {
                                                onDispatchManagedBook(book, selectedSrv.id, false)
                                            }
                                        },
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = sentGreenFg),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("На ${selectedSrv.name} (в структуру папок)")
                                    }
                                    sendingError?.let { err ->
                                        Text(err, style = MaterialTheme.typography.labelSmall, color = errRedFg)
                                    }
                                }
                            }
                        }
                        isSendingToHome -> {
                            OutlinedButton(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                                Text("Отправка...")
                            }
                        }
                        sendingError != null -> {
                            OutlinedButton(
                                onClick = { onSendToHomeSeedbox(book) },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = errRedBg,
                                    contentColor = errRedFg,
                                ),
                                border = BorderStroke(1.dp, errRedBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Ошибка отправки (повторить)")
                            }
                            Text(
                                text = sendingError,
                                style = MaterialTheme.typography.labelSmall,
                                color = errRedFg,
                            )
                        }
                        isFetchingFromServer || (smbCopyJob != null && !smbCopyJob.isFinished && smbCopyJob.errorMessage == null) || homeTracked?.status == HomeBookStatus.COPYING -> {
                            val activeLabel = when {
                                smbCopyJob != null && smbCopyJob.copiedBytes > 0L ->
                                    "Копируется: ${(smbCopyJob.progress * 100).toInt()}%"
                                smbCopyJob != null -> "Подключаюсь к $watchHostLabel..."
                                isFetchingFromServer -> "Поиск книги на $watchHostLabel..."
                                else -> "Копируется на телефон..."
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { },
                                    enabled = false,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = sentGreenBg,
                                        disabledContainerColor = sentGreenBg,
                                        disabledContentColor = sentGreenFg,
                                    ),
                                    border = BorderStroke(1.dp, sentGreenBorder),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = sentGreenFg,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(activeLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { onCancelCopy(book.topicId, smbCopyJob?.key) },
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = errRedFg),
                                    border = BorderStroke(1.dp, errRedBorder),
                                ) {
                                    Text("Отмена")
                                }
                            }
                            if (smbCopyJob != null && smbCopyJob.errorMessage == null) {
                                LinearProgressIndicator(
                                    progress = { smbCopyJob.progress },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Text(
                                    text = formatSmbCopyStatus(smbCopyJob),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sentGreenFg,
                                )
                            }
                        }
                        homeTracked?.status == HomeBookStatus.READY_ON_SERVER -> {
                            Button(
                                onClick = { onFetchFromHomeServer(book) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFFC8E6C9),
                                    contentColor = sentGreenFg,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Забрать с $watchHostLabel")
                            }
                            smbCopyJob?.errorMessage?.let { copyErr ->
                                Text(
                                    text = copyErr,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = errRedFg,
                                )
                            }
                        }
                        homeTracked != null -> {
                            val label = when (homeTracked.status) {
                                HomeBookStatus.SENT -> "Отправлено на $watchHostLabel"
                                HomeBookStatus.COPYING -> "Копируется на телефон..."
                                HomeBookStatus.COPIED_TO_PHONE -> "На телефоне"
                                HomeBookStatus.READY_ON_SERVER -> "Забрать с $watchHostLabel"
                            }
                            OutlinedButton(
                                onClick = { onSendToHomeSeedbox(book) },
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = sentGreenBg,
                                    contentColor = sentGreenFg,
                                ),
                                border = BorderStroke(1.dp, sentGreenBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    imageVector = if (homeTracked.status == HomeBookStatus.COPIED_TO_PHONE) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        Icons.Rounded.Check
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(label)
                            }
                        }
                        else -> if (hasWatchTarget) {
                            OutlinedButton(
                                onClick = { onSendToHomeSeedbox(book) },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = sentGreenFg),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("На $watchHostLabel")
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "Для этой книги ещё не собрана magnet-ссылка (идёт наполнение базы парсером).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            val techFacts = buildList {
                if (book.releaseYear.isNotBlank()) add("Год: ${book.releaseYear}")
                if (book.registered.isNotBlank()) add("Раздача: ${book.registered}")
                if (book.series.isNotBlank()) add("Цикл: ${book.series}")
                if (book.genres.isNotBlank()) add("Жанр: ${book.genres}")
                if (book.duration.isNotBlank()) add("Длительность: ${book.duration}")
                if (book.bitrate.isNotBlank()) add("Битрейт: ${book.bitrate}")
                if (book.audioCodec.isNotBlank()) add("Кодек: ${book.audioCodec}")
            }
            val topicUrl = book.topicPageUrl
            val cleanCategory = remember(book.category) { CatalogCategoryHelper.formatDisplayName(book.category) }
            val hasTrackableMeta = book.author.isNotBlank() || book.performer.isNotBlank() || cleanCategory.isNotBlank()
            val isBookTrackedByAlert = remember(alertRules, book.author, book.performer, book.category, book.genres) {
                CatalogAlertMatcher.findMatchingRuleLabel(
                    rules = alertRules,
                    author = book.author,
                    performer = book.performer,
                    category = book.category,
                    genres = book.genres,
                ) != null
            }
            if (techFacts.isNotEmpty() || topicUrl != null || hasTrackableMeta) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        techFacts.forEach { line ->
                            Text(text = line, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (hasTrackableMeta) {
                        IconButton(
                            onClick = { showBookAlertsDialog = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (isBookTrackedByAlert) {
                                    Icons.Rounded.NotificationsActive
                                } else {
                                    Icons.Rounded.NotificationsNone
                                },
                                contentDescription = "Оповещения о новинках",
                                tint = if (isBookTrackedByAlert) {
                                    Color(0xFF66BB6A)
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }
                if (topicUrl != null) {
                    val uriHandler = LocalUriHandler.current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { runCatching { uriHandler.openUri(topicUrl) } }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = buildAnnotatedString {
                                append("Ссылка на раздачу: ")
                                withStyle(
                                    SpanStyle(
                                        color = MaterialTheme.colorScheme.primary,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                ) {
                                    append(topicUrl)
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Открыть раздачу в браузере",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            if (book.description.isNotBlank()) {
                HorizontalDivider()
                Text(
                    text = "Описание",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                com.rubooks.app.ui.components.FormattedDescriptionText(
                    rawText = book.description,
                )
            }
        }
    }

    if (showBookAlertsDialog) {
        val cleanCategory = remember(book.category) { CatalogCategoryHelper.formatDisplayName(book.category) }
        val options = remember(book.author, book.performer, cleanCategory) {
            buildList {
                if (book.author.isNotBlank()) add(CatalogAlertRuleType.AUTHOR to book.author.trim())
                if (book.performer.isNotBlank()) add(CatalogAlertRuleType.PERFORMER to book.performer.trim())
                if (cleanCategory.isNotBlank()) add(CatalogAlertRuleType.GENRE to cleanCategory.trim())
            }
        }
        val initialChecked = remember(options, alertRules) {
            options.associateWith { (type, value) ->
                alertRules.any { it.enabled && CatalogAlertMatcher.ruleMatchesExactValue(it, type, value) }
            }
        }
        var checkedMap by remember(initialChecked) { mutableStateOf(initialChecked) }

        AlertDialog(
            onDismissRequest = { showBookAlertsDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth(0.90f),
            title = { Text("Оповещения о новинках") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Выберите, кого отслеживать при обновлениях каталога. Когда появятся новые книги — в шапке Каталога загорится зелёная иконка.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    options.forEach { opt ->
                        val (type, value) = opt
                        val isChecked = checkedMap[opt] == true
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { checkedMap = checkedMap + (opt to !isChecked) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { checkedMap = checkedMap + (opt to it) },
                            )
                            Spacer(Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = type.labelRu,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val toAdd = mutableListOf<Pair<CatalogAlertRuleType, String>>()
                        val toRemove = mutableSetOf<String>()
                        options.forEach { opt ->
                            val (type, value) = opt
                            val want = checkedMap[opt] == true
                            val existing = alertRules.filter { CatalogAlertMatcher.ruleMatchesExactValue(it, type, value) }
                            if (want && existing.none { it.enabled }) {
                                toAdd += opt
                            } else if (!want && existing.isNotEmpty()) {
                                existing.forEach { toRemove += it.id }
                            }
                        }
                        onApplyBookAlertRules(toAdd, toRemove)
                        showBookAlertsDialog = false
                    },
                ) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBookAlertsDialog = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showDuplicateLegacyConfirm) {
        val targetSrv = managedServers.firstOrNull { it.id == selectedManagedServerId } ?: managedServers.firstOrNull()
        AlertDialog(
            onDismissRequest = { showDuplicateLegacyConfirm = false },
            title = { Text("Книга уже отправлялась") },
            text = { Text("Эта книга ранее отправлялась через старую систему Watch Folder. Отправить её также на сервер «${targetSrv?.name ?: "торрент-сервер"}»?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDuplicateLegacyConfirm = false
                        targetSrv?.id?.let { onDispatchManagedBook(book, it, true) }
                    },
                ) {
                    Text("Отправить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDuplicateLegacyConfirm = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showFirstChapterInfo) {
        AlertDialog(
            onDismissRequest = { showFirstChapterInfo = false },
            title = { Text("Режим «1 глава»") },
            text = {
                Text(
                    "Для оценки качества аудиокниги можно скачать первые 2 главы (1-я часто бывает коротким вступлением) и запустить на воспроизведение. " +
                        "После завершения 2 глав торрент встанет на паузу. Если устраивает качество — можно выбрать следующие главы или скачать всю книгу.",
                )
            },
            confirmButton = {
                TextButton(onClick = { showFirstChapterInfo = false }) {
                    Text("Понятно")
                }
            },
        )
    }

    if (showEditTorrentChapters && activeTorrent != null && activeTorrent.audioFiles.isNotEmpty()) {
        LaunchedEffect(activeTorrent.infoHash, activeTorrent.audioFiles.size) {
            if (activeTorrent.audioFiles.size <= 1) {
                onEnsureTorrentManifest(activeTorrent.infoHash)
            }
        }
        com.rubooks.app.ui.components.TorrentChapterPickerDialog(
            item = activeTorrent,
            onConfirmSelection = { selectedIndices ->
                onUpdateTorrentChapters(activeTorrent.infoHash, selectedIndices)
                showEditTorrentChapters = false
                onDismiss()
            },
            onDismiss = { showEditTorrentChapters = false },
        )
    }
}

private data class CategoryDialogEntry(
    val rawValue: String,
    val displayLabel: String,
    val isVisible: Boolean,
)

@Composable
private fun CategoryPickerDialog(
    categories: List<String>,
    selectedCategory: String?,
    hiddenCategories: Set<String>,
    onSelectCategory: (String?) -> Unit,
    onToggleCategoryVisibility: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var isEditMode by remember { mutableStateOf(false) }
    val totalCount = categories.size
    val visibleCount = remember(categories, hiddenCategories) {
        categories.count { it !in hiddenCategories }
    }
    val displayedEntries = remember(categories, hiddenCategories, isEditMode) {
        categories.mapNotNull { raw ->
            val isVisible = raw !in hiddenCategories
            if (isEditMode || isVisible) {
                CategoryDialogEntry(
                    rawValue = raw,
                    displayLabel = CatalogCategoryHelper.formatDisplayName(raw),
                    isVisible = isVisible,
                )
            } else {
                null
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                )
                .systemBarsPadding()
                .padding(vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.81f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
                shape = RoundedCornerShape(13.dp),
                color = Color(0xFF242424),
                contentColor = Color(0xFFE2E2E2),
                tonalElevation = 0.dp,
                shadowElevation = 6.dp,
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    item(key = "__all__") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            val headerBg = if (selectedCategory == null && !isEditMode) {
                                Color(0xFF343434)
                            } else {
                                Color.Transparent
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(headerBg)
                                    .clickable {
                                        if (isEditMode) {
                                            isEditMode = false
                                        } else {
                                            onSelectCategory(null)
                                        }
                                    }
                                    .padding(start = 18.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = buildAnnotatedString {
                                        append("Все жанры $visibleCount ")
                                        withStyle(SpanStyle(color = Color(0xFFA0A0A0))) {
                                            append("($totalCount)")
                                        }
                                    },
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = Color(0xFFE2E2E2),
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 4.dp),
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (isEditMode) Color(0xFF343434) else Color.Transparent)
                                        .clickable { isEditMode = !isEditMode }
                                        .padding(8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = if (isEditMode) Icons.Rounded.Check else Icons.Rounded.Edit,
                                        contentDescription = if (isEditMode) "Готово" else "Редактировать список жанров",
                                        tint = if (isEditMode) Color(0xFFE2E2E2) else Color(0xFFA0A0A0),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            if (displayedEntries.isNotEmpty()) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = Color(0xFF414141),
                                )
                            }
                        }
                    }

                    items(
                        count = displayedEntries.size,
                        key = { idx -> displayedEntries[idx].rawValue },
                    ) { index ->
                        val entry = displayedEntries[index]
                        val isSelected = !isEditMode && entry.rawValue == selectedCategory
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (isSelected) Color(0xFF343434) else Color.Transparent)
                                    .clickable {
                                        if (isEditMode) {
                                            onToggleCategoryVisibility(entry.rawValue)
                                        } else {
                                            onSelectCategory(entry.rawValue)
                                        }
                                    }
                                    .padding(
                                        start = 18.dp,
                                        end = if (isEditMode) 8.dp else 18.dp,
                                        top = 11.dp,
                                        bottom = 11.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = entry.displayLabel,
                                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                    color = if (isEditMode && !entry.isVisible) Color(0xFFA0A0A0) else Color(0xFFE2E2E2),
                                    textAlign = TextAlign.Start,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isEditMode) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Checkbox(
                                        checked = entry.isVisible,
                                        onCheckedChange = { onToggleCategoryVisibility(entry.rawValue) },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = Color(0xFF343434),
                                            uncheckedColor = Color(0xFFA0A0A0),
                                            checkmarkColor = Color(0xFFE2E2E2),
                                        ),
                                    )
                                }
                            }
                            if (index < displayedEntries.lastIndex) {
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = Color(0xFF414141),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
