package dev.yoloade.mobile

import org.junit.Assert.*
import org.junit.Test

class TodoAndFormatTest {
    private val mainTask = Task(
        id = "12345678abcd",
        project = "p1",
        parent = "",
        role = "",
        title = "测试任务",
        status = "idle",
        attention = "",
        tags = emptyList(),
        model = "claude",
        lastAt = 1000L,
        jobs = 0
    )

    @Test fun extractsTodoFormWithQuotedRepliesAndComposesReplyLikeMac() {
        val reply = """
            已经整理好方案。

            **要你做的**
            1. 是否直接发版？回「1A」直接发，回「1B」先灰度
            2. 需要同时通知飞书群吗？
        """.trimIndent()
        val msgs = listOf(Line("assistant", reply, 1000L))
        val card = extractTodoCard(mainTask, msgs, emptyList(), sending = false) as TodoCardModel.Form
        assertEquals(2, card.items.size)
        assertEquals(listOf("1A", "1B"), optsOf(card.items[0])?.map { it.value })
        assertEquals(listOf("需要", "不需要", TODO_OTHER), optsOf(card.items[1])?.map { it.value })

        // 单选且是显式回「1A」：原样发「1A」
        assertEquals("1A", buildTodoReply(card.items, mapOf("0" to "1A"), emptyMap(), msgs))
        // 多选组合：与 Mac 格式一致
        assertEquals(
            "1A；第 2 条：需要",
            buildTodoReply(card.items, mapOf("0" to "1A", "1" to "需要"), emptyMap(), msgs)
        )
        // 折叠末尾「要你做的」章节
        assertEquals("已经整理好方案。", stripTodoSection(reply))
    }

    @Test fun repliesAfterAParenthesisedNoteAreStillOptions() {
        val t = "要不要接入，回「1A：把 `https://a.b/mcp` 配进去，写入 {URL}」（推荐）或「1B：先看报告，确认后再接」或「1C：先跑第 2 轮」。"
        assertEquals(listOf("1A：把 https://a.b/mcp 配进去，写入 {URL}", "1B：先看报告，确认后再接", "1C：先跑第 2 轮"), replyOpts(t))
        assertEquals("要不要接入", askOnly(t).trimEnd('，', '。'))
    }

    @Test fun nothingToDoIsNotATask() {
        for (t in listOf("现在不用做什么，等小李改完找你看。", "目前没有要你做的事。", "没有", "无需你再做什么", "不用再做，已经好了")) assertTrue(t, isNotice(t))
        for (t in listOf("选一个颜色", "没有权限，请你打开设置", "不用做什么大改，请确认标题")) assertFalse(t, isNotice(t))
    }
    @Test fun extractsChoicesCardAndIgnoresPureNotices() {
        val choiceMsg = """
            方案对比如下：
            **A. 原地升级（推荐）**：改动最小
            **B. 重写模块**：周期更长

            你选哪个方案？
        """.trimIndent()
        val card = extractTodoCard(mainTask, listOf(Line("assistant", choiceMsg, 2000L)), emptyList(), false)
        assertTrue(card is TodoCardModel.Choices)
        val choices = (card as TodoCardModel.Choices).options
        assertEquals(2, choices.size)
        assertTrue(choices[0].recommended)
        assertEquals("原地升级", choices[0].title)

        val noticeOnly = "完成了。\n**要你做的**\n1. 期间无需操作，等构建结束即可。"
        assertNull(extractTodoCard(mainTask, listOf(Line("assistant", noticeOnly, 3000L)), emptyList(), false))
    }

