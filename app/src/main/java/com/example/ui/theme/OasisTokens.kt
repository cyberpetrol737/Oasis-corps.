package com.example.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Centralized semantic color tokens for Oasis Corp.
 * Covers background, surface, elevated, borders, accent, interactive button states,
 * inputs, overlays, code surfaces, and semantic statuses across Black, White, and AMOLED.
 */
@Immutable
data class OasisColorTokens(
  val mode: OasisThemeMode,
  val isLight: Boolean,
  val canvas: Color,
  val canvasGradientTop: Color,
  val canvasGradientBottom: Color,
  val surfacePrimary: Color,
  val surfaceSecondary: Color,
  val surfacePanelTop: Color,
  val surfacePanelBottom: Color,
  val surfaceElevated: Color,
  val surfaceInteractive: Color,
  val navBarTop: Color,
  val navBarBottom: Color,
  val navActivePill: Color,
  val borderSubtle: Color,
  val borderStrong: Color,
  val divider: Color,
  val textPrimary: Color,
  val textSecondary: Color,
  val textMuted: Color,
  val buttonPrimaryBg: Color,
  val buttonPrimaryText: Color,
  val buttonSecondaryTop: Color,
  val buttonSecondaryBottom: Color,
  val buttonSecondaryText: Color,
  val buttonHover: Color,
  val buttonActive: Color,
  val buttonDestructiveBg: Color,
  val buttonDestructiveText: Color,
  val buttonDestructiveBorder: Color,
  val chipSelectedBg: Color,
  val chipSelectedText: Color,
  val chipUnselectedBg: Color,
  val chipUnselectedText: Color,
  val inputBackground: Color,
  val inputBorder: Color,
  val inputFocusedBorder: Color,
  val overlay: Color,
  val codeSurface: Color,
  val codeGutter: Color,
  val codeLineHighlight: Color,
  val statusSuccess: Color,
  val statusSuccessSurface: Color,
  val statusWarning: Color,
  val statusWarningSurface: Color,
  val statusError: Color,
  val statusErrorSurface: Color,
) {
  val canvasBrush: Brush
    get() = Brush.verticalGradient(colors = listOf(canvasGradientTop, canvasGradientBottom))

  val panelBrush: Brush
    get() = Brush.verticalGradient(colors = listOf(surfacePanelTop, surfacePanelBottom))

  val secondaryButtonBrush: Brush
    get() = Brush.verticalGradient(colors = listOf(buttonSecondaryTop, buttonSecondaryBottom))

  val navBarBrush: Brush
    get() = Brush.verticalGradient(colors = listOf(navBarTop, navBarBottom))
}

