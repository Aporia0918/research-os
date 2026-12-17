package dev.xiwei.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.xiwei.app.Guess
import dev.xiwei.app.UiState
import dev.xiwei.app.engine.Checkup
import dev.xiwei.app.engine.EditOption
import dev.xiwei.app.engine.StepMark
import dev.xiwei.app.engine.Traps
import dev.xiwei.app.engine.WhatIf

// ———————————————————— AI 解答体检 ————————————————————

/**
 * AI 解答逐步的核对标记：本题条件下成立 √，不成立 ×，求解器算不出 ?（不判错）。
 * 下面一句说首个不成立的那步错在哪；每步右边小字是「改哪个前提它就不成立」。结论全由求解器算出。
 */
@Composable
fun CheckupList(c: Checkup) {
    val colors = Xw.colors
    SectionLabel("AI 解答体检 · 求解器逐步核对")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        c.steps.forEachIndexed { i, s -> StepRow(i + 1, s) }
    }
    val tone =
        when (c.verdict) {
            "pass" -> colors.verified
            "unsure", "review" -> colors.pending
            else -> colors.perturb
        }
    Note(c.why, tone, textColor = colors.ink)
}

@Composable
private fun StepRow(
    n: Int,
    s: StepMark,
) {
    val colors = Xw.colors
    val (mark, tone) =
        when (s.status) {
            "ok" -> "√" to colors.verified
            "broken" -> "×" to colors.perturb
            else -> "?" to colors.inkMuted
        }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(mark, style = XwType.formula, color = tone, modifier = Modifier.width(16.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(math("第 $n 步  = ${s.text}"), style = XwType.formula, color = Xw.colors.ink)
            if (s.depends.isNotEmpty()) {
                Text("改「${s.depends.joinToString("」或「")}」这步就不成立", style = XwType.label, color = colors.inkMuted)
            }
        }
    }
}

// ———————————————————— 方法前提核查 ————————————————————

/**
 * 洛必达法则、等价无穷小替换在这道题上能不能用：求解器逐条查前提（0/0 或 ∞/∞、f′/g′ 的极限存在；加减里各项换完主部抵消没有）。
 * 接在 AI 解答体检后面，说清 AI 那一步为什么不能这样做。
 */
@Composable
fun TrapsList(t: Traps) {
    val colors = Xw.colors
    SectionLabel("方法前提核查 · 求解器逐条检验")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        t.items.forEach { i ->
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (i.ok) "√" else "×",
                    style = XwType.formula,
                    color = if (i.ok) colors.verified else colors.perturb,
                    modifier = Modifier.width(16.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("${i.method}：${if (i.ok) "这题能用" else "这题不能这样用"}", style = XwType.body, color = colors.ink)
                    Text(i.why, style = XwType.small, color = colors.inkSecondary)
                    if (i.detail.isNotBlank()) Text(math(i.detail), style = XwType.label, color = colors.inkMuted)
                }
            }
        }
    }
}

// ———————————————————— 你来改一处 ————————————————————

