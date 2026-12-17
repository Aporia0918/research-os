package dev.xiwei.app.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** 引擎回包里页面用到的字段；problem 原样保留，下一次调用再交回引擎。 */
val EngineJson =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

@Serializable
data class Premise(
    val id: String,
    val label: String,
    val text: String,
    val kc: String,
    val key: Boolean = false,
)

@Serializable
data class Answer(
    val kind: String,
    val text: String,
)

/** 读题结果：题面片段（片段带前提编号的就是可以点的「积木」）、前提、AI 给的答案和解法。 */
@Serializable
data class Parsed(
    val ok: Boolean,
    val problem: JsonObject = JsonObject(emptyMap()),
    val segments: List<List<String?>> = emptyList(),
    val premises: List<Premise> = emptyList(),
    val claim: String? = null,
    val steps: List<String> = emptyList(),
    val methods: List<String> = emptyList(),
    val aiKey: String? = null,
    /** AI 解答拆成的等式链（同一极限或积分里被求式的写法，最后一项是数）；拆不出是空的，就不做体检。 */
    val chain: List<String> = emptyList(),
    val source: String = "rules",
    val error: String? = null,
    val llmError: String? = null,
    /** 截图读题：纠偏后的文字和逐条改动（读不出时学生就在这份草稿上手改）。 */
    val draft: String? = null,
    val fixes: List<String> = emptyList(),
    /** 截图读题：几次识别对不上、或认得没把握的地方，要学生对照原图核对。 */
    val check: List<String> = emptyList(),
    /** 截图读题：草稿里具体哪几个字可疑（at 是在 draft 里的位置），各给几种写法让学生挑。 */
    val doubts: List<Doubt> = emptyList(),
)

@Serializable
data class Doubt(
    val text: String,
    val at: Int,
    val options: List<String>,
    val why: String,
)

/** 原方法的一条适用前提；变式上 ok 为 false 的就是不再成立的那一步。 */
@Serializable
data class MethodStep(
    val id: String,
    val text: String,
    val ok: Boolean = true,
)

@Serializable
data class Method(
    val name: String,
    val steps: List<MethodStep> = emptyList(),
)

/**
 * 原题或变式。变式的 role：differ（结论变了）、reason（同答异理：答案不变但原方法有一步失效）、
 * invariant（不变量对照：答案和方法都不变）。hints 是三级提示：变化位置 → 相关规则 → 完整解释。
 */
@Serializable
data class Side(
    val problem: JsonObject,
    val segments: List<List<String?>>,
    val premises: List<Premise>,
    val answer: Answer,
    val changed: String? = null,
    val key: String? = null,
    val kc: String? = null,
    val explain: String? = null,
    val options: List<Answer> = emptyList(),
    val role: String? = null,
    val method: Method? = null,
    val hints: List<String> = emptyList(),
    /** AI 原解法搬到这道变式上：第几步不能照搬（有 AI 解答时才有）。 */
    val ai: AiReplay? = null,
)

@Serializable
data class Generated(
    val ok: Boolean,
    val stop: Boolean = true,
    val wall: Boolean? = null,
    val original: Side? = null,
    val variant: Side? = null,
    val aiDisagrees: Boolean? = null,
    val error: String? = null,
    /** 从发出请求到拿到这道变式（读缓存时是后台算的那一次）用了多少毫秒，页脚审计行里报。 */
    @Transient val ms: Long = 0,
)

@Serializable
data class Graded(
    val ok: Boolean,
    val verdict: String = "",
    val correct: Boolean = false,
    val assisted: Boolean = false,
    val truth: Answer? = null,
    val verifier: String = "",
    /** 引擎里 SymPy 的版本，审计行里照实写。 */
    val solver: String = "",
    val mastery: Map<String, Double> = emptyMap(),
    val missed: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val why: List<String> = emptyList(),
    val role: String? = null,
    val predicted: Boolean? = null,
    val reasonRight: Boolean? = null,
    val broken: List<String> = emptyList(),
    val error: String? = null,
)

/** 规则模板：可选的条件和结论（键 → 学生读得懂的说法）。 */
@Serializable
data class RuleTemplate(
    val ok: Boolean,
    val atoms: Map<String, String> = emptyMap(),
    val claims: Map<String, String> = emptyMap(),
)

/** 大模型把学生的话整理成的规则草稿；学生确认前不拿去找反例。 */
@Serializable
data class RuleDraft(
    val ok: Boolean,
    val rule: RuleBody? = null,
    val text: String? = null,
    val error: String? = null,
)

@Serializable
data class RuleBody(
    @SerialName("if") val conditions: List<String>,
    val then: String,
    val iff: Boolean = false,
)

@Serializable
data class Example(
    val f: String,
    val a: Int,
    val b: Int,
    val text: String,
    val breaks: String? = null,
    val value: String? = null,
    val why: String? = null,
    val fix: List<String> = emptyList(),
    val still: Boolean? = null,
    /** 反例在区间上等距取的点（x, f(x)），算不出的点 f(x) 为空，画小折线图用。 */
    val plot: List<List<Double?>> = emptyList(),
)

@Serializable
data class Support(
    val count: Int,
    val enough: Boolean,
    val trivial: Boolean,
)

