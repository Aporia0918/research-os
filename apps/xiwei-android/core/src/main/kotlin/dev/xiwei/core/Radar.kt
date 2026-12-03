package dev.xiwei.core

/**
 * 跨学科「脆弱前提雷达」（计划书 2.2 (3)）：六类前提算子各占一轴，轴上是薄弱度 1 − P(L)；
 * 同一元认知标签下有两轴以上偏弱，就把它们合并成一条预警。第六类（程序循环边界）复赛接入，现在画成虚轴。
 */
object Radar {
    const val WEAK = 0.5

    enum class Meta(val label: String) {
        BOUNDARY("边界临界切换"),
        SIGN("符号与方向敏感"),
        DEGENERATE("退化与可逆"),
    }

    enum class Axis(val label: String, val meta: Meta, val kcs: Set<String>, val subject: String) {
        LIMIT("极限方向", Meta.SIGN, setOf("趋近点", "单侧方向"), "高等数学"),
        DOMAIN("定义域与区间", Meta.BOUNDARY, setOf("取值范围"), "高等数学"),
        ABS("绝对值与符号", Meta.SIGN, setOf("绝对值与符号"), "高等数学"),
        INTEGRAL("积分上下限", Meta.BOUNDARY, setOf("积分区间"), "高等数学"),
        MATRIX("矩阵可逆", Meta.DEGENERATE, setOf("矩阵秩"), "线性代数"),
        LOOP("循环边界", Meta.BOUNDARY, setOf("循环边界"), "程序设计"),
    }

    /** weakness 为 null 表示这一轴还没有任何独立作答。 */
    data class Point(val axis: Axis, val weakness: Double?)

    data class Alert(val meta: Meta, val axes: List<Axis>) {
        val crossSubject get() = axes.map { it.subject }.distinct().size > 1
    }

    fun points(mastery: Map<String, Double>): List<Point> =
        Axis.entries.map { axis ->
            val seen = axis.kcs.mapNotNull { mastery[it] }
            Point(axis, seen.minOrNull()?.let { 1 - it })
        }

    fun alerts(points: List<Point>): List<Alert> =
        points
            .filter { (it.weakness ?: 0.0) >= WEAK }
            .groupBy { it.axis.meta }
            .filterValues { it.size >= 2 }
            .map { (meta, ps) -> Alert(meta, ps.map { it.axis }) }
}
