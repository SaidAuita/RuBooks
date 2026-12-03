package com.rubooks.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rubooks.app.data.model.RemoteServerBook
import com.rubooks.app.data.torrents.BatchTorrentLinkPreviewItem
import com.rubooks.app.data.torrents.TorrentLinkCandidate
import com.rubooks.app.data.torrents.TorrentLinkMatchConfidence

data class LinkTorrentDialogState(
    val isOpen: Boolean = false,
    val remote: RemoteServerBook? = null,
    val serverName: String = "",
    val isSearching: Boolean = false,
    val candidates: List<TorrentLinkCandidate> = emptyList(),
    val isLinking: Boolean = false,
    val errorMessage: String? = null,
    val showManualSearch: Boolean = false,
    val manualQuery: String = "",
    val renameOnServerTopicIds: Set<String> = emptySet(),
)

data class BatchTorrentLinkState(
    val isOpen: Boolean = false,
    val serverName: String = "",
    val batchSize: Int = 15,
    val offset: Int = 0,
    val totalUnlinked: Int = 0,
    val isScanning: Boolean = false,
    val scannedInBatch: Int = 0,
    val totalInBatch: Int = 0,
    val currentBookName: String = "",
    val previews: List<BatchTorrentLinkPreviewItem> = emptyList(),
    val isApplying: Boolean = false,
    val appliedCount: Int = 0,
    val linkedSuccessCount: Int = 0,
    val statusMessage: String? = null,
)

