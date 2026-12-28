package com.rubooks.app.ui.screens

import android.media.MediaMetadataRetriever
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.LocalChapter
import com.rubooks.app.player.BookProgressHelper
import com.rubooks.app.player.PlayerUiState
import com.rubooks.app.ui.components.BookCoverImage
import com.rubooks.app.ui.components.InteractiveStarRatingRow
import com.rubooks.app.ui.components.LocalBookRatingsUi
import com.rubooks.app.ui.components.formatBytes
import com.rubooks.app.ui.components.formatDurationMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun MiniPlayerBar(
    state: PlayerUiState,
    onTogglePlay: () -> Unit,
    onOpenFullPlayer: () -> Unit,
) {
    if (!state.hasActiveBook) return
    val progress = if (state.durationMs > 0L) {
        (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenFullPlayer),
    ) {
        Column {
            if (state.isBuffering || state.smbTelemetry.isConnecting) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp))
            } else {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(2.dp))
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BookCoverImage(
                    model = state.coverModel,
                    contentDescription = state.title,
                    modifier = Modifier.size(42.dp),
                    cornerRadius = 6.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = when {
                        state.smbTelemetry.isConnecting -> "Подключение по Wi-Fi..."
                        state.isBuffering && state.isSmbStream -> {
                            val spd = if (state.smbTelemetry.speedBytesPerSec > 0L) " • ${formatBytes(state.smbTelemetry.speedBytesPerSec)}/с" else ""
                            "Загрузка Wi-Fi$spd"
                        }
                        state.performer.isNotBlank() -> "${state.performer} • ${state.currentChapterTitle}"
                        else -> state.currentChapterTitle.ifBlank { "Глава ${state.currentChapterIndex + 1}" }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.isBuffering) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (state.isBuffering || state.smbTelemetry.isConnecting) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                IconButton(onClick = onTogglePlay) {
                    Icon(
                        imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "Play/Pause",
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullPlayerSheet(
    state: PlayerUiState,
    onDismiss: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit,
    onSelectChapter: (Int) -> Unit,
    onCycleSpeed: () -> Unit,
    onSetSleepTimerMinutes: (Int) -> Unit,
    onSetSleepEndOfChapter: (Boolean) -> Unit,
    onSetVolumePercent: (Int) -> Unit,
) {
    var showChaptersFullscreen by remember { mutableStateOf(false) }
    var showSleepDialog by remember { mutableStateOf(false) }
    var showVolumeDialog by remember { mutableStateOf(false) }

    val bookStats = remember(state.chapters, state.currentChapterIndex, state.positionMs, state.durationMs) {
        state.bookProgress()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Свернуть плеер",
                            modifier = Modifier.size(28.dp),
                        )
                    }

                    val sleepActive = state.sleepRemainingSec > 0 || state.sleepEndOfChapter
                    Surface(
                        color = if (sleepActive) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { showSleepDialog = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Bedtime,
                                contentDescription = "Таймер сна",
                                tint = if (sleepActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            if (state.sleepRemainingSec > 0) {
                                val m = state.sleepRemainingSec / 60
                                val s = state.sleepRemainingSec % 60
                                Text(
                                    text = String.format("%d:%02d", m, s),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            } else if (state.sleepEndOfChapter) {
                                Text(
                                    text = "До гл.",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }

                    Surface(
                        color = Color.Transparent,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { showVolumeDialog = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (state.volumePercent == 0) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "Громкость",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "${state.volumePercent}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (state.codecLabel.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (state.isSmbStream) {
                                    Icon(
                                        imageVector = Icons.Rounded.Wifi,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    text = state.codecLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    // Single compact speed pill: tap to cycle cleanly through speeds
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.clickable { onCycleSpeed() },
                    ) {
                        val speedStr = if (state.playbackSpeed % 1f == 0f) {
                            "${state.playbackSpeed.toInt()}.0x"
                        } else {
                            "${state.playbackSpeed}x"
                        }
                        Text(
                            text = speedStr,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Title + Author + Чтец + Overall Book Progress
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.performer.isNotBlank() || state.author.isNotBlank()) {
                val creditLine = buildString {
                    if (state.author.isNotBlank()) append(state.author)
                    if (state.performer.isNotBlank()) {
                        if (isNotEmpty()) append(" • ")
                        append("Читает: ${state.performer}")
                    }
                }
                Text(
                    text = creditLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            LinearProgressIndicator(
                progress = { (bookStats.percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
            )
            val bookMetaLine = if (bookStats.estimatedTotalMs > 0L) {
                "Прочитано ${formatDurationMs(bookStats.estimatedReadMs)} из ${formatDurationMs(bookStats.estimatedTotalMs)} (${bookStats.percent}%) • Осталось ${formatDurationMs(bookStats.estimatedRemainingMs)}"
            } else {
                "Глава ${state.currentChapterIndex + 1} из ${state.chapters.size} • ${bookStats.percent}%"
            }
                Text(
                    text = bookMetaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                } // end top title/progress Column

                // 3. Cover + Live Wi-Fi SMB Buffering Overlay + Stars below cover
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val ratingsUi = LocalBookRatingsUi.current
                    val reservedForStars = if (ratingsUi.showRatings) 34.dp else 0.dp
                    val coverSide = minOf(maxWidth * 0.94f, (maxHeight - reservedForStars) * 0.94f).coerceIn(160.dp, 400.dp)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            BookCoverImage(
                                model = state.coverModel,
                                contentDescription = state.title,
                                modifier = Modifier.size(coverSide),
                                cornerRadius = 20.dp,
                            )
                            if (state.isBuffering || state.smbTelemetry.isConnecting) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.65f),
                                    shape = CircleShape,
                                    modifier = Modifier.size(64.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(
                                            color = Color.White,
                                            modifier = Modifier.size(34.dp),
                                            strokeWidth = 3.dp,
                                        )
                                    }
                                }
                            }
                        }
                        if (ratingsUi.showRatings && state.title.isNotBlank()) {
                            val playerTarget = remember(state.activeBookId, state.title, state.author, state.performer) {
                                BookRatingTarget.fromPlayerState(state)
                            }
                            val currentRating = ratingsUi.lookup.resolve(playerTarget)?.rating ?: 0
                            InteractiveStarRatingRow(
                                rating = currentRating,
                                onSelectRating = { star ->
                                    if (star == currentRating) {
                                        ratingsUi.onOpenRateDialog(playerTarget)
                                    } else {
                                        ratingsUi.onSaveRating(playerTarget, star, System.currentTimeMillis())
                                    }
                                },
                                onLongClick = { ratingsUi.onOpenRateDialog(playerTarget) },
                                starSize = 24.dp,
                                spacing = 6.dp,
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {

            // Wi-Fi / Streaming Telemetry or Error Banner
            if (!state.playerError.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = state.playerError,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            } else if (state.isSmbStream && (state.isBuffering || state.smbTelemetry.isConnecting || state.smbTelemetry.isTransferring)) {
                val tel = state.smbTelemetry
                val statusMsg = when {
                    tel.isConnecting -> "Подключение к SMB-серверу..."
                    tel.totalBytes > 0L && tel.bytesRead > 0L -> {
                        val pct = ((tel.bytesRead * 100L) / tel.totalBytes).toInt().coerceIn(0, 100)
                        val spd = if (tel.speedBytesPerSec > 0L) " • ${formatBytes(tel.speedBytesPerSec)}/с" else ""
                        "Wi-Fi SMB: $pct% (${formatBytes(tel.bytesRead)} / ${formatBytes(tel.totalBytes)})$spd"
                    }
                    state.isBuffering -> "Буферизация аудиопотока по Wi-Fi (${(state.bufferedFraction * 100).toInt()}%)..."
                    else -> "Поток Wi-Fi SMB активен (${formatBytes(tel.speedBytesPerSec)}/с)"
                }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (state.isBuffering || tel.isConnecting) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                        Text(
                            text = statusMsg,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else if (state.isIncompleteTorrent) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = "Скачана не полностью • готовых глав: ${state.chapters.size}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            // 4. Chapter Selector Bar: ◀ [ Chapter Title ⌄ ] ▶ (Tap center for fullscreen dialog)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = { if (state.currentChapterIndex > 0) onSelectChapter(state.currentChapterIndex - 1) },
                    enabled = state.currentChapterIndex > 0,
                ) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Предыдущая глава")
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { showChaptersFullscreen = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = state.currentChapterTitle.ifBlank { "Глава ${state.currentChapterIndex + 1}" },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = "Список глав",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                IconButton(
                    onClick = {
                        if (state.currentChapterIndex < state.chapters.lastIndex) {
                            onSelectChapter(state.currentChapterIndex + 1)
                        }
                    },
                    enabled = state.currentChapterIndex < state.chapters.lastIndex,
                ) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Следующая глава")
                }
            }

            // 5. Chapter Scrubber + Buffered Indicator
            val dur = state.durationMs.coerceAtLeast(1L)
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = (state.positionMs.toFloat() / dur).coerceIn(0f, 1f),
                    onValueChange = { frac -> onSeekTo((frac * dur).toLong()) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.isSmbStream && state.bufferedFraction > 0f) {
                    LinearProgressIndicator(
                        progress = { state.bufferedFraction },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f),
                        trackColor = Color.Transparent,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatDurationMs(state.positionMs), style = MaterialTheme.typography.labelSmall)
                    val remainMs = (state.durationMs - state.positionMs).coerceAtLeast(0L)
                    val rightLabel = if (state.durationMs > 0L) "-${formatDurationMs(remainMs)} / ${formatDurationMs(state.durationMs)}" else "--:--"
                    Text(rightLabel, style = MaterialTheme.typography.labelSmall)
                }
            }

            // 6. Transport Controls: -1м | -10с | ▶/⏸ | +10с | +1м
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSeekRelative(-60_000L) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Rounded.FastRewind, contentDescription = "-1 мин", modifier = Modifier.size(28.dp))
                    Text("1 м", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { onSeekRelative(-10_000L) }) {
                    Icon(Icons.Rounded.Replay10, contentDescription = "-10с", modifier = Modifier.size(30.dp))
                }
                FilledIconButton(
                    onClick = onTogglePlay,
                    modifier = Modifier.size(60.dp),
                ) {
                    if (state.isBuffering || state.smbTelemetry.isConnecting) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(26.dp),
                            strokeWidth = 2.5.dp,
                        )
                    } else {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "Play/Pause",
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                IconButton(onClick = { onSeekRelative(10_000L) }) {
                    Icon(Icons.Rounded.Forward10, contentDescription = "+10с", modifier = Modifier.size(30.dp))
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSeekRelative(60_000L) }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Icon(Icons.Rounded.FastForward, contentDescription = "+1 мин", modifier = Modifier.size(28.dp))
                Text("1 м", style = MaterialTheme.typography.labelSmall)
                }
            }
            } // end bottom controls Column
        }
        }
    }

    if (showChaptersFullscreen) {
        FullscreenChapterPickerDialog(
            chapters = state.chapters,
            currentChapterIndex = state.currentChapterIndex,
            currentChapterDurationMs = state.durationMs,
            onSelect = { idx ->
                onSelectChapter(idx)
                showChaptersFullscreen = false
            },
            onDismiss = { showChaptersFullscreen = false },
        )
    }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("Таймер засыпания") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        0 to "Отключить",
                        15 to "Через 15 минут",
                        30 to "Через 30 минут",
                        45 to "Через 45 минут",
                        60 to "Через 60 минут",
                    ).forEach { (mins, label) ->
                        TextButton(
                            onClick = {
                                onSetSleepTimerMinutes(mins)
                                showSleepDialog = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(label, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    HorizontalDivider()
                    TextButton(
                        onClick = {
                            onSetSleepEndOfChapter(true)
                            showSleepDialog = false
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("До конца текущей главы", modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepDialog = false }) {
                    Text("Закрыть")
                }
            },
        )
    }

    if (showVolumeDialog) {
        AlertDialog(
            onDismissRequest = { showVolumeDialog = false },
            title = { Text("Громкость (${state.volumePercent}%)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Slider(
                        value = state.volumePercent / 100f,
                        onValueChange = { frac -> onSetVolumePercent((frac * 100).toInt()) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(onClick = { onSetVolumePercent(0) }) { Text("Без звука") }
                        TextButton(onClick = { onSetVolumePercent(50) }) { Text("50%") }
                        TextButton(onClick = { onSetVolumePercent(100) }) { Text("100%") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVolumeDialog = false }) {
                    Text("Готово")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FullscreenChapterPickerDialog(
    chapters: List<LocalChapter>,
    currentChapterIndex: Int,
    currentChapterDurationMs: Long,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentChapterIndex - 2).coerceAtLeast(0))
    val exactDurations = remember(chapters) { mutableStateMapOf<Int, Long>() }

    // Для локальных аудиофайлов (не SMB) в фоне быстро считываем точные длительности из заголовков
    LaunchedEffect(chapters) {
        val localIndices = chapters.indices.filter { idx ->
            val path = chapters[idx].filePath
            path.isNotBlank() && !path.contains("://")
        }
        if (localIndices.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                for (idx in localIndices) {
                    if (chapters[idx].durationMs > 0L) continue
                    val f = File(chapters[idx].filePath)
                    if (!f.exists() || !f.isFile) continue
                    val durMs = runCatching {
                        retriever.setDataSource(f.absolutePath)
                        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    }.getOrDefault(0L)
                    if (durMs > 0L) {
                        withContext(Dispatchers.Main) {
                            exactDurations[idx] = durMs
                        }
                    }
                }
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    val totalDurationMs = remember(chapters, currentChapterIndex, currentChapterDurationMs, exactDurations.size) {
        var sum = 0L
        var anyKnown = false
        for (i in chapters.indices) {
            val (d, _) = BookProgressHelper.estimateChapterDurationMs(
                chapter = chapters[i],
                chapterIndex = i,
                chapters = chapters,
                currentIndex = currentChapterIndex,
                currentDurationMs = currentChapterDurationMs,
                exactDurationsMs = exactDurations,
            )
            if (d > 0L) {
                sum += d
                anyKnown = true
            }
        }
        if (anyKnown) sum else 0L
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                TopAppBar(
                    title = {
                        val header = if (totalDurationMs > 0L) {
                            "Выбор главы (${chapters.size}) • ${formatDurationMs(totalDurationMs)}"
                        } else {
                            "Выбор главы (${chapters.size})"
                        }
                        Text(header, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Закрыть")
                        }
                    },
                )
            },
        ) { innerPadding ->
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                itemsIndexed(chapters) { idx, ch ->
                    val active = idx == currentChapterIndex
                    val (durMs, isExact) = BookProgressHelper.estimateChapterDurationMs(
                        chapter = ch,
                        chapterIndex = idx,
                        chapters = chapters,
                        currentIndex = currentChapterIndex,
                        currentDurationMs = currentChapterDurationMs,
                        exactDurationsMs = exactDurations,
                    )
                    val trailingText = when {
                        durMs > 0L && isExact -> formatDurationMs(durMs)
                        durMs > 0L -> "~${formatDurationMs(durMs)}"
                        else -> formatBytes(ch.sizeBytes)
                    }
                    Surface(
                        color = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else Color.Transparent,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(idx) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${idx + 1}. ${ch.title}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = trailingText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }
}
