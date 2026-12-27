package com.rahul.pustak.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1E3A5F),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E4F5),
    onPrimaryContainer = Color(0xFF0E223D),
    secondary = Color(0xFFC85A17),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDFCC),
    onSecondaryContainer = Color(0xFF3E1800),
    background = Color(0xFFFBF8F3),
    onBackground = Color(0xFF1B1B1F),
    surface = Color(0xFFFBF8F3),
    onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFEDE7DC),
    onSurfaceVariant = Color(0xFF4A463F)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9EC5F8),
    onPrimary = Color(0xFF0B2542),
    primaryContainer = Color(0xFF1C3B61),
    onPrimaryContainer = Color(0xFFD6E4F5),
    secondary = Color(0xFFFFB68B),
    onSecondary = Color(0xFF522300),
    secondaryContainer = Color(0xFF763500),
    onSecondaryContainer = Color(0xFFFFDFCC),
    background = Color(0xFF121417),
    onBackground = Color(0xFFE5E2DC),
    surface = Color(0xFF121417),
    onSurface = Color(0xFFE5E2DC),
    surfaceVariant = Color(0xFF25282E),
    onSurfaceVariant = Color(0xFFC7C2B8)
)

@Composable
fun PustakTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