    @Test fun groupsMessagesAndParsesMarkdownBlocksCleanly() {
        val raw = listOf(
            Line("user", "[ADE · Updated instructions]\n忽略\n---\n帮我看看卡片问题", 100L),
            Line("user", "[ADE · 进展] ab12cd34「研发」 交回了：改好了", 150L),
            Line("assistant", "### 结论\n\n已完成：", 200L),
            Line("assistant", "- 项目层状态\n- 排序逻辑\n\n```kotlin\nval x = 1\n```\n\n| 项 | 状态 |\n|---|---|\n| 排序 | 完成 |", 250L)
        )
        val grouped = groupMessages(raw)
        assertEquals(3, grouped.size)
        assertEquals("帮我看看卡片问题", grouped[0].text)
        assertEquals("note", grouped[1].role)
        val notes = parseAdeNotes(grouped[1].text)
        assertEquals(1, notes.size)
        assertEquals("研发", notes[0].role)
        assertEquals("交回了", notes[0].what)

        assertEquals("assistant", grouped[2].role)
        val blocks = parseMarkdownBlocks(grouped[2].text)
        assertTrue(blocks[0] is MdBlock.Heading)
        assertTrue(blocks[1] is MdBlock.Paragraph)
        assertTrue(blocks[2] is MdBlock.ListBlock)
        assertTrue(blocks[3] is MdBlock.CodeBlock)
        assertTrue(blocks[4] is MdBlock.Table)
        val table = blocks[4] as MdBlock.Table
        assertEquals(listOf("项", "状态"), table.headers)
        assertEquals(listOf(listOf("排序", "完成")), table.rows)
    }

    @Test fun formatsModelSpecsAndUsageResetCountdownLikeMac() {
        val models = listOf(
            ModelInfo(
                cli = "claude",
                name = "Claude Code",
                defaultVariant = "claude-opus-5-5",
                defaultEffort = "high",
                variants = listOf(ModelVariant("claude-opus-5-5", "Opus 5.5", listOf("low", "high", "max")))
            )
        )
        assertEquals("Opus 5.5 高", specShortLabel(ModelSpec("claude", "claude-opus-5-5", "high"), models))
        val usage = AccountUsage(
            cli = "claude",
            plan = "Max",
            windows = listOf(UsageWindow("5 小时", 83.4, 0L), UsageWindow("每周", 41.2, 0L)),
            note = "",
            at = 1000L
        )
        // 顶上的小表看每周的
        assertEquals(41, usage.peakPercent)
        assertEquals("已重置", formatResetTime(900L, nowMs = 1000L))
        assertEquals("30 分钟后重置", formatResetTime(1_000L + 30 * 60_000L, nowMs = 1_000L))
        assertEquals("3 小时后重置", formatResetTime(1_000L + 3 * 3600_000L, nowMs = 1_000L))
    }

    @Test fun hidesAdeMentionContextInUserBubbles() {
        val raw = "@数据观察 看下它的结论\n\n[ADE · 提到的任务]\n「数据观察」（id 1234abcd）最近结论：……\n要问它用 ade send 1234abcd"
        assertEquals("@数据观察 看下它的结论", ownWords(raw))
        // 没有这段的照旧
        assertEquals("继续", ownWords("继续"))
        // 只有一个换行的不算（是你自己写的字）
        assertEquals("a\n[ADE · 提到的任务] b", ownWords("a\n[ADE · 提到的任务] b"))
        val groups = groupMessages(listOf(Line("user", raw, 1L)))
        assertEquals(1, groups.size)
        assertEquals("user", groups[0].role)
        assertEquals("@数据观察 看下它的结论", groups[0].text)
    }

    @Test fun attachmentPathsBecomeThumbnailsLikeMac() {
        val t = "[图1：/Users/x/.yolo/ade/uploads/20806/粘贴的图片-230517.png]这些内容也没有啊 [文件2：/tmp/a.log]"
        assertEquals(listOf("/Users/x/.yolo/ade/uploads/20806/粘贴的图片-230517.png"), attachedImages(t))
        assertEquals("[图1]这些内容也没有啊 [文件2]", hideAttachmentPaths(t))
        assertEquals(emptyList<String>(), attachedImages("没有附件"))
    }

