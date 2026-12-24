package dev.yoloade.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** 电脑上的一条定时（跟电脑「定时任务」页同一份） */
internal data class Sched(
    val id: String, val kind: String, val what: String, val detail: String,
    val cron: String?, val every: Long?, val calendar: List<String>, val onceAt: Long?,
    val task: String?, val from: String?, val on: Boolean, val lastExit: Int
) {
    /** 会话里的：只有那个任务自己取消得了 */
    val inClaude get() = kind == "claude" || kind == "wake"
}

private fun JSONObject.str(k: String) = if (isNull(k)) null else optString(k).ifBlank { null }

internal fun parseScheds(o: JSONObject): List<Sched> {
    val a = o.optJSONArray("list") ?: return emptyList()
    return (0 until a.length()).map { a.getJSONObject(it) }.map { s ->
        val cal = s.optJSONArray("calendar")
        Sched(
            s.optString("id"), s.optString("kind"), s.optString("what"), s.optString("detail"),
            s.str("cron"), if (s.isNull("every")) null else s.optLong("every"),
            (0 until (cal?.length() ?: 0)).map { i -> cal!!.getJSONObject(i).let { c -> listOf("Minute", "Hour", "Day", "Month", "Weekday").joinToString(" ") { k -> if (c.isNull(k)) "*" else c.optString(k) } } },
            if (s.isNull("once_at")) null else s.optLong("once_at"),
            s.str("task"), s.str("from"), s.optBoolean("on"), if (s.isNull("last_exit")) 0 else s.optInt("last_exit")
        )
    }
}

/** cron 怎么写成中文、下次几点跑：跟电脑上 sched.js 一样的规则 */
internal object Cron {
    private val AT = mapOf("@hourly" to "0 * * * *", "@daily" to "0 0 * * *", "@midnight" to "0 0 * * *", "@weekly" to "0 0 * * 0", "@monthly" to "0 0 1 * *", "@yearly" to "0 0 1 1 *", "@annually" to "0 0 1 1 *")
    private val NAMES = "jan feb mar apr may jun jul aug sep oct nov dec".split(" ").mapIndexed { i, n -> n to i + 1 }.toMap() + "sun mon tue wed thu fri sat".split(" ").mapIndexed { i, n -> n to i }
    val WD = listOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")

    private class Spec(val f: List<String>, val m: Set<Int>, val h: Set<Int>, val d: Set<Int>, val mo: Set<Int>, val w: Set<Int>)

    private fun field(f: String, lo: Int, hi: Int): Set<Int>? {
        val out = sortedSetOf<Int>()
        fun num(x: String) = NAMES[x.lowercase()] ?: x.toIntOrNull()
        for (part in f.split(",")) {
            val (r, st) = part.split("/").let { it[0] to it.getOrNull(1) }
            val step = if (st == null) 1 else st.toIntOrNull() ?: return null
            val ab = if (r == "*") listOf(lo, hi) else r.split("-").map { num(it) ?: return null }
            val a = ab[0]; val b = ab.getOrNull(1) ?: if (st == null) a else hi
            if (a < lo || b > hi || step < 1) return null
            for (i in a..b step step) out.add(i)
        }
        return out
    }

    private fun parse(s: String): Spec? {
        val f = (AT[s] ?: s).trim().split(Regex("\\s+"))
        if (f.size != 5) return null
        val w = field(f[4], 0, 7) ?: return null
        return Spec(f, field(f[0], 0, 59) ?: return null, field(f[1], 0, 23) ?: return null, field(f[2], 1, 31) ?: return null, field(f[3], 1, 12) ?: return null, if (7 in w) w + 0 else w)
    }

    private fun hit(c: Spec, d: LocalDate): Boolean {
        if (d.monthValue !in c.mo) return false
        val dom = d.dayOfMonth in c.d; val dow = d.dayOfWeek.value % 7 in c.w
        return if (c.f[2][0] != '*' && c.f[4][0] != '*') dom || dow else dom && dow
    }

    fun next(s: String, now: Long, zone: ZoneId): Long? {
        val c = parse(s) ?: return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (i in 0 until 366 * 5) {
            val d = today.plusDays(i.toLong())
            if (!hit(c, d)) continue
            for (h in c.h) for (m in c.m) {
                val t = ZonedDateTime.of(d, java.time.LocalTime.of(h, m), zone)
                // 夏令时跳过去的那个钟点不存在，会被挪走：不算
                if (t.hour == h && t.toInstant().toEpochMilli() > now) return t.toInstant().toEpochMilli()
            }
        }
        return null
    }

