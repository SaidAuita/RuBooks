package com.rubooks.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.rubooks.app.RuBooksApp
import com.rubooks.app.data.catalog.DescriptionSpanStyle
import com.rubooks.app.data.catalog.RichDescriptionParser
import com.rubooks.app.data.model.CoversQualityPreset
import com.rubooks.app.data.model.RemoteCatalogReleaseInfo
import com.rubooks.app.data.model.ServerBookSortOrder
import com.rubooks.app.data.model.SmbCopyProgress

val LocalShowCovers = compositionLocalOf { true }

@Composable
fun BookCoverImage(
    model: Any?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
) {
    val shape = RoundedCornerShape(cornerRadius)
    val showCovers = LocalShowCovers.current
    if (!showCovers || model == null) {
        CoverPlaceholder(modifier = modifier.clip(shape))
    } else {
        val context = LocalContext.current
        val imageLoader: ImageLoader = remember(context) {
            (context.applicationContext as RuBooksApp).container.imageLoader
        }
        val painter = rememberAsyncImagePainter(
            model = model,
            imageLoader = imageLoader,
            contentScale = ContentScale.Crop,
        )
        val painterState by painter.state.collectAsState()
        if (painterState is AsyncImagePainter.State.Success) {
            Image(
                painter = painter,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = modifier.clip(shape),
            )
        } else {
            CoverPlaceholder(modifier = modifier.clip(shape))
        }
    }
}

@Composable
private fun CoverPlaceholder(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.MenuBook,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        )
    }
}

@Composable
fun SeedersBadge(
    seeders: Int,
    leechers: Int? = null,
    isFresh: Boolean = true,
    isChecking: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val pulseAlpha = if (isChecking) {
        val transition = rememberInfiniteTransition(label = "seeder_pulse")
        val anim by transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(550),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "alpha",
        )
        anim
    } else {
        1f
    }

    val bgColor = when {
        isChecking -> Color(0xFFFFB300).copy(alpha = 0.28f * pulseAlpha)
        !isFresh -> MaterialTheme.colorScheme.surfaceVariant
        seeders > 0 -> Color(0xFF1B5E20).copy(alpha = 0.16f)
        else -> Color(0xFFD32F2F).copy(alpha = 0.16f)
    }
    val textColor = when {
        isChecking -> Color(0xFFFFCA28).copy(alpha = 0.65f + 0.35f * pulseAlpha)
        !isFresh -> MaterialTheme.colorScheme.onSurfaceVariant
        seeders > 0 -> Color(0xFF2E7D32)
        else -> Color(0xFFE53935)
    }
    val label = when {
        leechers == null || leechers < 0 -> if (seeders >= 30) "пиров 30+" else "пиров $seeders"
        else -> "↑$seeders ↓$leechers"
    }
    val clickableModifier = if (onClick != null) {
        modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    } else {
        modifier
    }
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        modifier = clickableModifier,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (onClick != null) 9.dp else 7.dp,
                vertical = if (onClick != null) 4.dp else 3.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (isChecking) {
                CircularProgressIndicator(
                    color = textColor,
                    strokeWidth = 1.8.dp,
                    modifier = Modifier.size(11.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                text = label,
                color = textColor,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 Б"
    val kb = 1024.0
    val mb = kb * 1024
    val gb = mb * 1024
    return when {
        bytes >= gb -> String.format("%.2f ГБ", bytes / gb)
        bytes >= mb -> String.format("%.1f МБ", bytes / mb)
        bytes >= kb -> String.format("%.0f КБ", bytes / kb)
        else -> "$bytes Б"
    }
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
}

@Composable
fun FormattedDescriptionText(
    rawText: String,
    modifier: Modifier = Modifier,
) {
    val tokens = remember(rawText) { RichDescriptionParser.tokenize(rawText) }
    val accentColor = MaterialTheme.colorScheme.primary
    val boldColor = MaterialTheme.colorScheme.onSurface
    val bodyColor = MaterialTheme.colorScheme.onSurfaceVariant
    val baseStyle = MaterialTheme.typography.bodySmall

    val annotated = remember(tokens, accentColor, boldColor, bodyColor) {
        buildAnnotatedString {
            for (token in tokens) {
                when (token.style) {
                    DescriptionSpanStyle.NORMAL -> {
                        withStyle(SpanStyle(color = bodyColor)) {
                            append(token.text)
                        }
                    }
                    DescriptionSpanStyle.BOLD -> {
                        withStyle(SpanStyle(color = boldColor, fontWeight = FontWeight.Bold)) {
                            append(token.text)
                        }
                    }
                    DescriptionSpanStyle.BOLD_ACCENT -> {
                        withStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Bold)) {
                            append(token.text)
                        }
                    }
                    DescriptionSpanStyle.ITALIC -> {
                        withStyle(SpanStyle(color = bodyColor.copy(alpha = 0.88f), fontStyle = FontStyle.Italic)) {
                            append(token.text)
                        }
                    }
                    DescriptionSpanStyle.BULLET_MARKER -> {
                        withStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Bold)) {
                            append(token.text)
                        }
                    }
                }
            }
        }
    }

    Text(
        text = annotated,
        style = baseStyle,
        modifier = modifier,
    )
}

