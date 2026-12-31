package dev.yoloade.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpertAskTest {
    private val res = parseAsk(JSONObject("""{"say":"做一款休闲小游戏","ask":[{"q":"画面像哪种","look":true,"opts":[{"see":"像捏出来的橡皮泥","term":"3D 黏土风"},{"see":"像贴纸","term":"扁平插画"}]},{"q":"在哪里玩","opts":[{"see":"手机竖着拿","term":"竖屏"},{"see":"电脑上","term":"网页游戏"}]},{"q":"只有一个","opts":[{"see":"a","term":"b"}]}]}"""))!!

    @Test fun picksBecomeOneMessage() {
        assertEquals(2, res.ask.size)
        assertEquals("做一款休闲小游戏\n\n- 画面像哪种：3D 黏土风（像捏出来的橡皮泥）\n- 其他没提到的，你按最合适的定，开头用一句话告诉我怎么定的。", askText(res, mapOf(0 to 0)))
        val look = askText(res, mapOf(0 to ASK_LOOK, 1 to 1))
        assertTrue(look.contains("各做一个能直接看的小样例") && look.contains("3D 黏土风；扁平插画") && !look.contains("其他没提到的"))
    }
    @Test fun nothingToPickStillGivesTheWording() {
        val r = parseAsk(JSONObject("""{"say":"修复登录按钮","ask":[]}"""))!!
        assertEquals("修复登录按钮", askText(r, emptyMap()))
        assertNull(parseAsk(JSONObject("{}")))
    }
    @Test fun newerMacGivesGoalAndIssues() {
        val r = parseAsk(JSONObject("""{"goal":"修好导出","issues":["没说哪个导出",""],"prompt":"修复导出失败。\n\n1. 先复现","say":"旧的","ask":[]}"""))!!
        assertEquals("修好导出", r.goal); assertEquals(listOf("没说哪个导出"), r.issues)
        assertEquals("修复导出失败。\n\n1. 先复现", askText(r, emptyMap()))
    }

    @Test fun showsWhatProfessionalsCallIt() {
        val r = parseAsk(JSONObject("""{"prompt":"先看是不是缺少土狼时间","names":[{"term":"土狼时间（Coyote Time）","what":"离开边缘后仍然可以起跳"},{"term":""}],"ask":[]}"""))!!
        assertEquals(listOf("土狼时间（Coyote Time）" to "离开边缘后仍然可以起跳"), r.names)
    }

    @Test fun saysWhichLineItRewrote() {
        assertEquals("首页太丑了", parseAsk(JSONObject("""{"from":"首页太丑了","prompt":"重做首页"}"""))!!.from)
        assertEquals("", parseAsk(JSONObject("""{"from":null,"prompt":"重做首页"}"""))!!.from)
    }
}
