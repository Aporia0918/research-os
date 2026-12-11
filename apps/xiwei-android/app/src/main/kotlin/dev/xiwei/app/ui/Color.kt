package dev.xiwei.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * 纸面色板：暖白稿纸做底，墨色分三级，三种语义色只用在字、6dp 圆点、2dp 左边线和 6–8% 的底色上。
 * 砖红 = 唯一改动的前提、泄漏；松绿 = 独立核验通过；赭黄 = 待复测、待核对。
 */
@Immutable
data class Paper(
    val background: Color,
    val surface: Color,
    val elevated: Color,
    val hairline: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val perturb: Color,
    val verified: Color,
    val pending: Color,
    val nullFill: Color,
) {
    val perturbTint get() = perturb.copy(alpha = 0.07f)
    val verifiedTint get() = verified.copy(alpha = 0.07f)
    val pendingTint get() = pending.copy(alpha = 0.08f)
    val inkTint get() = ink.copy(alpha = 0.06f)
}

val LightPaper =
    Paper(
        background = Color(0xFFFAF9F6),
        surface = Color(0xFFF2F0EB),
        elevated = Color(0xFFFFFFFF),
        hairline = Color(0xFF1A1B1E).copy(alpha = 0.09f),
        ink = Color(0xFF1A1B1E),
        inkSecondary = Color(0xFF5C6066),
        inkMuted = Color(0xFF8E9299),
        perturb = Color(0xFFB83B33),
        verified = Color(0xFF1E6B52),
        pending = Color(0xFFA66A14),
        nullFill = Color(0xFF7D8FA6).copy(alpha = 0.22f),
    )

/** 深色只跟随系统，同样是低饱和的墨与纸，不做霓虹。 */
val DarkPaper =
    Paper(
        background = Color(0xFF151618),
        surface = Color(0xFF1D1E21),
        elevated = Color(0xFF242528),
        hairline = Color(0xFFECEAE5).copy(alpha = 0.10f),
        ink = Color(0xFFECEAE5),
        inkSecondary = Color(0xFFA6A9AE),
        inkMuted = Color(0xFF7D8187),
        perturb = Color(0xFFD9776F),
        verified = Color(0xFF6BB396),
        pending = Color(0xFFCF9A4C),
        nullFill = Color(0xFF8FA0B5).copy(alpha = 0.22f),
    )

val LocalPaper = staticCompositionLocalOf { LightPaper }

object Xw {
    val colors: Paper
        @Composable @ReadOnlyComposable
        get() = LocalPaper.current
}
