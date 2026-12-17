package dev.xiwei.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import dev.xiwei.app.Home
import dev.xiwei.app.Mode
import dev.xiwei.app.UiState
import dev.xiwei.app.engine.Graded
import dev.xiwei.app.engine.Side
import dev.xiwei.app.ledger.Evidence
import java.util.Date

/** 步骤页顶上：返回、右边的步骤刻度，下面一行衬线标题。 */
@Composable
private fun StepHeader(
    step: Int,
    title: String,
    onBack: () -> Unit,
) {
    TopBar(onBack = onBack) { Steps(step) }
    Text(title, style = XwType.title, color = Xw.colors.ink)
}

// ———————————————————— 步骤 1/2 · 识别关键前提 ————————————————————

/**
 * 原题和 AI 解析折叠锁住，只留题面。前提积木嵌在大号公式里，点中的反白。
 * 核验：点中后按条件依赖图给反馈，点到无关的一处就展开灰色脚注；训练：点哪处就只改哪处。
 * 第一道变式在后台预计算时，底部一根 1.5dp 细线。
 */
@Composable
fun ColumnScope.PremiseScreen(
    state: UiState,
    onBack: () -> Unit,
    onPick: (List<String>) -> Unit,
    onNext: () -> Unit,
    onLater: () -> Unit,
    onEdit: () -> Unit,
) {
    val p = state.parsed ?: return
    val train = state.mode == Mode.TRAIN
    var analysis by rememberSaveable { mutableStateOf(false) }
    StepHeader(1, "识别关键前提", onBack)
    Accordion(
        "原题与 AI 解析",
        analysis,
        { analysis = !analysis },
        meta = if (train) null else "作答后解锁",
        locked = !train,
    ) {
        p.claim?.let { Text("AI 的结论：$it", style = XwType.body, color = Xw.colors.ink) }
        p.steps.forEachIndexed { i, s -> Text("${i + 1}. $s", style = XwType.small, color = Xw.colors.inkSecondary) }
        // 从账本重开的题没存原解答文字，但体检结果还在，就不说「没有附解答」
        val bare = p.claim == null && p.steps.isEmpty() && state.checkup == null
        if (bare) Text("这道题没有附 AI 的解答。", style = XwType.small, color = Xw.colors.inkMuted)
        state.checkup?.let { CheckupList(it) }
        state.traps?.let { TrapsList(it) }
    }
    Text(
        if (train) "点一处前提，引擎只改它；改了答案和方法都不变的会灰掉。" else "哪一处前提一改，结论或原方法就会变？点它。",
        style = XwType.small,
        color = Xw.colors.inkSecondary,
    )
    val picked = state.picked
    Stage {
        FormulaText(
            p.segments,
            XwType.formulaLarge,
            center = true,
            chip = { ids ->
                when {
                    train && state.lit != null && ids.none { it in state.lit } -> null
                    ids.all { it in state.notWalls } -> ChipState.MUTED
                    picked != null && ids == picked -> ChipState.SELECTED
                    else -> ChipState.IDLE
                }
            },
            onTap = if (state.busy == null) onPick else null,
        )
    }
    if (!train && picked != null) Footnote(state, picked)
    if (train) {
        p.aiKey?.let { key ->
            val label = p.premises.firstOrNull { it.id == key }?.label ?: key
            Note("大模型认为关键在「$label」。点它，让符号引擎验一验。", Xw.colors.inkMuted)
        }
    }
    p.premises.filter { it.id in state.notWalls }.forEach {
        Text("${it.label}「${it.text}」：改了答案和方法都不变", style = XwType.small, color = Xw.colors.inkMuted)
    }
    Push()
    if (state.precomputing) Text("正在后台出第一道变式、过四道门控", style = XwType.metricSmall, color = Xw.colors.inkMuted)
    ProgressThread(state.precomputing)
    PrimaryButton(if (train) "让引擎挑一处" else "进入步骤 2 · 反事实变式核验", onNext, enabled = state.busy == null)
    if (train) {
        TextAction("你来改一处", onEdit, Modifier.align(Alignment.CenterHorizontally), enabled = state.busy == null, style = XwType.small)
    } else {
        TextAction("稍后再核验", onLater, Modifier.align(Alignment.CenterHorizontally), style = XwType.small)
    }
}

