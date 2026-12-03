package dev.xiwei.core

import dev.xiwei.core.Radar.Axis
import dev.xiwei.core.Radar.Meta
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarTest {
    @Test
    fun axisTakesItsWeakestPremise() {
        val p = Radar.points(mapOf("趋近点" to 0.9, "单侧方向" to 0.2)).first { it.axis == Axis.LIMIT }
        assertEquals(0.8, p.weakness!!, 1e-12)
    }

    @Test
    fun unseenAxisHasNoValue() {
        assertNull(Radar.points(emptyMap()).first { it.axis == Axis.MATRIX }.weakness)
    }

    @Test
    fun weakAxesUnderOneMetaTagMerge() {
        val alerts = Radar.alerts(Radar.points(mapOf("单侧方向" to 0.2, "绝对值与符号" to 0.3, "积分区间" to 0.1)))
        assertEquals(listOf(Meta.SIGN), alerts.map { it.meta })
        assertFalse(alerts.single().crossSubject)
    }

    @Test
    fun loopBoundaryAndIntervalMergeAcrossSubjects() {
        val alert = Radar.alerts(Radar.points(mapOf("取值范围" to 0.3, "循环边界" to 0.2))).single()
        assertEquals(Meta.BOUNDARY, alert.meta)
        assertTrue(alert.crossSubject)
    }
}
