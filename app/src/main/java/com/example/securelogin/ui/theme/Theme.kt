package com.example.securelogin.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// ponytail: light only, fixed palette – no dark mode / wallpaper colors, so it always looks the same.
private val Light = lightColorScheme(
    primary = Indigo,
    onPrimary = Color.White,
    primaryContainer = IndigoSoft,
    onPrimaryContainer = Indigo,
    secondary = Violet,
    background = Bg,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    onSurfaceVariant = Muted,
    outline = Outline,
)

@Composable
fun SecureLoginTheme(content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = Light, typography = Typography, content = content)