/** 点中一处之后的脚注：关键前提给一句确认，干扰项展开灰色脚注说为什么无关；还没算出敏感度就照实说。 */
@Composable
private fun Footnote(
    state: UiState,
    picked: List<String>,
) {
    val senses = state.senses.filter { it.id in picked }
    val label = state.parsed?.premises?.firstOrNull { it.id in picked }?.label ?: "这一处"
    when {
        senses.isEmpty() -> Note("条件依赖图还在算这一处的敏感度。", Xw.colors.inkMuted)
        senses.any { it.wall } ->
            Note("「$label」是关键前提：改动它，结论或原方法会变。下一步看你能不能说出怎么变。", Xw.colors.verified)
        else -> {
            val score = senses.mapNotNull { it.score }.maxOrNull()
            Note(
                "「$label」改了几乎不影响结论和方法" + (score?.let { "（敏感度 %.2f）".format(it) } ?: "") +
                    "。它是干扰项：看着显眼，但不是这道题的承重墙。换一处再试。",
                Xw.colors.inkMuted,
            )
        }
    }
}

// ———————————————————— 步骤 2/2 · 反事实变式核验 ————————————————————

/** 交卷前的三种判断：结论改变、结论不变、原方法失效（再指出哪一步）。 */
private enum class Claim(
    val label: String,
) {
    CHANGE("结论改变"),
    SAME("结论不变"),
    BROKEN("原方法失效"),
}

