package dev.xiwei.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/** 主流程永远在纸面上；深色只在系统切到深色时跟随。Material 的配色从纸面色板映射过去，给输入框、底部抽屉这些原生控件用。 */
@Composable
fun XiweiTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val p = if (dark) DarkPaper else LightPaper
    val scheme =
        (if (dark) darkColorScheme() else lightColorScheme()).copy(
            primary = p.ink,
            onPrimary = p.background,
            secondary = p.inkSecondary,
            error = p.perturb,
            background = p.background,
            onBackground = p.ink,
            surface = p.elevated,
            onSurface = p.ink,
            surfaceVariant = p.surface,
            onSurfaceVariant = p.inkSecondary,
            surfaceContainerLow = p.elevated,
            surfaceContainer = p.elevated,
            outline = p.hairline,
            outlineVariant = p.hairline,
        )
    CompositionLocalProvider(LocalPaper provides p) {
        MaterialTheme(colorScheme = scheme, typography = XwTypography, content = content)
    }
}