fun formatSmbCopyStatus(job: SmbCopyProgress): String {
    if (job.copiedBytes <= 0L && job.filesDone == 0) {
        return "Подключаюсь к серверу (${job.totalFiles} ф.)..."
    }
    val pct = (job.progress * 100).toInt()
    val speed = if (job.speedBytesPerSec > 0L) " • ${formatBytes(job.speedBytesPerSec)}/с" else ""
    return "Копирование: $pct% (${formatBytes(job.copiedBytes)} / ${formatBytes(job.totalBytes)})$speed"
}

@Composable
fun ServerBooksFilterBar(
    onlyFolders: Boolean,
    sortOrder: ServerBookSortOrder,
    sortAscending: Boolean = false,
    onOnlyFoldersChange: (Boolean) -> Unit,
    onSortOrderChange: (ServerBookSortOrder) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeGreenBg = Color(0xFF2E7D32)
    val activeGreenBorder = Color(0xFF4CAF50)
    val greenChipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = activeGreenBg,
        selectedLabelColor = Color.White,
        selectedLeadingIconColor = Color.White,
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = onlyFolders,
            onClick = { onOnlyFoldersChange(!onlyFolders) },
            colors = greenChipColors,
            border = FilterChipDefaults.filterChipBorder(
                enabled = true,
                selected = onlyFolders,
                selectedBorderColor = activeGreenBorder,
                selectedBorderWidth = 1.dp,
            ),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            label = { Text("Только папки", maxLines = 1) },
        )
        ServerBookSortOrder.entries.forEach { order ->
            val isSelected = sortOrder == order
            val labelText = if (order == ServerBookSortOrder.RECENT && isSelected && sortAscending) {
                "Сначала старые"
            } else {
                order.label
            }
            FilterChip(
                selected = false,
                onClick = { onSortOrderChange(order) },
                colors = FilterChipDefaults.filterChipColors(
                    labelColor = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    iconColor = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.outline
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                    },
                ),
                leadingIcon = if (isSelected) {
                    {
                        Icon(
                            imageVector = if (sortAscending) Icons.Rounded.ArrowUpward else Icons.Rounded.ArrowDownward,
                            contentDescription = if (sortAscending) "По возрастанию" else "По убыванию",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                } else {
                    null
                },
                label = {
                    Text(
                        text = labelText,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                },
            )
        }
    }
}

@Composable
fun CoversQualitySelector(
    selected: CoversQualityPreset,
    release: RemoteCatalogReleaseInfo? = null,
    onSelect: (CoversQualityPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CoversQualityPreset.entries.forEach { preset ->
            val isSelected = selected == preset
            val titleShort = if (preset == CoversQualityPreset.STANDARD) "Стандарт" else "HiRes"
            val pxShort = if (preset == CoversQualityPreset.STANDARD) "240 px" else "400 px"
            val sizeLabel = when (val asset = release?.coversAssetFor(preset)) {
                null -> if (release != null && preset == CoversQualityPreset.HIGH_RES) {
                    "локально"
                } else {
                    preset.approxSizeLabel
                }
                else -> if (asset.second > 0L) formatBytes(asset.second) else preset.approxSizeLabel
            }
            val shape = RoundedCornerShape(12.dp)
            Surface(
                shape = shape,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    Color.Transparent
                },
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                    },
                ),
                modifier = Modifier
                    .weight(1f)
                    .clip(shape)
                    .clickable { onSelect(preset) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    androidx.compose.foundation.layout.Column {
                        Text(
                            text = titleShort,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                        )
                        Text(
                            text = "$pxShort • $sizeLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
