package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubAgentsTest {
    @Test
    fun namesTheSubagentTheWayTheMainAgentKnowsIt() {
        val x = SubAgent("/home/me/.claude/projects/a/b/subagents/agent-a1b2.jsonl", "查图片组件", true)
        assertEquals("「查图片组件」（ID：a1b2）", subRef(x))
        assertTrue(subSay(x, " 先别建表 ").endsWith("\n\n先别建表"))
        assertTrue(subStop(x).contains("只停它"))
        assertEquals("「子」（ID：77-88）", subRef(SubAgent("/x/77-88.db", "子", false)))
    }
}
