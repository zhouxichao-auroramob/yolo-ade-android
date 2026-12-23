package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class StreamTest {
    private val question = Line("user", "结果呢", 100L)
    private val partial = Line("assistant", "正在", 200L)
    private val reply = partial.copy(text = "正在处理")

    @Test fun growingReplyReplacesOnlyTheChangedTail() {
        assertEquals(listOf(question, reply), mergeMessages(listOf(question, partial), 0, 1, listOf(reply)))
        assertEquals(listOf(reply), mergeMessages(listOf(question, partial), 0, 0, listOf(reply)))
    }

    @Test(expected = IOException::class) fun missingPrefixRequiresFreshSnapshot() {
        mergeMessages(emptyList(), 0, 1, listOf(reply))
    }

    @Test fun slidingWindowDropsTheOldestAndAppends() {
        assertEquals(listOf(partial, reply), mergeMessages(listOf(question, partial), 1, 1, listOf(reply)))
    }

    @Test fun lastSeenContentSurvivesRestartAndTellsTheMacWhatItHas() {
        val dir = java.nio.file.Files.createTempDirectory("saved").toFile()
        val row = { t: String, h: String -> org.json.JSONObject().put("role", "user").put("text", t).apply { if (h.isNotEmpty()) put("h", h) } }
        Saved(dir).apply {
            keep("mac/1", SavedList(org.json.JSONObject("{\"projects\":[1],\"tasks\":[2]}"), org.json.JSONObject("{\"projects\":\"aa\"}")))
            keep("t1", SavedTask(org.json.JSONObject("{\"perm\":\"x\"}"), listOf(row("一", "h1"), row("二", "h2"))))
            keep("t2", SavedTask(org.json.JSONObject(), listOf(row("旧电脑发的", ""))))
            flush("mac/1", "t1"); flush("mac/1", "t2")
        }
        val again = Saved(dir)
        assertEquals("[2]", again.list("mac/1")!!.fields.getJSONArray("tasks").toString())
        val have = org.json.JSONObject(haveHeader(again.list("mac/1"), again.task("t1")))
        assertEquals("aa", have.getString("projects"))
        assertEquals("[\"h1\",\"h2\"]", have.getJSONArray("msgs").toString())
        assertEquals(false, org.json.JSONObject(haveHeader(null, again.task("t2"))).has("msgs"))
        assertEquals("二", again.task("t1")!!.messages[1].getString("text"))
        again.clear()
        assertNull(Saved(dir).list("mac/1"))
        assertNull(again.task("t1"))
    }

    @Test fun scannerOnlyAcceptsVersionedAdeTickets() {
        val ticket = "x".repeat(43)
        assertEquals(ticket, loginTicket("ade-login:v1:$ticket"))
        assertNull(loginTicket("https://example.org/$ticket"))
        assertNull(loginTicket("ade-login:v1:$ticket#"))
        val fp = "a".repeat(64)
        assertEquals(ticket, loginTicket("ade-login:v2:$ticket:$fp"))
        assertEquals(fp, loginFingerprint("ade-login:v2:$ticket:$fp"))
        assertNull(loginFingerprint("ade-login:v1:$ticket"))
        assertEquals("AAAA AAAA AAAA AAAA AAAA AAAA", safetyCode(fp))
    }

    @org.junit.Test
    fun unchangedPartsAreFilledFromLastTime() {
        val list = org.json.JSONObject("""{"tasks":[{"id":"a"},{"id":"b"}]}""")
        val old = org.json.JSONObject("""{"perm":"x","slash":["s"],"asking":null}""")
        val z = java.io.ByteArrayOutputStream().also { o -> java.util.zip.DeflaterOutputStream(o).use { it.write("""{"tasks":[1,{"id":"c"}],"detail":{"perm":"y","same":["slash","asking"],"messages":[]}}""".toByteArray()) } }
        val data = org.json.JSONObject(unpackLine("dataz: " + java.util.Base64.getEncoder().encodeToString(z.toByteArray()))!!)
        fillSame(data, list, old)
        org.junit.Assert.assertEquals("b", data.getJSONArray("tasks").getJSONObject(0).getString("id"))
        org.junit.Assert.assertEquals("c", data.getJSONArray("tasks").getJSONObject(1).getString("id"))
        val d = data.getJSONObject("detail")
        org.junit.Assert.assertTrue(d.getString("perm") == "y" && d.getJSONArray("slash").length() == 1 && d.isNull("asking") && !d.has("same"))
        org.junit.Assert.assertNull(unpackLine(": ping"))
        org.junit.Assert.assertEquals("{}", unpackLine("data: {}"))
    }
}
