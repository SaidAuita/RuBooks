package com.rubooks.app.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.BuildConfig
import com.rubooks.app.data.model.CatalogDownloadState
import com.rubooks.app.data.model.CatalogMirrorMode
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.CatalogUpdateInterval
import com.rubooks.app.data.model.CoversQualityPreset
import com.rubooks.app.data.model.SeederFreshnessHelper
import com.rubooks.app.data.model.TorrentSeedingMode
import com.rubooks.app.data.settings.AppSettings
import com.rubooks.app.data.settings.StorageAccessHelper
import com.rubooks.app.torrent.BatteryOptimizationHelper
import com.rubooks.app.ui.components.CoversQualitySelector
import com.rubooks.app.ui.components.formatBytes
import java.io.File
import java.text.NumberFormat
import java.util.Locale

private fun formatMetaTimestamp(raw: String): String {
    val ts = SeederFreshnessHelper.parseIsoTimestampMs(raw)
    return if (ts > 0L) {
        SeederFreshnessHelper.formatDateTime(ts)
    } else {
        raw.replace('T', ' ').removeSuffix("Z").trim()
    }
}

@Composable
fun LibrarySettingsSubScreen(
    stats: CatalogStats,
    settings: AppSettings,
    downloadState: CatalogDownloadState,
    preferredCoversQuality: CoversQualityPreset,
    onPreferredCoversQualityChange: (CoversQualityPreset) -> Unit,
    onToggleCatalogAutoCheck: (Boolean) -> Unit,
    onCatalogUpdateIntervalChange: (CatalogUpdateInterval) -> Unit,
    onToggleCatalogAutoApplyUpdates: (Boolean) -> Unit,
    onCatalogMirrorModeChange: (CatalogMirrorMode) -> Unit = {},
    onImportDatabase: () -> Unit,
    onImportCoversDb: () -> Unit,
    onSyncAllDatabasesOneClick: () -> Unit = {},
    onCheckCatalogUpdate: () -> Unit,
    onApplyIncrementalUpdates: () -> Unit = {},
    onDownloadCatalogWithCovers: () -> Unit,
    onDownloadCatalogOnly: () -> Unit,
    onDownloadCatalogFromTorrent: (magnetOverride: String, includeCovers: Boolean) -> Unit = { _, _ -> },
    onCancelCatalogDownload: () -> Unit = {},
    onDownloadCoversOnly: () -> Unit,
    onDeleteCoversDb: () -> Unit,
    onReloadCatalog: () -> Unit,
) {
    val nf = remember { NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU")) }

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
                        text = "Состояние базы",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val coversMetaTag = buildList {
                        if (stats.coversMaxPx > 0) add("${stats.coversMaxPx} px")
                        if (stats.coversQuality > 0) add("q=${stats.coversQuality}")
                        if (stats.coversFileSizeBytes > 0L) add(formatBytes(stats.coversFileSizeBytes))
                    }.joinToString(" • ")
                    val coversSummary = when {
                        stats.coversDbCount > 0 && coversMetaTag.isNotEmpty() ->
                            "обложек: ${nf.format(stats.coversDbCount)} ($coversMetaTag)"
                        stats.coversDbCount > 0 ->
                            "обложек (covers.db): ${nf.format(stats.coversDbCount)}"
                        stats.localCoversCount > 0 ->
                            "локальных обложек: ${nf.format(stats.localCoversCount)}"
                        else -> "обложки не загружены"
                    }
                    Text(
                        text = "Книг: ${nf.format(stats.totalBooks)}  •  с magnet: ${nf.format(stats.withMagnet)}  •  $coversSummary",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Файл БД: ${stats.dbPath ?: "не подключён"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (stats.builtAt.isNotBlank()) {
                        val formattedDbDate = remember(stats.builtAt) { formatMetaTimestamp(stats.builtAt) }
                        Text(
                            text = "Дата базы книг: $formattedDbDate",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (stats.baseEpoch.isNotBlank() || stats.appliedPatches.isNotEmpty()) {
                        val epochPart = if (stats.baseEpoch.isNotBlank()) "База: ${stats.baseEpoch}" else ""
                        val patchesPart = if (stats.appliedPatches.isNotEmpty()) {
                            "Патчи (${stats.appliedPatches.size}): ${stats.appliedPatches.joinToString(", ")}"
                        } else {
                            "Патчи: не устанавливались"
                        }
                        val line = listOf(epochPart, patchesPart).filter { it.isNotEmpty() }.joinToString(" • ")
                        Text(
                            text = line,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!stats.coversDbPath.isNullOrBlank()) {
                        Text(
                            text = "Файл обложек: ${stats.coversDbPath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (stats.coversBuiltAt.isNotBlank()) {
                            val formattedCoversDate = remember(stats.coversBuiltAt) { formatMetaTimestamp(stats.coversBuiltAt) }
                            Text(
                                text = "Дата обложек: $formattedCoversDate",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val smbActive = settings.catalogMirrorMode == CatalogMirrorMode.LOCAL_SMB ||
                        (settings.catalogMirrorMode == CatalogMirrorMode.AUTO && settings.developerModeEnabled && settings.devApkUseSmb && settings.devApkSmbUnc.isNotBlank())
                    Text(
                        text = if (smbActive) {
                            "Обновление баз и обложек (SMB Wi‑Fi / Облако)"
                        } else {
                            "Обновление баз и обложек (GitHub / Hugging Face)"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (downloadState.isDownloading) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                downloadState.stageLabel,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            OutlinedButton(
                                onClick = onCancelCatalogDownload,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("⏹ Стоп", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        LinearProgressIndicator(
                            progress = { downloadState.progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "${(downloadState.progress * 100).toInt()}% • ${formatBytes(downloadState.downloadedBytes)} / ${formatBytes(downloadState.totalBytes)} • ${formatBytes(downloadState.speedBytesPerSec)}/с",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val hasUpdate = downloadState.hasCatalogUpdate || downloadState.hasCoversUpdate || downloadState.hasIncrementalUpdates
                        val updateGreenBg = Color(0xFF1B5E20).copy(alpha = 0.22f)
                        val updateGreenBorder = Color(0xFF4CAF50)
                        val updateGreenText = Color(0xFF66BB6A)
                        val updateBtnColor = Color(0xFF2E7D32)

                        if (hasUpdate && !downloadState.statusMessage.isNullOrBlank()) {
                            Surface(
                                color = updateGreenBg,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, updateGreenBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = downloadState.statusMessage,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = updateGreenText,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        } else {
                            downloadState.statusMessage?.let { msg ->
                                val isUpToDate = msg.contains("актуальная база", ignoreCase = true) ||
                                    msg.contains("уже актуальны", ignoreCase = true) ||
                                    msg.contains("Обновлено (", ignoreCase = true) ||
                                    msg.contains("актуальные обновления уже установлены", ignoreCase = true) ||
                                    msg.contains("Установлено обновление", ignoreCase = true)
                                if (isUpToDate) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = updateGreenText,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = msg,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = updateGreenText,
                                        )
                                    }
                                } else {
                                    Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        downloadState.errorMessage?.let { err ->
                            Text(err, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                        downloadState.availableRelease?.let { rel ->
                            val catSz = if (rel.catalogSizeBytes > 0) formatBytes(rel.catalogSizeBytes) else "?"
                            val stdSz = if (rel.coversSizeBytes > 0) formatBytes(rel.coversSizeBytes) else "—"
                            val hiSz = if (rel.hiResCoversSizeBytes > 0) formatBytes(rel.hiResCoversSizeBytes) else "нет в релизе"
                            val srcLabel = if (rel.mirrorSourceLabel.isNotBlank()) " [${rel.mirrorSourceLabel}]" else ""
                            Text(
                                text = "Релиз ${rel.tagName}$srcLabel: база $catSz • стандарт $stdSz • HiRes $hiSz",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (downloadState.hasCatalogUpdate) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (downloadState.hasCatalogUpdate) updateGreenText else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (rel.hasPendingPatches && stats.dbPath != null) {
                                val includeCov = stats.coversDbCount > 0
                                val patchBytes = rel.pendingDownloadBytes(includeCov, preferredCoversQuality)
                                val patchNames = rel.pendingPatches.joinToString(", ") {
                                    if (it.entry.isCumulative) "${it.entry.id} (кумулятивный)" else it.entry.id
                                }
                                Text(
                                    text = "Пакеты (${rel.updatesTagName.ifBlank { "UPDATES" }}): $patchNames • ${formatBytes(patchBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = updateGreenText,
                                )
                            }
                        }

                        Text(
                            text = "Качество обложек",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        CoversQualitySelector(
                            selected = preferredCoversQuality,
                            release = downloadState.availableRelease,
                            onSelect = onPreferredCoversQualityChange,
                        )

                        Text(
                            text = "Источник загрузки (зеркало)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CatalogMirrorMode.entries.forEach { mMode ->
                                FilterChip(
                                    selected = settings.catalogMirrorMode == mMode,
                                    onClick = { onCatalogMirrorModeChange(mMode) },
                                    label = { Text(mMode.shortLabelRu, maxLines = 1) },
                                )
                            }
                        }

                        val rel = downloadState.availableRelease
                        val selectedRemoteCovers = rel?.coversAssetFor(preferredCoversQuality)
                        val canDownloadSelectedCovers = rel == null || selectedRemoteCovers != null
                        val needsSelectedCoversRedownload = selectedRemoteCovers != null && (
                            (preferredCoversQuality == CoversQualityPreset.HIGH_RES && stats.coversMaxPx in 1..359) ||
                                (preferredCoversQuality == CoversQualityPreset.STANDARD && stats.coversMaxPx >= 360)
                            )
                        val hasIncompleteCovers = stats.coversDbCount in 1..999
                        val wantCovers = settings.showCovers || stats.coversDbCount > 0 || stats.dbPath == null
                        val needsCoversAction = wantCovers && canDownloadSelectedCovers && (
                            downloadState.hasCoversUpdate ||
                                stats.coversDbCount == 0 ||
                                hasIncompleteCovers ||
                                needsSelectedCoversRedownload
                            )
                        val isCheckedUpToDate = rel != null &&
                            !downloadState.hasCatalogUpdate &&
                            !downloadState.hasIncrementalUpdates &&
                            stats.dbPath != null &&
                            !needsCoversAction

                        if (rel != null && selectedRemoteCovers == null && preferredCoversQuality == CoversQualityPreset.HIGH_RES) {
                            Text(
                                text = "HiRes (${CoversQualityPreset.HIGH_RES.assetFileName}) ещё не опубликован в релизе ${rel.tagName}. Для проверки выберите «Импорт обложек» ниже.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Button(
                            onClick = onSyncAllDatabasesOneClick,
                            enabled = !downloadState.isCheckingUpdate && !downloadState.isDownloading && !isCheckedUpToDate,
                            colors = ButtonDefaults.buttonColors(containerColor = updateBtnColor, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = if (isCheckedUpToDate) Icons.Rounded.CheckCircle else Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when {
                                    isCheckedUpToDate -> "Базы и обложки актуальны"
                                    smbActive -> "Обновить базы и обложки в 1 клик (SMB)"
                                    else -> "Обновить базы и обложки в 1 клик"
                                },
                            )
                        }

                        OutlinedButton(
                            onClick = onCheckCatalogUpdate,
                            enabled = !downloadState.isCheckingUpdate,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (downloadState.isCheckingUpdate) "Проверка обновлений..." else "Проверить наличие обновлений")
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleCatalogAutoCheck(!settings.catalogAutoCheckEnabled) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = settings.catalogAutoCheckEnabled,
                                onCheckedChange = onToggleCatalogAutoCheck,
                            )
                            Spacer(Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Автопроверка обновлений (UPDATES)",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Text(
                                    text = "При наличии обновления в шапке Каталога появится зелёная стрелка ↓",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (settings.catalogAutoCheckEnabled) {
                            Text(
                                text = "Периодичность проверки",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                CatalogUpdateInterval.entries.forEach { itemInterval ->
                                    val selected = settings.catalogUpdateInterval == itemInterval
                                    FilterChip(
                                        selected = selected,
                                        onClick = { onCatalogUpdateIntervalChange(itemInterval) },
                                        label = { Text(itemInterval.shortLabelRu, maxLines = 1) },
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onToggleCatalogAutoApplyUpdates(!settings.catalogAutoApplyUpdates) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = settings.catalogAutoApplyUpdates,
                                    onCheckedChange = onToggleCatalogAutoApplyUpdates,
                                )
                                Spacer(Modifier.width(4.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Обновлять базу автоматически",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                    Text(
                                        text = "После автопроверки скачивать и объединять дельту без нажатия кнопки",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        if (settings.lastCatalogUpdateCheckMs > 0L) {
                            Text(
                                text = "Последняя проверка: ${SeederFreshnessHelper.formatDateTime(settings.lastCatalogUpdateCheckMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (downloadState.hasIncrementalUpdates && rel != null && rel.hasPendingPatches && stats.dbPath != null) {
                            val includeCov = stats.coversDbCount > 0
                            val patchBytes = rel.pendingDownloadBytes(includeCov, preferredCoversQuality)
                            Button(
                                onClick = onApplyIncrementalUpdates,
                                colors = ButtonDefaults.buttonColors(containerColor = updateBtnColor, contentColor = Color.White),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Установить обновления (${rel.pendingPatches.size} шт. • ${formatBytes(patchBytes)})")
                            }
                        }

                        if (downloadState.hasCatalogUpdate) {
                            Button(
                                onClick = onDownloadCatalogWithCovers,
                                enabled = canDownloadSelectedCovers,
                                colors = ButtonDefaults.buttonColors(containerColor = updateBtnColor, contentColor = Color.White),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Скачать полную базу (BASE) + ${preferredCoversQuality.shortTitleRu}")
                            }
                            OutlinedButton(
                                onClick = onDownloadCatalogOnly,
                                border = BorderStroke(1.5.dp, updateGreenBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = updateGreenText),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Скачать только базу (BASE, без обложек)")
                            }
                        } else {
                            OutlinedButton(
                                onClick = onDownloadCatalogWithCovers,
                                enabled = canDownloadSelectedCovers,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Переустановить базу (BASE) + ${preferredCoversQuality.shortTitleRu}")
                            }
                            OutlinedButton(onClick = onDownloadCatalogOnly, modifier = Modifier.fillMaxWidth()) {
                                Text("Переустановить только базу (BASE, без обложек)")
                            }
                        }

                        if (canDownloadSelectedCovers && (downloadState.hasCoversUpdate || stats.coversDbCount == 0 || hasIncompleteCovers || needsSelectedCoversRedownload)) {
                            if (downloadState.hasCoversUpdate || hasIncompleteCovers || needsSelectedCoversRedownload) {
                                Button(
                                    onClick = onDownloadCoversOnly,
                                    colors = ButtonDefaults.buttonColors(containerColor = updateBtnColor, contentColor = Color.White),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (hasIncompleteCovers) {
                                            "Докачать полную базу обложек (${preferredCoversQuality.shortTitleRu})"
                                        } else {
                                            "Скачать обложки (${preferredCoversQuality.shortTitleRu})"
                                        },
                                    )
                                }
                            } else {
                                OutlinedButton(onClick = onDownloadCoversOnly, modifier = Modifier.fillMaxWidth()) {
                                    Text("Докачать только обложки (${preferredCoversQuality.shortTitleRu})")
                                }
                            }
                        }
                        if (stats.coversDbCount > 0) {
                            OutlinedButton(onClick = onDeleteCoversDb, modifier = Modifier.fillMaxWidth()) {
                                Text("Удалить базу обложек (освободить место)")
                            }
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                        var customTorrentMagnet by remember { mutableStateOf("") }
                        Text(
                            text = "Загрузка баз через Торрент (P2P)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (!rel?.torrentMagnet.isNullOrBlank()) {
                                val szLabel = rel?.torrentSizeBytes?.takeIf { it > 0L }?.let { " (${formatBytes(it)})" }.orEmpty()
                                "Раздача RuBooks_Base$szLabel подхватывается автоматически (demonii.com + DHT), работает без VPN."
                            } else {
                                "Скачивание баз напрямую по P2P (demonii.com + DHT) без VPN. Можно оставить поле пустым для авто-раздачи или вставить magnet/info_hash."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = customTorrentMagnet,
                            onValueChange = { customTorrentMagnet = it },
                            label = { Text("Magnet-ссылка или info_hash (необязательно)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { onDownloadCatalogFromTorrent(customTorrentMagnet, true) },
                            enabled = !downloadState.isDownloading && !downloadState.isCheckingUpdate,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1F6F43), contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("🧲 Торрент (P2P): База + ${preferredCoversQuality.shortTitleRu}")
                        }
                        OutlinedButton(
                            onClick = { onDownloadCatalogFromTorrent(customTorrentMagnet, false) },
                            enabled = !downloadState.isDownloading && !downloadState.isCheckingUpdate,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("🧲 Торрент (P2P): Только база (без обложек)")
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
                    Text(
                        text = "Локальные файлы базы",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    OutlinedButton(onClick = onImportDatabase, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Импорт .db с устройства")
                    }
                    OutlinedButton(onClick = onImportCoversDb, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Импорт обложек (covers.db / HiRes 400q25)")
                    }
                    OutlinedButton(onClick = onReloadCatalog, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Перечитать локальную базу")
                    }
                }
            }
        }
    }
}

@Composable
fun FoldersSettingsSubScreen(
    settings: AppSettings,
    hasAllFilesAccess: Boolean,
    onPickDownloadFolder: () -> Unit,
    onResetDownloadFolderDefault: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemoveLibraryFolder: (String) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onPhoneAudioTemplateChange: ((String) -> Unit)? = null,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
                phoneAudioTemplateId = settings.phoneAudioTemplateId,
                customTemplates = settings.pathTemplates,
                missingPolicy = settings.missingValuePolicy,
                onPhoneAudioTemplateChange = onPhoneAudioTemplateChange,
            )
        }
    }
}

/**
 * Общий блок выбора папки загрузок, проверки доступа и доп. папок библиотеки.
 * Переиспользуется в Настройках и в Мастере первоначальной настройки.
 */
@Composable
fun FoldersConfigurationContent(
    downloadFolderPath: String,
    extraLibraryFolders: Set<String>,
    hasAllFilesAccess: Boolean,
    onPickDownloadFolder: () -> Unit,
    onResetDownloadFolderDefault: () -> Unit,
    onAddLibraryFolder: () -> Unit,
    onRemoveLibraryFolder: (String) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    modifier: Modifier = Modifier,
    phoneAudioTemplateId: String? = null,
    customTemplates: List<com.rubooks.app.data.torrents.PathTemplate> = emptyList(),
    missingPolicy: com.rubooks.app.data.torrents.MissingValuePolicyConfig = com.rubooks.app.data.torrents.MissingValuePolicyConfig(),
    onPhoneAudioTemplateChange: ((String) -> Unit)? = null,
) {
    val isDirectWritable = remember(downloadFolderPath, hasAllFilesAccess) {
        downloadFolderPath.isNotBlank() && StorageAccessHelper.isDirectoryActuallyWritable(File(downloadFolderPath))
    }
    val canMediaStore = remember(downloadFolderPath) {
        downloadFolderPath.isNotBlank() && StorageAccessHelper.canWriteViaMediaStore(File(downloadFolderPath))
    }
    val isWritable = isDirectWritable || canMediaStore

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Папка для скачивания книг",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = downloadFolderPath.ifBlank { "Не выбрана" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isWritable) {
                        Color(0xFF143120)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                    },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (isWritable) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = if (isWritable) Color(0xFF66BB6A) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = when {
                                isDirectWritable -> "Доступ на запись есть"
                                canMediaStore -> "Копирование с сервера доступно (MediaStore). Для торрентов напрямую разрешите доступ ко всем файлам."
                                else -> "Нет прав записи в выбранную папку — предоставьте доступ или выберите стандартную папку"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isWritable) Color(0xFFA5D6A7) else MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onPickDownloadFolder,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Выбрать папку")
                    }
                    OutlinedButton(
                        onClick = onResetDownloadFolderDefault,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Стандарт")
                    }
                }
            }
        }

        if (phoneAudioTemplateId != null && onPhoneAudioTemplateChange != null) {
            val allTemplates = remember(customTemplates) {
                com.rubooks.app.data.torrents.PathTemplateEngine.BUILTIN_PRESETS + customTemplates
            }
            val activeTpl = remember(phoneAudioTemplateId, customTemplates) {
                com.rubooks.app.data.torrents.PathTemplateEngine.findPhoneTemplate(phoneAudioTemplateId, customTemplates)
            }
            val previewSegs = remember(activeTpl, missingPolicy) {
                com.rubooks.app.data.torrents.PhoneBookPathHelper.resolveSegments(
                    phoneTemplateId = activeTpl.id,
                    customTemplates = customTemplates,
                    missingPolicy = missingPolicy,
                    fallbackTitle = "Булгаков Михаил - Собачье сердце",
                    fallbackAuthor = "Булгаков Михаил",
                    fallbackPerformer = "Александр Клюквин",
                )
            }
            var templateMenuOpen by remember { mutableStateOf(false) }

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
                        text = "Структура папок на телефоне",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Применяется при копировании книг с сервера и прямом скачивании торрентов на телефон (без номера и лишней вложенной папки).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box {
                        OutlinedButton(
                            onClick = { templateMenuOpen = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = activeTpl.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = activeTpl.pattern,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.Rounded.ExpandMore, contentDescription = null)
                        }
                        DropdownMenu(
                            expanded = templateMenuOpen,
                            onDismissRequest = { templateMenuOpen = false },
                        ) {
                            allTemplates.forEach { tpl ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = tpl.name,
                                                fontWeight = if (tpl.id == activeTpl.id) FontWeight.Bold else FontWeight.Normal,
                                            )
                                            Text(
                                                text = tpl.pattern,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    },
                                    onClick = {
                                        templateMenuOpen = false
                                        onPhoneAudioTemplateChange(tpl.id)
                                    },
                                )
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val rootDisplay = downloadFolderPath.trimEnd('/', '\\').ifBlank { ".../Audiobooks" }
                        Text(
                            text = "Пример: $rootDisplay/${previewSegs.joinToString("/")}/001.mp3",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        }

        if (!hasAllFilesAccess) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Доступ ко всем файлам (Android 11+)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Нужен только если вы храните или скачиваете книги в произвольные папки (например /Audiobooks или корень памяти).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(onClick = onRequestAllFilesAccess, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Разрешить доступ к файлам")
                    }
                }
            }
        }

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
                    text = "Дополнительные папки аудиокниг",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Книги из этих папок также появятся в разделе «Книги» (необязательно).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (extraLibraryFolders.isEmpty()) {
                    Text(
                        text = "Дополнительные папки не добавлены",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    extraLibraryFolders.forEach { folder ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = folder,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { onRemoveLibraryFolder(folder) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Убрать")
                                }
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = onAddLibraryFolder,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Добавить папку")
                }
            }
        }
    }
}

@Composable
fun TorrentSettingsSubScreen(
    settings: AppSettings,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleWarmUpLocalDht: (Boolean) -> Unit = {},
    getLocalDhtStatus: () -> Pair<Boolean, Int> = { false to 0 },
    onSeedingModeChange: (TorrentSeedingMode) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var isIgnoringBatteryOpt by remember {
        mutableStateOf(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isIgnoringBatteryOpt = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isIgnoringBatteryOpt) {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                    },
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (isIgnoringBatteryOpt) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                            contentDescription = null,
                            tint = if (isIgnoringBatteryOpt) Color(0xFF43A047) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Загрузка при выключенном экране",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = if (isIgnoringBatteryOpt) {
                            "Ограничения батареи отключены — торренты продолжат скачиваться в фоне при засыпании телефона."
                        } else {
                            "Android может приостанавливать скачивание торрентов, когда экран выключен. Отключите оптимизацию батареи для RuBooks, чтобы загрузки не прерывались."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (!isIgnoringBatteryOpt) {
                        Button(
                            onClick = { BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Разрешить работу в фоне")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Открыть настройки батареи")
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Скачивать только по Wi-Fi",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Автоматически приостанавливать загрузку при переходе на мобильную сеть",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = settings.wifiOnly, onCheckedChange = onToggleWifiOnly)
                }
            }
        }

        item {
            var dhtStatus by remember { mutableStateOf(getLocalDhtStatus()) }
            androidx.compose.runtime.LaunchedEffect(settings.warmUpLocalDhtOnStart) {
                while (true) {
                    dhtStatus = getLocalDhtStatus()
                    kotlinx.coroutines.delay(2000L)
                }
            }
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Фоновый прогрев локального DHT",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Заранее подключается к узлам DHT, чтобы книги начинали качаться на телефоне без VPN за пару секунд. Автоматически засыпает при сворачивании (если нет активных загрузок). Если качаете только на сервер — можно выключить для экономии батареи.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val (dhtActive, dhtNodes) = dhtStatus
                        val dhtLabel = when {
                            dhtActive && dhtNodes > 0 -> "Локальный DHT: активно ($dhtNodes узлов)"
                            dhtActive -> "Локальный DHT: подключение к узлам…"
                            settings.warmUpLocalDhtOnStart -> "Локальный DHT: ожидание запуска"
                            else -> "Локальный DHT: отключён в фоне (включится при скачивании)"
                        }
                        Text(
                            text = dhtLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (dhtActive && dhtNodes > 0) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    Switch(checked = settings.warmUpLocalDhtOnStart, onCheckedChange = onToggleWarmUpLocalDht)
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Раздача после скачивания",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "По умолчанию раздача останавливается для экономии трафика и батареи. При желании можно разрешить раздачу на зарядке или по Wi-Fi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TorrentSeedingMode.entries.forEach { mode ->
                        val selected = settings.torrentSeedingMode == mode
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSeedingModeChange(mode) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RadioButton(selected = selected, onClick = { onSeedingModeChange(mode) })
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = mode.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                    Text(
                                        text = mode.subtitle,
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
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeneralSettingsSubScreen(
    settings: AppSettings,
    onToggleShowCovers: (Boolean) -> Unit,
    onToggleNetworkCoverBypass: (Boolean) -> Unit = {},
    onToggleWifiOnly: (Boolean) -> Unit,
    onSeederFreshnessChange: (Int) -> Unit,
    onExportSettings: () -> Unit,
    onImportSettings: () -> Unit,
    onExportDebugLog: () -> Unit,
    onReopenOnboarding: () -> Unit,
) {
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
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Показывать обложки", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "Если отключено, вместо обложек отображается заглушка без трафика",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = settings.showCovers, onCheckedChange = onToggleShowCovers)
                    }

                    if (settings.showCovers) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleNetworkCoverBypass(!settings.networkCoverBypass) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = settings.networkCoverBypass,
                                onCheckedChange = onToggleNetworkCoverBypass,
                            )
                            Spacer(Modifier.width(4.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Докачивать недостающие обложки по сети (обход 16 КБ)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "Если обложки нет в базе covers.db, загружать её чанками по 10 КБ с Referer (помогает для fastpic.org)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Торренты только по Wi-Fi", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "Не тратить мобильный трафик при загрузке на телефон",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = settings.wifiOnly, onCheckedChange = onToggleWifiOnly)
                    }

                    HorizontalDivider()

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Актуальность сидов",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "Через сколько часов бейдж сидов становится серым (устаревшим) до новой проверки",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                12 to "12 ч",
                                24 to "1 день",
                                72 to "3 дня",
                                168 to "7 дней",
                            ).forEach { (hours, title) ->
                                FilterChip(
                                    selected = settings.seederFreshnessHours == hours,
                                    onClick = { onSeederFreshnessChange(hours) },
                                    label = { Text(title) },
                                )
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
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Резервная копия и диагностика",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Экспорт и импорт серверов (с паролями), папок, фильтров, подписок, истории прослушиваний и оценок книг в JSON для полного переноса профиля на другой телефон. Отладочный лог помогает найти причину ошибок копирования и SMB.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = onExportSettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Экспорт JSON", maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onImportSettings,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Импорт JSON", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onExportDebugLog,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Экспорт отладочного лога (.log)")
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onReopenOnboarding),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Мастер первоначальной настройки",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Открыть пошаговую настройку папок и сервера заново",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AboutSettingsSubScreen(
    stats: CatalogStats,
    settings: AppSettings = AppSettings(),
    appUpdateState: com.rubooks.app.data.model.AppUpdateState = com.rubooks.app.data.model.AppUpdateState(),
    onCheckAppUpdate: () -> Unit = {},
    onDownloadAndInstallAppUpdate: () -> Unit = {},
    onInstallDownloadedApk: () -> Unit = {},
    onSetDeveloperModeEnabled: (Boolean) -> Unit = {},
    getDeveloperApkSmbPassword: () -> String = { "" },
    onSaveDeveloperApkSmbConfig: (useSmb: Boolean, uncPath: String, username: String, password: String, anonymous: Boolean) -> Unit = { _, _, _, _, _ -> },
    onTestDeveloperApkSmbFolder: (uncPath: String, username: String, password: String, anonymous: Boolean, onResult: (Boolean, String) -> Unit) -> Unit = { _, _, _, _, cb -> cb(false, "Недоступно") },
) {
    val nf = remember { NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU")) }
    val uriHandler = LocalUriHandler.current
    val githubUrl = "https://github.com/SaidAuita/RuBooks"
    var devTapCount by remember { mutableIntStateOf(0) }
    val isUsingDevSmb = settings.developerModeEnabled && settings.devApkUseSmb && settings.devApkSmbUnc.isNotBlank()

    var devUseSmb by remember(settings.devApkUseSmb, settings.developerModeEnabled) {
        mutableStateOf(settings.devApkUseSmb)
    }
    var devSmbUnc by remember(settings.devApkSmbUnc) {
        mutableStateOf(settings.devApkSmbUnc)
    }
    var devSmbUser by remember(settings.devApkSmbUsername) {
        mutableStateOf(settings.devApkSmbUsername)
    }
    var devSmbPwd by remember(settings.developerModeEnabled) {
        mutableStateOf(getDeveloperApkSmbPassword())
    }
    var devSmbAnon by remember(settings.devApkSmbAnonymous) {
        mutableStateOf(settings.devApkSmbAnonymous)
    }
    var devTestOk by remember { mutableStateOf<Boolean?>(null) }
    var devTestMessage by remember { mutableStateOf<String?>(null) }
    var devTesting by remember { mutableStateOf(false) }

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
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (isUsingDevSmb) "Обновление приложения (SMB разработчика)" else "Обновление приложения (GitHub)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Текущая версия: ${BuildConfig.VERSION_NAME} (сборка ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (settings.lastAppUpdateCheckMs > 0L) {
                        Text(
                            text = "Последняя проверка: ${SeederFreshnessHelper.formatDateTime(settings.lastAppUpdateCheckMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (appUpdateState.isDownloading) {
                        val total = appUpdateState.totalBytes.coerceAtLeast(1L)
                        val progress = (appUpdateState.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        Text(
                            text = "Скачивание ${appUpdateState.availableRelease?.apkName.orEmpty()}...",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "${(progress * 100).toInt()}% • ${formatBytes(appUpdateState.downloadedBytes)} / ${formatBytes(appUpdateState.totalBytes)} • ${formatBytes(appUpdateState.speedBytesPerSec)}/с",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val rel = appUpdateState.availableRelease
                        val updateGreenBg = Color(0xFF1B5E20).copy(alpha = 0.22f)
                        val updateGreenBorder = Color(0xFF4CAF50)
                        val updateGreenText = Color(0xFF66BB6A)
                        val updateBtnColor = Color(0xFF2E7D32)

                        if (appUpdateState.hasUpdate && rel != null) {
                            Surface(
                                color = updateGreenBg,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, updateGreenBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "Доступна новая версия ${rel.tagName} (${formatBytes(rel.apkSizeBytes)})",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = updateGreenText,
                                    )
                                    if (rel.releaseNotes.isNotBlank()) {
                                        Text(
                                            text = rel.releaseNotes,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            val readyPath = appUpdateState.downloadedApkPath
                            val hasLocalApk = !readyPath.isNullOrBlank() && java.io.File(readyPath).exists()
                            Button(
                                onClick = {
                                    if (hasLocalApk) onInstallDownloadedApk() else onDownloadAndInstallAppUpdate()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = updateBtnColor,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (hasLocalApk) {
                                        "Установить ${rel.tagName}"
                                    } else {
                                        "Скачать и установить ${rel.tagName}"
                                    },
                                )
                            }
                        } else {
                            appUpdateState.statusMessage?.let { msg ->
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        appUpdateState.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        OutlinedButton(
                            onClick = onCheckAppUpdate,
                            enabled = !appUpdateState.isChecking,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (appUpdateState.isChecking) "Проверяю..." else "Проверить обновление приложения")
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
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Rounded.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "RuBooks",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = "Версия: ${BuildConfig.VERSION_NAME} (сборка ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (!settings.developerModeEnabled) {
                                    val next = devTapCount + 1
                                    if (next >= 7) {
                                        devTapCount = 0
                                        onSetDeveloperModeEnabled(true)
                                    } else {
                                        devTapCount = next
                                    }
                                }
                            }
                            .padding(vertical = 2.dp),
                    )
                    if (!settings.developerModeEnabled && devTapCount in 2..6) {
                        Text(
                            text = "До открытия режима разработчика осталось нажатий: ${7 - devTapCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = "Автономный каталог аудиокниг, встроенный торрент-клиент, аудиоплеер и синхронизация с несколькими домашними или рабочими SMB-серверами.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .clickable {
                                runCatching { uriHandler.openUri(githubUrl) }
                            }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(
                            text = "Автор: GitHub (SaidAuita/RuBooks)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            textDecoration = TextDecoration.Underline,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Открыть GitHub",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = "Книг в локальной базе: ${nf.format(stats.totalBooks)}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = "Обложек в covers.db: ${nf.format(stats.coversDbCount)}",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        if (settings.developerModeEnabled) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Режим разработчика",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(
                                onClick = {
                                    devTapCount = 0
                                    onSetDeveloperModeEnabled(false)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) {
                                Text("Выключить", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Обновлять APK и базы из локальной SMB-папки",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = "Кнопки обновления APK, базы книг, обложек и патчей будут брать файлы напрямую из указанной шары по Wi‑Fi",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = devUseSmb,
                                onCheckedChange = { checked ->
                                    devUseSmb = checked
                                    onSaveDeveloperApkSmbConfig(checked, devSmbUnc, devSmbUser, devSmbPwd, devSmbAnon)
                                },
                            )
                        }
                        OutlinedTextField(
                            value = devSmbUnc,
                            onValueChange = { devSmbUnc = it },
                            label = { Text("SMB-путь к папке релизов") },
                            placeholder = { Text("\\\\PC\\share\\RuBooks\\releases") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { devSmbAnon = !devSmbAnon },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = devSmbAnon,
                                onCheckedChange = { devSmbAnon = it },
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Гостевой вход (без логина/пароля)", style = MaterialTheme.typography.bodySmall)
                        }
                        if (!devSmbAnon) {
                            OutlinedTextField(
                                value = devSmbUser,
                                onValueChange = { devSmbUser = it },
                                label = { Text("Логин SMB") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = devSmbPwd,
                                onValueChange = { devSmbPwd = it },
                                label = { Text("Пароль SMB") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        devTestMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (devTestOk == true) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    devTesting = true
                                    devTestMessage = "Проверяю SMB-папку..."
                                    onTestDeveloperApkSmbFolder(devSmbUnc, devSmbUser, devSmbPwd, devSmbAnon) { ok, msg ->
                                        devTesting = false
                                        devTestOk = ok
                                        devTestMessage = msg
                                        if (ok) {
                                            onSaveDeveloperApkSmbConfig(devUseSmb, devSmbUnc, devSmbUser, devSmbPwd, devSmbAnon)
                                        }
                                    }
                                },
                                enabled = !devTesting,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (devTesting) "Проверка..." else "Проверить", maxLines = 1)
                            }
                            Button(
                                onClick = {
                                    onSaveDeveloperApkSmbConfig(devUseSmb, devSmbUnc, devSmbUser, devSmbPwd, devSmbAnon)
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Сохранить", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
