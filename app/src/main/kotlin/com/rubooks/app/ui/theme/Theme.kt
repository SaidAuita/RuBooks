package com.rubooks.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext

private val LightColors = lightColorScheme(
    primary = Color(0xFF1A6B62),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEEE9),
    onPrimaryContainer = Color(0xFF062C28),
    secondary = Color(0xFFD98A2B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE6C7),
    background = Color(0xFFF7F7F4),
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFECEFE9),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF66D1C3),
    onPrimary = Color(0xFF003731),
    primaryContainer = Color(0xFF144E47),
    onPrimaryContainer = Color(0xFFCDEEE9),
    secondary = Color(0xFFF2B15E),
    onSecondary = Color(0xFF3E2400),
    secondaryContainer = Color(0xFF563504),
    background = Color(0xFF0F1413),
    surface = Color(0xFF161D1B),
    surfaceVariant = Color(0xFF212B28),
)

@Composable
fun RuBooksTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colors = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (darkTheme) DarkColors else LightColors
    }
    MaterialTheme(
        colorScheme = colors,
        content = content,
    )
}

@Composable
fun isAppDarkTheme(): Boolean = MaterialTheme.colorScheme.background.luminance() < 0.5f
