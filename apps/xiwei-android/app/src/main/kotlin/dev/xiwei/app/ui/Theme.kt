package dev.xiwei.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 三色语义：琥珀金 = AI 的说法、待核对，激光红 = 改动处和盲区，翡翠青 = 符号引擎验算通过。 */
object Prism {
    val Amber = Color(0xFFE0A030)
    val Laser = Color(0xFFF0504A)
    val Jade = Color(0xFF1FB5A6)
    val Sky = Color(0xFF5B8CFF)
    val Mono = FontFamily.Monospace
}

/** 液态玻璃的材质：卡片是半透明的亮面，边缘一道上亮下暗的高光，背后是几团柔和的色光。 */
@Immutable
data class Glass(
    val fillTop: Color,
    val fillBottom: Color,
    val edgeTop: Color,
    val edgeBottom: Color,
    val glow: Float,
    val backdrop: Color,
)

private val LightGlass =
    Glass(
        fillTop = Color.White.copy(alpha = 0.78f),
        fillBottom = Color.White.copy(alpha = 0.52f),
        edgeTop = Color.White.copy(alpha = 0.95f),
        edgeBottom = Color.White.copy(alpha = 0.25f),
        glow = 0.42f,
        backdrop = Color(0xFFEEF0F4),
    )

private val DarkGlass =
    Glass(
        fillTop = Color.White.copy(alpha = 0.13f),
        fillBottom = Color.White.copy(alpha = 0.05f),
        edgeTop = Color.White.copy(alpha = 0.32f),
        edgeBottom = Color.White.copy(alpha = 0.06f),
        glow = 0.30f,
        backdrop = Color(0xFF0C0E13),
    )

val LocalGlass = staticCompositionLocalOf { LightGlass }

private val Light =
    lightColorScheme(
        primary = Color(0xFF1C1C1E),
        onPrimary = Color.White,
        secondary = Prism.Jade,
        error = Prism.Laser,
        background = LightGlass.backdrop,
        onBackground = Color(0xFF1C1C1E),
        surface = Color.White,
        onSurface = Color(0xFF1C1C1E),
        surfaceVariant = Color(0x14000000),
        onSurfaceVariant = Color(0xFF6B6E76),
        outline = Color(0x22000000),
        inverseSurface = Color(0xEE1C1C1E),
        inverseOnSurface = Color.White,
    )

private val Dark =
    darkColorScheme(
        primary = Color(0xFFF2F2F7),
        onPrimary = Color(0xFF0C0E13),
        secondary = Prism.Jade,
        error = Prism.Laser,
        background = DarkGlass.backdrop,
        onBackground = Color(0xFFF2F2F7),
        surface = Color(0xFF1A1D24),
        onSurface = Color(0xFFF2F2F7),
        surfaceVariant = Color(0x1FFFFFFF),
        onSurfaceVariant = Color(0xFF9CA0AA),
        outline = Color(0x33FFFFFF),
        inverseSurface = Color(0xEEF2F2F7),
        inverseOnSurface = Color(0xFF0C0E13),
    )

private val Type =
    Typography(
        displaySmall = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp),
        headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
        bodyLarge = TextStyle(fontSize = 17.sp, lineHeight = 25.sp),
        bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
        labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.4.sp),
    )

@Composable
fun XiweiTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalGlass provides if (dark) DarkGlass else LightGlass) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
    }
}
