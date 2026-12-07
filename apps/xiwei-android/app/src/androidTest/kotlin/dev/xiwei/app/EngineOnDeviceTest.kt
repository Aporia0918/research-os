package dev.xiwei.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.EngineService
import dev.xiwei.app.engine.Generated
import dev.xiwei.app.engine.Graded
import dev.xiwei.app.engine.NullAudit
import dev.xiwei.app.engine.Parsed
import dev.xiwei.app.engine.RuleCheck
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 在安卓里真跑一遍冻结题集，走的是 App 自己的路径（LocalEngine → Chaquopy → xiwei.api）：
 * 读题 → 出变式 → 拿原题答案当「漏看了改动」的学生答案去判分。耗时只算读题加出变式，即学生点下去到看到变式的等待。
 */
@RunWith(AndroidJUnit4::class)
class EngineOnDeviceTest {
    @Test
    fun frozenSetRunsOnDevice() =
        runBlocking {
            val r = runSet("frozen-46.jsonl")
            assertEquals(r.size, r.read)
            assertEquals(r.made, r.graded)
            assertTrue("变式太少：${r.report}", r.made >= r.size * 9 / 10)
        }

    /** 留出集：从公开教材新找的题，引擎写完以后才收进来，读不出的就照实记，不做断言。 */
    @Test
    fun heldOutSetRunsOnDevice() =
        runBlocking {
            HELD_OUT.forEach { runSet(it) }
        }

    private class SetRun(
        val size: Int,
        val read: Int,
        val made: Int,
        val graded: Int,
        val report: String,
    )

    private suspend fun runSet(name: String): SetRun {
        val engine = localEngine()
        val t0 = System.nanoTime()
        engine.warmUp()
        val coldStart = (System.nanoTime() - t0) / 1e9
        val items = assetLines(name)
        val times = mutableListOf<Double>()
        var read = 0
        var made = 0
        var graded = 0
        var blindSpot = 0
        for (line in items) {
            val text = EngineJson.parseToJsonElement(line).jsonObject["text"]!!.jsonPrimitive.content
            val start = System.nanoTime()
            val raw = engine.call("read", buildJsonObject { put("text", text) })
            val parsed = EngineJson.decodeFromJsonElement(Parsed.serializer(), raw)
            if (!parsed.ok) continue
            read++
            val args =
                buildJsonObject {
                    put("problem", parsed.problem)
                    putJsonObject("mastery") {}
                    putJsonArray("methods") {}
                    putJsonArray("exclude") {}
                    put("asked", 0)
                }
            val g = EngineJson.decodeFromJsonElement(Generated.serializer(), engine.call("generate", args))
            times += (System.nanoTime() - start) / 1e9
            val v = g.variant ?: continue
            made++
            val grade =
                buildJsonObject {
                    put("original", g.original!!.problem)
                    put("variant", v.problem)
                    put("answer", g.original!!.answer.text)
                    putJsonObject("mastery") {}
                    put("choices", 0)
                }
            val r = EngineJson.decodeFromJsonElement(Graded.serializer(), engine.call("grade", grade))
            if (r.ok) graded++
            if (r.verdict == "missed" || r.verdict == "review") blindSpot++
        }
        times.sort()
        val report =
            "$name：题 ${items.size}，读出 $read，出变式 $made，判分成功 $graded，原题答案被判为漏看/待复核 $blindSpot；" +
                "冷启动 %.2fs，中位 %.2fs，P95 %.2fs，最长 %.2fs".format(
                    coldStart,
                    times[times.size / 2],
                    times[minOf(times.size - 1, (0.95 * times.size).toInt())],
                    times.last(),
                )
        Log.i("XIWEI_EVAL", report)
        return SetRun(items.size, read, made, graded, report)
    }

    /** 卡在 C 层的计算（3 的一亿次方，要算一分多钟）：到时限就结束引擎进程，下一道题换个新进程照常算。 */
    @Test
    fun stuckCallIsStoppedAndTheEngineComesBack() =
        runBlocking<Unit> {
            val engine = localEngine(limitMs = 3_000)
            engine.warmUp()
            val t0 = System.nanoTime()
            val stuck = engine.call(EngineService.STALL, buildJsonObject {})
            val waited = (System.nanoTime() - t0) / 1e9
            assertEquals(JsonPrimitive(false), stuck["ok"])
            assertTrue("等了 $waited 秒", waited < 10)
            val after = engine.call("read", buildJsonObject { put("text", "求极限 lim(x→0) sin(x)/x") })
            assertEquals("换新进程后读题：$after", JsonPrimitive(true), after["ok"])
            Log.i("XIWEI_EVAL", "卡住的调用 %.1f 秒后结束，引擎换了新进程接着算".format(waited))
        }

