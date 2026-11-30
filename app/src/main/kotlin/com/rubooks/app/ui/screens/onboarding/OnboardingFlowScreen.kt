package com.rubooks.app.ui.screens.onboarding

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.OnboardingStep
import com.rubooks.app.data.settings.ServerDraft
import com.rubooks.app.data.settings.ServerVerificationState
import com.rubooks.app.data.settings.WatchTargetMode
import com.rubooks.app.ui.screens.settings.FoldersConfigurationContent
import com.rubooks.app.ui.screens.settings.ServerEditorForm

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingFlowScreen(
    settings: AppSettings,
    canDismissReopened: Boolean,
    hasAllFilesAccess: Boolean,
    serverVerification: ServerVerificationState,
    initialServerDraft: ServerDraft,
    isDownloadFolderWritable: (String) -> Boolean,
    onStepChange: (OnboardingStep) -> Unit,
    onDismissReopened: () -> Unit,
    onPickDownloadFolder: () -> Unit,
    onResetDownloadFolderDefault: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemoveLibraryFolder: (String) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onChooseNoServer: () -> Unit,
    onChooseConfigureServer: () -> Unit,
    onTestServerDraft: (ServerDraft) -> Unit,
    onTestInboxDraft: (ServerDraft) -> Unit = {},
    onTestCompletedDraft: (ServerDraft) -> Unit = {},
    onClearServerVerification: () -> Unit,
    onClearInboxVerification: () -> Unit = {},
    onClearCompletedVerification: () -> Unit = {},
    onSaveServerAndContinue: (ServerDraft) -> Unit,
    onCompleteOnboarding: () -> Unit,
    onImportSettings: () -> Unit = {},
) {
    val step = settings.onboardingStep
    var serverDraft by remember(step, settings.activeServerId) {
        mutableStateOf(initialServerDraft)
    }

    val navigateBack: () -> Unit = {
        when (step) {
            OnboardingStep.WELCOME -> {
                if (canDismissReopened) onDismissReopened()
            }
            OnboardingStep.FOLDERS -> onStepChange(OnboardingStep.WELCOME)
            OnboardingStep.SERVER_CHOICE -> onStepChange(OnboardingStep.FOLDERS)
            OnboardingStep.SERVER_SETUP -> {
                onClearServerVerification()
                onStepChange(OnboardingStep.SERVER_CHOICE)
            }
            OnboardingStep.SUMMARY -> {
                if (settings.onboardingUseServer == true) {
                    onStepChange(OnboardingStep.SERVER_SETUP)
                } else {
                    onStepChange(OnboardingStep.SERVER_CHOICE)
                }
            }
        }
    }

    BackHandler(enabled = step != OnboardingStep.WELCOME || canDismissReopened) {
        navigateBack()
    }

    val stepNumber = when (step) {
        OnboardingStep.WELCOME -> 0
        OnboardingStep.FOLDERS -> 1
        OnboardingStep.SERVER_CHOICE, OnboardingStep.SERVER_SETUP -> 2
        OnboardingStep.SUMMARY -> 3
    }

    Scaffold(
        topBar = {
            if (step != OnboardingStep.WELCOME || canDismissReopened) {
                TopAppBar(
                    title = {
                        if (stepNumber > 0) {
                            Text("Шаг $stepNumber из 3", style = MaterialTheme.typography.titleMedium)
                        } else {
                            Text("Первоначальная настройка", style = MaterialTheme.typography.titleMedium)
                        }
                    },
                    navigationIcon = {
                        if (step != OnboardingStep.WELCOME) {
                            IconButton(onClick = navigateBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад")
                            }
                        }
                    },
                    actions = {
                        if (canDismissReopened) {
                            IconButton(onClick = onDismissReopened) {
                                Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                            }
                        }
                    },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (stepNumber > 0) {
                LinearProgressIndicator(
                    progress = { stepNumber / 3f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            when (step) {
                OnboardingStep.WELCOME -> WelcomeStep(
                    onStart = { onStepChange(OnboardingStep.FOLDERS) },
                    onImportSettings = onImportSettings,
                    modifier = Modifier.weight(1f),
                )

                OnboardingStep.FOLDERS -> FoldersStep(
                    settings = settings,
                    hasAllFilesAccess = hasAllFilesAccess,
                    folderWritable = isDownloadFolderWritable(settings.downloadFolderPath),
                    onPickDownloadFolder = onPickDownloadFolder,
                    onResetDownloadFolderDefault = onResetDownloadFolderDefault,
                    onAddLibraryFolder = onAddLibraryFolder,
                    onRemoveLibraryFolder = onRemoveLibraryFolder,
                    onRequestAllFilesAccess = onRequestAllFilesAccess,
                    onContinue = { onStepChange(OnboardingStep.SERVER_CHOICE) },
                    modifier = Modifier.weight(1f),
                )

                OnboardingStep.SERVER_CHOICE -> ServerChoiceStep(
                    onChooseNoServer = onChooseNoServer,
                    onChooseConfigureServer = onChooseConfigureServer,
                    modifier = Modifier.weight(1f),
                )

                OnboardingStep.SERVER_SETUP -> ServerSetupStep(
                    draft = serverDraft,
                    verification = serverVerification,
                    onDraftChange = { serverDraft = it },
                    onTestConnection = { onTestServerDraft(serverDraft) },
                    onTestInbox = { onTestInboxDraft(serverDraft) },
                    onTestCompleted = { onTestCompletedDraft(serverDraft) },
                    onClearInboxVerification = onClearInboxVerification,
                    onClearCompletedVerification = onClearCompletedVerification,
                    onClearAllVerification = onClearServerVerification,
                    onSkipServer = onChooseNoServer,
                    onSaveAndContinue = { onSaveServerAndContinue(serverDraft) },
                    modifier = Modifier.weight(1f),
                )

                OnboardingStep.SUMMARY -> SummaryStep(
                    settings = settings,
                    onComplete = onCompleteOnboarding,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun WelcomeStep(
    onStart: () -> Unit,
    onImportSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Spacer(Modifier.height(16.dp))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoStories,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(44.dp),
                )
            }

            Text(
                text = "Добро пожаловать в RuBooks",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Text(
                text = "Быстрая настройка займёт меньше минуты. Приложение работает полностью автономно — сервер подключать не обязательно.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FeatureBulletRow(Icons.Rounded.Folder, "Выбор папки для аудиокниг и библиотеки")
                FeatureBulletRow(Icons.Rounded.Smartphone, "Скачивание торрентов напрямую на телефон")
                FeatureBulletRow(Icons.Rounded.Dns, "Опциональная отправка и стриминг с NAS / ПК")
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Начать настройку", style = MaterialTheme.typography.titleMedium)
            }
            OutlinedButton(
                onClick = onImportSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Восстановить настройки из JSON")
            }
        }
    }
}

@Composable
private fun FoldersStep(
    settings: AppSettings,
    hasAllFilesAccess: Boolean,
    folderWritable: Boolean,
    onPickDownloadFolder: () -> Unit,
    onResetDownloadFolderDefault: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemoveLibraryFolder: (String) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "Папки на телефоне",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Укажите, куда сохранять скачанные аудиокниги. При желании можно подключить уже существующие папки с книгами.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                FoldersConfigurationContent(
                    downloadFolderPath = settings.downloadFolderPath,
                    extraLibraryFolders = settings.extraLibraryFolders,
                    hasAllFilesAccess = hasAllFilesAccess,
                    onPickDownloadFolder = onPickDownloadFolder,
                    onResetDownloadFolderDefault = onResetDownloadFolderDefault,
                    onAddLibraryFolder = onAddLibraryFolder,
                    onRemoveLibraryFolder = onRemoveLibraryFolder,
                    onRequestAllFilesAccess = onRequestAllFilesAccess,
                )
            }
        }

        Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onContinue,
                enabled = settings.downloadFolderPath.isNotBlank() && folderWritable,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Далее")
            }
        }
    }
}

@Composable
private fun ServerChoiceStep(
    onChooseNoServer: () -> Unit,
    onChooseConfigureServer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                text = "Торрент-сервер (необязательно)",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Если у вас есть домашний NAS или компьютер с торрент-клиентом в локальной сети, книги можно отправлять туда. Без сервера все загрузки идут прямо на телефон.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            ChoiceCard(
                icon = Icons.Rounded.Smartphone,
                title = "Без сервера — только телефон",
                subtitle = "Рекомендуется для быстрого старта. Книги скачиваются прямо на устройство.",
                accent = MaterialTheme.colorScheme.primary,
                onClick = onChooseNoServer,
            )

            ChoiceCard(
                icon = Icons.Rounded.Dns,
                title = "Подключить NAS / компьютер (SMB)",
                subtitle = "Отправка .torrent/.magnet в сетевую папку и чтение готовых аудиокниг по Wi-Fi.",
                accent = Color(0xFF5FB3FF),
                onClick = onChooseConfigureServer,
            )
        }

        TextButton(
            onClick = onChooseNoServer,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        ) {
            Text("Пропустить и настроить позже")
        }
    }
}

