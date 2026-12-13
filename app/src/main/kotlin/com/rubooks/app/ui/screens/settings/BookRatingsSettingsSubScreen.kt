package com.rubooks.app.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.model.BookRatingRecord
import com.rubooks.app.data.model.BookRatingTarget
import com.rubooks.app.data.model.BookRatingsExportFormat
import com.rubooks.app.data.model.BookRatingsSortOrder
import com.rubooks.app.ui.components.BookCoverImage
import com.rubooks.app.ui.components.ExpandableBookTitle
import com.rubooks.app.ui.components.InteractiveStarRatingRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BookRatingsSettingsSubScreen(
    ratings: List<BookRatingRecord>,
    showBookRatings: Boolean,
    expandTitlesByDefault: Boolean = false,
    onToggleShowBookRatings: (Boolean) -> Unit,
    resolveCoverModel: (BookRatingRecord) -> Any?,
    onChangeRating: (BookRatingRecord, Int) -> Unit,
    onOpenEditRatingDialog: (BookRatingRecord, Any?) -> Unit,
    onDeleteRating: (String) -> Unit,
    onClearAllRatings: () -> Unit,
    onOpenBookInCatalog: (BookRatingRecord) -> Unit,
    onSaveLlmExport: (BookRatingsExportFormat) -> Unit,
    onShareLlmExport: (BookRatingsExportFormat) -> Unit,
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedStarFilter by rememberSaveable { mutableIntStateOf(0) } // 0 = все, 1..5 = конкретная оценка
    var sortOrder by rememberSaveable { mutableStateOf(BookRatingsSortOrder.RECENT_RATED) }
    var selectedExportFormat by rememberSaveable { mutableStateOf(BookRatingsExportFormat.MARKDOWN) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var pendingDeleteRecord by remember { mutableStateOf<BookRatingRecord?>(null) }

    val isDark = isSystemInDarkTheme()
    val listenedGreen = if (isDark) Color(0xFF81C784) else Color(0xFF2E7D32)
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy", Locale.forLanguageTag("ru-RU")) }

    val countsByStar = remember(ratings) {
        (1..5).associateWith { star -> ratings.count { it.rating == star } }
    }

    val filteredRatings = remember(ratings, searchQuery, selectedStarFilter, sortOrder) {
        val qTokens = searchQuery.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        val base = ratings.filter { rec ->
            val starOk = selectedStarFilter == 0 || rec.rating == selectedStarFilter
            if (!starOk) return@filter false
            if (qTokens.isEmpty()) return@filter true
            val hay = buildString {
                append(rec.title).append(' ')
                append(rec.author).append(' ')
                append(rec.performer).append(' ')
                append(rec.genres).append(' ')
                append(rec.series)
            }.lowercase(Locale.ROOT)
            qTokens.all { hay.contains(it) }
        }
        when (sortOrder) {
            BookRatingsSortOrder.RECENT_RATED ->
                base.sortedByDescending { it.updatedAtMs.coerceAtLeast(it.ratedAtMs) }
            BookRatingsSortOrder.RECENT_LISTENED ->
                base.sortedWith(
                    compareByDescending<BookRatingRecord> { it.listenedAtMs > 0L }
                        .thenByDescending { it.listenedAtMs }
                        .thenByDescending { it.updatedAtMs },
                )
            BookRatingsSortOrder.RATING_DESC ->
                base.sortedWith(
                    compareByDescending<BookRatingRecord> { it.rating }
                        .thenByDescending { it.updatedAtMs },
                )
            BookRatingsSortOrder.RATING_ASC ->
                base.sortedWith(
                    compareBy<BookRatingRecord> { it.rating }
                        .thenByDescending { it.updatedAtMs },
                )
            BookRatingsSortOrder.AUTHOR ->
                base.sortedWith(
                    compareBy<BookRatingRecord> { it.author.ifBlank { "яяя" }.lowercase(Locale.ROOT) }
                        .thenBy { it.title.lowercase(Locale.ROOT) },
                )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Отображение звёздочек под обложками
        item(key = "ratings_toggle_card") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onToggleShowBookRatings(!showBookRatings) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Показывать звёздочки ниже обложек",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Во всех разделах (Каталог, Мои книги, Сервер, Загрузки, История). Долгий тап по звёздочкам в списке открывает окно оценки.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = showBookRatings,
                        onCheckedChange = onToggleShowBookRatings,
                    )
                }
            }
        }

        // 2. Экспорт сжатого профиля для LLM (2 формата на выбор)
        item(key = "ratings_llm_export_card") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = Color(0xFFFFC107),
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = "Экспорт вкусов для ИИ (LLM)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "Сформирует компактный файл с вашими оценками, датами прослушивания, авторами, жанрами, чтецами и краткими сюжетами для подбора новых книг в ChatGPT, Claude, Gemini или DeepSeek.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BookRatingsExportFormat.entries.forEach { fmt ->
                            val selected = selectedExportFormat == fmt
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
                                } else {
                                    MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)
                                },
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedExportFormat = fmt },
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = fmt.titleRu,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = fmt.subtitleRu,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { onSaveLlmExport(selectedExportFormat) },
                            enabled = ratings.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Сохранить", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { onShareLlmExport(selectedExportFormat) },
                            enabled = ratings.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Поделиться", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // 3. Заголовок списка оценённых книг, поиск и фильтры
        item(key = "ratings_list_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val avgText = if (ratings.isNotEmpty()) {
                        val avg = ratings.sumOf { it.rating }.toDouble() / ratings.size
                        String.format(Locale.forLanguageTag("ru-RU"), "Оценено: %d • сред. %.1f★", ratings.size, avg)
                    } else {
                        "Оценённые книги (0)"
                    }
                    Text(
                        text = avgText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (ratings.isNotEmpty()) {
                        TextButton(
                            onClick = { showClearAllConfirm = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Очистить", maxLines = 1, softWrap = false)
                        }
                    }
                }

                if (ratings.isNotEmpty()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Поиск по оценённым книгам...", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "Очистить")
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            FilterChip(
                                selected = false,
                                onClick = { showSortMenu = true },
                                leadingIcon = {
                                    Icon(Icons.Rounded.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text(sortOrder.labelRu) },
                            )
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false },
                            ) {
                                BookRatingsSortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = { Text(order.labelRu) },
                                        onClick = {
                                            sortOrder = order
                                            showSortMenu = false
                                        },
                                    )
                                }
                            }
                        }

                        FilterChip(
                            selected = selectedStarFilter == 0,
                            onClick = { selectedStarFilter = 0 },
                            label = { Text("Все (${ratings.size})") },
                        )
                        for (star in 5 downTo 1) {
                            val cnt = countsByStar[star] ?: 0
                            FilterChip(
                                selected = selectedStarFilter == star,
                                onClick = {
                                    selectedStarFilter = if (selectedStarFilter == star) 0 else star
                                },
                                label = { Text("${star}★ ($cnt)") },
                            )
                        }
                    }
                }
            }
        }

        if (ratings.isEmpty()) {
            item(key = "ratings_empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "У вас пока нет оценённых книг. Удерживайте полоску звёздочек под любой обложкой в Каталоге или «Моих книгах», либо поставьте оценку прямо в карточке книги или в плеере.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else if (filteredRatings.isEmpty()) {
            item(key = "ratings_filter_empty") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "По выбранному фильтру книг не найдено.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(filteredRatings, key = { it.ratingKey }) { rec ->
                val coverModel = remember(rec.ratingKey, rec.coverPath, rec.topicId) {
                    resolveCoverModel(rec)
                }
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBookInCatalog(rec) },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        BookCoverImage(
                            model = coverModel,
                            contentDescription = rec.title,
                            modifier = Modifier.size(width = 58.dp, height = 82.dp),
                            cornerRadius = 8.dp,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            ExpandableBookTitle(
                                title = rec.title.ifBlank { "Без названия" },
                                titleKey = "rated_${rec.ratingKey}",
                                expandByDefault = expandTitlesByDefault,
                            )
                            if (rec.author.isNotBlank()) {
                                Text(
                                    text = rec.author,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            val subMeta = buildList {
                                if (rec.performer.isNotBlank()) add("Читает: ${rec.performer}")
                                if (rec.genres.isNotBlank()) add(rec.genres)
                            }.joinToString(" • ")
                            if (subMeta.isNotEmpty()) {
                                Text(
                                    text = subMeta,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            val ratedDt = (rec.ratedAtMs.takeIf { it > 0L } ?: rec.updatedAtMs)
                                .takeIf { it > 0L }
                                ?.let { dateFmt.format(Date(it)) }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (rec.listenedAtMs > 0L) {
                                    Icon(
                                        imageVector = Icons.Rounded.CalendarMonth,
                                        contentDescription = null,
                                        tint = listenedGreen,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = "Прослушано: ${dateFmt.format(Date(rec.listenedAtMs))}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = listenedGreen,
                                        fontWeight = FontWeight.Medium,
                                    )
                                } else if (ratedDt != null) {
                                    Text(
                                        text = "Оценено: $ratedDt",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                InteractiveStarRatingRow(
                                    rating = rec.rating,
                                    onSelectRating = { newStar ->
                                        if (newStar != rec.rating) {
                                            onChangeRating(rec, newStar)
                                        }
                                    },
                                    onLongClick = { onOpenEditRatingDialog(rec, coverModel) },
                                    starSize = 21.dp,
                                    spacing = 2.dp,
                                    itemPadding = 1.dp,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = { onOpenEditRatingDialog(rec, coverModel) },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "Изменить оценку и дату",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { pendingDeleteRecord = rec },
                                        modifier = Modifier.size(32.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Удалить оценку",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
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

    pendingDeleteRecord?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteRecord = null },
            title = { Text("Убрать оценку?") },
            text = { Text("Оценка ${target.rating}★ для книги «${target.title}» будет удалена.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val key = target.ratingKey
                        pendingDeleteRecord = null
                        onDeleteRating(key)
                    },
                ) {
                    Text("Удалить", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteRecord = null }) {
                    Text("Отмена")
                }
            },
        )
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("Удалить все оценки (${ratings.size})?") },
            text = { Text("Все сохранённые рейтинги книг и даты прослушивания в базе оценок будут очищены.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllConfirm = false
                        onClearAllRatings()
                    },
                ) {
                    Text("Удалить все", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllConfirm = false }) {
                    Text("Отмена")
                }
            },
        )
    }
}
