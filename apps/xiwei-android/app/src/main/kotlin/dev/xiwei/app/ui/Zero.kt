package dev.xiwei.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.xiwei.app.UiState
import dev.xiwei.app.ZeroForm
import dev.xiwei.app.engine.NullAudit

private val SOURCES = listOf("demo" to "示例：没有真实效应", "demo-signal" to "示例：有真实效应", "csv" to "导入 CSV")
private val SPLITS = listOf("sample" to "样本级随机切分", "group" to "按被试分组切分")
private val MODELS = listOf("knn" to "5 近邻", "centroid" to "最近类中心")
private val SELECTS = listOf("none" to "不挑特征", "fold" to "训练折里挑特征", "all" to "切分前用全部数据挑特征")

fun verdictColor(v: String) =
    when (v) {
        "leak" -> Prism.Laser
        "pass" -> Prism.Jade
        else -> Prism.Amber
    }

// ———————————————————— 平行零世界 ————————————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ZeroScreen(
    state: UiState,
    onEdit: (ZeroForm) -> Unit,
    onPickCsv: () -> Unit,
    onRun: () -> Unit,
    onShare: (NullAudit) -> Unit,
) {
    val f = state.zero
    Title("平行零世界", "把标签按被试整组打乱，重跑你的整条流水线。零世界里没有真实信号，分数却还高，就是泄漏。")
    GlassCard("1 · 数据", Prism.Sky) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SOURCES.forEach { (k, label) -> Choice(label, f.data == k, { if (k == "csv") onPickCsv() else onEdit(f.copy(data = k)) }) }
        }
        when {
            f.data == "csv" && f.csvName != null -> Muted("已导入 ${f.csvName}：需要一列 label（标签）、一列 subject（被试编号），其余是数值特征")
            f.data == "csv" -> Muted("CSV 需要一列 label、一列 subject，其余是数值特征")
            else -> Muted("12 个被试各 16 段脑电式数据，每个被试有自己的「指纹」，每人只有一个标签")
        }
    }
    GlassCard("2 · 你的流水线怎么做交叉验证") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SPLITS.forEach { (k, label) -> Choice(label, f.split == k, { onEdit(f.copy(split = k)) }, Prism.Amber) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MODELS.forEach { (k, label) ->
                Choice(label, f.model == k, { onEdit(f.copy(model = k, select = if (k == "knn") "none" else f.select)) })
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SELECTS.forEach { (k, label) ->
                Choice(label, f.select == k, { onEdit(f.copy(select = k, model = if (k == "none") f.model else "centroid")) }, Prism.Amber)
            }
        }
        if (f.select != "none") Muted("挑特征时用最近类中心模型：每个零世界都要重新挑一遍特征，近邻在手机上算不完")
    }
    Pill("跑 100 个零世界", onRun, Modifier.fillMaxWidth(), filled = true, enabled = state.busy == null && (f.data != "csv" || f.csv != null))
    state.audit?.let { a -> Audit(a, f, onEdit, onRun, onShare) }
}

@Composable
private fun Audit(
    a: NullAudit,
    f: ZeroForm,
    onEdit: (ZeroForm) -> Unit,
    onRun: () -> Unit,
    onShare: (NullAudit) -> Unit,
) {
    val tone = verdictColor(a.verdict)
    GlassCard(a.badge?.title?.substringAfter("：") ?: "结果", tone) {
        Text(a.text, style = MaterialTheme.typography.bodyLarge)
        Spectrum(a)
        Fact("真实世界", "AUC %.2f".format(a.real))
        Fact("零世界", "AUC %.2f ± %.2f（${a.worlds} 个）".format(a.nullMean, a.nullSd))
        Fact("p 值", "%.3f".format(a.p))
        Fact("数据", "${a.samples} 个样本、${a.groups} 个被试、${a.features} 个特征")
    }
    if (a.verdict == "leak" && a.split == "sample") {
        Pill("改成按被试分组切分再跑", {
            onEdit(f.copy(split = "group"))
            onRun()
        }, Modifier.fillMaxWidth(), filled = true)
    } else if (a.verdict == "leak" && a.select == "all") {
        Pill("改成只在训练折里挑特征再跑", {
            onEdit(f.copy(select = "fold"))
            onRun()
        }, Modifier.fillMaxWidth(), filled = true)
    }
    a.badge?.let { b ->
        GlassCard("审计徽章 · 可贴进课程报告", tone) {
            Text(b.title, style = MaterialTheme.typography.titleMedium, color = tone)
            b.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, fontFamily = Prism.Mono) }
            Pill("分享徽章图片", { onShare(a) }, Modifier.fillMaxWidth())
        }
    }
}

/** 双世界光谱：零世界 AUC 的分布（柱），真实世界的 AUC（竖线），随机水平 0.5（虚线）。 */
@Composable
private fun Spectrum(a: NullAudit) {
    val bins = 20
    val counts = IntArray(bins).also { c -> a.`null`.forEach { v -> c[(v * bins).toInt().coerceIn(0, bins - 1)]++ } }
    val top = counts.max().coerceAtLeast(1)
    val bar = Prism.Sky
    val line = verdictColor(a.verdict)
    val grid = MaterialTheme.colorScheme.outline
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        val w = size.width / bins
        counts.forEachIndexed { i, c ->
            val h = size.height * c / top
            drawRect(bar.copy(alpha = 0.55f), Offset(i * w + 1, size.height - h), Size(w - 2, h))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
        drawLine(grid, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2f, pathEffect = dash)
        val x = (a.real * size.width).toFloat()
        drawLine(line, Offset(x, 0f), Offset(x, size.height), 5f)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("AUC 0", "0.5 随机", "1").forEach { Text(it, style = MaterialTheme.typography.labelMedium, color = grid) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("▮ 零世界", color = bar, style = MaterialTheme.typography.labelMedium)
        Text("┃ 真实世界", color = line, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** 徽章图片：白底，左边一条判定色，标题加三行数，宽 1080 像素，贴进报告不糊。 */
fun badgeBitmap(a: NullAudit): Bitmap {
    val b = a.badge!!
    val w = 1080
    val h = 120 + 64 * b.lines.size
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(Color.White.toArgb())
    val tone = verdictColor(a.verdict).toArgb()
    c.drawRect(0f, 0f, 18f, h.toFloat(), Paint().apply { color = tone })
    val title =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tone
            textSize = 46f
            typeface = Typeface.DEFAULT_BOLD
        }
    c.drawText(b.title, 56f, 84f, title)
    val body =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1C1C1E.toInt()
            textSize = 34f
            typeface = Typeface.MONOSPACE
        }
    b.lines.forEachIndexed { i, line -> c.drawText(line, 56f, 150f + 64f * i, body) }
    return bmp
}
