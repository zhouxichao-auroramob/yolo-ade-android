package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class OverviewTest {
    private fun task(
        id: String,
        project: String = "project",
        parent: String = "",
        status: String = "idle",
        attention: String = "",
        at: Long = 0,
        createdAt: Long = 0,
        jobs: Int = 0,
        terminal: Boolean = false,
        reportKind: String = ""
    ) = Task(
        id = id,
        project = project,
        parent = parent,
        role = "研发",
        title = id,
        status = status,
        attention = attention,
        tags = emptyList(),
        model = "codex",
        lastAt = at,
        jobs = jobs,
        createdAt = createdAt,
        terminal = terminal,
        reportKind = reportKind
    )

    @Test fun tasksAndProjectsSortStrictlyByLatestSessionActivity() {
        val projects = listOf(
            Project("p_old_attn", "旧询问项目", addedAt = 100, order = 3),
            Project("p_newest", "最新项目", addedAt = 200, order = 1),
            Project("p_child_active", "子任务活跃项目", addedAt = 150, order = 0),
            Project("p_empty_new", "刚建空项目", addedAt = 900, order = 2, pinned = 5)
        )
        val view = Overview(
            projects,
            listOf(
                task("old_attn", project = "p_old_attn", attention = "请确认", at = 300),
                task("latest_task", project = "p_newest", status = "busy", at = 1200),
                task("older_task", project = "p_newest", status = "ended", at = 400),
                task("main_with_kid", project = "p_child_active", status = "idle", at = 500),
                task("active_kid", project = "p_child_active", parent = "main_with_kid", status = "busy", at = 1500)
            )
        )
        // 项目列表顺序固定：置顶的在前，其余按电脑左栏排的顺序（不跟着最近动静跳）
        assertEquals(
            listOf("p_empty_new", "p_child_active", "p_newest", "p_old_attn"),
            view.sortedProjects().map { it.id }
        )
        // 任务列表也严格按最新会话降序（包含子任务最新时间）
        assertEquals(
            listOf("main_with_kid", "latest_task", "older_task", "old_attn"),
            view.roots.map { it.id }
        )
    }

    @Test fun projectSummaryTracksMacStatusesAndCreationTime() {
        val p1 = Project("p1", "主项目", addedAt = 1000)
        val p2 = Project("p2", "无创建时间项目", addedAt = 0)
        val view = Overview(
            listOf(p1, p2),
            listOf(
                task("t1", project = "p1", status = "busy", at = 5000, createdAt = 2000),
                task("t2", project = "p1", status = "idle", attention = "要你定 1 件", at = 4000, createdAt = 3000),
                task("t3", project = "p1", status = "idle", terminal = true, at = 3500, createdAt = 2500),
                task("t4", project = "p2", status = "ended", at = 6000, createdAt = 2200)
            )
        )
        val s1 = view.projectSummary(p1)
        assertEquals("attn", s1.dot)
        assertEquals(1, s1.attentionCount)
        assertEquals(1, s1.runningCount)
        assertEquals(1, s1.idleCount)
        assertEquals(1000L, s1.createdAt)
        assertEquals(5000L, s1.latestAt)

        val s2 = view.projectSummary(p2)
        assertEquals("done", s2.dot)
        assertEquals(2200L, s2.createdAt)
        assertEquals(6000L, s2.latestAt)
    }

    @Test fun shownStatusMatchesMacRulesForParentAndChildTasks() {
        val view = Overview(
            emptyList(),
            listOf(
                task("main_wait", status = "idle", at = 100),
                task("kid_busy", parent = "main_wait", status = "busy", at = 200),
                task("main_bg", status = "idle", jobs = 2, at = 300),
                task("main_attn", status = "idle", at = 400),
                task("kid_attn", parent = "main_attn", status = "idle", attention = "需要确认", at = 500),
                task("kid_handed", parent = "main_bg", status = "idle", reportKind = "done", at = 350)
            )
        )
        assertEquals("wait", view.shownStatus(view.tasks[0]))
        assertEquals("busy", view.shownStatus(view.tasks[1]))
        assertEquals("bgrun", view.shownStatus(view.tasks[2]))
        assertEquals("attn", view.shownStatus(view.tasks[3]))
        assertEquals("handed", view.shownStatus(view.tasks[5]))
        assertEquals(1, view.pendingCount)
        assertEquals("研发 · 需要确认", view.pending(view.tasks[3]))
    }
}
