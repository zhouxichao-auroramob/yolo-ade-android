package dev.yoloade.mobile

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class InstantEditsTest {
    private fun task(id: String, parent: String = "") = Task(id, "p1", parent, "", id, "idle", "", emptyList(), "", 0, 0)
    private val old = Overview(listOf(Project("p1", "一", order = 0), Project("p2", "二", order = 1)), listOf(task("a"), task("a1", "a"), task("b")))
    private var now = 1_000L
    private val edits = Edits { now }

    @Test fun showsAtOnceAndSurvivesAnOlderList() {
        edits.take(old)
        val e = edits.begin(change = renamed("a", "新名字"))
        assertEquals("新名字", edits.show().tasks[0].title)
        // 电脑推来的还是旧的：不闪回去
        assertEquals("新名字", edits.take(old).tasks[0].title)
        edits.end(e, true); now += 3_000
        assertEquals("新名字", edits.take(old).tasks[0].title)
        // 过了几秒就以电脑为准（比如你又在电脑上改了）
        now += Edits.KEEP
        assertEquals("a", edits.take(old).tasks[0].title)
    }

    @Test fun aFailedEditIsUndoneAndOthersStay() {
        edits.take(old)
        val gone = edits.begin("gone:a", gone("a"))
        edits.begin(change = tagged("b", tagsOf("急, 周五，周五 复查")))
        assertEquals(listOf("b"), edits.show().tasks.map { it.id })
        edits.end(gone, false)
        assertEquals(3, edits.show().tasks.size)
        assertEquals(listOf("急", "周五", "复查"), edits.show().tasks.last().tags)
    }

    @Test fun projectEditsAndMovingTakesTheKidsAlong() {
        edits.take(old)
        edits.begin(change = moved("a", "p2")); edits.begin(change = ordered(listOf("p2", "p1"))); edits.begin(change = projectRenamed("p2", "二二")); edits.begin(change = pinnedAs("task", "b", 9))
        val o = edits.show()
        assertEquals(listOf("p2", "p2", "p1"), o.tasks.map { it.project })
        assertEquals(listOf("二二", "一"), o.sortedProjects().map { it.name })
        assertEquals(9L, o.tasks.last().pinned)
    }

    @Test fun restoringRightAfterDeletingBringsItBack() {
        edits.take(old)
        edits.end(edits.begin("gone:a", gone("a")), true)
        assertEquals(1, edits.show().tasks.size)
        assertEquals(3, edits.drop("gone:a").tasks.size)
        val l = parseTrash(org.json.JSONObject("""{"list":[{"id":"x","title":"旧","project_name":null,"deleted_at":1},{"id":"y","title":"新","project_name":"网店","deleted_at":2}]}"""))
        assertEquals(listOf("y", "x"), l.map { it.id }); assertEquals("", l[1].project)
    }

    private fun part(v: Float): Double = if (v <= 0.03928f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
    private fun lum(c: Color): Double = 0.2126 * part(c.red) + 0.7152 * part(c.green) + 0.0722 * part(c.blue)
    private fun contrast(a: Color, b: Color): Double {
        val x = lum(a) + 0.05
        val y = lum(b) + 0.05
        return maxOf(x, y) / minOf(x, y)
    }

    @Test fun everyLookIsReadable() {
        assertEquals(12, LOOKS.map { it.id }.distinct().size)
        val bad = LOOKS.flatMap { l ->
            listOf("字" to contrast(l.text, l.subtle), "次要" to contrast(l.dim, l.card), "蓝" to contrast(l.blue, l.card), "绿" to contrast(l.green, l.card), "橙" to contrast(l.amber, l.card), "红" to contrast(l.red, l.card), "按钮" to contrast(l.onBlue, l.blue))
                .filter { it.second < 4.5 }.map { "${l.name} ${it.first} ${"%.2f".format(it.second)}" }
        }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun systemUsesTheLastPickedOfEachKind() {
        Looks.choose("paper"); Looks.choose("nord"); Looks.choose(LOOK_SYSTEM)
        Looks.systemDark = true; assertEquals("nord", Looks.now.id)
        Looks.systemDark = false; assertEquals("paper", Looks.now.id)
        assertTrue(inLook("<head></head>", Looks.now).contains("--bg:#e6ddcb"))
    }
}
