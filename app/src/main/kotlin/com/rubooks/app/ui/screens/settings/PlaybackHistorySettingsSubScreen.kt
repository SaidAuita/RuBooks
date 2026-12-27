package com.rubooks.app.ui.screens.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalContext
import com.rubooks.app.data.settings.HistorySyncTransport
import com.rubooks.app.data.sync.WebDavHistorySyncBackend
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import com.rubooks.app.ui.theme.isAppDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.window.DialogProperties
import com.rubooks.app.data.library.BookPositionCheckpoint
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.ui.components.BookCoverWithRating
import com.rubooks.app.ui.components.ExpandableBookTitle
import com.rubooks.app.ui.components.formatDurationMs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal data class DisplayPositionEntry(
    val key: String,
    val chapterIndex: Int,
    val positionMs: Long,
    val totalChapters: Int,
    val createdAtMs: Long,
    val badgeLabel: String,
    val isCurrent: Boolean,
)

internal fun cutoffMsForMonths(months: Int, nowMs: Long = System.currentTimeMillis()): Long {
    if (months <= 0) return 0L
    val cal = Calendar.getInstance().apply {
        timeInMillis = nowMs
        add(Calendar.MONTH, -months)
    }
    return cal.timeInMillis
}

internal fun filterHistoryByMonths(
    history: List<BookProgressRecord>,
    months: Int,
    nowMs: Long = System.currentTimeMillis(),
): List<BookProgressRecord> {
    if (months <= 0) return history
    val cutoff = cutoffMsForMonths(months, nowMs)
    return history.filter { it.updatedAtMs >= cutoff }
}

internal fun buildDisplayPositionEntries(
    record: BookProgressRecord,
    checkpoints: List<BookPositionCheckpoint>,
): List<DisplayPositionEntry> {
    val result = mutableListOf<DisplayPositionEntry>()
    result += DisplayPositionEntry(
        key = "current_${record.bookId}",
        chapterIndex = record.lastChapterIndex,
        positionMs = record.lastPositionMs,
        totalChapters = record.totalChapters,
        createdAtMs = record.updatedAtMs,
        badgeLabel = "Текущая",
        isCurrent = true,
    )
    checkpoints.forEach { cp ->
        val sameAsCurrent = cp.chapterIndex == record.lastChapterIndex &&
            kotlin.math.abs(cp.positionMs - record.lastPositionMs) < 10_000L
        if (!sameAsCurrent) {
            val label = when (cp.source) {
                "backup" -> "Бэкап"
                "manual" -> "Сохранено"
                else -> "История"
            }
            result += DisplayPositionEntry(
                key = "cp_${cp.id}",
                chapterIndex = cp.chapterIndex,
                positionMs = cp.positionMs,
                totalChapters = if (cp.totalChapters > 0) cp.totalChapters else record.totalChapters,
                createdAtMs = cp.createdAtMs,
                badgeLabel = label,
                isCurrent = false,
            )
        }
    }
    return result
}

private data class PendingHistoryCleanup(
    val isAll: Boolean = false,
    val weeks: Int = 0,
    val months: Int = 0,
) {
    val periodLabel: String
        get() = when {
            isAll -> "всю историю"
            weeks > 0 -> "историю старше $weeks нед."
            else -> "историю старше $months мес."
        }
}

