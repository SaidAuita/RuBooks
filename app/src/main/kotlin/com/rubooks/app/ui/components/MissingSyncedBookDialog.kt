package com.rubooks.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.rubooks.app.ui.MainViewModel

@Composable
fun MissingSyncedBookDialog(
    prompt: MainViewModel.MissingSyncedBookPrompt,
    onDismiss: () -> Unit,
    onDownloadFromChapterAndPlay: () -> Unit,
    onDownloadFullBookAndPlay: () -> Unit,
    onSendToServer: () -> Unit,
) {
    val chapterNum = prompt.record.lastChapterIndex + 1
    val posLabel = formatDurationMs(prompt.record.lastPositionMs)
    val book = prompt.catalogBook

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Книги нет на этом устройстве",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = prompt.record.title.ifBlank { book?.title.orEmpty() },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                val author = prompt.record.author.ifBlank { book?.author.orEmpty() }
                if (author.isNotBlank()) {
                    Text(
                        text = author,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "Синхронизированная позиция: Глава $chapterNum • $posLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                if (book == null || book.magnetUrl.isNullOrBlank()) {
                    Text(
                        text = "Книга не найдена на подключённом SMB-сервере и не имеет magnet-ссылки в каталоге. Скачайте её вручную или подключитесь к домашнему/рабочему серверу.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "Можно сразу докачать именно с главы $chapterNum — как только она загрузится, плеер запустится с сохранённой секунды.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onDownloadFromChapterAndPlay,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("▶ Докачать с главы $chapterNum и слушать")
                        }
                        OutlinedButton(
                            onClick = onDownloadFullBookAndPlay,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("⬇ Скачать всю книгу и слушать")
                        }
                        if (prompt.hasServerConfigured) {
                            OutlinedButton(
                                onClick = onSendToServer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("📤 Отправить на сервер")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть")
            }
        },
    )
}
