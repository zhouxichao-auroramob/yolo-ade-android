package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertAskTest {
    @Test fun keepsWhatYouWroteAndCanUndo() {
        val a = expertText(EXPERT[0], " 列表要一个个弹出来 ")
        assertTrue(a.startsWith("列表要一个个弹出来\n\n先不要动手"))
        val b = expertText(EXPERT[2], a)
        assertEquals("列表要一个个弹出来\n\n" + EXPERT[2].ask, b)
        assertEquals("列表要一个个弹出来", expertRaw(b))
        assertNull(expertRaw("随便一句"))
    }
    @Test fun emptyInputGetsAPlaceToWrite() {
        val a = expertText(EXPERT[1], "")
        assertTrue(a.startsWith(EXPERT_BLANK)); assertEquals("", expertRaw(a))
        assertEquals(EXPERT_BLANK + "\n\n" + EXPERT[3].ask, expertText(EXPERT[3], a))
    }
}
