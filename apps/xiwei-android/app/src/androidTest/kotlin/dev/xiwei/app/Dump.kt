package dev.xiwei.app

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream

/** 画面截下来转成 JPEG，按块打进日志（XIWEI_DUMP 的 SHOT 行），云端任务日志里拼回图片。 */
fun ComposeTestRule.dump(name: String) {
    waitForIdle()
    Thread.sleep(700) // 阻尼过渡走完
    val bmp = onRoot().captureToImage().asAndroidBitmap()
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
    val parts = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP).chunked(3000)
    parts.forEachIndexed { i, p ->
        Log.i("XIWEI_DUMP", "SHOT\t$name\t$i\t${parts.size}\t$p")
        Thread.sleep(5) // 一口气写太快，logcat 读的那头会丢行
    }
}

/** 通知权限弹窗会盖住画面（App 退到后台，测试就找不到界面了）：测试开始前先给上。 */
fun allowNotifications() {
    if (Build.VERSION.SDK_INT < 33) return
    val i = InstrumentationRegistry.getInstrumentation()
    i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, Manifest.permission.POST_NOTIFICATIONS)
}