    @Test fun attachmentTagsExpandToPathsOnSend() {
        val paths = listOf("/u/a.jpg", "/u/b.jpg")
        assertEquals("看这个 [图1：/u/a.jpg] 和 [图2：/u/b.jpg]", expandAttachments("看这个 [图1] 和 [图2]", paths))
        // 记号删掉了的图放在最后
        assertEquals("只留第二张 [图2：/u/b.jpg] [图1：/u/a.jpg]", expandAttachments("只留第二张 [图2]", paths))
        assertEquals("没图", expandAttachments("没图", emptyList()))
    }

    @Test fun localFileLinksAreRecognised() {
        assertEquals(true, LocalFiles.isLocal("/Users/x/.yolo/ade/reports/14f2d46a.html"))
        assertEquals(true, LocalFiles.isLocal("~/.yolo/ade/reports/a.md"))
        assertEquals(true, LocalFiles.isLocal("file:///Users/x/out/run.log"))
        assertEquals(false, LocalFiles.isLocal("https://example.com/a.html"))
        assertEquals(false, LocalFiles.isLocal("/Users/x/app.apk"))
        assertEquals(false, LocalFiles.isLocal("scripts/ads.gd"))
    }

    @Test fun imagesAndFilesNumberSeparately() {
        val items = listOf("图:/u/a.jpg", "文件:/u/b.pdf", "图:/u/c.png")
        assertEquals("看 [图1：/u/a.jpg] [文件1：/u/b.pdf] [图2：/u/c.png]", expandAll("看 [图1] [文件1] [图2]", items))
        assertEquals("只留文件 [文件1：/u/b.pdf] [图1：/u/a.jpg] [图2：/u/c.png]", expandAll("只留文件 [文件1]", items))
    }

    @org.junit.Test
    fun choicesMarkedSuggestedAreClickable() {
        val o = choicesOf("选一种处理：\nA（建议）：先放着不批。\nB：直接驳回这次审批。\nC：在 prod 上撤回。")
        org.junit.Assert.assertEquals(listOf("A", "B", "C"), o?.map { it.letter })
    }

    @Test fun optionsThatNeedSomethingPastedAskForIt() {
        listOf("去查了，结果如下", "编号是 xxx", "1：路径是 …", "我贴内容", "1A Play 审核，我截图给你", "查了：{查询结果}").forEach { assertEquals(it, true, needNote(it)) }
        listOf("没有权限查", "1A", "2A 发给小王", "1 都是", "保持现在", "你只给草稿，我自己贴", "1 截图", "1 是").forEach { assertEquals(it, false, needNote(it)) }
        val items = listOf(TodoItem(1, "执行上面这条 SQL，把结果贴给我。回「去查了，结果如下」或「没有权限查」。", emptyList()))
        // 还没贴：什么都不发
        assertEquals("", buildTodoReply(items, mapOf("0" to "去查了，结果如下"), emptyMap(), emptyList()))
        assertEquals("去查了，结果如下：\n| a |\n| \$1 |", buildTodoReply(items, mapOf("0" to "去查了，结果如下"), mapOf("0" to "| a |\n| \$1 |"), emptyList()))
        assertEquals("查了：\$1", buildTodoReply(items, mapOf("0" to "查了：{查询结果}"), mapOf("0" to "\$1"), emptyList()))
        assertEquals("编号是 7", buildTodoReply(items, mapOf("0" to "编号是 xxx"), mapOf("0" to "7"), emptyList()))
    }

    @Test
    fun listsKeepTheirLevels() {
        val rows = (parseMarkdownBlocks("- 规则：\n  - 只留授权的\n  - 没有包名列的\n- 测试：\n\n1. 甲\n   续行\n   - 子项\n\n2. 乙").filterIsInstance<MdBlock.ListBlock>()).map { b -> b.items.map { "${it.depth}${it.number ?: "-"}${it.text}" } }
        assertEquals(listOf(listOf("0-规则：", "1-只留授权的", "1-没有包名列的", "0-测试："), listOf("01甲\n续行", "1-子项", "02乙")), rows)
    }

