package dev.xiwei.app

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.xiwei.app.engine.Checkup
import dev.xiwei.app.engine.Doubt
import dev.xiwei.app.engine.EditOption
import dev.xiwei.app.engine.Edits
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.Example
import dev.xiwei.app.engine.Generated
import dev.xiwei.app.engine.Graded
import dev.xiwei.app.engine.NullAudit
import dev.xiwei.app.engine.Parsed
import dev.xiwei.app.engine.RuleBody
import dev.xiwei.app.engine.RuleCheck
import dev.xiwei.app.engine.RuleTemplate
import dev.xiwei.app.engine.Sense
import dev.xiwei.app.engine.Sensitivity
import dev.xiwei.app.engine.Traps
import dev.xiwei.app.engine.WhatIf
import dev.xiwei.app.engine.reason
import dev.xiwei.app.ledger.Attempt
import dev.xiwei.app.ledger.Evidence
import dev.xiwei.app.ledger.Ledger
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 页面：核验工作台 → 新建（INPUT 手输）或分享进来的题面核对（CHECK）→ 步骤 1/2 识别关键前提（PREMISE）
 * → 步骤 2/2 反事实变式核验（VARIANT，交了才揭示）。揭示页和训练里可以「你来改一处」（EDIT）：学生自己改、先预测。
 * 另有规则与反例、平行零世界、设置、本地数据。
 */
enum class Screen { HOME, INPUT, CHECK, PREMISE, VARIANT, EDIT, RULE, ZERO, SETTINGS, DATA }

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
    /** 规则页返回到哪：从揭示页点「写成规则」进来的回揭示页，别处进来的回工作台。 */
    val ruleFrom: Screen = Screen.HOME,
    /** 「你来改一处」返回到哪：揭示页或步骤 1。 */
    val editFrom: Screen = Screen.PREMISE,
    val busy: String? = null,
    val notice: String? = null,
    val draft: String = "",
    /** 刚从截图识别出来、还没读题的结果；学生一改题面就清掉，之后按普通文字读。 */
    val shot: Reading? = null,
    /** 原截图的缩略图：核对题面时折叠着放在上面对照。 */
    val image: Bitmap? = null,
    val fixes: List<String> = emptyList(),
    /** 截图读题里可能认错、要学生对照原图核对的地方：doubts 是落到具体几个字上的，check 是整句的提醒。 */
    val check: List<String> = emptyList(),
    val doubts: List<Doubt> = emptyList(),
    val parsed: Parsed? = null,
    val questionId: Long = 0,
    val mode: Mode = Mode.VERIFY,
    val notWalls: Set<String> = emptySet(),
    /** 步骤 1 亮起的前提：高敏感的关键前提加一个干扰项。还没算出来时是 null，全部亮。 */
    val lit: Set<String>? = null,
    /** 条件依赖图算出的每个前提的敏感度：步骤 1 判学生点的是不是关键前提、干扰项的脚注从这里来。 */
    val senses: List<Sense> = emptyList(),
    /** 步骤 1 学生点了哪一处。 */
    val picked: List<String>? = null,
    /** 第一道变式还在后台出（两阶段预计算），步骤 1 底部那根细线。 */
    val precomputing: Boolean = false,
    val round: Generated? = null,
    val asked: Int = 0,
    val exclude: List<String> = emptyList(),
    val guess: Guess? = null,
    val reason: String? = null,
    val hintLevel: Int = 0,
    val reference: Boolean = false,
    val graded: Graded? = null,
    /** 交卷前这个前提的掌握度，揭示时和交卷后的放在一起报。 */
    val before: Double? = null,
    val after: PremiseState? = null,
    val template: RuleTemplate? = null,
    val rule: RuleForm = RuleForm(),
    val checked: RuleCheck? = null,
    val zero: ZeroForm = ZeroForm(),
    val audit: NullAudit? = null,
    /** 刚删掉的那道题，撤销时原样放回。 */
    val removed: Question? = null,
    /** AI 解答体检：读题后在后台算，算好前是 null；AI 解答拆不出等式链就一直是 null。 */
    val checkup: Checkup? = null,
    /** 「你来改一处」：每处前提能改成什么，和最近一次判定。 */
    val edits: Edits? = null,
    val whatIf: WhatIf? = null,
    /** 参数的临界值在后台扫（手机上要几秒），扫完并进 edits；scanned 表示这道题已经扫过。 */
    val scanning: Boolean = false,
    val scanned: Boolean = false,
    /** 方法前提核查（极限题）：洛必达、等价无穷小在这道题上能不能用。后台算，接在体检后面给。 */
    val traps: Traps? = null,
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