@Composable
private fun ServerSetupStep(
    draft: ServerDraft,
    verification: ServerVerificationState,
    onDraftChange: (ServerDraft) -> Unit,
    onTestConnection: () -> Unit,
    onTestInbox: () -> Unit,
    onTestCompleted: () -> Unit,
    onClearInboxVerification: () -> Unit,
    onClearCompletedVerification: () -> Unit,
    onClearAllVerification: () -> Unit,
    onSkipServer: () -> Unit,
    onSaveAndContinue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = "Настройка сервера",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Укажите полные пути к папкам и доступ к серверу. После ввода проверьте оба пути перед продолжением.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                ServerEditorForm(
                    draft = draft,
                    verification = verification,
                    showActiveSwitch = false,
                    onDraftChange = onDraftChange,
                    onTestConnection = onTestConnection,
                    onTestInbox = onTestInbox,
                    onTestCompleted = onTestCompleted,
                    onClearInboxVerification = onClearInboxVerification,
                    onClearCompletedVerification = onClearCompletedVerification,
                    onClearAllVerification = onClearAllVerification,
                )
            }
        }

        Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onSkipServer,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Пропустить")
                }
                Button(
                    onClick = onSaveAndContinue,
                    enabled = draft.isValid,
                    modifier = Modifier.weight(1.4f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Сохранить и далее")
                }
            }
        }
    }
}

