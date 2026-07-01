package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
  primary = AmberPrimary,
  secondary = AmberSecondary,
  tertiary = AmberTertiary,
  background = IndustrialDarkBg,
  surface = IndustrialSurface,
  onPrimary = OnAmber,
  onSecondary = OnAmber,
  onTertiary = OnAmber,
  onBackground = TextLight,
  onSurface = TextLight,
  surfaceVariant = Color(0xFF252525),
  onSurfaceVariant = TextDim
)

private val LightColorScheme = DarkColorScheme // Always use high contrast dark theme for industrial look

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = true, // Default to true for industrial dark theme
  dynamicColor: Boolean = false, // Disable dynamic colors to preserve industrial orange branding
  content: @Composable () -> Unit,
) {
  val colorScheme = DarkColorScheme // Standardized industrial look

  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
