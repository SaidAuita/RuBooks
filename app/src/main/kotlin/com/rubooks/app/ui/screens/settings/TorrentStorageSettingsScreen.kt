package com.rubooks.app.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.catalog.CatalogRawFields
import com.rubooks.app.data.library.ManagedTorrentTaskRecord
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.torrents.BookMediaType
import com.rubooks.app.data.torrents.ClientDiagnostics
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.data.torrents.EmptyValueBehavior
import com.rubooks.app.data.torrents.ManagedServerProfile
import com.rubooks.app.data.torrents.ManagedTaskStatus
import com.rubooks.app.data.torrents.MetadataResolver
import com.rubooks.app.data.torrents.MissingValuePolicyConfig
import com.rubooks.app.data.torrents.PathTemplate
import com.rubooks.app.data.torrents.PathTemplateEngine
import com.rubooks.app.data.torrents.PathVariable
import com.rubooks.app.data.torrents.ServerDiagnosticsReport
import com.rubooks.app.data.torrents.TorrentClientType
import com.rubooks.app.ui.components.ManagedTaskCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val DEMO_PREVIEW_BOOK = CatalogBook(
    topicId = "6046488",
    title = "Стругацкий Аркадий, Стругацкий Борис - НИИЧАВО 01, Понедельник начинается в субботу",
    author = "Стругацкие Аркадий и Борис",
    category = "[Аудио] Радиоспектакли и литературные чтения",
    size = "231 МБ",
    seeders = 24,
    leechers = 1,
    magnetUrl = null,
    torrentUrl = null,
    coverUrl = null,
    performer = "Актерский коллектив",
    series = "НИИЧАВО",
    genres = "Научная фантастика",
    duration = "2:40",
    bitrate = "192 kbps",
    audioCodec = "MP3",
    description = "Год выпуска : 2021 Издательство : Ардис Номер книги : 01",
    registered = "21-Май-2021",
    releaseYear = "2021",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TorrentStorageSettingsScreen(
    settings: AppSettings,
    onIntegrationModeChange: (DownloadIntegrationMode) -> Unit,
    onSaveTemplate: (PathTemplate) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onDefaultAudioTemplateChange: (String) -> Unit,
    onDefaultEbookTemplateChange: (String) -> Unit,
    onMissingPolicyChange: (MissingValuePolicyConfig) -> Unit,
    onLoadSampleBooks: suspend () -> List<CatalogBook>,
    onSearchCatalogBooks: suspend (String) -> List<CatalogBook>,
    onLoadRawFields: suspend (String) -> CatalogRawFields?,
    onGetManagedApiPassword: (String) -> String = { "" },
    onGetManagedSmbPassword: (String) -> String = { "" },
    onSaveManagedServer: (ManagedServerProfile, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onDeleteManagedServer: (String) -> Unit = {},
    onSelectActiveManagedServer: (String?) -> Unit = {},
    onTestManagedServer: suspend (ManagedServerProfile, String) -> Result<ClientDiagnostics> = { _, _ -> Result.failure(UnsupportedOperationException()) },
    managedTasks: List<ManagedTorrentTaskRecord> = emptyList(),
    isSyncingManagedTasks: Boolean = false,
    onSyncManagedTasks: () -> Unit = {},
    onRetryManagedTask: (String) -> Unit = {},
    onPauseManagedTask: (String) -> Unit = {},
    onResumeManagedTask: (String) -> Unit = {},
    onPlayManagedTask: (String) -> Unit = {},
    onCopyManagedTask: (String) -> Unit = {},
    onGoToPhoneLibrary: () -> Unit = {},
    onRemoveManagedTask: (String) -> Unit = {},
    onRunDiagnostics: suspend (ManagedServerProfile, CatalogBook) -> ServerDiagnosticsReport? = { _, _ -> null },
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }
    val subTabs = listOf(
        0 to "Общие",
        1 to "Папки",
        2 to "Серверы",
        3 to "Задачи (${managedTasks.size})",
    )

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                subTabs.forEach { (idx, title) ->
                    val selected = selectedSubTab == idx
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
                        shape = RoundedCornerShape(9.dp),
                        shadowElevation = if (selected) 1.dp else 0.dp,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedSubTab = idx },
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }

        when (selectedSubTab) {
            0 -> TorrentStorageGeneralTab(
                settings = settings,
                onIntegrationModeChange = onIntegrationModeChange,
                onOpenConstructorTab = { selectedSubTab = 1 },
            )
            1 -> PathTemplateConstructorTab(
                settings = settings,
                onSaveTemplate = onSaveTemplate,
                onDeleteTemplate = onDeleteTemplate,
                onDefaultAudioTemplateChange = onDefaultAudioTemplateChange,
                onDefaultEbookTemplateChange = onDefaultEbookTemplateChange,
                onMissingPolicyChange = onMissingPolicyChange,
                onLoadSampleBooks = onLoadSampleBooks,
                onSearchCatalogBooks = onSearchCatalogBooks,
                onLoadRawFields = onLoadRawFields,
            )
            2 -> ManagedServersTab(
                settings = settings,
                onGetManagedApiPassword = onGetManagedApiPassword,
                onGetManagedSmbPassword = onGetManagedSmbPassword,
                onSaveManagedServer = onSaveManagedServer,
                onDeleteManagedServer = onDeleteManagedServer,
                onSelectActiveManagedServer = onSelectActiveManagedServer,
                onTestManagedServer = onTestManagedServer,
                onRunDiagnostics = onRunDiagnostics,
            )
            else -> ManagedTasksAndDiagnosticsTab(
                settings = settings,
                managedTasks = managedTasks,
                isSyncing = isSyncingManagedTasks,
                onSync = onSyncManagedTasks,
                onRetry = onRetryManagedTask,
                onPause = onPauseManagedTask,
                onResume = onResumeManagedTask,
                onPlay = onPlayManagedTask,
                onCopy = onCopyManagedTask,
                onGoToPhone = onGoToPhoneLibrary,
                onRemove = onRemoveManagedTask,
                onRunDiagnostics = onRunDiagnostics,
            )
        }
    }
}

