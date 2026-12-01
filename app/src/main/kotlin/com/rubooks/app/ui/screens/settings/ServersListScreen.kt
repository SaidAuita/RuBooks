package com.rubooks.app.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.RemoteLibraryProfile
import com.rubooks.app.data.settings.ServerConnectionStatus
import com.rubooks.app.data.settings.ServerProfile
import com.rubooks.app.data.settings.WatchTargetMode

@Composable
fun ServersListScreen(
    settings: AppSettings,
    verifyingServerId: String?,
    verifyingLibraryId: String?,
    onSelectActiveServer: (String?) -> Unit,
    onVerifyServer: (String) -> Unit,
    onAddServer: () -> Unit,
    onEditServer: (String) -> Unit,
    onDuplicateServer: (String) -> Unit,
    onDeleteServer: (String) -> Unit,
    onToggleLibraryEnabled: (String, Boolean) -> Unit,
    onVerifyLibrary: (String) -> Unit,
    onAddLibrary: () -> Unit,
    onEditLibrary: (String) -> Unit,
    onDuplicateLibrary: (String) -> Unit,
    onDeleteLibrary: (String) -> Unit,
    onToggleAutoSwitch: (Boolean) -> Unit = {},
    onRunAutoSwitchNow: () -> Unit = {},
    onPickWatchFolder: () -> Unit,
    onClearWatchFolder: () -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<ServerProfile?>(null) }
    var pendingDeleteLibrary by remember { mutableStateOf<RemoteLibraryProfile?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "Торрент-серверы (для закачки)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (settings.servers.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Серверы ещё не добавлены",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Приложение работает полностью без сервера: книги можно качать напрямую на телефон. Добавьте SMB-сервер (NAS или ПК), если хотите отправлять торренты туда и стримить готовые книги по Wi-Fi.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            items(settings.servers, key = { it.id }) { profile ->
                val isActive = settings.watchTargetMode == WatchTargetMode.SMB &&
                    settings.activeServerId == profile.id
                ServerProfileCard(
                    profile = profile,
                    isActive = isActive,
                    isVerifying = verifyingServerId == profile.id,
                    onActivate = { onSelectActiveServer(profile.id) },
                    onEdit = { onEditServer(profile.id) },
                    onVerify = { onVerifyServer(profile.id) },
                    onDuplicate = { onDuplicateServer(profile.id) },
                    onDeleteRequest = { pendingDelete = profile },
                )
            }

            // Explicit phone-only / no-server toggle card
            item {
                val noServerSelected = settings.activeServerId == null &&
                    (settings.watchTargetMode != WatchTargetMode.LOCAL || settings.homeWatchFolderUri.isBlank())
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectActiveServer(null) },
                    shape = RoundedCornerShape(18.dp),
                    border = if (noServerSelected) {
                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    },
                    colors = CardDefaults.cardColors(
                        containerColor = if (noServerSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (noServerSelected) Icons.Rounded.Smartphone else Icons.Rounded.CloudOff,
                                contentDescription = null,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Без сервера (только телефон)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Отключить отправку на удалённые серверы",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (noServerSelected) Color(0xFF2E7D32) else MaterialTheme.colorScheme.surface,
                        ) {
                            Text(
                                text = if (noServerSelected) "Активен" else "Выбрать",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (noServerSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Сетевые библиотеки / Полки (только чтение)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Text(
                        text = "Сетевые библиотеки / Полки (только чтение)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Отдельные папки с уже скачанными книгами для прослушивания по Wi-Fi и копирования на телефон. Торренты сюда не отправляются.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (settings.libraryServers.isEmpty()) {
                item {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Нет добавленных полок",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Добавьте сетевой диск или папку с архивом аудиокниг, чтобы открывать её отдельной вкладкой в «Моих книгах».",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = onAddLibrary) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Добавить библиотеку")
                            }
                        }
                    }
                }
            } else {
                items(settings.libraryServers, key = { "lib_${it.id}" }) { library ->
                    LibraryProfileCard(
                        profile = library,
                        isVerifying = verifyingLibraryId == library.id,
                        onToggleEnabled = { onToggleLibraryEnabled(library.id, it) },
                        onEdit = { onEditLibrary(library.id) },
                        onVerify = { onVerifyLibrary(library.id) },
                        onDuplicate = { onDuplicateLibrary(library.id) },
                        onDeleteRequest = { pendingDeleteLibrary = library },
                    )
                }
            }

            // Автопереключение по локальной сети
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Автопереключение по сети",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "При запуске проверять доступность SMB-серверов (дом / работа) и автоматически переключать активный трекер-сервер и библиотеки",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            androidx.compose.material3.Switch(
                                checked = settings.autoSwitchServersByNetwork,
                                onCheckedChange = onToggleAutoSwitch,
                            )
                        }
                        if (settings.servers.isNotEmpty() || settings.libraryServers.isNotEmpty()) {
                            OutlinedButton(onClick = onRunAutoSwitchNow) {
                                Text("Определить сеть сейчас")
                            }
                        }
                    }
                }
            }

            // Optional local watch folder export for advanced users
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Локальная Watch-папка (альтернатива SMB)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (settings.homeWatchFolderUri.isNotBlank()) {
                                "Выбрана: ${settings.homeWatchFolderLabel.ifBlank { settings.homeWatchFolderUri }}"
                            } else {
                                "Не настроена (для локальных торрент-клиентов или Syncthing на телефоне)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onPickWatchFolder) {
                                Text("Выбрать папку")
                            }
                            if (settings.homeWatchFolderUri.isNotBlank()) {
                                TextButton(onClick = onClearWatchFolder) {
                                    Text("Очистить")
                                }
                            }
                        }
                    }
                }
            }
        }

        Surface(
            tonalElevation = 3.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onAddServer,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Сервер", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onAddLibrary,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.Lan, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Библиотека", maxLines = 1)
                }
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить сервер «${target.name}»?") },
            text = { Text("Профиль ${target.host} и его сохранённый пароль будут удалены.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteServer(target.id)
                        pendingDelete = null
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Отмена")
                }
            },
        )
    }

    pendingDeleteLibrary?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteLibrary = null },
            title = { Text("Удалить библиотеку «${target.name}»?") },
            text = { Text("Профиль ${target.formattedUnc()} и его пароль будут удалены.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteLibrary(target.id)
                        pendingDeleteLibrary = null
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteLibrary = null }) {
                    Text("Отмена")
                }
            },
        )
    }
}

