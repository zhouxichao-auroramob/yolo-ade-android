package dev.yoloade.mobile

import android.util.Base64
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** 接待子任务的职责名（跟电脑上一样） */
const val RECEPTION_ROLE = "接待"

data class RcReply(val text: String, val pending: Boolean, val mine: Boolean, val at: Long)
data class RcApproval(val text: String, val level: String, val url: String, val stale: Boolean = false, val id: String = "", val group: String = "", val decide: JSONObject? = null,
    /** 主动发出去的消息在等你同意：发给谁 */ val sendTo: String = "", /** 任务页上用：在处理谁的消息 */ val who: String = "")
data class RcDecided(val ok: Boolean, val text: String, val level: String, val at: Long, /** 没先问你就做了的 */ val auto: Boolean = false)
data class RcMsg(
    val id: String, val at: Long, val state: String, val fromOwner: Boolean, val to: String, val sender: String, val senderId: String,
    val group: Boolean, val text: String, val replies: List<RcReply>, val approvals: List<RcApproval>, val decided: List<RcDecided>,
    /** 你在消息卡片上选的：答案、它回答的是哪条 */
    val choice: String = "", val choiceFrom: String = "", val chatId: String = "",
    /** 你让它去办的（交给了主任务），以及是在哪个会话里说的 */ val passed: Boolean = false, val chat: String = "", val chatName: String = "",
    /** 还在处理的：一共做了几步、最近几步（说明, 几点开始, 做完没有） */ val count: Int = 0, val steps: List<Triple<String, Long, Boolean>> = emptyList(),
    val chatTitle: String = "", /** 引用的消息（谁, 内容） */ val quotes: List<Pair<String, String>> = emptyList(),
    /** 发来的图片、视频，和引用的那条里的（电脑上的路径） */ val files: List<String> = emptyList(), val quoteFiles: List<String> = emptyList()
)
data class RcAsk(
    val id: String, val at: Long, val text: String, val why: String, val options: List<Pair<String, String>>, val from: String, val who: String,
    val state: String, val answer: String, val doneAt: Long,
    /** 定完会一起回给对方的；定完交给主任务在办的 */ val reply: String = "", val todo: Boolean = false, /** 去办的是哪个主任务 */ val main: String = "",
    /** 用户当初定的是哪件事（text 是写给 agent 的办事说明）；它说在等什么 */ val topic: String = "", val wait: String = "",
    /** 点过、正在后台发的选项；没发出去的原因 */ val pick: String = "", val err: String = ""
)
data class RcData(
    val name: String, val bot: String, val duty: String, val on: Boolean, val running: Boolean, val err: String,
    val feed: List<RcMsg>, val asks: List<RcAsk>,
    /** 回消息用的模型（老版本电脑不给，就是空的）；own 是单独选过的 */
    val spec: ModelSpec? = null, val own: Boolean = false, /** 登录失效了，点一下重新登录 */ val relogin: Boolean = false,
    /** 能转交给哪几个接待（编号, 名字） */ val targets: List<Pair<String, String>> = emptyList()
)
data class RcPerson(val name: String, val avatar: String, val tag: String = "", val note: String = "")

/** 一条消息后面的一步。kind：pend 先回一句 / done 回复 / me 你亲自回的（这三种在右边）/ note 你定的、办完的、批过的（who 是哪一种，label 是结论，点开看全文） */
data class RcStep(val who: String, val label: String, val text: String, val at: Long, val kind: String, /** note 才有：问的是什么 */ val sub: String = "")
data class RcRow(val id: String, val own: Boolean, val name: String, val place: String, val at: Long, val status: String, val text: String, val steps: List<RcStep>, /** 它正在做的几步 */ val doing: List<Triple<String, Long, Boolean>> = emptyList(), val count: Int = 0, val quotes: List<Pair<String, String>> = emptyList(), val canMove: Boolean = false, val files: List<String> = emptyList(), val quoteFiles: List<String> = emptyList())
/** 要你处理的一件：ask 要你定 / approve 要你批 / sent 转到消息里了 / fyi 告诉你一声 */
data class RcTodo(val kind: String, val id: String, val who: String, val title: String, val why: String, val options: List<Pair<String, String>>, val approval: RcApproval? = null, val reply: String = "", /** 交给主任务办的那件 */ val job: RcAsk? = null, /** 点过的选项；没发出去的原因 */ val pick: String = "", val err: String = "")

/** 一个人一个会话、一个群一个会话，跟电脑上一样。data 只留这个会话的消息和要定的事 */
data class RcChat(val key: String, val name: String, val group: Boolean, val at: Long, val text: String, val wait: Int, val busy: Boolean, val data: RcData, /** 交给主任务、还没有结果的 */ val jobs: List<RcAsk> = emptyList())

/** 交给主任务去办的事现在怎么样：照主任务真实的状态写，不是交出去了就一直写「在办」 */
enum class RcJobState { BUSY, /** 在等别人，不用你管 */ WAIT, ATTN, /** 停着没人办，可以让它接着办 */ STOP }

data class RcJob(val tag: String, val text: String, val state: RcJobState) {
    /** 要你管一下的：等你处理、停着没人办 */
    val stuck get() = state == RcJobState.ATTN || state == RcJobState.STOP
}

internal fun receptionJob(a: RcAsk, ov: Overview, main: Task?, now: Long = System.currentTimeMillis(), pushed: Long = 0): RcJob {
    if (main == null) return RcJob("没办完", "办这件事的主任务已经删了", RcJobState.STOP)
    // 接待自己等你定的，不算主任务停下来等你；一直开着的本地服务不是在办这件事
    val kids = ov.descendants(main.id).filter { it.role != "接待" }
    return when {
        // 它自己说了在等谁：照这句写。它可能正忙着别的事，不拿那件冒充这件的进展
        a.wait.isNotEmpty() -> RcJob("在等", a.wait, RcJobState.WAIT)
        ov.working(main) -> RcJob("在办", if (main.doing.isNotBlank()) "主任务正在做：${main.doing}" else "主任务正在干活", RcJobState.BUSY)
        main.attention.isNotEmpty() || kids.any { it.attention.isNotEmpty() } -> RcJob("等你", "主任务有事要你处理，处理完它接着办", RcJobState.ATTN)
        main.jobCmds.any { !it.service } -> RcJob("在办", "主任务在等后台命令跑完", RcJobState.BUSY)
        kids.any { ov.working(it) || it.jobCmds.any { j -> !j.service } } -> RcJob("在办", "主任务在等子任务做完", RcJobState.BUSY)
        now - maxOf(a.at, pushed) < 60_000 -> RcJob("在办", "刚交给主任务，等它开始", RcJobState.BUSY)
        else -> RcJob("没办完", "主任务停下来了，没说办得怎么样", RcJobState.STOP)
    }
}