@Composable
fun ColumnScope.VariantScreen(
    state: UiState,
    home: Home,
    onBack: () -> Unit,
    onGuess: (Guess) -> Unit,
    onReason: (String?) -> Unit,
    onHint: () -> Unit,
    onReference: () -> Unit,
    onSubmit: (String, Int) -> Unit,
    onSkip: () -> Unit,
    onNext: () -> Unit,
    onRules: () -> Unit,
    onHome: () -> Unit,
    onEdit: () -> Unit,
) {
    val g = state.round ?: return
    StepHeader(2, "反事实变式核验", onBack)
    val o = g.original
    val v = g.variant
    if (o == null || v == null) {
        Text("本题暂无通过门控的有效变式", style = XwType.heading, color = Xw.colors.ink)
        Note(g.error ?: "每一处前提改动都没能同时过完四道门控。", Xw.colors.inkMuted)
        Text("引擎宁可不出题，也不出一道答案判不准的题。这道题已留在队列里。", style = XwType.small, color = Xw.colors.inkSecondary)
        Push()
        PrimaryButton("回到工作台", onHome)
        return
    }
    val r = state.graded
    if (r == null) {
        Answer(state, o, v, onGuess, onReason, onHint, onReference, onSubmit, onSkip)
    } else {
        Reveal(
            state,
            home,
            r,
            o,
            v,
            onNext,
            onRules,
            onHome,
            onEdit,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Answer(
    state: UiState,
    o: Side,
    v: Side,
    onGuess: (Guess) -> Unit,
    onReason: (String?) -> Unit,
    onHint: () -> Unit,
    onReference: () -> Unit,
    onSubmit: (String, Int) -> Unit,
    onSkip: () -> Unit,
) {
    var claim by rememberSaveable(v.key) { mutableStateOf<Claim?>(null) }
    var typed by rememberSaveable(v.key) { mutableStateOf("") }
    var picked by rememberSaveable(v.key) { mutableStateOf<String?>(null) }
    val m = v.method
    val shown = state.mode == Mode.TRAIN || state.reference

    if (state.assisted) MonoBadge("带参照模式 · 本次不提升独立掌握度", Xw.colors.pending)
    Stage {
        if (shown) InlineDiffFormula(o, v) else FormulaText(v.segments, XwType.formulaLarge, center = true)
        if (!shown) TextAction("翻开原题对照", onReference, style = XwType.small)
    }

    SectionLabel("和原题比")
    SegmentedControl(
        Claim.entries.filter { it != Claim.BROKEN || m != null }.map { it to it.label },
        claim,
        { c ->
            claim = c
            onGuess(if (c == Claim.CHANGE) Guess.CHANGE else Guess.SAME)
            onReason(if (c == Claim.SAME && m != null) "none" else null)
        },
    )

    when (claim) {
        null -> Unit
        Claim.CHANGE -> {
            SectionLabel("新答案")
            if (v.options.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    v.options.forEach { a ->
                        FormulaPremiseChip(a.text, if (picked == a.text) ChipState.SELECTED else ChipState.IDLE, XwType.formula) {
                            picked = a.text.takeIf { it != picked }
                            typed = ""
                        }
                    }
                }
            }
            PaperField(typed, {
                typed = it
                picked = null
            }, "或自己写：-1、1/2、不存在、∞", mono = true, singleLine = true)
        }
        Claim.SAME -> Text(math("答案照原题：${o.answer.text}"), style = XwType.formula, color = Xw.colors.inkSecondary)
        Claim.BROKEN ->
            m?.let {
                SectionLabel("原来用「${it.name}」。哪一步在新题上不成立？")
                it.steps.forEachIndexed { i, s ->
                    HairlineListRow(
                        s.text,
                        dot = if (state.reason == s.id) Xw.colors.ink else Xw.colors.inkMuted,
                        hollowDot = state.reason != s.id,
                        titleStyle = XwType.body,
                        divider = i < it.steps.lastIndex,
                        onClick = { onReason(s.id) },
                    )
                }
            }
    }

    if (state.hintLevel > 0) {
        v.hints.take(state.hintLevel).forEachIndexed { i, h -> Note("提示 ${i + 1}  $h", Xw.colors.inkMuted) }
    }
    val ready =
        when (claim) {
            Claim.CHANGE -> picked != null || typed.isNotBlank()
            Claim.SAME -> true
            Claim.BROKEN -> state.reason != null
            null -> false
        }
    Push()
    PrimaryButton("提交核验", {
        if (picked != null) onSubmit(picked!!, v.options.size) else onSubmit(typed, 0)
    }, enabled = ready && state.busy == null)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextAction("按需提示 (${state.hintLevel}/${v.hints.size})", onHint, enabled = state.hintLevel < v.hints.size, style = XwType.small)
        Spacer(Modifier.weight(1f))
        TextAction("跳过", onSkip, enabled = state.busy == null, style = XwType.small)
    }
}

@Composable
private fun ColumnScope.Reveal(
    state: UiState,
    home: Home,
    r: Graded,
    o: Side,
    v: Side,
    onNext: () -> Unit,
    onRules: () -> Unit,
    onHome: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = Xw.colors
    var full by rememberSaveable { mutableStateOf(false) }
    var audit by rememberSaveable { mutableStateOf(false) }
    val after = state.after
    val (headline, tone) =
        when {
            r.verdict == "skipped" -> "已跳过 · 不判对错" to c.inkMuted
            r.correct && !state.assisted -> "独立核验通过 · 已纳入 FSRS 排期" to c.verified
            r.correct -> "带参照通过 · 不计入独立掌握度" to c.pending
            r.verdict == "reason" -> "答案对了，失效的那一步没指中" to c.pending
            else -> blindSpot(r.verdict, r.missed, r.errors) to c.perturb
        }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(headline, style = XwType.title, color = tone)
        after?.due?.takeIf { r.verdict != "skipped" }?.let {
            Text("下次复测 ${day.format(Date(it))}", style = XwType.metricSmall, color = c.inkMuted)
        }
    }
    Stage {
        InlineDiffFormula(o, v)
        AnswerPair(o.answer.text, r.truth?.text ?: "—")
    }
    Note(v.explain ?: roleText(r.role, v.method?.name, r.broken), c.perturb, textColor = c.ink, style = XwType.body)
    if (state.round?.aiDisagrees == true) Note("符号引擎算出的原题答案和 AI 说的不一样：AI 这次可能错了。", c.perturb)

    Accordion("完整解析", full, { full = !full }) {
        v.hints.lastOrNull()?.let { Text(it, style = XwType.body, color = c.ink) }
        Text(roleText(r.role, v.method?.name, r.broken), style = XwType.small, color = c.inkSecondary)
        Text(
            "你的判断：" +
                when (r.predicted) {
                    true -> "${state.guess?.label}，判断对了"
                    false -> "${state.guess?.label}，判断错了"
                    null -> "没有判断"
                } + (r.reasonRight?.let { if (it) "；失效的那一步指中了" else "；失效的那一步没指中" } ?: ""),
            style = XwType.small,
            color = c.inkSecondary,
        )
        r.why.firstOrNull()?.takeIf { !r.correct }?.let { Text("常见原因：$it", style = XwType.small, color = c.inkSecondary) }
        after?.let { a -> home.evidenceOf(a.kc)?.let { Text("「${a.kc}」：" + layers(it), style = XwType.metricSmall, color = c.inkMuted) } }
        Text("判分：${r.verifier}", style = XwType.metricSmall, color = c.inkMuted)
    }
    // 作答之后才解锁：先自己判断，再看 AI 的解答哪一步依赖了哪个条件、搬到变式上哪一步不能照搬、方法前提满不满足
    val ck = state.checkup
    if (ck != null || state.traps != null) {
        val meta = ck?.let { k -> "${k.steps.size} 步" + (k.first?.let { " · 第 $it 步有问题" } ?: "") } ?: "洛必达 · 等价无穷小"
        Accordion(if (ck != null) "AI 解答体检" else "方法前提核查", audit, { audit = !audit }, meta = meta) {
            ck?.let { CheckupList(it) }
            v.ai?.let { Note("搬到这道变式上：${it.text}", c.inkMuted) }
            state.traps?.let { TrapsList(it) }
        }
    }

    val before = state.before ?: 0.0
    val now = after?.mastery ?: before
    val ms = state.round?.ms ?: 0
    Push()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Hairline()
        // 页脚是一整段文字，掌握度的数字跟着一起换行，不会被挤掉
        RollingNumber(
            before,
            now,
            XwType.metricSmall,
            c.verified,
            "✓ ${r.solver.ifBlank { "SymPy" }} · 4/4 门控通过" + (if (ms > 0) " · ${ms}ms" else "") + " · BKT %.2f → ".format(before),
        )
    }
    PrimaryButton("下一道变式", onNext, enabled = state.busy == null)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextAction("写成规则", onRules, style = XwType.small)
        TextAction("你来改一处", onEdit, enabled = state.busy == null, style = XwType.small)
        TextAction("回到工作台", onHome, style = XwType.small)
    }
}

