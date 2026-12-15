package dev.xiwei.app.engine

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.channels.FileChannel

/**
 * 体检小模型（assets/checkup.tflite，约 0.5 MB）：在云端用析微自己的体检引擎当老师训出来，手机上离线跑。
 * 读「题面 ⟂ 上一句 ⟂ 这一句」，推测 AI 这一步靠的是哪类条件。只在 AI 解答拆不成等式链、求解器没法逐步核对时用；
 * 对不对它不判（按字读判不准），√ 和 × 只由求解器给。训练和测试见 small-model/小模型试做报告。
 */
class StepGuess(
    context: Context,
) {
    @Serializable
    private class Vocab(
        val chars: String,
        val unk: Int,
        val len: Int,
        val sep: String,
        val depends: List<String>,
    )

    private val vocab =
        EngineJson.decodeFromString(Vocab.serializer(), context.assets.open("checkup-vocab.json").bufferedReader().readText())
    private val ids = vocab.chars.codePoints().toArray().withIndex().associate { (i, c) -> c to i + 2 } // 0 补位，1 生字
    private val net =
        context.assets.openFd("checkup.tflite").use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
        }.let { Interpreter(it, Interpreter.Options().setNumThreads(1)) }

    /** 一步靠哪几类条件：引擎的类型名（point、side…）。题面是读题拆出的片段连起来，和训练时引擎写的一样。 */
    @Synchronized
    fun depends(
        statement: String,
        prev: String?,
        step: String,
    ): List<String> {
        val input = IntArray(vocab.len)
        listOf(statement, prev ?: "（第一步）", step).joinToString(vocab.sep).codePoints().limit(vocab.len.toLong())
            .toArray().forEachIndexed { i, c -> input[i] = ids[c] ?: vocab.unk }
        val ok = arrayOf(FloatArray(1))
        val dep = arrayOf(FloatArray(vocab.depends.size))
        net.runSignature(mapOf("chars" to arrayOf(input)), mapOf("ok" to ok, "depends" to dep), "serve")
        return vocab.depends.filterIndexed { i, _ -> dep[0][i] >= 0.5f }
    }

    /** 整份解答：每步推测依赖的条件，换成和求解器体检一样的标签；不判对错，所以没有「首个不成立的一步」。 */
    fun checkup(p: Parsed): Checkup {
        val statement = p.segments.joinToString("") { it.firstOrNull().orEmpty() }
        val off = OFF[p.kind].orEmpty()
        val steps =
            p.steps.mapIndexed { i, s ->
                val labels = depends(statement, p.steps.getOrNull(i - 1), s).filter { it !in off }
                StepMark(s, GUESS, labels.map { LABELS.getValue(it) })
            }
        return Checkup(ok = true, steps = steps, verdict = GUESS, why = WHY)
    }

    companion object {
        const val GUESS = "guess"
        const val WHY = "AI 的解答拆不成等式链，求解器没法逐步核对。上面是手机里的小模型按原话推测的每步依赖条件，只作参考，不判对错。"

        /** 和引擎 render.LABELS 同名，体检那边的依赖就是这几个字。 */
        private val LABELS =
            mapOf(
                "point" to "趋近点",
                "side" to "单侧方向",
                "lower" to "积分下限",
                "upper" to "积分上限",
                "abs" to "绝对值与符号",
                "param" to "参数取值",
            )

        /** 题型里根本没有的条件不报：极限没有上下限，定积分没有趋近点。 */
        private val OFF = mapOf("limit" to setOf("lower", "upper"), "integral" to setOf("point", "side"))

        /** 模型只学过极限和定积分。 */
        fun covers(p: Parsed) = p.chain.isEmpty() && p.steps.isNotEmpty() && p.kind in OFF

        private val Parsed.kind get() = problem["kind"]?.jsonPrimitive?.contentOrNull
    }
}
