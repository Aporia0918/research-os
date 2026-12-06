package dev.xiwei.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.xiwei.app.engine.EngineJson
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 只采数据、不断言：把题面按三种截图样式画出来，再按几种预处理交给 ML Kit，
 * 每次识别的原始文字和逐字置信度打进日志（XIWEI_DUMP），给电脑上调纠偏规则用。
 */
@RunWith(AndroidJUnit4::class)
class OcrDumpTest {
    @Test
    fun dump() =
        runBlocking {
            val args = InstrumentationRegistry.getArguments()
            assumeTrue("只在点名跑这个类时才采数据", args.getString("class").orEmpty().contains("OcrDumpTest"))
            val chinese = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            var n = 0
            val sets = args.getString("sets")?.split(",") ?: DUMP_SETS
            for (set in sets) {
                assetLines(set).forEachIndexed { i, line ->
                    val text = EngineJson.parseToJsonElement(line).jsonObject["text"]!!.jsonPrimitive.content
                    for (style in Style.entries) {
                        val shot = Shot.draw(text, style)
                        val big = Shot.scale(shot)
                        val passes =
                            mutableListOf(
                                Triple("x1", chinese, shot),
                                Triple("x2bin", chinese, Shot.binarize(big)),
                            )
                        if (style == Style.PLAIN) {
                            passes += Triple("x2", chinese, big)
                            passes += Triple("latin", latin, big)
                        }
                        for ((pass, recognizer, image) in passes) {
                            val seen = recognize(recognizer, image)
                            val out =
                                buildJsonObject {
                                    put("n", n++)
                                    put("set", set)
                                    put("i", i)
                                    put("style", style.name)
                                    put("pass", pass)
                                    put("text", seen.text)
                                    put(
                                        "low",
                                        buildJsonArray {
                                            seen.textBlocks
                                                .flatMap { it.lines }
                                                .flatMap { it.elements }
                                                .flatMap { it.symbols }
                                                .filter { it.confidence < 0.8f }
                                                .forEach { s ->
                                                    add(
                                                        buildJsonArray {
                                                            add(s.text)
                                                            add(s.confidence)
                                                        },
                                                    )
                                                }
                                        },
                                    )
                                }
                            Log.i("XIWEI_DUMP", out.toString())
                        }
                    }
                }
            }
            Log.i("XIWEI_DUMP", "{\"done\":$n}")
            chinese.close()
            latin.close()
        }

    private suspend fun recognize(
        r: TextRecognizer,
        bmp: Bitmap,
    ): Text =
        suspendCancellableCoroutine { c ->
            r
                .process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { c.resume(it) }
                .addOnFailureListener { c.resumeWithException(it) }
        }
}

val DUMP_SETS = listOf("frozen-46.jsonl", *HELD_OUT.toTypedArray())

/** 截图样式：默认白底黑体、ChatGPT 网页那样的浅灰底衬线、深色模式。 */
enum class Style(
    val bg: Int,
    val fg: Int,
    val size: Float,
    val face: Typeface,
) {
    PLAIN(Color.WHITE, Color.BLACK, 44f, Typeface.DEFAULT),
    SERIF(Color.rgb(247, 247, 248), Color.rgb(32, 33, 35), 40f, Typeface.SERIF),
    DARK(Color.rgb(33, 33, 33), Color.rgb(236, 236, 236), 42f, Typeface.DEFAULT),
}

/** 测试里画截图、做预处理（App 里的预处理在 Photo 里，这里的只用于采数据）。 */
object Shot {
    fun draw(
        text: String,
        style: Style = Style.PLAIN,
    ): Bitmap {
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = style.size
                color = style.fg
                typeface = style.face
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
        val step = style.size * 1.45f
        val bitmap = Bitmap.createBitmap(width, (96 + lines.size * step).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(style.bg)
        lines.forEachIndexed { i, line -> canvas.drawText(line, 48f, 48f + style.size + i * step, paint) }
        return bitmap
    }

    fun scale(b: Bitmap) = Bitmap.createScaledBitmap(b, b.width * 2, b.height * 2, true)

    /** 转灰度、深底自动反相、二值化成白底黑字。 */
    fun binarize(b: Bitmap): Bitmap {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val lum = IntArray(px.size) { (Color.red(px[it]) * 299 + Color.green(px[it]) * 587 + Color.blue(px[it]) * 114) / 1000 }
        val dark = lum.average() < 128
        for (k in px.indices) {
            val v = if (dark) 255 - lum[k] else lum[k]
            px[k] = if (v < 150) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(px, b.width, b.height, Bitmap.Config.ARGB_8888)
    }
}
