package dev.xiwei.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.xiwei.app.Guess
import dev.xiwei.app.Home
import dev.xiwei.app.Mode
import dev.xiwei.app.RuleForm
import dev.xiwei.app.Settings
import dev.xiwei.app.UiState
import dev.xiwei.app.engine.RuleCheck
import dev.xiwei.app.ledger.Evidence
import dev.xiwei.app.ledger.PremiseState
import dev.xiwei.app.ledger.Question
import dev.xiwei.core.Radar
import dev.xiwei.core.Seal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val day = SimpleDateFormat("M 月 d 日", Locale.CHINA)

@Composable
internal fun Title(
    text: String,
    sub: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
        sub?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
internal fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** 玻璃输入框：容器透明，落在玻璃卡片里。 */
@Composable
private fun GlassField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    secret: Boolean = false,
    mono: Boolean = false,
) {
    val clear = Color.Transparent
    TextField(
        value,
        onChange,
        placeholder = { Text(placeholder) },
        singleLine = singleLine,
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = if (mono) Prism.Mono else null),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
        colors =
            TextFieldDefaults.colors(
                focusedContainerColor = clear,
                unfocusedContainerColor = clear,
                focusedIndicatorColor = clear,
                unfocusedIndicatorColor = clear,
            ),
        modifier = modifier.fillMaxWidth().glass(LocalGlass.current, RoundedCornerShape(20.dp), elevation = 2.dp),
    )
}

