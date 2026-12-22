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
        assertEquals(listOf(question, reply), mergeMessages(listOf(question, partial), 1, listOf(reply)))
        assertEquals(listOf(reply), mergeMessages(listOf(question, partial), 0, listOf(reply)))
    }

    @Test(expected = IOException::class) fun missingPrefixRequiresFreshSnapshot() {
        mergeMessages(emptyList(), 1, listOf(reply))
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
}
