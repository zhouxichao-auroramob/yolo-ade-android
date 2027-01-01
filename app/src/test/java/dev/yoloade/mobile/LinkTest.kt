package dev.yoloade.mobile

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class LinkTest {
    private var clock = 0L
    private val waits = mutableListOf<Long>()
    private fun <T> run(wait: Long = LINK_WAIT, go: (Boolean) -> T) = retryUntilReady(wait, { clock }, { waits += it; clock += it }, go)

    /** 备用连接刚好被占用：等一下再试就接上，不说离线 */
    @Test fun aShortGapIsNotOffline() {
        var n = 0
        assertEquals("ok", run { if (++n < 3) throw NotReady(null); "ok" })
        assertEquals(listOf(300L, 600L), waits)
    }

    /** 电脑真的关了：试满时间才下结论，而且次数不多 */
    @Test fun reallyOfflineIsSaidAfterTheWait() {
        var n = 0
        assertEquals("离线", run { last -> n++; if (!last) throw NotReady(null); "离线" })
        assertTrue(clock in LINK_WAIT..LINK_WAIT + 2_000)
        assertTrue(n <= 8)
    }

    /** 已经跟电脑说上话再出的错，不能重试（会发两遍） */
    @Test fun neverRepeatsOnceTalking() {
        var n = 0
        assertThrows(IOException::class.java) { run { n++; throw IOException("断了") } }
        assertThrows(Rejected::class.java) { run { n++; throw Rejected("请重新登录") } }
        assertEquals(2, n)
        val why = IOException("握手超时")
        assertSame(why, assertThrows(IOException::class.java) { run(0) { throw NotReady(why) } })
    }

    @Test fun aClosedWireOpensNothingMore() {
        val wire = Wire()
        val s = wire.open()
        wire.close()
        assertTrue(s.isClosed)
        assertThrows(IOException::class.java) { wire.open() }
        val t = System.nanoTime()
        wire.pause(5_000) // 已经取消：不等
        assertTrue(System.nanoTime() - t < 1_000_000_000)
    }
}