@Composable
private fun SummaryStep(
    settings: AppSettings,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = Color(0xFF4CAF50),
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    text = "Всё готово к работе",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
            }

            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SummaryRow(label = "Папка загрузок", value = settings.downloadFolderPath)
                    SummaryRow(
                        label = "Доп. папки",
                        value = if (settings.extraLibraryFolders.isEmpty()) {
                            "Нет"
                        } else {
                            "${settings.extraLibraryFolders.size} шт."
                        },
                    )
                    val active = settings.activeServer
                    if (active != null && settings.watchTargetMode == WatchTargetMode.SMB) {
                        SummaryRow(label = "Сервер", value = "${active.name} (${active.host})")
                        SummaryRow(label = "Входящие", value = active.displayInboxUnc())
                        SummaryRow(label = "Готовые книги", value = active.displayCompletedUnc().ifBlank { "Не задана" })
                    } else {
                        SummaryRow(label = "Режим", value = "Без сервера — только на телефон")
                    }
                }
            }

            Text(
                text = "Дальше на экране «Каталог» можно скачать готовую базу книг с GitHub или импортировать свой файл .db. Все параметры всегда доступны во вкладке «Настройки».",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Button(
            onClick = onComplete,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text("Перейти в каталог", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun FeatureBulletRow(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ChoiceCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}
