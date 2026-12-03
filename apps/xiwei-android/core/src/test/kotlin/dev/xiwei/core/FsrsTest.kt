package dev.xiwei.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** 对照 py-fsrs 6.3.4 生成的序列（tools/fsrs_golden.py）：每一步的稳定性、难度、下次复测时间都要对上。 */
class FsrsTest {
    private val golden = Json.parseToJsonElement(javaClass.getResource("/fsrs-golden.json")!!.readText()).jsonObject

    @Test
    fun parametersMatchLibrary() {
        val expected = golden["parameters"]!!.jsonArray.map { it.jsonPrimitive.double }.toDoubleArray()
        assertArrayEquals(expected, Fsrs.W, 0.0)
    }

    @Test
    fun everyStepMatchesPyFsrs() {
        for (seq in golden["sequences"]!!.jsonArray) {
            var card: Fsrs.Card? = null
            for (step in seq.jsonArray.map { it.jsonObject }) {
                val rating = Fsrs.Rating.entries.first { it.value == step["rating"]!!.jsonPrimitive.int }
                card = Fsrs.review(card, rating, step["atMillis"]!!.jsonPrimitive.long)
                assertEquals(step["stability"]!!.jsonPrimitive.double, card.stability, 1e-9)
                assertEquals(step["difficulty"]!!.jsonPrimitive.double, card.difficulty, 1e-9)
                assertEquals(step["dueMillis"]!!.jsonPrimitive.long, card.dueMillis)
            }
        }
    }

    @Test
    fun retentionIsNinetyPercentAfterStabilityDays() {
        val card = Fsrs.Card(stability = 10.0, difficulty = 5.0, lastReviewMillis = 0, dueMillis = 0)
        assertEquals(0.9, Fsrs.retrievability(card, 10 * 86_400_000L), 1e-12)
    }
}
