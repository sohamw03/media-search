package com.sohamw03.mediasearch.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * The whole palette is spelled out, every role included. Anything left out falls back to the
 * stock Material purple roles, which is exactly how a screen ends up looking a different colour
 * from its neighbours.
 */
private val LightColors =
  lightColorScheme(
    primary = Color(0xFF2B4C9B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE5FF),
    onPrimaryContainer = Color(0xFF0E1F4F),
    secondary = Color(0xFF535D73),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDE4F4),
    onSecondaryContainer = Color(0xFF131C2D),
    tertiary = Color(0xFF6B5478),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF3DAFF),
    onTertiaryContainer = Color(0xFF251232),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF131720),
    surface = Color(0xFFF7F9FC),
    onSurface = Color(0xFF131720),
    surfaceVariant = Color(0xFFE1E6F0),
    onSurfaceVariant = Color(0xFF525B6D),
    surfaceTint = Color(0xFF2B4C9B),
    surfaceDim = Color(0xFFD7DCE6),
    surfaceBright = Color(0xFFF7F9FC),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEEF1F7),
    surfaceContainer = Color(0xFFE6EBF3),
    surfaceContainerHigh = Color(0xFFDCE3EE),
    surfaceContainerHighest = Color(0xFFD2DAE8),
    inverseSurface = Color(0xFF282C36),
    inverseOnSurface = Color(0xFFEEF1F8),
    inversePrimary = Color(0xFFB4C6FF),
    outline = Color(0xFF727A8D),
    outlineVariant = Color(0xFFCDD5E3),
    scrim = Color(0xFF000000),
  )

private val DarkColors =
  darkColorScheme(
    primary = Color(0xFFB4C6FF),
    onPrimary = Color(0xFF172B66),
    primaryContainer = Color(0xFF283A73),
    onPrimaryContainer = Color(0xFFDEE5FF),
    secondary = Color(0xFFBFC7DC),
    onSecondary = Color(0xFF273044),
    secondaryContainer = Color(0xFF394257),
    onSecondaryContainer = Color(0xFFDDE4F8),
    tertiary = Color(0xFFD9BDE3),
    onTertiary = Color(0xFF3D2746),
    tertiaryContainer = Color(0xFF543C5E),
    onTertiaryContainer = Color(0xFFF5DBFF),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE8EDF7),
    surface = Color(0xFF111318),
    onSurface = Color(0xFFE8EDF7),
    surfaceVariant = Color(0xFF262B38),
    onSurfaceVariant = Color(0xFF9FA8BC),
    surfaceTint = Color(0xFFB4C6FF),
    surfaceDim = Color(0xFF111318),
    surfaceBright = Color(0xFF343A4A),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceContainerLow = Color(0xFF191C24),
    surfaceContainer = Color(0xFF20242F),
    surfaceContainerHigh = Color(0xFF2A2F3D),
    surfaceContainerHighest = Color(0xFF33394A),
    inverseSurface = Color(0xFFE8EDF7),
    inverseOnSurface = Color(0xFF252934),
    inversePrimary = Color(0xFF2B4C9B),
    outline = Color(0xFF6E778C),
    outlineVariant = Color(0xFF2F3545),
    scrim = Color(0xFF000000),
  )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MediaSearchTheme(content: @Composable () -> Unit) {
  MaterialExpressiveTheme(
    colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
    content = content,
  )
}
