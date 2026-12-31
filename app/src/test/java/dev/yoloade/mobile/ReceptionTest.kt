package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        assertEquals(listOf("先回了一句", "不做", ""), rows[0].steps.map { it.label })
        assertEquals("你定了" to "要不要做？", rows[0].steps[1].let { it.who to it.sub })
        assertEquals("小王", rows[0].name)
        assertEquals("等你定", rows[0].status)
        assertEquals("发给 小李", rows[1].place)
        assertEquals(listOf("ask" to "q2"), todo.map { it.kind to it.id })
    }

    @Test fun whatIPostInAGroupStaysInThatGroupAndCanBeHandedOver() {
        val g = msg("om_1", 10, sender = "小王").copy(group = true, chatId = "c1", chatTitle = "示例群")
        val mine = msg("om_2", 20, owner = true).copy(group = true, chatId = "c1", chatTitle = "示例群", quotes = listOf("小王" to "进展"))
        val sent = msg("s3", 30, owner = true, to = "示例群").copy(group = true)
        val chats = receptionChats(data(listOf(g, mine, sent)))
        assertEquals(listOf("示例群" to 3), chats.map { it.name to it.data.feed.size })
        val rows = receptionRows(chats[0].data).first
        assertEquals(listOf(true, true, false), rows.map { it.canMove })
        assertEquals("进展", rows[1].quotes[0].second)
    }

    @Test fun aCardChoiceIsFoldedIntoTheMessageItAnswers() {
        val (rows, _) = receptionRows(data(listOf(msg("a", 10), msg("sys", 20, choice = "同意", from = "a", owner = true))))
        assertEquals(listOf("a"), rows.map { it.id })
        assertEquals("你定了" to "同意", rows[0].steps.single().let { it.who to it.label })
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

    @Test fun oneChatPerPersonAndPerGroup() {
        val g = msg("g", 30).copy(group = true, chatId = "oc_1", sender = "小陈", senderId = "c")
        val l = receptionChats(data(
            listOf(msg("a", 10, sender = "小王"), g, g.copy(id = "h", at = 40, sender = "小高", senderId = "d"), msg("sys", 50, choice = "同意", from = "a", owner = true), msg("o", 5, owner = true, to = "小李")),
            listOf(ask("q", "g", "open"))))
        assertEquals(listOf("p:小王", "g:oc_1", "p:小李"), l.map { it.key })
        assertEquals(listOf("a", "sys"), l[0].data.feed.map { it.id })
        assertEquals("小陈、小高", l[1].name)
        assertEquals(1, l[1].wait)
        assertEquals(listOf("q"), l[1].data.asks.map { it.id })
    }

    @Test fun whatIAskedItToDoStaysInThatChat() {
        val l = receptionChats(data(listOf(msg("om_a", 10, state = "", sender = "小王"), msg("said-1", 20, owner = true).copy(passed = true, chat = "p:小王", chatName = "小王"))))
        assertEquals(listOf("p:小王"), l.map { it.key })
        val c = receptionContext(l[0])
        assertEquals("om_a", c.getString("msg")); assertEquals(true, c.getBoolean("open"))
        assertEquals("小王：话om_a\n（用户对 AI 说）：话said-1", c.getString("recent"))
        assertEquals("让它去办", receptionRows(l[0].data).first.last().place)
    }

    @Test fun showsTheDraftReplyAndTheStepsUnderWay() {
        val d = parseReception(org.json.JSONObject("""{"feed":[{"id":"om_a","at":10,"state":"doing","sender":"小王","sender_id":"u","chat_type":"p2p","texts":["在吗"],"count":4,"steps":[{"text":"查日志","at":11,"done":12},{"text":"跑测试","at":13,"done":null}]}],
            "asks":[{"id":"q","at":12,"text":"开几台？","options":["一台"],"from":"om_a","who":"小王","state":"open","reply":"接口已经好了","todo":true}]}"""))
        val (rows, todo) = receptionRows(d)
        assertEquals(listOf("查日志" to true, "跑测试" to false), rows[0].doing.map { it.first to it.third }); assertEquals(4, rows[0].count)
        assertEquals("接口已经好了", todo[0].reply); assertEquals("job", todo[0].kind)
        // 定完在办的：不催我，状态写「在办」
        assertEquals("在办", receptionRows(d.copy(feed = d.feed.map { it.copy(state = "done") })).first[0].status)
        assertEquals(listOf<Any>(0, true, true), receptionChats(d.copy(running = true), now = 1000)[0].let { listOf(it.wait, it.busy, it.jobs.isNotEmpty()) })
    }

    @Test fun nothingLooksBusyWhenTheListenerIsOffOrItWentQuiet() {
        val d = data(listOf(msg("om_a", 10, state = "", sender = "小王")))
        fun of(x: RcData, now: Long) = receptionChats(x, now)[0].busy to receptionRows(x, now).first[0].status
        assertEquals(true to "处理中", of(d, 1000))
        assertEquals(false to "没处理完", of(d.copy(running = false), 1000))
        assertEquals(false to "没处理完", of(d, 31 * 60_000L))
    }

    @Test fun aFinishedJobIsNotCalledADecision() {
        val done = ask("q", "a", "done", "已经上线").copy(todo = true)
        val step = receptionRows(data(listOf(msg("a", 10)), listOf(done))).first[0].steps.single()
        assertEquals(listOf("办完了", "已经上线", ""), listOf(step.who, step.label, step.sub))
    }

    @Test fun expiredSignInIsReadFromTheMac() {
        assertEquals(true, parseReception(org.json.JSONObject("""{"on":false,"relogin":true,"err":"登录失效了"}""")).relogin)
    }

    @Test fun aJobShowsWhatTheMainTaskIsReallyDoing() {
        val a = ask("q", "om_a", "open").copy(todo = true, main = "m")
        fun at(status: String, doing: String = "", jobs: List<JobCmd> = emptyList(), attention: String = "", now: Long = 10 * 60_000, pushed: Long = 0): RcJob {
            val m = Task("m", "p", "", "", "主任务", status, attention, emptyList(), "", 0, jobs.size, doing = doing, jobCmds = jobs)
            return receptionJob(a, Overview(emptyList(), listOf(m)), m, now, pushed)
        }
        assertEquals("主任务正在做：核对权限", at("busy", "核对权限").text)
        assertEquals(RcJobState.BUSY, at("idle", jobs = listOf(JobCmd("wait.py", 60))).state)
        assertEquals("开着本地服务不算在办", "没办完", at("idle", jobs = listOf(JobCmd("dev", 60, service = true))).tag)
        assertEquals("等你", at("idle", attention = "要你选").tag)
        assertEquals("没办完" to RcJobState.STOP, at("idle").let { it.tag to it.state })
        // 刚交过去、刚催过：给它一分钟动起来
        assertEquals("在办", at("idle", now = 30_000).tag)
        assertEquals("在办", at("idle", pushed = 10 * 60_000 - 5_000).tag)
        // 它说了在等谁：不管主任务闲着还是在忙别的，都照那句写，也不催
        val m = Task("m", "p", "", "", "主任务", "busy", "", emptyList(), "", 0, 0, doing = "别的事")
        assertEquals(RcJob("在等", "等小王试用", RcJobState.WAIT), receptionJob(a.copy(wait = "等小王试用"), Overview(emptyList(), listOf(m)), m, 10 * 60_000))
    }

    @Test fun aJobIsTitledWithWhatTheUserDecided() {
        val job = ask("q", "a", "open").copy(todo = true, text = "给 agent 看的一大段", why = "你选了「做」", topic = "要不要做？")
        val title = { a: RcAsk -> receptionRows(data(listOf(msg("a", 10)), listOf(a))).second.single().let { it.title to it.why } }
        assertEquals("要不要做？" to "你选了「做」", title(job))
        assertEquals("给 agent 看的一大段" to "", title(job.copy(topic = "")))
    }

    @Test fun aMessageWaitingForYourYesSaysWhoItGoesTo() {
        val a = parseApprovals(org.json.JSONArray("""[{"id":"a","send_to":"小高","level":"内部数据库地址","text":"地址换了","decide":{"page":"https://x"}},{"id":"b","who":"小王","level":"推分支","text":"git push"}]"""))
        assertEquals(listOf("小高" to "", "" to "小王"), a.map { it.sendTo to it.who })
        assertTrue(approvalWhy(a[0]).contains("内部数据库地址。同意后马上发出"))
        assertEquals("处理这条消息时有一步要你同意才能做：推分支", approvalWhy(a[1]))
        assertTrue(parseApprovals(null).isEmpty()) // 旧版电脑不带这一项
    }
}