@Composable
fun LinkRemoteTorrentDialog(
    state: LinkTorrentDialogState,
    onDismiss: () -> Unit,
    onLinkCandidate: (TorrentLinkCandidate) -> Unit,
    onToggleManualSearch: () -> Unit = {},
    onManualQueryChange: (String) -> Unit = {},
    onRunManualSearch: () -> Unit = {},
    onToggleRenameOnServer: (String) -> Unit = {},
) {
    if (!state.isOpen || state.remote == null) return
    val remote = state.remote

    Dialog(
        onDismissRequest = { if (!state.isLinking) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 580.dp)
                .padding(vertical = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Rounded.AllInclusive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "Привязать к раздаче (${state.serverName})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    text = remote.matchedTitle ?: remote.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatBytes(remote.totalSizeBytes)} • глав: ${remote.files.size} • ${remote.relativePath}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onToggleManualSearch,
                        enabled = !state.isLinking,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (state.showManualSearch) "Скрыть поиск" else "Уточнить книгу в каталоге",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                if (state.showManualSearch) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = state.manualQuery,
                            onValueChange = onManualQueryChange,
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = {
                                Text(
                                    text = "Автор / название (напр. Шекли или Пратчетт)",
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                if (state.manualQuery.isNotEmpty()) {
                                    IconButton(onClick = { onManualQueryChange("") }) {
                                        Icon(Icons.Rounded.Clear, contentDescription = "Очистить", modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { onRunManualSearch() }),
                        )
                        Button(
                            onClick = onRunManualSearch,
                            enabled = !state.isSearching && !state.isLinking && state.manualQuery.isNotBlank(),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            Text("Найти")
                        }
                    }
                }

                if (!state.errorMessage.isNullOrBlank()) {
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                when {
                    state.isSearching -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text(
                                text = "Сверяю размер, чтеца и файлы в торрентах каталога...",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    state.isLinking -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                            Text(
                                text = "Подключаю раздачу на ${state.serverName}...",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    state.candidates.isEmpty() -> {
                        Text(
                            text = "Подходящих раздач не найдено. Если папка названа латиницей или с ошибкой — введите русское название или автора выше и нажмите «Найти».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 400.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(state.candidates, key = { it.catalogBook.topicId }) { cand ->
                                val plan = cand.folderPlan
                                val isExact = cand.confidence == TorrentLinkMatchConfidence.EXACT
                                val renameChecked = cand.catalogBook.topicId in state.renameOnServerTopicIds
                                val isWarn = !renameChecked && plan != null && plan.needsFolderRename && !plan.supportsAutoRename
                                val borderColor = when {
                                    isExact && !isWarn -> Color(0xFF4CAF50)
                                    cand.confidence == TorrentLinkMatchConfidence.LIKELY -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.outlineVariant
                                }
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, borderColor.copy(alpha = 0.65f)),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = if (isExact) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                                contentDescription = null,
                                                tint = borderColor,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = cand.confidence.labelRu,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = borderColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = "сиды ${cand.catalogBook.seeders}",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                softWrap = false,
                                            )
                                        }
                                        Text(
                                            text = cand.catalogBook.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val meta = buildString {
                                            if (cand.catalogBook.performer.isNotBlank()) append("Чтец: ${cand.catalogBook.performer}")
                                            if (cand.catalogBook.size.isNotBlank()) {
                                                if (isNotEmpty()) append(" • ")
                                                append(cand.catalogBook.size)
                                            }
                                            if (cand.catalogBook.bitrate.isNotBlank()) {
                                                if (isNotEmpty()) append(" • ")
                                                append("${cand.catalogBook.bitrate}k")
                                            }
                                        }
                                        if (meta.isNotBlank()) {
                                            Text(
                                                text = meta,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = cand.reasonSummary,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        plan?.targetSavePath?.takeIf { it.isNotBlank() }?.let { saveDest ->
                                            Text(
                                                text = "Путь: $saveDest",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        val suggested = plan?.suggestedRenameName
                                        if (remote.isDirectory && !suggested.isNullOrBlank()) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable(enabled = !state.isLinking) {
                                                        onToggleRenameOnServer(cand.catalogBook.topicId)
                                                    },
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Checkbox(
                                                    checked = renameChecked,
                                                    onCheckedChange = { onToggleRenameOnServer(cand.catalogBook.topicId) },
                                                    enabled = !state.isLinking,
                                                )
                                                Text(
                                                    text = "Переименовать папку на сервере в «$suggested»",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                        if (isWarn) {
                                            Text(
                                                text = "На Synology имя папки («${plan.remoteLeafFolder}») не совпадает с торрентом («${plan.torrentTopFolder}») — отметьте переименование выше, чтобы подключить без перекачивания.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End,
                                        ) {
                                            Button(
                                                onClick = { onLinkCandidate(cand) },
                                                enabled = !state.isLinking && cand.structure != null && !isWarn,
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            ) {
                                                Text(
                                                    text = if (renameChecked) "Переименовать и привязать" else "Привязать",
                                                    style = MaterialTheme.typography.labelMedium,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onDismiss, enabled = !state.isLinking) {
                        Text("Закрыть")
                    }
                }
            }
        }
    }
}

@Composable
fun BatchTorrentLinkDialog(
    state: BatchTorrentLinkState,
    onDismiss: () -> Unit,
    onBatchSizeChange: (Int) -> Unit,
    onScanCurrentChunk: () -> Unit,
    onNextChunk: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onApplySelected: () -> Unit,
) {
    if (!state.isOpen) return

    val selectedCount = state.previews.count { it.selected && it.bestCandidate != null }

    Dialog(
        onDismissRequest = { if (!state.isScanning && !state.isApplying) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 600.dp)
                .padding(vertical = 24.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Rounded.AllInclusive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = "Восстановление раздач (${state.serverName})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }

                Text(
                    text = "Непривязанных книг в активной библиотеке: ${state.totalUnlinked}. Проверка идёт частями с верификацией аудиофайлов.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Порция:", style = MaterialTheme.typography.labelMedium)
                    listOf(10, 15, 25).forEach { sz ->
                        FilterChip(
                            selected = state.batchSize == sz,
                            onClick = { if (!state.isScanning && !state.isApplying) onBatchSizeChange(sz) },
                            label = { Text("$sz") },
                        )
                    }
                }

                val fromIdx = if (state.totalUnlinked == 0) 0 else (state.offset + 1).coerceAtMost(state.totalUnlinked)
                val toIdx = (state.offset + state.batchSize).coerceAtMost(state.totalUnlinked)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onScanCurrentChunk,
                        enabled = !state.isScanning && !state.isApplying && state.totalUnlinked > 0,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = if (state.previews.isEmpty()) "Проверить $fromIdx–$toIdx" else "Перепроверить $fromIdx–$toIdx",
                            maxLines = 1,
                        )
                    }
                    OutlinedButton(
                        onClick = onNextChunk,
                        enabled = !state.isScanning && !state.isApplying && toIdx < state.totalUnlinked,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text("Дальше →", maxLines = 1)
                    }
                }

                if (state.isScanning) {
                    val prog = if (state.totalInBatch > 0) {
                        (state.scannedInBatch.toFloat() / state.totalInBatch.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
                    Text(
                        text = if (state.totalInBatch > 0) {
                            "Проверка ${state.scannedInBatch}/${state.totalInBatch}: ${state.currentBookName}"
                        } else {
                            state.currentBookName
                        },
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (state.isApplying) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = "Привязано: ${state.appliedCount}...",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }

                state.statusMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (state.previews.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(state.previews, key = { it.remote.relativePath }) { item ->
                            val cand = item.bestCandidate
                            val warnSynology = cand?.folderPlan?.needsFolderRename == true && !cand.folderPlan.supportsAutoRename
                            val canSelect = cand != null && cand.structure != null && !warnSynology
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = canSelect && !state.isApplying) {
                                        onToggleSelect(item.remote.relativePath)
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Checkbox(
                                        checked = item.selected && canSelect,
                                        onCheckedChange = { if (canSelect && !state.isApplying) onToggleSelect(item.remote.relativePath) },
                                        enabled = canSelect && !state.isApplying,
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = item.remote.matchedTitle ?: item.remote.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = when {
                                                cand == null -> "Раздача не найдена"
                                                warnSynology -> "Папка не совпадает с торрентом (Synology)"
                                                else -> "${cand.confidence.labelRu} • ${cand.reasonSummary}"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (canSelect && cand.confidence == TorrentLinkMatchConfidence.EXACT) {
                                                Color(0xFF4CAF50)
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss, enabled = !state.isScanning && !state.isApplying) {
                        Text("Закрыть")
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onApplySelected,
                        enabled = !state.isScanning && !state.isApplying && selectedCount > 0,
                    ) {
                        Text("Привязать ($selectedCount)")
                    }
                }
            }
        }
    }
}
