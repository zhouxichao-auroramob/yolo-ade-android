package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class EditsTest {
    @Test fun sameFileEditedTwiceIsOneRow() {
        val ran = listOf(
            LiveStep("修改 a", 1, id = "s1", files = listOf(Edited("/x/a.kt", 2, 1), Edited("/x/b.kt", 1, 0))),
            LiveStep("运行 make", 2),
            LiveStep("修改 a", 3, id = "s2", files = listOf(Edited("/x/a.kt", 3, 0)))
        )
        assertEquals(listOf(Edited("/x/a.kt", 5, 1) to listOf("s1", "s2"), Edited("/x/b.kt", 1, 0) to listOf("s1")), editsOf(ran))
    }

    @Test fun theCommandBeingRunIsNotAlsoABackgroundJob() {
        val jobs = listOf(JobCmd("for i in 1 2; do echo a; done", 9), JobCmd("npm run dev", 90))
        assertEquals(listOf("npm run dev"), otherJobs(jobs, listOf(LiveStep("等一下", 1, cmd = "for i in 1 2; do\n  echo a; done"))).map { it.cmd })
        assertEquals(2, otherJobs(jobs, emptyList()).size)
    }

    @Test fun stepsShowTheSummaryOrTheirOwnNotes() {
        assertEquals("核对发布结果", ranSummary(listOf(LiveStep("运行 Check a", 1, sum = "核对发布结果"), LiveStep("运行 Check b", 2))))
        assertEquals("Check a、读取 b.kt", ranSummary(listOf(LiveStep("运行 Check a", 1), LiveStep("读取 b.kt", 2), LiveStep("运行 Check a", 3))))
    }
}
