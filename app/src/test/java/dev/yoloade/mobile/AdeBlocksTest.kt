package dev.yoloade.mobile

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** 和电脑同一份样例（yolo-ade 的 crates/yade-core/tests/blocks_cases.json 原样拷过来） */
class AdeBlocksTest {
    private val cases = JSONArray(javaClass.getResource("/blocks_cases.json")!!.readText()).let { a -> List(a.length()) { a.getJSONObject(it) } }

    @Test fun sharedCases() {
        assertTrue(cases.size >= 18)
        for (c in cases) {
            val name = c.getString("name")
            for (b in adeBlocksOf(c.getJSONArray("ade"))) {
                val code = parseMarkdownBlocks(c.getString("text")).filterIsInstance<MdBlock.CodeBlock>().first { it.language == "ade" }.code
                assertEquals("$name：原文的记号", b.mark, adeHash(code))
                val st = AdeDraft(b)
                assertEquals("$name：默认发什么", if (c.isNull("say")) null else c.getString("say"), if (b.send.isEmpty()) null else adeFill(b, st, b.send))
                b.all.flatMap { it.items }.mapNotNull { it.value?.expr }.forEach { assertEquals(name, 1.5, adeCalc(st, it), 1e-9) }
                // 存下来再读回来还是一样
                assertEquals(name, st.json().toString(), AdeDraft(b, JSONObject(st.json().toString())).json().toString())
            }
        }
    }

    private fun one(json: String) = adeBlocksOf(JSONArray("""[{"key":"1-0-ab","parts":$json}]""")).single()

    @Test fun editedValues() {
        val b = one("""[{"t":"review","id":"r","title":"看","items":[{"label":"甲"},{"label":"乙"}]},{"t":"rank","id":"k","title":"排","items":[{"label":"一"},{"label":"二"}]},{"t":"form","fields":[{"name":"占比","kind":"range","val":"5","unit":"%"},{"name":"Note","kind":"text","val":""}]}]""")
        val st = AdeDraft(b)
        assertNull(adeValue(b, st, "r"))
        st.review["r"] = listOf("y" to "", "n" to " 太慢 ")
        st.rank["k"] = listOf(1, 0)
        assertEquals("甲：同意；乙：不同意（太慢）", adeValue(b, st, "r"))
        assertEquals("1. 二，2. 一", adeValue(b, st, "k"))
        assertEquals("5%", adeValue(b, st, "占比"))
        assertEquals("blank", adeValue(b, st, "Note"))
        st.form["占比"] = ""
        assertNull(adeValue(b, st, "占比"))
    }

    @Test fun sentUntilChangedAgain() {
        val b = one("[]")
        val st = AdeDraft(b)
        assertNull(st.shown(b))
        st.sent = AdeSent("甲", 5)
        assertEquals("甲", st.shown(b)?.text)
        st.again(b)
        assertNull(st.shown(b))
        assertEquals("乙", st.shown(b.copy(sent = AdeSent("乙", 9)))?.text) // 电脑上又发了一次
    }

    @Test fun lockedOnceTheTalkMovedOn() {
        val b = one("""[{"t":"buttons","items":[{"label":"继续","say":["继续"]}]}]""").copy(done = true)
        val st = AdeDraft(b)
        assertTrue(st.over(b)); assertFalse(st.over(b.copy(done = false))); assertFalse(st.over(b.copy(sent = AdeSent("继续", 1))))
        assertFalse(AdeDraft(one("[]")).over(one("[]").copy(done = true))) // 只看的不锁
        st.again(b); assertFalse(st.over(b))
    }

    @Test fun snapAndNumbers() {
        val f = AdeField("x", "range", "0.3", 0.1, 1.0, 0.1, "", emptyList())
        assertEquals("0.3", adeSnap(f, 0.31)); assertEquals("1", adeSnap(f, 7.0)); assertEquals("0.1", adeSnap(f, -3.0))
        assertEquals("1,204.5", adeShow(1204.49)); assertEquals("2.55", adeShow(2.546)); assertEquals("—", adeShow(Double.NaN))
        assertEquals("1.2万", adeShort(12000.0))
    }

    @Test fun tableSorts() {
        for ((t, v) in listOf("1,204" to 1204.0, "$3.2" to 3.2, "70%" to 70.0, "3 分 20 秒" to 200000.0, "850ms" to 850.0, "1.2 万" to 12000.0, "-4" to -4.0, "12 MB" to 12e6, "3 次" to 3.0)) assertEquals(t, v, amountOf(t), 1e-6)
        for (t in listOf("v1.2.3", "2026-12-28", "", "登录")) assertTrue(t, amountOf(t).isNaN())
        val rows = listOf(listOf("登录", "1,204"), listOf("订单", "98"), listOf("空", "—"), listOf("报表", "350"), listOf("合计", "1,652"))
        assertEquals(listOf("订单", "报表", "登录", "空", "合计"), sortRows(rows, 1, 1).map { it[0] })
        assertEquals(listOf("登录", "报表", "订单", "空", "合计"), sortRows(rows, 1, -1).map { it[0] })
        assertEquals(rows, sortRows(rows, 1, 0))
    }

    @Test fun fencesAndTodo() {
        val t = "好了。\n\n**要你做的**\n1. 选一个\n\n```ade\n@pick 选\n- 甲\n```"
        assertEquals("好了。\n\n```ade\n@pick 选\n- 甲\n```", stripTodoSection(t))
        assertFalse(withoutAde(t).contains("@pick"))
        val nested = parseMarkdownBlocks("````ade\n@raw\n```\nx\n```\n````\n后面")
        assertEquals(2, nested.size)
        assertEquals("@raw\n```\nx\n```", (nested[0] as MdBlock.CodeBlock).code)
    }

    @Test fun treeKnowsFolders() {
        val l = "src\n├── app\n│   ├── main.rs\n│   └── lib.rs\n└── ui".split('\n')
        assertEquals(listOf(true, true, false, false, false), treeOf(l)!!.map { it.second })
        assertNull(treeOf(listOf("a", "b")))
    }

    @Test fun ticksCoverTheData() {
        val p = one("""[{"t":"chart","kind":"line","x":["a","b"],"series":[{"name":"","v":[52,null]},{"name":"","v":[60,31]}]}]""").parts[0]
        assertEquals(listOf(0.0, 20.0, 40.0, 60.0), adeTicks(p))
    }

    @Test fun pageCannotReachOut() {
        val p = adePage("<script>1</script>", LOOKS[0])
        assertTrue(p.indexOf("Content-Security-Policy") < p.indexOf("<script>1") && "http" !in p.replace("http-equiv", ""))
    }
}
