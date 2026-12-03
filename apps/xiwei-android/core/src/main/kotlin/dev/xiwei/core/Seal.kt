package dev.xiwei.core

/**
 * 「击晕 → 封印」状态机（计划书 2.2 核心算法二）。只有独立作答算数：看过提示或原解析的作答是辅助事件，状态不动。
 *
 * 封印判据：P(L) ≥ 0.95，且最近连续两次独立答对之间隔了至少 1 天。同一天里再答对不算第二次。
 */
object Seal {
    const val MASTERED = 0.95
    private const val DAY_MILLIS = 86_400_000L

    enum class Outcome { SUCCESS, FAILURE, ASSISTED }

    enum class Stage { OPEN, STUNNED, SEALED }

    data class State(val streak: Int = 0, val lastSuccessMillis: Long? = null, val sealed: Boolean = false) {
        val stage get() =
            if (sealed) {
                Stage.SEALED
            } else if (streak > 0) {
                Stage.STUNNED
            } else {
                Stage.OPEN
            }
    }

    fun next(
        state: State,
        outcome: Outcome,
        mastery: Double,
        nowMillis: Long,
    ): State =
        when (outcome) {
            Outcome.ASSISTED -> state
            Outcome.FAILURE -> State()
            Outcome.SUCCESS -> {
                val last = state.lastSuccessMillis
                val counted =
                    when {
                        last == null -> State(1, nowMillis)
                        nowMillis - last >= DAY_MILLIS -> State(state.streak + 1, nowMillis)
                        else -> state
                    }
                counted.copy(sealed = counted.streak >= 2 && mastery >= MASTERED)
            }
        }
}