/** 答案对照：原题和变式各一栏，小字标签在上，答案用公式字排，中间一个箭头。 */
@Composable
private fun AnswerPair(
    before: String,
    after: String,
) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
        listOf("原题答案" to before, "" to "→", "变式答案" to after).forEach { (label, value) ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (label.isNotEmpty()) Text(label, style = XwType.label, color = Xw.colors.inkMuted)
                Text(math(value), style = XwType.formulaLarge, color = if (label.isEmpty()) Xw.colors.inkMuted else Xw.colors.ink)
            }
        }
    }
}

/** 分层证据一行：独立答对、带参照、答错、跳过、判断对几次。不报没校准过的百分比。 */
internal fun layers(e: Evidence) =
    listOfNotNull(
        "独立通过 ${e.solo}",
        "带参照 ${e.helped}",
        "未通过 ${e.wrong}",
        if (e.skipped > 0) "跳过 ${e.skipped}" else null,
        if (e.predictions > 0) "判断对 ${e.predictedRight}/${e.predictions}" else null,
    ).joinToString(" · ")

/** 变式的角色说成一句：结论变了；同答异理（点名失效的那一步）；不变量对照。 */
internal fun roleText(
    role: String?,
    method: String?,
    broken: List<String>,
) = when (role) {
    "reason" -> "同答异理：答案没变，但「${broken.firstOrNull()}」不成立了，「$method」不能照搬"
    "invariant" -> "不变量对照：「$method」照样能用，结论本来就不该变"
    else -> "改了这一处前提，结论随之改变"
}

/** 盲区只说一句：能锁定一处前提就点名，锁不定就说待复核。 */
internal fun blindSpot(
    verdict: String,
    missed: List<String>,
    errors: List<String>,
) = when (verdict) {
    "missed" -> "未通过 · 没注意到${missed.firstOrNull() ?: "改动的那处前提"}"
    "review" -> "待复核 · 可能漏看了${missed.joinToString("，或")}"
    "error" -> "未通过 · 落在常见错因上：${errors.firstOrNull() ?: ""}"
    else -> "未通过 · 前提都看到了，是计算出了错"
}
