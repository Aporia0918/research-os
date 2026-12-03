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
 * 读题：有钥匙时让大模型按严格 JSON Schema 拆成 Q = <E, C, S>（请求体和校验都由引擎给），否则用规则读题。
 * 大模型超时、回的结构不合格，都退回规则读题；规则也读不出时页面让用户改写题面。钥匙只存在这台手机上。
 */
class Reader(
    private val engine: Engine,
    private val settings: Settings,
) {
    suspend fun parse(text: String): JsonObject {
        val key = settings.llmKey
        if (key.isBlank()) return engine.call("read", buildJsonObject { put("text", text) })
        val body =
            engine.call(
                "llm_request",
                buildJsonObject {
                    put("text", text)
                    put("model", settings.llmModel)
                },
            )["body"]!!
        val content =
            runCatching {
                withContext(Dispatchers.IO) {
                    val reply =
                        Json.parseToJsonElement(
                            Http.post("${settings.llmBase.trimEnd('/')}/chat/completions", body.toString(), key),
                        )
                    reply.jsonObject["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject["content"]!!.jsonPrimitive.content
                }
            }.getOrElse { e ->
                val fallback = engine.call("read", buildJsonObject { put("text", text) })
                return JsonObject(fallback + ("llmError" to JsonPrimitive(e.message ?: e.javaClass.simpleName)))
            }
        return engine.call(
            "llm_result",
            buildJsonObject {
                put("text", text)
                put("content", content)
            },
        )
    }
}
