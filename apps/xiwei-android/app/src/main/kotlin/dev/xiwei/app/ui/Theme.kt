package dev.xiwei.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 「光学棱镜实验室」三色语义：琥珀金 = 待破幻觉，激光红 = 扰动前提/盲区，翡翠青 = 验证通过/封印。 */
object Prism {
    val Amber = Color(0xFFD99A1E)
    val Laser = Color(0xFFE5383B)
    val Jade = Color(0xFF12A39A)
    val Mono = FontFamily.Monospace
}

private val Light =
    lightColorScheme(
        primary = Prism.Amber,
        onPrimary = Color(0xFF1B1D21),
        secondary = Prism.Jade,
        error = Prism.Laser,
        background = Color(0xFFF7F7F5),
        onBackground = Color(0xFF1B1D21),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF1B1D21),
        surfaceVariant = Color(0xFFECECE8),
        onSurfaceVariant = Color(0xFF5C5F66),
        outline = Color(0xFFD5D5CF),
    )

private val Dark =
    darkColorScheme(
        primary = Prism.Amber,
        onPrimary = Color(0xFF0F1115),
        secondary = Prism.Jade,
        error = Prism.Laser,
        background = Color(0xFF0F1115),
        onBackground = Color(0xFFE8E9EC),
        surface = Color(0xFF181B21),
        onSurface = Color(0xFFE8E9EC),
        surfaceVariant = Color(0xFF22262E),
        onSurfaceVariant = Color(0xFF9EA3AD),
        outline = Color(0xFF2E333C),
    )

private val Type =
    Typography(
        headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp),
        titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
        bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
        labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp),
    )

@Composable
fun XiweiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, typography = Type, content = content)
}