/** 真在处理才亮：监听断了、半小时没动静的都不算 */
private fun doing(d: RcData, m: RcMsg, now: Long) = d.running && m.state != "done" && now - maxOf(m.at, m.steps.maxOfOrNull { it.second } ?: 0) < 30 * 60_000L

fun receptionChats(d: RcData, now: Long = System.currentTimeMillis()): List<RcChat> {
    class Box(val key: String, var name: String, val group: Boolean) {
        val who = LinkedHashSet<String>(); val feed = ArrayList<RcMsg>(); val asks = ArrayList<RcAsk>()
        var at = 0L; var text = ""; var wait = 0; var busy = false; val jobs = ArrayList<RcAsk>()
        fun seen(t: Long, s: String) { if (t >= at) { at = t; if (s.isNotBlank()) text = s.replace(Regex("\\s+"), " ").trim() } }
    }
    val byId = d.feed.associateBy { it.id }
    val names = HashMap<String, String>()
    d.feed.forEach { if (it.sender.isNotEmpty()) names[it.senderId] = it.sender }
    d.asks.forEach { a -> byId[a.from]?.let { if (a.who.isNotEmpty() && !it.fromOwner) names.putIfAbsent(it.senderId, a.who) } }
    fun nameOf(m: RcMsg) = m.sender.ifEmpty { names[m.senderId].orEmpty() }.ifEmpty { "同事" }
    // 往群里发的记的是群名，收到的记的是群号：归到同一个会话
    val titles = d.feed.filter { it.group && it.chatId.isNotEmpty() && it.chatTitle.isNotEmpty() }.associate { "g:" + it.chatId to it.chatTitle }
    val chats = LinkedHashMap<String, Box>()
    fun box(key: String, name: String, group: Boolean = false) = chats.getOrPut(key) { Box(key, name, group) }
    fun of(m: RcMsg, deep: Int = 0): Box {
        val src = byId[m.choiceFrom]
        if (src != null && src.id != m.id && deep < 9) return of(src, deep + 1)
        if (m.chat.isNotEmpty() && m.chat != "me") return box(m.chat, m.chatName, m.chat.startsWith("g:"))
        if (m.fromOwner && m.group) (titles.entries.find { it.value == m.to }?.key ?: ("g:" + m.chatId).takeIf { m.to.isEmpty() && m.chatId.isNotEmpty() })?.let { return box(it, "", true) }
        if (m.fromOwner) return if (m.to.isNotEmpty()) box((if (m.group) "g:" else "p:") + m.to, m.to, m.group) else box("me", "你和接待")
        if (m.group) return box("g:" + m.chatId, "", true).also { it.who.add(nameOf(m)) }
        return box("p:" + nameOf(m), nameOf(m))
    }
    d.feed.forEach { m ->
        val h = of(m); h.feed.add(m)
        h.seen(m.at, if (m.choice.isNotEmpty()) "你定了：${m.choice}" else m.text)
        m.replies.forEach { h.seen(if (it.at > 0) it.at else m.at, it.text) }
        h.wait += m.approvals.count { !it.stale }
        if (!m.fromOwner && doing(d, m, now)) h.busy = true
    }
    d.asks.forEach { a ->
        val who = a.who.takeIf { it.isNotEmpty() && it !in setOf("主人", "用户", "你", "同事") }
        val h = byId[a.from]?.let { of(it) } ?: who?.let { w -> chats["p:$w"] ?: chats.values.find { w in it.who } ?: box("p:$w", w) } ?: box("me", "你和接待")
        h.asks.add(a)
        if (a.state != "done") { if (a.todo) h.jobs.add(a) else if (a.state != "fyi" && a.state != "going") h.wait++; h.seen(a.at, a.topic.ifEmpty { a.text }) } else if (h.text.isEmpty()) h.seen(a.at, a.text)
    }
    return chats.values.sortedByDescending { it.at }.map { h ->
        RcChat(h.key, titles[h.key] ?: if (h.group && h.name.isEmpty() && h.who.isEmpty()) "群聊" else if (h.group && h.who.isNotEmpty()) h.who.take(3).joinToString("、") + if (h.who.size > 3) "…" else "" else h.name, h.group, h.at, h.text, h.wait, h.busy, d.copy(feed = h.feed, asks = h.asks), h.jobs)
    }
}

/** 给 AI 判断用的：跟谁在聊、最近几句、有什么等着定（跟电脑上发的一样） */
fun receptionContext(h: RcChat?): JSONObject {
    val o = JSONObject().put("key", h?.key ?: "me").put("asks", JSONArray(h?.data?.asks.orEmpty().filter { it.state == "open" }.map { a -> JSONObject().put("id", a.id).put("text", a.text).put("options", JSONArray(a.options.map { it.first })) }))
    if (h == null || h.key == "me") return o.put("name", "").put("group", false).put("msg", "").put("open", false).put("recent", "")
    val last = h.data.feed.lastOrNull { !it.fromOwner && it.id.startsWith("om_") }
    val lines = h.data.feed.flatMap { m -> listOf(m.at to ((if (m.passed) "（用户对 AI 说）" else if (m.fromOwner) "用户" else m.sender.ifEmpty { h.name }) + "：" + m.text)) + m.replies.map { (if (it.at > 0) it.at else m.at) to "用户：${it.text}" } }.sortedBy { it.first }.takeLast(12)
    return o.put("name", if (h.name == "同事") "" else h.name).put("group", h.group).put("msg", last?.id.orEmpty()).put("open", last != null && last.state != "done").put("recent", lines.joinToString("\n") { it.second.take(400) })
}

