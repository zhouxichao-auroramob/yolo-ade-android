package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneHtmlTest {
    @Test fun pagesUseThePhoneWidthAndOnlyOurScriptMayRun() {
        val p = phoneHtml("<!DOCTYPE html>\n<html><head><meta name=\"viewport\" content=\"width=1200\"></head><body><script>bad()</script>好</body></html>", "FIT()", "n1")
        assertFalse(p.contains("width=1200"))
        assertEquals(1, Regex("<!doctype", RegexOption.IGNORE_CASE).findAll(p).count())
        // 限制脚本的那句要排在页面内容前面
        assertTrue(p.indexOf("Content-Security-Policy") < p.indexOf("bad()"))
        assertTrue(p.contains("<script nonce=\"n1\">FIT()</script>"))
    }

    @Test fun aGuessedReplyGoesAwayOnceYouAnswered() {
        fun d(vararg m: Pair<String, String>) = Detail(m.mapIndexed { i, (r, t) -> Line(r, t, i.toLong()) }, false, suggest = "1A")
        assertEquals("1A", freshSuggest(d("assistant" to "选 1A"), false))
        assertEquals("1A", freshSuggest(d("assistant" to "选 1A", "user" to "[ADE · 子任务进展] x"), false))
        assertEquals("", freshSuggest(d("assistant" to "选 1A", "user" to "1B"), false))
        assertEquals("", freshSuggest(d("assistant" to "选 1A"), true))
    }

    @Test fun aPictureInACardAnswerBecomesItsPath() {
        assertEquals("看 [图1：/a.png]", expandAll("看 [图1]", listOf("图:/a.png"), keepMissing = false))
        // 记号删掉了就是不要这张，编号照旧对得上
        assertEquals("[图2：/b.png]", expandAll("[图2]", listOf("图:/a.png", "图:/b.png"), keepMissing = false))
    }
}
