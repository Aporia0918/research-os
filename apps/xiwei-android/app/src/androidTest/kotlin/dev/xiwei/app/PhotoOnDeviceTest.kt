package dev.xiwei.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.mlkit.vision.common.InputImage
import dev.xiwei.app.engine.EngineJson
import dev.xiwei.app.engine.LocalEngine
import dev.xiwei.app.engine.Parsed
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 截图读题在手机上真跑：把冻结题集的题面画成截图，交给 App 打包的 ML Kit 中文识别，
 * 再分别不纠偏、纠偏后读题，看读出来的题和直接读原文是不是同一道。这是机器渲染的截图，不是学生拍的真实照片。
 */
@RunWith(AndroidJUnit4::class)
class PhotoOnDeviceTest {
    @Test
    fun screenshotsOfFrozenSet() =
        runBlocking {
            val r = screenshots("frozen-46.jsonl")
            assertTrue(r.report, r.cleaned >= r.raw)
        }

    /** 留出集的截图：只照实记录，不做断言。原文规则读题读不出的题不算进分母（截图读对无从比较）。 */
    @Test
    fun screenshotsOfHeldOutSet() =
        runBlocking {
            HELD_OUT.forEach { screenshots(it) }
        }

    private class ShotRun(
        val raw: Int,
        val cleaned: Int,
        val report: String,
    )

    private suspend fun screenshots(name: String): ShotRun {
        val engine = LocalEngine()
        val items = assetLines(name).map { EngineJson.parseToJsonElement(it).jsonObject["text"]!!.jsonPrimitive.content }

        suspend fun read(
            text: String,
            ocr: Boolean,
        ) = EngineJson.decodeFromJsonElement(
            Parsed.serializer(),
            engine.call(
                "read",
                buildJsonObject {
                    put("text", text)
                    put("ocr", ocr)
                },
            ),
        )
        var readable = 0
        var exact = 0
        var raw = 0
        var cleaned = 0
        var fixed = 0
        val times = mutableListOf<Double>()
        for (text in items) {
            val truth = read(text, false).takeIf { it.ok }?.problem ?: continue
            readable++
            val start = System.nanoTime()
            val seen = Photo.read(InputImage.fromBitmap(screenshot(text), 0))
            times += (System.nanoTime() - start) / 1e9
            if (seen.replace("\n", " ").trim() == text) exact++
            if (read(seen, false).let { it.ok && it.problem == truth }) raw++
            val c = read(seen, true)
            if (c.ok && c.problem == truth) cleaned++
            if (c.fixes.isNotEmpty()) fixed++
            if (!(c.ok && c.problem == truth)) Log.i("XIWEI_EVAL", "$name 截图没读对：$text → ${seen.replace("\n", "⏎")}")
        }
        times.sort()
        val report =
            "$name 截图读题：题 ${items.size}，原文能读的 $readable，识别文字和原文一字不差 $exact，不纠偏读对 $raw，" +
                "纠偏后读对 $cleaned（有 $fixed 题做了纠偏）；识别耗时中位 %.2fs，最长 %.2fs".format(
                    times[times.size / 2],
                    times.last(),
                )
        Log.i("XIWEI_EVAL", report)
        return ShotRun(raw, cleaned, report)
    }

    /** 白底黑字、手机截图的宽度，长题自动折行，和从 AI 对话里截的图差不多。 */
    private fun screenshot(text: String): Bitmap {
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 44f
                color = Color.BLACK
            }
        val width = 1080
        val lines = mutableListOf<String>()
        text.split("\n").forEach { para ->
            var line = ""
            for (ch in para) {
                if (paint.measureText(line + ch) > width - 96) {
                    lines += line
                    line = ""
                }
                line += ch
            }
            lines += line
        }
        val bitmap = Bitmap.createBitmap(width, 96 + lines.size * 64, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        lines.forEachIndexed { i, line -> canvas.drawText(line, 48f, 90f + i * 64, paint) }
        return bitmap
    }
}