// ———————————————————— 首页 ————————————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    home: Home,
    onVerify: () -> Unit,
    onRules: () -> Unit,
    onReview: (String) -> Unit,
    onOpen: (Question) -> Unit,
    onZero: () -> Unit,
    onSettings: () -> Unit,
) {
    val now = System.currentTimeMillis()
    val due = home.premises.filter { !it.sealed && (it.due ?: Long.MAX_VALUE) <= now }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("析微", style = MaterialTheme.typography.displaySmall)
            Muted("AI 讲过的题，改一处，看你是不是真懂")
        }
        Pill("设置", onSettings)
    }
    GlassCard {
        Pill("核验一道 AI 讲过的题", onVerify, Modifier.fillMaxWidth(), filled = true)
        Pill("写一条规则，找反例", onRules, Modifier.fillMaxWidth())
        Pill("科研零世界：查数据泄漏", onZero, Modifier.fillMaxWidth())
        Muted("也可以在 DeepSeek、豆包里选中题目和解答，点「分享 → 析微」")
    }
    if (due.isNotEmpty()) {
        GlassCard("该复测了", Prism.Laser) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                due.forEach { p -> Choice(p.kc, false, { onReview(p.kc) }) }
            }
        }
    }
    GlassCard("证据 · 每个前提各答过几次", Prism.Jade) {
        if (home.evidence.isEmpty()) Muted("还没有作答。做完第一道变式，这里会记下证据。")
        home.evidence.forEach { e ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(e.kc, style = MaterialTheme.typography.titleMedium)
                    home.premises.firstOrNull { it.kc == e.kc }?.let { StageTag(it) }
                }
                Muted(layers(e))
            }
        }
    }
    if (home.premises.isNotEmpty()) {
        GlassCard("脆弱前提 · 越靠外越要多练", Prism.Amber) {
            val points = Radar.points(home.mastery)
            RadarChart(points)
            Radar.alerts(points).forEach { a ->
                Text(
                    "你在「${a.meta.label}」上不止一处薄弱（${a.axes.joinToString("、") { it.label }}）" +
                        if (a.crossSubject) "，而且跨了学科" else "",
                    color = Prism.Laser,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
    if (home.questions.isNotEmpty()) {
        GlassCard("账本 · 点一道题来练") {
            home.questions.take(12).forEach { q ->
                Text(
                    q.text.lines().first().take(40),
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = Prism.Mono,
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(q) }.padding(vertical = 6.dp),
                )
            }
        }
    }
}

/** 分层证据，一行：独立答对、带帮助、答错、跳过、预测对几次。不报百分比。 */
private fun layers(e: Evidence) =
    listOfNotNull(
        "独立答对 ${e.solo}",
        "带帮助 ${e.helped}",
        "答错 ${e.wrong}",
        if (e.skipped > 0) "跳过 ${e.skipped}" else null,
        if (e.predictions > 0) "预测对 ${e.predictedRight}/${e.predictions}" else null,
    ).joinToString(" · ")

@Composable
private fun StageTag(p: PremiseState) =
    when (p.seal.stage) {
        Seal.Stage.SEALED -> Tag("已封印", Prism.Jade)
        Seal.Stage.STUNNED -> Tag("已击晕", Prism.Amber)
        Seal.Stage.OPEN -> Unit
    }

// ———————————————————— ① 入口：只核对题面 ————————————————————

@Composable
fun EntryScreen(
    state: UiState,
    onEdit: (String) -> Unit,
    onParse: () -> Unit,
    onVerify: () -> Unit,
    onSave: () -> Unit,
    onTap: (List<String>) -> Unit,
    onAlbum: () -> Unit,
    onCamera: () -> Unit,
) {
    val p = state.parsed
    Steps(0)
    Title("入口", "这一步只核对题面读得对不对。AI 的答案和解法先放一边。")
    if (state.check.isNotEmpty()) {
        GlassCard("这几处可能认错了，请对照原图核对", Prism.Amber) { state.check.forEach { Muted("· $it") } }
    }
    if (state.fixes.isNotEmpty()) {
        GlassCard("截图识别后自动改了这些", Prism.Sky) { state.fixes.forEach { Muted("· $it") } }
    }
    if (p == null) {
        PillRow {
            Pill("从相册选截图", onAlbum, Modifier.weight(1f), enabled = state.busy == null)
            Pill("拍题目", onCamera, Modifier.weight(1f), enabled = state.busy == null)
        }
        GlassField(
            state.draft,
            onEdit,
            "例：求极限 lim(x→0+) |x|/x。题面、AI 的答案和解法可以一起贴进来",
            Modifier.heightIn(min = 180.dp),
            mono = true,
        )
        Pill("读题", onParse, Modifier.fillMaxWidth(), filled = true, enabled = state.draft.isNotBlank() && state.busy == null)
        return
    }
    val train = state.mode == Mode.TRAIN
    val ruledOut = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    val lit: (List<String>) -> Color? = { ids ->
        when {
            state.lit != null && ids.none { it in state.lit } -> null
            ids.all { it in state.notWalls } -> ruledOut
            else -> Prism.Amber
        }
    }
    GlassCard(if (p.source == "llm") "大模型读出的题面" else "规则读出的题面", Prism.Amber) {
        ProblemText(
            p.segments,
            color = if (train) lit else { _ -> null },
            onTap = if (train) onTap else null,
        )
        p.premises.forEach { pr -> Muted("· ${pr.label}：${pr.text}" + if (pr.id in state.notWalls) "（改了不影响结论和方法）" else "") }
    }
    p.llmError?.let { Muted("大模型这次没读成（$it），已改用规则读题") }
    if (train) {
        Muted("点题面里亮起来的一处，引擎只改它；也可以让引擎挑最能暴露盲区的一处。")
        p.aiKey?.let { key ->
            val label = p.premises.firstOrNull { it.id == key }?.label ?: key
            Text("大模型觉得关键在「$label」，你同意吗？自己点一下验证。", style = MaterialTheme.typography.bodyMedium, color = Prism.Amber)
        }
        Pill("让引擎挑一处", onVerify, Modifier.fillMaxWidth(), filled = true, enabled = state.busy == null)
    } else {
        PillRow {
            Pill("现在核验", onVerify, Modifier.weight(1f), filled = true, enabled = state.busy == null)
            Pill("先保存", onSave, Modifier.weight(1f), enabled = state.busy == null)
        }
        Pill("读得不对，改题面", { onEdit(state.draft) }, Modifier.fillMaxWidth())
    }
}

// ———————————————————— ② 预测卡 ————————————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PredictScreen(
    state: UiState,
    onGuess: (Guess) -> Unit,
    onReason: (String?) -> Unit,
    onHint: () -> Unit,
    onReference: () -> Unit,
    onSubmit: (String, Int) -> Unit,
    onSkip: () -> Unit,
) {
    val g = state.round ?: return
    val o = g.original ?: return
    val v = g.variant ?: return
    var typed by remember(v.key) { mutableStateOf("") }
    var picked by remember(v.key) { mutableStateOf<String?>(null) }
    Steps(1)
    if (state.mode == Mode.TRAIN) {
        Title("预测", "改了哪里已经标出来。先判断结论会不会变、为什么，再作答。")
        PrismDiff(o, v)
    } else {
        Title("预测", "先别对照原题。看新题，判断结论会不会变、为什么，再作答。")
        if (state.reference) {
            PrismDiff(o, v)
        } else {
            GlassCard("新题", Prism.Laser) { ProblemText(v.segments) }
            Pill("翻开原题对照（这题记为带参照）", onReference, Modifier.fillMaxWidth())
        }
    }
    GlassCard("1 · 和原题比，结论会变吗？") {
        PillRow { Guess.entries.forEach { x -> Choice(x.label, state.guess == x, { onGuess(x) }, modifier = Modifier.weight(1f)) } }
    }
    v.method?.let { m ->
        GlassCard("2 · 原来用「${m.name}」。在新题上哪一步不成立了？") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                m.steps.forEach { s -> Choice(s.text, state.reason == s.id, { onReason(s.id) }) }
                Choice("每一步都还成立", state.reason == "none", { onReason("none") })
                Choice("说不准", state.reason == null, { onReason(null) })
            }
        }
    }
    GlassCard("${if (v.method != null) 3 else 2} · 新答案") {
        if (state.guess == Guess.SAME && typed.isBlank() && picked == null) {
            Muted("你判断不变：答案就照原题。不放心可以在下面写出来。")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            v.options.forEach { a ->
                Choice(a.text, picked == a.text, {
                    picked = a.text.takeIf { it != picked }
                    typed = ""
                }, mono = true)
            }
        }
        GlassField(typed, {
            typed = it
            picked = null
        }, "或者自己写：-1、1/2、不存在、∞", singleLine = true, mono = true)
    }
    if (state.hintLevel > 0) {
        GlassCard("提示 · 这题不计入掌握度", Prism.Amber) {
            v.hints.take(state.hintLevel).forEachIndexed { i, h -> Text("${"①②③"[i]} $h", style = MaterialTheme.typography.bodyMedium) }
        }
    }
    if (state.hintLevel < v.hints.size) {
        val next = listOf("变化在哪", "相关规则", "完整解释")[state.hintLevel]
        Pill("要提示：$next（看了这题就不算独立作答）", onHint, Modifier.fillMaxWidth(), tint = Prism.Amber)
    }
    val ready = picked != null || typed.isNotBlank() || state.guess == Guess.SAME
    PillRow {
        Pill("交卷", {
            if (picked != null) onSubmit(picked!!, v.options.size) else onSubmit(typed, 0)
        }, Modifier.weight(2f), filled = true, enabled = ready && state.busy == null)
        Pill("跳过", onSkip, Modifier.weight(1f), enabled = state.busy == null)
    }
}

