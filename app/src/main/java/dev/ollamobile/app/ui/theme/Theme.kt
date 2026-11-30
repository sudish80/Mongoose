package dev.ollamobile.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AppColorScheme = darkColorScheme(
    primary = Blue,
    onPrimary = White,
    secondary = BlueLight,
    onSecondary = Color.Black,
    background = Black,
    onBackground = White,
    surface = BlueDeep,
    onSurface = White,
    surfaceVariant = BlueDeep,
    onSurfaceVariant = Muted,
    outline = Border,
    error = White, // errors render as white-on-blue-outlined (no red hue)
    onError = Color.Black,
)

@Composable
fun OllamaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppColorScheme,
        typography = AppTypography,
        content = content,
    )
}
