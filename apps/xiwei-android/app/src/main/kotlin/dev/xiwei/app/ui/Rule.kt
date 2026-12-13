package dev.xiwei.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.xiwei.app.Home
import dev.xiwei.app.RuleForm
import dev.xiwei.app.UiState
import dev.xiwei.app.engine.Example
import dev.xiwei.app.engine.RuleCheck
import java.util.Date

// ———————————————————— 规则与反例（CEGIS） ————————————————————

/**
 * 学生把理解写成三行规则：对象 / 条件 / 结论，方向是充分 ⇒ 或充要 ⇔。引擎在有界函数族里找最短反例，
 * 附一张小折线图和修补建议；之前各版的反例全部回归，排除了的标绿。找不到反例就照实说范围，不说得证。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleScreen(
    state: UiState,
    home: Home,
    onBack: () -> Unit,
    onEdit: (RuleForm) -> Unit,
    onOrganize: () -> Unit,
    onCheck: () -> Unit,
) {
    val t = state.template ?: return
    val f = state.rule
    val idle = state.busy == null
    TopBar("规则与反例", onBack)
    PaperField(f.words, { onEdit(f.copy(words = it)) }, "用自己的话写：奇函数在对称区间上的积分等于 0", minHeight = 64.dp)
    TextAction("整理成条件和结论", onOrganize, enabled = f.words.isNotBlank() && idle, style = XwType.small)

    RuleLine("对象") { Text(math("∫ₐᵇ f(x) dx"), style = XwType.formula, color = Xw.colors.ink) }
    RuleLine("条件") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            t.atoms.forEach { (k, text) ->
                FormulaPremiseChip(text, if (k in f.conditions) ChipState.SELECTED else ChipState.IDLE, XwType.small) {
                    onEdit(f.copy(conditions = if (k in f.conditions) f.conditions - k else f.conditions + k))
                }
            }
        }
    }
    RuleLine("结论") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            t.claims.forEach { (k, text) ->
                FormulaPremiseChip(text, if (f.claim == k) ChipState.SELECTED else ChipState.IDLE, XwType.formula) {
                    onEdit(f.copy(claim = k))
                }
            }
        }
    }
    SegmentedControl(listOf(false to "充分 ⇒", true to "充要 ⇔"), f.iff, { onEdit(f.copy(iff = it)) })
    val cond = t.atoms.filterKeys { it in f.conditions }.values.joinToString("，且 ").ifEmpty { "（没有条件）" }
    Text("$cond  ${if (f.iff) "⇔" else "⇒"}  ${t.claims[f.claim]}", style = XwType.heading, color = Xw.colors.ink)
    PrimaryButton("检验这条规则", onCheck, enabled = idle)

    state.checked?.let { Checked(it, t.atoms) { k -> onEdit(f.copy(conditions = f.conditions + k)) } }

    if (home.rules.isNotEmpty()) {
        SectionLabel("版本", trailing = "${home.rules.size} 版")
        home.rules.asReversed().forEachIndexed { i, rv ->
            HairlineListRow(
                rv.text.substringAfter("条件：").substringBefore("；结论").ifBlank { rv.text },
                meta = "第 ${home.rules.size - i} 版 · ${day.format(Date(rv.at))}",
                titleStyle = XwType.small,
            )
        }
    }
}

/** 三行规则的一行：左边一列灰色小字标签，右边内容。 */
@Composable
private fun RuleLine(
    label: String,
    content: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = XwType.label, color = Xw.colors.inkMuted, modifier = Modifier.width(44.dp).padding(top = 6.dp))
        Column(Modifier.weight(1f)) { content() }
    }
    Hairline()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Checked(
    c: RuleCheck,
    atoms: Map<String, String>,
    onAdd: (String) -> Unit,
) {
    val ce = c.counterexample
    if (ce != null) {
        SectionLabel(if (ce.breaks == "conv") "最短反例 · 推翻的是逆方向" else "最短反例")
        Text(math(ce.text), style = XwType.formula, color = Xw.colors.perturb)
        if (ce.plot.size > 1) MiniPlot(ce)
        ce.why?.let { Text(it, style = XwType.body, color = Xw.colors.ink) }
        val fixes = ce.fix.mapNotNull { label -> atoms.entries.firstOrNull { it.value == label } }
        if (fixes.isNotEmpty()) {
            Text("建议修补：补上其中一条再检验", style = XwType.small, color = Xw.colors.inkSecondary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                fixes.forEach { (k, label) -> FormulaPremiseChip("+ $label", ChipState.IDLE, XwType.small) { onAdd(k) } }
            }
        }
    } else {
        Note(
            "当前${c.family.ifBlank { "有界函数族" }}（约 ${c.searched} 候选）内未检出反例 · 不等同于严格证明" +
                if (c.complete) "" else "\n时间到了，这个范围没查完。",
            Xw.colors.verified,
            textColor = Xw.colors.ink,
        )
    }
    if (c.support?.trivial == true) {
        Note("条件收得太紧：族里没有一个非零函数同时满足，这条规则成了空话。", Xw.colors.perturb)
    }
    if (c.regression.isNotEmpty()) {
        SectionLabel("旧反例回归", trailing = "${c.regression.count { it.still == false }}/${c.regression.size} 已排除")
        c.regression.forEachIndexed { i, e ->
            HairlineListRow(
                e.text,
                titleStyle = XwType.formula,
                dot =
                    when (e.still) {
                        false -> Xw.colors.verified
                        true -> Xw.colors.perturb
                        null -> Xw.colors.inkMuted
                    },
                trailing =
                    when (e.still) {
                        false -> "已排除"
                        true -> "仍是反例"
                        null -> "判不了"
                    },
                trailingColor =
                    when (e.still) {
                        false -> Xw.colors.verified
                        true -> Xw.colors.perturb
                        null -> Xw.colors.inkMuted
                    },
                divider = i < c.regression.lastIndex,
            )
        }
    }
}

