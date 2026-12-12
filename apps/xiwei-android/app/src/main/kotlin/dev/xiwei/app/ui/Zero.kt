package dev.xiwei.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.xiwei.app.UiState
import dev.xiwei.app.ZeroForm
import dev.xiwei.app.engine.NullAudit
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sqrt

private const val WORLDS = 100
private const val LEAK_LINE = 0.55

private val SOURCES = listOf("demo" to "示例 · 无效应", "demo-signal" to "示例 · 有效应", "csv" to "导入 CSV")
private val SPLITS = listOf("sample" to "样本级随机", "group" to "按组切分")
private val MODELS = listOf("knn" to "5 近邻", "centroid" to "最近类中心")
private val SELECTS = listOf("none" to "不挑特征", "fold" to "训练折内挑", "all" to "切分前全量挑")

/** 审计输入的指纹：CSV 原文，或内置示例的参数。收据上印前 12 位，复现时对得上就是同一份数据。 */
fun fingerprint(f: ZeroForm): String {
    val src = if (f.data == "csv") f.csv.orEmpty() else "xiwei-demo signal=${f.signal} seed=0"
    return MessageDigest.getInstance("SHA-256").digest(src.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** 流水线摘要：几行等宽的「键 值」，收据、徽章和报告摘要都用这一份。 */
fun pipeline(
    f: ZeroForm,
    group: String?,
): List<Pair<String, String>> =
    listOf(
        "dataset" to
            if (f.data == "csv") {
                f.csvName ?: "（未导入）"
            } else if (f.signal > 0) {
                "demo · 12 组 × 16 段 · 有效应"
            } else {
                "demo · 12 组 × 16 段 · 无效应"
            },
        "group_id" to (group ?: "subject"),
        "split" to if (f.split == "group") "GroupKFold(5)" else "KFold(5) · 不分组",
        "select" to
            when (f.select) {
                "fold" -> "训练折内"
                "all" -> "切分前 · 用到了全部标签"
                else -> "无"
            },
        "model" to if (f.model == "knn") "kNN(k = 5)" else "nearest centroid",
        "B" to "$WORLDS · 组间置换",
    )

private fun verdictWord(a: NullAudit) =
    when {
        a.refused -> "REFUSED BY DESIGN"
        a.verdict == "leak" -> "LEAKAGE ALERT"
        else -> "PASS"
    }

/** 复制到剪贴板的报告摘要：判定、流水线、关键数、指纹。 */
fun reportText(
    a: NullAudit,
    f: ZeroForm,
): String =
    buildString {
        appendLine("析微 · 平行零世界审计：${verdictWord(a)}")
        pipeline(f, a.group.ifBlank { null }).forEach { (k, v) -> appendLine("$k: $v") }
        if (a.refused) {
            appendLine("按设计拒跑：${a.error}")
        } else {
            appendLine("real AUC = %.2f · null = %.2f ± %.2f · p = %.3f".format(a.real, a.nullMean, a.nullSd, a.p))
            appendLine("判据：零世界均值 > $LEAK_LINE 即报泄漏")
            appendLine(a.text)
        }
        append("sha256: ${fingerprint(f).take(12)}")
    }

// ———————————————————— 平行零世界 · 抗泄漏统计审计 ————————————————————

@Composable
fun ZeroScreen(
    state: UiState,
    onBack: () -> Unit,
    onEdit: (ZeroForm) -> Unit,
    onPickCsv: () -> Unit,
    onRun: () -> Unit,
    onExport: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    TopBar("平行零世界 · 抗泄漏统计审计", onBack)
    BoxWithConstraints {
        if (maxWidth >= 720.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { Config(state, onEdit, onPickCsv, onRun) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Result(state, onEdit, onRun, onExport, onCopy)
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Config(state, onEdit, onPickCsv, onRun)
                Result(state, onEdit, onRun, onExport, onCopy)
            }
        }
    }
}

@Composable
private fun ColumnScope.Config(
    state: UiState,
    onEdit: (ZeroForm) -> Unit,
    onPickCsv: () -> Unit,
    onRun: () -> Unit,
) {
    val f = state.zero
    Text(
        "把标签按组整组打乱，重跑整条流水线。零世界里没有真实信号，分数却还高，就是泄漏。",
        style = XwType.small,
        color = Xw.colors.inkSecondary,
    )
    SectionLabel("数据")
    SegmentedControl(SOURCES, f.data, { if (it == "csv") onPickCsv() else onEdit(f.copy(data = it)) })
    SectionLabel("切分")
    SegmentedControl(SPLITS, f.split, { onEdit(f.copy(split = it)) })
    SectionLabel("模型")
    SegmentedControl(MODELS, f.model, { onEdit(f.copy(model = it, select = if (it == "knn") "none" else f.select)) })
    SectionLabel("特征选择")
    SegmentedControl(SELECTS, f.select, { onEdit(f.copy(select = it, model = if (it == "none") f.model else "centroid")) })
    SectionLabel("流水线")
    Spec(pipeline(f, state.audit?.group?.ifBlank { null }))
    PrimaryButton("跑 B = $WORLDS 个零世界", onRun, enabled = state.busy == null && (f.data != "csv" || f.csv != null))
    if (f.data == "csv") {
        Text("CSV 需要一列 label、一列组号（subject / group_id 等），其余是数值特征。", style = XwType.small, color = Xw.colors.inkMuted)
    }
}

/** 等宽的键值块：键灰、值墨。键按字数补空格对齐，不写死列宽，放大字号也不会把键挤成两行。 */
@Composable
private fun Spec(rows: List<Pair<String, String>>) {
    val w = rows.maxOf { it.first.length } + 2
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        rows.forEach { (k, v) ->
            Row {
                Text(k.padEnd(w), style = XwType.metric, color = Xw.colors.inkMuted, maxLines = 1)
                Text(v, style = XwType.metric, color = Xw.colors.ink, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ColumnScope.Result(
    state: UiState,
    onEdit: (ZeroForm) -> Unit,
    onRun: () -> Unit,
    onExport: (String) -> Unit,
    onCopy: (String) -> Unit,
) {
    val a = state.audit ?: return
    val f = state.zero
    val c = Xw.colors
    val sha = remember(f.data, f.csv, f.signal) { fingerprint(f).take(12) } // CSV 可能有 2 MB，别每帧都算
    val tone =
        when {
            a.refused -> c.pending
            a.verdict == "leak" -> c.perturb
            else -> c.verified
        }
    Hairline()
    if (!a.refused) Density(a)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatusDot(tone)
        Text(verdictWord(a), style = XwType.verdict, color = tone)
        if (a.refused) Text("按设计拒跑", style = XwType.heading, color = c.ink)
    }
    if (a.refused) {
        Note(a.error ?: "数据不满足组间置换的前提", c.pending, textColor = c.ink, style = XwType.body)
        Text("不给一个不可信的数：前提不满足时，零世界的分布本身就没有意义。", style = XwType.small, color = c.inkSecondary)
    } else {
        Text(a.text, style = XwType.body, color = c.ink)
        Spec(
            listOf(
                "real" to "AUC = %.2f".format(a.real),
                "null" to "%.2f ± %.2f（B = ${a.worlds}）".format(a.nullMean, a.nullSd),
                "p" to "%.3f".format(a.p),
                "data" to "${a.samples} 样本 · ${a.groups} 组 · ${a.features} 特征",
                "sha256" to sha,
            ),
        )
        when {
            a.verdict == "leak" && a.split == "sample" ->
                PrimaryButton("改成按组切分再跑", {
                    onEdit(f.copy(split = "group"))
                    onRun()
                })
            a.verdict == "leak" && a.select == "all" ->
                PrimaryButton("改成训练折内挑特征再跑", {
                    onEdit(f.copy(select = "fold"))
                    onRun()
                })
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        if (!a.refused) TextAction("导出矢量徽章", { onExport(badgeSvg(a, f)) }, style = XwType.small)
        TextAction("复制报告摘要", { onCopy(reportText(a, f)) }, style = XwType.small)
    }
}

/**
 * 零世界 AUC 的核密度（灰蓝填充，Silverman 带宽），真实分数一根墨色竖线，泄漏判据 0.55 一根红色虚线。
 * 横轴固定 0–1，不同次审计放在一起比得了。
 */
@Composable
private fun Density(a: NullAudit) {
    val c = Xw.colors
    val measurer = rememberTextMeasurer()
    val curve =
        remember(a.`null`) {
            val xs = a.`null`
            val n = xs.size.coerceAtLeast(1)
            val mean = xs.average()
            val sd = sqrt(xs.sumOf { (it - mean).pow(2) } / n).coerceAtLeast(0.01)
            val h = (1.06 * sd * n.toDouble().pow(-0.2)).coerceAtLeast(0.012) // 全部相同时也画出一个窄峰
            (0..200).map { i ->
                val x = i / 200.0
                x to xs.sumOf { exp(-0.5 * ((x - it) / h).pow(2)) } / (n * h)
            }
        }
    val top = curve.maxOf { it.second }.coerceAtLeast(1e-9)
    Canvas(Modifier.fillMaxWidth().height(150.dp)) {
        val base = size.height - 18.dp.toPx()

        fun px(x: Double) = (x * size.width).toFloat()

        fun py(y: Double) = (base - y / top * (base - 22.dp.toPx())).toFloat()
        val area =
            Path().apply {
                moveTo(0f, base)
                curve.forEach { (x, y) -> lineTo(px(x), py(y)) }
                lineTo(size.width, base)
                close()
            }
        drawPath(area, c.nullFill, style = Fill)
        drawLine(c.inkMuted, Offset(0f, base), Offset(size.width, base), 0.5.dp.toPx())
        listOf(0.0, 0.5, 1.0).forEach { t ->
            val label = measurer.measure("%.1f".format(t), XwType.metricSmall.copy(color = c.inkMuted))
            val x = (px(t) - label.size.width * t).toFloat()
            drawText(label, topLeft = Offset(x, base + 3.dp.toPx()))
        }
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
        drawLine(c.perturb, Offset(px(LEAK_LINE), 14.dp.toPx()), Offset(px(LEAK_LINE), base), 1.dp.toPx(), pathEffect = dash)
        val leak = measurer.measure("$LEAK_LINE", XwType.metricSmall.copy(color = c.perturb))
        drawText(leak, topLeft = Offset(px(LEAK_LINE) - leak.size.width / 2f, 0f))
        drawLine(c.ink, Offset(px(a.real), 14.dp.toPx()), Offset(px(a.real), base), 1.5.dp.toPx())
        val real = measurer.measure("AUC = %.2f".format(a.real), XwType.metricSmall.copy(color = c.ink))
        val rx = (px(a.real) - real.size.width / 2f).coerceIn(0f, size.width - real.size.width)
        // 真实分数和 0.55 挨得太近时，标签挪到第二行，免得叠在一起
        val clash = abs(px(a.real) - px(LEAK_LINE)) < (real.size.width + leak.size.width) / 2f
        drawText(real, topLeft = Offset(rx, if (clash) leak.size.height.toFloat() else 0f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Legend(c.nullFill, "零世界 AUC 分布")
        Legend(c.ink, "真实分数")
        Legend(c.perturb, "泄漏判据")
    }
}

@Composable
private fun Legend(
    color: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        StatusDot(color)
        Text(text, style = XwType.metricSmall, color = Xw.colors.inkSecondary)
    }
}

/** 矢量徽章：纯 SVG，贴进报告、论文附录放大也不糊。只放复现这次审计需要的数。 */
fun badgeSvg(
    a: NullAudit,
    f: ZeroForm,
): String {
    val tone =
        when (a.verdict) {
            "leak" -> "#B83B33"
            else -> "#1E6B52"
        }
    val rows =
        pipeline(f, a.group.ifBlank { null }) +
            listOf(
                "real" to "AUC = %.2f".format(a.real),
                "null" to "%.2f ± %.2f".format(a.nullMean, a.nullSd),
                "p" to "%.3f".format(a.p),
                "sha256" to fingerprint(f).take(12),
            )
    val h = 96 + rows.size * 22

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return buildString {
        append("""<svg xmlns="http://www.w3.org/2000/svg" width="560" height="$h" viewBox="0 0 560 $h">""")
        append("""<rect width="560" height="$h" fill="#FAF9F6"/>""")
        append("""<rect width="3" height="$h" fill="$tone"/>""")
        append("""<text x="24" y="34" font-family="serif" font-size="15" fill="#5C6066">析微 · 平行零世界审计</text>""")
        append("""<text x="24" y="64" font-family="monospace" font-size="22" font-weight="600" fill="$tone">${verdictWord(a)}</text>""")
        append("""<line x1="24" y1="78" x2="536" y2="78" stroke="#1A1B1E" stroke-opacity="0.09" stroke-width="0.5"/>""")
        rows.forEachIndexed { i, (k, v) ->
            val y = 102 + i * 22
            append("""<text x="24" y="$y" font-family="monospace" font-size="13" fill="#8E9299">${esc(k)}</text>""")
            append("""<text x="112" y="$y" font-family="monospace" font-size="13" fill="#1A1B1E">${esc(v)}</text>""")
        }
        append("</svg>")
    }
}