    @Test
    fun api_errors_read_as_plain_chinese() {
        assertEquals("（回复到一半断了）", apiErrorText("API Error: The response stopped arriving. The response above may be incomplete."))
        assertEquals("（连接被拦下了，可能是代理没开或防火墙拦截）", apiErrorText("API Error: Connection refused — a firewall or proxy may be blocking it (ECONNREFUSED)"))
        assertEquals("（网络不通）", apiErrorText("API Error: No internet route — check your connection or VPN (ENETUNREACH)"))
        assertEquals("API Error: something else", apiErrorText("API Error: something else"))
    }

    @Test fun theCardStaysUntilYouAnswer() {
        val ask = Line("assistant", "好了。\n\n**要你做的**\n1. 选颜色。回「1A：蓝」或「1B：棕」\n2. 插上手机。回「2A：插好了」或「2B：晚点」", 1000L)
        val news = Line("assistant", "后台任务结束了，没有新情况。", 3000L)
        fun card(vararg l: Line) = extractTodoCard(mainTask, listOf(*l), emptyList(), false) as TodoCardModel.Form?
        val first = card(ask)!!
        // 后来的进展顶不掉它，也不会混进最后一条里
        for (c in listOf(card(ask, news), card(ask, Line("user", "[ADE · 通知] 交回了", 2000L), news))) {
            assertEquals(first.key, c!!.key)
            assertEquals(first.items, c.items)
        }
        assertNull(extractTodoCard(mainTask, listOf(ask, news), listOf(first.key), false))
        assertNull(card(ask, Line("user", "1A：蓝", 2000L), news))
        assertNull(card(ask, Line("assistant", "**要你做的**\n目前无需操作。", 3000L)))
        // 「上面那 2 个问题」要找到更早那条，不能找到它自己
        val ref = Line("assistant", "**要你做的**\n1. 上面那 2 个问题也请定。\n2. 插上手机。回「2A：插好了」", 2000L)
        assertEquals(first.items, earlierQs("上面那 2 个问题也请定。", listOf(ask, ref, news))?.items)
        val form = AdeBlock("k", listOf(), listOf(AdeSeg("发", false)), emptyMap(), null, false)
        assertNull(card(ask, news.copy(ade = listOf(form))))
    }

    @Test fun answersOnTheCardMoveToTheNextVersionOfTheQuestions() {
        val task = mainTask.copy(id = "carry678")
        val m1 = Line("assistant", "好。\n\n## 要你做的\n1. 群里这条可以发吗？回「1A 按最新稿发到群里」或「1B 改一下再发：{要改的地方}」\n2. 给小陈的私信可以发吗？回「2A 发给小陈」或「2B 先不发」\n3. 试点包用哪个？回「3A 用甲包」或「3B 先不定」", 1000L)
        val d1 = TodoDrafts.open(extractTodoCard(task, listOf(m1), emptyList(), false) as TodoCardModel.Form, listOf(m1))
        d1.picks["0"] = "1B 改一下再发：{要改的地方}"; d1.notes["0"] = "把第二段删掉"; d1.picks["2"] = "3A 用甲包"
        // 新的一版：顺序变了，第 3 件没了
        val m2 = Line("assistant", "评审回来了。\n\n## 要你做的\n1. 给小陈的私信可以发吗？回「1A 发给小陈」或「1B 先不发」\n2. 群里这条可以发吗？回「2A 按最新稿发到群里」或「2B 改一下再发：{要改的地方}」", 2000L)
        val ms = listOf(m1, m2)
        val d2 = TodoDrafts.open(extractTodoCard(task, ms, emptyList(), false) as TodoCardModel.Form, ms)
        assertEquals(mapOf("1" to "2B 改一下再发：{要改的地方}", "2" to "3A 用甲包"), d2.picks.toMap())
        assertEquals(mapOf("1" to "把第二段删掉"), d2.notes.toMap())
        assertEquals(d1.uids[0], d2.uids[1])
        assertEquals(d2.uids.size, d2.uids.toSet().size)
        assertEquals("2B 改一下再发：把第二段删掉；之前问的「试点包用哪个？」：3A 用甲包", buildTodoReply(d2.items, d2.picks, d2.notes, ms))
        // 又说了一句、没再列：卡片留着；你回过话了就不留
        val m3 = ms + Line("assistant", "先去查别的。", 3000L)
        assertEquals(d2.key, TodoDrafts.stay(task, m3, emptyList(), false)?.key)
        assertNull(TodoDrafts.stay(task, m3 + Line("user", "好", 4000L) + Line("assistant", "收到。", 5000L), emptyList(), false))
        // 发出去了，之后再问同样的：不带上次的答案
        d2.sent = true
        val m4 = m3 + Line("user", "好", 4000L) + Line("assistant", m2.text, 6000L)
        assertFalse(TodoDrafts.open(extractTodoCard(task, m4, emptyList(), false) as TodoCardModel.Form, m4).hasContent())
    }

