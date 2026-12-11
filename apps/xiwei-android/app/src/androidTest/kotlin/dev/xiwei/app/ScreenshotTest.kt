package dev.xiwei.app

import android.Manifest
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.xiwei.app.engine.Sense
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * 每一屏走一遍真实流程（手机内置引擎、真账本），画面截下来转成 JPEG，按块打进日志（XIWEI_DUMP 的 SHOT 行），
 * 云端任务日志里拼回图片，逐屏对照 UI 设计规范。不做像素比对，只断言流程走得到那一屏。
 *
 * 用到的真实例子：lim(x→0+) 2|x|/x（截图读题带两处可疑字）、∫ 从 -1 到 1 的 1/x（发散，引擎拒绝出题）、
 * 规则「奇函数 ⇒ 积分为 0」（先出反例，补上对称区间后回归）、组号置换审计（样本级切分报泄漏、按组切分通过、组内标签不一致拒跑）。
 */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val vm get() = rule.activity.vm
    private val s get() = vm.state.value

    companion object {
        private const val LIMIT = 180_000L

        @JvmStatic
        @BeforeClass
        fun quiet() {
            // 通知权限弹窗会盖住画面
            if (Build.VERSION.SDK_INT >= 33) {
                val i = InstrumentationRegistry.getInstrumentation()
                i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun act(block: SessionViewModel.() -> Unit) = rule.runOnUiThread { vm.block() }

    private fun until(cond: (UiState) -> Boolean) {
        rule.waitUntil(LIMIT) { cond(s) && s.busy == null }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        Thread.sleep(700) // 阻尼过渡走完
        val bmp = rule.onRoot().captureToImage().asAndroidBitmap()
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        val parts = b64.chunked(3000)
        parts.forEachIndexed { i, p ->
            Log.i("XIWEI_DUMP", "SHOT\t$name\t$i\t${parts.size}\t$p")
            Thread.sleep(5) // 一口气写太快，logcat 读的那头会丢行
        }
    }

    private fun scrolled(name: String) {
        rule.onRoot().performTouchInput { swipeUp() }
        shot(name)
    }

    private fun tap(text: String) = rule.onNode(hasText(text)).performClick()

    @Test
    fun everyScreen() {
        // ① 截图读题：两处没把握的字带虚下划线；点其中一处，行内弹出候选
        act {
            importPhoto {
                Reading("求极限 lim(x→0t) 21x1/x", listOf("求极限 lim(x→0t) 2|x|/x"), Shot.draw("求极限 lim(x→0+) 2|x|/x"))
            }
        }
        until { it.screen == Screen.CHECK && it.parsed != null }
        shot("02-check")
        val whys = s.doubts.map { it.why }
        for (k in 1..19) {
            if (whys.any { rule.onAllNodes(hasText(it)).fetchSemanticsNodes().isNotEmpty() }) break
            rule.onAllNodes(hasText("lim", substring = true))[0].performTouchInput { click(percentOffset(k / 20f, 0.5f)) }
            rule.waitForIdle()
        }
        shot("03-check-candidates")

        // ② 先用干净题面：选正确写法，确认，进步骤 1
        act { s.doubts.forEach { d -> resolve(d, d.options.first()) } }
        until { it.parsed?.ok == true }
        act { confirm() }
        until { it.screen == Screen.PREMISE }
        shot("04-premise")
        rule.waitUntil(LIMIT) { s.senses.isNotEmpty() }
        val distractor: Sense? = s.senses.firstOrNull { !it.wall } ?: s.senses.firstOrNull()
        distractor?.let { d ->
            val ids = s.parsed!!.segments.mapNotNull { it.getOrNull(1) }.map { it.split(" ") }.first { d.id in it }
            act { pick(ids) }
        }
        shot("05-premise-distractor")

        // ③ 步骤 2：作答前、作答中、揭示
        act { verify() }
        until { it.screen == Screen.VARIANT && it.round?.variant != null }
        shot("06-variant")
        tap("结论改变")
        rule.onNode(hasSetTextAction()).performTextInput(s.round!!.variant!!.answer.text)
        shot("07-variant-answer")
        tap("提交核验")
        until { it.graded != null }
        shot("08-reveal")
        scrolled("08-reveal-2")

        // ④ 带参照：下一道变式里看一级提示
        act { nextVariant() }
        until { it.screen != Screen.VARIANT || (it.round?.variant != null && it.graded == null) }
        if (s.screen == Screen.VARIANT) {
            act { hint() }
            shot("09-variant-hint")
        }

        // ⑤ 引擎拒绝：∫ 从 -1 到 1 的 1/x 发散，四道门控出不了题
        act { importText("计算 ∫_{-1}^{1} 1/x dx") }
        until { it.parsed != null }
        act { confirm() }
        until { it.screen == Screen.PREMISE }
        act { verify() }
        until { it.screen == Screen.VARIANT }
        shot("10-engine-refusal")

        // ⑥ 低置信度：读不出结构，不硬出题
        act { importText("这题我看不清：设 f 在 [a 上 ∑ 什么的") }
        until { it.parsed != null }
        shot("11-low-confidence")

        // ⑦ 规则与反例：先少一个条件出反例，补上后回归
        act { openRules() }
        until { it.screen == Screen.RULE }
        act { editRule(RuleForm(words = "奇函数的积分等于 0", conditions = setOf("odd"), claim = "zero")) }
        act { checkRule() }
        until { it.checked != null }
        shot("12-rule-counterexample")
        scrolled("12-rule-counterexample-2")
        act { editRule(s.rule.copy(conditions = setOf("odd", "sym"))) }
        act { checkRule() }
        until { it.checked != null }
        shot("13-rule-fixed")
        scrolled("13-rule-fixed-2")

        // ⑧ 平行零世界：样本级切分报泄漏，按组切分通过，组内标签不一致按设计拒跑
        act { go(Screen.ZERO) }
        act { editZero(ZeroForm(split = "sample")) }
        act { runZero() }
        until { it.audit != null }
        shot("14-zero-leak")
        scrolled("14-zero-leak-2")
        act { editZero(ZeroForm(split = "group", data = "demo-signal")) }
        act { runZero() }
        until { it.audit != null }
        scrolled("15-zero-pass")
        act { loadCsv("mixed.csv", "f1,label,subject\n1,a,s1\n2,b,s1\n3,a,s2\n4,b,s3\n5,a,s4\n6,b,s5") }
        act { runZero() }
        until { it.audit != null }
        scrolled("16-zero-refused")

        // ⑨ 工作台、本地数据（删一道题后的撤销条）、新建、设置
        act { go(Screen.HOME) }
        until { it.screen == Screen.HOME }
        shot("01-home")
        scrolled("01-home-2")
        act { go(Screen.DATA) }
        until { it.screen == Screen.DATA }
        vm.home.value.questions
            .firstOrNull()
            ?.let { q -> act { remove(q) } }
        rule.waitUntil(LIMIT) { s.removed != null }
        shot("17-data-undo")
        act { undoRemove() }
        act { compose() }
        act { edit("求极限 lim(x→0+) 2|x|/x") }
        shot("18-input")
        act { go(Screen.SETTINGS) }
        shot("19-settings")
    }
}