    /** 同答异理：∫ 从 −π 到 π 的 sin x，下限改成 −3π，答案还是 0，但「区间对称」不成立了。光答数不算对，点中失效那一步才算。 */
    @Test
    fun sameAnswerNeedsTheBrokenStep() =
        runBlocking {
            val engine = localEngine()
            val p =
                EngineJson.decodeFromJsonElement(
                    Parsed.serializer(),
                    engine.call(
                        "read",
                        buildJsonObject {
                            put("text", "∫ 从 -π 到 π，被积函数 sin(x) dx")
                        },
                    ),
                )
            val q = JsonObject(p.problem + ("slots" to rewrite(p.problem, "c1", "-3*pi")))

            suspend fun grade(reason: String?) =
                EngineJson.decodeFromJsonElement(
                    Graded.serializer(),
                    engine.call(
                        "grade",
                        buildJsonObject {
                            put("original", p.problem)
                            put("variant", q)
                            put("predict", "same")
                            reason?.let { put("reason", it) }
                        },
                    ),
                )
            assertEquals("reason", grade(null).verdict)
            assertTrue(grade("sym").correct)
        }

    /** 规则与反例在手机上跑：「奇函数且区间对称 ⇒ 积分为 0」的最短反例是 1/x 在 [−1, 1]，补上可积后范围内查完没有反例。 */
    @Test
    fun ruleSearchRunsOnDevice() =
        runBlocking {
            val engine = localEngine()

            suspend fun check(vararg conditions: String) =
                EngineJson.decodeFromJsonElement(
                    RuleCheck.serializer(),
                    engine.call(
                        "rule",
                        buildJsonObject {
                            putJsonObject("rule") {
                                putJsonArray("if") { conditions.forEach { add(it) } }
                                put("then", "zero")
                                put("iff", false)
                            }
                        },
                    ),
                )
            val t0 = System.nanoTime()
            val broken = check("odd", "sym")
            val t1 = System.nanoTime()
            val fixed = check("odd", "sym", "integrable")
            val t2 = System.nanoTime()
            Log.i(
                "XIWEI_EVAL",
                "规则反例：${broken.counterexample?.text}，%.2fs；修复后查了 ${fixed.searched} 个，查完=${fixed.complete}，%.2fs"
                    .format((t1 - t0) / 1e9, (t2 - t1) / 1e9),
            )
            assertEquals("1/x", broken.counterexample?.f)
            assertEquals(null, fixed.counterexample)
        }

    /** 零世界在手机上跑：内置脑电式数据没有真实效应。按样本切分、切分前挑特征都该报泄漏，按被试切分且折内挑特征不该报。 */
    @Test
    fun zeroWorldOnDevice() =
        runBlocking {
            val engine = localEngine()

            suspend fun audit(
                split: String,
                model: String,
                select: String,
            ): NullAudit {
                val t0 = System.nanoTime()
                val args =
                    buildJsonObject {
                        put("split", split)
                        put("model", model)
                        put("select", select)
                    }
                val a = EngineJson.decodeFromJsonElement(NullAudit.serializer(), engine.call("null", args))
                Log.i(
                    "XIWEI_EVAL",
                    "零世界 $split/$model/$select：真实 AUC %.2f、零世界均值 %.2f → ${a.verdict}，%.2fs"
                        .format(a.real, a.nullMean, (System.nanoTime() - t0) / 1e9),
                )
                return a
            }
            assertEquals("leak", audit("sample", "knn", "none").verdict)
            assertTrue(audit("group", "knn", "none").verdict != "leak")
            assertEquals("leak", audit("group", "centroid", "all").verdict)
            assertTrue(audit("group", "centroid", "fold").verdict != "leak")
        }

    /** 程序线：AI 给的循环代码读成题，引擎改循环边界出变式，答案由沙箱实际运行得到。 */
    @Test
    fun codeLineOnDevice() =
        runBlocking {
            val engine = localEngine()
            val text = "下面代码输出什么？\n```python\ns = 0\nfor i in range(1, 11):\n    s += i\nprint(s)\n```\n答案是 55"
            val parsed = EngineJson.decodeFromJsonElement(Parsed.serializer(), engine.call("read", buildJsonObject { put("text", text) }))
            assertTrue(parsed.error ?: "", parsed.ok)
            val args =
                buildJsonObject {
                    put("problem", parsed.problem)
                    putJsonObject("mastery") {}
                    putJsonArray("methods") {}
                    putJsonArray("exclude") {}
                    put("asked", 0)
                }
            val g = EngineJson.decodeFromJsonElement(Generated.serializer(), engine.call("generate", args))
            Log.i("XIWEI_EVAL", "程序线：原题答案 ${g.original?.answer?.text}，变式答案 ${g.variant?.answer?.text}")
            assertEquals("55", g.original?.answer?.text)
            assertTrue(g.variant != null)
        }

    /** 把题目 JSON 里编号为 id 的那一处改成 value（相当于引擎的 with_value）。 */
    private fun rewrite(
        problem: JsonObject,
        id: String,
        value: String,
    ) = JsonArray(
        problem["slots"]!!.jsonArray.map { s ->
            if (s.jsonObject["id"]!!.jsonPrimitive.content == id) JsonObject(s.jsonObject + ("value" to JsonPrimitive(value))) else s
        },
    )
}
