package dev.yoloade.mobile

import android.util.Base64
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
data class RcApproval(val text: String, val level: String, val url: String, val stale: Boolean = false, val id: String = "", val group: String = "", val decide: JSONObject? = null)
data class RcDecided(val ok: Boolean, val text: String, val level: String, val at: Long, /** 没先问你就做了的 */ val auto: Boolean = false)
data class RcMsg(
    val id: String, val at: Long, val state: String, val fromOwner: Boolean, val to: String, val sender: String, val senderId: String,
    val group: Boolean, val text: String, val replies: List<RcReply>, val approvals: List<RcApproval>, val decided: List<RcDecided>,
    /** 你在消息卡片上选的：答案、它回答的是哪条 */
    val choice: String = "", val choiceFrom: String = ""
)
data class RcAsk(
    val id: String, val at: Long, val text: String, val why: String, val options: List<Pair<String, String>>, val from: String, val who: String,
    val state: String, val answer: String, val doneAt: Long
)
data class RcData(
    val name: String, val bot: String, val duty: String, val on: Boolean, val running: Boolean, val err: String,
    val feed: List<RcMsg>, val asks: List<RcAsk>
)
data class RcPerson(val name: String, val avatar: String)

/** 一条消息后面的一步。kind：pend 先回一句 / done 回复 / me 你亲自回的（这三种在右边）/ note 问你、你定、你批的（中间一行小字，点开看全文） */
data class RcStep(val who: String, val label: String, val text: String, val at: Long, val kind: String)
data class RcRow(val id: String, val own: Boolean, val name: String, val place: String, val at: Long, val status: String, val text: String, val steps: List<RcStep>)
/** 要你处理的一件：ask 要你定 / approve 要你批 / sent 转到消息里了 / fyi 告诉你一声 */
data class RcTodo(val kind: String, val id: String, val who: String, val title: String, val why: String, val options: List<Pair<String, String>>, val approval: RcApproval? = null)

/** 从旧到新排好；要你处理的单独拿出来，放在最下面 */
fun receptionRows(d: RcData): Pair<List<RcRow>, List<RcTodo>> {
    val ids = d.feed.map { it.id }.toSet()
    val names = HashMap<String, String>()
    d.feed.forEach { if (it.sender.isNotEmpty()) names[it.senderId] = it.sender }
    d.asks.forEach { a -> if (a.who.isNotEmpty()) d.feed.find { it.id == a.from }?.let { names.putIfAbsent(it.senderId, a.who) } }
    fun nameOf(m: RcMsg) = m.sender.ifEmpty { names[m.senderId].orEmpty() }.ifEmpty { "同事" }
    fun short(t: String) = t.lineSequence().first().let { if (it.length > 24) it.take(24) + "…" else it }
    fun asked(a: RcAsk) = listOf(RcStep("", "问了你：${short(a.text)} → 你定了：${short(a.answer)}", a.text + if (a.why.isNotEmpty()) "\n${a.why}" else "", if (a.doneAt > 0) a.doneAt else a.at, "note"))
    val rows = d.feed.filterNot { it.choice.isNotEmpty() && it.choiceFrom in ids || it.text.isBlank() }.map { m ->
        if (m.fromOwner) return@map RcRow(m.id, true, "你", if (m.to.isNotEmpty()) "发给 ${m.to}" else "跟接待说", m.at, "", m.text, m.replies.map { RcStep(d.bot, "回复", it.text, it.at, "done") })
        val mine = d.asks.filter { it.from == m.id && it.state == "done" && it.answer.isNotEmpty() }
        val steps = m.replies.map { r -> RcStep(if (r.mine) "你" else d.bot, if (r.mine) "亲自回复" else if (r.pending) "先回了一句" else "", r.text, r.at, if (r.mine) "me" else if (r.pending) "pend" else "done") } +
            mine.flatMap(::asked) +
            (if (mine.isEmpty()) d.feed.filter { it.choiceFrom == m.id && it.choice.isNotEmpty() }.takeLast(1).map { RcStep("", "你定了：${short(it.choice)}", it.choice, it.at, "note") } else emptyList()) +
            m.decided.map { RcStep("", (if (it.auto) "已经做了" else if (it.ok) "你同意了" else "你没同意") + "：" + it.level.ifEmpty { short(it.text) }, it.text, it.at, "note") }
        val status = when {
            m.approvals.any { !it.stale } -> "等你批"
            d.asks.any { it.from == m.id && it.state in setOf("open", "sent") } -> "等你定"
            m.state == "done" -> "处理完了"
            else -> "处理中"
        }
        RcRow(m.id, false, nameOf(m), if (m.group) "群里" else "私聊", m.at, status, m.text, steps.sortedBy { it.at })
    } + d.asks.filter { it.state == "done" && it.answer.isNotEmpty() && it.from !in ids }.map { RcRow(it.id, false, "", "", it.at, "", "", asked(it)) }
    val todo = d.feed.flatMap { m -> grouped(m.approvals).map { RcTodo("approve", it.id.ifEmpty { m.id }, if (m.fromOwner) "" else nameOf(m), "处理这条消息时有一步要你同意才能做" + (if (it.level.isNotEmpty()) "：${it.level}" else "") + if (it.stale) "（这条消息已经回完了，不批也不影响）" else "", it.text, emptyList(), it) } } +
        d.asks.filter { it.state != "done" }.map { a ->
            RcTodo(when { a.state == "open" || a.state == "sent" && a.options.isEmpty() -> "ask"; else -> a.state }, a.id, a.who.ifEmpty { d.feed.find { it.id == a.from }?.let(::nameOf).orEmpty() }, a.text, a.why, a.options)
        }
    return rows.sortedBy { it.at } to todo
}