/** 从旧到新排好；要你处理的单独拿出来，放在最下面 */
fun receptionRows(d: RcData, now: Long = System.currentTimeMillis()): Pair<List<RcRow>, List<RcTodo>> {
    val ids = d.feed.map { it.id }.toSet()
    val names = HashMap<String, String>()
    d.feed.forEach { if (it.sender.isNotEmpty()) names[it.senderId] = it.sender }
    d.asks.forEach { a -> if (a.who.isNotEmpty()) d.feed.find { it.id == a.from }?.let { names.putIfAbsent(it.senderId, a.who) } }
    fun nameOf(m: RcMsg) = m.sender.ifEmpty { names[m.senderId].orEmpty() }.ifEmpty { "同事" }
    fun asked(a: RcAsk) = listOf(RcStep(if (a.todo) "办完了" else "你定了", a.answer, a.text + if (a.why.isNotEmpty()) "\n${a.why}" else "", if (a.doneAt > 0) a.doneAt else a.at, "note", if (a.todo) "" else a.text))
    val rows = d.feed.filterNot { it.choice.isNotEmpty() && it.choiceFrom in ids || it.text.isBlank() }.map { m ->
        if (m.fromOwner) return@map RcRow(m.id, true, "你", if (m.to.isNotEmpty()) "发给 ${m.to}" else if (m.passed) "让它去办" else if (m.group) "群里" else "跟接待说", m.at, "", m.text, m.replies.map { RcStep(d.bot, "回复", it.text, it.at, "done") }, quotes = m.quotes, canMove = m.id.startsWith("om_") && m.to.isEmpty() && !m.passed, files = m.files, quoteFiles = m.quoteFiles)
        val mine = d.asks.filter { it.from == m.id && it.state == "done" && it.answer.isNotEmpty() }
        val steps = m.replies.map { r -> RcStep(if (r.mine) "你" else d.bot, if (r.mine) "亲自回复" else if (r.pending) "先回了一句" else "", r.text, r.at, if (r.mine) "me" else if (r.pending) "pend" else "done") } +
            mine.flatMap(::asked) +
            (if (mine.isEmpty()) d.feed.filter { it.choiceFrom == m.id && it.choice.isNotEmpty() }.takeLast(1).map { RcStep("你定了", it.choice, "", it.at, "note") } else emptyList()) +
            m.decided.map { RcStep(if (it.auto) "已经做了" else if (it.ok) "你同意了" else "你没同意", it.level.ifEmpty { it.text }, if (it.level.isEmpty()) "" else it.text, it.at, "note") }
        val status = when {
            m.approvals.any { !it.stale } -> "等你批"
            d.asks.any { it.from == m.id && it.state in setOf("open", "sent") && !it.todo } -> "等你定"
            d.asks.any { it.from == m.id && it.state == "open" && it.todo } -> "在办"
            m.state == "done" -> "处理完了"
            doing(d, m, now) -> "处理中"
            else -> "没处理完"
        }
        RcRow(m.id, false, nameOf(m), if (m.group) "群里" else "私聊", m.at, status, m.text, steps.sortedBy { it.at }, m.steps, m.count, m.quotes, m.id.startsWith("om_"), m.files, m.quoteFiles)
    } + d.asks.filter { it.state == "done" && it.answer.isNotEmpty() && it.from !in ids }.map { RcRow(it.id, false, "", "", it.at, "", "", asked(it)) }
    val todo = d.feed.flatMap { m -> grouped(m.approvals).map { RcTodo("approve", it.id.ifEmpty { m.id }, if (it.sendTo.isNotEmpty()) "发给 ${it.sendTo}" else if (m.fromOwner) "" else nameOf(m), approvalWhy(it), it.text, emptyList(), it) } } +
        d.asks.filter { it.state != "done" }.map { a ->
            RcTodo(when { a.state == "going" -> "going"; a.todo -> "job"; a.state == "open" || a.state == "sent" && a.options.isEmpty() -> "ask"; else -> a.state }, a.id, a.who.ifEmpty { d.feed.find { it.id == a.from }?.let(::nameOf).orEmpty() }, a.topic.ifEmpty { a.text }, if (a.todo && a.topic.isEmpty()) "" else a.why, a.options, reply = a.reply, job = a.takeIf { it.todo && it.state != "going" }, pick = if (a.todo) "" else a.pick, err = a.err)
        }
    return rows.sortedBy { it.at } to todo
}

/** 一次要批的几步是一起批的：合成一张，每一步都写出来 */
internal fun grouped(l: List<RcApproval>): List<RcApproval> = l.groupBy { it.group.ifEmpty { it.id + it.text } }.values.map { g ->
    if (g.size == 1) g[0] else g[0].copy(text = g.mapIndexed { i, a -> "${i + 1}. ${a.text}" }.joinToString("\n\n"))
}

private fun JSONObject.s(k: String) = if (isNull(k)) "" else optString(k, "")
private fun <T> JSONArray?.each(f: (JSONObject) -> T): List<T> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }.map(f)

private fun JSONObject.files(): List<String> = optJSONArray("files")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()

/** 图已经摆出来了的，不再写「[图片]」；还没下到的先留着 */
internal fun noPic(t: String, n: Int): String {
    var left = n
    return Regex("\\[(?:图片|视频)[^\\]]*]\\n?").replace(t) { if (left-- > 0) "" else it.value }.trim()
}

internal fun parseApprovals(a: org.json.JSONArray?): List<RcApproval> =
    a.each { RcApproval(it.s("text"), it.s("level"), it.s("url"), it.optBoolean("stale"), it.s("id"), it.s("group"), it.optJSONObject("decide"), it.s("send_to"), it.s("who")) }

