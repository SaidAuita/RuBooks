package com.rubooks.app.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lan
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
import androidx.compose.material3.FilledTonalButton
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
import com.rubooks.app.data.settings.RemoteLibraryDraft
import com.rubooks.app.data.settings.RemoteLibraryVerificationState
import com.rubooks.app.data.settings.ServerDraft
import com.rubooks.app.data.settings.ServerVerificationState
import com.rubooks.app.data.settings.WatchExportFormat

@Composable
fun ServerEditorScreen(
    draft: ServerDraft,
    verification: ServerVerificationState,
    isExisting: Boolean,
    onDraftChange: (ServerDraft) -> Unit,
    onTestConnection: () -> Unit,
    onTestInbox: () -> Unit,
    onTestCompleted: () -> Unit,
    onClearInboxVerification: () -> Unit,
    onClearCompletedVerification: () -> Unit,
    onClearAllVerification: () -> Unit,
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
                    onTestInbox = onTestInbox,
                    onTestCompleted = onTestCompleted,
                    onClearInboxVerification = onClearInboxVerification,
                    onClearCompletedVerification = onClearCompletedVerification,
                    onClearAllVerification = onClearAllVerification,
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
    onTestInbox: () -> Unit = {},
    onTestCompleted: () -> Unit = {},
    onClearInboxVerification: () -> Unit = {},
    onClearCompletedVerification: () -> Unit = {},
    onClearAllVerification: () -> Unit = {},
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

        // 2. Папки сервера (полные SMB-пути)
        EditorGroupCard(
            icon = Icons.Rounded.Folder,
            title = "Папки сервера (полные SMB-пути)",
        ) {
            OutlinedTextField(
                value = draft.inboxPath,
                onValueChange = { input ->
                    onDraftChange(draft.copy(inboxPath = input))
                    onClearInboxVerification()
                },
                label = { Text("Папка для .torrent / .magnet") },
                placeholder = { Text("\\\\192.168.1.30\\torrent\\.torrent_inbox") },
                singleLine = true,
                isError = draft.inboxPath.isNotBlank() && !draft.isInboxSyntaxValid,
                supportingText = if (draft.inboxPath.isNotBlank() && !draft.isInboxSyntaxValid) {
                    { Text("Укажите полный путь вида \\\\сервер\\общая_папка") }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft.completedPath,
                    onValueChange = { input ->
                        onDraftChange(draft.copy(completedPath = input))
                        onClearCompletedVerification()
                    },
                    label = { Text("Папка готовых книг") },
                    placeholder = { Text("\\\\192.168.1.30\\torrent_done") },
                    singleLine = true,
                    isError = draft.completedPath.isNotBlank() && !draft.isCompletedSyntaxValid,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                )
                FilledTonalButton(
                    onClick = {
                        val src = draft.inboxPath.trim()
                        if (src.isNotEmpty()) {
                            onDraftChange(draft.copy(completedPath = src))
                            onClearCompletedVerification()
                        }
                    },
                    enabled = draft.inboxPath.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.height(54.dp),
                ) {
                    Text(
                        text = ">",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            if (draft.completedPath.isNotBlank() && !draft.isCompletedSyntaxValid) {
                Text(
                    text = "Укажите полный путь вида \\\\сервер\\общая_папка",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Text(
                    text = "Указывайте полный путь для обеих папок (они не обязаны быть в одной шаре). Кнопка «>» копирует путь из поля для торрентов — останется поправить конец.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 3. Доступ (SMB) и проверка обоих путей
        EditorGroupCard(
            icon = Icons.Rounded.Dns,
            title = "Доступ и проверка (SMB)",
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onDraftChange(draft.copy(anonymous = !draft.anonymous))
                        onClearAllVerification()
                    },
            ) {
                Checkbox(
                    checked = draft.anonymous,
                    onCheckedChange = {
                        onDraftChange(draft.copy(anonymous = it))
                        onClearAllVerification()
                    },
                )
                Text(
                    text = "Гостевой вход (без логина и пароля)",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!draft.anonymous) {
                OutlinedTextField(
                    value = draft.username,
                    onValueChange = {
                        onDraftChange(draft.copy(username = it))
                        onClearAllVerification()
                    },
                    label = { Text("Пользователь") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                OutlinedTextField(
                    value = draft.password,
                    onValueChange = {
                        onDraftChange(draft.copy(password = it))
                        onClearAllVerification()
                    },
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
                    onValueChange = {
                        onDraftChange(draft.copy(domain = it))
                        onClearAllVerification()
                    },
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

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onTestInbox,
                    enabled = draft.parsedInbox() != null && !verification.isTesting,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    if (verification.isTestingInbox) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Тест .torrent", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onTestCompleted,
                    enabled = draft.completedPath.isNotBlank() && !verification.isTesting,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    if (verification.isTestingCompleted) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Тест готовых", maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = onTestConnection,
                enabled = draft.parsedInbox() != null && !verification.isTesting,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                if (verification.isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Проверяю пути...")
                } else {
                    Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Проверить оба пути")
                }
            }

            VerificationStatusBanner(
                verification = verification,
                hasCompletedPath = draft.completedPath.isNotBlank(),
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
private fun VerificationStatusBanner(
    verification: ServerVerificationState,
    hasCompletedPath: Boolean,
) {
    if (verification.inboxMessage.isNullOrBlank() && verification.completedMessage.isNullOrBlank()) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!verification.inboxMessage.isNullOrBlank()) {
            SinglePathVerificationCard(
                label = "Папка для .torrent / .magnet",
                ok = verification.inboxOk,
                isTesting = verification.isTestingInbox,
                message = verification.inboxMessage,
            )
        }
        if (!verification.completedMessage.isNullOrBlank()) {
            SinglePathVerificationCard(
                label = "Папка готовых книг",
                ok = verification.completedOk,
                isTesting = verification.isTestingCompleted,
                message = verification.completedMessage,
            )
        } else if (verification.inboxOk == true && !hasCompletedPath) {
            Text(
                text = "Папка готовых книг не указана (проверка пропущена)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SinglePathVerificationCard(
    label: String,
    ok: Boolean?,
    isTesting: Boolean,
    message: String,
) {
    val isDark = isSystemInDarkTheme()
    val bg = when (ok) {
        true -> if (isDark) Color(0xFF143120) else Color(0xFFE8F5E9)
        false -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        null -> MaterialTheme.colorScheme.surface
    }
    val fg = when (ok) {
        true -> if (isDark) Color(0xFFA5D6A7) else Color(0xFF1B5E20)
        false -> MaterialTheme.colorScheme.onErrorContainer
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val iconTint = when (ok) {
        true -> if (isDark) Color(0xFF66BB6A) else Color(0xFF2E7D32)
        false -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(
            width = 1.dp,
            color = when (ok) {
                true -> if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784)
                false -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                null -> MaterialTheme.colorScheme.outlineVariant
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isTesting) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(16.dp),
                    strokeWidth = 2.dp,
                )
            } else if (ok != null) {
                Icon(
                    imageVector = if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = fg,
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

@Composable
fun RemoteLibraryEditorScreen(
    draft: RemoteLibraryDraft,
    verification: RemoteLibraryVerificationState,
    isExisting: Boolean,
    onDraftChange: (RemoteLibraryDraft) -> Unit,
    onTestConnection: () -> Unit,
    onClearVerification: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    var showAdvanced by remember(draft.domain) { mutableStateOf(draft.domain.isNotBlank()) }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                EditorGroupCard(icon = Icons.Rounded.Lan, title = "Сетевая библиотека (полка)") {
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { onDraftChange(draft.copy(name = it)) },
                        label = { Text("Название вкладки") },
                        placeholder = { Text("Например: Архив, NAS, Классика") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Показывать в «Моих книгах»",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "Отключите, если сервер временно недоступен — настройки и кэш сохранятся",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = draft.enabled,
                            onCheckedChange = { onDraftChange(draft.copy(enabled = it)) },
                        )
                    }
                }
            }

            item {
                EditorGroupCard(icon = Icons.Rounded.Folder, title = "Папка с аудиокнигами (SMB)") {
                    OutlinedTextField(
                        value = draft.uncPath,
                        onValueChange = {
                            onClearVerification()
                            onDraftChange(draft.copy(uncPath = it))
                        },
                        label = { Text("Полный UNC-путь к библиотеке") },
                        placeholder = { Text("\\\\192.168.1.50\\Audiobooks") },
                        isError = !draft.isUncSyntaxValid,
                        supportingText = if (!draft.isUncSyntaxValid) {
                            { Text("Укажите полный путь вида \\\\сервер\\папка") }
                        } else {
                            { Text("Можно указать корневую шару или подпапку с книгами (\\\\ip\\share\\sub). Торренты сюда не отправляются.") }
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    )
                }
            }

            item {
                EditorGroupCard(icon = Icons.Rounded.Wifi, title = "Доступ (SMB)") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onClearVerification()
                                onDraftChange(draft.copy(anonymous = !draft.anonymous))
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = draft.anonymous,
                            onCheckedChange = {
                                onClearVerification()
                                onDraftChange(draft.copy(anonymous = it))
                            },
                        )
                        Text(
                            text = "Гостевой вход (без логина и пароля)",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    if (!draft.anonymous) {
                        OutlinedTextField(
                            value = draft.username,
                            onValueChange = {
                                onClearVerification()
                                onDraftChange(draft.copy(username = it))
                            },
                            label = { Text("Пользователь") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                        )
                        OutlinedTextField(
                            value = draft.password,
                            onValueChange = {
                                onClearVerification()
                                onDraftChange(draft.copy(password = it))
                            },
                            label = { Text("Пароль") },
                            singleLine = true,
                            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = "Показать пароль",
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                        )
                    }

                    if (showAdvanced) {
                        OutlinedTextField(
                            value = draft.domain,
                            onValueChange = {
                                onClearVerification()
                                onDraftChange(draft.copy(domain = it))
                            },
                            label = { Text("Домен / Workgroup (опционально)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                        )
                    } else {
                        TextButton(onClick = { showAdvanced = true }) {
                            Text("+ Указать домен / Workgroup")
                        }
                    }

                    val previewMsg = when {
                        verification.message != null -> verification.message
                        draft.isValid -> "Проверка только чтения папки: ${draft.toSmbConfig()?.formattedUncPath()}"
                        else -> "Укажите корректный SMB-путь вида \\\\сервер\\папка"
                    }
                    SinglePathVerificationCard(
                        label = "Папка библиотеки",
                        ok = verification.isOk,
                        isTesting = verification.isTesting,
                        message = previewMsg,
                    )

                    FilledTonalButton(
                        onClick = onTestConnection,
                        enabled = !verification.isTesting && draft.isValid,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Проверить доступ к папке")
                    }
                }
            }

            if (isExisting) {
                item {
                    OutlinedButton(
                        onClick = { confirmDelete = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Удалить библиотеку")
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
                Text("Сохранить библиотеку")
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить библиотеку «${draft.name}»?") },
            text = { Text("Профиль библиотеки и сохранённый пароль будут удалены.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Отмена")
                }
            },
        )
    }
}
