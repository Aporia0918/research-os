package dev.xiwei.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.LocalEngine
import dev.xiwei.app.engine.Parsed
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 截图读题在手机上真跑：把冻结题集的题面画成截图，走 App 自己的识别（Photo：原图一遍、预处理后再一遍）和读题，
 * 看读出来的题和直接读原文是不是同一道。读错时有没有标「需核对」单独数：悄悄读错才是最要紧的指标。
 * 这是机器渲染的截图，不是学生拍的真实照片。
 */
@RunWith(AndroidJUnit4::class)
class PhotoOnDeviceTest {
    private val engine = LocalEngine()

    @Test
    fun screenshotsOfFrozenSet() =
        runBlocking {
            val r = screenshots("frozen-46.jsonl", Style.PLAIN)
            assertTrue(r.report, r.right >= r.items / 3)
        }

    /** 留出集的截图：三种样式都测，只照实记录，不做断言。题多、要跑很久，只在点名跑这个类时才跑。 */
    @Test
    fun screenshotsOfHeldOutSets() =
        runBlocking {
            val args = InstrumentationRegistry.getArguments()
            assumeTrue("只在点名跑这个类时才跑", args.getString("class").orEmpty().contains("PhotoOnDeviceTest"))
            for (set in args.getString("sets")?.split(",") ?: HELD_OUT) {
                Style.entries.forEach { screenshots(set, it) }
            }
        }

    private class ShotRun(
        val items: Int,
        val right: Int,
        val report: String,
    )

    private suspend fun read(
        text: String,
        shot: Reading? = null,
    ) = EngineJson.decodeFromJsonElement(
        Parsed.serializer(),
        engine.call(
            "read",
            buildJsonObject {
                put("text", text)
                put("ocr", shot != null)
                if (shot != null) {
                    put("alts", JsonArray(shot.alts.map(::JsonPrimitive)))
                    put("low", JsonArray(shot.low.map(::JsonPrimitive)))
                }
            },
        ),
    )

    /**
     * 每道题归一类：读对且没标（right）、读对但标了要核对（误报）、读错但标了、读不出交给学生改、读错又没标（悄悄读错）。
     * 原文规则读题都读不出的题不算进分母（截图读对无从比较）。
     */
    private suspend fun screenshots(
        name: String,
        style: Style,
    ): ShotRun {
        val items = assetLines(name).map { EngineJson.parseToJsonElement(it).jsonObject["text"]!!.jsonPrimitive.content }
        val count = mutableMapOf<String, Int>()
        val times = mutableListOf<Double>()
        for (text in items) {
            val truth = read(text).takeIf { it.ok }?.problem ?: continue
            val start = System.nanoTime()
            val shot = Photo.read(Shot.draw(text, style))
            times += (System.nanoTime() - start) / 1e9
            val c = read(shot.text, shot)
            val right = c.ok && c.problem == truth
            val kind =
                when {
                    right && c.check.isEmpty() -> "读对"
                    right -> "读对但标了核对"
                    !c.ok -> "读不出交给学生改"
                    c.check.isNotEmpty() -> "读错但标了核对"
                    else -> "悄悄读错"
                }
            count[kind] = (count[kind] ?: 0) + 1
            if (!right || c.check.isNotEmpty()) {
                Log.i("XIWEI_EVAL", "$name ${style.name} $kind：$text → ${shot.text.replace("\n", "⏎")} ｜ ${c.check.joinToString("；")}")
            }
        }
        times.sort()
        val n = count.values.sum()
        val right = (count["读对"] ?: 0) + (count["读对但标了核对"] ?: 0)
        val report =
            "$name 截图读题（${style.name}）：原文能读的 $n 道，" +
                listOf("读对", "读对但标了核对", "读错但标了核对", "读不出交给学生改", "悄悄读错").joinToString("，") { "$it ${count[it] ?: 0}" } +
                "；识别两遍耗时中位 %.2fs，最长 %.2fs".format(times[times.size / 2], times.last())
        Log.i("XIWEI_EVAL", report)
        return ShotRun(n, right, report)
    }
}
