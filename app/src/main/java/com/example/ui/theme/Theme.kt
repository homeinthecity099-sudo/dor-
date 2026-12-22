package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val LocalIsDarkTheme = staticCompositionLocalOf { false }

private val LightColors = lightColorScheme(
  primary = TealPrimary,
  onPrimary = Color.White,
  primaryContainer = TealContainerLight,
  onPrimaryContainer = TealOnContainerLight,
  secondary = TealPrimaryDark,
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFE1EEEE),
  onSecondaryContainer = Color(0xFF0E3838),
  background = LightBackground,
  onBackground = LightOnSurface,
  surface = LightSurface,
  onSurface = LightOnSurface,
  surfaceVariant = LightSurfaceVariant,
  onSurfaceVariant = LightOnSurfaceVariant,
  outline = LightBorder,
  outlineVariant = Color(0xFFE4EAEC),
  error = Color(0xFFB91C1C),
  onError = Color.White,
  errorContainer = Color(0xFFFEE2E2),
  onErrorContainer = Color(0xFF7F1D1D),
)

private val DarkColors = darkColorScheme(
  primary = TealAccentDark,
  onPrimary = Color(0xFF062728),
  primaryContainer = TealContainerDark,
  onPrimaryContainer = TealOnContainerDark,
  secondary = Color(0xFF78CECE),
  onSecondary = Color(0xFF062728),
  secondaryContainer = Color(0xFF1F383B),
  onSecondaryContainer = Color(0xFFD2F0F0),
  background = DarkBackground,
  onBackground = DarkOnSurface,
  surface = DarkSurface,
  onSurface = DarkOnSurface,
  surfaceVariant = DarkSurfaceVariant,
  onSurfaceVariant = DarkOnSurfaceVariant,
  outline = DarkBorder,
  outlineVariant = Color(0xFF243339),
  error = Color(0xFFFCA5A5),
  onError = Color(0xFF471619),
  errorContainer = Color(0xFF5C1E22),
  onErrorContainer = Color(0xFFFEE2E2),
)

private val AppShapes = Shapes(
  small = RoundedCornerShape(8.dp),
  medium = RoundedCornerShape(12.dp),
  large = RoundedCornerShape(16.dp),
)

@Composable
fun StudyPrepTheme(
  themeMode: String = "light",
  content: @Composable () -> Unit,
) {
  val isDark = when (themeMode.lowercase()) {
    "dark" -> true
    "system" -> isSystemInDarkTheme()
    else -> false
  }
  val colorScheme = if (isDark) DarkColors else LightColors
  CompositionLocalProvider(LocalIsDarkTheme provides isDark) {
    MaterialTheme(
      colorScheme = colorScheme,
      typography = AppTypography,
      shapes = AppShapes,
      content = content,
    )
  }
}
