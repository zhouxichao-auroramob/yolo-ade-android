package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapTest {
    @Test
    fun onlyTheTappedOneSpinsUntilTheComputerAnswers() {
        val t = Tap()
        t.start("task/move")
        assertTrue(t.on("task/move")); assertTrue(t.busy("task")); assertFalse(t.on("task/rename"))
        assertFalse(t.done(true)); assertFalse(t.busy("task"))
    }

    @Test
    fun cardsStayBusyAfterSuccessUntilTheNextContentButNotAfterFailure() {
        val t = Tap(); val k = Tap.CARD + "tool1/submit"
        t.start(k)
        assertTrue(t.done(true)); assertTrue(t.busy(Tap.CARD + "tool1")); assertFalse(t.busy(Tap.CARD + "tool2"))
        t.clear("别的"); assertTrue(t.on(k))
        assertFalse(t.done(false)); assertFalse(t.busy(Tap.CARD + "tool1"))
    }

    @Test
    fun releaseNotesSplitIntoTitleAndDetail() {
        assertEquals("移到别的项目" to "任务菜单里点", splitNote("移到别的项目：任务菜单里点"))
        assertEquals("修复：标题没居中：小屏" to "", splitNote("修复：标题没居中：小屏"))
    }
}
