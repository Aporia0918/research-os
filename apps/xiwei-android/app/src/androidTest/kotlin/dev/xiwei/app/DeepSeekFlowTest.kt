package dev.xiwei.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.xiwei.app.engine.Http
import dev.xiwei.app.engine.StepGuess
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * 拍题 → 大模型看图读题 → 出结果，整条路在模拟器上走一遍。大模型换成本机上的假 DeepSeek（同样的接口、同样的回包形状），
 * 照着真服务会出的情况回：正常、很慢、一直不回、回的东西不对、钥匙错、没余额、服务器出错、连不上。
 * 每种情况都断言：App 不崩、退回手机本地识别时底部一行字说人话、学生还能接着往下走。不碰任何真钥匙。
 */
@RunWith(AndroidJUnit4::class)
class DeepSeekFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val vm get() = rule.activity.vm
    private val s get() = vm.state.value
    private val settings get() = vm.settings
    private val fake = FakeDeepSeek()

    @Before
    fun up() {
        settings.llmKey = "sk-test-not-a-real-key"
        settings.llmBase = fake.base
    }

    @After
    fun down() {
        settings.llmKey = ""
        settings.llmBase = ""
        Http.readTimeoutMs = 60_000
        fake.close()
    }

    private fun photo() = rule.runOnUiThread { vm.importPhoto({ Shot.draw("求极限 lim(x→0+) 2|x|/x") }) }

    private fun settled() {
        rule.waitUntil(LIMIT) { s.busy == null }
        rule.waitForIdle()
    }

    /** 退回本地识别：留在核对页，底部那行字说出原因，本地读出的题面已经读过一遍，还能改、还能接着往下走。 */
    private fun fellBack(why: String) {
        settled()
        assertEquals(Screen.CHECK, s.screen)
        assertTrue(s.parsed != null)
        assertEquals("大模型这次没读成（$why），先用手机本地识别，题面多核对一下", s.notice)
    }

    @Test
    fun readsThePhotoAndGoesOn() {
        fake.reply = { ok(SEEN) }
        photo()
        settled()
        assertNull(s.notice)
        assertEquals(Screen.CHECK, s.screen)
        assertEquals("求极限 lim(x→0+) 2|x|/x", s.draft)
        assertEquals("llm", s.parsed?.source)
        val sent = fake.requests.single()
        assertTrue(sent.auth == "Bearer sk-test-not-a-real-key")
        assertTrue(sent.body.contains("\"model\":\"deepseek-flash\"") && sent.body.contains("data:image/jpeg;base64,"))
        rule.dump("ds-01-read")

        // 接着走：确认题面 → 步骤 1 → 出变式
        rule.runOnUiThread { vm.confirm() }
        rule.waitUntil(LIMIT) { s.screen == Screen.PREMISE && s.busy == null }
        // 这份回复只有逐句解法、没有等式链：求解器没法核对，体检由手机里的小模型推测每步靠哪个条件，不判对错
        rule.waitUntil(LIMIT) { s.checkup != null }
        assertEquals(StepGuess.GUESS, s.checkup?.verdict)
        assertEquals(listOf(StepGuess.GUESS), s.checkup?.steps?.map { it.status })
        rule.runOnUiThread { vm.verify() }
        rule.waitUntil(LIMIT) { s.screen == Screen.VARIANT && s.round?.variant != null && s.busy == null }
        rule.dump("ds-02-variant")
    }

    @Test
    fun slowReplyKeepsTheBusyLineThenReads() {
        fake.reply = {
            Thread.sleep(8_000)
            ok(SEEN)
        }
        photo()
        rule.waitUntil(LIMIT) { fake.requests.isNotEmpty() }
        assertTrue(s.busy!!.startsWith("大模型看图读题"))
        rule.dump("ds-03-slow-busy")
        settled()
        assertNull(s.notice)
        assertEquals("llm", s.parsed?.source)
    }

    @Test
    fun noAnswerTimesOutOnceThenReadsLocally() {
        Http.readTimeoutMs = 3_000
        fake.reply = {
            Thread.sleep(20_000)
            ok(SEEN)
        }
        val t0 = System.currentTimeMillis()
        photo()
        fellBack("等太久没回应")
        assertEquals(1, fake.requests.size) // 退回本地以后不再拿文字问第二遍，不会再等一轮
        assertTrue(System.currentTimeMillis() - t0 < 40_000) // 3 秒超时 + 本地识别 + 规则读题，远不到两轮
        rule.dump("ds-04-timeout")
    }

    @Test
    fun wrongShapesSayTheFormatIsWrong() {
        val replies =
            listOf(
                Answer(200, "<html>502 Bad Gateway</html>"),
                Answer(200, """{"choices":[]}"""),
                ok("抱歉，图片看不清。"),
                ok("""{"kind":"limit"}"""),
            )
        for (r in replies) {
            fake.reply = { r }
            photo()
            fellBack("回来的内容格式不对")
        }
        rule.dump("ds-05-bad-format")
    }

    @Test
    fun copiedTheQuestionButBrokeTheStructure() {
        // 题面抄对了、结构不合格：不退本地识别，拿抄下来的题面按规则读
        fake.reply = { ok("""{"text":"求极限 lim(x→0+) 2|x|/x","kind":"limit"}""") }
        photo()
        settled()
        assertNull(s.notice)
        assertEquals(Screen.CHECK, s.screen)
        assertEquals("求极限 lim(x→0+) 2|x|/x", s.draft)
        assertTrue(s.parsed!!.ok)
    }

    @Test
    fun errorCodesInPlainWords() {
        val cases =
            listOf(
                401 to "钥匙不对或没有权限",
                402 to "账户余额不够",
                429 to "请求太频繁或额度用完了",
                503 to "对方服务器出错了",
            )
        for ((code, why) in cases) {
            fake.reply = { Answer(code, """{"error":{"message":"x","type":"x"}}""") }
            photo()
            fellBack(why)
            if (code == 401) rule.dump("ds-06-wrong-key")
        }
    }

    /** 真接口万一不认「看图 + JSON 模式」回 400：自动去掉 JSON 模式再问一次，回复带代码块也照样读出来。 */
    @Test
    fun jsonModeRefusedRetriesAsPlainText() {
        fake.reply = { r ->
            if (r.body.contains("response_format")) {
                Answer(400, """{"error":{"message":"response_format with image is not supported","type":"invalid_request_error"}}""")
            } else {
                ok("好的：\n```json\n$SEEN\n```")
            }
        }
        photo()
        settled()
        assertNull(s.notice)
        assertEquals("llm", s.parsed?.source)
        assertEquals("求极限 lim(x→0+) 2|x|/x", s.draft)
        assertEquals(2, fake.requests.size)
        assertTrue(fake.requests[0].body.contains("response_format"))
        assertTrue(!fake.requests[1].body.contains("response_format") && fake.requests[1].body.contains("data:image/jpeg;base64,"))
        rule.dump("ds-09-json-mode-400")
    }

    /** 去掉 JSON 模式还是 400：只重试一次，退回本地识别，说人话。 */
    @Test
    fun badRequestTwiceFallsBackOnce() {
        fake.reply = { Answer(400, """{"error":{"message":"x","type":"x"}}""") }
        photo()
        fellBack("请求格式对方不认，可能这个模型不支持看图")
        assertEquals(2, fake.requests.size)
    }

    @Test
    fun noKeySaysSoAndNeverCalls() {
        settings.llmKey = ""
        photo()
        settled()
        assertEquals(NO_KEY, s.notice)
        assertTrue(fake.requests.isEmpty())
        rule.dump("ds-07-no-key")
    }

    @Test
    fun cannotConnect() {
        val closed = ServerSocket(0, 1, LOCAL).use { it.localPort } // 关掉的端口：连接被拒
        for (base in listOf("http://127.0.0.1:$closed", "https://no-such-host.invalid")) {
            settings.llmBase = base
            photo()
            fellBack("连不上，检查网络和接口地址")
        }
        rule.dump("ds-08-offline")
    }

    companion object {
        private const val LIMIT = 120_000L

        @JvmStatic
        @BeforeClass
        fun quiet() = allowNotifications()

        private const val SEEN =
            """{"text":"求极限 lim(x→0+) 2|x|/x","kind":"limit","expr":"2*Abs(x)/x","var":"x","ask":"value","rhs":[],""" +
                """"premises":[{"type":"point","value":"0","name":""},{"type":"side","value":"+","name":""}],""" +
                """"steps":["x>0 时 |x|=x，原式 = 2"],"claim":"2","load_bearing":1}"""

        /** 200，回包形状和 DeepSeek 一样，content 由参数给。 */
        fun ok(content: String) =
            Answer(
                200,
                buildJsonObject {
                    put("id", "fake")
                    put(
                        "choices",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    putJsonObject("message") {
                                        put("role", "assistant")
                                        put("content", content)
                                    }
                                },
                            )
                        },
                    )
                }.toString(),
            )
    }
}

