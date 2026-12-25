package dev.yoloade.mobile

/**
 * 改名、归档、移动、置顶这些：先在手机上改好，再告诉电脑，不等它回话。
 * 电脑推来的列表可能是改之前的：没存好、或者刚存好几秒内的改动，再盖上去一次，免得闪回去。
 */
internal class Edits(private val clock: () -> Long = System::currentTimeMillis) {
    class Edit(val key: String, val change: (Overview) -> Overview) { var doneAt = 0L }

    private val list = mutableListOf<Edit>()
    private var base = Overview(emptyList(), emptyList())

    /** 电脑推来新的列表 */
    fun take(o: Overview): Overview { base = o; return show() }

    fun show(): Overview {
        list.removeAll { it.doneAt > 0L && clock() - it.doneAt > KEEP }
        return list.fold(base) { o, e -> e.change(o) }
    }

    fun begin(key: String = "", change: (Overview) -> Overview) = Edit(key, change).also { list += it }

    /** 刚删掉又恢复：别再盖着「没了」 */
    fun drop(key: String): Overview { list.removeAll { it.key == key }; return show() }

    /** 存好了就再盖几秒；没存上就撤掉 */
    fun end(e: Edit, ok: Boolean) { if (ok) e.doneAt = clock() else list -= e }

    fun clear() { list.clear(); base = Overview(emptyList(), emptyList()) }

    companion object { const val KEEP = 8_000L }
}

private fun Overview.tasks(f: (Task) -> Task?) = copy(tasks = tasks.mapNotNull(f))

internal fun renamed(id: String, name: String): (Overview) -> Overview = { o -> o.tasks { if (it.id == id) it.copy(title = name) else it } }
internal fun tagged(id: String, tags: List<String>): (Overview) -> Overview = { o -> o.tasks { if (it.id == id) it.copy(tags = tags) else it } }
/** 归档、删掉：任务和它派出去的一起从列表里拿走 */
internal fun gone(id: String): (Overview) -> Overview = { o -> o.tasks { t -> t.takeIf { it.id != id && it.parent != id } } }
internal fun moved(id: String, project: String): (Overview) -> Overview = { o -> o.tasks { if (it.id == id || it.parent == id) it.copy(project = project) else it } }
internal fun pinnedAs(kind: String, id: String, at: Long): (Overview) -> Overview = { o ->
    if (kind == "project") o.copy(projects = o.projects.map { if (it.id == id) it.copy(pinned = at) else it })
    else o.tasks { if (it.id == id) it.copy(pinned = at) else it }
}
internal fun projectRenamed(id: String, name: String): (Overview) -> Overview = { o -> o.copy(projects = o.projects.map { if (it.id == id) it.copy(name = name) else it }) }
internal fun ordered(ids: List<String>): (Overview) -> Overview = { o -> o.copy(projects = o.projects.map { p -> ids.indexOf(p.id).let { if (it < 0) p else p.copy(order = it) } }) }

internal fun tagsOf(typed: String) = typed.split(Regex("[\\s,，]+")).filter { it.isNotBlank() }.distinct()
