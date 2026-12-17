package dev.xiwei.app

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 新加的两处交互在模拟器上走一遍（手机内置引擎、真账本，不连大模型）：
 * 「AI 解答体检」——贴进一份 x→∞ 时还用 sin x~x 的 AI 解答，第 1 步标 ×，并说它只在 x→0 时成立；
 * 「你来改一处」——学生把趋近点改回 x→0，先预测「会变」并写 1，求解器判定对了，并指出 AI 第 1 步的情况；
 * 再改一处预测错一次。预测只记进「判断对几次」，不算独立通过。
 */
@RunWith(AndroidJUnit4::class)
class ExploreFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val vm get() = rule.activity.vm
    private val s get() = vm.state.value

    private fun act(block: SessionViewModel.() -> Unit) = rule.runOnUiThread { vm.block() }

    private fun until(cond: (UiState) -> Boolean) {
        rule.waitUntil(LIMIT) { cond(s) && s.busy == null }
        rule.waitForIdle()
    }

    private fun tap(text: String) = rule.onNode(hasText(text)).performScrollTo().performClick()

    @Test
    fun checkupAndEditOnePlace() {
        act { importText(AI) }
        until { it.parsed?.ok == true }
        assertEquals(listOf("x/x", "1"), s.parsed!!.chain)
        rule.waitUntil(LIMIT) { s.checkup != null }
        val c = s.checkup!!
        assertEquals("premise", c.verdict)
        assertEquals(1, c.first)
        assertEquals(listOf("broken", "ok"), c.steps.map { it.status })
        assertTrue(c.why, c.why.contains("x→∞ 改成 x→0"))

        // 核验：步骤 1 的 AI 解析锁着；作答（跳过）后揭示页里展开体检
        act { confirm() }
        until { it.screen == Screen.PREMISE }
        act { verify() }
        until { it.screen == Screen.VARIANT }
        if (s.round?.variant != null) {
            act { skip() }
            until { it.graded != null }
            tap("AI 解答体检")
            rule.dump("ex-01-checkup-reveal")
        }

        // 你来改一处：趋近点 x→∞ 改成 x→0，预测会变、写 1
        act { openEdits() }
        until { it.screen == Screen.EDIT }
        rule.dump("ex-02-edit")
        tap("趋近点")
        tap("x→0")
        tap("会变")
        rule.dump("ex-03-edit-predict")
        act { whatIf("c1", s.edits!!.premises.first { it.id == "c1" }.options.first { it.text == "x→0" }, Guess.CHANGE, "1") }
        until { it.whatIf != null }
        val r = s.whatIf!!
        assertEquals("changed", r.verdict)
        assertEquals("1", r.after?.text)
        assertEquals(true, r.predicted)
        assertEquals(true, r.guessRight)
        assertTrue(r.ai!!.text, r.ai!!.text.isNotBlank())
        rule.dump("ex-04-edit-verdict")

        // 再改一处：改成右极限……这里换趋近点 x→-∞，预测「不变」（实际答案还是 0）
        act { clearWhatIf() }
        val other = s.edits!!.premises.first { it.id == "c1" }.options.first { it.text == "x→-∞" }
        act { whatIf("c1", other, Guess.CHANGE, "") }
        until { it.whatIf != null }
        assertEquals("same", s.whatIf!!.verdict)
        assertEquals(false, s.whatIf!!.predicted)
        rule.dump("ex-05-edit-wrong")

        // 账本：两次预测记进「判断对几次」（1/2），不算独立通过、不算未通过
        val app = rule.activity.application as XiweiApp
        val e = runBlocking { app.ledger.evidence.first() }.first { it.kc == s.parsed!!.premises.first { p -> p.id == "c1" }.kc }
        assertTrue("predictions=${e.predictions}", e.predictions >= 2)
        assertEquals(0, e.wrong)

        // 训练：从账本打开，步骤 1 的 AI 解析不锁，体检在里面
        val q = runBlocking { app.ledger.questions.first() }.first()
        act { open(q, Mode.TRAIN) }
        until { it.screen == Screen.PREMISE }
        rule.waitUntil(LIMIT) { s.checkup != null && s.traps != null }
        assertEquals(listOf(false), s.traps!!.items.map { it.ok }) // sin x 在 ∞ 处有界，不是 ∞/∞，洛必达用不了
        tap("原题与 AI 解析")
        rule.dump("ex-06-premise-train-checkup")
    }

    /** 临界变式：∫₁^∞ 1/xᵖ，p=2 收敛。参数扫完后候选里多出 p=1（临界），学生预测会变，判定后给出逐点算出的分段。 */
    @Test
    fun criticalValueJoinsEditOnePlace() {
        act { importText(P_INTEGRAL) }
        until { it.parsed?.ok == true }
        act { confirm() }
        until { it.screen == Screen.PREMISE }
        act { openEdits() }
        until { it.screen == Screen.EDIT }
        rule.waitUntil(LIMIT) { s.scanned }
        val row = s.edits!!.premises.first { r -> r.options.any { it.critical } }
        val crit = row.options.first { it.critical }
        assertEquals("p=1", crit.text)
        assertTrue(row.regions ?: "", row.regions!!.contains("发散"))
        tap(row.label)
        tap("p=1 · 临界")
        tap("会变")
        rule.dump("ex-07-critical-options")
        act { whatIf(row.id, crit, Guess.CHANGE, "") }
        until { it.whatIf != null }
        assertEquals("changed", s.whatIf!!.verdict)
        assertEquals(true, s.whatIf!!.predicted)
        rule.onNode(hasText("逐点算出的分段", substring = true)).performScrollTo()
        rule.dump("ex-08-critical-verdict")
    }

    /** 方法前提核查接在体检后面：(tan x − sin x)/x³ 的 AI 解答把加减里的项各自换成 x，主部抵消；洛必达前提满足。 */
    @Test
    fun methodPremisesFollowTheCheckup() {
        act { importText(CANCEL) }
        until { it.parsed?.ok == true }
        rule.waitUntil(LIMIT) { s.traps != null && s.checkup != null }
        val items = s.traps!!.items.associateBy { it.method }
        assertEquals(true, items["洛必达法则"]?.ok)
        assertEquals(false, items["等价无穷小替换"]?.ok)
        assertTrue(s.checkup!!.why, s.checkup!!.why.contains("主部抵消"))
        act { confirm() }
        until { it.screen == Screen.PREMISE }
        act { verify() }
        until { it.screen == Screen.VARIANT }
        val v = s.round?.variant ?: return
        assertTrue("变式上要说 AI 的哪一步不能照搬", v.ai?.text?.isNotBlank() == true)
        act { skip() }
        until { it.graded != null }
        tap("AI 解答体检")
        rule.onNode(hasText("等价无穷小替换：这题不能这样用")).performScrollTo()
        rule.dump("ex-09-traps-reveal")
    }

    /** 矩阵秩与可逆性算子在手机上：方程组改一个系数让系数矩阵变奇异，答案从唯一解变成无解或无穷多解。 */
    @Test
    fun matrixRankVariantOnDevice() {
        act { importText(SYSTEM) }
        until { it.parsed?.ok == true }
        act { confirm() }
        until { it.screen == Screen.PREMISE }
        act { verify() }
        until { it.screen == Screen.VARIANT }
        val v = s.round!!.variant!!
        assertEquals("矩阵秩", v.kc)
        assertTrue(v.answer.text, v.answer.text in setOf("无解", "无穷多解"))
        rule.dump("ex-10-matrix-variant")
    }

    companion object {
        private const val LIMIT = 180_000L

        private const val P_INTEGRAL = "设 p=2，∫ 从 1 到 ∞，被积函数 1/x^p dx"
        private const val CANCEL = "求极限 lim(x→0) (tan(x)-sin(x))/x^3。AI 解答：由等价无穷小 tan x ~ x、sin x ~ x，原式 = lim(x→0) (x-x)/x^3 = 0。"
        private const val SYSTEM = "解方程组 x+2y=3, 3x+4y=5"

        private const val AI = "求极限 lim(x→+∞) sin(x)/x。AI 解答：由等价无穷小 sin x ~ x，原式 = lim(x→+∞) x/x = 1。"

        @JvmStatic
        @BeforeClass
        fun quiet() = allowNotifications()
    }
}
