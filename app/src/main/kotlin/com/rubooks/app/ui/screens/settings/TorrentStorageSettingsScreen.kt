package com.rubooks.app.ui.screens.settings

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AllInclusive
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
import com.rubooks.app.data.settings.SmbWatchConfig
import com.rubooks.app.data.torrents.BookMediaType
import com.rubooks.app.data.torrents.ClientDiagnostics
import com.rubooks.app.data.torrents.DownloadIntegrationMode
import com.rubooks.app.data.torrents.EmptyValueBehavior
import com.rubooks.app.data.torrents.LocationDispatchMode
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
    onPhoneAudioTemplateChange: (String) -> Unit = {},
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
    onRunDiagnostics: suspend (ManagedServerProfile, CatalogBook) -> ServerDiagnosticsReport? = { _, _ -> null },
    onToggleAutoSwitch: (Boolean) -> Unit = {},
    onRunAutoSwitchNow: () -> Unit = {},
    onOpenShelvesAndLegacy: () -> Unit = {},
    onOpenBatchTorrentLink: () -> Unit = {},
) {
    var selectedSubTab by rememberSaveable { mutableIntStateOf(0) }
    var editingProfile by remember { mutableStateOf<ManagedServerProfile?>(null) }
    var editingApiPass by remember { mutableStateOf("") }
    var editingSmbPass by remember { mutableStateOf("") }
    var editingSetActive by remember { mutableStateOf(false) }
    val subTabs = listOf(
        0 to "Локации",
        1 to "Папки",
    )

    val activeEditor = editingProfile
    if (activeEditor != null) {
        BackHandler { editingProfile = null }
        ManagedServerEditorScreen(
            initial = activeEditor,
            initialApiPassword = editingApiPass,
            initialSmbPassword = editingSmbPass,
            initialSetActive = editingSetActive,
            onTest = onTestManagedServer,
            onDismiss = { editingProfile = null },
            onSave = { prof, apiPwd, smbPwd, setActive ->
                editingProfile = null
                if (settings.integrationMode == DownloadIntegrationMode.DISABLED_REMOTE) {
                    onIntegrationModeChange(DownloadIntegrationMode.MANAGED_TORRENT_CLIENT)
                }
                onSaveManagedServer(prof, apiPwd, smbPwd, setActive)
            },
        )
        return
    }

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
            0 -> ManagedServersTab(
                settings = settings,
                onOpenEditor = { prof, apiPwd, smbPwd, setAct ->
                    editingProfile = prof
                    editingApiPass = apiPwd
                    editingSmbPass = smbPwd
                    editingSetActive = setAct
                },
                onDeleteManagedServer = onDeleteManagedServer,
                onGetManagedApiPassword = onGetManagedApiPassword,
                onGetManagedSmbPassword = onGetManagedSmbPassword,
                onSelectActiveManagedServer = { serverId ->
                    if (serverId == null) {
                        onIntegrationModeChange(DownloadIntegrationMode.DISABLED_REMOTE)
                    } else {
                        if (settings.integrationMode != DownloadIntegrationMode.MANAGED_TORRENT_CLIENT) {
                            onIntegrationModeChange(DownloadIntegrationMode.MANAGED_TORRENT_CLIENT)
                        }
                        onSelectActiveManagedServer(serverId)
                    }
                },
                onTestManagedServer = onTestManagedServer,
                onRunDiagnostics = onRunDiagnostics,
                onToggleAutoSwitch = onToggleAutoSwitch,
                onRunAutoSwitchNow = onRunAutoSwitchNow,
                onOpenShelvesAndLegacy = onOpenShelvesAndLegacy,
                onOpenBatchTorrentLink = onOpenBatchTorrentLink,
            )
            else -> PathTemplateConstructorTab(
                settings = settings,
                onSaveTemplate = onSaveTemplate,
                onDeleteTemplate = onDeleteTemplate,
                onDefaultAudioTemplateChange = onDefaultAudioTemplateChange,
                onPhoneAudioTemplateChange = onPhoneAudioTemplateChange,
                onMissingPolicyChange = onMissingPolicyChange,
                onLoadSampleBooks = onLoadSampleBooks,
                onSearchCatalogBooks = onSearchCatalogBooks,
                onLoadRawFields = onLoadRawFields,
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
    )
    val phoneTpl = PathTemplateEngine.findPhoneTemplate(
        settings.phoneAudioTemplateId,
        settings.pathTemplates,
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
                        text = "Активная схема папок аудиокниг",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "На сервере: ${audioTpl.name}\n${audioTpl.pattern}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "На телефоне (копирование/загрузки): ${phoneTpl.name}\n${phoneTpl.pattern}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = onOpenConstructorTab,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Настроить схему папок")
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
    onPhoneAudioTemplateChange: (String) -> Unit = {},
    onMissingPolicyChange: (MissingValuePolicyConfig) -> Unit,
    onLoadSampleBooks: suspend () -> List<CatalogBook>,
    onSearchCatalogBooks: suspend (String) -> List<CatalogBook>,
    onLoadRawFields: suspend (String) -> CatalogRawFields?,
) {
    val isDark = isSystemInDarkTheme()
    val scope = rememberCoroutineScope()

    val existingCustom = settings.pathTemplates.firstOrNull()
    val customId = existingCustom?.id ?: PathTemplateEngine.DEFAULT_CUSTOM_TEMPLATE_ID
    var customPatternText by rememberSaveable(existingCustom?.id, existingCustom?.pattern) {
        mutableStateOf(existingCustom?.pattern ?: "{author}/{title}")
    }

    val isOptimalSelected = settings.defaultAudioTemplateId == PathTemplateEngine.PRESET_AUTHOR_ID
    val isCustomSelected = existingCustom != null && settings.defaultAudioTemplateId == existingCustom.id
    val isPhoneOptimalSelected = settings.phoneAudioTemplateId == PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID
    val isPhoneCustomSelected = existingCustom != null && settings.phoneAudioTemplateId == existingCustom.id

    val activePreviewPattern = if (isCustomSelected) {
        customPatternText
    } else {
        PathTemplateEngine.BUILTIN_PRESETS.first().pattern
    }

    var previewBook by remember { mutableStateOf(DEMO_PREVIEW_BOOK) }
    var previewRawFields by remember { mutableStateOf<CatalogRawFields?>(null) }
    var showBookPicker by remember { mutableStateOf(false) }
    var showFallbackEditor by rememberSaveable { mutableStateOf(false) }
    var showMissingSection by rememberSaveable { mutableStateOf(false) }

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

    val qbitRoot = remember(settings.managedServers) {
        settings.managedServers.firstOrNull { it.clientType == TorrentClientType.QBITTORRENT }
            ?.libraryRootPath
            ?.ifBlank { null }
            ?: "D:\\AudioBooks"
    }
    val synoRoot = remember(settings.managedServers) {
        settings.managedServers.firstOrNull { it.clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION }
            ?.libraryRootPath
            ?.ifBlank { null }
            ?: "install/Audiobook"
    }

    val renderResult = remember(activePreviewPattern, metadata, settings.missingValuePolicy, qbitRoot, synoRoot) {
        PathTemplateEngine.render(
            pattern = activePreviewPattern,
            metadata = metadata,
            missingPolicy = settings.missingValuePolicy,
            windowsLibraryRoot = qbitRoot,
            synologySharedFolderRoot = synoRoot,
        )
    }

    val customRenderResult = remember(customPatternText, metadata, settings.missingValuePolicy, qbitRoot, synoRoot) {
        PathTemplateEngine.render(
            pattern = customPatternText,
            metadata = metadata,
            missingPolicy = settings.missingValuePolicy,
            windowsLibraryRoot = qbitRoot,
            synologySharedFolderRoot = synoRoot,
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Two clear schemas: Current Optimal vs 1 Custom
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Схема папок аудиокниг",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Выберите текущую оптимальную схему или настройте одну свою.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    // Option 1: Optimal default
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isOptimalSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = if (isOptimalSelected) 1.5.dp else 1.dp,
                            color = if (isOptimalSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onDefaultAudioTemplateChange(PathTemplateEngine.PRESET_AUTHOR_ID)
                            },
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                    RadioButton(
                                        selected = isOptimalSelected,
                                        onClick = { onDefaultAudioTemplateChange(PathTemplateEngine.PRESET_AUTHOR_ID) },
                                    )
                                    Column {
                                        Text(
                                            text = "Текущая оптимальная",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = "Сервер: {author}/{title}  •  Телефон: {author}/{title} [{reader}]",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            if (!isPhoneOptimalSelected) {
                                TextButton(
                                    onClick = { onPhoneAudioTemplateChange(PathTemplateEngine.PRESET_PHONE_AUTHOR_TITLE_READER_ID) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("Вернуть оптимальную схему и для телефона", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }

                    // Option 2: Single Custom Schema
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isCustomSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = if (isCustomSelected) 1.5.dp else 1.dp,
                            color = if (isCustomSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (customRenderResult.isValid) {
                                            val saved = PathTemplate(
                                                id = customId,
                                                name = "Кастомная схема",
                                                pattern = customPatternText.trim(),
                                            )
                                            onSaveTemplate(saved)
                                            onDefaultAudioTemplateChange(saved.id)
                                        }
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = isCustomSelected,
                                    onClick = {
                                        if (customRenderResult.isValid) {
                                            val saved = PathTemplate(
                                                id = customId,
                                                name = "Кастомная схема",
                                                pattern = customPatternText.trim(),
                                            )
                                            onSaveTemplate(saved)
                                            onDefaultAudioTemplateChange(saved.id)
                                        }
                                    },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Кастомная схема",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "Свой шаблон папок на основе переменных",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (existingCustom != null && !isCustomSelected) {
                                    IconButton(
                                        onClick = { onDeleteTemplate(existingCustom.id) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Сбросить", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = customPatternText,
                                onValueChange = { customPatternText = it },
                                label = { Text("Шаблон пути (относительно корня библиотеки)") },
                                placeholder = { Text("{author}/{title}") },
                                trailingIcon = if (customPatternText.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { customPatternText = "" }) {
                                            Icon(Icons.Rounded.Clear, contentDescription = "Очистить")
                                        }
                                    }
                                } else {
                                    null
                                },
                                isError = !customRenderResult.isValid,
                                supportingText = if (!customRenderResult.isValid) {
                                    { Text(customRenderResult.validationError ?: "Некорректный шаблон") }
                                } else {
                                    null
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                            )

                            Text(
                                text = "Переменные (нажмите, чтобы добавить):",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                PathVariable.uiEntries.forEach { variable ->
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                        modifier = Modifier.clickable {
                                            customPatternText = appendVariableToPattern(customPatternText, variable.token)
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
                                Button(
                                    onClick = {
                                        val saved = PathTemplate(
                                            id = customId,
                                            name = "Кастомная схема",
                                            pattern = customPatternText.trim(),
                                        )
                                        onSaveTemplate(saved)
                                        onDefaultAudioTemplateChange(saved.id)
                                    },
                                    enabled = customRenderResult.isValid,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Применить на сервере", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val saved = PathTemplate(
                                            id = customId,
                                            name = "Кастомная схема",
                                            pattern = customPatternText.trim(),
                                        )
                                        onSaveTemplate(saved)
                                        onPhoneAudioTemplateChange(saved.id)
                                    },
                                    enabled = customRenderResult.isValid,
                                ) {
                                    Text(if (isPhoneCustomSelected) "✓ Телефон" else "И на телефон", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Live Preview Card
        item {
            val previewResult = if (isCustomSelected) customRenderResult else renderResult
            val previewBg = if (previewResult.isValid) {
                if (isDark) Color(0xFF13261E).copy(alpha = 0.75f) else Color(0xFFEAF7ED)
            } else {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            }
            val previewBorder = if (previewResult.isValid) {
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

                    if (!previewResult.isValid) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            Text(
                                text = previewResult.validationError ?: "Некорректный шаблон",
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
                                    text = "Итоговый путь (${if (isCustomSelected) "Кастомная" else "Оптимальная"}):",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = previewResult.relativePath,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                Text(
                                    text = "Windows (qBittorrent): ${previewResult.windowsFullPath}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "Synology (NAS): ${previewResult.synologyDestination}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        previewResult.warnings.forEach { warn ->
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

                    Text(
                        text = buildMetadataBreakdown(metadata),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // 3. Missing metadata rules (collapsed by default)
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showMissingSection = !showMissingSection },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Обработка отсутствующих данных",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            imageVector = if (showMissingSection) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                        )
                    }
                    AnimatedVisibility(visible = showMissingSection) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
    onOpenEditor: (ManagedServerProfile, String, String, Boolean) -> Unit,
    onGetManagedApiPassword: (String) -> String,
    onGetManagedSmbPassword: (String) -> String,
    onDeleteManagedServer: (String) -> Unit,
    onSelectActiveManagedServer: (String?) -> Unit,
    onTestManagedServer: suspend (ManagedServerProfile, String) -> Result<ClientDiagnostics>,
    onRunDiagnostics: suspend (ManagedServerProfile, CatalogBook) -> ServerDiagnosticsReport?,
    onToggleAutoSwitch: (Boolean) -> Unit = {},
    onRunAutoSwitchNow: () -> Unit = {},
    onOpenShelvesAndLegacy: () -> Unit = {},
    onOpenBatchTorrentLink: () -> Unit = {},
) {
    val isDark = isSystemInDarkTheme()
    val scope = rememberCoroutineScope()
    var testingServerId by remember { mutableStateOf<String?>(null) }
    var diagReport by remember { mutableStateOf<Pair<String, ServerDiagnosticsReport>?>(null) }
    val isDisabledRemote = settings.integrationMode == DownloadIntegrationMode.DISABLED_REMOTE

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
                        text = "Локации (Дом / Работа)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Внутри каждой локации выбирается способ отправки: просто горячая папка или торрент-клиент с раскладкой по папкам.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                onOpenEditor(
                                    ManagedServerProfile(
                                        id = "",
                                        name = "Работа",
                                        clientType = TorrentClientType.QBITTORRENT,
                                        dispatchMode = LocationDispatchMode.CLIENT_API,
                                        port = 8080,
                                        libraryRootPath = "",
                                        category = "RuBooks",
                                    ),
                                    "",
                                    "",
                                    settings.managedServers.isEmpty(),
                                )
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
                                onOpenEditor(
                                    ManagedServerProfile(
                                        id = "",
                                        name = "Дом",
                                        clientType = TorrentClientType.SYNOLOGY_DOWNLOAD_STATION,
                                        dispatchMode = LocationDispatchMode.CLIENT_API,
                                        port = 5000,
                                        libraryRootPath = "",
                                        sendAsTorrentFile = true,
                                    ),
                                    "",
                                    "",
                                    settings.managedServers.isEmpty(),
                                )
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

        if (settings.managedServers.size >= 2) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Автопереключение (Дом / Работа)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "При запуске проверять доступность локаций и автоматически выбирать домашний или рабочий сервер.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = settings.autoSwitchServersByNetwork,
                                onCheckedChange = onToggleAutoSwitch,
                            )
                        }
                        OutlinedButton(onClick = onRunAutoSwitchNow) {
                            Text("Определить сеть сейчас")
                        }
                    }
                }
            }
        }

        if (settings.activeManagedServer != null) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.AllInclusive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(
                                text = "Восстановление раздач по библиотеке",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "Ищет в каталоге RuTracker точные совпадения по размеру и файлам для старых книг на сервере «${settings.activeManagedServer?.name}» и подключает их к раздаче без перекачивания.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onOpenBatchTorrentLink) {
                            Icon(Icons.Rounded.AllInclusive, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Запустить проверку библиотеки")
                        }
                    }
                }
            }
        }

        if (settings.managedServers.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Локации пока не добавлены. Нажмите «qBittorrent (Win)» или «Synology (DSM)» выше.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(settings.managedServers, key = { it.id }) { srv ->
                val isActive = !isDisabledRemote && srv.id == (settings.activeManagedServer?.id)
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
                                    text = "${srv.dispatchMode.shortRu} • ${srv.clientType.titleRu}" +
                                        if (srv.dispatchMode == LocationDispatchMode.CLIENT_API && srv.host.isNotBlank()) {
                                            " • ${srv.baseUrl()}"
                                        } else {
                                            ""
                                        },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = {
                                    onOpenEditor(
                                        srv,
                                        onGetManagedApiPassword(srv.id),
                                        onGetManagedSmbPassword(srv.id),
                                        isActive,
                                    )
                                },
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Редактировать")
                            }
                            IconButton(onClick = { onDeleteManagedServer(srv.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Удалить")
                            }
                        }

                        if (srv.dispatchMode == LocationDispatchMode.WATCH_FOLDER) {
                            Text(
                                text = "Горячая папка: ${srv.watchFolderUnc.ifBlank { "не задана" }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = "Библиотека: ${srv.smbShareUnc.ifBlank { srv.libraryRootPath.ifBlank { "не задана" } }}",
                            style = MaterialTheme.typography.bodySmall,
                        )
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
                                    Text("Проверить", maxLines = 1)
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
                                        text = "${if (srv.dispatchMode == LocationDispatchMode.WATCH_FOLDER) "Горячая папка" else "API"}: ${if (shownDiag.apiOk) "✓" else "✕"} ${shownDiag.apiMessage}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (shownDiag.apiOk) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                                    )
                                    Text(
                                        text = "Библиотека SMB: ${when (shownDiag.smbOk) { true -> "✓"; false -> "✕"; null -> "•" }} ${shownDiag.smbMessage}",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                    if (srv.dispatchMode == LocationDispatchMode.CLIENT_API) {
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

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                border = if (isDisabledRemote) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                colors = CardDefaults.cardColors(
                    containerColor = if (isDisabledRemote) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectActiveManagedServer(null) },
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isDisabledRemote) "Только телефон (активно)" else "Только телефон (без отправки на сервер)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Скрыть кнопки отправки в каталоге, не удаляя настройки локаций.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Доп. сетевые полки (SMB только для чтения)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (settings.libraryServers.isEmpty()) {
                            "Отдельные архивы с аудиокнигами (без отправки торрентов)."
                        } else {
                            "Подключено полок: ${settings.libraryServers.size} (вкл.: ${settings.enabledLibraries.size})"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onOpenShelvesAndLegacy) {
                        Text("Настроить полки и SMB")
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagedServerEditorScreen(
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
    var dispatchMode by remember { mutableStateOf(initial.dispatchMode) }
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
    var watchFolderUnc by remember { mutableStateOf(initial.watchFolderUnc) }
    var smbUnc by remember { mutableStateOf(initial.smbShareUnc) }
    val hasDifferentSmbCreds = remember(initial.id) {
        (initial.smbUsername.isNotBlank() && initial.smbUsername != initial.username) ||
            (initialSmbPassword.isNotBlank() && initialSmbPassword != initialApiPassword)
    }
    var useSeparateSmbCreds by remember { mutableStateOf(hasDifferentSmbCreds) }
    var smbUser by remember { mutableStateOf(initial.smbUsername) }
    var smbPassword by remember { mutableStateOf(initialSmbPassword) }
    var setAsActive by remember { mutableStateOf(initialSetActive) }
    var showPassword by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }

    var isTesting by remember { mutableStateOf(false) }
    var testResultText by remember { mutableStateOf<String?>(null) }
    var testResultOk by remember { mutableStateOf<Boolean?>(null) }

    fun onLibraryUncChanged(newUnc: String) {
        val oldParsed = SmbWatchConfig.parsePath(smbUnc)
        smbUnc = newUnc
        val parsed = SmbWatchConfig.parsePath(newUnc)
        if (parsed != null) {
            if (host.isBlank() || (oldParsed != null && host == oldParsed.first)) {
                host = parsed.first
            }
            if (clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) {
                val oldAuto = oldParsed?.let { listOf(it.second, it.third.replace('\\', '/').trim('/')).filter { p -> p.isNotEmpty() }.joinToString("/") }
                if (libraryRoot.isBlank() || libraryRoot == oldAuto || libraryRoot == "books") {
                    libraryRoot = listOf(parsed.second, parsed.third.replace('\\', '/').trim('/'))
                        .filter { it.isNotEmpty() }
                        .joinToString("/")
                }
            }
        }
    }

    fun onWatchUncChanged(newUnc: String) {
        val oldParsed = SmbWatchConfig.parsePath(watchFolderUnc)
        watchFolderUnc = newUnc
        val parsed = SmbWatchConfig.parsePath(newUnc)
        if (parsed != null && (host.isBlank() || (oldParsed != null && host == oldParsed.first))) {
            host = parsed.first
        }
    }

    fun buildCurrentProfile(): ManagedServerProfile {
        val effSmbUser = if (useSeparateSmbCreds) smbUser.trim() else username.trim()
        return initial.copy(
            name = name.trim(),
            dispatchMode = dispatchMode,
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
            watchFolderUnc = watchFolderUnc.trim(),
            smbShareUnc = smbUnc.trim(),
            smbUsername = effSmbUser,
        ).withInferredFields()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                }
                Text(
                    text = if (initial.id.isBlank()) "Новая локация" else "Локация: ${initial.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Название (напр. Дом / Работа)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Логин") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = apiPassword,
                            onValueChange = { apiPassword = it },
                            label = { Text("Пароль") },
                            singleLine = true,
                            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { showPassword = !showPassword }) {
                                    Text(if (showPassword) "Скр." else "Пок.", style = MaterialTheme.typography.labelSmall)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = smbUnc,
                        onValueChange = ::onLibraryUncChanged,
                        label = { Text("Папка с готовыми книгами (SMB)") },
                        placeholder = {
                            Text(
                                if (clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) {
                                    "\\\\192.168.1.30\\install\\Audiobook"
                                } else {
                                    "\\\\192.168.0.3\\toorent_ready\\_AudioBook"
                                },
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Text("Способ отправки книги:", style = MaterialTheme.typography.labelMedium)
                    LocationDispatchMode.entries.forEach { mode ->
                        val isModeSelected = dispatchMode == mode
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isModeSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isModeSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .clickable { dispatchMode = mode },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = isModeSelected,
                                    onClick = { dispatchMode = mode },
                                )
                                Text(
                                    text = mode.titleRu,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (isModeSelected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
                if (dispatchMode == LocationDispatchMode.WATCH_FOLDER) {
                    item {
                        OutlinedTextField(
                            value = watchFolderUnc,
                            onValueChange = ::onWatchUncChanged,
                            label = { Text("Путь к горячей папке (SMB)") },
                            placeholder = {
                                Text(
                                    if (clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) {
                                        "\\\\192.168.1.30\\torrent_2\\.torrent_inbox"
                                    } else {
                                        "\\\\server\\torrent_inbox"
                                    },
                                )
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    item {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Торрент-клиент:", style = MaterialTheme.typography.labelMedium)
                                TorrentClientType.entries.filter { it.isImplemented }.forEach { t ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                clientType = t
                                                if (portStr.toIntOrNull() == initial.port || portStr.isBlank() || portStr == TorrentClientType.QBITTORRENT.defaultPort.toString() || portStr == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION.defaultPort.toString()) {
                                                    portStr = t.defaultPort.toString()
                                                }
                                                sendAsTorrent = (t == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION)
                                            },
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = clientType == t,
                                            onClick = {
                                                clientType = t
                                                portStr = t.defaultPort.toString()
                                                sendAsTorrent = (t == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION)
                                            },
                                        )
                                        Text(text = t.titleRu, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                if (clientType == TorrentClientType.QBITTORRENT) {
                                    OutlinedTextField(
                                        value = libraryRoot,
                                        onValueChange = { libraryRoot = it },
                                        label = { Text("Куда качает qBittorrent (локальный путь ПК)") },
                                        placeholder = { Text("T:\\toorent_ready\\_AudioBook") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = host,
                                            onValueChange = { host = it },
                                            label = { Text("IP / хост") },
                                            placeholder = { Text("192.168.0.3") },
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
                                } else {
                                    val inferred = buildCurrentProfile()
                                    Text(
                                        text = "API: ${inferred.host.ifBlank { "из пути" }}:${inferred.port} • Папка NAS: ${inferred.libraryRootPath.ifBlank { "из пути" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Назначить основной локацией", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = setAsActive, onCheckedChange = { setAsActive = it })
                    }
                }
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Дополнительные параметры",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Icon(
                            imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    AnimatedVisibility(visible = showAdvanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Отправлять .torrent файл (вместо magnet)", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = sendAsTorrent, onCheckedChange = { sendAsTorrent = it })
                            }
                            if (dispatchMode == LocationDispatchMode.CLIENT_API && clientType == TorrentClientType.SYNOLOGY_DOWNLOAD_STATION) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = host,
                                        onValueChange = { host = it },
                                        label = { Text("IP / хост NAS (авто из пути)") },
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
                                    value = libraryRoot,
                                    onValueChange = { libraryRoot = it },
                                    label = { Text("Папка назначения на NAS (авто)") },
                                    placeholder = { Text("install/Audiobook") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else if (dispatchMode == LocationDispatchMode.CLIENT_API) {
                                OutlinedTextField(
                                    value = category,
                                    onValueChange = { category = it },
                                    label = { Text("Категория qBittorrent (напр. RuBooks)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (dispatchMode == LocationDispatchMode.CLIENT_API) {
                                OutlinedTextField(
                                    value = basePath,
                                    onValueChange = { basePath = it },
                                    label = { Text("Префикс прокси (опц., напр. /dsm)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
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
                            } else {
                                OutlinedTextField(
                                    value = watchFolderUnc,
                                    onValueChange = ::onWatchUncChanged,
                                    label = { Text("Запасная горячая папка (опц.)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Отдельный логин/пароль для SMB", style = MaterialTheme.typography.bodySmall)
                                Switch(checked = useSeparateSmbCreds, onCheckedChange = { useSeparateSmbCreds = it })
                            }
                            if (useSeparateSmbCreds) {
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
                        }
                    }
                }
                item {
                    val current = buildCurrentProfile()
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isTesting = true
                                val res = onTest(current, apiPassword)
                                isTesting = false
                                testResultOk = res.isSuccess
                                testResultText = res.fold(
                                    onSuccess = { it.message },
                                    onFailure = { it.message ?: "Ошибка подключения" },
                                )
                            }
                        },
                        enabled = !isTesting && current.isValid,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Проверка...")
                        } else {
                            Text("Проверить подключение")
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

        HorizontalDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            ) {
                Text("Отмена")
            }
            Button(
                onClick = {
                    val finalSmbPass = if (useSeparateSmbCreds) smbPassword else apiPassword
                    onSave(buildCurrentProfile(), apiPassword, finalSmbPass, setAsActive)
                },
                enabled = buildCurrentProfile().isValid,
                modifier = Modifier.weight(1f),
            ) {
                Text("Сохранить")
            }
        }
    }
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
