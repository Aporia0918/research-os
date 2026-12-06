package dev.xiwei.app

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 截图或照片 → 文字。ML Kit 的中文识别模型打包在 App 里，离线识别，图片不离开手机。纠偏交给引擎。 */
object Photo {
    suspend fun read(
        context: Context,
        uri: Uri,
    ): String = read(withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) })

    suspend fun read(image: InputImage): String {
        val recognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        return try {
            suspendCancellableCoroutine { c ->
                recognizer
                    .process(image)
                    .addOnSuccessListener { c.resume(it.text) }
                    .addOnFailureListener { c.resumeWithException(it) }
            }
        } finally {
            recognizer.close()
        }
    }
}
