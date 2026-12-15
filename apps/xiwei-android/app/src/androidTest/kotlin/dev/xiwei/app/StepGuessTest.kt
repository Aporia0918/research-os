package dev.xiwei.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.xiwei.app.engine.StepGuess
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 体检小模型在手机上和在云端 Python 里是同一个答案：分字、补位、读输出哪一处对不上，这几条就会变。
 * 期望值是 small-model/模型v2 的 checkup.tflite 在云端跑出来的（只挑了离 0.5 远的，不会因浮点误差翻）。
 */
@RunWith(AndroidJUnit4::class)
class StepGuessTest {
    private val guess = StepGuess(InstrumentationRegistry.getInstrumentation().targetContext)

    @Test
    fun matchesTheCloud() =
        CASES.forEach { (statement, prev, step, want) -> assertEquals(step, want, guess.depends(statement, prev, step)) }

    private data class Case(
        val statement: String,
        val prev: String?,
        val step: String,
        val want: List<String>,
    )

    private companion object {
        val CASES =
            listOf(
                Case("求极限 lim(x→0) sin(x)/x", null, "x 趋于 0 时 sin x 和 x 是等价无穷小，所以原式等于 lim x/x", listOf("point")),
                Case("求极限 lim(x→0⁺) √(x^2)/x", null, "x 从右边趋近 0，x>0，√(x²)=x，于是式子变成 x/x", listOf("point", "side")),
                Case("求定积分 ∫ 从 -1 到 1，被积函数 x dx", null, "x 是奇函数，在 [-1,1] 上积分为 0", listOf("lower", "upper", "abs")),
                Case("求极限 lim(x→1) (x^2 + 1)/(x + 1)", "用洛必达法则，上下求导得 2x/1", "代入 x=1 得 2", emptyList()),
                Case("求极限 lim(x→∞) (1 + 1/x)^x", "x→+∞ 时 1+1/x 趋于 1，式子变成 1^x", "1 的任何次方都是 1", emptyList()),
            )
    }
}
