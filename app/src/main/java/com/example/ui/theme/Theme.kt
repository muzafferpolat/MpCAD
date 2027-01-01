package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
  primary = CyanPrimary,
  onPrimary = ObsidianBg,
  primaryContainer = CyanContainer,
  onPrimaryContainer = Color(0xFFBAE6FD),
  secondary = AmberSecondary,
  onSecondary = ObsidianBg,
  secondaryContainer = AmberContainer,
  onSecondaryContainer = Color(0xFFFDE68A),
  tertiary = EmeraldTertiary,
  onTertiary = ObsidianBg,
  tertiaryContainer = EmeraldContainer,
  onTertiaryContainer = Color(0xFFA7F3D0),
  error = DangerRose,
  background = ObsidianBg,
  onBackground = InkLight,
  surface = SlateSurface,
  onSurface = InkLight,
  surfaceVariant = SlateSurfaceHigh,
  onSurfaceVariant = InkMuted,
  surfaceContainerLowest = ObsidianBg,
  surfaceContainerLow = SlateSurface,
  surfaceContainer = SlateSurfaceHigh,
  surfaceContainerHigh = SlateSurfaceHighest,
  outline = SlateOutline,
  outlineVariant = Color(0xFF1F2F40),
)

private val LightColorScheme = lightColorScheme(
  primary = BlueprintBlue,
  onPrimary = Color.White,
  primaryContainer = BlueprintBlueContainer,
  onPrimaryContainer = Color(0xFF073654),
  secondary = AmberDark,
  onSecondary = Color.White,
  secondaryContainer = AmberLightContainer,
  onSecondaryContainer = Color(0xFF78350F),
  tertiary = EmeraldDark,
  onTertiary = Color.White,
  background = PaperBg,
  onBackground = InkDark,
  surface = PaperSurface,
  onSurface = InkDark,
  surfaceVariant = PaperSurfaceHigh,
  onSurfaceVariant = InkDarkMuted,
  surfaceContainerLowest = PaperSurface,
  surfaceContainerLow = PaperBg,
  surfaceContainer = PaperSurfaceHigh,
  surfaceContainerHigh = Color(0xFFDCE5EF),
  outline = PaperOutline,
  outlineVariant = Color(0xFFE2E8F0),
)

private val PaftaCadShapes = Shapes(
  small = RoundedCornerShape(10.dp),
  medium = RoundedCornerShape(16.dp),
  large = RoundedCornerShape(22.dp),
)

@Composable
fun PaftaCadTheme(
  darkTheme: Boolean = true,
  content: @Composable () -> Unit,
) {
  MaterialTheme(
    colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
    typography = PaftaCadTypography,
    shapes = PaftaCadShapes,
    content = content,
  )
}