/** 一次要批的几步是一起批的：合成一张，每一步都写出来 */
internal fun grouped(l: List<RcApproval>): List<RcApproval> = l.groupBy { it.group.ifEmpty { it.id + it.text } }.values.map { g ->
    if (g.size == 1) g[0] else g[0].copy(text = g.mapIndexed { i, a -> "${i + 1}. ${a.text}" }.joinToString("\n\n"))
}

private fun JSONObject.s(k: String) = if (isNull(k)) "" else optString(k, "")
private fun <T> JSONArray?.each(f: (JSONObject) -> T): List<T> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }.map(f)

fun parseReception(o: JSONObject): RcData = RcData(
    o.s("name"), o.s("bot"), o.s("duty"), o.optBoolean("on"), o.optBoolean("running"), o.s("err"),
    o.optJSONArray("feed").each { m ->
        val c = m.optJSONObject("choice")
        RcMsg(m.s("id"), m.optLong("at"), m.s("state"), m.optBoolean("from_owner"), m.s("to"), m.s("sender"), m.s("sender_id"), m.s("chat_type") == "group",
            m.optJSONArray("texts")?.let { t -> (0 until t.length()).joinToString("\n") { t.optString(it) } }.orEmpty(),
            m.optJSONArray("replies").each { RcReply(it.s("text"), it.optBoolean("pending"), it.optBoolean("mine"), it.optLong("at")) },
            m.optJSONArray("approvals").each { RcApproval(it.s("text"), it.s("level"), it.s("url"), it.optBoolean("stale"), it.s("id"), it.s("group"), it.optJSONObject("decide")) },
            m.optJSONArray("decided").each { RcDecided(it.optBoolean("ok"), it.s("text"), it.s("level"), it.optLong("at"), it.optBoolean("auto")) },
            c?.s("answer").orEmpty(), c?.s("from").orEmpty())
    },
    o.optJSONArray("asks").each { a ->
        val e = a.optJSONArray("effects")
        val op = a.optJSONArray("options")
        RcAsk(a.s("id"), a.optLong("at"), a.s("text"), a.s("why"), (0 until (op?.length() ?: 0)).map { op!!.optString(it) to e?.optString(it).orEmpty() }, a.s("from"), a.s("who"), a.s("state"), a.s("answer"), a.optLong("done_at"))
    }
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
    val long = text.length > 220 || text.count { it == '\n' } > 6
    Text(text, color = color, fontSize = if (mono) 12.sp else 14.5.sp, lineHeight = if (mono) 17.sp else 22.sp, fontFamily = if (mono) FontFamily.Monospace else null,
        maxLines = if (long && !open) 6 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
    if (long) Text(if (open) "收起" else "展开全文", color = AdeBlue, fontSize = 12.5.sp, modifier = Modifier.clickable { open = !open }.padding(vertical = 5.dp))
}

@Composable
private fun Pill(text: String, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Text(text, fontSize = 13.sp, maxLines = 1, color = if (!enabled) AdeDim else if (primary) AdeBg else AdeText,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (primary && enabled) AdeBlue else AdeSubtle).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp))
}