/**
 * 学生自己改一处：点题面上的一个前提，从候选里挑新值，先预测答案变不变（会变就写变成多少，可不写），
 * 再由求解器判定，并说 AI 原解法哪一步不能照搬；改后题目不成立就说为什么。预测只记一笔，不动掌握度。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.EditScreen(
    state: UiState,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onJudge: (String, EditOption, Guess, String) -> Unit,
) {
    val p = state.parsed ?: return
    val rows = state.edits?.premises ?: return
    var slot by rememberSaveable { mutableStateOf<String?>(null) }
    var key by rememberSaveable { mutableStateOf<String?>(null) }
    var guess by rememberSaveable { mutableStateOf<Guess?>(null) }
    var typed by rememberSaveable { mutableStateOf("") }
    val row = rows.firstOrNull { it.id == slot }
    val option = row?.options?.firstOrNull { it.key == key }
    val r = state.whatIf

    fun reset(block: () -> Unit) {
        block()
        if (r != null) onClear()
    }

    TopBar(onBack = onBack)
    Text("你来改一处", style = XwType.title, color = Xw.colors.ink)
    Text("点一处前提，挑个新值，先猜答案会不会变，再让求解器判。", style = XwType.small, color = Xw.colors.inkSecondary)
    Stage {
        FormulaText(
            p.segments,
            XwType.formulaLarge,
            center = true,
            chip = { ids ->
                when {
                    ids.none { id -> rows.any { it.id == id } } -> null
                    slot in ids -> ChipState.SELECTED
                    else -> ChipState.IDLE
                }
            },
            onTap = { ids ->
                reset {
                    slot = ids.firstOrNull { id -> rows.any { it.id == id } }
                    key = null
                }
            },
        )
    }
    // 不在题面上的前提（比如外层绝对值）也能从这里挑
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { e ->
            FormulaPremiseChip(e.label, if (e.id == slot) ChipState.SELECTED else ChipState.IDLE, XwType.small) {
                reset {
                    slot = e.id
                    key = null
                }
            }
        }
    }
    row?.let { e ->
        SectionLabel("「${e.label}」现在是 ${e.now}，改成")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            e.options.forEach { o ->
                val label = if (o.critical) "${o.text} · 临界" else o.text
                FormulaPremiseChip(label, if (o.key == key) ChipState.SELECTED else ChipState.IDLE, XwType.formula) {
                    reset { key = o.key }
                }
            }
        }
    }
    if (state.scanning) Text("正在逐点找参数的临界值，找到了会加进候选", style = XwType.label, color = Xw.colors.inkMuted)
    if (option != null) {
        SectionLabel("先预测：答案会变吗")
        SegmentedControl(
            listOf(Guess.CHANGE, Guess.SAME).map { it to it.label },
            guess,
            { g -> reset { guess = g } },
        )
        if (guess == Guess.CHANGE) {
            PaperField(typed, { reset { typed = it } }, "变成多少（可不写）：-1、1/2、不存在、∞", mono = true, singleLine = true)
        }
    }
    r?.let { Verdict(it, guess) }
    // 判完再给分段：先预测，再看参数在哪里跨过临界值
    if (r != null) row?.regions?.let { Note("${row.label}逐点算出的分段：$it", Xw.colors.inkMuted) }
    Push()
    if (r == null) {
        PrimaryButton("让求解器判定", {
            onJudge(row!!.id, option!!, guess!!, typed)
        }, enabled = option != null && guess != null && state.busy == null)
    } else {
        PrimaryButton("再改一处", {
            reset {
                slot = null
                key = null
                guess = null
                typed = ""
            }
        })
    }
    TextAction("返回", onBack, Modifier.align(Alignment.CenterHorizontally), style = XwType.small)
}

/** 判定结果：预测对不对，答案从什么变成什么，AI 原解法哪一步不能照搬。 */
@Composable
private fun Verdict(
    r: WhatIf,
    guess: Guess?,
) {
    val c = Xw.colors
    val (headline, tone) =
        when {
            r.verdict == "ill" -> "这样改，题目不成立" to c.pending
            r.predicted == true && r.guessRight == false -> "变不变猜对了，新答案不对" to c.pending
            r.predicted == true -> "你猜对了" to c.verified
            else -> "猜错了：答案${if (r.verdict == "changed") "会变" else "不变"}" to c.perturb
        }
    Text(headline, style = XwType.heading, color = tone)
    r.explain?.let { Text(it, style = XwType.small, color = c.inkSecondary) }
    if (r.after != null && r.before != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(math("${r.before.text}  →  ${r.after.text}"), style = XwType.formulaLarge, color = c.ink)
            Spacer(Modifier.weight(1f))
            Text(if (guess == Guess.CHANGE) "你猜会变" else "你猜不变", style = XwType.label, color = c.inkMuted)
        }
    }
    Note(r.why, if (r.verdict == "ill") c.pending else c.perturb, textColor = c.ink, style = XwType.body)
    r.ai?.let { Note(it.text, c.inkMuted) }
    r.method?.takeIf { it.broken.isNotEmpty() }?.let {
        Note("「${it.name}」在新题上不成立的一步：${it.broken.first()}", c.inkMuted)
    }
}
