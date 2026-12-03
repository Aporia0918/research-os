package dev.xiwei.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.Generated
import dev.xiwei.app.engine.Graded
import dev.xiwei.app.engine.Parsed
import dev.xiwei.app.ledger.PremiseState
import dev.xiwei.app.ledger.Question
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class Screen { HOME, IMPORT, WALL, DEFUSE, RESULT, SETTINGS }

/** 一轮破幻：读题 → 找承重墙 → 拆弹（锁住原解析独立作答）→ 盲区定位。一轮最多出 ROUNDS 道变式（引擎决定何时停）。 */
data class UiState(
    val screen: Screen = Screen.HOME,
    val busy: String? = null,
    val notice: String? = null,
    val draft: String = "",
    val parsed: Parsed? = null,
    val questionId: Long = 0,
    val notWalls: Set<String> = emptySet(),
    val round: Generated? = null,
    val asked: Int = 0,
    val exclude: List<String> = emptyList(),
    val hinted: Boolean = false,
    val graded: Graded? = null,
    val masteryBefore: Double? = null,
    val after: PremiseState? = null,
)

data class Home(
    val premises: List<PremiseState> = emptyList(),
    val questions: List<Question> = emptyList(),
    val assisted: Int = 0,
) {
    val mastery get() = premises.associate { it.kc to it.mastery }
}

class SessionViewModel(
    app: Application,
) : AndroidViewModel(app) {
    private val x = app as XiweiApp
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val home: StateFlow<Home> =
        combine(x.ledger.premises, x.ledger.questions, x.ledger.assistedCount, ::Home)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), Home())

    val settings get() = x.settings

    fun go(screen: Screen) = _state.update { it.copy(screen = screen, notice = null) }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    fun importText(text: String) = _state.update { UiState(screen = Screen.IMPORT, draft = text.trim()) }

    fun edit(text: String) = _state.update { it.copy(draft = text) }

    private fun work(
        label: String,
        block: suspend () -> Unit,
    ) {
        _state.update { it.copy(busy = label, notice = null) }
        viewModelScope.launch {
            runCatching { block() }.onFailure { e -> _state.update { it.copy(notice = "出错了：${e.message ?: e.javaClass.simpleName}") } }
            _state.update { it.copy(busy = null) }
        }
    }

    fun parse() =
        work("读题中：拆出表达式、前提和解法") {
            val text = _state.value.draft
            val raw = x.reader.parse(text)
            val parsed = EngineJson.decodeFromJsonElement(Parsed.serializer(), raw)
            if (!parsed.ok) {
                _state.update { it.copy(notice = parsed.error ?: "认不出题目，请改写一下题面") }
                return@work
            }
            val id = x.ledger.remember(text, raw.toString(), parsed.premises.map { it.kc }, System.currentTimeMillis())
            _state.update { UiState(screen = Screen.WALL, parsed = parsed, questionId = id, draft = text) }
        }

    /** 打开账本里的一道题：用存下的读题结果，重新找承重墙、出新变式。 */
    fun open(q: Question) {
        val parsed = EngineJson.decodeFromString(Parsed.serializer(), q.parsedJson)
        _state.update { UiState(screen = Screen.WALL, parsed = parsed, questionId = q.id, draft = q.text) }
    }

    /** 复测按前提排期：取含这个前提的最近一道题。 */
    fun review(kc: String) =
        work("取出账本里的题") {
            x.ledger.latestWith(kc)?.let(::open) ?: _state.update { it.copy(notice = "账本里没有含「$kc」的题") }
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

    /** 第 1 关：学生点一块积木。引擎只在这几处出题，四重门控全过才算承重墙。 */
    fun tapWall(ids: List<String>) =
        work("符号引擎在验算这块积木") {
            val g = generate(ids)
            when {
                !g.ok -> _state.update { it.copy(notice = g.error) }
                g.wall == false ->
                    _state.update {
                        it.copy(notWalls = it.notWalls + ids, notice = "这块不是承重墙：改了它答案不变，再找找")
                    }
                else -> startDefuse(g)
            }
        }

    /** 找不到时让引擎按信息增益挑一处。 */
    fun letEngineChoose() =
        work("引擎在挑最能暴露盲区的一处") {
            val g = generate(null)
            if (!g.ok || g.variant == null) {
                _state.update { it.copy(notice = g.error ?: "这道题先不出变式，已记进账本") }
            } else {
                startDefuse(g)
            }
        }

    private fun startDefuse(g: Generated) =
        _state.update {
            it.copy(screen = Screen.DEFUSE, round = g, hinted = false, graded = null, notice = null)
        }

    fun hint() = _state.update { it.copy(hinted = true) }

    /** 第 2 关交卷：choices > 0 表示点的是选项（猜中率按 1/选项数算）。 */
    fun submit(
        answer: String,
        choices: Int,
    ) = work("Math-Verify 判分中") {
        val s = _state.value
        val v = s.round!!.variant!!
        val before = x.ledger.mastery()
        val raw =
            x.engine.call(
                "grade",
                buildJsonObject {
                    put("original", s.round.original!!.problem)
                    put("variant", v.problem)
                    put("answer", answer)
                    putJsonObject("mastery") { before.forEach { (k, p) -> put(k, p) } }
                    put("choices", choices)
                    put("assisted", s.hinted)
                },
            )
        val g = EngineJson.decodeFromJsonElement(Graded.serializer(), raw)
        if (!g.ok || g.verdict == "unparsed") {
            _state.update { it.copy(notice = g.error ?: "没读懂这个答案，换个写法（如 -1、1/2、不存在、∞）") }
            return@work
        }
        val kc = v.kc!!
        val after = x.ledger.record(s.questionId, kc, g.verdict, g.correct, s.hinted, g.mastery, System.currentTimeMillis())
        _state.update {
            it.copy(
                screen = Screen.RESULT,
                graded = g,
                masteryBefore = before[kc] ?: 0.3,
                after = after,
                asked = it.asked + 1,
                exclude = it.exclude + listOfNotNull(v.key),
            )
        }
    }

    fun nextVariant() =
        work("出下一道变式") {
            val g = generate(null)
            if (!g.ok || g.stop || g.variant == null) {
                _state.update { it.copy(screen = Screen.HOME, notice = "这一轮够了：再出题也看不出新东西，按复测时间再来") }
            } else {
                startDefuse(g)
            }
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
