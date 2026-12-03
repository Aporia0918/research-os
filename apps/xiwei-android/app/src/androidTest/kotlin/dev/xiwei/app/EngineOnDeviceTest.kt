package dev.xiwei.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.Generated
import dev.xiwei.app.engine.Graded
import dev.xiwei.app.engine.LocalEngine
import dev.xiwei.app.engine.Parsed
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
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
            val engine = LocalEngine()
            val t0 = System.nanoTime()
            engine.warmUp()
            val coldStart = (System.nanoTime() - t0) / 1e9
            val items =
                InstrumentationRegistry
                    .getInstrumentation()
                    .context.assets
                    .open("frozen-46.jsonl")
                    .bufferedReader()
                    .readLines()
                    .filter { it.isNotBlank() }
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
                "题 ${items.size}，读出 $read，出变式 $made，判分成功 $graded，原题答案被判为漏看/待复核 $blindSpot；" +
                    "冷启动 %.2fs，中位 %.2fs，P95 %.2fs，最长 %.2fs".format(
                        coldStart,
                        times[times.size / 2],
                        times[minOf(times.size - 1, (0.95 * times.size).toInt())],
                        times.last(),
                    )
            Log.i("XIWEI_EVAL", report)
            assertEquals(items.size, read)
            assertEquals(made, graded)
            assertTrue("变式太少：$report", made >= items.size * 9 / 10)
        }
}
