package com.rubooks.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.rubooks.app.data.library.BookPositionCheckpoint
import com.rubooks.app.data.library.BookProgressRecord
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.ui.screens.settings.buildDisplayPositionEntries
import com.rubooks.app.ui.components.BookCoverWithRating
import com.rubooks.app.ui.components.ExpandableBookTitle
import com.rubooks.app.ui.components.formatDurationMs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PlaybackHistorySheet(
    history: List<BookProgressRecord>,
    expandTitlesByDefault: Boolean = false,
    resolveCoverModel: (BookProgressRecord) -> Any?,
    loadCheckpoints: suspend (String) -> List<BookPositionCheckpoint> = { emptyList() },
    onDismiss: () -> Unit,
    onPlayRecord: (BookProgressRecord) -> Unit,
    onPlayRecordAtPosition: (BookProgressRecord, Int, Long) -> Unit = { rec, _, _ -> onPlayRecord(rec) },
    onDeleteRecord: (String) -> Unit,
    onClearOlderThanDays: (Int) -> Unit,
    onClearAll: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showCleanMenu by remember { mutableStateOf(false) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var checkpointsBook by remember { mutableStateOf<BookProgressRecord?>(null) }
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru-RU")) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.History,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "История (${history.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (history.isNotEmpty()) {
                    Box {
                        TextButton(onClick = { showCleanMenu = true }) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Очистить")
                        }
                        DropdownMenu(
                            expanded = showCleanMenu,
                            onDismissRequest = { showCleanMenu = false },
                        ) {
                            listOf(10, 30, 60, 90).forEach { days ->
                                DropdownMenuItem(
                                    text = { Text("Старше $days дней") },
                                    onClick = {
                                        showCleanMenu = false
                                        onClearOlderThanDays(days)
                                    },
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "Очистить всю историю",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    showCleanMenu = false
                                    showClearAllConfirm = true
                                },
                            )
                        }
                    }
                }
            }

            if (history.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "История прослушиваний пока пуста. Когда вы начнёте слушать книгу на телефоне или по Wi-Fi, она появится здесь с сохранённой позицией.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(history, key = { it.bookId }) { record ->
                        val coverModel = remember(record.bookId, record.coverPath) {
                            resolveCoverModel(record)
                                ?: record.coverPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
                        }
                        val isRemote = record.bookId.startsWith("smb:")
                        val chapterText = if (record.totalChapters > 0) {
                            "Глава ${record.lastChapterIndex + 1} из ${record.totalChapters}"
                        } else {
                            "Глава ${record.lastChapterIndex + 1}"
                        }
                        val timeText = formatDurationMs(record.lastPositionMs)
                        val updatedText = if (record.updatedAtMs > 0L) {
                            dateFmt.format(Date(record.updatedAtMs))
                        } else {
                            ""
                        }

                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(
                                    onClick = { onPlayRecord(record) },
                                    onLongClick = { checkpointsBook = record },
                                ),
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
                                    width = 54.dp,
                                    height = 54.dp,
                                    cornerRadius = 8.dp,
                                    ratingTarget = remember(record.bookId, record.title, record.author, record.updatedAtMs) {
                                        BookRatingTarget.fromProgressRecord(record, coverModel)
                                    },
                                    onPassThroughClick = { onPlayRecord(record) },
                                )

                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    ExpandableBookTitle(
                                        title = record.title.ifBlank { "Без названия" },
                                        titleKey = "history_${record.bookId}",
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
                                    val startedGreen = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)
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

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayArrow,
                                        contentDescription = "Продолжить",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    IconButton(
                                        onClick = { onDeleteRecord(record.bookId) },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Удалить из истории",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("Очистить всю историю?") },
            text = { Text("Будут удалены все сохранённые позиции прослушивания (${history.size}). Сами аудиокниги останутся на месте.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllConfirm = false
                        onClearAll()
                    },
                ) {
                    Text("Очистить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) {
                    Text("Отмена")
                }
            },
        )
    }

    checkpointsBook?.let { bookRec ->
        var cps by remember(bookRec.bookId) { mutableStateOf<List<BookPositionCheckpoint>>(emptyList()) }
        var loading by remember(bookRec.bookId) { mutableStateOf(true) }
        LaunchedEffect(bookRec.bookId, bookRec.updatedAtMs) {
            loading = true
            cps = runCatching { loadCheckpoints(bookRec.bookId) }.getOrDefault(emptyList())
            loading = false
        }
        val entries = remember(bookRec, cps) { buildDisplayPositionEntries(bookRec, cps) }
        val startedGreen = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)
        val cpDateFmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru-RU")) }

        AlertDialog(
            onDismissRequest = { checkpointsBook = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth(0.90f),
            title = {
                Text(
                    text = bookRec.title.ifBlank { "Позиции книги" },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(entries, key = { it.key }) { entry ->
                            val chText = if (entry.totalChapters > 0) {
                                "Глава ${entry.chapterIndex + 1}/${entry.totalChapters}"
                            } else {
                                "Глава ${entry.chapterIndex + 1}"
                            }
                            val dtText = if (entry.createdAtMs > 0L) cpDateFmt.format(Date(entry.createdAtMs)) else "—"
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        checkpointsBook = null
                                        onPlayRecordAtPosition(bookRec, entry.chapterIndex, entry.positionMs)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "$chText • ${formatDurationMs(entry.positionMs)}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (entry.chapterIndex > 0 || entry.positionMs > 0L) startedGreen else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = "${entry.badgeLabel} • $dtText",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    OutlinedIconButton(
                                        onClick = {
                                            checkpointsBook = null
                                            onPlayRecordAtPosition(bookRec, entry.chapterIndex, entry.positionMs)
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
            },
            confirmButton = {
                TextButton(onClick = { checkpointsBook = null }) {
                    Text("Закрыть")
                }
            },
        )
    }
}