    fun text(s: String): String {
        if (s == "@reboot") return "开机时"
        val c = parse(s) ?: return s
        val (m, h, d, mo, w) = c.f
        fun one(x: String) = x.isNotEmpty() && x.all { it.isDigit() }
        fun every(x: String) = Regex("^\\*/(\\d+)$").find(x)?.groupValues?.get(1)
        val anyDay = d == "*" && mo == "*" && w == "*"
        if (anyDay && h == "*") {
            if (m == "*") return "每分钟"
            every(m)?.let { return "每 $it 分钟" }
            if (one(m)) return "每小时的第 ${m.toInt()} 分"
        }
        if (anyDay && one(m)) every(h)?.let { return "每 $it 小时" }
        if (!one(m) || !h.split(",").all(::one)) return s
        val at = h.split(",").joinToString("、") { "%02d:%02d".format(it.toInt(), m.toInt()) }
        return when {
            anyDay -> "每天 $at"
            d == "*" && mo == "*" -> if (w == "1-5") "工作日 $at" else "每${c.w.filter { it < 7 }.sortedBy { if (it == 0) 7 else it }.joinToString("、") { WD[it] }} $at"
            w == "*" && one(d) && mo == "*" -> "每月 ${d.toInt()} 号 $at"
            w == "*" && one(d) && one(mo) -> "每年 ${mo.toInt()} 月 ${d.toInt()} 日 $at"
            else -> s
        }
    }
}

internal fun Sched.whenText(): String = when {
    onceAt != null -> "只跑一次"
    every != null -> every.let { if (it % 3600 == 0L) (if (it == 3600L) "每小时" else "每 ${it / 3600} 小时") else if (it % 60 == 0L) (if (it == 60L) "每分钟" else "每 ${it / 60} 分钟") else "每 $it 秒" }
    calendar.isNotEmpty() -> calendar.map(Cron::text).distinct().joinToString("、")
    else -> cron?.let(Cron::text) ?: ""
}

/** 下次几点；「每隔多久」的系统不说上次几点跑的，不猜 */
internal fun Sched.nextAt(now: Long, zone: ZoneId): Long? = when {
    !on -> null
    onceAt != null -> onceAt
    calendar.isNotEmpty() -> calendar.mapNotNull { Cron.next(it, now, zone) }.minOrNull()
    else -> cron?.let { Cron.next(it, now, zone) }
}

internal fun nextText(ms: Long, now: Long, zone: ZoneId): String {
    val t = Instant.ofEpochMilli(ms).atZone(zone); val hm = "%02d:%02d".format(t.hour, t.minute)
    val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(now).atZone(zone).toLocalDate(), t.toLocalDate())
    return when { days == 0L -> "今天 $hm"; days == 1L -> "明天 $hm"; days < 7 -> "${Cron.WD[t.dayOfWeek.value % 7]} $hm"; else -> "${t.monthValue}/${t.dayOfMonth} $hm" }
}

/** 列表里的名字：去掉「com.xxx.」和开头的【说明】，点开看全 */
internal fun Sched.shortName(): String =
    what.replace(Regex("^(com|org|io|net|cn|dev|me)\\.[\\w-]+\\.(?=\\S)"), "").replace(Regex("^【[^】]*】\\s*(?=\\S)"), "")

/** 「⋯」里那一行的副标题：这个任务有几个定时、下次几点 */
internal fun schedSummary(list: List<Sched>, task: String, now: Long, zone: ZoneId): String? {
    val l = list.filter { it.task == task }.ifEmpty { return null }
    val next = l.mapNotNull { it.nextAt(now, zone) }.minOrNull()
    return "${l.size} 个" + if (next != null) " · 下次 ${nextText(next, now, ZoneId.systemDefault())}" else ""
}