/** 卡片上写的那句：为什么要你同意 */
internal fun approvalWhy(a: RcApproval): String =
    if (a.sendTo.isNotEmpty()) "消息里可能有不该外发的内容：${a.level}。同意后马上发出"
    else "处理这条消息时有一步要你同意才能做" + (if (a.level.isNotEmpty()) "：${a.level}" else "") + if (a.stale) "（这条消息已经回完了，不批也不影响）" else ""

fun parseReception(o: JSONObject): RcData = RcData(
    o.s("name"), o.s("bot"), o.s("duty"), o.optBoolean("on"), o.optBoolean("running"), o.s("err"),
    o.optJSONArray("feed").each { m ->
        val c = m.optJSONObject("choice")
        RcMsg(m.s("id"), m.optLong("at"), m.s("state"), m.optBoolean("from_owner"), m.s("to"), m.s("sender"), m.s("sender_id"), m.s("chat_type") == "group",
            m.optJSONArray("texts")?.let { t -> (0 until t.length()).joinToString("\n") { t.optString(it) } }.orEmpty(),
            m.optJSONArray("replies").each { RcReply(it.s("text"), it.optBoolean("pending"), it.optBoolean("mine"), it.optLong("at")) },
            parseApprovals(m.optJSONArray("approvals")),
            m.optJSONArray("decided").each { RcDecided(it.optBoolean("ok"), it.s("text"), it.s("level"), it.optLong("at"), it.optBoolean("auto")) },
            c?.s("answer").orEmpty(), c?.s("from").orEmpty(), m.s("chat_id"), m.optBoolean("passed"), m.s("chat"), m.s("chat_name"),
            m.optInt("count"), m.optJSONArray("steps").each { Triple(it.s("text"), it.optLong("at"), !it.isNull("done")) },
            m.s("chat_title"), m.optJSONArray("quotes").each { it.s("who") to noPic(it.s("text"), it.files().size) }, m.files(), m.optJSONArray("quotes").each { it.files() }.flatten())
    },
    o.optJSONArray("asks").each { a ->
        val e = a.optJSONArray("effects")
        val op = a.optJSONArray("options")
        RcAsk(a.s("id"), a.optLong("at"), a.s("text"), a.s("why"), (0 until (op?.length() ?: 0)).map { op!!.optString(it) to e?.optString(it).orEmpty() }, a.s("from"), a.s("who"), a.s("state"), a.s("answer"), a.optLong("done_at"), a.s("reply"), a.optBoolean("todo"), a.s("main"), a.s("topic"), a.s("wait"), a.s("pick"), a.s("err"))
    },
    o.optJSONObject("spec")?.let { ModelSpec("claude", it.s("model"), it.s("effort")) }, o.optBoolean("own"),
    relogin = o.optBoolean("relogin"), targets = o.optJSONArray("targets").each { it.s("id") to it.s("name") }
)

@Composable
private fun Avatar(name: String, avatar: String, size: Dp) {
    val pic = remember(avatar) {
        runCatching { Base64.decode(avatar.substringAfter("base64,", ""), Base64.DEFAULT).let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap() }.getOrNull()
    }
    if (pic != null) Image(pic, null, Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    else Box(Modifier.size(size).clip(CircleShape).background(Color.hsl((name.fold(7) { n, c -> (n * 31 + c.code) % 360 }).toFloat(), 0.42f, 0.46f)), contentAlignment = Alignment.Center) {
        Text(name.takeLast(1), fontSize = (size.value * 0.44f).sp, color = Color.White)
    }
}

/** 长内容先露几行，点一下展开 */
@Composable
private fun Folded(text: String, color: Color = AdeText, mono: Boolean = false) {
    var open by remember(text) { mutableStateOf(false) }
    // 量出来真被截断了才给「展开全文」；只多出一两行的直接全露出来
    var lines by remember(text) { mutableIntStateOf(0) }
    val long = lines > 8
    Text(text, color = color, fontSize = if (mono) 12.sp else 14.5.sp, lineHeight = if (mono) 17.sp else 22.sp, fontFamily = if (mono) FontFamily.Monospace else null,
        maxLines = if (open) Int.MAX_VALUE else if (long) 6 else 9, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!open && lines <= 8) lines = it.lineCount })
    if (long) Text(if (open) "收起" else "展开全文", color = AdeBlue, fontSize = 12.5.sp, modifier = Modifier.clickable { open = !open }.padding(vertical = 5.dp))
}

@Composable
private fun JobCard(s: MobileState, sub: String, t: RcTodo, ask: RcAsk, job: RcJob, main: Task?, onPushed: () -> Unit, onWrite: () -> Unit) {
    var open by remember(t.id) { mutableStateOf(false) }
    val back = if (ask.from.isEmpty()) "" else "办完自动回给 ${t.who.ifEmpty { "对方" }}"
    val attn = job.state == RcJobState.ATTN
    val note = when {
        main == null || attn -> ""
        job.state == RcJobState.WAIT -> listOf("不用你处理，等到了它会接着办", back).filter { it.isNotEmpty() }.joinToString("，")
        else -> back
    }
    Text(job.text, fontSize = 13.5.sp, lineHeight = 20.sp, color = if (job.stuck) AdeAmber else AdeText)
    if (note.isNotEmpty()) Text(note, fontSize = 12.5.sp, lineHeight = 18.sp, color = AdeDim)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (main != null && job.state == RcJobState.STOP) Pill(if (s.tap.on("rc-push-" + t.id)) "正在提交…" else "让它接着办", primary = true, enabled = !s.working) { s.act("rc-push-" + t.id) { s.receptionAct("reception_push", sub, t.id) { onPushed() } } }
        if (main == null) Pill("我来写结果", onClick = onWrite)
        else Pill(if (attn) "去处理" else "看进展", primary = attn) { s.openTask(main.id) }
        Text(if (open) "收起" else "具体要办什么", color = AdeDim, fontSize = 12.5.sp, maxLines = 1, modifier = Modifier.clickable { open = !open }.padding(vertical = 9.dp))
    }
    if (!open) return
    Text(ask.text, fontSize = 13.sp, lineHeight = 20.sp, color = AdeDim)
    if (main != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill("我来写结果", onClick = onWrite)
        Text("你自己办完了，写一句直接回给对方", fontSize = 12.5.sp, color = AdeDim)
    }
}