val BlackThemeTokens =
  OasisColorTokens(
    mode = OasisThemeMode.BLACK,
    isLight = false,
    canvas = Color(0xFF0B0B0D),
    canvasGradientTop = Color(0xFF141418),
    canvasGradientBottom = Color(0xFF09090B),
    surfacePrimary = Color(0xFF131316),
    surfaceSecondary = Color(0xFF19191E),
    surfacePanelTop = Color(0xD9202026),
    surfacePanelBottom = Color(0xCC141418),
    surfaceElevated = Color(0xF0222228),
    surfaceInteractive = Color(0xCC24242B),
    navBarTop = Color(0xDB24242A),
    navBarBottom = Color(0xEB151519),
    navActivePill = Color(0x24FFFFFF),
    borderSubtle = Color(0x18FFFFFF),
    borderStrong = Color(0x2EFFFFFF),
    divider = Color(0x12FFFFFF),
    textPrimary = Color(0xFFF5F5F7),
    textSecondary = Color(0xFFA1A1AA),
    textMuted = Color(0xFF6D6D76),
    buttonPrimaryBg = Color(0xFFF5F5F7),
    buttonPrimaryText = Color(0xFF0B0B0D),
    buttonSecondaryTop = Color(0xCC2A2A31),
    buttonSecondaryBottom = Color(0xCC1C1C21),
    buttonSecondaryText = Color(0xFFF2F2F5),
    buttonHover = Color(0x14FFFFFF),
    buttonActive = Color(0x24FFFFFF),
    buttonDestructiveBg = Color(0x40D95353),
    buttonDestructiveText = Color(0xFFF08A8A),
    buttonDestructiveBorder = Color(0x4DD95353),
    chipSelectedBg = Color(0xFFF5F5F7),
    chipSelectedText = Color(0xFF0B0B0D),
    chipUnselectedBg = Color(0xB31B1B20),
    chipUnselectedText = Color(0xFFC2C2CA),
    inputBackground = Color(0xCC16161B),
    inputBorder = Color(0x1FFFFFFF),
    inputFocusedBorder = Color(0x66FFFFFF),
    overlay = Color(0xB3000000),
    codeSurface = Color(0xFF0F0F12),
    codeGutter = Color(0xFF151519),
    codeLineHighlight = Color(0x12FFFFFF),
    statusSuccess = Color(0xFF56AD79),
    statusSuccessSurface = Color(0x264E9F6E),
    statusWarning = Color(0xFFC89B4B),
    statusWarningSurface = Color(0x26C89B4B),
    statusError = Color(0xFFD46262),
    statusErrorSurface = Color(0x29D46262),
  )

val WhiteThemeTokens =
  OasisColorTokens(
    mode = OasisThemeMode.WHITE,
    isLight = true,
    canvas = Color(0xFFF6F6F8),
    canvasGradientTop = Color(0xFFFFFFFF),
    canvasGradientBottom = Color(0xFFF1F1F4),
    surfacePrimary = Color(0xFFFFFFFF),
    surfaceSecondary = Color(0xFFF0F0F4),
    surfacePanelTop = Color(0xEBFFFFFF),
    surfacePanelBottom = Color(0xDCF2F2F5),
    surfaceElevated = Color(0xFAFFFFFF),
    surfaceInteractive = Color(0xDCEAEAEF),
    navBarTop = Color(0xE6FFFFFF),
    navBarBottom = Color(0xF0EBEBF0),
    navActivePill = Color(0x14000000),
    borderSubtle = Color(0x14000000),
    borderStrong = Color(0x26000000),
    divider = Color(0x10000000),
    textPrimary = Color(0xFF111114),
    textSecondary = Color(0xFF56565F),
    textMuted = Color(0xFF888892),
    buttonPrimaryBg = Color(0xFF111114),
    buttonPrimaryText = Color(0xFFFFFFFF),
    buttonSecondaryTop = Color(0xFFEBEBF0),
    buttonSecondaryBottom = Color(0xFFE0E0E6),
    buttonSecondaryText = Color(0xFF16161A),
    buttonHover = Color(0x0D000000),
    buttonActive = Color(0x1A000000),
    buttonDestructiveBg = Color(0x1FC43E3E),
    buttonDestructiveText = Color(0xFFB33232),
    buttonDestructiveBorder = Color(0x38C43E3E),
    chipSelectedBg = Color(0xFF111114),
    chipSelectedText = Color(0xFFFFFFFF),
    chipUnselectedBg = Color(0xCCECECF1),
    chipUnselectedText = Color(0xFF42424A),
    inputBackground = Color(0xEBFFFFFF),
    inputBorder = Color(0x1A000000),
    inputFocusedBorder = Color(0x59000000),
    overlay = Color(0x66000000),
    codeSurface = Color(0xFFFAFAFC),
    codeGutter = Color(0xFFF0F0F4),
    codeLineHighlight = Color(0x0A000000),
    statusSuccess = Color(0xFF2D7A4D),
    statusSuccessSurface = Color(0x1F2D7A4D),
    statusWarning = Color(0xFFA0701E),
    statusWarningSurface = Color(0x1FA0701E),
    statusError = Color(0xFFC43E3E),
    statusErrorSurface = Color(0x1FC43E3E),
  )