@Composable
internal fun ColumnScope.Reception(s: MobileState, task: Task) {
    var deciding by remember(task.id) { mutableStateOf<Pair<RcApproval, Boolean>?>(null) }
    val gone = remember(task.id) { mutableStateListOf<String>() } // 刚批完的，先收起
    deciding?.let { (a, ok) -> key(a.id, ok) { Approver(a.decide!!, ok) { r ->
        deciding = null
        if (r.isEmpty()) gone.add(a.id)
        s.notice = r.ifEmpty { if (ok) "同意了，接着做" else "没同意，这步不做" }
    } } }
    var target by remember(task.id) { mutableStateOf<Triple<String, String, String>?>(null) } // (reply / ask, 编号, 显示的名字)
    val to = remember(task.id) { mutableStateListOf<RcPerson>() }
    var picking by remember(task.id) { mutableStateOf(false) }
    LaunchedEffect(task.id, s.online) { while (s.online) { s.loadReception(task.id); delay(5000) } }
    val data = s.reception?.takeIf { it.first == task.id }?.second
    val (rows, todo) = remember(data) { data?.let(::receptionRows) ?: (emptyList<RcRow>() to emptyList()) }
    val pic = { n: String -> s.people.find { it.name == n }?.avatar.orEmpty() }
    val list = key(task.id) { rememberLazyListState() }
    // 列表倒着排：第 0 个就是最下面。正看着最新的才跟过去，往上翻着看旧的不打断
    LaunchedEffect(rows.lastOrNull()?.id, rows.lastOrNull()?.steps?.size, todo.size) { if (list.firstVisibleItemIndex < 2) list.scrollToItem(0) }

    if (data != null) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (data.running) "接待中" else if (data.on) "正在接上…" else "没在接待" + if (data.err.isNotEmpty()) "：${data.err}" else "", fontSize = 12.5.sp, color = if (data.running) AdeGreen else AdeAmber)
        Text(data.duty, Modifier.weight(1f).padding(horizontal = 10.dp), fontSize = 12.5.sp, color = AdeDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (data.on) "停止" else "开始接待", fontSize = 12.5.sp, color = AdeBlue, modifier = Modifier.clickable(enabled = !s.working) { s.receptionAct("reception_on", task.id, on = !data.on) }.padding(6.dp))
    }
    SelectionContainer(Modifier.weight(1f)) {
        LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (rows.isEmpty() && todo.isEmpty()) item("empty") { Text(if (data == null) "在加载…" else "还没有消息", color = AdeDim, fontSize = 14.sp) }
            items(todo.filter { it.approval?.id !in gone }.asReversed(), key = { "t" + it.kind + it.id + it.why.hashCode() }) { t ->
                Column(Modifier.fillMaxWidth().border(1.dp, if (t.kind == "fyi") AdeBorder else AdeAmber.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    val tag = when (t.kind) { "approve" -> "要你批"; "fyi" -> "告诉你一声"; else -> "要你定" }
                    Text(tag + if (t.who.isNotEmpty()) " · ${t.who}" else "", fontSize = 12.5.sp, color = if (t.kind == "fyi") AdeDim else AdeAmber)
                    Text(t.title, fontSize = 15.5.sp, lineHeight = 23.sp, fontWeight = if (t.kind == "fyi") FontWeight.Normal else FontWeight.Medium, color = AdeText)
                    if (t.why.isNotEmpty()) Folded(t.why, AdeDim, mono = t.kind == "approve")
                    when (t.kind) {
                        "approve" -> if (t.approval?.decide != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val mine = deciding?.first?.id == t.approval.id
                            Pill(if (mine) "正在提交…" else "同意", primary = true, enabled = deciding == null) { deciding = t.approval to true }
                            Pill("不同意", enabled = deciding == null) { deciding = t.approval to false }
                        } else Text("到消息里那张卡片上点同意或拒绝", fontSize = 12.5.sp, color = AdeDim)
                        "sent" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Pill(if (s.tap.on("rc-" + t.id + "/")) "正在提交…" else "不用管", enabled = !s.working) { s.act("rc-" + t.id + "/") { s.receptionAct("reception_answer", task.id, t.id) } }
                            Text("已经转到消息里了，去那边选，选完这里会收起", fontSize = 12.5.sp, color = AdeDim)
                        }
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
                    if (r.own) StepView(RcStep(r.name, r.place, r.text, r.at, "me"))
                    else if (r.name.isNotEmpty()) Row(Modifier.fillMaxWidth(0.88f), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Avatar(r.name, pic(r.name), 32.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(r.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                Text("${r.place} · ${formatTime(r.at)}", fontSize = 12.sp, color = AdeDim, maxLines = 1)
                                if (r.status != "处理完了") Text(r.status, fontSize = 12.sp, maxLines = 1, color = if (r.status == "处理中") AdeBlue else AdeAmber)
                                Text("回复", fontSize = 12.5.sp, color = AdeBlue, maxLines = 1, modifier = Modifier.clickable { target = Triple("reply", r.id, r.name); picking = false }.padding(4.dp))
                            }
                            Column(Modifier.clip(RoundedCornerShape(4.dp, 12.dp, 12.dp, 12.dp)).background(AdeCard).padding(12.dp)) { Folded(r.text) }
                        }
                    }
                    r.steps.forEach { StepView(it) }
                }
            }
        }
    }

    // 输入框：这句话给谁，一直写在上面
    val draft = s.drafts[task.id].orEmpty()
    val at = Regex("(^|\\s)@@([^\\s@「」]{0,20})$").find(draft)
    val q = at?.groupValues?.get(2).orEmpty()
    val choosing = picking || at != null
    LaunchedEffect(choosing, q) { if (choosing || s.people.isEmpty()) { if (q.isNotEmpty()) delay(250); s.loadPeople(q) } }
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
                Avatar(p.name, p.avatar, 28.dp); Text(p.name, fontSize = 15.sp, color = AdeText)
            }
        } }
    }
    Column(Modifier.fillMaxWidth().background(AdeBg).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val t = target
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(if (t != null) (if (t.first == "ask") "你的决定：${t.third}" else "回复 ${t.third}") else if (to.isEmpty()) "还没选发给谁" else "发给 " + to.joinToString("、") { it.name },
                    fontSize = 13.sp, color = if (t == null && to.isEmpty()) AdeDim else AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (t != null || to.isNotEmpty()) Text("✕", fontSize = 13.sp, color = AdeDim, modifier = Modifier.clickable { if (target != null) target = null else to.clear() }.padding(horizontal = 10.dp, vertical = 4.dp))
            }
            Text("选人", fontSize = 13.sp, color = AdeBlue, modifier = Modifier.clickable { target = null; picking = !picking }.padding(6.dp))
        }
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val scope = rememberCoroutineScope()
        val voice = remember(task.id) { VoiceInput(ctx, scope) }
        DisposableEffect(task.id) { onDispose { voice.cancel() } }
        var voiceCancel by remember { mutableStateOf(false) }
        if (voice.listening) VoiceCapsule(if (voice.converting) voice.text else "", voice.level, voiceCancel)
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(draft, { s.changeDraft(it) }, Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(AdeCard).padding(horizontal = 13.dp, vertical = 11.dp), maxLines = 6,
                textStyle = TextStyle(color = AdeText, fontSize = 15.5.sp, lineHeight = 22.sp), cursorBrush = SolidColor(AdeBlue),
                decorationBox = { inner -> Box { if (draft.isEmpty()) Text("写要说的话，@@ 选人", color = AdeDim, fontSize = 15.5.sp); inner() } })
            DictateButton(s, task.id, voice) { voiceCancel = it }
            Pill(if (s.tap.on("rc/send")) "正在发…" else "发送", primary = true, enabled = s.online && !s.working && draft.isNotBlank()) {
                val t = target
                when {
                    t != null -> s.act("rc/send") { s.receptionAct(if (t.first == "ask") "reception_answer" else "reception_reply", task.id, t.second, draft.trim(), clear = true) { target = null } }
                    to.isEmpty() -> { picking = true; s.notice = "先选发给谁" }
                    // 有人没发到：发到了的先去掉，再点一次不会重发
                    else -> s.act("rc/send") { s.receptionSend(task.id, to.map { it.name }, draft.trim()) { n -> to.removeAll { it.name == n } } }
                }
            }
        }
    }
}

@Composable
private fun StepView(x: RcStep) {
    if (x.kind == "note") {
        var open by remember(x) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(x.label, fontSize = 12.5.sp, lineHeight = 18.sp, color = AdeDim, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.clickable { open = !open }.padding(vertical = 3.dp))
            if (open) Text(x.text, fontSize = 13.sp, lineHeight = 19.sp, color = AdeDim, modifier = Modifier.border(1.dp, AdeBorder, RoundedCornerShape(9.dp)).padding(11.dp))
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