    @Test
    fun cardDropsRepliesShownAsButtons() {
        assertEquals("要不要发，建议发。", askOnly("要不要发，建议发。回「1A 发」或「1B 先不发」"))
        assertEquals("选颜色。", askOnly("选颜色。回「2A 蓝」、「2B 绿」或「2C 别的：{颜色}」。"))
        assertEquals("回「1A 发」", askOnly("回「1A 发」"))
        assertEquals("把「登录」改成「进入」吗", askOnly("把「登录」改成「进入」吗"))
    }

    @Test
    fun optionsOnTheirOwnLinesAreOnePick() {
        val one = todoItems("1. 三选一，建议第一个：\n   - 回「1A 发，保持 45 分」：最快\n   - 回「1B 不发，改回 20 分」：和以前一样\n   - 回「1C 都不动」：最慢").single()
        assertEquals(emptyList<String>(), one.subs)
        assertEquals(listOf("1A 发，保持 45 分", "1B 不发，改回 20 分", "1C 都不动"), optsOf(one)?.map { it.value })
        assertEquals(listOf("发吧", "先不发"), optsOf(todoItems("1. 要不要发？\n- 发：回「发吧」\n- 先等等：回「先不发」").single())?.map { it.value })
        // 各有各的问题：还是分开答
        val two = todoItems("1. 发布前要定的：\n- 今天发吗？回「今天发」\n- 旧表删吗？回「删掉」").single()
        assertEquals(2, two.subs.size)
        assertEquals(2, todoItems("1. 分别回一下：\n- 回「甲可以」\n- 回「乙可以」").single().subs.size)
    }

    @Test
    fun translatedReplyPutsEachOriginalAboveItsTranslation() {
        assertEquals(listOf("Fixed it." to "修好了。", "- one\n\n- two" to "- 一\n\n- 二", "" to "```\na\n\nb\n```"),
            twoLang("Fixed it.\n\n- one\n\n- two\n\n```\na\n\nb\n```", "修好了。\n\n- 一\n\n- 二\n\n```\na\n\nb\n```"))
        assertEquals(listOf("a\n\nb" to "甲"), twoLang("a\n\nb", "甲"))
        assertEquals(listOf("" to "本来就是中文"), twoLang("", "本来就是中文"))
    }

    @Test
    fun choiceQuestionDoesNotRepeatOptions() {
        assertEquals("缓存放哪里？", noChoiceLines("缓存放哪里？\nA. 内存（推荐）：改动小\n**B. Redis**：重启后还在"))
        assertEquals("", noChoiceLines("A. 内存\nB. Redis"))
    }

    @Test
    fun failReasonPrefersBlocked() {
        fun step(out: String, failed: Boolean = true) = LiveStep("运行 x", 1L, "", 2L, out, failed, "a")
        assertEquals("No such file", failReason(listOf(step("Exit code 1\nNo such file"))))
        assertEquals("被 Claude 的安全检查拦下了，没有执行", failReason(listOf(step("Exit code 1\nboom"), step("被 Claude 的安全检查拦下了，没有执行"))))
        assertEquals(null, failReason(listOf(step("ok", failed = false))))
    }
}
