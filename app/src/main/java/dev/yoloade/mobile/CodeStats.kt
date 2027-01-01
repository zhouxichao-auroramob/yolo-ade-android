package dev.yoloade.mobile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt

/** 大数字写短：1.2M、345K */
internal fun shortNum(n: Long): String = when { n >= 1_000_000_000 -> "%.1fB".format(n / 1e9); n >= 1_000_000 -> "%.1fM".format(n / 1e6); n >= 1000 -> "%.0fK".format(n / 1e3); else -> n.toString() }

/** 个别日子搬进来几十万行生成的文件，会把别的日子压成一条线：高得太多的截断，数字写在柱子上（跟电脑上的 barTop 一样） */
internal fun barTop(list: List<Long>): Double {
    val l = list.filter { it > 0 }.sorted()
    if (l.isEmpty()) return 1.0
    val p = l[(l.size * .9).toInt()].toDouble()
    return if (l.last() > p * 2.5) p * 1.25 else l.last().toDouble()
}

private class Slot(val at: Long, val commits: Long, val add: Long, val del: Long)

private fun slots(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getJSONArray(it) }.map {
    val v = it.optJSONObject(1)
    Slot(it.optLong(0), v?.optLong("commits") ?: 0, v?.optLong("add") ?: 0, v?.optLong("del") ?: 0)
}

private val WEEK = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private const val TOP = 8

/** GitHub 代码量：四个数、每天的柱子、一周里几点提交得多、各仓库（跟电脑上同一份） */
@Composable
internal fun CodeStats(g: JSONObject, r: String) {
    val err = if (g.isNull("err")) "" else g.optString("err")
    if (g.optLong("at") == 0L) {
        Text(when { err == "login" -> "电脑上的 gh 还没登录，在终端运行 gh auth login"; err.isNotEmpty() -> "这次没读到，稍后会再试：$err"; else -> "电脑正在读取，大约一分钟" }, fontSize = 13.sp, color = AdeDim)
        return
    }
    val total = g.optJSONObject("total")?.optJSONObject(r)
    val commits = total?.optLong("commits") ?: 0; val add = total?.optLong("add") ?: 0; val del = total?.optLong("del") ?: 0
    val repos = remember(g, r) {
        val l = g.optJSONArray("repos")
        (0 until (l?.length() ?: 0)).map { l!!.getJSONArray(it) }.mapNotNull { x -> x.optJSONObject(1)?.optJSONObject(r)?.let { x.optString(0) to it } }
            .filter { it.second.optLong("commits") > 0 }.sortedByDescending { it.second.optLong("commits") }
    }
    val days = remember(g) { slots(g.optJSONArray("days")) }
    val per = when (r) { "today" -> 1; "all" -> 30; else -> 14 }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("M15.6 12a3.6 3.6 0 1 1-7.2 0a3.6 3.6 0 1 1 7.2 0M2.5 12h5.9M15.6 12h5.9", AdeBlue, "提交次数", "%,d".format(commits), if (r != "today") "平均每天 ${(commits / per.toDouble()).roundToInt()} 次" else days.getOrNull(days.size - 2)?.let { "昨天 ${it.commits} 次" } ?: "")
            Tile("M3 7a2 2 0 0 1 2-2h4l2 2.5h8a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", AdeDim, "提交过的仓库", "${repos.size}", repos.firstOrNull()?.let { "${it.first.substringAfterLast('/')} 占 ${(it.second.optLong("commits") * 100.0 / commits.coerceAtLeast(1)).roundToInt()}%" } ?: "")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("M12 5v14M5 12h14", AdeGreen, "新增行数", "+%,d".format(add), if (commits > 0) "平均每次提交 ${(add / commits.toDouble()).roundToInt()} 行" else "")
            Tile("M5 12h14", AdeRed, "删除行数", "−%,d".format(del), if (add > 0) "是新增的 ${(del * 100.0 / add).roundToInt()}%" else "")
        }
    }
    if (repos.isEmpty()) Text("这段时间没有提交", fontSize = 13.sp, color = AdeDim)
    else {
        // 电脑还是旧版时没有每天的数
        val series = if (r == "today") remember(g) { slots(g.optJSONArray("hours")) } else days.takeLast(per)
        if (series.isNotEmpty()) Trend(series, r)
        if (r != "today") g.optJSONObject("punch")?.optJSONArray(r)?.let { Punch(it) }
        Repos(repos)
    }
    Text("粗略统计：按你的 GitHub 账号算，不含合并提交；自动生成的文件也算在行数里。" + if (err.isNotEmpty() && err != "login") "这次没读到新的，稍后会再试。" else "", fontSize = 12.sp, lineHeight = 17.sp, color = AdeDim)
}