@Composable
private fun ServerProfileCard(
    profile: ServerProfile,
    isActive: Boolean,
    isVerifying: Boolean,
    onActivate: () -> Unit,
    onEdit: () -> Unit,
    onVerify: () -> Unit,
    onDuplicate: () -> Unit,
    onDeleteRequest: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val activeGreen = Color(0xFF43A047)

    val icon = when {
        profile.name.contains("дом", ignoreCase = true) -> Icons.Rounded.Home
        profile.name.contains("работ", ignoreCase = true) -> Icons.Rounded.Work
        else -> Icons.Rounded.Dns
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit),
        shape = RoundedCornerShape(20.dp),
        border = if (isActive) {
            BorderStroke(1.5.dp, activeGreen)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                Color(0xFF13261E).copy(alpha = 0.85f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isActive) Color(0xFF1F4B2C) else MaterialTheme.colorScheme.surface),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isActive) Color(0xFF81C784) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${profile.host}  •  ${profile.type.title}  •  .${profile.exportFormat.ext}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isActive) activeGreen else MaterialTheme.colorScheme.surface,
                    modifier = Modifier.clickable(enabled = !isActive, onClick = onActivate),
                ) {
                    Text(
                        text = if (isActive) "Активный" else "Включить",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isActive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ServerPathPreviewRow(label = "Входящие:", value = profile.displayInboxUnc())
                ServerPathPreviewRow(label = "Готовые:", value = profile.displayCompletedUnc().ifBlank { "Не задана" })
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConnectionStatusRow(
                    status = profile.lastStatus,
                    statusMessage = profile.lastStatusMessage,
                    isVerifying = isVerifying,
                    modifier = Modifier.weight(1f),
                )

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "Действия")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        if (!isActive) {
                            DropdownMenuItem(
                                text = { Text("Сделать активным") },
                                onClick = {
                                    menuExpanded = false
                                    onActivate()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Редактировать") },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Проверить соединение") },
                            onClick = {
                                menuExpanded = false
                                onVerify()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Дублировать") },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Удалить", color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                menuExpanded = false
                                onDeleteRequest()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerPathPreviewRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(84.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LibraryProfileCard(
    profile: RemoteLibraryProfile,
    isVerifying: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onVerify: () -> Unit,
    onDuplicate: () -> Unit,
    onDeleteRequest: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val activeGreen = Color(0xFF43A047)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit),
        shape = RoundedCornerShape(20.dp),
        border = if (profile.enabled) {
            BorderStroke(1.5.dp, activeGreen)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        },
        colors = CardDefaults.cardColors(
            containerColor = if (profile.enabled) {
                Color(0xFF13261E).copy(alpha = 0.85f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            if (profile.enabled) {
                                Color(0xFF1F4B2C)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lan,
                        contentDescription = null,
                        tint = if (profile.enabled) Color(0xFF81C784) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val accessLabel = if (profile.anonymous) "гость" else profile.username.ifBlank { "SMB" }
                    Text(
                        text = "${profile.displayHost()}  •  SMB  •  $accessLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Switch(
                    checked = profile.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }

            ServerPathPreviewRow(label = "Путь SMB:", value = profile.formattedUnc())

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ConnectionStatusRow(
                    status = profile.lastStatus,
                    statusMessage = profile.lastStatusMessage,
                    isVerifying = isVerifying,
                    modifier = Modifier.weight(1f),
                )

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "Действия")
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("Редактировать") },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Проверить доступ") },
                            onClick = {
                                menuExpanded = false
                                onVerify()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Дублировать") },
                            onClick = {
                                menuExpanded = false
                                onDuplicate()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Удалить", color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                menuExpanded = false
                                onDeleteRequest()
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionStatusRow(
    status: ServerConnectionStatus,
    statusMessage: String,
    isVerifying: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isVerifying) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Проверка соединения...",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        } else {
            val (statusIcon, statusTint, statusText) = when (status) {
                ServerConnectionStatus.CONNECTED -> Triple(
                    Icons.Rounded.CheckCircle,
                    Color(0xFF66BB6A),
                    "Соединение установлено",
                )
                ServerConnectionStatus.ERROR -> Triple(
                    Icons.Rounded.ErrorOutline,
                    MaterialTheme.colorScheme.error,
                    statusMessage.lineSequence().firstOrNull().orEmpty().ifBlank { "Ошибка подключения" },
                )
                ServerConnectionStatus.UNKNOWN -> Triple(
                    null,
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    "Не проверено",
                )
            }
            if (statusIcon != null) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(9.dp)
                        .clip(CircleShape)
                        .background(statusTint.copy(alpha = 0.6f)),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = statusTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
