package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val TacticalColorScheme = darkColorScheme(
    primary = EmeraldVerified,
    onPrimary = Color.White,
    primaryContainer = Slate850,
    onPrimaryContainer = CyanBright,
    secondary = EmeraldVerified,
    onSecondary = Color.White,
    secondaryContainer = Slate850,
    onSecondaryContainer = EmeraldGlow,
    tertiary = AmberAlert,
    onTertiary = Color.White,
    tertiaryContainer = Slate850,
    onTertiaryContainer = AmberAlert,
    background = Slate950,
    onBackground = Slate50,
    surface = Slate900,
    onSurface = Slate200,
    surfaceVariant = Slate800,
    onSurfaceVariant = Slate400,
    outline = Slate700,
    outlineVariant = Slate850,
    error = CrimsonTamper,
    onError = Color.White
)

@Composable
fun EviddexTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TacticalColorScheme,
        typography = Typography,
        content = content
    )
}
