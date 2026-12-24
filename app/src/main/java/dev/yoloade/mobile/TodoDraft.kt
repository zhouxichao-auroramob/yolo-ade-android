package dev.yoloade.mobile

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap

internal val REPLY_TAIL_RE = Regex("(?:回复?|答|reply(?: with)?)\\s*[：:]?\\s*[「“\"].*$", RegexOption.IGNORE_CASE)

/** 「要你做的」卡片上选了、写了还没发的。它又出了新回复、问题换了一版，就搬到新卡片里对应的那一条（和 Mac 一致） */
class TodoDraft(
    val key: String,
    val at: Long,
    val items: List<TodoItem>,
    val slots: List<TodoSlot>,
    /** 每一条固定的编号：换版后还是同一件事就沿用，正在打字的框不会丢光标 */
    val uids: List<String>,
    val picks: SnapshotStateMap<String, String> = mutableStateMapOf(),
    val notes: SnapshotStateMap<String, String> = mutableStateMapOf(),
    val atts: SnapshotStateList<String> = mutableStateListOf(),
    val expanded: SnapshotStateList<Int> = mutableStateListOf(),
    var sent: Boolean = false
) {
    fun hasContent() = picks.isNotEmpty() || notes.values.any { it.isNotBlank() }
}

data class TodoSlot(val k: String, val item: TodoItem, val opts: List<String>?)

/** 卡片上每一处能答的地方，和 TodoCard 画的一致 */
fun todoSlots(items: List<TodoItem>, messages: List<Line>): List<TodoSlot> = items.flatMapIndexed { i, it ->
    val slot = { k: String, x: TodoItem -> TodoSlot(k, x, optsOf(x)?.map { o -> o.value }) }
    val choice = tagOf(it.text).let { t -> t == "单选" || t == "choice" }
    val qs = if (choice || it.was) emptyList() else it.subs.filter { q -> replyOpts(q) != null }
    val prev = if (qs.isEmpty() && !it.was) earlierQs(it.text, messages) else null
    when {
        it.was -> listOf(slot("$i", it))
        prev != null -> prev.items.mapIndexed { j, p -> slot("$i:$j", p) }
        qs.isNotEmpty() -> it.subs.mapIndexedNotNull { j, q -> if (replyOpts(q) == null) null else slot("$i-$j", TodoItem(it.number, q, emptyList())) }
        optsOf(it) == null && isNotice(it.text) -> emptyList()
        else -> listOf(slot("$i", it))
    }
}

