package dev.xiwei.app.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 引擎约定（packages/xiwei/xiwei/api.py）：call(name, args) 进 JSON、出 JSON。本机和服务器两种实现，结果一样。 */
interface Engine {
    suspend fun call(
        name: String,
        args: JsonObject,
    ): JsonObject
}

/**
 * 打包进 APK 的同一份 Python 引擎（Chaquopy），跑在单独的 :engine 进程里（见 EngineService）。
 * 调用串行：SymPy 不是为多线程并发写的。一次调用超过 limitMs 多半是卡在 C 层了，就结束那个进程，下一次再开一个。
 */
class LocalEngine(
    context: Context,
    private val limitMs: Long = LIMIT_MS,
) : Engine {
    private val app = context.applicationContext
    private val lane = Mutex()
    private val inbox = Messenger(Handler(HandlerThread("engine-replies").apply { start() }.looper, ::receive))
    private var link: Link? = null
    private var seq = 0

    @Volatile private var pending: Waiting? = null

    /** 冷启动要导入 SymPy，手机上几秒钟；App 一打开就在后台先导入。 */
    suspend fun warmUp() {
        lane.withLock { runCatching { live() } }
    }

    override suspend fun call(
        name: String,
        args: JsonObject,
    ): JsonObject =
        lane.withLock {
            val out =
                try {
                    val l = live()
                    withTimeoutOrNull(limitMs) { send(l, EngineService.CALL, name, args.toString()).out }
                } catch (_: Lost) {
                    drop(kill = false)
                    LOST
                }
            Json.parseToJsonElement(out ?: STUCK.also { drop(kill = true) }).jsonObject
        }

    private class Link(
        val conn: ServiceConnection,
        val to: Messenger,
    ) {
        var pid = 0

        @Volatile var dead = false
    }

    private class Reply(
        val pid: Int,
        val out: String,
    )

    private class Lost : Exception()

    private class Waiting(
        val id: Int,
        val on: Link,
        val done: CompletableDeferred<Reply>,
    )

    /** 刚结束的旧进程可能还没退干净，第一次绑定会落到它上面：失败就再绑一次。 */
    private suspend fun live(): Link =
        link?.takeUnless { it.dead } ?: try {
            connect()
        } catch (_: Lost) {
            connect()
        }.also { link = it }

    private suspend fun connect(): Link {
        val bound = CompletableDeferred<Messenger>()
        var l: Link? = null
        val conn =
            object : ServiceConnection {
                override fun onServiceConnected(
                    n: ComponentName,
                    b: IBinder,
                ) {
                    bound.complete(Messenger(b))
                }

                override fun onServiceDisconnected(n: ComponentName) = lost(l)

                override fun onBindingDied(n: ComponentName) {
                    bound.completeExceptionally(Lost())
                    lost(l)
                }

                override fun onNullBinding(n: ComponentName) {
                    bound.completeExceptionally(Lost())
                }
            }
        if (!app.bindService(Intent(app, EngineService::class.java), conn, Context.BIND_AUTO_CREATE)) throw Lost()
        try {
            return Link(conn, bound.await()).also {
                l = it
                it.pid = send(it, EngineService.WARM, null, null).pid
            }
        } catch (e: Lost) {
            runCatching { app.unbindService(conn) }
            throw e
        }
    }

    /** 引擎进程自己没了（内存不够被系统收走之类）：在它上面等着的那次调用马上结束。 */
    private fun lost(l: Link?) {
        l?.dead = true
        pending?.takeIf { it.on === l }?.done?.completeExceptionally(Lost())
    }

    private suspend fun send(
        l: Link,
        what: Int,
        name: String?,
        args: String?,
    ): Reply {
        val id = ++seq
        val done = CompletableDeferred<Reply>()
        pending = Waiting(id, l, done)
        try {
            val msg = Message.obtain(null, what, id, 0)
            msg.data =
                Bundle().apply {
                    putString(EngineService.NAME, name)
                    putString(EngineService.ARGS, args)
                }
            msg.replyTo = inbox
            l.to.send(msg)
            return done.await()
        } catch (_: RemoteException) {
            throw Lost()
        } finally {
            pending = null
        }
    }

    private fun receive(msg: Message): Boolean {
        val p = pending
        if (p != null && p.id == msg.arg1) p.done.complete(Reply(msg.arg2, msg.data.getString(EngineService.OUT).orEmpty()))
        return true
    }

    /** 先解绑再结束进程：还绑着的时候结束，系统会马上把它重启起来。等旧进程真没了再返回，下一次绑定才会起新进程。 */
    private suspend fun drop(kill: Boolean) {
        val l = link ?: return
        link = null
        runCatching { app.unbindService(l.conn) }
        if (!kill || l.pid == 0) return
        Process.killProcess(l.pid)
        withTimeoutOrNull(3_000) { while (File("/proc/${l.pid}").exists()) delay(50) }
    }

    companion object {
        /** 正常一次调用最多十来秒（出题 6 秒预算加原题求解），超过 30 秒只可能是卡死了。 */
        const val LIMIT_MS = 30_000L
        private const val STUCK = """{"ok":false,"error":"这道题算得太久，已经停下，先手动处理"}"""
        private const val LOST = """{"ok":false,"error":"引擎意外停了，已经重启，这道题先手动处理"}"""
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
    private const val CONNECT_MS = 15_000 // 连不上的情况（没网、地址错）不必等满一分钟

    /** 大模型看一张图常要十几二十秒；测试里调短，好在模拟器上跑「对方一直不回」。 */
    var readTimeoutMs = 60_000

    fun post(
        url: String,
        body: String,
        bearer: String? = null,
    ): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = CONNECT_MS
            c.readTimeout = readTimeoutMs
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            bearer?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.outputStream.use { it.write(body.toByteArray()) }
            if (c.responseCode !in 200..299) throw HttpError(c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}

/** 对方回了 2xx 以外的状态码。 */
class HttpError(
    val code: Int,
) : IOException("HTTP $code")