/** 一版规则的检查结果：最短反例（没有就是 null）、查了多少、有没有查完、旧反例回归、条件是不是空的。 */
@Serializable
data class RuleCheck(
    val ok: Boolean,
    val text: String = "",
    val counterexample: Example? = null,
    val searched: Int = 0,
    val complete: Boolean = false,
    val family: String = "",
    val regression: List<Example> = emptyList(),
    val support: Support? = null,
    val error: String? = null,
)

/** 零世界审计徽章：标题加几行复现审计要用的数。 */
@Serializable
data class Badge(
    val title: String,
    val lines: List<String>,
)

/** 平行零世界：真实世界的 AUC、各零世界的 AUC、判定（leak / pass / nosignal）。 */
@Serializable
data class NullAudit(
    val ok: Boolean,
    val verdict: String = "",
    val real: Double = 0.0,
    val `null`: List<Double> = emptyList(),
    val nullMean: Double = 0.0,
    val nullSd: Double = 0.0,
    val p: Double = 1.0,
    val worlds: Int = 0,
    val split: String = "",
    val model: String = "",
    val select: String = "none",
    val samples: Int = 0,
    val groups: Int = 0,
    val features: Int = 0,
    /** CSV 里组号列的列名（内置示例为空），流水线摘要里照写。 */
    val group: String = "",
    val text: String = "",
    val badge: Badge? = null,
    val source: String = "",
    val error: String? = null,
    /** 按设计拒跑：数据不满足组间置换的前提（比如同一被试有两种标签），error 里是原因。 */
    val refused: Boolean = false,
)

/** 一个前提的敏感度：改它以后结论变或原方法失效的比例；wall 进承重墙候选，distractor 是留作干扰项的那一个。 */
@Serializable
data class Sense(
    val id: String,
    val label: String = "",
    val score: Double? = null,
    val branch: Boolean = false,
    val wall: Boolean = false,
    val distractor: Boolean = false,
)

@Serializable
data class Sensitivity(
    val ok: Boolean,
    val premises: List<Sense> = emptyList(),
    val error: String? = null,
)

/** AI 解答的一步：ok 在本题条件下成立，broken 不成立，unknown 求解器算不出（不判）；depends 是改哪个前提它就不成立。 */
@Serializable
data class StepMark(
    val text: String,
    val status: String,
    val depends: List<String> = emptyList(),
)

/** AI 解答体检：逐步核对标记，首个不成立的第几步，判成哪一类（premise 条件相关、method 方法错误、calc、review 待复核……）。 */
@Serializable
data class Checkup(
    val ok: Boolean,
    val steps: List<StepMark> = emptyList(),
    val first: Int? = null,
    val verdict: String = "",
    val why: String = "",
    /** 会让 AI 某个方法步骤不成立的改动：出变式时优先出这几种。 */
    val breaks: List<String> = emptyList(),
    val error: String? = null,
)

/** 「你来改一处」的一个候选取值；value 原样交回引擎（可能是字符串、布尔或区间）。critical 是跨过临界值的那个取值。 */
@Serializable
data class EditOption(
    val key: String,
    val value: JsonElement,
    val text: String,
    val critical: Boolean = false,
)

/** regions 是参数逐点扫出的分段（「-3≤p≤1：发散；…」），判定之后再给学生看。 */
@Serializable
data class EditRow(
    val id: String,
    val label: String = "",
    val now: String = "",
    val options: List<EditOption> = emptyList(),
    val regions: String? = null,
)

@Serializable
data class Edits(
    val ok: Boolean,
    val premises: List<EditRow> = emptyList(),
    val error: String? = null,
) {
    /** 临界变式并进菜单：同一个取值已在候选里就标成临界，不在就加到最前面。 */
    fun with(critical: Edits) =
        copy(
            premises =
                premises.map { row ->
                    val c = critical.premises.firstOrNull { it.id == row.id } ?: return@map row
                    val keys = c.options.map { it.key }.toSet()
                    val old = row.options.map { if (it.key in keys) it.copy(critical = true) else it }
                    row.copy(options = c.options.filter { o -> old.none { it.key == o.key } } + old, regions = c.regions)
                },
        )
}

/** 方法前提核查的一条：洛必达法则或等价无穷小替换在这道题上能不能用，why 说成一句，detail 是算的式子。 */
@Serializable
data class TrapItem(
    val method: String,
    val ok: Boolean,
    val why: String,
    val detail: String = "",
)

@Serializable
data class Traps(
    val ok: Boolean,
    val items: List<TrapItem> = emptyList(),
    val error: String? = null,
)

/** AI 原解法搬到改过的题上：first 是第一处不能照搬的方法步骤，text 说成一句。 */
@Serializable
data class AiReplay(
    val first: Int? = null,
    val text: String = "",
    val steps: List<StepMark> = emptyList(),
)

@Serializable
data class BrokenMethod(
    val name: String,
    val broken: List<String> = emptyList(),
)

/** 学生改了一处、先预测之后，求解器的判定：changed / same / ill（改后题目不成立）。 */
@Serializable
data class WhatIf(
    val ok: Boolean,
    val verdict: String = "",
    val before: Answer? = null,
    val after: Answer? = null,
    val explain: String? = null,
    val why: String = "",
    val predicted: Boolean? = null,
    val guessRight: Boolean? = null,
    val ai: AiReplay? = null,
    val method: BrokenMethod? = null,
    val error: String? = null,
)
