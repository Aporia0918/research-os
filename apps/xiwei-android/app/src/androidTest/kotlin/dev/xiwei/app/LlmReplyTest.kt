package dev.xiwei.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.xiwei.app.engine.BadReply
import dev.xiwei.app.engine.HttpError
import dev.xiwei.app.engine.answerText
import dev.xiwei.app.engine.reason
import dev.xiwei.app.engine.withImage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.net.SocketTimeoutException

/** 图接在请求体的哪；大模型回包形状不对、连不上时，给学生的提示是人话，不露 NullPointerException 一类的字样。 */
@RunWith(AndroidJUnit4::class)
class LlmReplyTest {
    @Test
    fun readsTheFirstAnswer() {
        assertEquals("{}", answerText("""{"choices":[{"message":{"content":"{}"}}]}"""))
    }

    @Test
    fun imageGoesAfterThePrompt() {
        val body = Json.parseToJsonElement("""{"model":"m","messages":[{"role":"user","content":[{"type":"text","text":"看图"}]}]}""")
        val sent = withImage(body.jsonObject, "QUJD").toString()
        assertEquals(
            """{"model":"m","messages":[{"role":"user","content":[{"type":"text","text":"看图"},""" +
                """{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,QUJD"}}]}]}""",
            sent,
        )
    }

    @Test
    fun malformedRepliesSayTheFormatIsWrong() {
        val replies =
            listOf("", "not json", "{}", """{"choices":[]}""", """{"choices":[{"message":{}}]}""", """{"error":{"message":"x"}}""")
        for (raw in replies) {
            val e = assertThrows(BadReply::class.java) { answerText(raw) }
            assertEquals("回来的内容格式不对", reason(e))
        }
    }

    @Test
    fun reasonsArePlainWords() {
        assertEquals("钥匙不对或没有权限", reason(HttpError(401)))
        assertEquals("请求太频繁或额度用完了", reason(HttpError(429)))
        assertEquals("等太久没回应", reason(SocketTimeoutException()))
        for (e in listOf(NullPointerException(), IllegalStateException("x"), RuntimeException())) {
            assertFalse(reason(e).contains("Exception"))
        }
    }
}
