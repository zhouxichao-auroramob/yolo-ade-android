package dev.yoloade.mobile

import org.junit.Assert.*
import org.junit.Test

class PairTest {
    private val t = "a".repeat(43); private val fp = "b".repeat(64); private val sec = "c".repeat(32)
    @Test fun readsOldAndNewQr() {
        assertEquals(t, loginTicket("ade-login:v2:$t:$fp")); assertNull(loginSecret("ade-login:v2:$t:$fp"))
        val v3 = "ade-login:v3:$t:$fp:$sec"
        assertEquals(t, loginTicket(v3)); assertEquals(fp, loginFingerprint(v3)); assertEquals(sec, loginSecret(v3))
        assertNull(loginTicket("ade-login:v3:$t:$fp:zz"))
    }
    /** 跟电脑上 phones.rs 算出来的一样 */
    @Test fun codeMatchesTheMac() = assertEquals("EA25 76F8 4F11 1D00 F8D2 8432", pairCode("m", "p"))
}
