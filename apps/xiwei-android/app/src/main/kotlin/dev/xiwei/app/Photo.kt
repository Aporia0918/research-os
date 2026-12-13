package dev.xiwei.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 手机本地识别一张图的结果。text 是原图的读数；alts 是同一张图预处理后再读的结果，几次读得不一样就说明有字没认准。
 * 两样一起交给引擎去纠偏、比对、标「需核对」。（ML Kit 中文模型逐字给的置信度在对的字上也常只有 0.2，不用。）
 */
data class Reading(
    val text: String,
    val alts: List<String> = emptyList(),
)

/**
 * 截图或照片。填了大模型钥匙时整张图交给大模型读（jpeg）；没钥匙或没读成，用打包在 App 里的 ML Kit 中文模型
 * 离线识别文字（read），纠偏交给引擎。
 */
object Photo {
    suspend fun load(
        context: Context,
        uri: Uri,
    ): Bitmap = withContext(Dispatchers.IO) { decode(context, uri) }

    suspend fun read(bitmap: Bitmap): Reading {
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        return try {
            val main = recognize(recognizer, bitmap)
            val alts = PASSES.map { layout(recognize(recognizer, it(bitmap))) }
            Reading(layout(main), alts)
        } finally {
            recognizer.close()
        }
    }

    /** 核对题面时折叠显示的原图（宽 480 像素），对照用；不存盘。 */
    fun thumb(b: Bitmap): Bitmap = fit(b, 480, b.width)

    /** 发给大模型的图：长边 1600 像素以内的 JPEG，base64。对方本来就会缩到约 1300×1300，再大只是多传。 */
    fun jpeg(b: Bitmap): String {
        val out = ByteArrayOutputStream()
        fit(b, 1600, maxOf(b.width, b.height)).compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** 把 side 这条边缩到 max 以内，等比例；本来就够小就原样返回。 */
    private fun fit(
        b: Bitmap,
        max: Int,
        side: Int,
    ): Bitmap {
        if (side <= max) return b
        val k = max.toFloat() / side
        return Bitmap.createScaledBitmap(b, (b.width * k).toInt().coerceAtLeast(1), (b.height * k).toInt().coerceAtLeast(1), true)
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

    /** 长边超过这个就按 2 的倍数缩小再解码：识别够用，一亿像素的照片原样解码要四百多兆内存，会闪退。 */
    private const val MAX_SIDE = 3000

    /** 读图并按 EXIF 转正（手机拍的照片常常是横着存的）。 */
    private fun decode(
        context: Context,
        uri: Uri,
    ): Bitmap {
        fun open() = context.contentResolver.openInputStream(uri) ?: error("这张图打不开")
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, size) }
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / sample > MAX_SIDE) sample *= 2
        val bmp =
            open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
                ?: error("这张图打不开")
        val degrees =
            runCatching {
                open().use {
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