// ———————————————————— ③ 证据卡：交了才揭示 ————————————————————

@Composable
fun EvidenceScreen(
    state: UiState,
    onRecord: () -> Unit,
) {
    val r = state.graded ?: return
    val g = state.round ?: return
    val o = g.original ?: return
    val v = g.variant ?: return
    Steps(2)
    when (r.verdict) {
        "correct" -> Stamp("✓ SymPy 验算通过", Prism.Jade)
        "reason" -> Text("答案对了，但理由没说中", style = MaterialTheme.typography.titleMedium, color = Prism.Amber)
        "skipped" -> Text("跳过了，不判对错", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> Text(blindSpot(r.verdict, r.missed, r.errors), style = MaterialTheme.typography.titleMedium, color = Prism.Laser)
    }
    GlassCard("这次的证据") {
        Fact("结论", "原题 ${o.answer.text} → 新题 ${r.truth?.text}")
        Fact(
            "你的预测",
            when (r.predicted) {
                true -> "${state.guess?.label}，预测对了"
                false -> "${state.guess?.label}，预测错了"
                null -> "没有预测"
            },
        )
        Fact("这道题", roleText(r.role, v.method?.name, r.broken))
        r.reasonRight?.let { Fact("你说的理由", if (it) "说中了" else "没说中") }
        if (g.aiDisagrees == true) {
            Text("符号引擎算出的原题答案和 AI 说的不一样：AI 这次可能就错了。", color = Prism.Laser, style = MaterialTheme.typography.bodyMedium)
        }
    }
    PrismDiff(o, v)
    GlassCard("为什么") {
        v.hints.lastOrNull()?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        r.why.firstOrNull()?.takeIf { !r.correct }?.let { Muted("常见原因：$it") }
        Text("判分：${r.verifier}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Pill("记下这次", onRecord, Modifier.fillMaxWidth(), filled = true)
}

@Composable
internal fun Fact(
    label: String,
    value: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.32f),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.68f))
    }
}

