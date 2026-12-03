package dev.xiwei.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * FSRS-6 记忆模型（与 py-fsrs 6.3 / ts-fsrs 5 的现行公式一致）：按天复测，不用分钟级学习步、不加随机扰动。
 *
 * 遗忘曲线 R(t, S) = (1 + F·t/S)^(−d)，其中 d = w20，F = 0.9^(−1/d) − 1，保证 R(S, S) = 0.9。
 * 计划书 v6 写的 R = (1 + t/(9S))^(−1) 是 FSRS-4.5 之前的旧式，这里按库的现行公式实现。
 */
object Fsrs {
    val W =
        doubleArrayOf(
            0.212, 1.2931, 2.3065, 8.2956, 6.4133, 0.8334, 3.0194, 0.001, 1.8722, 0.1666, 0.796,
            1.4835, 0.0614, 0.2629, 1.6483, 0.6014, 1.8729, 0.5425, 0.0912, 0.0658, 0.1542,
        )
    const val DESIRED_RETENTION = 0.9
    private const val DAY_MILLIS = 86_400_000L
    private const val STABILITY_MIN = 0.001
    private const val MAX_INTERVAL_DAYS = 36_500L
    private val DECAY = -W[20]
    private val FACTOR = 0.9.pow(1 / DECAY) - 1

    enum class Rating(val value: Int) { AGAIN(1), HARD(2), GOOD(3), EASY(4) }

    data class Card(val stability: Double, val difficulty: Double, val lastReviewMillis: Long, val dueMillis: Long)

    fun retrievability(
        card: Card,
        nowMillis: Long,
    ): Double {
        val days = max(0L, (nowMillis - card.lastReviewMillis) / DAY_MILLIS)
        return (1 + FACTOR * days / card.stability).pow(DECAY)
    }

    /** 复测一次。card 为 null 表示第一次作答。 */
    fun review(
        card: Card?,
        rating: Rating,
        nowMillis: Long,
    ): Card {
        val r = rating.value
        val (s, d) =
            if (card == null) {
                clampS(W[r - 1]) to clampD(initialDifficulty(r))
            } else {
                val days = (nowMillis - card.lastReviewMillis) / DAY_MILLIS
                val s =
                    when {
                        days < 1 -> shortTerm(card.stability, r)
                        r == 1 -> forget(card.difficulty, card.stability, retrievability(card, nowMillis))
                        else -> recall(card.difficulty, card.stability, retrievability(card, nowMillis), r)
                    }
                clampS(s) to nextDifficulty(card.difficulty, r)
            }
        return Card(s, d, nowMillis, nowMillis + intervalDays(s) * DAY_MILLIS)
    }

    fun intervalDays(stability: Double): Long {
        val days = (stability / FACTOR * (DESIRED_RETENTION.pow(1 / DECAY) - 1)).roundToLong()
        return days.coerceIn(1L, MAX_INTERVAL_DAYS)
    }

    private fun initialDifficulty(r: Int) = W[4] - exp(W[5] * (r - 1)) + 1

    private fun nextDifficulty(
        d: Double,
        r: Int,
    ): Double {
        val delta = -W[6] * (r - 3)
        val damped = d + (10.0 - d) * delta / 9.0
        return clampD(W[7] * initialDifficulty(4) + (1 - W[7]) * damped)
    }

    private fun shortTerm(
        s: Double,
        r: Int,
    ): Double {
        val inc = exp(W[17] * (r - 3 + W[18])) * s.pow(-W[19])
        return s * if (r >= 2) max(inc, 1.0) else inc
    }

    private fun forget(
        d: Double,
        s: Double,
        rr: Double,
    ): Double {
        val longTerm = W[11] * d.pow(-W[12]) * ((s + 1).pow(W[13]) - 1) * exp((1 - rr) * W[14])
        return min(longTerm, s / exp(W[17] * W[18]))
    }

    private fun recall(
        d: Double,
        s: Double,
        rr: Double,
        r: Int,
    ): Double {
        val hard = if (r == 2) W[15] else 1.0
        val easy = if (r == 4) W[16] else 1.0
        return s * (1 + exp(W[8]) * (11 - d) * s.pow(-W[9]) * (exp((1 - rr) * W[10]) - 1) * hard * easy)
    }

    private fun clampS(s: Double) = max(s, STABILITY_MIN)

    private fun clampD(d: Double) = d.coerceIn(1.0, 10.0)
}
