package com.example.ui.theme

import android.app.Activity
import android.provider.Settings
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private fun OasisColorTokens.toMaterialColorScheme(): ColorScheme =
  if (isLight) {
    lightColorScheme(
      primary = buttonPrimaryBg,
      onPrimary = buttonPrimaryText,
      secondary = buttonSecondaryTop,
      onSecondary = buttonSecondaryText,
      background = canvas,
      onBackground = textPrimary,
      surface = surfacePrimary,
      onSurface = textPrimary,
      surfaceVariant = surfaceElevated,
      onSurfaceVariant = textSecondary,
      outline = borderSubtle,
      outlineVariant = divider,
      error = statusError,
      onError = buttonPrimaryText,
    )
  } else {
    darkColorScheme(
      primary = buttonPrimaryBg,
      onPrimary = buttonPrimaryText,
      secondary = buttonSecondaryTop,
      onSecondary = buttonSecondaryText,
      background = canvas,
      onBackground = textPrimary,
      surface = surfacePrimary,
      onSurface = textPrimary,
      surfaceVariant = surfaceElevated,
      onSurfaceVariant = textSecondary,
      outline = borderSubtle,
      outlineVariant = divider,
      error = statusError,
      onError = buttonPrimaryText,
    )
  }

object OasisTheme {
  val colors: OasisColorTokens
    @Composable @ReadOnlyComposable get() = LocalOasisColors.current

  val reducedMotion: Boolean
    @Composable @ReadOnlyComposable get() = LocalReducedMotion.current
}

@Composable
fun OasisTheme(
  themeMode: OasisThemeMode = OasisThemeMode.BLACK,
  content: @Composable () -> Unit,
) {
  val tokens =
    when (themeMode) {
      OasisThemeMode.BLACK -> BlackThemeTokens
      OasisThemeMode.WHITE -> WhiteThemeTokens
      OasisThemeMode.AMOLED -> AmoledThemeTokens
    }

  val context = LocalContext.current
  val reducedMotion =
    remember(context) {
      runCatching {
          Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
          ) == 0f
        }
        .getOrDefault(false)
    }

  val view = LocalView.current
  if (!view.isInEditMode) {
    SideEffect {
      val window = (view.context as? Activity)?.window ?: return@SideEffect
      val controller = WindowCompat.getInsetsController(window, view)
      controller.isAppearanceLightStatusBars = tokens.isLight
      controller.isAppearanceLightNavigationBars = tokens.isLight
    }
  }

  CompositionLocalProvider(
    LocalOasisColors provides tokens,
    LocalReducedMotion provides reducedMotion,
  ) {
    MaterialTheme(
      colorScheme = tokens.toMaterialColorScheme(),
      typography = OasisTypography,
      shapes = OasisShapes,
      content = content,
    )
  }
}
