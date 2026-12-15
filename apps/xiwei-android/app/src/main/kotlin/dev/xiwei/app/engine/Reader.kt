package dev.xiwei.app.engine

import dev.xiwei.app.Reading
import dev.xiwei.app.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * 大模型只做理解和整理：读题时拆成 Q = <E, C, S>（截图和照片直接看图读），写规则时把学生的话整理成「条件 ⇒ 结论」。
 * 请求体和回包校验都由引擎给；没钥匙、超时、结构不合格都有退路。钥匙只存在这台手机上。
 */
class Reader(
    private val engine: Engine,
    private val settings: Settings,
) {
    /**
     * shot 不为空表示文字来自截图识别：引擎先纠偏，再拿几次识别结果互相比对，标出要核对的地方；
     * 大模型读的也是纠偏后的文字，改动清单和核对清单随结果带回。ai = false：这张图大模型刚看过没读成，不再问第二遍。
     */
    suspend fun parse(
        text: String,
        shot: Reading? = null,
        ai: Boolean = true,
    ): JsonObject {
        val rules =
            engine.call(
                "read",
                buildJsonObject {
                    put("text", text)
                    put("ocr", shot != null)
                    if (shot != null) {
                        put("alts", JsonArray(shot.alts.map(::JsonPrimitive)))
                    }
                },
            )
        if (!ai || settings.llmKey.isBlank()) return rules
        val cleaned = rules["draft"]?.jsonPrimitive?.content ?: text
        val content =
            runCatching { chat("llm_request", buildJsonObject { put("text", cleaned) }) }.getOrElse { e ->
                return JsonObject(rules + ("llmError" to JsonPrimitive(reason(e))))
            }
        val llm =
            engine.call(
                "llm_result",
                buildJsonObject {
                    put("text", cleaned)
                    put("content", content)
                },
            )
        return JsonObject(llm + rules.filterKeys { it in OCR_KEYS })
    }

    /**
     * 看图读题：整张图交给大模型，抄题面和拆结构一步做完（结构不合格就拿抄下的题面按规则读）。
     * 连题面都没抄出来、或者连不上，就抛出去，调用方改用手机本地识别。
     */
    suspend fun see(jpeg: String): JsonObject {
        val body = engine.call("see_request", buildJsonObject { put("model", settings.llmModel) })["body"] ?: throw BadReply()
        val r = engine.call("see_result", buildJsonObject { put("content", send(withImage(body.jsonObject, jpeg))) })
        if (r["seen"]?.jsonPrimitive?.booleanOrNull != true) throw BadReply()
        return r
    }

    /** 学生的话 → 规则草稿。没钥匙或没整理成，页面就让学生在模板里自己选。 */
    suspend fun rule(words: String): RuleDraft {
        if (settings.llmKey.isBlank()) return RuleDraft(false, error = "没填大模型钥匙，请在下面的模板里自己选")
        val content =
            runCatching { chat("rule_request", buildJsonObject { put("words", words) }) }
                .getOrElse { e -> return RuleDraft(false, error = "大模型这次没整理成（${reason(e)}），请在模板里自己选") }
        val raw = engine.call("rule_result", buildJsonObject { put("content", content) })
        return EngineJson.decodeFromJsonElement(RuleDraft.serializer(), raw)
    }

    /** 引擎给请求体（带上模型名），发到 OpenAI 兼容接口，取回第一条回答的文本。 */
    private suspend fun chat(
        request: String,
        args: JsonObject,
    ): String {
        val body = engine.call(request, JsonObject(args + ("model" to JsonPrimitive(settings.llmModel))))["body"] ?: throw BadReply()
        return send(body.jsonObject)
    }

    /**
     * 先按 JSON 模式问。有的接口（或者同一个模型配上图片时）不认 response_format，回 400：
     * 去掉它用普通文本模式再问一次，回复里的 JSON 由引擎从文字里取出来（llm._json）。别的错误照常抛。
     */
    private suspend fun send(body: JsonObject): String =
        withContext(Dispatchers.IO) {
            val url = "${settings.llmBase.trimEnd('/')}/chat/completions"
            val raw =
                try {
                    Http.post(url, body.toString(), settings.llmKey)
                } catch (e: HttpError) {
                    if (e.code != 400 || "response_format" !in body) throw e
                    Http.post(url, JsonObject(body - "response_format").toString(), settings.llmKey)
                }
            answerText(raw)
        }
}

/** 把图接到请求体第一条消息的 content 末尾（OpenAI 兼容的图文写法）。图在这里才放进去，不经过引擎进程。 */
fun withImage(
    body: JsonObject,
    jpeg: String,
): JsonObject {
    val message = body["messages"]!!.jsonArray[0].jsonObject
    val image =
        buildJsonObject {
            put("type", "image_url")
            putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$jpeg") }
        }
    val content = JsonArray(message["content"]!!.jsonArray + image)
    return JsonObject(body + ("messages" to JsonArray(listOf(JsonObject(message + ("content" to content))))))
}

/** 大模型回包不是约定的样子（不是 JSON、没有 choices、内容是空的……）。 */
class BadReply : Exception()

/** OpenAI 兼容接口回包里第一条回答的文字；形状不对就抛 BadReply，不让空指针一类的字样露给学生。 */
fun answerText(raw: String): String =
    runCatching {
        Json
            .parseToJsonElement(raw)
            .jsonObject["choices"]!!
            .jsonArray[0]
            .jsonObject["message"]!!
            .jsonObject["content"]!!
            .jsonPrimitive.content
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: throw BadReply()

/** 连大模型失败时给学生看的原因：说人话，不露异常类名。 */
fun reason(e: Throwable): String =
    when (e) {
        is HttpError ->
            when (e.code) {
                400 -> "请求格式对方不认，可能这个模型不支持看图"
                401, 403 -> "钥匙不对或没有权限"
                402 -> "账户余额不够"
                404 -> "接口地址或模型名不对"
                429 -> "请求太频繁或额度用完了"
                in 500..599 -> "对方服务器出错了"
                else -> "对方回了错误代码 ${e.code}"
            }
        is BadReply, is IllegalArgumentException -> "回来的内容格式不对"
        is SocketTimeoutException -> "等太久没回应"
        is UnknownHostException, is ConnectException -> "连不上，检查网络和接口地址"
        is MalformedURLException -> "接口地址写得不对，要以 https:// 开头"
        is IOException -> "网络中途断了"
        else -> "出了意外"
    }

/** 截图读题的纠偏结果：大模型读题时也原样带回。 */
private val OCR_KEYS = setOf("draft", "fixes", "check", "doubts")