/** 双轴角色说成一句：结论变了；同答异理（点名失效的那一步）；不变量对照。 */
internal fun roleText(
    role: String?,
    method: String?,
    broken: List<String>,
) = when (role) {
    "reason" -> "同答异理：答案没变，但「${broken.firstOrNull()}」不成立了，「$method」不能照搬"
    "invariant" -> "不变量对照：「$method」照样能用，结论本来就不该变"
    else -> "结论变了"
}

/** 盲区定位只说一句：能锁定一处前提就点名，锁不定就说待复核。 */
internal fun blindSpot(
    verdict: String,
    missed: List<String>,
    errors: List<String>,
) = when (verdict) {
    "missed" -> "盲区：你没注意到${missed.first()}"
    "review" -> "待复核：可能漏看了${missed.joinToString("，或")}"
    "error" -> "答案落在常见错因上：${errors.first()}"
    else -> "前提都看到了，是计算出了错"
}

// ———————————————————— ④ 记录卡 ————————————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordScreen(
    state: UiState,
    home: Home,
    onNext: () -> Unit,
    onRules: () -> Unit,
    onHome: () -> Unit,
) {
    val r = state.graded ?: return
    val after = state.after ?: return
    Steps(3)
    Title("记录", "这次作答的证据已经进账本")
    GlassCard("这一次") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.assisted) Tag("独立作答", Prism.Jade)
            if (state.hintLevel > 0) Tag("看了第 ${state.hintLevel} 级提示", Prism.Amber)
            if (state.reference) Tag("带参照", Prism.Amber)
            when (r.predicted) {
                true -> Tag("预测对", Prism.Jade)
                false -> Tag("预测错", Prism.Laser)
                null -> Tag("没预测", MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (state.assisted) Muted("看了提示或开着原题的作答单独计数，不抬掌握度。")
    }
    GlassCard("「${after.kc}」的证据", Prism.Jade) {
        home.evidenceOf(after.kc)?.let { Text(layers(it), style = MaterialTheme.typography.bodyMedium) }
        Muted(
            when (after.seal.stage) {
                Seal.Stage.SEALED -> "已封印：隔天两次独立答对"
                Seal.Stage.STUNNED -> "已击晕：隔一天再独立答对一次就封印"
                Seal.Stage.OPEN -> "还没击晕：需要一次独立答对"
            },
        )
        after.due?.let { Muted("下次复测：${day.format(Date(it))}") }
    }
    Muted("接下来（可选）")
    Pill("再来一道变式", onNext, Modifier.fillMaxWidth(), filled = true, enabled = state.busy == null)
    PillRow {
        Pill("写成规则", onRules, Modifier.weight(1f))
        Pill("回首页", onHome, Modifier.weight(1f))
    }
}

