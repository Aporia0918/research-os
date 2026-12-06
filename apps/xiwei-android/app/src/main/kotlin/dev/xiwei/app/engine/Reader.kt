package dev.xiwei.app.engine

import dev.xiwei.app.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 大模型只做理解和整理：读题时按严格 JSON Schema 拆成 Q = <E, C, S>，写规则时把学生的话整理成「条件 ⇒ 结论」。
 * 请求体和回包校验都由引擎给；没钥匙、超时、结构不合格都有退路。钥匙只存在这台手机上。
 */
class Reader(
    private val engine: Engine,
    private val settings: Settings,
) {
    suspend fun parse(text: String): JsonObject {
        val read = suspend { engine.call("read", buildJsonObject { put("text", text) }) }
        if (settings.llmKey.isBlank()) return read()
        val content =
            runCatching { chat("llm_request", buildJsonObject { put("text", text) }) }.getOrElse { e ->
                return JsonObject(read() + ("llmError" to JsonPrimitive(e.message ?: e.javaClass.simpleName)))
            }
        return engine.call(
            "llm_result",
            buildJsonObject {
                put("text", text)
                put("content", content)
            },
        )
    }

    /** 学生的话 → 规则草稿。没钥匙或没整理成，页面就让学生在模板里自己选。 */
    suspend fun rule(words: String): RuleDraft {
        if (settings.llmKey.isBlank()) return RuleDraft(false, error = "没填大模型钥匙，请在下面的模板里自己选")
        val content =
            runCatching { chat("rule_request", buildJsonObject { put("words", words) }) }
                .getOrElse { e -> return RuleDraft(false, error = "大模型这次没连上（${e.message}），请在模板里自己选") }
        val raw = engine.call("rule_result", buildJsonObject { put("content", content) })
        return EngineJson.decodeFromJsonElement(RuleDraft.serializer(), raw)
    }

    /** 引擎给请求体（带上模型名），发到 OpenAI 兼容接口，取回第一条回答的文本。 */
    private suspend fun chat(
        request: String,
        args: JsonObject,
    ): String {
        val body = engine.call(request, JsonObject(args + ("model" to JsonPrimitive(settings.llmModel))))["body"]!!
        return withContext(Dispatchers.IO) {
            val reply =
                Json.parseToJsonElement(
                    Http.post("${settings.llmBase.trimEnd('/')}/chat/completions", body.toString(), settings.llmKey),
                )
            reply.jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
        }
    }
}
