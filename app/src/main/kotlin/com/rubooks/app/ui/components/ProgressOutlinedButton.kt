package com.rubooks.app.ui.components

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Кнопка в стиле OutlinedButton (серая рамка, цветной текст), которая при progressFraction > 0
 * мягко заполняется слева направо полупрозрачным зелёным фоном пропорционально прослушанному прогрессу.
 */
@Composable
fun ProgressOutlinedButton(
    onClick: () -> Unit,
    progressFraction: Float,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val isDark = isSystemInDarkTheme()
    val fillColor = if (isDark) {
        Color(0xFF4CAF50).copy(alpha = 0.22f)
    } else {
        Color(0xFF2E7D32).copy(alpha = 0.14f)
    }
    val clamped = progressFraction.coerceIn(0f, 1f)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonDefaults.outlinedShape,
        color = Color.Transparent,
        contentColor = if (enabled) contentColor else contentColor.copy(alpha = 0.38f),
        border = ButtonDefaults.outlinedButtonBorder(enabled),
        modifier = modifier.defaultMinSize(
            minWidth = ButtonDefaults.MinWidth,
            minHeight = ButtonDefaults.MinHeight,
        ),
    ) {
        Box(
            modifier = Modifier
                .drawBehind {
                    if (clamped > 0f) {
                        drawRect(
                            color = fillColor,
                            size = Size(size.width * clamped, size.height),
                        )
                    }
                }
                .padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            ProvideTextStyle(value = MaterialTheme.typography.labelLarge) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    content = content,
                )
            }
        }
    }
}