private val RcJob.tint get() = when (state) { RcJobState.WAIT -> AdeDim; RcJobState.BUSY -> AdeBlue; else -> AdeAmber }

@Composable
private fun Pill(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Text(text, fontSize = 13.sp, maxLines = 1, color = if (!enabled) AdeDim else if (primary) AdeBg else AdeText,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (primary && enabled) AdeBlue else AdeSubtle).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp))
}

/** 把「同意 / 不同意」发出去，办完说一声 */
@Composable
private fun Deciding(s: MobileState, now: Pair<RcApproval, Boolean>?, end: (RcApproval, Boolean) -> Unit) {
    now?.let { (a, ok) -> key(a.id, ok) { Approver(a.decide!!, ok) { r ->
        end(a, r.isEmpty())
        s.notice = r.ifEmpty { if (a.sendTo.isNotEmpty()) (if (ok) "同意了，正在发出" else "没同意，这条不发") else if (ok) "同意了，接着做" else "没同意，这步不做" }
    } } }
}

/** 任务页：它的接待里等你同意的几步直接摆出来，不用先点进接待 */
@Composable
internal fun ApprovalCards(s: MobileState, task: Task, list: List<RcApproval>) {
    var deciding by remember(task.id) { mutableStateOf<Pair<RcApproval, Boolean>?>(null) }
    Deciding(s, deciding) { a, done -> deciding = null; if (done) s.approved[a.id] = System.currentTimeMillis() }
    list.forEach { a -> key(a.id) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).border(1.dp, AdeAmber.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val who = if (a.sendTo.isNotEmpty()) "发给 ${a.sendTo}" else a.who
            Text("要你批" + if (who.isNotEmpty()) " · $who" else "", fontSize = 12.5.sp, color = AdeAmber)
            Text(approvalWhy(a), fontSize = 14.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, color = AdeText)
            // 全文可能很长：在卡片里滚，不把输入框顶出屏幕
            Column(Modifier.heightIn(max = 180.dp).verticalScroll(androidx.compose.foundation.rememberScrollState())) { Folded(a.text, AdeDim, mono = a.sendTo.isEmpty()) }
            if (a.decide != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill(if (deciding?.first?.id == a.id) "正在提交…" else "同意", primary = true, enabled = deciding == null && s.online) { deciding = a to true }
                Pill(if (a.sendTo.isEmpty()) "不同意" else "不发", enabled = deciding == null && s.online) { deciding = a to false }
            } else Text("到消息里那张卡片上点同意或拒绝", fontSize = 12.5.sp, color = AdeDim)
        }
    } }
}