// ———————————————————— 规则与反例 ————————————————————

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleScreen(
    state: UiState,
    home: Home,
    onEdit: (RuleForm) -> Unit,
    onOrganize: () -> Unit,
    onCheck: () -> Unit,
) {
    val t = state.template ?: return
    val f = state.rule
    Title("规则与反例", "把你的理解写成一条规则。引擎在有界函数族里找最短反例；找不到不等于规则得证。")
    GlassCard("1 · 用自己的话写") {
        GlassField(f.words, { onEdit(f.copy(words = it)) }, "例：奇函数在对称区间上的积分等于 0", Modifier.heightIn(min = 96.dp))
        Pill("让 AI 整理成条件和结论", onOrganize, Modifier.fillMaxWidth(), enabled = f.words.isNotBlank() && state.busy == null)
    }
    GlassCard("2 · 核对规则 · 对象：∫ₐᵇ f(x)dx") {
        Muted("条件（可多选）")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            t.atoms.forEach { (k, text) ->
                Choice(
                    text,
                    k in f.conditions,
                    { onEdit(f.copy(conditions = if (k in f.conditions) f.conditions - k else f.conditions + k)) },
                )
            }
        }
        Muted("结论")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            t.claims.forEach { (k, text) -> Choice(text, f.claim == k, { onEdit(f.copy(claim = k)) }, Prism.Amber, mono = true) }
        }
        Muted("方向")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice("充分：条件 ⇒ 结论", !f.iff, { onEdit(f.copy(iff = false)) }, Prism.Jade)
            Choice("充要：反过来也对", f.iff, { onEdit(f.copy(iff = true)) }, Prism.Jade)
        }
        val cond = t.atoms.filterKeys { it in f.conditions }.values.joinToString("，且").ifEmpty { "（没有条件）" }
        Text("如果 $cond，那么 ${t.claims[f.claim]}" + if (f.iff) "；反过来也成立" else "", style = MaterialTheme.typography.bodyLarge)
    }
    Pill("确认这条规则，找反例", onCheck, Modifier.fillMaxWidth(), filled = true, enabled = state.busy == null)
    state.checked?.let { Checked(it, t.atoms) { k -> onEdit(f.copy(conditions = f.conditions + k)) } }
    if (home.rules.isNotEmpty()) {
        GlassCard("每一版都留着") {
            home.rules.asReversed().forEachIndexed { i, rv ->
                Text(
                    "第 ${home.rules.size - i} 版：${rv.text.substringAfter("条件：").substringBefore("；结论")}",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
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
        GlassCard(if (ce.breaks == "conv") "最短反例 · 推翻的是逆方向" else "最短反例", Prism.Laser) {
            Text(ce.text, style = MaterialTheme.typography.titleMedium, fontFamily = Prism.Mono)
            ce.why?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (ce.fix.isNotEmpty()) {
                Muted("补上其中一条也许能修好（点它加进条件，再查一遍）：")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ce.fix.forEach { label ->
                        atoms.entries.firstOrNull { it.value == label }?.let {
                                (k, _) ->
                            Choice("+ $label", false, { onAdd(k) }, Prism.Jade)
                        }
                    }
                }
            }
        }
    } else {
        GlassCard("这个范围里没找到反例", Prism.Jade) {
            Text(
                "在${c.family}里查了 ${c.searched} 个例子" + if (c.complete) "，查完了。" else "，时间到了，没查完。",
                style = MaterialTheme.typography.bodyMedium,
            )
            Muted("这只说明这个范围里没有，不等于规则得证。")
        }
    }
    if (c.support?.trivial == true) {
        Text("条件收得太紧：族里没有一个非零函数同时满足，这条规则成了空话。", color = Prism.Laser, style = MaterialTheme.typography.bodyMedium)
    }
    if (c.regression.isNotEmpty()) {
        GlassCard("旧反例回归") {
            c.regression.forEach { e ->
                Fact(
                    e.text,
                    when (e.still) {
                        true -> "仍是反例"
                        false -> "已排除"
                        null -> "判不了"
                    },
                )
            }
        }
    }
}

// ———————————————————— 设置 ————————————————————

@Composable
fun SettingsScreen(
    settings: Settings,
    onSave: (String, String, String, String) -> Unit,
) {
    var key by remember { mutableStateOf(settings.llmKey) }
    var base by remember { mutableStateOf(settings.llmBase) }
    var model by remember { mutableStateOf(settings.llmModel) }
    var server by remember { mutableStateOf(settings.serverUrl) }
    Title("设置", "钥匙只存在这台手机里。不填也能用：规则读题、模板写规则，加手机内置的符号引擎。")
    GlassCard("大模型（可选）") {
        GlassField(key, { key = it }, "API Key", singleLine = true, secret = true)
        GlassField(base, { base = it }, "接口地址（OpenAI 兼容）", singleLine = true)
        GlassField(model, { model = it }, "模型", singleLine = true)
    }
    GlassCard("服务器（可选）") {
        GlassField(server, { server = it }, "FastAPI 地址，空着用手机内置引擎", singleLine = true)
    }
    Pill("保存", { onSave(key, base, model, server) }, Modifier.fillMaxWidth(), filled = true)
}
