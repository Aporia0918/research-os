package dev.xiwei.app.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 界面正文用系统无衬线；标题、规则、结论和公式用衬线（中文落到系统的思源宋体，公式再经 [math] 把变量排成斜体）；
 * 代码和所有指标数字用等宽，数字等宽对齐。
 */
object XwType {
    val Serif = FontFamily.Serif
    val Mono = FontFamily.Monospace
    private const val TNUM = "tnum"

    val display =
        TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = 2.sp)
    val title = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp)
    val heading = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 23.sp)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 19.sp)
    val label = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp, fontWeight = FontWeight.Medium)
    val formula = TextStyle(fontFamily = Serif, fontSize = 17.sp, lineHeight = 26.sp, fontFeatureSettings = TNUM)
    val formulaLarge = TextStyle(fontFamily = Serif, fontSize = 23.sp, lineHeight = 36.sp, fontFeatureSettings = TNUM)
    val figure = TextStyle(fontFamily = Mono, fontSize = 28.sp, lineHeight = 32.sp, fontFeatureSettings = TNUM)
    val metric = TextStyle(fontFamily = Mono, fontSize = 13.sp, lineHeight = 19.sp, fontFeatureSettings = TNUM)
    val metricSmall = TextStyle(fontFamily = Mono, fontSize = 11.sp, lineHeight = 15.sp, fontFeatureSettings = TNUM)
    val verdict =
        TextStyle(fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, fontFeatureSettings = TNUM)
}

/** 交给 Material 组件（进度条、系统弹层）的字体表，和上面同一套。 */
val XwTypography =
    Typography(
        titleLarge = XwType.title,
        titleMedium = XwType.heading,
        bodyLarge = XwType.body,
        bodyMedium = XwType.body,
        bodySmall = XwType.small,
        labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
        labelMedium = XwType.label,
    )
