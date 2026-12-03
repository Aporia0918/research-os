package dev.xiwei.app.engine

import com.chaquo.python.Python
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.net.HttpURLConnection
import java.net.URL

/** 引擎约定（packages/xiwei/xiwei/api.py）：call(name, args) 进 JSON、出 JSON。本机和服务器两种实现，结果一样。 */
interface Engine {
    suspend fun call(
        name: String,
        args: JsonObject,
    ): JsonObject
}

/** 打包进 APK 的同一份 Python 引擎（Chaquopy）。调用串行：SymPy 不是为多线程并发写的。 */
class LocalEngine : Engine {
    private val lane = Dispatchers.IO.limitedParallelism(1)
    private val api by lazy { Python.getInstance().getModule("xiwei.api") }

    /** 冷启动要导入 SymPy，手机上几秒钟；App 一打开就在后台先导入。 */
    suspend fun warmUp() = withContext(lane) { api }

    override suspend fun call(
        name: String,
        args: JsonObject,
    ): JsonObject =
        withContext(lane) {
            Json.parseToJsonElement(api.callAttr("call", name, args.toString()).toString()).jsonObject
        }
}

/** 设置里填了服务器地址时走 FastAPI 后端（xiwei/server.py 的 /call/{name}）。 */
class RemoteEngine(
    private val base: String,
) : Engine {
    override suspend fun call(
        name: String,
        args: JsonObject,
    ): JsonObject =
        withContext(Dispatchers.IO) {
            Json.parseToJsonElement(Http.post("${base.trimEnd('/')}/call/$name", args.toString())).jsonObject
        }
}

object Http {
    private const val TIMEOUT_MS = 30_000

    fun post(
        url: String,
        body: String,
        bearer: String? = null,
    ): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            bearer?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
