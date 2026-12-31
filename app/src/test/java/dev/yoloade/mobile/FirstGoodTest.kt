package dev.yoloade.mobile

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FirstGoodTest {
    @Test fun nextComputerHelpsWhenTheFirstFailsOrHangs() = runBlocking {
        assertEquals("a", firstGood(listOf("a", "b"), 5_000) { it })
        assertEquals("b", firstGood(listOf("a", "b"), 5_000) { if (it == "a") error("没给权限") else it })
        val t = System.currentTimeMillis()
        assertEquals("b", firstGood(listOf("a", "b"), 100) { if (it == "a") delay(60_000); it })
        assertTrue(System.currentTimeMillis() - t < 3_000)
        val e = runCatching { firstGood<String>(listOf("a", "b"), 100) { error("坏了 $it") } }.exceptionOrNull()
        assertEquals("坏了 a", e?.message)
    }

    @Test fun unansweredOnlyWhenYourWordsAreLast() {
        fun m(role: String, text: String, at: Long) = Line(role = role, text = text, at = at)
        assertTrue(unanswered(listOf(m("user", "看一下", 1000)), 60_000))
        assertFalse(unanswered(listOf(m("user", "看一下", 50_000)), 60_000))
        assertFalse(unanswered(listOf(m("user", "看一下", 1000), m("assistant", "好", 2000)), 60_000))
        assertFalse(unanswered(listOf(m("user", "（ADE 刚重启）", 1000)), 60_000))
        val from = { who: String -> Line("relayed", "任务「甲」发来消息\n\n好了吗", 1000, from = who) }
        assertTrue(unanswered(listOf(from("3608-ab")), 60_000)); assertFalse(unanswered(listOf(from("ade")), 60_000))
        assertEquals("3608-ab", groupMessages(listOf(from("3608-ab"))).single().from)
    }

    @Test fun waveMovesWithTheVoice() {
        assertEquals(0f, Mic.loudness(5.0), 0.01f)
        assertTrue(Mic.loudness(2700.0) in 0.7f..0.95f)
    }
}
