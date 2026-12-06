package dev.xiwei.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 一张截图的识别结果。text 是原图的读数；alts 是同一张图预处理后再读的结果，几次读得不一样就说明有字没认准；
 * low 是 ML Kit 自己都没把握的字符。三样一起交给引擎去纠偏、比对、标「需核对」。
 */
data class Reading(
    val text: String,
    val alts: List<String> = emptyList(),
    val low: List<String> = emptyList(),
)

/** 截图或照片 → 文字。ML Kit 的中文识别模型打包在 App 里，离线识别，图片不离开手机。纠偏交给引擎。 */
object Photo {
    suspend fun read(
        context: Context,
        uri: Uri,
    ): Reading = read(withContext(Dispatchers.IO) { load(context, uri) })

    suspend fun read(bitmap: Bitmap): Reading {
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        return try {
            val main = recognize(recognizer, bitmap)
            val alts = PASSES.map { layout(recognize(recognizer, it(bitmap))) }
            Reading(layout(main), alts, lowConfidence(main))
        } finally {
            recognizer.close()
        }
    }

    /** 原图之外再读的几遍：小图放大两倍后二值化（深色模式自动反相成白底黑字）；拍的大照片不放大，免得内存不够。 */
    private val PASSES: List<(Bitmap) -> Bitmap> = listOf { Prep.binarize(if (it.width < 1600) Prep.scale(it) else it) }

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

    /** 读图并按 EXIF 转正（手机拍的照片常常是横着存的）。 */
    private fun load(
        context: Context,
        uri: Uri,
    ): Bitmap {
        val resolver = context.contentResolver
        val bmp = resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: error("这张图打不开")
        val degrees =
            runCatching {
                resolver.openInputStream(uri)!!.use {
                    when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                }
            }.getOrDefault(0f)
        if (degrees == 0f) return bmp
        val turn = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, turn, true)
    }

    /** 置信度低于 0.8 的字符（ML Kit 逐字给的把握）。 */
    private fun lowConfidence(t: Text): List<String> =
        t.textBlocks
            .flatMap { it.lines }
            .flatMap { it.elements }
            .flatMap { it.symbols }
            .filter { it.confidence < 0.8f }
            .map { it.text }

    /**
     * 识别结果会丢掉行首空格，代码截图的缩进就没了。像代码（有以冒号结尾的行）时，按每行左边缘的位置分出几级缩进，
     * 每级补四个空格；不像代码就原样返回。
     */
    fun layout(t: Text): String {
        val lines = t.textBlocks.flatMap { it.lines }.filter { it.boundingBox != null }
        if (lines.none { it.text.trimEnd().endsWith(":") || it.text.trimEnd().endsWith("：") }) return t.text
        val height = lines.map { it.boundingBox!!.height() }.sorted()[lines.size / 2]
        val stops = mutableListOf<Int>()
        lines.map { it.boundingBox!!.left }.sorted().forEach { x -> if (stops.isEmpty() || x - stops.last() > height * 0.35f) stops += x }
        return lines.sortedBy { it.boundingBox!!.top }.joinToString("\n") { line ->
            val level = stops.indexOfLast { it <= line.boundingBox!!.left + height * 0.35f }.coerceAtLeast(0)
            "    ".repeat(level) + line.text
        }
    }
}

/** 识别前的图像预处理。 */
object Prep {
    fun scale(b: Bitmap): Bitmap = Bitmap.createScaledBitmap(b, b.width * 2, b.height * 2, true)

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