/** 定时任务：能停、能开、能删（可撤销）；会话里的让任务自己取消 */
@Composable
internal fun SchedulesPanel(s: MobileState) {
    LaunchedEffect(Unit) { s.loadScheds() }
    val list = s.scheds
    s.schedGone?.let { (what, _) ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AdeCard).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("删掉了「$what」", Modifier.weight(1f), fontSize = 13.sp, color = AdeDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton({ s.undoSched() }, enabled = !s.working) { Text("撤销") }
        }
    }
    if (list == null) { Text(s.schedErr.ifBlank { if (s.online) "正在找…" else "连上电脑才看得到" }, color = AdeDim, fontSize = 13.5.sp); return }
    val now = System.currentTimeMillis(); val zone = s.schedZone
    val sorted = list.sortedBy { it.nextAt(now, zone) ?: Long.MAX_VALUE }
    val of = s.schedTask
    // 从任务里点进来：只有它自己的
    if (of != null) {
        val mine = sorted.filter { it.task == of }
        if (mine.isEmpty()) Text(if (s.schedScanning) "正在从对话里找…" else "这个任务没有定时", color = AdeDim, fontSize = 13.5.sp)
        Section("", mine, s, now)
        if (sorted.any { it.task != null && it.task != of }) TextButton({ s.schedTask = null }, contentPadding = PaddingValues(0.dp)) { Text("看所有任务的定时", fontSize = 13.sp) }
        return
    }
    val groups = sorted.filter { it.task != null }.groupBy { it.task }
    val rest = sorted.filter { it.task == null }
    var showRest by remember { mutableStateOf(false) }
    if (groups.isEmpty()) Text(if (s.schedScanning) "正在从对话里找…" else "任务里还没建过定时。跟任务说「每天 10 点跑一次…」，建好了会出现在这里。", color = AdeDim, fontSize = 13.5.sp)
    if (zone.rules.getOffset(Instant.ofEpochMilli(now)) != ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(now)))
        Text("「每天几点」按电脑的时区（${zone.id}），「下次」按手机的。", color = AdeDim, fontSize = 12.sp)
    groups.forEach { (id, l) -> Section(s.overview.tasks.firstOrNull { it.id == id }?.title ?: l.first().from ?: "终端里的对话", l, s, now) }
    if (rest.isNotEmpty()) {
        Text("${if (showRest) "收起" else "看"}这台电脑上别的定时（${rest.size}）", Modifier.clip(RoundedCornerShape(8.dp)).clickable { showRest = !showRest }.padding(vertical = 8.dp), color = AdeBlue, fontSize = 13.sp)
        if (showRest) Section("", rest, s, now)
    }
}

@Composable
private fun Section(title: String, list: List<Sched>, s: MobileState, now: Long) {
    if (list.isEmpty()) return
    Column {
        if (title.isNotEmpty()) Text(title, Modifier.padding(start = 4.dp, bottom = 6.dp), fontSize = 12.sp, color = AdeDim)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AdeCard)) {
            list.forEachIndexed { i, x ->
                if (i > 0) HorizontalDivider(color = AdeBorder.copy(alpha = 0.6f))
                key(x.id) { SchedRow(x, s, now) }
            }
        }
    }
}

@Composable
private fun SchedRow(x: Sched, s: MobileState, now: Long) {
    var open by remember { mutableStateOf(false) }
    val ready = s.online && !s.working
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val at = x.nextAt(now, s.schedZone)?.let { nextText(it, now, ZoneId.systemDefault()) }
            Column(Modifier.width(56.dp)) {
                Text(at?.substringAfterLast(' ') ?: if (x.on) "—" else "停着", fontSize = if (x.on) 15.sp else 13.sp, fontWeight = FontWeight.SemiBold, color = if (x.on) AdeText else AdeDim)
                if (at != null) Text(at.substringBeforeLast(' '), fontSize = 11.5.sp, color = AdeDim)
            }
            Column(Modifier.weight(1f)) {
                Text(if (open) x.what else x.shortName(), fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = if (x.on) AdeText else AdeDim, maxLines = if (open) 6 else 2, overflow = TextOverflow.Ellipsis)
                Text(x.whenText(), Modifier.padding(top = 2.dp), fontSize = 12.5.sp, color = AdeDim)
                if (x.on && x.lastExit != 0) Text("上次没跑成（退出码 ${x.lastExit}）", fontSize = 12.5.sp, color = AdeRed)
            }
            if (x.inClaude) {
                val going = x.id in s.schedCancel
                TextButton({ s.cancelSched(x) }, enabled = ready && !going) { Text(if (going) "正在取消…" else "取消", fontSize = 13.sp) }
            } else if (x.kind != "file") Switch(checked = x.on, enabled = ready, onCheckedChange = { s.setSched(x, it) })
        }
        // 点开：原命令、是谁建的、删掉
        if (open || x.kind == "file") {
            if (x.detail.isNotBlank() && x.detail != x.what) Text(x.detail, Modifier.padding(top = 6.dp, end = 6.dp), fontSize = 12.sp, fontFamily = if (x.inClaude || x.kind == "file") null else FontFamily.Monospace, color = AdeDim, maxLines = 12, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val t = x.task?.let { id -> s.overview.tasks.firstOrNull { it.id == id } }
                Box(Modifier.weight(1f)) {
                    if (t != null) TextButton({ s.panel = null; s.openTask(t.id) }, contentPadding = PaddingValues(0.dp)) { Text(t.title, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    else if (x.task != null) Text("终端里的${x.from?.let { "「$it」" } ?: "对话"}建的", fontSize = 12.5.sp, color = AdeDim)
                }
                if (!x.inClaude) TextButton({ s.deleteSched(x) }, enabled = ready) { Text("删掉", color = AdeRed, fontSize = 13.sp) }
            }
        }
    }
}