@Composable
internal fun ColumnScope.Reception(s: MobileState, task: Task) {
    var deciding by remember(task.id) { mutableStateOf<Pair<RcApproval, Boolean>?>(null) }
    val gone = remember(task.id) { mutableStateListOf<String>() } // 刚批完的，先收起
    Deciding(s, deciding) { a, done -> deciding = null; if (done) gone.add(a.id) }
    var target by remember(task.id) { mutableStateOf<Triple<String, String, String>?>(null) } // (reply / ask, 编号, 显示的名字)
    val to = remember(task.id) { mutableStateListOf<RcPerson>() }
    var picking by remember(task.id) { mutableStateOf(false) }
    LaunchedEffect(task.id, s.online) { while (s.online) { s.loadReception(task.id); delay(5000) } }
    val data = s.reception?.takeIf { it.first == task.id }?.second
    // 一人一个会话：没挑过先看等你处理的，没有就看最新的
    val chats = remember(data) { data?.let(::receptionChats).orEmpty() }
    var chatKey by remember(task.id) { mutableStateOf("") }
    val chat = chats.find { it.key == chatKey } ?: chats.find { it.wait > 0 } ?: chats.find { it.key != "me" } ?: chats.firstOrNull()
    // 每个会话各有各的草稿：换会话时把手上的收起来
    val kept = remember(task.id) { HashMap<String, String>() }
    // 没指定给谁：回他、定一件事、还是让它去办，由电脑上的 AI 看着办；拿不准就在输入框上面问一声
    var unsure by remember(task.id) { mutableStateOf("") }
    LaunchedEffect(chat?.key) { if (chat != null) { chatKey = chat.key; target = null; to.clear(); unsure = "" } }
    chat?.data?.feed?.lastOrNull { !it.fromOwner && it.id.startsWith("om_") }?.id?.let { last -> LaunchedEffect(last) { s.receptionRead(task.id, last) } }
    fun say(force: String = "") {
        val text = s.drafts[task.id].orEmpty().trim(); if (text.isEmpty()) return
        s.act("rc/send") { s.receptionSay(task.id, receptionContext(chat), text, force) { ask -> unsure = if (ask) chat?.name.orEmpty() else { kept.remove(chat?.key); "" } } }
    }
    val (rows, todo) = remember(data, chat?.key) { chat?.data?.let(::receptionRows) ?: (emptyList<RcRow>() to emptyList()) }
    // 交给主任务的事照它现在的状态写；刚催过的给它一分钟动起来
    val pushed = remember(task.id) { androidx.compose.runtime.mutableStateMapOf<String, Long>() }
    val mainOf = { a: RcAsk -> s.overview.tasks.find { it.id == a.main } ?: s.overview.tasks.find { it.id == task.parent } }
    val jobNow = { a: RcAsk -> receptionJob(a, s.overview, mainOf(a), pushed = pushed[a.id] ?: 0) }
    val pic = { n: String -> s.people.find { it.name == n }?.avatar.orEmpty() }
    val list = key(task.id) { rememberLazyListState() }
    LaunchedEffect(chat?.key) { list.scrollToItem(0) }
    FollowLatest(list, listOf(rows.lastOrNull()?.id, rows.lastOrNull()?.steps?.size, todo.size))

    if (data != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (data.running) "接待中" else if (data.relogin) data.err.ifEmpty { "登录失效了，收不到新消息" } else if (data.on) "正在接上…" else "没在接待" + if (data.err.isNotEmpty()) "：${data.err}" else "", fontSize = 12.5.sp, color = if (data.running) AdeGreen else if (data.relogin) AdeRed else AdeAmber)
        data.spec?.let { Text(specShortLabel(it, s.overview.models), Modifier.padding(start = 8.dp).clip(RoundedCornerShape(8.dp)).clickable { s.openModelPicker(ModelPickerMode.Reception) }.background(AdeSubtle).padding(horizontal = 8.dp, vertical = 4.dp), fontSize = 12.sp, color = AdeText, maxLines = 1) }
        Text(data.duty, Modifier.weight(1f).padding(horizontal = 10.dp), fontSize = 12.5.sp, color = AdeDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (data.on) "停止" else if (data.relogin) "重新登录" else "开始接待", fontSize = 12.5.sp, color = AdeBlue, modifier = Modifier.clickable(enabled = !s.working) { s.receptionAct("reception_on", task.id, on = !data.on) }.padding(6.dp))
    }
    if (chats.size > 1) androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(chats, key = { it.key }) { h ->
            val on = h.key == chat?.key
            Row(Modifier.widthIn(max = 190.dp).clip(RoundedCornerShape(10.dp)).background(if (on) AdeBlue.copy(alpha = 0.18f) else AdeCard).clickable {
                if (!on) { kept[chat?.key.orEmpty()] = s.drafts[task.id].orEmpty(); chatKey = h.key; picking = false; s.changeDraft(kept[h.key].orEmpty()) }
            }.padding(horizontal = 9.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (h.group) Text("群", Modifier.clip(CircleShape).background(AdeSubtle).padding(horizontal = 6.dp, vertical = 4.dp), fontSize = 11.sp, color = AdeDim) else Avatar(h.name, pic(h.name), 24.dp)
                Text(h.name, Modifier.weight(1f, fill = false), fontSize = 13.5.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (h.wait > 0) Text("${h.wait}", Modifier.clip(CircleShape).background(AdeAmber).padding(horizontal = 6.dp), fontSize = 11.sp, color = AdeBg)
                else if (h.busy) Box(Modifier.size(7.dp).clip(CircleShape).background(AdeBlue))
                else h.jobs.map(jobNow).let { l -> l.find { it.stuck } ?: l.firstOrNull() }?.let { Text(it.tag, fontSize = 11.sp, color = it.tint, maxLines = 1) }
            }
        }
    }
    SelectionContainer(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (rows.isEmpty() && todo.isEmpty()) item("empty") { Text(if (data == null) "在加载…" else "还没有消息", color = AdeDim, fontSize = 14.sp) }
            items(todo.filter { it.approval?.id !in gone }.asReversed(), key = { "t" + it.kind + it.id + it.why.hashCode() }) { t ->
                Column(Modifier.fillMaxWidth().border(1.dp, if (t.kind in setOf("fyi", "job", "going")) AdeBorder else AdeAmber.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    val job = t.job?.let(jobNow)
                    val tag = when (t.kind) { "approve" -> "要你批"; "fyi" -> "告诉你一声"; "job" -> job?.tag ?: "在办"; "going" -> "你定了"; else -> "要你定" }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tag + if (t.who.isNotEmpty()) " · ${t.who}" else "", Modifier.weight(1f), fontSize = 12.5.sp, color = if (t.kind == "fyi" || t.kind == "going") AdeDim else job?.tint ?: AdeAmber)
                        if (job != null) JobIcon(R.drawable.ic_close, "不用办了", !s.working, s.tap.on("rc-" + t.id + "/")) { s.act("rc-" + t.id + "/") { s.receptionAct("reception_answer", task.id, t.id) } }
                    }
                    Text(t.title, fontSize = 15.5.sp, lineHeight = 23.sp, fontWeight = if (t.kind == "fyi" || t.kind == "job") FontWeight.Normal else FontWeight.Medium, color = AdeText)
                    if (t.why.isNotEmpty() && t.kind != "going") Folded(t.why, AdeDim, mono = t.kind == "approve" && t.approval?.sendTo.isNullOrEmpty())
                    if (t.reply.isNotEmpty() && t.kind == "ask") Folded("定完会一起回给对方：${t.reply}", AdeDim)
                    if (t.err.isNotEmpty() && t.kind != "going") Text((if (t.pick.isNotEmpty()) "「${t.pick}」" else "") + "没发出去，再点一次：${t.err}", fontSize = 13.sp, color = AdeAmber)
                    when (t.kind) {
                        "going" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.5.dp, color = AdeBlue)
                            Text((if (t.pick.isNotEmpty()) "已选「${t.pick}」，" else "") + "正在回给对方", fontSize = 13.sp, color = AdeDim)
                        }
                        "approve" -> if (t.approval?.decide != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val mine = deciding?.first?.id == t.approval.id
                            Pill(if (mine) "正在提交…" else "同意", primary = true, enabled = deciding == null) { deciding = t.approval to true }
                            Pill(if (t.approval.sendTo.isEmpty()) "不同意" else "不发", enabled = deciding == null) { deciding = t.approval to false }
                        } else Text("到消息里那张卡片上点同意或拒绝", fontSize = 12.5.sp, color = AdeDim)
                        "sent" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Pill(if (s.tap.on("rc-" + t.id + "/")) "正在提交…" else "不用管", enabled = !s.working) { s.act("rc-" + t.id + "/") { s.receptionAct("reception_answer", task.id, t.id) } }
                            Text("已经转到消息里了，去那边选，选完这里会收起", fontSize = 12.5.sp, color = AdeDim)
                        }
                        "job" -> if (t.job != null && job != null) JobCard(s, task.id, t, t.job, job, mainOf(t.job), { pushed[t.id] = System.currentTimeMillis() }) { target = Triple("ask", t.id, t.title.take(24)); picking = false }
                        "fyi" -> Pill(if (s.tap.on("rc-" + t.id + "/")) "正在提交…" else "知道了", enabled = !s.working) { s.act("rc-" + t.id + "/") { s.receptionAct("reception_answer", task.id, t.id) } }
                        else -> {
                            t.options.forEachIndexed { i, (label, effect) ->
                                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).border(1.dp, AdeBorder, RoundedCornerShape(9.dp)).dimIfOther(s.tap, "rc-" + t.id, label).clickable(enabled = !s.working) { s.act("rc-" + t.id + "/" + label) { s.receptionAct("reception_answer", task.id, t.id, label) } }.padding(horizontal = 13.dp, vertical = 10.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(label, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = AdeText)
                                        if (i == 0 && effect.isNotEmpty()) Text("推荐", fontSize = 11.5.sp, color = AdeBlue)
                                        TapSpinner(s.tap, "rc-" + t.id + "/" + label)
                                    }
                                    if (effect.isNotEmpty()) Text(effect, fontSize = 13.sp, lineHeight = 19.sp, color = AdeDim)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Pill("自己写") { target = Triple("ask", t.id, t.title.take(24)); picking = false }
                                Pill(if (s.tap.on("rc-" + t.id + "/")) "正在提交…" else "不用管", enabled = !s.working) { s.act("rc-" + t.id + "/") { s.receptionAct("reception_answer", task.id, t.id) } }
                            }
                        }
                    }
                }
            }
            // 左边是提问的人，右边是回复
            items(rows.asReversed(), key = { it.id }) { r ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (r.own) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                        StepView(RcStep(r.name, r.place, r.quotes.joinToString("") { "「${it.first}：${it.second}」\n" } + noPic(r.text, r.files.size).ifEmpty { "图片" }, r.at, "me"))
                        Pics(s, r.quoteFiles + r.files)
                        if (r.canMove) MoveIcon(s, task.id, r.id, data?.targets.orEmpty())
                    }
                    else if (r.name.isNotEmpty()) Row(Modifier.fillMaxWidth(0.88f), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Avatar(r.name, pic(r.name), 32.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(r.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                Text("${r.place} · ${formatTime(r.at)}", fontSize = 12.sp, color = AdeDim, maxLines = 1)
                                val job = todo.takeIf { r.status == "在办" }?.firstNotNullOfOrNull { it.job?.takeIf { a -> a.from == r.id } }?.let(jobNow)
                                if (r.status != "处理完了") Text(job?.tag ?: r.status, fontSize = 12.sp, maxLines = 1, color = if (job != null) job.tint else if (r.status == "处理中" || r.status == "在办") AdeBlue else if (r.status == "没处理完") AdeDim else AdeAmber)
                                Text("回复", fontSize = 12.5.sp, color = AdeBlue, maxLines = 1, modifier = Modifier.clickable { target = Triple("reply", r.id, r.name); picking = false }.padding(4.dp))
                                if (r.canMove) MoveIcon(s, task.id, r.id, data?.targets.orEmpty())
                            }
                            Column(Modifier.clip(RoundedCornerShape(4.dp, 12.dp, 12.dp, 12.dp)).background(AdeCard).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                r.quotes.forEach { (who, text) -> Folded("$who：$text", AdeDim) }
                                Pics(s, r.quoteFiles + r.files)
                                noPic(r.text, r.files.size).let { if (it.isNotEmpty()) Folded(it) }
                            }
                        }
                    }
                    r.steps.forEach { StepView(it) }
                    if (r.doing.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(start = 41.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("它做到第 ${r.count} 步", fontSize = 12.sp, color = AdeBlue)
                        r.doing.forEach { (text, _, done) -> Text(text, fontSize = 12.5.sp, lineHeight = 18.sp, color = if (done) AdeDim else AdeText, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }

    // 输入框：这句话给谁，一直写在上面
    val draft = s.drafts[task.id].orEmpty()
    val at = Regex("(^|\\s)@@([^\\s@「」]{0,40})$").find(draft)
    val q = at?.groupValues?.get(2).orEmpty()
    val choosing = picking || at != null
    LaunchedEffect(choosing, q) { if (choosing || s.people.isEmpty()) { if (q.isNotEmpty()) delay(250); s.loadPeople(q) } }
    // 重新登录要贴的新凭证
    s.detail?.secrets.orEmpty().forEach { j -> key(j.id) {
        val group = Tap.CARD + "secret" + j.id
        SecretCard(j, s.working || !s.online, s.tap, group, group in s.foldedCards, { s.foldCard(group) }) { text ->
            s.act(group + if (text == null) "/no" else "/go") { s.answerSecret(task.id, j.id, text) }
        }
    } }
    HorizontalDivider(color = AdeBorder.copy(alpha = 0.45f))
    if (choosing) Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).background(AdeCard).padding(vertical = 4.dp)) {
        Text(if (q.isEmpty()) "常联系的；要找别人，在下面输入 @@名字" else "找「$q」", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), fontSize = 12.sp, color = AdeDim)
        val found = if (q.isEmpty()) s.people else s.found.takeIf { it.first == q }?.second
        if (found == null) Text("在搜…", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = AdeDim)
        else if (found.isEmpty()) Text(if (q.isEmpty()) "还没有常联系的人" else "没找到", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), fontSize = 13.sp, color = AdeDim)
        LazyColumn { items(found.orEmpty(), key = { it.name }) { p ->
            Row(Modifier.fillMaxWidth().clickable {
                target = null; picking = false
                if (to.none { it.name == p.name }) to.add(p)
                if (at != null) s.changeDraft(draft.substring(0, at.range.first) + at.groupValues[1])
            }.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Avatar(p.name, p.avatar, 28.dp); Text(p.name, Modifier.weight(1f, fill = false), fontSize = 15.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                listOf(p.tag, p.note).filter { it.isNotEmpty() }.joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 12.sp, color = AdeDim, maxLines = 1) }
            }
        } }
    }
    Column(Modifier.fillMaxWidth().background(AdeBg).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val t = target
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(if (t != null) (if (t.first == "ask") "你的决定：${t.third}" else "回复 ${t.third}") else if (unsure.isNotEmpty()) "这句是" else if (to.isEmpty()) "" else "发给 " + to.joinToString("、") { it.name },
                    fontSize = 13.sp, color = if (t == null && to.isEmpty()) AdeDim else AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (t != null || to.isNotEmpty()) Text("✕", fontSize = 13.sp, color = AdeDim, modifier = Modifier.clickable { if (target != null) target = null else to.clear() }.padding(horizontal = 10.dp, vertical = 4.dp))
            }
            if (t == null && unsure.isNotEmpty()) { Pill("回给 $unsure", enabled = !s.working) { say("them") }; Pill("让它去办", enabled = !s.working) { say("agent") } }
            Text("选人", fontSize = 13.sp, color = AdeBlue, modifier = Modifier.clickable { target = null; picking = !picking }.padding(6.dp))
        }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val scope = rememberCoroutineScope()
        val voice = remember(task.id) { VoiceInput(ctx, scope) }
        DisposableEffect(task.id) { onDispose { voice.cancel() } }
        var voiceCancel by remember { mutableStateOf(false) }
        if (voice.listening) VoiceCapsule(if (voice.converting) voice.text else "", voice.level, voiceCancel)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(draft, { s.changeDraft(it); unsure = "" }, Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(AdeCard).padding(horizontal = 13.dp, vertical = 11.dp), maxLines = 6,
                textStyle = TextStyle(color = AdeText, fontSize = 15.5.sp, lineHeight = 22.sp), cursorBrush = SolidColor(AdeBlue),
                decorationBox = { inner -> Box { if (draft.isEmpty()) Text(if (chat == null || chat.key == "me") "想让它办什么？@@ 选人" else "回 ${chat.name}，或让它去办事", color = AdeDim, fontSize = 15.5.sp); inner() } })
            DictateButton(s, task.id, voice) { voiceCancel = it }
            Pill(if (s.tap.on("rc/send")) "正在发…" else "发送", primary = true, enabled = s.online && !s.working && draft.isNotBlank()) {
                val t = target
                when {
                    t != null -> s.act("rc/send") { s.receptionAct(if (t.first == "ask") "reception_answer" else "reception_reply", task.id, t.second, draft.trim(), clear = true) { target = null; kept.remove(chat?.key) } }
                    to.isEmpty() -> say()
                    // 有人没发到：发到了的先去掉，再点一次不会重发
                    else -> s.act("rc/send") { s.receptionSend(task.id, to.map { it.name }, draft.trim()) { n -> to.removeAll { it.name == n } } }
                }
            }
        }
    }
}

