package com.rubooks.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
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
import coil3.compose.SubcomposeAsyncImage
import com.rubooks.app.RuBooksApp
import com.rubooks.app.data.catalog.DescriptionSpanStyle
import com.rubooks.app.data.catalog.RichDescriptionParser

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
        val imageLoader: ImageLoader = (LocalContext.current.applicationContext as RuBooksApp).container.imageLoader
        SubcomposeAsyncImage(
            model = model,
            contentDescription = contentDescription,
            imageLoader = imageLoader,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(shape),
            loading = { CoverPlaceholder(Modifier.fillMaxSize()) },
            error = { CoverPlaceholder(Modifier.fillMaxSize()) },
        )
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
    modifier: Modifier = Modifier,
) {
    val bgColor = when {
        !isFresh -> MaterialTheme.colorScheme.surfaceVariant
        seeders > 0 -> Color(0xFF1B5E20).copy(alpha = 0.16f)
        else -> Color(0xFFD32F2F).copy(alpha = 0.16f)
    }
    val textColor = when {
        !isFresh -> MaterialTheme.colorScheme.onSurfaceVariant
        seeders > 0 -> Color(0xFF2E7D32)
        else -> Color(0xFFE53935)
    }
    val label = if (leechers != null) "↑$seeders ↓$leechers" else "↑$seeders"
    Surface(
        color = bgColor,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier,
    ) {
        Text(
            text = label,
            color = textColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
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
    val tokens = RichDescriptionParser.tokenize(rawText)
    val accentColor = MaterialTheme.colorScheme.primary
    val boldColor = MaterialTheme.colorScheme.onSurface
    val bodyColor = MaterialTheme.colorScheme.onSurfaceVariant
    val baseStyle = MaterialTheme.typography.bodySmall

    val annotated = buildAnnotatedString {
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

    Text(
        text = annotated,
        style = baseStyle,
        modifier = modifier,
    )
}