@Composable
private fun RowScope.Tile(icon: String, color: Color, name: String, value: String, sub: String) {
    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(AdeSubtle).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val path = remember(icon) { PathParser().parsePathString(icon).toPath() }
            Canvas(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = .16f)).padding(4.dp)) {
                scale(size.width / 24f, Offset.Zero) { drawPath(path, color, style = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
            Text(name, Modifier.padding(start = 7.dp), fontSize = 12.sp, color = AdeDim, maxLines = 1)
        }
        Text(value, Modifier.padding(top = 6.dp), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = AdeText, maxLines = 1)
        Text(sub, fontSize = 11.5.sp, color = AdeDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Head(title: String, right: String) = Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium, color = AdeText)
    Text(right, fontSize = 12.sp, color = AdeDim, maxLines = 1)
}

/** 上面是提交次数，下面是行数：新增往上、删除往下，用同一个刻度。点一列看那天的数 */
@Composable
private fun Trend(l: List<Slot>, r: String) {
    val byHour = r == "today"
    var pick by remember(l) { mutableStateOf<Int?>(null) }
    val name = remember(byHour) { SimpleDateFormat(if (byHour) "H 点" else "M-d E", Locale.CHINA) }
    val axis = remember(byHour) { SimpleDateFormat(if (byHour) "H点" else "M-d", Locale.CHINA) }
    Head(if (byHour) "今天每小时" else "最近 ${l.size} 天（每天）", pick?.let { l[it] }?.let { "${name.format(Date(it.at))}  %,d 次  +%,d  −%,d".format(it.commits, it.add, it.del) } ?: "点柱子看详细数字")
    val blue = AdeBlue; val green = AdeGreen; val red = AdeRed; val line = AdeBorder; val hit = AdeSubtle; val bg = AdeCard
    val text = rememberTextMeasurer(); val small = TextStyle(fontSize = 10.5.sp, color = AdeDim)
    val most = l.maxOf { it.commits }.coerceAtLeast(1); val peak = l.indexOfFirst { it.commits == most }
    val up = barTop(l.map { it.add }); val down = barTop(l.map { it.del }); val high = l.maxOf { it.add }
    Canvas(Modifier.fillMaxWidth().height(250.dp).pointerInput(l) { detectTapGestures { p -> val i = (p.x / size.width * l.size).toInt().coerceIn(0, l.size - 1); pick = if (pick == i) null else i } }) {
        val w = size.width / l.size; val bar = (w * .62f).coerceAtMost(18.dp.toPx()); val round = CornerRadius(3.dp.toPx())
        val base = 86.dp.toPx(); val room = 68.dp.toPx()
        val px = 118.dp.toPx() / (up + down).toFloat(); val zero = base + 20.dp.toPx() + up.toFloat() * px
        fun label(s: String, x: Float, y: Float) { val t = text.measure(s, small); drawText(t, topLeft = Offset((x - t.size.width / 2).coerceIn(0f, size.width - t.size.width), y)) }
        fun column(x: Float, from: Float, h: Float, c: Color, down: Boolean = false) {
            val tall = h.coerceAtLeast(2.dp.toPx()); val rect = if (down) Rect(x, from, x + bar, from + tall) else Rect(x, from - tall, x + bar, from)
            drawPath(Path().apply { addRoundRect(if (down) RoundRect(rect, bottomLeft = round, bottomRight = round) else RoundRect(rect, topLeft = round, topRight = round)) }, c)
        }
        // 截断的柱子：靠近顶端留一道缝
        fun cut(x: Float, y: Float) = drawRect(bg, Offset(x - 1, y), Size(bar + 2, 2.5.dp.toPx()))
        pick?.let { drawRoundRect(hit, Offset(it * w, 0f), Size(w, size.height), round) }
        l.forEachIndexed { i, v ->
            val mid = (i + .5f) * w; val x = mid - bar / 2
            if (v.commits > 0) column(x, base, room * v.commits / most, blue)
            if (i == peak) label("%,d".format(v.commits), mid, base - room * v.commits / most - 16.dp.toPx())
            if (v.add > 0) {
                val h = v.add.coerceAtMost(up.toLong()) * px
                column(x, zero, h, green)
                if (v.add > up) cut(x, zero - h + 10.dp.toPx())
                if (v.add > up || v.add == high) label(shortNum(v.add), mid, zero - h - 16.dp.toPx())
            }
            if (v.del > 0) {
                val h = v.del.coerceAtMost(down.toLong()) * px
                column(x, zero, h, red, true)
                if (v.del > down) cut(x, zero + h - 10.dp.toPx())
            }
            if (if (byHour) i % 6 == 0 else (l.size - 1 - i) % (if (l.size > 14) 7 else 3) == 0) label(axis.format(Date(v.at)), mid, size.height - 16.dp.toPx())
        }
        listOf(base, zero).forEach { drawLine(line, Offset(0f, it), Offset(size.width, it), 1.dp.toPx()) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        listOf("提交次数" to blue, "新增行数" to green, "删除行数" to red).forEach { (n, c) ->
            Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(c)); Text(n, Modifier.padding(start = 5.dp), fontSize = 12.sp, color = AdeDim) }
        }
    }
}

