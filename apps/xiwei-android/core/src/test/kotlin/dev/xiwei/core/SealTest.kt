package dev.xiwei.core

import dev.xiwei.core.Seal.Outcome.ASSISTED
import dev.xiwei.core.Seal.Outcome.FAILURE
import dev.xiwei.core.Seal.Outcome.SUCCESS
import dev.xiwei.core.Seal.Stage
import org.junit.Assert.assertEquals
import org.junit.Test

class SealTest {
    private val day = 86_400_000L

    private fun run(vararg steps: Triple<Seal.Outcome, Double, Long>) = steps.fold(Seal.State()) { s, (o, p, t) -> Seal.next(s, o, p, t) }

    @Test
    fun twoIndependentSuccessesADayApartSeal() {
        assertEquals(Stage.SEALED, run(Triple(SUCCESS, 0.8, 0), Triple(SUCCESS, 0.96, day)).stage)
    }

    @Test
    fun sameDaySuccessDoesNotCountTwice() {
        val s = run(Triple(SUCCESS, 0.8, 0), Triple(SUCCESS, 0.97, day / 2))
        assertEquals(Stage.STUNNED, s.stage)
        assertEquals(1, s.streak)
    }

    @Test
    fun masteryBelowThresholdDoesNotSeal() {
        assertEquals(Stage.STUNNED, run(Triple(SUCCESS, 0.8, 0), Triple(SUCCESS, 0.9, day)).stage)
    }

    @Test
    fun assistedAnswersChangeNothing() {
        val before = run(Triple(SUCCESS, 0.8, 0))
        assertEquals(before, Seal.next(before, ASSISTED, 0.99, day))
    }

    @Test
    fun failureBreaksTheStreakAndUnseals() {
        val sealed = run(Triple(SUCCESS, 0.8, 0), Triple(SUCCESS, 0.96, day))
        assertEquals(Seal.State(), Seal.next(sealed, FAILURE, 0.5, 2 * day))
    }
}
