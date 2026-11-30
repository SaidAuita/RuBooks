package com.rubooks.app.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.settings.ServerDraft
import com.rubooks.app.data.settings.ServerVerificationState
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.settings.WatchExportFormat

@Composable
fun ServerEditorScreen(
    draft: ServerDraft,
    verification: ServerVerificationState,
    isExisting: Boolean,
    onDraftChange: (ServerDraft) -> Unit,
    onTestConnection: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ServerEditorForm(
                    draft = draft,
                    verification = verification,
                    showActiveSwitch = true,
                    onDraftChange = onDraftChange,
                    onTestConnection = onTestConnection,
                )
            }

            if (isExisting) {
                item {
                    OutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Удалить этот сервер")
                    }
                }
            }
        }

        Surface(
            tonalElevation = 3.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Button(
                onClick = onSave,
                enabled = draft.isValid,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(if (isExisting) "Сохранить изменения" else "Сохранить сервер")
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Удалить сервер «${draft.name}»?") },
            text = { Text("Профиль подключения и пароль будут удалены.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Отмена")
                }
            },
        )
    }
}

/**
 * Общая форма настройки SMB-сервера, переиспользуемая в Настройках и в Мастере первоначальной настройки.
 */
@Composable
fun ServerEditorForm(
    draft: ServerDraft,
    verification: ServerVerificationState,
    showActiveSwitch: Boolean,
    onDraftChange: (ServerDraft) -> Unit,
    onTestConnection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    var showDomainField by remember { mutableStateOf(draft.domain.isNotBlank()) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Основное
        EditorGroupCard(
            icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
            title = "Основное",
        ) {
            OutlinedTextField(
                value = draft.name,
                onValueChange = { onDraftChange(draft.copy(name = it)) },
                label = { Text("Название (например, Дом или Работа)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            if (showActiveSwitch) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Использовать этот сервер",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Switch(
                        checked = draft.setAsActive,
                        onCheckedChange = { onDraftChange(draft.copy(setAsActive = it)) },
                    )
                }
            }
        }

        // 2. Подключение (SMB)
        EditorGroupCard(
            icon = Icons.Rounded.Dns,
            title = "Подключение (SMB)",
        ) {
            OutlinedTextField(
                value = draft.host,
                onValueChange = { input ->
                    val trimmed = input.trim()
                    if (trimmed.startsWith("\\\\") || trimmed.startsWith("smb://", true)) {
                        val parsed = SmbWatchConfig.parsePath(trimmed)
                        if (parsed != null) {
                            onDraftChange(
                                draft.copy(
                                    host = parsed.first,
                                    share = draft.share.ifBlank { parsed.second },
                                    inboxSubPath = draft.inboxSubPath.ifBlank { parsed.third },
                                ),
                            )
                            return@OutlinedTextField
                        }
                    }
                    onDraftChange(draft.copy(host = input))
                },
                label = { Text("Адрес сервера (IP или имя в локальной сети)") },
                placeholder = { Text("192.168.1.30 или SERVER") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = draft.share,
                onValueChange = { onDraftChange(draft.copy(share = it.trim('\\', '/'))) },
                label = { Text("Общая папка (Share)") },
                placeholder = { Text("torrent или Audiobooks") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onDraftChange(draft.copy(anonymous = !draft.anonymous)) },
            ) {
                Checkbox(
                    checked = draft.anonymous,
                    onCheckedChange = { onDraftChange(draft.copy(anonymous = it)) },
                )
                Text(
                    text = "Гостевой вход (без логина и пароля)",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!draft.anonymous) {
                OutlinedTextField(
                    value = draft.username,
                    onValueChange = { onDraftChange(draft.copy(username = it)) },
                    label = { Text("Пользователь") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = draft.password,
                    onValueChange = { onDraftChange(draft.copy(password = it)) },
                    label = { Text("Пароль") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (passwordVisible) "Скрыть пароль" else "Показать пароль",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
            }
            if (showDomainField) {
                OutlinedTextField(
                    value = draft.domain,
                    onValueChange = { onDraftChange(draft.copy(domain = it)) },
                    label = { Text("Домен / Workgroup (опционально)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
            } else if (!draft.anonymous) {
                TextButton(
                    onClick = { showDomainField = true },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) {
                    Text("+ Указать домен / Workgroup", style = MaterialTheme.typography.labelMedium)
                }
            }

            OutlinedButton(
                onClick = onTestConnection,
                enabled = draft.host.isNotBlank() && draft.share.isNotBlank() && !verification.isTesting,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                if (verification.isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Проверяю...")
                } else {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Проверить соединение")
                }
            }

            VerificationStatusBanner(verification = verification)
        }

        // 3. Папки сервера
        EditorGroupCard(
            icon = Icons.Rounded.Folder,
            title = "Папки сервера",
        ) {
            OutlinedTextField(
                value = draft.inboxSubPath,
                onValueChange = { onDraftChange(draft.copy(inboxSubPath = it)) },
                label = { Text("Папка входящих раздач (подпапка в шаре)") },
                placeholder = { Text(".torrent_inbox (оставьте пустым для корня шары)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            OutlinedTextField(
                value = draft.completedPath,
                onValueChange = { onDraftChange(draft.copy(completedPath = it)) },
                label = { Text("Папка готовых книг") },
                placeholder = { Text("torrent_done/books или \\\\server\\books") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )
            Text(
                text = "Можно указать относительную шару (torrent_done/books) или полный UNC-путь.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // 4. Отслеживание
        EditorGroupCard(
            icon = Icons.Rounded.NotificationsActive,
            title = "Отслеживание",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Автоотслеживание готовых книг",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "Проверять папку готовых книг и уведомлять о завершении",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = draft.autoCheckCompleted,
                    onCheckedChange = { onDraftChange(draft.copy(autoCheckCompleted = it)) },
                )
            }
        }

        // 5. Формат раздачи
        EditorGroupCard(
            icon = Icons.Rounded.Link,
            title = "Формат раздачи",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FormatChoiceChip(
                    selected = draft.exportFormat == WatchExportFormat.TORRENT,
                    title = ".torrent",
                    subtitle = "Synology / NAS",
                    onClick = { onDraftChange(draft.copy(exportFormat = WatchExportFormat.TORRENT)) },
                    modifier = Modifier.weight(1f),
                )
                FormatChoiceChip(
                    selected = draft.exportFormat == WatchExportFormat.MAGNET,
                    title = ".magnet",
                    subtitle = "qBittorrent / Deluge",
                    onClick = { onDraftChange(draft.copy(exportFormat = WatchExportFormat.MAGNET)) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun VerificationStatusBanner(verification: ServerVerificationState) {
    if (verification.inboxMessage.isNullOrBlank() && verification.completedMessage.isNullOrBlank()) return

    val ok = verification.isOverallSuccess == true
    val bg = when (verification.isOverallSuccess) {
        true -> Color(0xFF143120)
        false -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        null -> MaterialTheme.colorScheme.surface
    }
    val fg = when (verification.isOverallSuccess) {
        true -> Color(0xFFA5D6A7)
        false -> MaterialTheme.colorScheme.onErrorContainer
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            verification.inboxMessage?.let { msg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (verification.inboxOk != null) {
                        Icon(
                            imageVector = if (verification.inboxOk) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = if (verification.inboxOk) Color(0xFF66BB6A) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = fg,
                    )
                }
            }
            verification.completedMessage?.let { msg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (verification.completedOk != null) {
                        Icon(
                            imageVector = if (verification.completedOk) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = if (verification.completedOk) Color(0xFF66BB6A) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = "Готовые книги: $msg",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (verification.completedOk == false) MaterialTheme.colorScheme.error else fg,
                    )
                }
            }
            if (ok && verification.completedMessage == null) {
                Text(
                    text = "Папка готовых книг не указана (проверка пропущена)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EditorGroupCard(
    icon: ImageVector,
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            content()
        }
    }
}

@Composable
private fun FormatChoiceChip(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RadioButton(selected = selected, onClick = null)
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