@Composable
private fun TorrentStorageGeneralTab(
    settings: AppSettings,
    onIntegrationModeChange: (DownloadIntegrationMode) -> Unit,
    onOpenConstructorTab: () -> Unit,
) {
    val audioTpl = PathTemplateEngine.findTemplate(
        settings.defaultAudioTemplateId,
        settings.pathTemplates,
        BookMediaType.AUDIOBOOK,
    )
    val ebookTpl = PathTemplateEngine.findTemplate(
        settings.defaultEbookTemplateId,
        settings.pathTemplates,
        BookMediaType.EBOOK,
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Режим удалённых загрузок",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Переключение режима мгновенно меняет способ отправки новых книг и не удаляет настройки SMB, шаблоны, файлы или активные раздачи на серверах.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DownloadIntegrationMode.entries.forEach { mode ->
                        val isSelected = settings.integrationMode == mode
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onIntegrationModeChange(mode) },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onIntegrationModeChange(mode) },
                                )
                                Spacer(Modifier.width(6.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = mode.titleRu,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                    Text(
                                        text = mode.subtitleRu,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Безопасное отключение и откат",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "• После обновления сохраняется классический режим SMB Watch Folder.\n" +
                            "• Возврат на старую систему выполняется в 1 касание без переустановки.\n" +
                            "• Настройки нового модуля хранятся изолированно от профилей Watch Folder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Активные шаблоны по типам книг",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Аудиокниги: ${audioTpl.name}\n${audioTpl.pattern}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Электронные книги: ${ebookTpl.name}\n${ebookTpl.pattern}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Своих шаблонов: ${settings.pathTemplates.size} • Пресетов: ${PathTemplateEngine.BUILTIN_PRESETS.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = onOpenConstructorTab,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Открыть конструктор каталогов")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PathTemplateConstructorTab(
    settings: AppSettings,
    onSaveTemplate: (PathTemplate) -> Unit,
    onDeleteTemplate: (String) -> Unit,
    onDefaultAudioTemplateChange: (String) -> Unit,
    onDefaultEbookTemplateChange: (String) -> Unit,
    onMissingPolicyChange: (MissingValuePolicyConfig) -> Unit,
    onLoadSampleBooks: suspend () -> List<CatalogBook>,
    onSearchCatalogBooks: suspend (String) -> List<CatalogBook>,
    onLoadRawFields: suspend (String) -> CatalogRawFields?,
    onGetManagedApiPassword: (String) -> String = { "" },
    onGetManagedSmbPassword: (String) -> String = { "" },
    onSaveManagedServer: (ManagedServerProfile, String, String, Boolean) -> Unit = { _, _, _, _ -> },
    onDeleteManagedServer: (String) -> Unit = {},
    onSelectActiveManagedServer: (String?) -> Unit = {},
    onTestManagedServer: suspend (ManagedServerProfile, String) -> Result<ClientDiagnostics> = { _, _ -> Result.failure(UnsupportedOperationException()) },
) {
    val isDark = isSystemInDarkTheme()
    val scope = rememberCoroutineScope()

    var editingTemplateId by rememberSaveable { mutableStateOf<String?>(null) }
    var templateName by rememberSaveable { mutableStateOf("Мой шаблон") }
    var patternText by rememberSaveable { mutableStateOf(PathTemplateEngine.BUILTIN_PRESETS.first().pattern) }
    var previewWindowsRoot by rememberSaveable { mutableStateOf("D:\\Media") }
    var previewSynologyRoot by rememberSaveable { mutableStateOf("library") }

    var previewBook by remember { mutableStateOf(DEMO_PREVIEW_BOOK) }
    var previewRawFields by remember { mutableStateOf<CatalogRawFields?>(null) }
    var showBookPicker by remember { mutableStateOf(false) }
    var showFallbackEditor by rememberSaveable { mutableStateOf(false) }
    var showPresetsExpanded by rememberSaveable { mutableStateOf(true) }

    // Try picking a real catalog book once on initial load if database is populated
    LaunchedEffect(Unit) {
        val samples = runCatching { onLoadSampleBooks() }.getOrDefault(emptyList())
        val realFirst = samples.firstOrNull { it.genres.isNotBlank() || it.performer.isNotBlank() } ?: samples.firstOrNull()
        if (realFirst != null) {
            previewBook = realFirst
            previewRawFields = runCatching { onLoadRawFields(realFirst.topicId) }.getOrNull()
        }
    }

    val metadata = remember(previewBook, previewRawFields, settings.missingValuePolicy.stripAuthorPrefixFromTitle) {
        MetadataResolver.resolve(
            book = previewBook,
            rawFields = previewRawFields,
            stripAuthorPrefixFromTitle = settings.missingValuePolicy.stripAuthorPrefixFromTitle,
        )
    }

    val renderResult = remember(patternText, metadata, settings.missingValuePolicy, previewWindowsRoot, previewSynologyRoot) {
        PathTemplateEngine.render(
            pattern = patternText,
            metadata = metadata,
            missingPolicy = settings.missingValuePolicy,
            windowsLibraryRoot = previewWindowsRoot,
            synologySharedFolderRoot = previewSynologyRoot,
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Visual Pattern Editor
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (editingTemplateId != null) "Редактор схемы" else "Конструктор шаблона пути",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (editingTemplateId != null) {
                            TextButton(
                                onClick = {
                                    editingTemplateId = null
                                    templateName = "Мой шаблон"
                                },
                            ) {
                                Text("Новая схема")
                            }
                        }
                    }

                    OutlinedTextField(
                        value = templateName,
                        onValueChange = { templateName = it },
                        label = { Text("Название шаблона") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )

                    OutlinedTextField(
                        value = patternText,
                        onValueChange = { patternText = it },
                        label = { Text("Шаблон пути (относительно корня библиотеки)") },
                        placeholder = { Text("AudioBooks/{genre}/{author}/{title}") },
                        trailingIcon = if (patternText.isNotEmpty()) {
                            {
                                IconButton(onClick = { patternText = "" }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "Очистить")
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    )

                    Text(
                        text = "Переменные (нажмите, чтобы добавить в шаблон):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PathVariable.entries.forEach { variable ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                modifier = Modifier.clickable {
                                    patternText = appendVariableToPattern(patternText, variable.token)
                                },
                            ) {
                                Text(
                                    text = "${variable.token} · ${variable.labelRu}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (editingTemplateId != null) {
                            Button(
                                onClick = {
                                    val saved = PathTemplate(
                                        id = editingTemplateId!!,
                                        name = templateName.trim().ifEmpty { "Пользовательский шаблон" },
                                        pattern = patternText.trim(),
                                    )
                                    onSaveTemplate(saved)
                                },
                                enabled = renderResult.isValid,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Обновить", maxLines = 1)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val saved = PathTemplate(
                                    id = "",
                                    name = templateName.trim().ifEmpty { "Мой шаблон" },
                                    pattern = patternText.trim(),
                                )
                                onSaveTemplate(saved)
                                editingTemplateId = null
                            },
                            enabled = renderResult.isValid,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (editingTemplateId != null) "Сохранить копию" else "Сохранить схему", maxLines = 1)
                        }
                    }
                }
            }
        }

        // 2. Live Preview Card with Real Book Picker
        item {
            val previewBg = if (renderResult.isValid) {
                if (isDark) Color(0xFF13261E).copy(alpha = 0.75f) else Color(0xFFEAF7ED)
            } else {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            }
            val previewBorder = if (renderResult.isValid) {
                BorderStroke(1.dp, if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784))
            } else {
                BorderStroke(1.dp, MaterialTheme.colorScheme.error)
            }

            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = previewBg),
                border = previewBorder,
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Предварительный просмотр",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        OutlinedButton(
                            onClick = { showBookPicker = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Выбрать книгу", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    Text(
                        text = "Книга: ${previewBook.title}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )

                    if (!renderResult.isValid) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            Text(
                                text = renderResult.validationError ?: "Некорректный шаблон",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Итоговый путь:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = renderResult.segments.joinToString("/\n"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                Text(
                                    text = "Windows (qBittorrent): ${renderResult.windowsFullPath}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "Synology (Download Station): ${renderResult.synologyDestination}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = previewWindowsRoot,
                                onValueChange = { previewWindowsRoot = it },
                                label = { Text("Корень Win (тест)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            )
                            OutlinedTextField(
                                value = previewSynologyRoot,
                                onValueChange = { previewSynologyRoot = it },
                                label = { Text("Шара NAS (тест)") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            )
                        }

                        if (renderResult.missingVariables.isNotEmpty()) {
                            Text(
                                text = "Отсутствуют в карточке: ${renderResult.missingVariables.joinToString { it.token }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (renderResult.usedFallbackVariables.isNotEmpty()) {
                            Text(
                                text = "Подставлено по умолчанию: ${renderResult.usedFallbackVariables.joinToString { it.token }}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        renderResult.warnings.forEach { warn ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(14.dp))
                                Text(
                                    text = warn,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    // Compact breakdown of resolved book fields
                    Text(
                        text = buildMetadataBreakdown(metadata),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 3. Built-in Presets & Custom Saved Templates
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showPresetsExpanded = !showPresetsExpanded },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Готовые пресеты и сохранённые схемы",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            imageVector = if (showPresetsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                        )
                    }

                    AnimatedVisibility(visible = showPresetsExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val allTemplates = settings.allPathTemplates
                            allTemplates.forEach { tpl ->
                                val isAudioDefault = settings.defaultAudioTemplateId == tpl.id
                                val isEbookDefault = settings.defaultEbookTemplateId == tpl.id
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        width = 1.dp,
                                        color = if (isAudioDefault || isEbookDefault) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                        },
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .clickable {
                                                editingTemplateId = if (tpl.isBuiltIn) null else tpl.id
                                                templateName = if (tpl.isBuiltIn) "${tpl.name} (копия)" else tpl.name
                                                patternText = tpl.pattern
                                            }
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = tpl.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (!tpl.isBuiltIn) {
                                                IconButton(
                                                    onClick = {
                                                        editingTemplateId = tpl.id
                                                        templateName = tpl.name
                                                        patternText = tpl.pattern
                                                    },
                                                    modifier = Modifier.size(28.dp),
                                                ) {
                                                    Icon(Icons.Rounded.Edit, contentDescription = "Редактировать", modifier = Modifier.size(16.dp))
                                                }
                                                IconButton(
                                                    onClick = {
                                                        if (editingTemplateId == tpl.id) editingTemplateId = null
                                                        onDeleteTemplate(tpl.id)
                                                    },
                                                    modifier = Modifier.size(28.dp),
                                                ) {
                                                    Icon(Icons.Rounded.Delete, contentDescription = "Удалить", modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        }
                                        Text(
                                            text = tpl.pattern,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            FilterChip(
                                                selected = isAudioDefault,
                                                onClick = { onDefaultAudioTemplateChange(tpl.id) },
                                                label = { Text(if (isAudioDefault) "✓ По умолчанию (Аудио)" else "Для аудиокниг", style = MaterialTheme.typography.labelSmall) },
                                            )
                                            FilterChip(
                                                selected = isEbookDefault,
                                                onClick = { onDefaultEbookTemplateChange(tpl.id) },
                                                label = { Text(if (isEbookDefault) "✓ По умолчанию (EBooks)" else "Для электронных", style = MaterialTheme.typography.labelSmall) },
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

        // 4. Missing metadata defaults & normalization rules
        item {
            val policy = settings.missingValuePolicy
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Обработка отсутствующих данных и названий",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Убирать префикс «Автор - » из {title}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "Избегает дубля имени автора в подпапке книги",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = policy.stripAuthorPrefixFromTitle,
                            onCheckedChange = { checked ->
                                onMissingPolicyChange(policy.copy(stripAuthorPrefixFromTitle = checked))
                            },
                        )
                    }

                    HorizontalDivider()
                    Text(
                        text = "Если переменная пуста в каталоге:",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    EmptyValueBehavior.entries.forEach { behavior ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onMissingPolicyChange(policy.copy(emptyBehavior = behavior)) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = policy.emptyBehavior == behavior,
                                onClick = { onMissingPolicyChange(policy.copy(emptyBehavior = behavior)) },
                            )
                            Text(text = behavior.titleRu, style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showFallbackEditor = !showFallbackEditor },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Значения по умолчанию для полей",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            imageVector = if (showFallbackEditor) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }

                    AnimatedVisibility(visible = showFallbackEditor) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FallbackValueField("Автор по умолчанию", policy.defaultAuthor) {
                                onMissingPolicyChange(policy.copy(defaultAuthor = it))
                            }
                            FallbackValueField("Жанр по умолчанию", policy.defaultGenre) {
                                onMissingPolicyChange(policy.copy(defaultGenre = it))
                            }
                            FallbackValueField("Год написания по умолчанию", policy.defaultYearWritten) {
                                onMissingPolicyChange(policy.copy(defaultYearWritten = it))
                            }
                            FallbackValueField("Год издания по умолчанию", policy.defaultYearRelease) {
                                onMissingPolicyChange(policy.copy(defaultYearRelease = it))
                            }
                            FallbackValueField("Чтец по умолчанию", policy.defaultReader) {
                                onMissingPolicyChange(policy.copy(defaultReader = it))
                            }
                            FallbackValueField("Серия по умолчанию", policy.defaultSeries) {
                                onMissingPolicyChange(policy.copy(defaultSeries = it))
                            }
                            FallbackValueField("Язык по умолчанию", policy.defaultLanguage) {
                                onMissingPolicyChange(policy.copy(defaultLanguage = it))
                            }
                            FallbackValueField("Издательство по умолчанию", policy.defaultPublisher) {
                                onMissingPolicyChange(policy.copy(defaultPublisher = it))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBookPicker) {
        CatalogPreviewBookPickerDialog(
            onDismiss = { showBookPicker = false },
            onLoadSampleBooks = onLoadSampleBooks,
            onSearchCatalogBooks = onSearchCatalogBooks,
            onSelect = { chosen ->
                showBookPicker = false
                previewBook = chosen
                scope.launch {
                    previewRawFields = runCatching { onLoadRawFields(chosen.topicId) }.getOrNull()
                }
            },
        )
    }
}

@Composable
private fun FallbackValueField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
    )
}

@Composable
private fun CatalogPreviewBookPickerDialog(
    onDismiss: () -> Unit,
    onLoadSampleBooks: suspend () -> List<CatalogBook>,
    onSearchCatalogBooks: suspend (String) -> List<CatalogBook>,
    onSelect: (CatalogBook) -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<CatalogBook>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(searchQuery) {
        isLoading = true
        if (searchQuery.isNotBlank()) delay(200)
        results = runCatching {
            if (searchQuery.isBlank()) onLoadSampleBooks() else onSearchCatalogBooks(searchQuery)
        }.getOrDefault(emptyList())
        isLoading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Выберите книгу из каталога") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = { Text("Поиск названия, автора...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                )
                if (isLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                } else if (results.isEmpty()) {
                    Text(
                        text = "Книги не найдены (используется демо-книга Стругацких).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(results, key = { it.topicId }) { book ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelect(book) },
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = book.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = buildString {
                                            append(book.author.ifBlank { "Автор не указан" })
                                            if (book.performer.isNotBlank()) append(" • ${book.performer}")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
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

@Composable
private fun ManagedServersTab(
    settings: AppSettings,
    onGetManagedApiPassword: (String) -> String,
    onGetManagedSmbPassword: (String) -> String,
    onSaveManagedServer: (ManagedServerProfile, String, String, Boolean) -> Unit,
    onDeleteManagedServer: (String) -> Unit,
    onSelectActiveManagedServer: (String?) -> Unit,
    onTestManagedServer: suspend (ManagedServerProfile, String) -> Result<ClientDiagnostics>,
    onRunDiagnostics: suspend (ManagedServerProfile, CatalogBook) -> ServerDiagnosticsReport?,
) {
    val isDark = isSystemInDarkTheme()
    val scope = rememberCoroutineScope()
    var editingProfile by remember { mutableStateOf<ManagedServerProfile?>(null) }
    var editingApiPass by remember { mutableStateOf("") }
    var editingSmbPass by remember { mutableStateOf("") }
    var editingSetActive by remember { mutableStateOf(false) }
    var testingServerId by remember { mutableStateOf<String?>(null) }
    var diagReport by remember { mutableStateOf<Pair<String, ServerDiagnosticsReport>?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Профили торрент-клиентов",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Независимые подключения для дома и работы. Серверы не обязаны быть доступны одновременно; пароли шифруются в Android Keystore.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                editingProfile = ManagedServerProfile(
                                    id = "",
                                    name = "Работа",
                                    clientType = TorrentClientType.QBITTORRENT,
                                    port = 8080,
                                    libraryRootPath = "D:\\AudioBooks",
                                    category = "RuBooks",
                                )
                                editingApiPass = ""
                                editingSmbPass = ""
                                editingSetActive = settings.managedServers.isEmpty()
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("qBittorrent (Win)", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = {
                                editingProfile = ManagedServerProfile(
                                    id = "",
                                    name = "Дом",
                                    clientType = TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
                                    port = 5000,
                                    libraryRootPath = "books",
                                    sendAsTorrentFile = true,
                                )
                                editingApiPass = ""
                                editingSmbPass = ""
                                editingSetActive = settings.managedServers.isEmpty()
                            },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Synology (DSM)", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }
        }

        if (settings.managedServers.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Профили пока не добавлены. Нажмите «qBittorrent (Win)» или «Synology (DSM)» выше.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(settings.managedServers, key = { it.id }) { srv ->
                val isActive = srv.id == (settings.activeManagedServer?.id)
                val bg = if (isActive) {
                    if (isDark) Color(0xFF13261E).copy(alpha = 0.85f) else Color(0xFFEAF7ED)
                } else {
                    MaterialTheme.colorScheme.surface
                }
                val border = if (isActive) {
                    BorderStroke(1.5.dp, if (isDark) Color(0xFF2E6F4E) else Color(0xFF81C784))
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                }
                val isTestingThis = testingServerId == srv.id
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = bg),
                    border = border,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = srv.name + if (isActive) " (Основной)" else "",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "${srv.clientType.titleRu} • ${srv.baseUrl()}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = {
                                    editingProfile = srv
                                    editingApiPass = onGetManagedApiPassword(srv.id)
                                    editingSmbPass = onGetManagedSmbPassword(srv.id)
                                    editingSetActive = isActive
                                },
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Редактировать")
                            }
                            IconButton(onClick = { onDeleteManagedServer(srv.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Удалить")
                            }
                        }

                        Text(
                            text = "Корень библиотеки: ${srv.libraryRootPath.ifBlank { "не задан" }}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (srv.smbShareUnc.isNotBlank()) {
                            Text(
                                text = "SMB доступ: ${srv.smbShareUnc}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (srv.lastStatusMessage.isNotBlank()) {
                            Text(
                                text = srv.lastStatusMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = when (srv.lastCheckOk) {
                                    true -> if (isDark) Color(0xFF81C784) else Color(0xFF1B5E20)
                                    false -> MaterialTheme.colorScheme.error
                                    null -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        testingServerId = srv.id
                                        onTestManagedServer(srv, onGetManagedApiPassword(srv.id))
                                        onRunDiagnostics(srv, DEMO_PREVIEW_BOOK)?.let { rep ->
                                            diagReport = srv.name to rep
                                        }
                                        testingServerId = null
                                    }
                                },
                                enabled = !isTestingThis,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (isTestingThis) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Проверка...", maxLines = 1)
                                } else {
                                    Text("Диагностика", maxLines = 1)
                                }
                            }
                            if (!isActive) {
                                Button(
                                    onClick = { onSelectActiveManagedServer(srv.id) },
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Сделать основным", maxLines = 1)
                                }
                            }
                        }
                        val shownDiag = diagReport?.takeIf { it.first == srv.name }?.second
                        if (shownDiag != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = "API: ${if (shownDiag.apiOk) "✓" else "✕"} ${shownDiag.apiMessage}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (shownDiag.apiOk) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                    )
                                    Text(
                                        text = "SMB: ${when (shownDiag.smbOk) { true -> "✓"; false -> "✕"; null -> "•" }} ${shownDiag.smbMessage}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    Text(
                                        text = "Шаблон: ${if (shownDiag.templateOk) "✓" else "✕"} ${shownDiag.templatePreviewPath}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingProfile?.let { initial ->
        ManagedServerEditorDialog(
            initial = initial,
            initialApiPassword = editingApiPass,
            initialSmbPassword = editingSmbPass,
            initialSetActive = editingSetActive,
            onTest = onTestManagedServer,
            onDismiss = { editingProfile = null },
            onSave = { prof, apiPwd, smbPwd, setActive ->
                editingProfile = null
                onSaveManagedServer(prof, apiPwd, smbPwd, setActive)
            },
        )
    }
}

@Composable
private fun ManagedServerEditorDialog(
    initial: ManagedServerProfile,
    initialApiPassword: String,
    initialSmbPassword: String,
    initialSetActive: Boolean,
    onTest: suspend (ManagedServerProfile, String) -> Result<ClientDiagnostics>,
    onDismiss: () -> Unit,
    onSave: (ManagedServerProfile, String, String, Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial.name) }
    var clientType by remember { mutableStateOf(initial.clientType) }
    var host by remember { mutableStateOf(initial.host) }
    var portStr by remember { mutableStateOf(initial.port.toString()) }
    var basePath by remember { mutableStateOf(initial.basePath) }
    var useHttps by remember { mutableStateOf(initial.useHttps) }
    var trustSelfSigned by remember { mutableStateOf(initial.trustSelfSignedCert) }
    var username by remember { mutableStateOf(initial.username) }
    var apiPassword by remember { mutableStateOf(initialApiPassword) }
    var libraryRoot by remember { mutableStateOf(initial.libraryRootPath) }
    var category by remember { mutableStateOf(initial.category) }
    var sendAsTorrent by remember { mutableStateOf(initial.sendAsTorrentFile) }
    var smbUnc by remember { mutableStateOf(initial.smbShareUnc) }
    var smbUser by remember { mutableStateOf(initial.smbUsername) }
    var smbPassword by remember { mutableStateOf(initialSmbPassword) }
    var setAsActive by remember { mutableStateOf(initialSetActive) }
    var showPassword by remember { mutableStateOf(false) }

    var isTesting by remember { mutableStateOf(false) }
    var testResultText by remember { mutableStateOf<String?>(null) }
    var testResultOk by remember { mutableStateOf<Boolean?>(null) }

    fun buildCurrentProfile(): ManagedServerProfile = initial.copy(
        name = name.trim(),
        clientType = clientType,
        host = host.trim(),
        port = portStr.toIntOrNull()?.coerceIn(1, 65535) ?: clientType.defaultPort,
        basePath = basePath.trim(),
        useHttps = useHttps,
        trustSelfSignedCert = trustSelfSigned,
        username = username.trim(),
        libraryRootPath = libraryRoot.trim(),
        category = category.trim(),
        sendAsTorrentFile = sendAsTorrent,
        smbShareUnc = smbUnc.trim(),
        smbUsername = smbUser.trim(),
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Новый торрент-сервер" else "Настройка: ${initial.name}") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Название (напр. Работа / Дом)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Text("Тип клиента:", style = MaterialTheme.typography.labelMedium)
                    TorrentClientType.entries.forEach { t ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    clientType = t
                                    if (portStr.toIntOrNull() == initial.port || portStr.isBlank()) {
                                        portStr = t.defaultPort.toString()
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = clientType == t,
                                onClick = {
                                    clientType = t
                                    portStr = t.defaultPort.toString()
                                },
                            )
                            Text(
                                text = t.titleRu + if (!t.isImplemented) " (скоро)" else "",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = host,
                            onValueChange = { host = it },
                            label = { Text("Адрес (IP / хост)") },
                            singleLine = true,
                            modifier = Modifier.weight(2f),
                        )
                        OutlinedTextField(
                            value = portStr,
                            onValueChange = { portStr = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Порт") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(
                        value = basePath,
                        onValueChange = { basePath = it },
                        label = { Text("Префикс пути прокси (опц., напр. /dsm)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("HTTPS соединение", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = useHttps, onCheckedChange = { useHttps = it })
                    }
                    if (useHttps) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Доверять самоподписанному SSL", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = trustSelfSigned, onCheckedChange = { trustSelfSigned = it })
                        }
                    }
                }
                item {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Логин API") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    OutlinedTextField(
                        value = apiPassword,
                        onValueChange = { apiPassword = it },
                        label = { Text("Пароль API") },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = { showPassword = !showPassword }) {
                                Text(if (showPassword) "Скрыть" else "Показ.", style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    OutlinedTextField(
                        value = libraryRoot,
                        onValueChange = { libraryRoot = it },
                        label = {
                            Text(
                                if (clientType == TorrentClientType.QBITTORRENT) {
                                    "Корень библиотеки (напр. D:\\Media)"
                                } else {
                                    "Общая папка NAS (напр. books)"
                                },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (clientType == TorrentClientType.QBITTORRENT) {
                    item {
                        OutlinedTextField(
                            value = category,
                            onValueChange = { category = it },
                            label = { Text("Категория qBittorrent (напр. RuBooks)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Передавать .torrent файл (вместо magnet)", style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = "Рекомендуется для точного контроля hash и путей",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = sendAsTorrent, onCheckedChange = { sendAsTorrent = it })
                    }
                }
                item {
                    HorizontalDivider()
                    Text("SMB доступ для чтения готовых книг (опц.)", style = MaterialTheme.typography.labelMedium)
                    OutlinedTextField(
                        value = smbUnc,
                        onValueChange = { smbUnc = it },
                        label = { Text("SMB путь (\\\\сервер\\шара)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = smbUser,
                        onValueChange = { smbUser = it },
                        label = { Text("SMB логин") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = smbPassword,
                        onValueChange = { smbPassword = it },
                        label = { Text("SMB пароль") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Назначить основным сервером", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = setAsActive, onCheckedChange = { setAsActive = it })
                    }
                }
                item {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isTesting = true
                                val res = onTest(buildCurrentProfile(), apiPassword)
                                isTesting = false
                                testResultOk = res.isSuccess
                                testResultText = res.fold(
                                    onSuccess = { it.message },
                                    onFailure = { it.message ?: "Ошибка подключения" },
                                )
                            }
                        },
                        enabled = !isTesting && host.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Проверка...")
                        } else {
                            Text("Проверить соединение к API")
                        }
                    }
                    testResultText?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (testResultOk == true) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(buildCurrentProfile(), apiPassword, smbPassword, setAsActive) },
                enabled = buildCurrentProfile().isValid,
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManagedTasksAndDiagnosticsTab(
    settings: AppSettings,
    managedTasks: List<ManagedTorrentTaskRecord>,
    isSyncing: Boolean,
    onSync: () -> Unit,
    onRetry: (String) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onPlay: (String) -> Unit,
    onCopy: (String) -> Unit,
    onGoToPhone: () -> Unit,
    onRemove: (String) -> Unit,
    onRunDiagnostics: suspend (ManagedServerProfile, CatalogBook) -> ServerDiagnosticsReport?,
) {
    val scope = rememberCoroutineScope()
    var filterIndex by rememberSaveable { mutableIntStateOf(0) } // 0=Все, 1=Активные, 2=Готовые, 3=Ошибки
    var isRunningDiag by remember { mutableStateOf(false) }
    var diagReport by remember { mutableStateOf<Pair<String, ServerDiagnosticsReport>?>(null) }

    val activeCount = managedTasks.count {
        it.status == ManagedTaskStatus.DOWNLOADING ||
            it.status == ManagedTaskStatus.QUEUED
    }
    val readyCount = managedTasks.count {
        it.status == ManagedTaskStatus.COMPLETED || it.status == ManagedTaskStatus.SEEDING
    }
    val errorCount = managedTasks.count { it.status == ManagedTaskStatus.ERROR }

    val filteredTasks = remember(managedTasks, filterIndex) {
        when (filterIndex) {
            1 -> managedTasks.filter {
                it.status == ManagedTaskStatus.DOWNLOADING ||
                    it.status == ManagedTaskStatus.QUEUED
            }
            2 -> managedTasks.filter {
                it.status == ManagedTaskStatus.COMPLETED || it.status == ManagedTaskStatus.SEEDING
            }
            3 -> managedTasks.filter { it.status == ManagedTaskStatus.ERROR }
            else -> managedTasks
        }
    }

    val serverMap = remember(settings.managedServers) {
        settings.managedServers.associateBy { it.id }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Синхронизация и диагностика",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Всего: ${managedTasks.size} • В работе: $activeCount • Готово: $readyCount • Ошибок: $errorCount",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onSync,
                            enabled = !isSyncing && settings.managedServers.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            if (isSyncing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Обновить", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    if (settings.managedServers.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            settings.managedServers.forEach { srv ->
                                OutlinedButton(
                                    enabled = !isRunningDiag,
                                    onClick = {
                                        isRunningDiag = true
                                        scope.launch {
                                            val report = runCatching { onRunDiagnostics(srv, DEMO_PREVIEW_BOOK) }.getOrNull()
                                            if (report != null) {
                                                diagReport = srv.name to report
                                            }
                                            isRunningDiag = false
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = if (isRunningDiag) "Проверка..." else "Диагностика: ${srv.name}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                    }

                    diagReport?.let { (srvName, rep) ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "Отчёт: $srvName",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "API: ${if (rep.apiOk) "✓" else "✕"} ${rep.apiMessage}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (rep.apiOk) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                )
                                Text(
                                    text = "SMB: ${when (rep.smbOk) { true -> "✓"; false -> "✕"; null -> "•" }} ${rep.smbMessage}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                                Text(
                                    text = "Шаблон: ${if (rep.templateOk) "✓" else "✕"} ${rep.templatePreviewPath}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    0 to "Все (${managedTasks.size})",
                    1 to "Активные ($activeCount)",
                    2 to "Готовые ($readyCount)",
                    3 to "Ошибки ($errorCount)",
                ).forEach { (idx, label) ->
                    FilterChip(
                        selected = filterIndex == idx,
                        onClick = { filterIndex = idx },
                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }
        }

        if (filteredTasks.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (managedTasks.isEmpty()) "Управляемых задач пока нет" else "Нет задач в выбранном фильтре",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Задания появятся здесь после отправки книг в режиме «Торрент-сервер + папки».",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(filteredTasks, key = { it.taskUid }) { task ->
                val srv = serverMap[task.serverId]
                ManagedTaskCard(
                    task = task,
                    serverName = srv?.name ?: "Сервер",
                    hasSmbShare = !srv?.smbShareUnc.isNullOrBlank(),
                    onRetry = { onRetry(task.taskUid) },
                    onPause = { onPause(task.taskUid) },
                    onResume = { onResume(task.taskUid) },
                    onPlaySmb = { onPlay(task.taskUid) },
                    onCopyToPhone = { onCopy(task.taskUid) },
                    onGoToPhone = onGoToPhone,
                    onRemoveRecord = { onRemove(task.taskUid) },
                )
            }
        }
    }
}

private fun appendVariableToPattern(current: String, token: String): String {
    val trimmed = current.trimEnd()
    return when {
        trimmed.isEmpty() -> token
        trimmed.endsWith("/") || trimmed.endsWith("\\") || trimmed.endsWith(" ") -> "$trimmed$token"
        else -> "$trimmed/$token"
    }
}

private fun buildMetadataBreakdown(meta: com.rubooks.app.data.torrents.BookPathMetadata): String {
    val parts = buildList {
        if (meta.author.isNotBlank()) add("author=${meta.author}")
        if (meta.genre.isNotBlank()) add("genre=${meta.genre}")
        if (meta.reader.isNotBlank()) add("reader=${meta.reader}")
        if (meta.series.isNotBlank()) add("series=${meta.series}")
        if (meta.sequence.isNotBlank()) add("seq=${meta.sequence}")
        if (meta.yearWritten.isNotBlank()) add("written=${meta.yearWritten}")
        if (meta.yearRelease.isNotBlank()) add("release=${meta.yearRelease}")
        if (meta.yearTorrent.isNotBlank()) add("torrent=${meta.yearTorrent}")
        if (meta.publisher.isNotBlank()) add("pub=${meta.publisher}")
        if (meta.language.isNotBlank()) add("lang=${meta.language}")
        if (meta.format.isNotBlank()) add("fmt=${meta.format}")
    }
    return if (parts.isEmpty()) "Метаданные: базовые" else "Распознано: ${parts.joinToString(" • ")}"
}