/** 分错了：转给另一个接待，这边就不再回了 */
@Composable
private fun MoveIcon(s: MobileState, sub: String, id: String, targets: List<Pair<String, String>>) {
    if (targets.isEmpty()) return
    var open by remember(id) { mutableStateOf(false) }
    Box {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = !s.working, onClickLabel = "转交给别的接待") { open = true }, contentAlignment = Alignment.Center) {
            if (s.tap.on("rc-mv/$id")) androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), color = AdeBlue, strokeWidth = 2.dp)
            else androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_forward), "转交给别的接待", Modifier.size(16.dp), tint = AdeDim)
        }
        androidx.compose.material3.DropdownMenu(open, { open = false }, containerColor = AdeCard) {
            Text("转交给", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp, color = AdeDim)
            targets.forEach { (to, name) ->
                androidx.compose.material3.DropdownMenuItem(text = { Text(name, color = AdeText, fontSize = 14.5.sp) }, onClick = { open = false; s.act("rc-mv/$id") { s.receptionAct("reception_move", sub, id, to) } })
            }
        }
    }
}

/** 发来的图、视频：点一下看大图 / 播放 */
@Composable
private fun Pics(s: MobileState, files: List<String>) = files.forEach { p ->
    if (isVideoPath(p)) ChatVideo(p, false, false, { s.loadPoster(it) }) { LocalFiles.open?.invoke(it) }
    else ChatImage(p, "图片", false, { path, size -> s.loadImage(path, size) }) { s.picture = it }
}

