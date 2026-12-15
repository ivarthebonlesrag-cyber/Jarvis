package com.example.ui.theme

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

data class KaldaSemanticColors(
    val success: Color,
    val warning: Color,
    val error: Color,
    val subtleBorder: Color,
)

val LocalKaldaColors =
    staticCompositionLocalOf {
      KaldaSemanticColors(
          success = KaldaSuccessDark,
          warning = KaldaWarningDark,
          error = KaldaErrorDark,
          subtleBorder = KaldaDarkOutlineSubtle,
      )
    }

private val DarkColorScheme =
    darkColorScheme(
        primary = KaldaAccentDark,
        onPrimary = KaldaOnAccentDark,
        primaryContainer = KaldaDarkSurface2,
        onPrimaryContainer = KaldaDarkTextPrimary,
        secondary = KaldaAccentDark,
        onSecondary = KaldaOnAccentDark,
        secondaryContainer = KaldaDarkSurface3,
        onSecondaryContainer = KaldaDarkTextPrimary,
        background = KaldaDarkBg,
        onBackground = KaldaDarkTextPrimary,
        surface = KaldaDarkBg,
        onSurface = KaldaDarkTextPrimary,
        surfaceVariant = KaldaDarkSurface1,
        onSurfaceVariant = KaldaDarkTextSecondary,
        surfaceContainerLowest = KaldaDarkBg,
        surfaceContainerLow = KaldaDarkSurface1,
        surfaceContainer = KaldaDarkSurface1,
        surfaceContainerHigh = KaldaDarkSurface2,
        surfaceContainerHighest = KaldaDarkSurface3,
        outline = KaldaDarkOutline,
        outlineVariant = KaldaDarkOutlineSubtle,
        error = KaldaErrorDark,
        onError = KaldaDarkBg,
        errorContainer = KaldaDarkSurface1,
        onErrorContainer = KaldaErrorDark,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = KaldaAccentLight,
        onPrimary = KaldaOnAccentLight,
        primaryContainer = KaldaLightSurface2,
        onPrimaryContainer = KaldaLightTextPrimary,
        secondary = KaldaAccentLight,
        onSecondary = KaldaOnAccentLight,
        secondaryContainer = KaldaLightSurface3,
        onSecondaryContainer = KaldaLightTextPrimary,
        background = KaldaLightBg,
        onBackground = KaldaLightTextPrimary,
        surface = KaldaLightBg,
        onSurface = KaldaLightTextPrimary,
        surfaceVariant = KaldaLightSurface1,
        onSurfaceVariant = KaldaLightTextSecondary,
        surfaceContainerLowest = KaldaLightBg,
        surfaceContainerLow = KaldaLightSurface1,
        surfaceContainer = KaldaLightSurface1,
        surfaceContainerHigh = KaldaLightSurface2,
        surfaceContainerHighest = KaldaLightSurface3,
        outline = KaldaLightOutline,
        outlineVariant = KaldaLightOutlineSubtle,
        error = KaldaErrorLight,
        onError = KaldaLightBg,
        errorContainer = KaldaLightSurface1,
        onErrorContainer = KaldaErrorLight,
    )

const val KALDA_TRANSITION_MS = 200

private val KaldaShapes =
    Shapes(
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(16.dp),
    )

@Composable
fun KaldaTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
  val scheme = if (darkTheme) DarkColorScheme else LightColorScheme
  val semantic =
      if (darkTheme) {
        KaldaSemanticColors(
            success = KaldaSuccessDark,
            warning = KaldaWarningDark,
            error = KaldaErrorDark,
            subtleBorder = KaldaDarkOutlineSubtle,
        )
      } else {
        KaldaSemanticColors(
            success = KaldaSuccessLight,
            warning = KaldaWarningLight,
            error = KaldaErrorLight,
            subtleBorder = KaldaLightOutlineSubtle,
        )
      }

  CompositionLocalProvider(LocalKaldaColors provides semantic) {
    MaterialTheme(
        colorScheme = scheme,
        typography = KaldaTypography,
        shapes = KaldaShapes,
        content = content,
    )
  }
}
