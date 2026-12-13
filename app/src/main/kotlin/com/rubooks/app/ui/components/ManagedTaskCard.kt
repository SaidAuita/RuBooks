package com.rubooks.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.SmbCopyProgress
import com.rubooks.app.data.torrents.ManagedTaskStatus

@Suppress("UNUSED_PARAMETER")
@Composable
fun ManagedTaskCard(
    task: ManagedTorrentTaskRecord,
    serverName: String,
    hasSmbShare: Boolean,
    isActiveServer: Boolean = true,
    isCopiedOnPhone: Boolean = false,
    smbCopyJob: SmbCopyProgress? = null,
    isPreparingCopy: Boolean = false,
    expandTitlesByDefault: Boolean = false,
    listenProgressFraction: Float = 0f,
    onRetry: () -> Unit,
    onPause: () -> Unit = {},
    onResume: () -> Unit = {},
    onPlaySmb: () -> Unit,
    onCopyToPhone: () -> Unit,
    onCancelCopy: () -> Unit = {},
    onGoToPhone: () -> Unit,
    onRemoveRecord: () -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val isReady = task.status == ManagedTaskStatus.COMPLETED || task.status == ManagedTaskStatus.SEEDING
    val highlightReadyGreen = isReady && isActiveServer
    val isError = task.status == ManagedTaskStatus.ERROR

    val bg = when {
        highlightReadyGreen -> if (isDark) Color(0xFF13261E).copy(alpha = 0.85f) else Color(0xFFEAF7ED)
        isError -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.surface
    }
    val border = when {
        highlightReadyGreen -> BorderStroke(1.dp, if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784))
        isError -> BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f))
        else -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = bg),
        border = border,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BookCoverWithRating(
                    model = task.coverModel ?: task.coverUrl?.takeIf { it.isNotBlank() },
                    contentDescription = task.title,
                    width = 48.dp,
                    height = 68.dp,
                    ratingTarget = remember(task.topicId, task.title, task.author) {
                        BookRatingTarget.fromManagedTask(task)
                    },
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ExpandableBookTitle(
                        title = task.title,
                        titleKey = "tsm_${task.taskUid}",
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
                            if (task.author.isNotBlank()) {
                                Text(
                                    text = task.author,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val locationLabel = if (isActiveServer) serverName else "$serverName (другая локация)"
                            Text(
                                text = "$locationLabel • ${task.relativePath}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = onRemoveRecord) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Убрать из списка")
                        }
                    }
                }
            }

            val pct = (task.progress * 100).toInt()
            val statusSummary = when (task.status) {
                ManagedTaskStatus.SEEDING ->
                    "${task.status.titleRu} • ${formatBytes(task.totalBytes)} • ↑ ${formatBytes(task.uploadSpeedBps)}/с • сиды ${task.numSeeds}"
                ManagedTaskStatus.COMPLETED ->
                    "${task.status.titleRu} • ${formatBytes(task.totalBytes)}"
                ManagedTaskStatus.DOWNLOADING ->
                    "${task.status.titleRu} • $pct% • ↓ ${formatBytes(task.downloadSpeedBps)}/с • ${formatBytes(task.downloadedBytes)} / ${formatBytes(task.totalBytes)}"
                ManagedTaskStatus.QUEUED ->
                    if (task.isDispatched) "В очереди на сервере ($pct%)" else "Ожидает отправки на сервер"
                ManagedTaskStatus.ERROR ->
                    task.errorMessage ?: "Ошибка задачи"
            }
            Text(
                text = statusSummary,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    isError -> MaterialTheme.colorScheme.error
                    highlightReadyGreen -> if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )

            if (task.status == ManagedTaskStatus.DOWNLOADING) {
                LinearProgressIndicator(
                    progress = { task.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (isError || !task.isDispatched) {
                OutlinedButton(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Повторить отправку")
                }
            } else if (isReady && hasSmbShare) {
                val activeCopy = isPreparingCopy ||
                    (smbCopyJob != null && !smbCopyJob.isFinished && smbCopyJob.errorMessage == null)
                val finishedCopy = isCopiedOnPhone ||
                    (smbCopyJob?.isFinished == true && smbCopyJob.errorMessage == null)
                RemoteBookActionRow(
                    isCopying = activeCopy,
                    isCopied = finishedCopy,
                    onPlayRemoteBook = onPlaySmb,
                    onCopyRemoteBook = onCopyToPhone,
                    onGoToPhone = onGoToPhone,
                    onCancelCopy = onCancelCopy,
                    listenProgressFraction = listenProgressFraction,
                )
                if (activeCopy) {
                    if (smbCopyJob != null) {
                        LinearProgressIndicator(
                            progress = { smbCopyJob.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = formatSmbCopyStatus(smbCopyJob),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "Подключение к SMB и подготовка файлов...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else if (smbCopyJob?.errorMessage != null) {
                    Text(
                        text = smbCopyJob.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }

        }
    }
}
