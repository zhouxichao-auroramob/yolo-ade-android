package dev.yoloade.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SchedulesTest {
    private val sh = ZoneId.of("Asia/Shanghai")
    private val now = ZonedDateTime.of(2026, 12, 22, 1, 30, 0, 0, sh).toInstant().toEpochMilli()
    private fun next(c: String) = Cron.next(c, now, sh)?.let { nextText(it, now, sh) }

    /** 跟电脑上 sched.js 同一组例子，两边写出来要一样 */
    @Test fun sameAsDesktop() {
        mapOf(
            "0 10 * * *" to ("每天 10:00" to "今天 10:00"), "30 18 * * 1" to ("每周一 18:30" to "周一 18:30"),
            "*/5 * * * *" to ("每 5 分钟" to "今天 01:35"), "7 * * * *" to ("每小时的第 7 分" to "今天 02:07"),
            "0 */2 * * *" to ("每 2 小时" to "今天 02:00"), "0 9 * * 1-5" to ("工作日 09:00" to "今天 09:00"),
            "0 9,18 * * *" to ("每天 09:00、18:00" to "今天 09:00"), "5 4 1 * *" to ("每月 1 号 04:05" to "1/1 04:05"),
            "0 0 29 2 *" to ("每年 2 月 29 日 00:00" to "2/29 00:00"), "@daily" to ("每天 00:00" to "明天 00:00"),
            "1-5 * * * *" to ("1-5 * * * *" to "今天 02:01")
        ).forEach { (c, want) -> assertEquals(c, want, Cron.text(c) to next(c)) }
        assertEquals("开机时", Cron.text("@reboot")); assertNull(next("@reboot")); assertNull(next("bad x"))
    }

    @Test fun runningIsTheOneWithoutResult() {
        val a = LiveStep("全量测试", 1, "ls", 0); val b = LiveStep("看报错", 2, "", 5)
        assertEquals(listOf(a), runningSteps(listOf(a, b)))
        assertEquals(emptyList<LiveStep>(), runningSteps(listOf(b)))
        // 电脑上的 ADE 旧，没说做没做完：照旧拿最后一步
        assertEquals(listOf("y"), runningSteps(listOf(LiveStep("x", 1), LiveStep("y", 2))).map { it.text })
        assertEquals(listOf(a, b), groupMessages(listOf(Line("assistant", "一", 1, listOf(a)), Line("assistant", "二", 2, listOf(b)))).single().ran)
    }

    @Test fun parsesWhatDesktopSends() {
        val l = parseScheds(JSONObject("""{"list":[
            {"id":"cron:0 10 * * * /a.sh","kind":"cron","what":"每天留 400","detail":"/a.sh","cron":"0 10 * * *","every":null,"calendar":[],"once_at":null,"task":"t1","from":"解约","on":true,"last_exit":null,"created":null},
            {"id":"launchd:x","kind":"launchd","what":"x","detail":"","cron":null,"every":null,"calendar":[{"Hour":4,"Minute":30}],"once_at":null,"task":null,"from":null,"on":false,"last_exit":1,"created":null},
            {"id":"launchd:y","kind":"launchd","what":"y","detail":"","cron":null,"every":7200,"calendar":[],"once_at":null,"task":null,"on":true}]}"""))
        assertEquals(listOf("每天 10:00", "每天 04:30", "每 2 小时"), l.map { it.whenText() })
        assertNull(l[1].nextAt(now, sh)); assertNull(l[1].task); assertEquals(1, l[1].lastExit)
        assertEquals("1 个", schedSummary(l, "t1", now, sh)?.substringBefore(" ·")); assertNull(schedSummary(l, "t9", now, sh))
    }
}