@Composable
private fun JobIcon(icon: Int, name: String, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = enabled, onClickLabel = name, onClick = onClick), contentAlignment = Alignment.Center) {
        if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), color = AdeBlue, strokeWidth = 2.dp)
        else androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(icon), name, Modifier.size(17.dp), tint = AdeDim)
    }
}

@Composable
private fun StepView(x: RcStep) {
    // 你定的、办完的、批过的：跟右边的回复对齐，结论在前、问的是什么在下面；点开看全文
    if (x.kind == "note") {
        var open by remember(x) { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Row(Modifier.fillMaxWidth(0.88f).clickable { open = !open }.padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("✓", fontSize = 12.5.sp, lineHeight = 19.sp, color = AdeGreen)
                Column(Modifier.weight(1f)) {
                    val lines = if (open) Int.MAX_VALUE else 1
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(x.who, fontSize = 12.5.sp, lineHeight = 19.sp, color = AdeDim, maxLines = 1)
                        Text(if (open) x.label else x.label.replace(Regex("\\s+"), " "), fontSize = 12.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium, color = AdeText, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    val more = if (open) x.text else x.sub.replace(Regex("\\s+"), " ")
                    if (more.isNotEmpty()) Text(more, fontSize = 12.sp, lineHeight = 18.sp, color = AdeDim, maxLines = lines, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        return
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(Modifier.fillMaxWidth(0.88f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(listOf(x.who, x.label, if (x.at > 0) formatTime(x.at) else "").filter { it.isNotEmpty() }.joinToString(" · "), fontSize = 12.sp, color = AdeDim)
            val shape = RoundedCornerShape(12.dp, 4.dp, 12.dp, 12.dp)
            Column(Modifier.clip(shape).then(if (x.kind == "pend") Modifier.border(1.dp, AdeBorder, shape) else Modifier.background((if (x.kind == "me") AdeBlue else AdeGreen).copy(alpha = 0.15f))).padding(12.dp)) {
                Folded(x.text, if (x.kind == "pend") AdeDim else AdeText)
            }
        }
    }
}
