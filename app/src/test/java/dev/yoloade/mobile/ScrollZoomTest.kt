package dev.yoloade.mobile

import org.junit.Assert.*
import org.junit.Test

class ScrollZoomTest {
    @Test fun scrolledUpInsideALongLastReplyIsNotPulledBack() {
        val f = Follow()
        assertTrue(f.on)
        f.at(true, 0, 300); f.at(false, 0, 300)
        assertFalse(f.on)
        f.at(false, 1, 300)          // 来了新消息，不是人动的
        assertFalse(f.on)
        f.at(true, 0, 90); f.at(false, 0, 0)
        assertTrue(f.on)
        f.at(false, 1, 0)            // 在底下时来了新消息：照样跟
        assertTrue(f.on)
    }

    @Test fun textBelowGrowsWithoutMovingWhatYouRead() {
        val f = Follow()
        f.shift("a", 1000); f.at(true, 0, 300)
        f.grown = true
        assertEquals(120, f.shift("a", 1120))
        assertEquals(0, f.shift("a", 1270)) // 图片晚到，不是新字
        f.at(true, 0, 0); f.grown = true
        assertEquals(0, f.shift("a", 1400)) // 跟着最新的走，不用补
    }

    @Test fun idsStayWhenTheWindowSlides() {
        val all = (1..80).map { Line(if (it % 2 == 0) "user" else "assistant", "第 $it 句", (it / 4) * 1000L) }
        val a = groupMessages(all.subList(0, 60)).associate { it.text to it.id }
        val b = groupMessages(all.subList(0, 62).takeLast(60))
        assertEquals(b.size, b.map { it.id }.toSet().size)
        assertTrue(b.drop(2).filter { it.text in a }.all { a[it.text] == it.id })
    }

    @Test fun zoomKeepsThePointUnderTheFingersAndTheEdges() {
        val z = Zoom().move(3f, 100f, 50f, 0f, 0f, 1000f, 1000f, 1000f, 1000f)
        assertEquals(3f, z.scale); assertEquals(-200f, z.x); assertEquals(-100f, z.y)
        assertEquals(1000f, z.move(1f, 0f, 0f, 9999f, 0f, 1000f, 1000f, 1000f, 1000f).x)
        assertEquals(Zoom(), z.move(0.1f, 0f, 0f, 0f, 0f, 1000f, 1000f, 1000f, 1000f))
        assertEquals(5f, Zoom.tapScale(200f, 1000f)) // 长截图：放到跟屏幕一样宽
    }
}
