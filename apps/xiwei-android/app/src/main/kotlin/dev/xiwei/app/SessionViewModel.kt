package dev.xiwei.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.Example
import dev.xiwei.app.engine.Generated
import dev.xiwei.app.engine.Graded
import dev.xiwei.app.engine.NullAudit
import dev.xiwei.app.engine.Parsed
import dev.xiwei.app.engine.RuleBody
import dev.xiwei.app.engine.RuleCheck
import dev.xiwei.app.engine.RuleTemplate
import dev.xiwei.app.engine.Sensitivity
import dev.xiwei.app.engine.reason
import dev.xiwei.app.ledger.Attempt
import dev.xiwei.app.ledger.Evidence
import dev.xiwei.app.ledger.PremiseState
import dev.xiwei.app.ledger.Question
import dev.xiwei.app.ledger.RuleVersion
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** 一道题的四张卡：入口（只核对题面）→ 预测 → 证据（交了才揭示）→ 记录。另有规则与反例页。 */
enum class Screen { HOME, ENTRY, PREDICT, EVIDENCE, RECORD, RULE, ZERO, SETTINGS }

/** 核验：提交前不给对照高亮，先预测。训练：从账本里拿题练，变式和原题并排高亮，可以自己点一处来改。 */
enum class Mode { VERIFY, TRAIN }

/** 「结论会变吗」的预测；UNSURE 照样能交，只是不算预测。 */
enum class Guess(
    val api: String,
    val label: String,
) {
    CHANGE("change", "会变"),
    SAME("same", "不变"),
    UNSURE("unsure", "不确定"),
}

/** 规则表单：学生的原话，加上（大模型整理或自己在模板里选的）条件、结论、方向。 */
data class RuleForm(
    val words: String = "",
    val conditions: Set<String> = emptySet(),
    val claim: String = "zero",
    val iff: Boolean = false,
) {
    val body get() = RuleBody(conditions.toList(), claim, iff)
}

/** 零世界审计的输入：数据从哪来（内置示例或导入的 CSV）、怎么切分、用什么模型。 */
data class ZeroForm(
    val data: String = "demo",
    val csv: String? = null,
    val csvName: String? = null,
    val split: String = "sample",
    val model: String = "knn",
    val select: String = "none",
) {
    /** 内置示例：没有真实效应 / 有真实效应（效应量 2）。 */
    val signal get() = if (data == "demo-signal") 2.0 else 0.0
}

data class UiState(
    val screen: Screen = Screen.HOME,
    val busy: String? = null,
    val notice: String? = null,
    val draft: String = "",
    /** 刚从截图识别出来、还没读题的结果；学生一改题面就清掉，之后按普通文字读。 */
    val shot: Reading? = null,
    val fixes: List<String> = emptyList(),
    /** 截图读题里可能认错、要学生对照原图核对的地方。 */
    val check: List<String> = emptyList(),
    val parsed: Parsed? = null,
    val questionId: Long = 0,
    val mode: Mode = Mode.VERIFY,
    val notWalls: Set<String> = emptySet(),
    /** 训练「找承重墙」时亮起的前提：高敏感的承重墙加一个干扰项。还没算出来时是 null，全部亮。 */
    val lit: Set<String>? = null,
    val round: Generated? = null,
    val asked: Int = 0,
    val exclude: List<String> = emptyList(),
    val guess: Guess? = null,
    val reason: String? = null,
    val hintLevel: Int = 0,
    val reference: Boolean = false,
    val graded: Graded? = null,
    val after: PremiseState? = null,
    val template: RuleTemplate? = null,
    val rule: RuleForm = RuleForm(),
    val checked: RuleCheck? = null,
    val zero: ZeroForm = ZeroForm(),
    val audit: NullAudit? = null,
) {
    val assisted get() = hintLevel > 0 || reference
}

data class Home(
    val premises: List<PremiseState> = emptyList(),
    val questions: List<Question> = emptyList(),
    val evidence: List<Evidence> = emptyList(),
    val rules: List<RuleVersion> = emptyList(),
) {
    val mastery get() = premises.associate { it.kc to it.mastery }

    fun evidenceOf(kc: String) = evidence.firstOrNull { it.kc == kc }
}

class SessionViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private val x = app as XiweiApp
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val home: StateFlow<Home> =
        combine(x.ledger.premises, x.ledger.questions, x.ledger.evidence, x.ledger.rules, ::Home)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Home())

    val settings get() = x.settings

    fun go(screen: Screen) = _state.update { it.copy(screen = screen, notice = null) }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    fun notify(text: String) = _state.update { it.copy(notice = text) }

    fun importText(text: String) = _state.update { UiState(screen = Screen.ENTRY, draft = text.trim(), template = it.template) }

    fun edit(text: String) = _state.update { it.copy(draft = text, parsed = null, shot = null, check = emptyList()) }

    /** 截图或照片：先在手机上识别文字，再按 OCR 来源读题（引擎纠偏，读不出就把纠偏后的草稿交给学生改）。 */
    fun importPhoto(recognize: suspend () -> Reading) =
        work("识别截图里的文字") {
            val shot = recognize()
            val text = shot.text.trim()
            if (text.isBlank()) {
                _state.update { UiState(screen = Screen.ENTRY, template = it.template, notice = "图里没认出文字，换一张清楚些的，或直接粘贴题面") }
                return@work
            }
            _state.update { UiState(screen = Screen.ENTRY, draft = text, shot = shot, template = it.template) }
            read()
        }

    private fun work(
        label: String,
        block: suspend () -> Unit,
    ) {
        _state.update { it.copy(busy = label, notice = null) }
        viewModelScope.launch {
            runCatching { block() }.onFailure { e -> _state.update { it.copy(notice = failed(e)) } }
            _state.update { it.copy(busy = null) }
        }
    }

    /** 自己用 error("…") 写的原因照原样给学生看；别的异常换成人话，不露类名。 */
    private fun failed(e: Throwable): String =
        e.message.takeIf { e is IllegalStateException } ?: "这一步没做成（${reason(e)}），再点一次试试"

    // ———————————————————— ① 入口：只核对题面 ————————————————————

    fun parse() = work("读题中：拆出表达式和前提") { read() }

    private suspend fun read() {
        val s = _state.value
        val parsed = EngineJson.decodeFromJsonElement(Parsed.serializer(), x.reader.parse(s.draft, s.shot))
        val draft = parsed.draft ?: s.draft
        val fixes = if (s.shot != null) parsed.fixes else s.fixes
        val check = if (s.shot != null) parsed.check else s.check
        if (!parsed.ok) {
            val hint = if (s.shot != null) "。已按截图常见错字改过一遍，请对照原图再改改" else ""
            val notice = (parsed.error ?: "认不出题目，请改写一下题面") + hint
            _state.update { it.copy(draft = draft, fixes = fixes, check = check, shot = null, notice = notice) }
            return
        }
        _state.update { it.copy(draft = draft, fixes = fixes, check = check, shot = null, parsed = parsed, questionId = 0) }
        if (s.mode == Mode.VERIFY) ahead = parsed.problem to viewModelScope.async { generate(null) }
    }

    /**
     * 两阶段：学生在核对题面时，引擎已在后台出第一道变式、过完门控（v14 预计算）。
     * 点「现在核验」时题面没改过就直接用，算到一半就等它算完，出错了再现算一遍。
     */
    private var ahead: Pair<JsonObject, Deferred<Generated>>? = null

    private suspend fun first(): Generated {
        val pre = ahead?.takeIf { it.first == _state.value.parsed?.problem }?.second
        ahead = null
        return pre?.let { runCatching { it.await() }.getOrNull() } ?: generate(null)
    }

    private suspend fun remember(): Long {
        val s = _state.value
        val p = s.parsed!!
        if (s.questionId != 0L) return s.questionId
        val raw = EngineJson.encodeToJsonElement(Parsed.serializer(), p).toString()
        val id = x.ledger.remember(s.draft, raw, p.premises.map { it.kc }, System.currentTimeMillis())
        _state.update { it.copy(questionId = id) }
        return id
    }

    /** 先保存：题面进账本，之后在账本里练。 */
    fun save() =
        work("存进账本") {
            remember()
            _state.update { it.copy(screen = Screen.HOME, notice = "已存进账本，有空时点它来练") }
        }

    /** 现在核验：引擎挑一处改，出第一张预测卡。 */
    fun verify() =
        work("符号引擎在出变式、过四道门控") {
            remember()
            next(first(), stopNotice = null)
        }

    /** 打开账本里的一道题进训练：用存下的读题结果。 */
    fun open(
        q: Question,
        mode: Mode = Mode.TRAIN,
    ) {
        val parsed = EngineJson.decodeFromString(Parsed.serializer(), q.parsedJson)
        _state.update {
            UiState(screen = Screen.ENTRY, mode = mode, parsed = parsed, questionId = q.id, draft = q.text, template = it.template)
        }
        if (mode == Mode.TRAIN) viewModelScope.launch { rank(q.id, parsed) }
    }

    /** 条件依赖图的敏感度排序在后台算，算好后只亮承重墙和一个干扰项；算不出就保持全亮。 */
    private suspend fun rank(
        id: Long,
        parsed: Parsed,
    ) {
        val args =
            buildJsonObject {
                put("problem", parsed.problem)
                putJsonArray("methods") { parsed.methods.forEach { add(it) } }
            }
        val c = runCatching { EngineJson.decodeFromJsonElement(Sensitivity.serializer(), x.engine.call("cdg", args)) }.getOrNull()
        if (c?.ok != true) return
        val lit = c.premises.filter { it.wall || it.distractor }.map { it.id }.toSet()
        _state.update { if (it.questionId == id && it.mode == Mode.TRAIN) it.copy(lit = lit) else it }
    }

    /** 复测按前提排期：取含这个前提的最近一道题，按核验走（先预测）。 */
    fun review(kc: String) =
        work("取出账本里的题") {
            val q = x.ledger.latestWith(kc) ?: return@work _state.update { it.copy(notice = "账本里没有含「$kc」的题") }
            open(q, Mode.VERIFY)
            next(generate(null), stopNotice = null)
        }

    /** 训练里学生点一处前提：只改这一处。改了答案和方法都不变就不出题，告诉他换一处。 */
    fun tapPremise(ids: List<String>) =
        work("符号引擎在验算这一处") {
            val g = generate(ids)
            if (g.ok && g.wall == false) {
                _state.update { it.copy(notWalls = it.notWalls + ids, notice = "改这一处答案和方法都不变，换一处试试") }
            } else {
                next(g, stopNotice = null)
            }
        }

    private suspend fun generate(slots: List<String>?): Generated {
        val s = _state.value
        val p = s.parsed!!
        val mastery = x.ledger.mastery()
        val raw =
            x.engine.call(
                "generate",
                buildJsonObject {
                    put("problem", p.problem)
                    putJsonObject("mastery") { mastery.forEach { (k, v) -> put(k, v) } }
                    putJsonArray("methods") { p.methods.forEach { add(it) } }
                    p.claim?.let { put("claim", it) }
                    putJsonArray("exclude") { s.exclude.forEach { add(it) } }
                    put("asked", s.asked)
                    slots?.let { ids -> putJsonArray("slots") { ids.forEach { add(it) } } }
                },
            )
        return EngineJson.decodeFromJsonElement(Generated.serializer(), raw)
    }

    private fun next(
        g: Generated,
        stopNotice: String?,
    ) = _state.update {
        when {
            !g.ok -> it.copy(notice = g.error)
            g.variant == null -> it.copy(screen = Screen.HOME, notice = stopNotice ?: g.error ?: "这道题先不出变式，已记进账本")
            else ->
                it.copy(
                    screen = Screen.PREDICT,
                    round = g,
                    guess = null,
                    reason = null,
                    hintLevel = 0,
                    reference = false,
                    graded = null,
                    after = null,
                )
        }
    }

    // ———————————————————— ② 预测卡 ————————————————————

    fun guess(g: Guess) = _state.update { it.copy(guess = g) }

    fun reason(step: String?) = _state.update { it.copy(reason = step) }

    /** 三级提示：变化位置 → 相关规则 → 完整解释。看了任何一级，这题就记成辅助作答。 */
    fun hint() = _state.update { it.copy(hintLevel = (it.hintLevel + 1).coerceAtMost(it.round?.variant?.hints?.size ?: 0)) }

    /** 核验模式下翻开原题对照：这次作答标成「带参照」，单独计数。 */
    fun showReference() = _state.update { it.copy(reference = true) }

    /** 交卷（answer 为空且没预测「不变」就是跳过）。choices > 0 表示点的是选项，猜中率按 1/选项数算。 */
    fun submit(
        answer: String,
        choices: Int,
    ) = work("Math-Verify 判分中") {
        val s = _state.value
        val g = s.round!!
        val v = g.variant!!
        val mastery = x.ledger.mastery()
        val raw =
            x.engine.call(
                "grade",
                buildJsonObject {
                    put("original", g.original!!.problem)
                    put("variant", v.problem)
                    put("answer", answer)
                    putJsonObject("mastery") { mastery.forEach { (k, p) -> put(k, p) } }
                    put("choices", choices)
                    put("assisted", s.assisted)
                    s.guess?.let { put("predict", it.api) }
                    s.reason?.let { put("reason", it) }
                    putJsonArray("methods") { s.parsed!!.methods.forEach { add(it) } }
                },
            )
        val r = EngineJson.decodeFromJsonElement(Graded.serializer(), raw)
        if (!r.ok || r.verdict == "unparsed") {
            _state.update { it.copy(notice = r.error ?: "没读懂这个答案，换个写法（如 -1、1/2、不存在、∞）") }
            return@work
        }
        val attempt =
            Attempt(
                questionId = s.questionId,
                kc = v.kc!!,
                at = System.currentTimeMillis(),
                verdict = r.verdict,
                correct = r.correct,
                assisted = s.assisted,
                masteryAfter = 0.0,
                hintLevel = s.hintLevel,
                reference = s.reference,
                predicted = r.predicted,
                role = r.role,
            )
        val after = x.ledger.record(attempt, r.mastery)
        _state.update {
            it.copy(
                screen = Screen.EVIDENCE,
                graded = r,
                after = after,
                asked = it.asked + 1,
                exclude = it.exclude + listOfNotNull(v.key),
            )
        }
    }

    /** 跳过：不预测、不作答，只记一笔，不判对错。 */
    fun skip() {
        _state.update { it.copy(guess = null, reason = null) }
        submit("", 0)
    }

    fun nextVariant() =
        work("出下一道变式") {
            next(generate(null), stopNotice = "这一轮够了：再出题也看不出新东西，按复测时间再来")
        }

    // ———————————————————— 规则与反例 ————————————————————

    fun openRules() =
        work("取规则模板") {
            val t = _state.value.template ?: template()
            _state.update { it.copy(screen = Screen.RULE, template = t, notice = null) }
        }

    private suspend fun template() =
        EngineJson.decodeFromJsonElement(RuleTemplate.serializer(), x.engine.call("rule_template", JsonObject(emptyMap())))

    fun editRule(f: RuleForm) = _state.update { it.copy(rule = f, checked = null) }

    /** 大模型把学生的话整理成条件和结论，填进模板；学生核对后自己点确认。 */
    fun organize() =
        work("AI 在整理你的话（不判断对错）") {
            val d = x.reader.rule(_state.value.rule.words)
            val body = d.rule
            if (!d.ok || body == null) return@work _state.update { it.copy(notice = d.error) }
            _state.update {
                it.copy(
                    rule = it.rule.copy(conditions = body.conditions.toSet(), claim = body.then, iff = body.iff),
                    checked = null,
                    notice = "整理好了，核对一下条件和结论，没问题再找反例",
                )
            }
        }

    /** 学生确认后检查这一版：找最短反例，把之前各版找到的反例全部回归一遍，查条件是不是空的。每版都存。 */
    fun checkRule() =
        work("在有界函数族里找最短反例") {
            val body = EngineJson.encodeToJsonElement(RuleBody.serializer(), _state.value.rule.body)
            val previous =
                x.ledger.rules
                    .first()
                    .mapNotNull { EngineJson.decodeFromString(RuleCheck.serializer(), it.resultJson).counterexample }
                    .distinctBy { Triple(it.f, it.a, it.b) }
            val raw =
                x.engine.call(
                    "rule",
                    buildJsonObject {
                        put("rule", body)
                        put("previous", JsonArray(previous.map { EngineJson.encodeToJsonElement(Example.serializer(), it) }))
                    },
                )
            val c = EngineJson.decodeFromJsonElement(RuleCheck.serializer(), raw)
            if (!c.ok) return@work _state.update { it.copy(notice = c.error) }
            x.ledger.saveRule(body.toString(), c.text, raw.toString(), System.currentTimeMillis())
            _state.update { it.copy(checked = c) }
        }

    // ———————————————————— 平行零世界 ————————————————————

    fun editZero(f: ZeroForm) = _state.update { it.copy(zero = f, audit = null) }

    fun loadCsv(
        name: String,
        text: String,
    ) = editZero(_state.value.zero.copy(data = "csv", csv = text, csvName = name))

    /** 真实标签跑一次，组间置换后的 100 个零世界各跑一次。 */
    fun runZero() =
        work("在 100 个零世界里重跑流水线") {
            val f = _state.value.zero
            val raw =
                x.engine.call(
                    "null",
                    buildJsonObject {
                        put("split", f.split)
                        put("model", f.model)
                        put("select", f.select)
                        if (f.data == "csv") put("csv", f.csv) else put("signal", f.signal)
                    },
                )
            val a = EngineJson.decodeFromJsonElement(NullAudit.serializer(), raw)
            _state.update { if (a.ok) it.copy(audit = a) else it.copy(notice = a.error) }
        }

    fun saveSettings(
        key: String,
        base: String,
        model: String,
        server: String,
    ) {
        settings.llmKey = key
        settings.llmBase = base
        settings.llmModel = model
        settings.serverUrl = server
        _state.update { it.copy(screen = Screen.HOME, notice = "设置已保存") }
    }
}