private const val READING = "读题中：拆出表达式和前提"

const val NO_KEY = "还没填大模型钥匙，先用手机本地识别。在设置里填上 DeepSeek 的 API Key，就由大模型看图读题"

/** 出第一道变式前最多等体检多久（毫秒）。 */
private const val AUDIT_WAIT_MS = 4_000L

/** 还没作答过的前提，掌握度按引擎的初值算（和 xiwei/bkt.py 的 P0 一致）。 */
const val P0 = 0.3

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

    /** 返回键和左上角返回：规则页回到进来的地方，其余各页回工作台。 */
    fun back() =
        go(
            when (_state.value.screen) {
                Screen.RULE -> _state.value.ruleFrom
                Screen.EDIT -> _state.value.editFrom
                else -> Screen.HOME
            },
        )

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    fun notify(text: String) = _state.update { it.copy(notice = text) }

    /** 新建核验：空白输入页。 */
    fun compose() = _state.update { UiState(screen = Screen.INPUT, template = it.template) }

    /** 别的 App 分享过来的文字：直接读题，读完在底部抽屉里核对题面。 */
    fun importText(text: String) {
        _state.update { UiState(screen = Screen.CHECK, draft = text.trim(), template = it.template) }
        work(READING) { read() }
    }

    fun edit(text: String) = _state.update { it.copy(draft = text, parsed = null, shot = null, doubts = emptyList()) }

    /**
     * 截图或照片。填了大模型钥匙：整张图交给大模型，抄题面、拆结构一步做完。没钥匙或这次没读成：
     * 在手机上识别文字，按 OCR 来源读题（引擎纠偏，读不出就把纠偏后的草稿交给学生改），并说明为什么没用大模型。
     */
    fun importPhoto(
        load: suspend () -> Bitmap,
        local: suspend (Bitmap) -> Reading = Photo::read,
    ) = work(if (settings.llmKey.isBlank()) "识别图里的文字" else "大模型看图读题，一般要十几秒") {
        val bmp = load()
        val image = Photo.thumb(bmp)
        val ai = if (settings.llmKey.isBlank()) null else runCatching { x.reader.see(Photo.jpeg(bmp)) }
        ai?.getOrNull()?.let { seen ->
            _state.update { UiState(screen = Screen.CHECK, image = image, template = it.template) }
            show(seen, fresh = true)
            return@work
        }
        val why = ai?.exceptionOrNull()?.let { "大模型这次没读成（${reason(it)}），先用手机本地识别，题面多核对一下" } ?: NO_KEY
        _state.update { it.copy(busy = "改用手机本地识别") }
        val shot = local(bmp)
        val text = shot.text.trim()
        if (text.isBlank()) {
            _state.update { UiState(screen = Screen.INPUT, template = it.template, notice = "图里没认出文字，换一张清楚些的，或直接粘贴题面") }
            return@work
        }
        _state.update {
            UiState(Screen.CHECK, draft = text, shot = shot, image = image, template = it.template, notice = why, busy = READING)
        }
        read(ai = false) // 大模型刚没读成：再问一遍多半同样失败，还要再等一轮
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
    private fun failed(e: Throwable): String = e.message.takeIf { e is IllegalStateException } ?: "这一步没做成（${reason(e)}），再点一次试试"

    // ———————————————————— 题面核对 ————————————————————

    /** 手输的题：读完直接进步骤 1；在核对抽屉里改过的题：读完留在抽屉里再看一眼。 */
    fun parse() =
        work(READING) {
            if (read() && _state.value.screen == Screen.INPUT) confirm()
        }

    /** 读题。读不出时（低置信度）不硬出题：错误留在页面上，草稿交给学生改。 */
    private suspend fun read(ai: Boolean = true): Boolean {
        val s = _state.value
        return show(x.reader.parse(s.draft, s.shot, ai), fresh = s.shot != null)
    }

    /** 把读题结果放上核对页。fresh：刚从图里读出来的，改动、核对清单和可疑字都用这次的；否则沿用旧的。 */
    private fun show(
        raw: JsonObject,
        fresh: Boolean,
    ): Boolean {
        val s = _state.value
        val parsed = EngineJson.decodeFromJsonElement(Parsed.serializer(), raw)
        val draft = parsed.draft ?: s.draft
        val fixes = if (fresh) parsed.fixes else s.fixes
        val check = if (fresh) parsed.check else s.check
        val doubts = if (fresh) parsed.doubts else s.doubts.filter { draft.startsWith(it.text, it.at) }
        if (!parsed.ok) {
            _state.update { it.copy(draft = draft, fixes = fixes, check = check, doubts = doubts, shot = null, parsed = parsed) }
            return false
        }
        _state.update {
            it.copy(
                draft = draft,
                fixes = fixes,
                check = check,
                doubts = doubts,
                shot = null,
                parsed = parsed,
                questionId = 0,
                picked = null,
                checkup = null,
                edits = null,
                whatIf = null,
                scanned = false,
                traps = null,
            )
        }
        prepare(parsed, s.mode)
        return true
    }

    /** 两阶段的第一阶段：学生在核对题面、找关键前提时，后台排前提敏感度、出第一道变式并过完四道门控。 */
    private fun prepare(
        parsed: Parsed,
        mode: Mode,
    ) {
        viewModelScope.launch { rank(parsed) }
        val checked = viewModelScope.launch { audit(parsed) }
        viewModelScope.launch { traps(parsed) }
        if (mode != Mode.VERIFY) return
        // 体检多数一秒内算完，等它一会儿：出第一道变式时就能优先出让 AI 方法步骤失效的那种
        val job =
            viewModelScope.async {
                withTimeoutOrNull(AUDIT_WAIT_MS) { checked.join() }
                generate(null)
            }
        ahead = parsed.problem to job
        _state.update { it.copy(precomputing = true) }
        viewModelScope.launch {
            runCatching { job.await() }
            _state.update { it.copy(precomputing = false) }
        }
    }

    /** 学生在候选里挑一种写法：替换草稿里那几个字；换了写法就按普通文字重读一遍。 */
    fun resolve(
        d: Doubt,
        choice: String,
    ) {
        val s = _state.value
        if (!s.draft.startsWith(d.text, d.at)) return
        val shift = choice.length - d.text.length
        val rest = s.doubts.filter { it != d }.map { if (it.at > d.at) it.copy(at = it.at + shift) else it }
        val draft = s.draft.replaceRange(d.at, d.at + d.text.length, choice)
        _state.update { it.copy(doubts = rest) }
        if (choice != d.text) {
            _state.update { it.copy(draft = draft, parsed = null, shot = null) }
            work("按改过的题面重读") { read() }
        }
    }

    /** 题面确认无误：记进账本，进步骤 1。 */
    fun confirm() =
        work("存进账本") {
            remember()
            _state.update { it.copy(screen = Screen.PREMISE) }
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
        val id = x.ledger.remember(s.draft, raw, p.premises.map { it.kc }, System.currentTimeMillis(), key = p.problem.toString())
        _state.update { it.copy(questionId = id) }
        return id
    }

    /** 先存着：题面进队列，之后再核验。 */
    fun save() =
        work("存进账本") {
            remember()
            _state.update { it.copy(screen = Screen.HOME, notice = "已放进待核验队列") }
        }

    /** 步骤 1 → 步骤 2：引擎挑一处改（多半已在后台算好），进反事实变式核验。 */
    fun verify() =
        work("符号引擎在出变式、过四道门控") {
            remember()
            next(first(), stopNotice = null)
        }

    /** 打开队列里的一道题：到期了按核验走（先预测、不给对照），没到期按训练走（自己点一处改，对照高亮）。 */
    fun open(
        q: Question,
        mode: Mode = Mode.TRAIN,
    ) {
        val parsed = EngineJson.decodeFromString(Parsed.serializer(), q.parsedJson)
        _state.update {
            UiState(screen = Screen.PREMISE, mode = mode, parsed = parsed, questionId = q.id, draft = q.text, template = it.template)
        }
        prepare(parsed, mode)
    }

    /** 条件依赖图的敏感度排序在后台算，算好后只亮关键前提和一个干扰项；算不出就保持全亮。 */
    private suspend fun rank(parsed: Parsed) {
        val args =
            buildJsonObject {
                put("problem", parsed.problem)
                putJsonArray("methods") { parsed.methods.forEach { add(it) } }
            }
        val c = runCatching { EngineJson.decodeFromJsonElement(Sensitivity.serializer(), x.engine.call("cdg", args)) }.getOrNull()
        if (c?.ok != true) return
        val lit = c.premises.filter { it.wall || it.distractor }.map { it.id }.toSet()
        _state.update { if (it.parsed?.problem == parsed.problem) it.copy(lit = lit, senses = c.premises) else it }
    }

    /** AI 解答体检在后台算：等式链逐步核对，算好放进状态；AI 解答拆不出链、或引擎没算成，就不显示。 */
    private suspend fun audit(parsed: Parsed) {
        if (parsed.chain.isEmpty()) return
        val args =
            buildJsonObject {
                put("problem", parsed.problem)
                putJsonArray("chain") { parsed.chain.forEach { add(it) } }
            }
        val c = runCatching { EngineJson.decodeFromJsonElement(Checkup.serializer(), x.engine.call("checkup", args)) }.getOrNull()
        if (c?.ok != true) return
        _state.update { if (it.parsed?.problem == parsed.problem) it.copy(checkup = c) else it }
    }

    /** 方法前提核查在后台算；不是极限题、或两种方法都算不出，就不显示。 */
    private suspend fun traps(parsed: Parsed) {
        val raw = x.engine.call("traps", buildJsonObject { put("problem", parsed.problem) })
        val t = runCatching { EngineJson.decodeFromJsonElement(Traps.serializer(), raw) }.getOrNull()
        if (t?.ok != true || t.items.isEmpty()) return
        _state.update { if (it.parsed?.problem == parsed.problem) it.copy(traps = t) else it }
    }

    /** 复测按前提排期：取含这个前提的最近一道题，按核验走（先预测）。 */
    fun review(kc: String) =
        work("取出账本里的题") {
            val q = x.ledger.latestWith(kc) ?: return@work _state.update { it.copy(notice = "账本里没有含「$kc」的题") }
            open(q, Mode.VERIFY)
        }

    /** 步骤 1 点一处前提。核验：记下点了哪处，页面据敏感度给反馈；训练：直接只改这一处出题。 */
    fun pick(ids: List<String>) {
        if (_state.value.mode == Mode.TRAIN) tapPremise(ids) else _state.update { it.copy(picked = ids) }
    }

    /** 训练里学生点一处前提：只改这一处。改了答案和方法都不变就不出题，告诉他换一处。 */
    private fun tapPremise(ids: List<String>) =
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
        val t0 = System.currentTimeMillis()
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
                    putJsonArray("chain") { p.chain.forEach { add(it) } }
                    s.checkup?.let { c -> putJsonArray("aiBreaks") { c.breaks.forEach { add(it) } } }
                },
            )
        return EngineJson.decodeFromJsonElement(Generated.serializer(), raw).copy(ms = System.currentTimeMillis() - t0)
    }

    private fun next(
        g: Generated,
        stopNotice: String?,
    ) = _state.update {
        when {
            // 引擎拒绝出题（原题算不准、或每处改动都过不了门控）：进步骤 2 的拒绝态，把原因照实给学生
            g.variant == null && g.error != null -> it.copy(round = g, graded = null, screen = Screen.VARIANT)
            g.variant == null -> it.copy(screen = Screen.HOME, notice = stopNotice ?: "这道题先不出变式，已记进账本")
            else ->
                it.copy(
                    screen = Screen.VARIANT,
                    round = g,
                    guess = null,
                    reason = null,
                    hintLevel = 0,
                    reference = false,
                    graded = null,
                    before = null,
                    after = null,
                )
        }
    }

    // ———————————————————— 步骤 2/2 · 反事实变式核验 ————————————————————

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
                graded = r,
                before = mastery[v.kc] ?: P0,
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

    // ———————————————————— 你来改一处 ————————————————————

    /** 打开「你来改一处」：取每处前提的候选取值（只有改法，没有答案，学生先预测）。 */
    fun openEdits() =
        work("取可以改的前提") {
            val s = _state.value
            val e =
                s.edits
                    ?: EngineJson.decodeFromJsonElement(
                        Edits.serializer(),
                        x.engine.call("edits", buildJsonObject { put("problem", s.parsed!!.problem) }),
                    )
            if (!e.ok || e.premises.isEmpty()) return@work _state.update { it.copy(notice = e.error ?: "这道题没有能改的前提") }
            val from = if (s.screen == Screen.EDIT) s.editFrom else s.screen
            val fresh = !s.scanned && !s.scanning
            _state.update { it.copy(screen = Screen.EDIT, editFrom = from, edits = e, whatIf = null, scanning = it.scanning || fresh) }
            if (fresh) viewModelScope.launch { scan(s.parsed!!) }
        }

    /** 临界变式：参数逐点扫一遍，跨过临界值的取值并进候选（只有改法，答案要学生先预测）。不阻塞页面。 */
    private suspend fun scan(parsed: Parsed) {
        val raw = x.engine.call("critical", buildJsonObject { put("problem", parsed.problem) })
        val c = runCatching { EngineJson.decodeFromJsonElement(Edits.serializer(), raw) }.getOrNull()
        _state.update {
            if (it.parsed?.problem != parsed.problem) return@update it.copy(scanning = false)
            val merged = if (c?.ok == true) it.edits?.with(c) else it.edits
            it.copy(scanning = false, scanned = true, edits = merged)
        }
    }

    /** 换了改法或预测：上一次的判定收起来。 */
    fun clearWhatIf() = _state.update { it.copy(whatIf = null) }

    /** 学生改了一处、先预测：求解器判定新答案和预测对不对，再说 AI 原解法哪一步不能照搬。预测记一笔，不动掌握度。 */
    fun whatIf(
        slot: String,
        option: EditOption,
        predict: Guess,
        typed: String,
    ) = work("求解器在判定") {
        val s = _state.value
        val p = s.parsed!!
        val raw =
            x.engine.call(
                "whatif",
                buildJsonObject {
                    put("problem", p.problem)
                    put("slot", slot)
                    put("value", option.value)
                    put("predict", predict.api)
                    if (typed.isNotBlank()) put("guess", typed)
                    putJsonArray("chain") { p.chain.forEach { add(it) } }
                    putJsonArray("methods") { p.methods.forEach { add(it) } }
                },
            )
        val r = EngineJson.decodeFromJsonElement(WhatIf.serializer(), raw)
        if (!r.ok) return@work _state.update { it.copy(notice = r.error ?: "这处改法先不判") }
        val kc = p.premises.firstOrNull { it.id == slot }?.kc
        if (kc != null && r.predicted != null && s.questionId != 0L) {
            x.ledger.note(
                Attempt(
                    questionId = s.questionId,
                    kc = kc,
                    at = System.currentTimeMillis(),
                    verdict = Ledger.WHATIF,
                    correct = r.predicted,
                    assisted = false,
                    masteryAfter = x.ledger.mastery()[kc] ?: P0,
                    predicted = r.predicted,
                ),
            )
        }
        _state.update { it.copy(whatIf = r) }
    }

    // ———————————————————— 规则与反例 ————————————————————

    fun openRules() =
        work("取规则模板") {
            val t = _state.value.template ?: template()
            _state.update {
                val from = if (it.screen == Screen.VARIANT && it.round?.variant != null) Screen.VARIANT else Screen.HOME
                it.copy(screen = Screen.RULE, ruleFrom = from, template = t, notice = null)
            }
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
            _state.update { if (a.ok || a.refused) it.copy(audit = a) else it.copy(notice = a.error) }
        }

    // ———————————————————— 本地数据 ————————————————————

    /** 从队列删一道题，留着它好撤销。 */
    fun remove(q: Question) {
        viewModelScope.launch {
            x.ledger.delete(q)
            _state.update { it.copy(removed = q) }
        }
    }

    fun undoRemove() {
        viewModelScope.launch {
            _state.value.removed?.let { x.ledger.restore(it) }
            _state.update { it.copy(removed = null) }
        }
    }

    fun forgetRemoved() = _state.update { it.copy(removed = null) }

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
