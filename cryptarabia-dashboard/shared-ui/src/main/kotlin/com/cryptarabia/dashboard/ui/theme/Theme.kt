package com.cryptarabia.dashboard.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** Chart tokens: categorical slots, sequential ramp, status colors, recessive chrome. */
@Immutable
data class VizColors(
    val series1: Color,
    val series2: Color,
    val series3: Color,
    val good: Color,
    val warning: Color,
    val serious: Color,
    val critical: Color,
    val grid: Color,
    val axisText: Color,
    val emptyCell: Color,
    val sequential: List<Color>,
)

private val DarkViz = VizColors(
    series1 = Color(0xFF338CED), series2 = Color(0xFFE76624), series3 = Color(0xFF00A888),
    good = Color(0xFF0AAC23), warning = Color(0xFFFBB315), serious = Color(0xFFF18A59), critical = Color(0xFFDC3C3D),
    grid = Color(0x22FFFFFF), axisText = Color(0xFF9C9C9C), emptyCell = Color(0xFF26272B),
    sequential = listOf(0xFF0E3D7E, 0xFF1757AC, 0xFF2370CD, 0xFF338CED, 0xFF6AABF1, 0xFF9DC8F7, 0xFFCCE3FD).map { Color(it) },
)

private val LightViz = VizColors(
    series1 = Color(0xFF257DE0), series2 = Color(0xFFF47230), series3 = Color(0xFF00B894),
    good = Color(0xFF0AAC23), warning = Color(0xFFFBB315), serious = Color(0xFFF18A59), critical = Color(0xFFDC3C3D),
    grid = Color(0x1A000000), axisText = Color(0xFF666666), emptyCell = Color(0xFFEFEFEF),
    sequential = listOf(0xFFCCE3FD, 0xFF9DC8F7, 0xFF6AABF1, 0xFF338CED, 0xFF2370CD, 0xFF1757AC, 0xFF0E3D7E).map { Color(it) },
)

val LocalViz = staticCompositionLocalOf { DarkViz }

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF338CED),
    onPrimary = Color.White,
    secondary = Color(0xFFE76624),
    background = Color(0xFF0E0F12),
    onBackground = Color(0xFFEFEFEF),
    surface = Color(0xFF17181C),
    onSurface = Color(0xFFEFEFEF),
    surfaceVariant = Color(0xFF202126),
    onSurfaceVariant = Color(0xFF9C9C9C),
    surfaceContainer = Color(0xFF17181C),
    outline = Color(0xFF3A3B40),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF257DE0),
    secondary = Color(0xFFF47230),
    background = Color(0xFFF6F6F7),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF191919),
    surfaceVariant = Color(0xFFEDEDEF),
    onSurfaceVariant = Color(0xFF666666),
)

@Composable
fun CryptarabiaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalViz provides if (dark) DarkViz else LightViz) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, content = content)
    }
}
