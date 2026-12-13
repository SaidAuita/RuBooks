package com.rubooks.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rubooks.app.data.model.BookRatingLookup
import com.rubooks.app.data.model.BookRatingTarget
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

data class BookRatingsUiContext(
    val showRatings: Boolean = false,
    val lookup: BookRatingLookup = BookRatingLookup.EMPTY,
    val onOpenRateDialog: (BookRatingTarget) -> Unit = {},
    val onSaveRating: (BookRatingTarget, Int, Long?) -> Unit = { _, _, _ -> },
    val onClearRating: (BookRatingTarget) -> Unit = {},
    val suggestListenedAtMs: (BookRatingTarget) -> Long = { it.suggestedListenedAtMs },
)

val LocalBookRatingsUi = compositionLocalOf { BookRatingsUiContext() }

private val StarFillYellow = Color(0xFFFFC107)
private val StarStrokeYellow = Color(0xFFFFA000)

private fun buildFivePointStarPath(widthPx: Float, heightPx: Float, insetPx: Float): Path {
    val cx = widthPx / 2f
    val cy = heightPx / 2f
    val outerRadius = (minOf(widthPx, heightPx) / 2f - insetPx).coerceAtLeast(1f)
    val innerRadius = outerRadius * 0.42f
    val path = Path()
    val startAngleRad = -Math.PI / 2.0
    val stepRad = Math.PI / 5.0
    for (i in 0 until 10) {
        val radius = if (i % 2 == 0) outerRadius else innerRadius
        val angle = startAngleRad + i * stepRad
        val x = cx + (radius * cos(angle)).toFloat()
        val y = cy + (radius * sin(angle)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    return path
}

@Composable
fun StarVectorIcon(
    filled: Boolean,
    starSize: Dp,
    outlineWidth: Dp = 1.05.dp,
    modifier: Modifier = Modifier,
) {
    val isDark = isSystemInDarkTheme()
    val emptyOutlineColor = if (isDark) {
        Color(0xFF9EA7B3).copy(alpha = 0.72f)
    } else {
        Color(0xFF7D8692).copy(alpha = 0.78f)
    }

    Canvas(modifier = modifier.size(starSize)) {
        val strokePx = outlineWidth.toPx().coerceAtLeast(1f)
        val starPath = buildFivePointStarPath(
            widthPx = size.width,
            heightPx = size.height,
            insetPx = strokePx * 0.75f,
        )
        if (filled) {
            drawPath(path = starPath, color = StarFillYellow, style = Fill)
            drawPath(
                path = starPath,
                color = StarStrokeYellow,
                style = Stroke(width = strokePx * 0.85f, join = StrokeJoin.Round, cap = StrokeCap.Round),
            )
        } else {
            drawPath(
                path = starPath,
                color = emptyOutlineColor,
                style = Stroke(width = strokePx, join = StrokeJoin.Round, cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * Компактная полоска из 5 звёздочек ровно ниже мини-обложки в списках.
 * Короткий тап пробрасывается в карточку ([onPassThroughClick]), чтобы не мешать переходу на книгу,
 * а долгий тап открывает окно голосования [RateBookDialog].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverRatingStarsFooter(
    target: BookRatingTarget?,
    coverWidth: Dp,
    onPassThroughClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ratingsUi = LocalBookRatingsUi.current
    if (!ratingsUi.showRatings || target == null) return

    val haptics = LocalHapticFeedback.current
    val record = ratingsUi.lookup.resolve(target)
    val rating = record?.rating ?: 0
    val starSize = ((coverWidth - 4.dp) / 5f).coerceIn(8.dp, 13.dp)
    val interactionSource = remember { MutableInteractionSource() }

    Row(
        modifier = modifier
            .width(coverWidth)
            .clip(RoundedCornerShape(4.dp))
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { onPassThroughClick?.invoke() },
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    ratingsUi.onOpenRateDialog(target)
                },
            )
            .padding(top = 4.dp, bottom = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 1..5) {
            StarVectorIcon(
                filled = i <= rating,
                starSize = starSize,
                outlineWidth = if (starSize <= 10.dp) 0.9.dp else 1.05.dp,
            )
        }
    }
}

@Composable
fun BookCoverWithRating(
    model: Any?,
    contentDescription: String,
    width: Dp,
    height: Dp,
    ratingTarget: BookRatingTarget? = null,
    cornerRadius: Dp = 10.dp,
    onPassThroughClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.width(width),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BookCoverImage(
            model = model,
            contentDescription = contentDescription,
            modifier = Modifier.size(width = width, height = height),
            cornerRadius = cornerRadius,
        )
        CoverRatingStarsFooter(
            target = ratingTarget,
            coverWidth = width,
            onPassThroughClick = onPassThroughClick,
        )
    }
}

/**
 * Интерактивная строка из 5 крупных звёзд для карточки книги, полноэкранного плеера,
 * окна голосования и раздела настроек.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InteractiveStarRatingRow(
    rating: Int,
    onSelectRating: (Int) -> Unit,
    onLongClick: (() -> Unit)? = null,
    starSize: Dp = 24.dp,
    spacing: Dp = 4.dp,
    itemPadding: Dp = 2.dp,
    spaceBetween: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = modifier,
        horizontalArrangement = if (spaceBetween) Arrangement.SpaceBetween else Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (star in 1..5) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .combinedClickable(
                        onClick = { onSelectRating(star) },
                        onLongClick = if (onLongClick != null) {
                            {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onLongClick()
                            }
                        } else {
                            null
                        },
                    )
                    .padding(itemPadding),
                contentAlignment = Alignment.Center,
            ) {
                StarVectorIcon(
                    filled = star <= rating,
                    starSize = starSize,
                    outlineWidth = if (starSize >= 28.dp) 1.5.dp else 1.25.dp,
                )
            }
        }
    }
}

fun ratingLabelRu(rating: Int): String = when (rating) {
    1 -> "1★ — Не понравилось"
    2 -> "2★ — Слабо"
    3 -> "3★ — Нормально"
    4 -> "4★ — Хорошо"
    5 -> "5★ — Отлично!"
    else -> "Выберите оценку от 1 до 5 звёзд"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RateBookDialog(
    target: BookRatingTarget,
    initialRating: Int,
    initialListenedAtMs: Long,
    onSave: (rating: Int, listenedAtMs: Long) -> Unit,
    onClearRating: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var selectedRating by remember(target, initialRating) { mutableIntStateOf(initialRating.coerceIn(0, 5)) }
    var listenedAtMs by remember(target, initialListenedAtMs) { mutableLongStateOf(initialListenedAtMs.coerceAtLeast(0L)) }
    var showDatePicker by remember { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("dd.MM.yyyy", Locale.forLanguageTag("ru-RU")) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Оценка книги",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BookCoverImage(
                        model = target.coverModel ?: target.coverPath,
                        contentDescription = target.title,
                        modifier = Modifier.size(width = 48.dp, height = 68.dp),
                        cornerRadius = 8.dp,
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = target.title.ifBlank { "Без названия" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (target.author.isNotBlank()) {
                            Text(
                                text = target.author,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (target.performer.isNotBlank()) {
                            Text(
                                text = "Читает: ${target.performer}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp, horizontal = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        InteractiveStarRatingRow(
                            rating = selectedRating,
                            onSelectRating = { star -> selectedRating = star },
                            starSize = 36.dp,
                            spacing = 6.dp,
                        )
                        Text(
                            text = ratingLabelRu(selectedRating),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selectedRating > 0) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selectedRating > 0) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Дата прослушивания (опционально)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (listenedAtMs > 0L) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showDatePicker = true }
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CalendarMonth,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = "Прослушано: ${dateFmt.format(Date(listenedAtMs))}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                IconButton(
                                    onClick = { listenedAtMs = 0L },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Очистить дату",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            AssistChip(
                                onClick = { listenedAtMs = System.currentTimeMillis() },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Today, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Сегодня") },
                            )
                            AssistChip(
                                onClick = { showDatePicker = true },
                                leadingIcon = {
                                    Icon(Icons.Rounded.CalendarMonth, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                label = { Text("Выбрать дату") },
                            )
                        }
                    }
                }

                if (onClearRating != null && initialRating in 1..5) {
                    TextButton(
                        onClick = {
                            onClearRating()
                            onDismiss()
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("Убрать оценку книги", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        },
        confirmButton = {
            Button(
                enabled = selectedRating in 1..5,
                onClick = {
                    if (selectedRating in 1..5) {
                        onSave(selectedRating, listenedAtMs)
                        onDismiss()
                    }
                },
            ) {
                Text("Сохранить")
            }
        },
    )

    if (showDatePicker) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = listenedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { picked ->
                            listenedAtMs = picked
                        }
                        showDatePicker = false
                    },
                ) {
                    Text("ОК")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Отмена")
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}
