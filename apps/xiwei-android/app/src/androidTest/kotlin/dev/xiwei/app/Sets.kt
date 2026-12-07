package dev.xiwei.app

import androidx.test.platform.app.InstrumentationRegistry
import dev.xiwei.app.engine.LocalEngine

/** 留出集：从公开教材新找的题，每批都是冻结以后才跑。后一批是在前一批暴露的问题修完以后才找来的。 */
val HELD_OUT = listOf("heldout-public.jsonl", "heldout-public-2.jsonl", "heldout-public-3.jsonl", "heldout-public-4.jsonl")

/** 测试包 assets 里一份题集（来自 packages/xiwei/sets），每行一道题的 JSON。 */
fun assetLines(name: String): List<String> =
    InstrumentationRegistry
        .getInstrumentation()
        .context.assets
        .open(name)
        .bufferedReader()
        .readLines()
        .filter { it.isNotBlank() }

/** App 自己的引擎（单独的 :engine 进程）；limitMs 只有测「卡住就结束进程」时才调小。 */
fun localEngine(limitMs: Long = LocalEngine.LIMIT_MS) = LocalEngine(InstrumentationRegistry.getInstrumentation().targetContext, limitMs)
