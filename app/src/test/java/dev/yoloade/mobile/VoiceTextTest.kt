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
}
