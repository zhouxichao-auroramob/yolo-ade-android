package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class ReceptionTest {
    private fun msg(id: String, at: Long, state: String = "done", sender: String = "", replies: List<RcReply> = emptyList(), choice: String = "", from: String = "", owner: Boolean = false, to: String = "") =
        RcMsg(id, at, state, owner, to, sender, "u1", false, "话$id", replies, emptyList(), emptyList(), choice, from)
    private fun ask(id: String, from: String, state: String, answer: String = "") = RcAsk(id, 15, "要不要做？", "背景", listOf("做" to "两天", "不做" to "省事"), from, "小王", state, answer, 18)
    private fun data(feed: List<RcMsg>, asks: List<RcAsk> = emptyList()) = RcData("接待", "bot", "", true, true, "", feed, asks)

    @Test fun newestAtTheEndWithEveryStepInOrder() {
        val (rows, todo) = receptionRows(data(
            listOf(msg("b", 30, owner = true, to = "小李"), msg("a", 10, replies = listOf(RcReply("结论", false, false, 20), RcReply("在查", true, false, 11)))),
            listOf(ask("q1", "a", "done", "不做"), ask("q2", "a", "open"))))
        assertEquals(listOf("a", "b"), rows.map { it.id })
        assertEquals(listOf("先回了一句", "问了你：要不要做？ → 你定了：不做", ""), rows[0].steps.map { it.label })
        assertEquals("小王", rows[0].name)
        assertEquals("等你定", rows[0].status)
        assertEquals("发给 小李", rows[1].place)
        assertEquals(listOf("ask" to "q2"), todo.map { it.kind to it.id })
    }

    @Test fun aCardChoiceIsFoldedIntoTheMessageItAnswers() {
        val (rows, _) = receptionRows(data(listOf(msg("a", 10), msg("sys", 20, choice = "同意", from = "a", owner = true))))
        assertEquals(listOf("a"), rows.map { it.id })
        assertEquals("同意", rows[0].steps.single().text)
    }

    @Test fun stepsApprovedTogetherBecomeOneCard() {
        val l = grouped(listOf(RcApproval("一", "", "", id = "1", group = "g"), RcApproval("二", "", "", id = "2", group = "g"), RcApproval("三", "", "", id = "3")))
        assertEquals(listOf("1. 一\n\n2. 二", "三"), l.map { it.text })
    }

    @Test fun approvalAnswersAreToldApart() {
        assertEquals("", approveVerdict(200, 200, "", listOf(21022)))
        assertEquals(null, approveVerdict(200, 21022, "", listOf(21022)))
        assertEquals(null, approveVerdict(401, 0, "", emptyList()))
        assertEquals("已经过期", approveVerdict(200, 30100, "已经过期", emptyList()))
        assertEquals("没连上，没批成，再点一次", approveVerdict(0, 0, "", emptyList()))
    }
}