private fun askCore(t: String) = untag(t).replace(Regex(REPLY_TAIL_RE.pattern, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
    .replace(Regex("[\\s\\p{P}\\p{S}]+"), "").lowercase()

/** 两句问的是不是同一件事：两个字两个字地比 */
internal fun askLike(a: String, b: String): Double {
    val x = askCore(a).ifEmpty { a.trim() }
    val y = askCore(b).ifEmpty { b.trim() }
    if (x == y) return 1.0
    val p = x.windowed(2).groupingBy { it }.eachCount()
    val q = y.windowed(2).groupingBy { it }.eachCount()
    return 2.0 * p.entries.sumOf { minOf(it.value, q[it.key] ?: 0) } / maxOf(1, x.length + y.length - 2)
}

/** replied：之后你已经回过它了，新的一版里没有的那几条就不留 */
fun carryTodo(old: TodoDraft, key: String, at: Long, items: List<TodoItem>, messages: List<Line>, replied: Boolean): TodoDraft {
    val slots = todoSlots(items, messages)
    val mine = old.slots.filter { old.picks[it.k] != null || !old.notes[it.k].isNullOrBlank() }
    val map = mutableMapOf<String, TodoSlot>()
    val used = mutableSetOf<String>()
    mine.flatMap { s -> slots.map { n -> Triple(s, n, askLike(s.item.text, n.item.text)) } }.filter { it.third >= .6 }
        .sortedByDescending { it.third }.forEach { (s, n) -> if (s.k !in map && used.add(n.k)) map[s.k] = n }
    val all = items.toMutableList()
    val uids = items.indices.map { "$key#$it" }.toMutableList()
    val picks = mutableStateMapOf<String, String>()
    val notes = mutableStateMapOf<String, String>()
    val expanded = mutableStateListOf<Int>()
    val oldUid = { k: String -> old.uids[k.split('-', ':')[0].toInt()] }
    val bare = { v: String -> v.replace(Regex("^\\d+(?=[A-Za-z])"), "") }
    for (s in mine) {
        val v = old.picks[s.k]
        val note = old.notes[s.k].orEmpty()
        val n = map[s.k]
        val k: String
        if (n == null) {
            if (replied) continue
            k = "${all.size}"
            all += s.item.copy(was = true)
            uids += if (oldUid(s.k) in uids) "$key#$k" else oldUid(s.k)
            if (v != null) picks[k] = v
        } else {
            k = n.k
            val to = if (v == null || v == TODO_OTHER) v else n.opts?.find { it == v } ?: n.opts?.find { bare(it) == bare(v) }
            // 原来选的那个没有了、但写了字：算「其他」，字留着
            if (n.opts != null) (to ?: TODO_OTHER.takeIf { note.isNotBlank() })?.let { picks[k] = it }
            val row = k.split('-', ':')[0].toInt()
            if (':' in k && row !in expanded) expanded += row
            if (oldUid(s.k) !in uids) uids[row] = oldUid(s.k)
        }
        if (note.isNotBlank()) notes[k] = note
    }
    val atts = mutableStateListOf<String>().apply { addAll(old.atts) }
    return TodoDraft(key, at, all, todoSlots(all, messages), uids, picks, notes, atts, expanded)
}

/** 按任务记着：切到别的任务再回来、滚出屏幕再滚回来都在 */
object TodoDrafts {
    private val byTask = mutableMapOf<String, TodoDraft>()

    private fun isAdeNote(x: Line) = (x.role != "user" && x.role != "assistant") || (x.role == "user" && Regex("^\\s*(\\[ADE · |（ADE )").containsMatchIn(x.text))
    private fun replied(d: TodoDraft, messages: List<Line>) = messages.any { it.role == "user" && !isAdeNote(it) && it.at > d.at }

    fun open(model: TodoCardModel.Form, messages: List<Line>): TodoDraft {
        val task = model.key.substringBefore(':')
        val old = byTask[task]
        if (old?.key == model.key) return old
        val at = messages.lastOrNull { !isAdeNote(it) }?.at ?: 0L
        val back = old != null && replied(old, messages)
        val d = if (old != null && old.hasContent() && !(old.sent && back)) carryTodo(old, model.key, at, model.items, messages, back)
        else TodoDraft(model.key, at, model.items, todoSlots(model.items, messages), model.items.indices.map { "${model.key}#$it" })
        byTask[task] = d
        return d
    }

    /** 它的新回复没再提那几件事，你答了一半还没发：那张卡片接着留着 */
    fun stay(task: Task, messages: List<Line>, hiddenKeys: Collection<String>, sending: Boolean): TodoCardModel? {
        if (sending || task.parent.isNotEmpty()) return null
        val d = byTask[task.id.take(8)] ?: return null
        if (!d.hasContent() || d.key in hiddenKeys || messages.lastOrNull { !isAdeNote(it) }?.role != "assistant" || replied(d, messages)) return null
        return TodoCardModel.Form(d.key, d.items, "")
    }

    fun drop(key: String) { byTask.values.removeAll { it.key == key } }
}

/** 提问卡上选了一半的：切走再回来还在 */
class AskDraft {
    val single = mutableStateMapOf<Int, Int>()
    val multi = mutableStateMapOf<Int, Set<Int>>()
    val text = mutableStateMapOf<Int, String>()
    val atts = mutableStateListOf<String>()

    companion object {
        private val byTool = mutableMapOf<String, AskDraft>()
        fun of(tool: String) = byTool.getOrPut(tool) { AskDraft() }
    }
}