/** 一周里几点提交得多：颜色越深越多 */
@Composable
private fun Punch(p: JSONArray) {
    val n = remember(p) { (0 until 7).map { d -> val x = p.optJSONArray(d); List(24) { x?.optLong(it) ?: 0 } } }
    val max = n.maxOf { it.max() }.coerceAtLeast(1); val top = n.flatten().indexOf(max).coerceAtLeast(0)
    var pick by remember(p) { mutableStateOf<Int?>(null) }
    fun name(i: Int) = "${WEEK[i / 24]} ${i % 24} 点"
    Head("提交时段", pick?.let { "${name(it)}  ${n[it / 24][it % 24]} 次" } ?: "最多：${name(top)}")
    val blue = AdeBlue; val none = AdeSubtle; val ring = AdeText
    val text = rememberTextMeasurer(); val small = TextStyle(fontSize = 10.5.sp, color = AdeDim)
    val left = 30.dp; val row = 17.dp
    Canvas(Modifier.fillMaxWidth().height(row * 7 + 18.dp).pointerInput(p) {
        detectTapGestures { o ->
            val h = ((o.x - left.toPx()) / ((size.width - left.toPx()) / 24)).toInt(); val d = (o.y / row.toPx()).toInt()
            pick = if (o.x < left.toPx() || h !in 0..23 || d !in 0..6 || pick == d * 24 + h) null else d * 24 + h
        }
    }) {
        val x0 = left.toPx(); val w = (size.width - x0) / 24; val h = row.toPx(); val gap = 2.dp.toPx(); val round = CornerRadius(2.5.dp.toPx())
        n.forEachIndexed { d, line ->
            val t = text.measure(WEEK[d], small); drawText(t, topLeft = Offset(0f, d * h + (h - gap - t.size.height) / 2))
            line.forEachIndexed { i, v ->
                val at = Offset(x0 + i * w, d * h); val s = Size(w - gap, h - gap)
                drawRoundRect(if (v == 0L) none else lerp(none, blue, (.14 + (v / max.toDouble()).pow(.8) * .86).toFloat()), at, s, round)
                if (pick == d * 24 + i) drawRoundRect(ring, at, s, round, style = Stroke(1.dp.toPx()))
            }
        }
        listOf(0, 6, 12, 18).forEach { drawText(text.measure("${it}点", small), topLeft = Offset(x0 + it * w, 7 * h + 1.dp.toPx())) }
    }
}

@Composable
private fun Repos(rows: List<Pair<String, JSONObject>>) {
    var all by remember { mutableStateOf(false) }
    Head("按仓库", "")
    val most = rows.first().second.optLong("commits").coerceAtLeast(1)
    (if (all) rows else rows.take(TOP)).forEach { (repo, v) ->
        Column(Modifier.padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(repo.substringAfterLast('/'), Modifier.weight(1f, fill = false), fontSize = 14.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(repo.substringBeforeLast('/', ""), Modifier.padding(start = 7.dp), fontSize = 11.5.sp, color = AdeDim, maxLines = 1)
                }
                Text("%,d 次".format(v.optLong("commits")), fontSize = 13.sp, color = AdeText, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(AdeSubtle)) {
                    Box(Modifier.fillMaxWidth(v.optLong("commits") / most.toFloat()).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(AdeBlue))
                }
                Cell("+%,d".format(v.optLong("add")), 76.dp, AdeGreen); Cell("−%,d".format(v.optLong("del")), 68.dp, AdeRed)
            }
        }
    }
    if (rows.size > TOP) Text(if (all) "收起" else "显示其余 ${rows.size - TOP} 个仓库", Modifier.clip(RoundedCornerShape(8.dp)).clickable { all = !all }.padding(vertical = 8.dp, horizontal = 4.dp), fontSize = 13.sp, color = AdeBlue)
}

@Composable
private fun Cell(s: String, w: Dp, c: Color) = Text(s, Modifier.width(w), fontSize = 12.sp, color = c, textAlign = TextAlign.End, maxLines = 1)
