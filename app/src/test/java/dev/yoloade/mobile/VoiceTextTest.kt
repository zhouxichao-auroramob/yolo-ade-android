package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTextTest {
    @Test fun punctuationIsNotNewSpeech() = assertEquals(VoiceText.key("留存有多少呢"), VoiceText.key("留存有多少呢？"))
    @Test fun cleanedTextStaysWhenOnlyPunctuationChanges() = assertEquals("留存有多少？", VoiceText.merge("留存有多少呢？", "留存有多少呢", "留存有多少？"))
    @Test fun newWordsGoAfterCleanedText() = assertEquals("查 Wiggle 的数据，再看收入", VoiceText.merge("查VG的数据，再看收入", "查VG的数据", "查 Wiggle 的数据"))
    @Test fun smallRewriteDoesNotFallBack() = assertEquals("看一下昨天的广告收入有没有下降", VoiceText.merge("看下昨天的广告收入有没有下降", "看一下昨天的广告收入", "看一下昨天的广告收入"))

    @Test fun countdownIsLongEnoughToStop() {
        assertEquals(2500L, voiceRingMs("countdown")); assertEquals(3000L, voiceRingMs("slow")); assertEquals(5000L, voiceRingMs("wait"))
    }

    /** 每 50 毫秒一格音量；返回听完时的 Ear 和时间 */
    private fun ear(vararg parts: Pair<Float, Int>): Pair<Ear, Long> {
        val e = Ear(); var t = 1000L
        for ((level, ms) in parts) repeat(ms / 50) { t += 50; e.hear(level, t) }
        return e to t
    }

    @Test fun earHearsSpeechThenSilence() {
        val (e, t) = ear(0.1f to 1000, 0.6f to 1500, 0.1f to 900)
        assertEquals(900L, e.quiet(t)); assertEquals(0L, e.takeGap())
    }
    @Test fun earMeasuresThePauseBetweenWords() {
        val (e, _) = ear(0.1f to 1000, 0.6f to 1000, 0.1f to 1200, 0.6f to 500)
        assertEquals(true, e.takeGap() in 1200L..1400L); assertEquals(0L, e.takeGap())
    }
    @Test fun aKnockIsNotSpeech() = assertEquals(Long.MAX_VALUE, ear(0.1f to 1000, 0.9f to 100, 0.1f to 500).let { (e, t) -> e.quiet(t) })
    @Test fun steadyNoiseStopsCountingAsSpeech() = assertEquals(true, ear(0.1f to 1000, 0.45f to 60_000).let { (e, t) -> e.quiet(t) } > 5000)

    @Test fun onlyABareSendPhraseSends() {
        assertEquals(true, isGo("发了。")); assertEquals(true, isGo("，发吧"))
        assertEquals(false, isGo("昨天已经发了")); assertEquals(false, isGo(""))
    }
}
