package com.rubooks.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rubooks.app.data.library.CatalogUpdateLogEntry
import com.rubooks.app.data.model.CatalogBook
import com.rubooks.app.data.model.CatalogStats
import com.rubooks.app.data.model.SeederFreshnessHelper
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogUpdateHistoryDialog(
    stats: CatalogStats,
    logs: List<CatalogUpdateLogEntry>,
    loadBooksByIds: suspend (List<String>) -> List<CatalogBook>,
    loadLatestBaseBooks: suspend (Int) -> List<CatalogBook>,
    onCheckCatalogUpdate: () -> Unit = {},
    onOpenBook: (CatalogBook) -> Unit,
    onDismiss: () -> Unit,
) {
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.forLanguageTag("ru-RU")) }
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru-RU")) }

    val expandedIds = remember { mutableStateMapOf<Long, Boolean>() }
    val loadedLogBooks = remember { mutableStateMapOf<Long, List<CatalogBook>>() }
    val loadingLogIds = remember { mutableStateMapOf<Long, Boolean>() }

    var showLatestBaseExpanded by remember { mutableStateOf(logs.isEmpty()) }
    var latestBaseBooks by remember { mutableStateOf<List<CatalogBook>?>(null) }
    var isLoadingLatestBase by remember { mutableStateOf(false) }

    LaunchedEffect(showLatestBaseExpanded) {
        if (showLatestBaseExpanded && latestBaseBooks == null && !isLoadingLatestBase) {
            isLoadingLatestBase = true
            latestBaseBooks = runCatching { loadLatestBaseBooks(100) }.getOrDefault(emptyList())
            isLoadingLatestBase = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = {
                            Text(
                                text = "История обновлений",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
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
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "base_summary") {
                        val builtMs = remember(stats.builtAt) { SeederFreshnessHelper.parseIsoTimestampMs(stats.builtAt) }
                        val builtLabel = if (builtMs > 0L) dateFmt.format(Date(builtMs)) else stats.builtAt.orEmpty().ifBlank { "—" }
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Update,
                                        contentDescription = null,
                                        tint = Color(0xFF66BB6A),
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = "Текущая база каталога",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Text(
                                    text = "Книг: ${numFmt.format(stats.totalBooks)} • Обложек: ${numFmt.format(stats.coversDbCount)}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    text = "Актуальность базы: $builtLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onCheckCatalogUpdate()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Проверить обновление")
                                }
                            }
                        }
                    }

                    if (logs.isNotEmpty()) {
                        item(key = "logs_header") {
                            Text(
                                text = "Установленные обновления (${logs.size})",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }

                        items(logs, key = { "log_${it.id}" }) { entry ->
                            val isExpanded = expandedIds[entry.id] == true
                            val books = loadedLogBooks[entry.id]
                            val isLoading = loadingLogIds[entry.id] == true

                            LaunchedEffect(isExpanded, entry.id) {
                                if (isExpanded && books == null && !isLoading && entry.sampleTopicIds.isNotEmpty()) {
                                    loadingLogIds[entry.id] = true
                                    loadedLogBooks[entry.id] = runCatching {
                                        loadBooksByIds(entry.sampleTopicIds)
                                    }.getOrDefault(emptyList())
                                    loadingLogIds[entry.id] = false
                                }
                            }

                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { expandedIds[entry.id] = !isExpanded }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(
                                                    text = entry.updateTag.ifBlank { "Обновление" },
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = "+${numFmt.format(entry.addedCount)} книг",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = Color(0xFF66BB6A),
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                            val dt = if (entry.appliedAtMs > 0L) dateFmt.format(Date(entry.appliedAtMs)) else "—"
                                            Text(
                                                text = "$dt • всего в базе: ${numFmt.format(entry.totalBooks)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Icon(
                                            imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = if (isExpanded) "Свернуть" else "Развернуть",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }

                                    if (isExpanded) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                        when {
                                            isLoading -> {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(16.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                                }
                                            }
                                            books.isNullOrEmpty() -> {
                                                Text(
                                                    text = if (entry.addedCount == 0) {
                                                        "Обновлены метаданные существующих книг (новых книг: 0)."
                                                    } else {
                                                        "Список книг для этого обновления недоступен."
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(12.dp),
                                                )
                                            }
                                            else -> {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                                ) {
                                                    books.forEachIndexed { idx, book ->
                                                        CompactUpdateBookRow(
                                                            book = book,
                                                            onClick = {
                                                                onDismiss()
                                                                onOpenBook(book)
                                                            },
                                                        )
                                                        if (idx < books.lastIndex) {
                                                            HorizontalDivider(
                                                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                                            )
                                                        }
                                                    }
                                                    if (entry.addedCount > books.size) {
                                                        Text(
                                                            text = "Показаны первые ${books.size} из ${numFmt.format(entry.addedCount)} добавленных книг.",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp),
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

                    item(key = "latest_base_card") {
                        Card(
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showLatestBaseExpanded = !showLatestBaseExpanded }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "Последние поступления в базе",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = "Показано до 100 самых свежих книг из текущего каталога",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Icon(
                                        imageVector = if (showLatestBaseExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        contentDescription = if (showLatestBaseExpanded) "Свернуть" else "Развернуть",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }

                                if (showLatestBaseExpanded) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    val list = latestBaseBooks
                                    when {
                                        isLoadingLatestBase -> {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(16.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                            }
                                        }
                                        list.isNullOrEmpty() -> {
                                            Text(
                                                text = "Каталог пока не загружен.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(12.dp),
                                            )
                                        }
                                        else -> {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                            ) {
                                                list.forEachIndexed { idx, book ->
                                                    CompactUpdateBookRow(
                                                        book = book,
                                                        onClick = {
                                                            onDismiss()
                                                            onOpenBook(book)
                                                        },
                                                    )
                                                    if (idx < list.lastIndex) {
                                                        HorizontalDivider(
                                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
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
                }
            }
        }
    }
}

@Composable
private fun CompactUpdateBookRow(
    book: CatalogBook,
    onClick: () -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val authorGreen = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = book.title,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
        )
        val hasMeta = book.author.isNotBlank() || book.performer.isNotBlank() || book.registered.isNotBlank()
        if (hasMeta) {
            val metaText = buildAnnotatedString {
                if (book.author.isNotBlank()) {
                    withStyle(SpanStyle(color = authorGreen, fontWeight = FontWeight.Medium)) {
                        append(book.author)
                    }
                }
                if (book.performer.isNotBlank()) {
                    if (length > 0) {
                        withStyle(SpanStyle(color = mutedColor)) { append(" • ") }
                    }
                    withStyle(SpanStyle(color = mutedColor)) { append(book.performer) }
                }
                if (book.registered.isNotBlank()) {
                    if (length > 0) {
                        withStyle(SpanStyle(color = mutedColor)) { append(" • ") }
                    }
                    withStyle(SpanStyle(color = mutedColor)) { append(book.registered) }
                }
            }
            Text(
                text = metaText,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