@Composable
fun PlaybackHistorySettingsSubScreen(
    history: List<BookProgressRecord>,
    selectedFilterMonths: Int = 0,
    onSelectFilterMonths: (Int) -> Unit = {},
    onClearOlderThanDays: (Int) -> Unit = {},
    onClearOlderThanMonths: (Int) -> Unit = {},
    onClearAll: () -> Unit = {},
    expandTitlesByDefault: Boolean = false,
    resolveCoverModel: (BookProgressRecord) -> Any? = { null },
    loadCheckpoints: suspend (String) -> List<BookPositionCheckpoint>,
    onPlayAtPosition: (BookProgressRecord, Int, Long) -> Unit,
    historySyncEnabled: Boolean = false,
    historySyncTransport: HistorySyncTransport = HistorySyncTransport.SMB,
    historySyncPrimaryUnc: String = "",
    historySyncSecondaryUnc: String = "",
    historySyncUsername: String = "",
    historySyncAnonymous: Boolean = true,
    historySyncWebDavUrl: String = "",
    historySyncWebDavUsername: String = "",
    historySyncGoogleClientId: String = "",
    historySyncGoogleEmail: String = "",
    historySyncAutoPrefetchLatest: Boolean = false,
    onToggleHistorySyncAutoPrefetchLatest: (Boolean) -> Unit = {},
    getHistorySyncPassword: () -> String = { "" },
    getHistorySyncWebDavPassword: () -> String = { "" },
    getHistorySyncGoogleClientSecret: () -> String = { "" },
    historySyncStatus: com.rubooks.app.data.sync.HistorySyncStatus = com.rubooks.app.data.sync.HistorySyncStatus(),
    onSaveHistorySyncConfig: (enabled: Boolean, primaryUnc: String, secondaryUnc: String, username: String, password: String, anonymous: Boolean) -> Unit = { _, _, _, _, _, _ -> },
    onTestHistorySyncFolder: (primaryUnc: String, secondaryUnc: String, username: String, password: String, anonymous: Boolean, onResult: (Boolean, String) -> Unit) -> Unit = { _, _, _, _, _, _ -> },
    onSaveHistorySyncWebDavConfig: (enabled: Boolean, url: String, username: String, password: String) -> Unit = { _, _, _, _ -> },
    onTestHistorySyncWebDav: (url: String, username: String, password: String, onResult: (Boolean, String) -> Unit) -> Unit = { _, _, _, _ -> },
    onSaveHistorySyncGoogleConfig: (enabled: Boolean, clientId: String, clientSecret: String) -> Unit = { _, _, _ -> },
    onSignInHistorySyncGoogle: (clientId: String, clientSecret: String, openBrowser: (String) -> Unit, onResult: (Boolean, String) -> Unit) -> Unit = { _, _, _, _ -> },
    onSignOutHistorySyncGoogle: () -> Unit = {},
    onTestHistorySyncGoogle: (clientId: String, clientSecret: String, onResult: (Boolean, String) -> Unit) -> Unit = { _, _, _ -> },
    onSyncHistoryNow: () -> Unit = {},
) {
    var selectedBook by remember { mutableStateOf<BookProgressRecord?>(null) }
    var showCleanupPicker by remember { mutableStateOf(false) }
    var pendingConfirm by remember { mutableStateOf<PendingHistoryCleanup?>(null) }

    val isDark = isAppDarkTheme()
    val startedGreen = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru-RU")) }

    val activeBook = selectedBook
    if (activeBook != null) {
        BackHandler { selectedBook = null }
        var checkpoints by remember(activeBook.bookId) { mutableStateOf<List<BookPositionCheckpoint>>(emptyList()) }
        var isLoading by remember(activeBook.bookId) { mutableStateOf(true) }

        LaunchedEffect(activeBook.bookId, activeBook.updatedAtMs) {
            isLoading = true
            checkpoints = runCatching { loadCheckpoints(activeBook.bookId) }.getOrDefault(emptyList())
            isLoading = false
        }

        val entries = remember(activeBook, checkpoints) {
            buildDisplayPositionEntries(activeBook, checkpoints)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                TextButton(
                    onClick = { selectedBook = null },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Все книги")
                }
            }

            item {
                val coverModel = remember(activeBook.bookId, activeBook.coverPath) {
                    resolveCoverModel(activeBook)
                        ?: activeBook.coverPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
                }
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        BookCoverWithRating(
                            model = coverModel,
                            contentDescription = activeBook.title,
                            width = 56.dp,
                            height = 56.dp,
                            cornerRadius = 8.dp,
                            ratingTarget = remember(activeBook.bookId, activeBook.title, activeBook.author, activeBook.updatedAtMs) {
                                BookRatingTarget.fromProgressRecord(activeBook, coverModel)
                            },
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = activeBook.title.ifBlank { "Без названия" },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (activeBook.author.isNotBlank()) {
                                Text(
                                    text = activeBook.author,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "Сохранённых позиций: ${entries.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (isLoading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                }
            } else {
                items(entries, key = { it.key }) { entry ->
                    val chapterText = if (entry.totalChapters > 0) {
                        "Глава ${entry.chapterIndex + 1}/${entry.totalChapters}"
                    } else {
                        "Глава ${entry.chapterIndex + 1}"
                    }
                    val posText = "$chapterText • ${formatDurationMs(entry.positionMs)}"
                    val dateText = if (entry.createdAtMs > 0L) dateFmt.format(Date(entry.createdAtMs)) else "—"

                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onPlayAtPosition(activeBook, entry.chapterIndex, entry.positionMs)
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = posText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (entry.chapterIndex > 0 || entry.positionMs > 0L) startedGreen else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (entry.isCurrent) {
                                            startedGreen.copy(alpha = 0.18f)
                                        } else {
                                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                                        },
                                    ) {
                                        Text(
                                            text = entry.badgeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (entry.isCurrent) startedGreen else MaterialTheme.colorScheme.onSecondaryContainer,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = dateText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedIconButton(
                                onClick = {
                                    onPlayAtPosition(activeBook, entry.chapterIndex, entry.positionMs)
                                },
                                colors = IconButtonDefaults.outlinedIconButtonColors(contentColor = startedGreen),
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Продолжить",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val filteredHistory = remember(history, selectedFilterMonths) {
        filterHistoryByMonths(history, selectedFilterMonths)
    }

    val filterTabs = remember {
        listOf(
            1 to "1 мес.",
            3 to "3 мес.",
            6 to "6 мес.",
            0 to "Все",
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "history_sync_card") {
            HistorySyncCard(
                enabled = historySyncEnabled,
                transport = historySyncTransport,
                primaryUnc = historySyncPrimaryUnc,
                secondaryUnc = historySyncSecondaryUnc,
                username = historySyncUsername,
                anonymous = historySyncAnonymous,
                webDavUrl = historySyncWebDavUrl,
                webDavUsername = historySyncWebDavUsername,
                googleClientId = historySyncGoogleClientId,
                googleEmail = historySyncGoogleEmail,
                autoPrefetchLatest = historySyncAutoPrefetchLatest,
                onToggleAutoPrefetchLatest = onToggleHistorySyncAutoPrefetchLatest,
                getPassword = getHistorySyncPassword,
                getWebDavPassword = getHistorySyncWebDavPassword,
                getGoogleClientSecret = getHistorySyncGoogleClientSecret,
                status = historySyncStatus,
                onSaveSmb = onSaveHistorySyncConfig,
                onTestSmb = onTestHistorySyncFolder,
                onSaveWebDav = onSaveHistorySyncWebDavConfig,
                onTestWebDav = onTestHistorySyncWebDav,
                onSaveGoogle = onSaveHistorySyncGoogleConfig,
                onSignInGoogle = onSignInHistorySyncGoogle,
                onSignOutGoogle = onSignOutHistorySyncGoogle,
                onTestGoogle = onTestHistorySyncGoogle,
                onSyncNow = onSyncHistoryNow,
            )
        }
        item(key = "history_filter_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    filterTabs.forEach { (months, label) ->
                        val selected = selectedFilterMonths == months
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectFilterMonths(months) },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }
                IconButton(
                    onClick = { showCleanupPicker = true },
                    enabled = history.isNotEmpty(),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = "Стереть историю",
                        tint = if (history.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    )
                }
            }
        }

        if (filteredHistory.isEmpty()) {
            item(key = "history_empty_state") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp, horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            text = if (history.isEmpty()) {
                                "История прослушивания пока пуста"
                            } else {
                                "За последние $selectedFilterMonths мес. записей нет"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (history.isEmpty()) {
                                "Здесь будут отображаться прослушанные книги и сохранённые позиции для восстановления."
                            } else {
                                "Всего в истории книг: ${history.size}. Переключите фильтр на «Все», чтобы увидеть старые записи."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (history.isNotEmpty() && selectedFilterMonths != 0) {
                            OutlinedButton(onClick = { onSelectFilterMonths(0) }) {
                                Text("Показать все")
                            }
                        }
                    }
                }
            }
        } else {
            item(key = "history_count_caption") {
                Text(
                    text = "Показано книг: ${filteredHistory.size} из ${history.size}. Выберите книгу, чтобы открыть сохранённые позиции.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(filteredHistory, key = { it.bookId }) { record ->
                    val coverModel = remember(record.bookId, record.coverPath) {
                        resolveCoverModel(record)
                            ?: record.coverPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
                    }
                    val isRemote = record.bookId.startsWith("smb:")
                    val chapterText = if (record.totalChapters > 0) {
                        "Глава ${record.lastChapterIndex + 1}/${record.totalChapters}"
                    } else {
                        "Глава ${record.lastChapterIndex + 1}"
                    }
                    val timeText = formatDurationMs(record.lastPositionMs)
                    val updatedText = if (record.updatedAtMs > 0L) dateFmt.format(Date(record.updatedAtMs)) else ""

                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedBook = record },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BookCoverWithRating(
                                model = coverModel,
                                contentDescription = record.title,
                                width = 52.dp,
                                height = 52.dp,
                                cornerRadius = 8.dp,
                                ratingTarget = remember(record.bookId, record.title, record.author, record.updatedAtMs) {
                                    BookRatingTarget.fromProgressRecord(record, coverModel)
                                },
                                onPassThroughClick = { selectedBook = record },
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                ExpandableBookTitle(
                                    title = record.title.ifBlank { "Без названия" },
                                    titleKey = "settings_hist_${record.bookId}",
                                    expandByDefault = expandTitlesByDefault,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (record.author.isNotBlank()) {
                                    Text(
                                        text = record.author,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "$chapterText • $timeText",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = startedGreen,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isRemote) Icons.Rounded.Wifi else Icons.Rounded.PhoneAndroid,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = buildString {
                                            append(if (isRemote) "Wi-Fi" else "Телефон")
                                            if (updatedText.isNotEmpty()) {
                                                append(" • ")
                                                append(updatedText)
                                            }
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Открыть историю позиций",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
    }

    if (showCleanupPicker) {
        AlertDialog(
            onDismissRequest = { showCleanupPicker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth(0.90f),
            title = { Text("Очистить историю") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Стереть записи старше выбранного срока:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        (1..4).forEach { w ->
                            OutlinedButton(
                                onClick = {
                                    showCleanupPicker = false
                                    pendingConfirm = PendingHistoryCleanup(weeks = w)
                                },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("$w нед.", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                        }
                    }
                    val rows = listOf(1..4, 5..8, 9..12)
                    rows.forEach { range ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            range.forEach { m ->
                                OutlinedButton(
                                    onClick = {
                                        showCleanupPicker = false
                                        pendingConfirm = PendingHistoryCleanup(months = m)
                                    },
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("$m мес.", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                }
                            }
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                    OutlinedButton(
                        onClick = {
                            showCleanupPicker = false
                            pendingConfirm = PendingHistoryCleanup(isAll = true)
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Стереть всё (${history.size})")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCleanupPicker = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    pendingConfirm?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth(0.90f),
            title = {
                Text("Стереть ${target.periodLabel}?")
            },
            text = {
                Text(
                    if (target.isAll) {
                        "Это действие необратимо. Все сохранённые позиции и чекпоинты прослушивания (${history.size}) будут удалены навсегда. Сами аудиокниги останутся на месте."
                    } else if (target.weeks > 0) {
                        "Это действие необратимо. Все сохранённые позиции и чекпоинты старше ${target.weeks} нед. будут удалены навсегда. Сами аудиокниги останутся на месте."
                    } else {
                        "Это действие необратимо. Все сохранённые позиции и чекпоинты старше ${target.months} мес. будут удалены навсегда. Сами аудиокниги останутся на месте."
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingConfirm = null
                        when {
                            target.isAll -> onClearAll()
                            target.weeks > 0 -> onClearOlderThanDays(target.weeks * 7)
                            else -> onClearOlderThanMonths(target.months)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Стереть")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text("Отмена")
                }
            },
        )
    }
}

@Composable
private fun HistorySyncCard(
    enabled: Boolean,
    transport: HistorySyncTransport,
    primaryUnc: String,
    secondaryUnc: String,
    username: String,
    anonymous: Boolean,
    webDavUrl: String,
    webDavUsername: String,
    googleClientId: String,
    googleEmail: String,
    autoPrefetchLatest: Boolean,
    onToggleAutoPrefetchLatest: (Boolean) -> Unit,
    getPassword: () -> String,
    getWebDavPassword: () -> String,
    getGoogleClientSecret: () -> String,
    status: com.rubooks.app.data.sync.HistorySyncStatus,
    onSaveSmb: (Boolean, String, String, String, String, Boolean) -> Unit,
    onTestSmb: (String, String, String, String, Boolean, (Boolean, String) -> Unit) -> Unit,
    onSaveWebDav: (Boolean, String, String, String) -> Unit,
    onTestWebDav: (String, String, String, (Boolean, String) -> Unit) -> Unit,
    onSaveGoogle: (Boolean, String, String) -> Unit,
    onSignInGoogle: (String, String, (String) -> Unit, (Boolean, String) -> Unit) -> Unit,
    onSignOutGoogle: () -> Unit,
    onTestGoogle: (String, String, (Boolean, String) -> Unit) -> Unit,
    onSyncNow: () -> Unit,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var selectedTransport by remember(transport) { mutableStateOf(transport) }
    var draftEnabled by remember(enabled) { mutableStateOf(enabled) }

    // SMB
    var draftPrimary by remember(primaryUnc) { mutableStateOf(primaryUnc) }
    var draftSecondary by remember(secondaryUnc) { mutableStateOf(secondaryUnc) }
    var draftUser by remember(username) { mutableStateOf(username) }
    var draftPwd by remember(primaryUnc, username) { mutableStateOf(getPassword()) }
    var draftAnon by remember(anonymous) { mutableStateOf(anonymous) }

    // WebDAV
    var draftWebDavUrl by remember(webDavUrl) { mutableStateOf(webDavUrl) }
    var draftWebDavUser by remember(webDavUsername) { mutableStateOf(webDavUsername) }
    var draftWebDavPwd by remember(webDavUrl, webDavUsername) { mutableStateOf(getWebDavPassword()) }

    // Google Drive
    var draftGoogleClientId by remember(googleClientId) { mutableStateOf(googleClientId) }
    var draftGoogleSecret by remember(googleClientId) { mutableStateOf(getGoogleClientSecret()) }
    var isSigningInGoogle by remember { mutableStateOf(false) }

    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val isDark = isAppDarkTheme()
    val okGreen = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.forLanguageTag("ru-RU")) }

    val transportLabel = when (transport) {
        HistorySyncTransport.SMB -> "SMB"
        HistorySyncTransport.WEBDAV -> "WebDAV"
        HistorySyncTransport.GOOGLE_DRIVE -> "Google Drive"
    }
    val isConfigured = when (transport) {
        HistorySyncTransport.SMB -> primaryUnc.isNotBlank() || secondaryUnc.isNotBlank()
        HistorySyncTransport.WEBDAV -> webDavUrl.isNotBlank()
        HistorySyncTransport.GOOGLE_DRIVE -> googleClientId.isNotBlank() && googleEmail.isNotBlank()
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        tint = when {
                            status.hasUnseenRemoteUpdate -> Color(0xFFFFC107)
                            enabled -> okGreen
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (enabled) "Синхронизация ($transportLabel) • Вкл" else "Синхронизация истории (SMB / WebDAV / Google)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sub = when {
                            status.isSyncing -> "Синхронизация..."
                            !status.lastError.isNullOrBlank() -> status.lastError
                            status.lastSyncedAtMs > 0L ->
                                "${status.lastMessage ?: "Синхронизировано"} в ${timeFmt.format(Date(status.lastSyncedAtMs))}"
                            transport == HistorySyncTransport.GOOGLE_DRIVE && googleEmail.isNotBlank() -> "Google: $googleEmail"
                            transport == HistorySyncTransport.WEBDAV && webDavUrl.isNotBlank() -> webDavUrl
                            primaryUnc.isNotBlank() -> primaryUnc
                            else -> "Автообмен позициями и оценками при паузе (телефон ↔ ПК)"
                        }
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                !status.lastError.isNullOrBlank() -> MaterialTheme.colorScheme.error
                                status.lastSyncedAtMs > 0L -> okGreen
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (enabled && isConfigured) {
                    IconButton(
                        onClick = onSyncNow,
                        enabled = !status.isSyncing,
                        modifier = Modifier.size(34.dp),
                    ) {
                        if (status.isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Sync, contentDescription = "Синхронизировать сейчас", modifier = Modifier.size(19.dp))
                        }
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (expanded) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Автосинхронизация при паузе и запуске", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Сбрасывает позицию и оценки при паузе и подхватывает свежие при открытии на другом устройстве",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = draftEnabled,
                        onCheckedChange = { draftEnabled = it },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Автодокачка последней книги (по Wi-Fi)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Если на другом устройстве слушали книгу, которой здесь нет (и её нет на SMB), заранее докачает нужную и следующую главу",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = autoPrefetchLatest,
                        onCheckedChange = onToggleAutoPrefetchLatest,
                    )
                }

                // Выбор транспорта: SMB | WebDAV | Google Drive
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = selectedTransport == HistorySyncTransport.SMB,
                        onClick = { selectedTransport = HistorySyncTransport.SMB; testResult = null },
                        label = { Text("SMB (сеть)") },
                    )
                    FilterChip(
                        selected = selectedTransport == HistorySyncTransport.WEBDAV,
                        onClick = { selectedTransport = HistorySyncTransport.WEBDAV; testResult = null },
                        label = { Text("WebDAV / Яндекс") },
                    )
                    FilterChip(
                        selected = selectedTransport == HistorySyncTransport.GOOGLE_DRIVE,
                        onClick = { selectedTransport = HistorySyncTransport.GOOGLE_DRIVE; testResult = null },
                        label = { Text("Google Drive") },
                    )
                }

                when (selectedTransport) {
                    HistorySyncTransport.SMB -> {
                        OutlinedTextField(
                            value = draftPrimary,
                            onValueChange = { draftPrimary = it; testResult = null },
                            label = { Text("Основная SMB-папка (например, Работа)") },
                            placeholder = { Text("\\\\192.168.0.22\\Exchange\\_Sync") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draftSecondary,
                            onValueChange = { draftSecondary = it; testResult = null },
                            label = { Text("Резервная SMB-папка (например, Дом)") },
                            placeholder = { Text("\\\\192.168.1.4\\Exchange\\_Sync") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Без пароля / системная сессия Windows", style = MaterialTheme.typography.bodySmall)
                            Switch(
                                checked = draftAnon,
                                onCheckedChange = { draftAnon = it; testResult = null },
                            )
                        }
                        if (!draftAnon) {
                            OutlinedTextField(
                                value = draftUser,
                                onValueChange = { draftUser = it },
                                label = { Text("Логин SMB") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = draftPwd,
                                onValueChange = { draftPwd = it },
                                label = { Text("Пароль SMB") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    HistorySyncTransport.WEBDAV -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    draftWebDavUrl = WebDavHistorySyncBackend.YANDEX_DEFAULT_URL
                                    testResult = null
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("Пресет: Яндекс.Диск", style = MaterialTheme.typography.labelSmall)
                            }
                            Text(
                                "Нужен пароль приложения (id.yandex.ru/security)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedTextField(
                            value = draftWebDavUrl,
                            onValueChange = { draftWebDavUrl = it; testResult = null },
                            label = { Text("URL папки WebDAV") },
                            placeholder = { Text(WebDavHistorySyncBackend.YANDEX_DEFAULT_URL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draftWebDavUser,
                            onValueChange = { draftWebDavUser = it; testResult = null },
                            label = { Text("Логин / Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draftWebDavPwd,
                            onValueChange = { draftWebDavPwd = it; testResult = null },
                            label = { Text("Пароль приложения") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    HistorySyncTransport.GOOGLE_DRIVE -> {
                        Text(
                            text = "Синхронизация через скрытую папку appDataFolder в вашем Google Диске. Укажите OAuth Client ID (тип Desktop app в Google Cloud Console — один ключ подходит и для Windows, и для Android).",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (googleEmail.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Подключён: $googleEmail",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = okGreen,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                TextButton(onClick = { onSignOutGoogle(); testResult = null }) {
                                    Text("Выйти")
                                }
                            }
                        }
                        OutlinedTextField(
                            value = draftGoogleClientId,
                            onValueChange = { draftGoogleClientId = it; testResult = null },
                            label = { Text("Google OAuth Client ID") },
                            placeholder = { Text("123456789-xxxx.apps.googleusercontent.com") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = draftGoogleSecret,
                            onValueChange = { draftGoogleSecret = it; testResult = null },
                            label = { Text("Client Secret (для Desktop OAuth)") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                isSigningInGoogle = true
                                testResult = null
                                onSignInGoogle(
                                    draftGoogleClientId,
                                    draftGoogleSecret,
                                    { authUrl ->
                                        runCatching {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(authUrl))
                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            context.startActivity(intent)
                                        }
                                    },
                                ) { ok, msg ->
                                    isSigningInGoogle = false
                                    testResult = ok to msg
                                }
                            },
                            enabled = !isSigningInGoogle && draftGoogleClientId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (isSigningInGoogle) "Ожидание входа в браузере..."
                                else if (googleEmail.isNotBlank()) "Переподключить Google аккаунт"
                                else "Войти через Google",
                            )
                        }
                    }
                }

                testResult?.let { (ok, msg) ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ok) okGreen else MaterialTheme.colorScheme.error,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            isTesting = true
                            testResult = null
                            when (selectedTransport) {
                                HistorySyncTransport.SMB -> onTestSmb(draftPrimary, draftSecondary, draftUser, draftPwd, draftAnon) { ok, msg ->
                                    isTesting = false
                                    testResult = ok to msg
                                }
                                HistorySyncTransport.WEBDAV -> onTestWebDav(draftWebDavUrl, draftWebDavUser, draftWebDavPwd) { ok, msg ->
                                    isTesting = false
                                    testResult = ok to msg
                                }
                                HistorySyncTransport.GOOGLE_DRIVE -> onTestGoogle(draftGoogleClientId, draftGoogleSecret) { ok, msg ->
                                    isTesting = false
                                    testResult = ok to msg
                                }
                            }
                        },
                        enabled = !isTesting && when (selectedTransport) {
                            HistorySyncTransport.SMB -> draftPrimary.isNotBlank() || draftSecondary.isNotBlank()
                            HistorySyncTransport.WEBDAV -> draftWebDavUrl.isNotBlank()
                            HistorySyncTransport.GOOGLE_DRIVE -> draftGoogleClientId.isNotBlank() && googleEmail.isNotBlank()
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (isTesting) "Проверка..." else "Проверить")
                    }
                    Button(
                        onClick = {
                            when (selectedTransport) {
                                HistorySyncTransport.SMB -> onSaveSmb(draftEnabled, draftPrimary, draftSecondary, draftUser, draftPwd, draftAnon)
                                HistorySyncTransport.WEBDAV -> onSaveWebDav(draftEnabled, draftWebDavUrl, draftWebDavUser, draftWebDavPwd)
                                HistorySyncTransport.GOOGLE_DRIVE -> onSaveGoogle(draftEnabled, draftGoogleClientId, draftGoogleSecret)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Сохранить")
                    }
                }
            }
        }
    }
}