/** 反例的小折线图：f(x) 在 [a, b] 上，细坐标轴，算不出的点断开（比如 1/x 在 0 处）。 */
@Composable
private fun MiniPlot(e: Example) {
    val c = Xw.colors
    val pts = e.plot.mapNotNull { p -> p.getOrNull(0)?.let { x -> x to p.getOrNull(1) } }
    val ys = pts.mapNotNull { it.second }.filter { it.isFinite() }.sorted()
    if (ys.isEmpty()) return
    // 去掉两头各 5% 的极端值，免得 1/x 在 0 附近把整张图压扁
    val lo = ys[(ys.size * 0.05).toInt()].coerceAtMost(0.0)
    val hi = ys[(ys.size * 0.95).toInt().coerceAtMost(ys.lastIndex)].coerceAtLeast(0.0)
    val span = (hi - lo).takeIf { it > 1e-9 } ?: 1.0
    Canvas(Modifier.fillMaxWidth().height(96.dp)) {
        val x0 = pts.first().first
        val x1 = pts.last().first

        fun px(x: Double) = ((x - x0) / (x1 - x0) * size.width).toFloat()

        fun py(y: Double) = (size.height * (1 - (y - lo) / span * 0.9 - 0.05)).toFloat()
        val axis = 0.5.dp.toPx()
        drawLine(c.inkMuted, Offset(0f, py(0.0)), Offset(size.width, py(0.0)), axis)
        if (x0 < 0 && x1 > 0) drawLine(c.inkMuted, Offset(px(0.0), 0f), Offset(px(0.0), size.height), axis)
        val path = Path()
        var pen = false
        pts.forEach { (x, y) ->
            // 超出画幅的点（1/x 靠近 0 处）直接断开，不压成一条平线
            if (y == null || !y.isFinite() || y < lo - span * 0.05 || y > hi + span * 0.05) {
                pen = false
            } else {
                if (pen) path.lineTo(px(x), py(y)) else path.moveTo(px(x), py(y))
                pen = true
            }
        }
        drawPath(path, c.perturb, style = Stroke(1.5.dp.toPx()))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("x = ${e.a}", style = XwType.metricSmall, color = Xw.colors.inkMuted)
        Text("f(x) = ${e.f}", style = XwType.metricSmall, color = Xw.colors.inkSecondary)
        Text("x = ${e.b}", style = XwType.metricSmall, color = Xw.colors.inkMuted)
    }
}
