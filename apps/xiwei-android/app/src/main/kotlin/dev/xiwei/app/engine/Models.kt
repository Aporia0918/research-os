package dev.xiwei.app.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
    val source: String = "rules",
    val error: String? = null,
    val llmError: String? = null,
)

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
)

@Serializable
data class Graded(
    val ok: Boolean,
    val verdict: String = "",
    val correct: Boolean = false,
    val assisted: Boolean = false,
    val truth: Answer? = null,
    val verifier: String = "",
    val mastery: Map<String, Double> = emptyMap(),
    val missed: List<String> = emptyList(),
    val errors: List<String> = emptyList(),
    val why: List<String> = emptyList(),
    val error: String? = null,
)