class Answer(
    val code: Int,
    val body: String,
)

class Request(
    val auth: String?,
    val body: String,
)

/** 安卓上 getLoopbackAddress() 是 IPv6 的 ::1，App 连的是 127.0.0.1，所以写明。 */
private val LOCAL = InetAddress.getByName("127.0.0.1")

/** 本机上的假 DeepSeek：只认 POST /chat/completions，按 reply 回。一个连接一个线程，慢回包不挡别的请求。 */
class FakeDeepSeek : AutoCloseable {
    private val socket = ServerSocket(0, 8, LOCAL)
    val base = "http://127.0.0.1:${socket.localPort}"
    val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())

    @Volatile var reply: (Request) -> Answer = { Answer(500, "") }

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val c = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { c.use { serve(it) } } }
            }
        }
    }

    private fun serve(c: Socket) {
        val input = c.getInputStream().buffered()
        val head = generateSequence { readLine(input) }.takeWhile { it.isNotEmpty() }.toList()
        val header = head.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = ByteArray(header["content-length"]?.toInt() ?: 0).also(DataInputStream(input)::readFully)
        val r = Request(header["authorization"], String(body)).also(requests::add)
        val a = reply(r)
        val bytes = a.body.toByteArray()
        c.getOutputStream().apply {
            val head = "HTTP/1.1 ${a.code} X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close"
            write("$head\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return line.toString().ifEmpty { null }
            if (b == '\n'.code) return line.toString().trimEnd('\r')
            line.append(b.toChar())
        }
    }

    override fun close() = socket.close()
}