val AmoledThemeTokens =
  OasisColorTokens(
    mode = OasisThemeMode.AMOLED,
    isLight = false,
    canvas = Color(0xFF000000),
    canvasGradientTop = Color(0xFF000000),
    canvasGradientBottom = Color(0xFF000000),
    surfacePrimary = Color(0xFF050506),
    surfaceSecondary = Color(0xFF0C0C0F),
    surfacePanelTop = Color(0xE60F0F12),
    surfacePanelBottom = Color(0xE6070709),
    surfaceElevated = Color(0xFA101014),
    surfaceInteractive = Color(0xE6141418),
    navBarTop = Color(0xE6141418),
    navBarBottom = Color(0xF208080A),
    navActivePill = Color(0x26FFFFFF),
    borderSubtle = Color(0x21FFFFFF),
    borderStrong = Color(0x38FFFFFF),
    divider = Color(0x17FFFFFF),
    textPrimary = Color(0xFFFFFFFF),
    textSecondary = Color(0xFF9898A2),
    textMuted = Color(0xFF5D5D66),
    buttonPrimaryBg = Color(0xFFFFFFFF),
    buttonPrimaryText = Color(0xFF000000),
    buttonSecondaryTop = Color(0xE61A1A1F),
    buttonSecondaryBottom = Color(0xE60E0E12),
    buttonSecondaryText = Color(0xFFF5F5F7),
    buttonHover = Color(0x1AFFFFFF),
    buttonActive = Color(0x2EFFFFFF),
    buttonDestructiveBg = Color(0x33D95B5B),
    buttonDestructiveText = Color(0xFFEB8484),
    buttonDestructiveBorder = Color(0x4DD95B5B),
    chipSelectedBg = Color(0xFFFFFFFF),
    chipSelectedText = Color(0xFF000000),
    chipUnselectedBg = Color(0xCC0D0D10),
    chipUnselectedText = Color(0xFFB4B4BE),
    inputBackground = Color(0xFF08080A),
    inputBorder = Color(0x29FFFFFF),
    inputFocusedBorder = Color(0x73FFFFFF),
    overlay = Color(0xCC000000),
    codeSurface = Color(0xFF000000),
    codeGutter = Color(0xFF070709),
    codeLineHighlight = Color(0x14FFFFFF),
    statusSuccess = Color(0xFF58B07B),
    statusSuccessSurface = Color(0x2658B07B),
    statusWarning = Color(0xFFCAA052),
    statusWarningSurface = Color(0x26CAA052),
    statusError = Color(0xFFD86666),
    statusErrorSurface = Color(0x29D86666),
  )

object OasisSpacing {
  val xxs = 4.dp
  val xs = 8.dp
  val sm = 12.dp
  val md = 16.dp
  val lg = 24.dp
  val xl = 32.dp
  val xxl = 48.dp
}

object OasisRadii {
  val xs = 8.dp
  val sm = 12.dp
  val md = 16.dp
  val lg = 22.dp
  val xl = 28.dp
  val pill = 999.dp
}

object OasisMotion {
  const val PressScale = 0.97f
  const val IconPressScale = 0.93f
  const val PressAlpha = 0.88f
  const val StandardDurationMs = 200
  const val FastDurationMs = 130

  fun <T> bouncySpring() =
    spring<T>(
      dampingRatio = 0.65f,
      stiffness = Spring.StiffnessMedium,
    )

  fun <T> settleSpring() =
    spring<T>(
      dampingRatio = Spring.DampingRatioNoBouncy,
      stiffness = Spring.StiffnessMediumLow,
    )
}

val LocalOasisColors = staticCompositionLocalOf { BlackThemeTokens }
val LocalReducedMotion = staticCompositionLocalOf { false }
