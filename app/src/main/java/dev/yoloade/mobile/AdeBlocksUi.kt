package dev.yoloade.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** 组件能做的事：都由对话页接到真正的发送上 */
internal class AdeHost(
    val task: String,
    /** 发给这个任务；发成了才回调 */
    val send: (AdeBlock, String, () -> Unit) -> Unit,
    /** 接到输入框里，先不发 */
    val put: (String) -> Unit,
    val copy: (String) -> Unit,
    val loadImage: ImageLoader?,
    val busy: Boolean,
)

/** 现在这条消息里有哪些组件：原文的记号 → 数据 */
internal val LocalAde = compositionLocalOf<Pair<AdeHost, Map<String, AdeBlock>>?> { null }

/** 六种颜色按顺序用，和电脑一样；每种外观的底色上都看得清，色弱也分得开 */
private val DARK = listOf(0xFF5C7BEC, 0xFFB76D19, 0xFF47B38E, 0xFFB367C9, 0xFFA1A11C, 0xFFBB636B).map { Color(it) }
private val LIGHT = listOf(0xFF375FBB, 0xFF833800, 0xFF018369, 0xFF6E3D7E, 0xFF7E7700, 0xFF87343D).map { Color(it) }
private fun hue(i: Int) = (if (Looks.now.dark) DARK else LIGHT)[i % 6]

private val BOX = RoundedCornerShape(12.dp)
private val SMALL = RoundedCornerShape(8.dp)

private class Pen(val b: AdeBlock, val st: AdeDraft, val host: AdeHost) {
    val over = st.over(b)
    /** 发过了、或者已经接着往下聊了：选项锁上，图表、标签页、复制照常能用 */
    val open = !over && st.shown(b) == null
    fun edit(f: () -> Unit) { f(); AdeDrafts.edited(st) }
}

@Composable
internal fun AdeBlockView(b: AdeBlock, host: AdeHost) {
    val st = remember(host.task, b.key) { AdeDrafts.of(host.task, b) }
    val pen = Pen(b, st, host)
    LaunchedEffect(st.tick) { if (st.tick > 0) { delay(400); kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AdeDrafts.save() } } }
    val sent = st.shown(b)
    Column(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).border(1.dp, AdeBorder, BOX).padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        b.parts.forEach { PartView(pen, it) }
        Foot(pen, sent)
    }
}

@Composable
private fun Foot(pen: Pen, sent: AdeSent?) {
    val (b, st, host) = Triple(pen.b, pen.st, pen.host)
    if (sent == null && !pen.over && (b.send.isEmpty() || b.selfSent)) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = AdeBorder)
        if (sent != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Default.Check, null, Modifier.size(16.dp), tint = AdeGreen)
            Text("已发送", fontSize = 13.sp, color = AdeGreen)
            Spacer(Modifier.weight(1f))
            if (b.send.isNotEmpty()) Tool("改一下再发", painterResource(R.drawable.ic_edit)) { st.again(b) }
        } else if (pen.over) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (b.newer) "下面有更新的一份，在那边选" else "已经接着往下聊了，这里不用再选", Modifier.weight(1f), fontSize = 12.5.sp, color = AdeDim)
            Tool("重新选择", painterResource(R.drawable.ic_edit)) { st.again(b) }
        } else {
            val text = adeFill(b, st, b.send)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text?.replace('\n', ' ') ?: "还没选完", Modifier.weight(1f), fontSize = 12.5.sp, lineHeight = 17.sp, color = AdeDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Tool("放进输入框", painterResource(R.drawable.ic_edit), enabled = text != null) { text?.let(host.put) }
                Button(
                    onClick = { text?.let { t -> host.send(b, t) { st.sent = AdeSent(t, System.currentTimeMillis()) } } },
                    enabled = text != null && !host.busy,
                    shape = SMALL,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    colors = if (b.done) ButtonDefaults.buttonColors(containerColor = AdeSubtle, contentColor = AdeText) else ButtonDefaults.buttonColors(containerColor = AdeBlue, contentColor = AdeOnBlue),
                    modifier = Modifier.height(38.dp)
                ) { Text("发送", fontSize = 14.sp) }
            }
        }
    }
}

@Composable
private fun Tool(label: String, icon: androidx.compose.ui.graphics.painter.Painter, enabled: Boolean = true, tint: Color = AdeDim, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(SMALL).clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(18.dp), tint = if (enabled) tint else tint.copy(alpha = 0.35f))
    }
}

@Composable
private fun Tool(label: String, icon: ImageVector, enabled: Boolean = true, tint: Color = AdeDim, back: Color = Color.Transparent, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(SMALL).background(back).clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(19.dp), tint = if (enabled) tint else tint.copy(alpha = 0.35f))
    }
}

@Composable
private fun Line(pen: Pen, t: String, size: Float = 14.5f, color: Color = AdeText, weight: FontWeight? = null, modifier: Modifier = Modifier, max: Int = Int.MAX_VALUE) {
    val s = pen.b.t(t)
    Text(remember(s, Looks.now) { buildInlineMarkdown(s) }, modifier, fontSize = size.sp, lineHeight = (size * 1.42f).sp, color = color, fontWeight = weight, maxLines = max, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Head(pen: Pen, p: AdePart, right: (@Composable RowScope.() -> Unit)? = null) {
    if (p.title.isEmpty() && right == null) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Line(pen, p.title, 15f, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        // 图标自己有一圈留白：往右挪一点，看着跟下面的内容对齐
        if (right != null) Row(Modifier.offset(x = 10.dp), verticalAlignment = Alignment.CenterVertically, content = right)
    }
}

/** 夹在里面的普通文字，按行换成译文 */
@Composable
private fun Rich(pen: Pen, text: String) {
    if (text.isNotEmpty()) CompositionLocalProvider(LocalAde provides null) { MarkdownContent(text.split('\n').joinToString("\n") { pen.b.t(it) }, onCopyCode = pen.host.copy) }
}

@Composable
private fun PartView(pen: Pen, p: AdePart) {
    val faded = pen.over && p.t in setOf("form", "pick", "compare", "review", "rank", "buttons")
    Column(Modifier.fillMaxWidth().then(if (faded) Modifier.alpha(0.5f) else Modifier), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (p.t) {
            "md" -> { Head(pen, p); Rich(pen, p.text); return@Column }
            "form" -> FormView(pen, p)
            "pick" -> PickView(pen, p)
            "compare" -> CompareView(pen, p)
            "review" -> ReviewView(pen, p)
            "rank" -> RankView(pen, p)
            "buttons" -> { Head(pen, p); ButtonsView(pen, p) }
            "run" -> { Head(pen, p); RunView(pen, p) }
            "stats" -> { Head(pen, p); StatsView(pen, p) }
            "kv" -> { Head(pen, p); KvView(pen, p) }
            "steps" -> { Head(pen, p); StepsView(pen, p) }
            "note" -> { NoteView(pen, p); return@Column }
            "images" -> { Head(pen, p); ImagesView(pen, p) }
            "html" -> { HtmlBox(pen, p); return@Column }
            "flow" -> { Head(pen, p); FlowView(pen, p) }
            "chart" -> ChartView(pen, p)
            "group" -> { GroupView(pen, p); return@Column }
            else -> { MarkdownContent("```\n${p.text}\n```", onCopyCode = pen.host.copy); return@Column }
        }
        Rich(pen, p.text)
    }
}

// ---------- 要你操作的 ----------
/** 圆的单选、方的多选；答过了只在选中的前面打个勾 */
@Composable
private fun Mark(on: Boolean, round: Boolean, open: Boolean) {
    if (!open) {
        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { if (on) Icon(Icons.Default.Check, null, Modifier.size(18.dp), tint = AdeGreen) }
        return
    }
    val shape = if (round) CircleShape else RoundedCornerShape(5.dp)
    Box(Modifier.size(20.dp).clip(shape).background(if (on) AdeBlue else Color.Transparent).border(1.5.dp, if (on) AdeBlue else AdeWeak, shape), contentAlignment = Alignment.Center) {
        if (on && round) Box(Modifier.size(8.dp).background(AdeOnBlue, CircleShape))
        else if (on) Icon(Icons.Default.Check, null, Modifier.size(15.dp), tint = AdeOnBlue)
    }
}

@Composable
private fun PickView(pen: Pen, p: AdePart) {
    val on = pen.st.pick[p.id].orEmpty()
    val all = on.size == p.items.size
    Head(pen, p, if (!pen.open || p.one || p.items.size < 4) null else ({
        Text(if (all) "全不选" else "全选", Modifier.clip(SMALL).clickable(pen.open) { pen.edit { pen.st.pick[p.id] = if (all) emptyList() else p.items.indices.toList() } }.padding(horizontal = 8.dp, vertical = 6.dp), fontSize = 13.sp, color = AdeBlue)
    }))
    Column {
        p.items.forEachIndexed { i, x ->
            val sel = i in on
            Row(
                Modifier.fillMaxWidth().clip(SMALL).clickable(pen.open, role = if (p.one) Role.RadioButton else Role.Checkbox) { pen.edit { pen.st.pick[p.id] = if (p.one) listOf(i) else if (sel) on - i else (on + i).sorted() } }
                    .semantics { selected = sel }.heightIn(min = 44.dp).padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Mark(sel, p.one, pen.open)
                Column(Modifier.weight(1f).alpha(if (pen.open || sel) 1f else 0.5f)) {
                    Line(pen, x.label)
                    if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
                }
            }
        }
    }
}

@Composable
private fun CompareView(pen: Pen, p: AdePart) {
    Head(pen, p)
    val on = pen.st.pick[p.id].orEmpty()
    p.items.forEachIndexed { i, x ->
        val sel = i in on
        Column(
            Modifier.fillMaxWidth().alpha(if (pen.open || sel) 1f else 0.5f).clip(BOX).background(if (!sel) Color.Transparent else if (pen.open) AdeWash else AdeCard).border(1.dp, if (sel && pen.open) AdeBlue else AdeWeak.copy(alpha = 0.6f), BOX)
                .clickable(pen.open, role = Role.RadioButton) { pen.edit { pen.st.pick[p.id] = listOf(i) } }.semantics { selected = sel }.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Mark(sel, true, pen.open)
                Line(pen, x.label, 14.5f, weight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                if (x.on) Text("推荐", Modifier.background(AdeGreen.copy(alpha = 0.18f), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp), fontSize = 11.5.sp, color = AdeGreen)
            }
            x.cells.forEach { (k, v) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Line(pen, k, 13f, AdeDim, modifier = Modifier.width(84.dp))
                    Line(pen, v.ifEmpty { "—" }, 13.5f, modifier = Modifier.weight(1f))
                }
            }
            if (x.note.isNotEmpty()) Line(pen, x.note, 13f, AdeDim)
        }
    }
}

@Composable
private fun ReviewView(pen: Pen, p: AdePart) {
    val l = pen.st.review[p.id].orEmpty()
    fun put(i: Int, v: Pair<String, String>) = pen.edit { pen.st.review[p.id] = l.toMutableList().also { it[i] = v } }
    Head(pen, p, if (!pen.open) null else ({
        Text("全部同意", Modifier.clip(SMALL).clickable(pen.open) { pen.edit { pen.st.review[p.id] = l.map { (if (it.first.isEmpty()) "y" else it.first) to it.second } } }.padding(horizontal = 8.dp, vertical = 6.dp), fontSize = 13.sp, color = AdeBlue)
    }))
    p.items.forEachIndexed { i, x ->
        val (v, note) = l.getOrElse(i) { "" to "" }
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Line(pen, x.label)
                    if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
                }
                if (pen.open || v == "y") Tool("同意", Icons.Default.Check, pen.open, tint = if (v == "y") AdeGreen else AdeDim, back = if (v == "y") AdeGreen.copy(alpha = 0.18f) else Color.Transparent) { put(i, (if (v == "y") "" else "y") to note) }
                if (pen.open || v == "n") Tool("不同意", Icons.Default.Close, pen.open, tint = if (v == "n") AdeRed else AdeDim, back = if (v == "n") AdeRed.copy(alpha = 0.18f) else Color.Transparent) { put(i, (if (v == "n") "" else "n") to note) }
            }
            // 选了才给写意见的地方，屏幕小不占位置
            if (!pen.open) { if (note.isNotEmpty()) Text(note, fontSize = 13.5.sp, color = AdeDim) } else if (v.isNotEmpty()) Input(note, "写一句意见（可不写）", enabled = pen.open) { put(i, v to it) }
        }
    }
}

@Composable
private fun RankView(pen: Pen, p: AdePart) {
    Head(pen, p)
    val l = pen.st.rank[p.id].orEmpty()
    fun move(n: Int, d: Int) = pen.edit { pen.st.rank[p.id] = l.toMutableList().also { val x = it.removeAt(n); it.add(n + d, x) } }
    Column {
        l.forEachIndexed { n, i ->
            val x = p.items.getOrNull(i) ?: return@forEachIndexed
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${n + 1}.", Modifier.width(24.dp), fontSize = 14.5.sp, color = AdeDim)
                Column(Modifier.weight(1f)) {
                    Line(pen, x.label)
                    if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
                }
                if (pen.open) Tool("上移", Icons.Default.KeyboardArrowUp, enabled = n > 0) { move(n, -1) }
                if (pen.open) Tool("下移", Icons.Default.KeyboardArrowDown, enabled = n < l.lastIndex) { move(n, 1) }
            }
        }
    }
}

@Composable
private fun Input(v: String, hint: String, modifier: Modifier = Modifier.fillMaxWidth(), number: Boolean = false, lines: Int = 1, name: String = hint, enabled: Boolean = true, change: (String) -> Unit) {
    BasicTextField(
        v, change, modifier.semantics { contentDescription = name }, enabled = enabled,
        singleLine = lines == 1, minLines = lines, maxLines = max(lines, 1) * 2,
        textStyle = TextStyle(color = AdeText, fontSize = 14.5.sp, textAlign = if (number) TextAlign.Center else TextAlign.Start),
        cursorBrush = SolidColor(AdeBlue),
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
        decorationBox = { inner ->
            Box(Modifier.border(1.dp, AdeWeak.copy(alpha = 0.7f), SMALL).padding(horizontal = 10.dp, vertical = 9.dp), contentAlignment = if (number) Alignment.Center else Alignment.CenterStart) {
                if (v.isEmpty() && hint.isNotEmpty()) Text(hint, fontSize = 13.5.sp, color = AdeWeak)
                inner()
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun FormView(pen: Pen, p: AdePart) {
    val form = pen.st.form
    Head(pen, p, if (!pen.open || p.fields.all { it.kind == "text" || it.kind == "long" }) null else ({
        Tool("恢复默认值", Icons.Default.Refresh, pen.open) { pen.edit { p.fields.forEach { form[it.name] = it.def } } }
    }))
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        p.fields.forEach { f ->
            val v = form[f.name].orEmpty()
            fun set(x: String) = pen.edit { form[f.name] = x }
            val name = pen.b.t(f.name)
            // 答过了：只写名字和选的值，不再摆滑杆、开关、输入框
            if (!pen.open) {
                val said = when {
                    f.kind == "toggle" -> if (v == "on") "开" else "关"
                    v.isEmpty() -> "—"
                    f.kind == "choice" -> pen.b.t(v)
                    f.unit.isNotEmpty() -> "$v ${pen.b.t(f.unit)}"
                    else -> v
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Line(pen, f.name, color = AdeDim, modifier = Modifier.weight(0.4f))
                    Text(said, Modifier.weight(0.6f), fontSize = 14.5.sp, color = AdeText)
                }
                return@forEach
            }
            when (f.kind) {
                "range" -> Column {
                    val at = v.toDoubleOrNull() ?: f.min
                    // 正在打字的那几下可以超出范围，离开时再收回来
                    var typing by remember(f.name) { mutableStateOf<String?>(null) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Line(pen, f.name, modifier = Modifier.weight(1f))
                        Tool("$name 减", painterResource(R.drawable.ic_minus), enabled = pen.open && at > f.min) { set(adeSnap(f, at - f.step)) }
                        Input(typing ?: v, "", Modifier.width(74.dp).onFocusChanged { if (!it.isFocused) typing = null }, number = true, name = name, enabled = pen.open) { t ->
                            typing = t
                            t.toDoubleOrNull()?.let { set(adePlain(it.coerceIn(f.min, f.max))) }
                        }
                        Tool("$name 加", Icons.Default.Add, enabled = pen.open && at < f.max) { set(adeSnap(f, at + f.step)) }
                        if (f.unit.isNotEmpty()) Text(pen.b.t(f.unit), fontSize = 13.sp, color = AdeDim)
                    }
                    Slider(
                        at.toFloat().coerceIn(f.min.toFloat(), f.max.toFloat()), { typing = null; set(adeSnap(f, it.toDouble())) },
                        Modifier.fillMaxWidth().height(34.dp).semantics { contentDescription = name }, enabled = pen.open,
                        valueRange = f.min.toFloat()..max(f.max, f.min + 1e-6).toFloat(),
                        thumb = { Box(Modifier.size(20.dp).background(AdeBlue, CircleShape)) },
                        track = { Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(AdeWeak.copy(alpha = 0.45f))) { Box(Modifier.fillMaxWidth(((at - f.min) / max(1e-9, f.max - f.min)).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(AdeBlue)) } }
                    )
                }
                "num" -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Line(pen, f.name, modifier = Modifier.weight(1f))
                    Input(v, "", Modifier.width(110.dp), number = true, name = name, enabled = pen.open) { t -> if (t.isEmpty() || Regex("-?\\d*\\.?\\d*").matches(t)) set(t) }
                    if (f.unit.isNotEmpty()) Text(pen.b.t(f.unit), fontSize = 13.sp, color = AdeDim)
                }
                "toggle" -> Row(Modifier.fillMaxWidth().clip(SMALL).clickable(pen.open, role = Role.Switch) { set(if (v == "on") "off" else "on") }, verticalAlignment = Alignment.CenterVertically) {
                    Line(pen, f.name, modifier = Modifier.weight(1f))
                    Switch(v == "on", null, colors = SwitchDefaults.colors(checkedTrackColor = AdeBlue, checkedThumbColor = AdeOnBlue, uncheckedTrackColor = AdeSubtle, uncheckedThumbColor = AdeDim, uncheckedBorderColor = AdeWeak))
                }
                "choice" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Line(pen, f.name)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        f.opts.forEach { o ->
                            val on = o == v
                            Text(
                                pen.b.t(o),
                                Modifier.clip(SMALL).background(if (on) AdeBlue else AdeCard).border(1.dp, if (on) AdeBlue else AdeBorder, SMALL).clickable(pen.open, role = Role.RadioButton) { set(o) }.semantics { selected = on }.padding(horizontal = 14.dp, vertical = 9.dp),
                                fontSize = 14.sp, color = if (on) AdeOnBlue else AdeText
                            )
                        }
                    }
                }
                "date" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Line(pen, f.name, modifier = Modifier.weight(1f))
                    Text(
                        v.ifEmpty { "选日期" },
                        Modifier.clip(SMALL).border(1.dp, AdeWeak.copy(alpha = 0.7f), SMALL).clickable(pen.open, onClickLabel = "选日期") {
                            val d = runCatching { java.time.LocalDate.parse(v) }.getOrElse { java.time.LocalDate.now() }
                            android.app.DatePickerDialog(ctx, { _, y, m, day -> set("%04d-%02d-%02d".format(java.util.Locale.US, y, m + 1, day)) }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                        }.padding(horizontal = 12.dp, vertical = 9.dp),
                        fontSize = 14.5.sp, color = if (v.isEmpty()) AdeWeak else AdeText
                    )
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Line(pen, f.name)
                    Input(v, "", lines = if (f.kind == "long") 3 else 1, name = name, enabled = pen.open, change = ::set)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ButtonsView(pen: Pen, p: AdePart) {
    val (b, st, host) = Triple(pen.b, pen.st, pen.host)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        p.items.forEach { x ->
            val text = adeFill(b, st, x.say)
            val on = text != null && st.shown(b)?.text == text
            Surface(
                color = if (on) AdeWash else AdeCard, shape = SMALL, border = BorderStroke(1.dp, if (on) AdeBlue else AdeBorder),
                enabled = text != null && !host.busy && !pen.over,
                onClick = { text?.let { t -> host.send(b, t) { st.sent = AdeSent(t, System.currentTimeMillis()) } } }
            ) { Line(pen, x.label, 14f, if (text == null) AdeWeak else AdeText, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
        }
    }
}

@Composable
private fun RunView(pen: Pen, p: AdePart) {
    p.items.forEach { x ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
                Text(x.label, Modifier.background(AdeInline, RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 4.dp), fontSize = 12.5.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace, color = AdeText)
            }
            CopyIcon("复制") { pen.host.copy(x.label) }
            // 点了先弹出整条命令，确认了才跑
            if (RunCmd.run != null) Tool("在这个任务的终端里运行", Icons.Default.PlayArrow, tint = if (x.risky) AdeAmber else AdeBlue) { RunCmd.run?.invoke(x.label) }
        }
    }
}

// ---------- 只看的 ----------
@Composable
private fun shownVal(pen: Pen, v: AdeVal?): String = when {
    v == null -> ""
    v.expr != null -> adeUnit(adeShow(adeCalc(pen.st, v.expr)), pen.b.t(v.unit))
    else -> pen.b.t(v.text)
}

@Composable
private fun StatsView(pen: Pen, p: AdePart) {
    p.items.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { x ->
                Column(Modifier.weight(1f)) {
                    Line(pen, x.label, 12.5f, AdeDim)
                    Text(shownVal(pen, x.value), fontSize = 22.sp, lineHeight = 29.sp, fontWeight = FontWeight.SemiBold, color = AdeText)
                    if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
                }
            }
            if (row.size == 1 && p.items.size > 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun KvView(pen: Pen, p: AdePart) {
    p.items.forEach { x ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Line(pen, x.label, 13.5f, AdeDim, modifier = Modifier.width(92.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(buildInlineMarkdown(shownVal(pen, x.value)), fontSize = 14.sp, lineHeight = 20.sp, color = AdeText)
                x.pct?.let { Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(AdeSubtle)) { Box(Modifier.fillMaxWidth((it / 100).toFloat().coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(AdeBlue)) } }
                if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
            }
        }
    }
}

@Composable
private fun StepsView(pen: Pen, p: AdePart) {
    Column {
        p.items.forEachIndexed { i, x ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val c = when (x.s) { "done" -> AdeGreen; "now" -> AdeBlue; "bad" -> AdeRed; else -> AdeWeak }
                    val solid = x.s == "done" || x.s == "bad"
                    Box(Modifier.padding(top = 1.dp).size(18.dp), contentAlignment = Alignment.Center) {
                        if (x.s == "dot") Box(Modifier.size(9.dp).background(AdeWeak, CircleShape))
                        else Box(Modifier.size(18.dp).background(if (solid || x.s == "now") c else Color.Transparent, CircleShape).border(1.5.dp, c, CircleShape), contentAlignment = Alignment.Center) {
                            if (solid) Icon(if (x.s == "done") Icons.Default.Check else Icons.Default.Close, if (x.s == "done") "完成" else "没成功", Modifier.size(13.dp), tint = AdeBg)
                            else if (x.s == "now") Box(Modifier.size(7.dp).background(AdeBg, CircleShape))
                        }
                    }
                    if (i < p.items.lastIndex) Box(Modifier.padding(vertical = 3.dp).width(1.5.dp).weight(1f).background(AdeWeak.copy(alpha = 0.6f)))
                }
                Column(Modifier.weight(1f).padding(bottom = if (i < p.items.lastIndex) 12.dp else 0.dp)) {
                    Line(pen, x.label, weight = if (x.s == "now") FontWeight.SemiBold else null, color = if (x.s == "todo") AdeDim else AdeText)
                    if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
                }
            }
        }
    }
}

@Composable
private fun NoteView(pen: Pen, p: AdePart) {
    val c = when (p.kind) { "ok" -> AdeGreen; "warn" -> AdeAmber; "bad" -> AdeRed; else -> AdeBlue }
    Row(Modifier.fillMaxWidth().clip(SMALL).background(c.copy(alpha = 0.14f)).padding(11.dp), horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Icon(when (p.kind) { "ok" -> Icons.Default.Check; "warn", "bad" -> Icons.Default.Warning; else -> Icons.Default.Info }, null, Modifier.padding(top = 1.dp).size(18.dp), tint = c)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (p.title.isNotEmpty()) Line(pen, p.title, weight = FontWeight.SemiBold)
            Rich(pen, p.text)
        }
    }
}

@Composable
private fun ImagesView(pen: Pen, p: AdePart) {
    var viewing by remember { mutableStateOf<String?>(null) }
    viewing?.let { ImageViewer(it, pen.host.loadImage) { viewing = null } }
    p.items.chunked(2).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { x ->
                Column(Modifier.weight(1f)) {
                    ChatImage(x.label, x.note.ifEmpty { x.label.substringAfterLast('/') }, false, pen.host.loadImage) { viewing = it }
                    if (x.note.isNotEmpty()) Line(pen, x.note, 12.5f, AdeDim)
                }
            }
        }
    }
}

/** 内嵌网页：不能联网、不能跳走、碰不到手机上的文件；点了才打开 */
@Composable
private fun HtmlBox(pen: Pen, p: AdePart) {
    var open by remember(pen.b.key, p.at) { mutableStateOf(false) }
    if (!open) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(color = AdeCard, shape = SMALL, border = BorderStroke(1.dp, AdeBorder), onClick = { open = true }) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.PlayArrow, null, Modifier.size(17.dp), tint = AdeBlue)
                    Line(pen, p.title.ifEmpty { "打开这个小页面" }, 14f)
                }
            }
            Text("不能联网，也不能替你发送内容", Modifier.weight(1f), fontSize = 12.sp, color = AdeDim)
        }
        return
    }
    if (p.title.isNotEmpty()) Line(pen, p.title, 15f, weight = FontWeight.SemiBold)
    val page = remember(p.text, Looks.now) { adePage(p.text, Looks.now) }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { c ->
            android.webkit.WebView(c).apply {
                settings.javaScriptEnabled = true
                settings.blockNetworkLoads = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest) = true
                }
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
            }
        },
        update = { if (it.tag != page) { it.tag = page; it.loadDataWithBaseURL(null, page, "text/html", "utf-8", null) } },
        onRelease = { it.destroy() },
        modifier = Modifier.fillMaxWidth().height(p.height.coerceIn(80, 900).dp).clip(SMALL).border(1.dp, AdeBorder, SMALL)
    )
}

/** 和电脑同一套限制：脚本和样式只能写在页面里，什么都连不出去 */
internal fun adePage(html: String, l: Look): String {
    fun hex(c: Color) = "#%06x".format((c.value shr 32).toLong() and 0xFFFFFF)
    val csp = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; font-src data:; media-src data:; form-action 'none'; base-uri 'none'"
    return "<!doctype html><meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"$csp\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
        "<style>:root{color-scheme:${if (l.dark) "dark" else "light"};--bg:${hex(l.bg)};--ink:${hex(l.text)};--muted:${hex(l.dim)};--line:${hex(l.border)};--blue:${hex(l.blue)};--surface:${hex(l.card)}}body{margin:12px;font:14px/1.6 sans-serif;color:var(--ink);background:var(--bg)}</style>\n$html"
}

@Composable
private fun GroupView(pen: Pen, p: AdePart) {
    val ui = pen.st.ui
    when (p.kind) {
        "tabs" -> {
            val on = (ui["t" + p.at] ?: 0).coerceIn(0, max(0, p.panes.lastIndex))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                p.panes.forEachIndexed { i, x ->
                    Column(Modifier.width(IntrinsicSize.Max).clip(SMALL).clickable(role = Role.Tab) { pen.edit { ui["t" + p.at] = i } }.semantics { selected = i == on }) {
                        Line(pen, x.title.ifEmpty { "${i + 1}" }, 14.5f, if (i == on) AdeText else AdeDim, if (i == on) FontWeight.SemiBold else null, Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
                        Box(Modifier.fillMaxWidth().height(2.dp).background(if (i == on) AdeBlue else Color.Transparent))
                    }
                }
            }
            HorizontalDivider(color = AdeBorder)
            p.panes.getOrNull(on)?.let { x -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { x.parts.forEach { PartView(pen, it) } } }
        }
        "fold" -> p.panes.forEachIndexed { i, x ->
            val k = "d${p.at}-$i"
            val open = ui[k] == 1
            Row(Modifier.fillMaxWidth().clip(SMALL).clickable { pen.edit { ui[k] = if (open) 0 else 1 } }.heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (open) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, if (open) "收起" else "展开", Modifier.size(20.dp), tint = AdeDim)
                Line(pen, x.title.ifEmpty { "详情" }, weight = FontWeight.SemiBold)
            }
            if (open) Column(Modifier.padding(start = 26.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { x.parts.forEach { PartView(pen, it) } }
        }
        // 屏幕窄：并排的改成上下排
        else -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            p.panes.forEach { x ->
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (x.title.isNotEmpty()) Line(pen, x.title, 15f, weight = FontWeight.SemiBold)
                    x.parts.forEach { PartView(pen, it) }
                }
            }
        }
    }
}

// ---------- 流程图：手机上从上往下排，同一步的并排 ----------
@Composable
private fun FlowView(pen: Pen, p: AdePart) {
    if (p.nodes.isEmpty()) return
    val m = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val levels = p.nodes.maxOf { it.col } + 1
        val count = IntArray(levels) { c -> p.nodes.count { it.col == c } }
        val back = p.edges.filter { p.nodes[it.b].col <= p.nodes[it.a].col }
        val right = if (back.isEmpty()) 0.dp else (10 + back.size * 14).dp
        val w = maxWidth - right
        val gap = 10.dp
        val nw = IntArray(levels) { 0 }.mapIndexed { c, _ -> min(180f, ((w - gap * (count[c] - 1)) / max(1, count[c])).value).dp }
        val nh = 46.dp
        // 每两步之间：箭头上有字的留宽一点
        val between = (0 until levels).map { c -> if (p.edges.any { p.nodes[it.a].col == c && p.nodes[it.b].col > c && it.label.isNotEmpty() }) 46.dp else 26.dp }
        val top = (0 until levels).map { c -> (0 until c).fold(0.dp) { a, i -> a + nh + between[i] } }
        val left = { n: AdeNode -> (w - nw[n.col] * count[n.col] - gap * (count[n.col] - 1)) / 2 + (nw[n.col] + gap) * n.row }
        Box(Modifier.fillMaxWidth().height(top.last() + nh + if (back.any { p.nodes[it.a].let { a -> a.col == levels - 1 && a.row < count[a.col] - 1 } }) 14.dp else 0.dp)) {
            val line = AdeWeak
            val ink = AdeDim
            val bg = AdeBg
            Canvas(Modifier.matchParentSize()) {
                fun head(x: Float, y: Float, dx: Float, dy: Float) {
                    val s = 5.dp.toPx()
                    val path = Path().apply { moveTo(x - dx * s - dy * s, y - dy * s - dx * s); lineTo(x, y); lineTo(x - dx * s + dy * s, y - dy * s + dx * s) }
                    drawPath(path, line, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                var k = 0
                p.edges.forEach { e ->
                    val a = p.nodes[e.a]; val z = p.nodes[e.b]
                    val lx: Float; val ly: Float
                    if (z.col > a.col) {
                        val x1 = (left(a) + nw[a.col] / 2).toPx(); val y1 = (top[a.col] + nh).toPx()
                        val x2 = (left(z) + nw[z.col] / 2).toPx(); val y2 = top[z.col].toPx() - 1.dp.toPx()
                        val mid = (y1 + y2) / 2
                        drawPath(Path().apply { moveTo(x1, y1); cubicTo(x1, mid, x2, mid, x2, y2) }, line, style = Stroke(1.5.dp.toPx()))
                        head(x2, y2, 0f, 1f)
                        lx = (x1 + x2) / 2; ly = mid
                    } else {
                        // 往回走的：从右边绕上去
                        val x1 = (left(a) + nw[a.col]).toPx(); val y1 = (top[a.col] + nh / 2).toPx()
                        val x2 = (left(z) + nw[z.col]).toPx() + 1.dp.toPx(); val y2 = (top[z.col] + nh / 2).toPx() + (if (e.a == e.b) 8.dp.toPx() else 0f)
                        val x = (w + 8.dp + 14.dp * k++).toPx()
                        // 右边还有别的框挡着的：从下面出去、从上面进来
                        val under = a.row < count[a.col] - 1; val over = z.row < count[z.col] - 1
                        val yb = (top[a.col] + nh + 9.dp).toPx(); val yt = (top[z.col] - 9.dp).toPx()
                        val xa = (left(a) + nw[a.col] * 0.75f).toPx(); val xz = (left(z) + nw[z.col] * 0.75f).toPx()
                        drawPath(Path().apply {
                            if (under) { moveTo(xa, yb - 9.dp.toPx()); lineTo(xa, yb); lineTo(x, yb) } else { moveTo(x1, y1); lineTo(x, y1) }
                            if (over) { lineTo(x, yt); lineTo(xz, yt); lineTo(xz, yt + 8.dp.toPx()) } else { lineTo(x, y2); lineTo(x2, y2) }
                        }, line, style = Stroke(1.5.dp.toPx(), join = StrokeJoin.Round))
                        if (over) head(xz, yt + 8.dp.toPx(), 0f, 1f) else head(x2, y2, -1f, 0f)
                        lx = x; ly = (y1 + y2) / 2
                    }
                    if (e.label.isNotEmpty()) {
                        val t = m.measure(pen.b.t(e.label), TextStyle(fontSize = 12.sp, color = ink), overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = androidx.compose.ui.unit.Constraints(maxWidth = 150.dp.roundToPx()))
                        val x = (lx - t.size.width / 2f).coerceIn(0f, max(0f, size.width - t.size.width)); val y = ly - t.size.height / 2f
                        drawRect(bg, Offset(x - 4.dp.toPx(), y), Size(t.size.width + 8.dp.toPx(), t.size.height.toFloat()))
                        drawText(t, topLeft = Offset(x, y))
                    }
                }
            }
            p.nodes.forEach { n ->
                Box(Modifier.offset(left(n), top[n.col]).size(nw[n.col], nh).clip(SMALL).background(AdeCard).border(1.dp, AdeWeak.copy(alpha = 0.7f), SMALL).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                    Text(pen.b.t(n.label), fontSize = 13.sp, lineHeight = 17.sp, color = AdeText, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

// ---------- 图表 ----------
internal fun adeShort(v: Double): String {
    val a = abs(v)
    fun f(x: Double, u: String) = adePlain((v / x * 10).roundToInt() / 10.0) + u
    return if (a >= 1e8) f(1e8, "亿") else if (a >= 1e4) f(1e4, "万") else adeShow(v)
}

/** 纵轴的刻度：四格左右的整数 */
internal fun adeTicks(p: AdePart): List<Double> {
    val stack = p.kind == "stack"
    val bars = p.kind != "line"
    val tops = if (stack) p.x.indices.map { i -> p.series.sumOf { it.v.getOrNull(i) ?: 0.0 } } else p.series.flatMap { it.v.filterNotNull() }
    val all = p.series.flatMap { it.v.filterNotNull() }
    if (all.isEmpty()) return listOf(0.0, 1.0)
    var hi = tops.max(); var lo = all.min()
    if (bars || (lo >= 0 && lo < hi * .6)) lo = min(0.0, lo)
    if (bars) hi = max(0.0, hi)
    if (hi == lo) hi = lo + 1
    val raw = (hi - lo) / 4
    val e = 10.0.pow(floor(log10(raw)))
    val s = (raw / e).let { if (it <= 1) 1.0 else if (it <= 2) 2.0 else if (it <= 2.5) 2.5 else if (it <= 5) 5.0 else 10.0 } * e
    val from = floor(lo / s).roundToInt(); val to = ceil(hi / s - 1e-9).roundToInt()
    return (from..to).map { it * s }
}

@Composable
private fun ChartView(pen: Pen, p: AdePart) {
    val key = "t" + p.at
    val table = pen.st.ui[key] == 1
    Head(pen, p) {
        if (p.unit.isNotEmpty()) Text(pen.b.t(p.unit), fontSize = 12.5.sp, color = AdeDim)
        Tool(if (table) "看图" else "看数据表", painterResource(R.drawable.ic_table), tint = if (table) AdeBlue else AdeDim) { pen.edit { pen.st.ui[key] = if (table) 0 else 1 } }
    }
    val unit = pen.b.t(p.unit)
    if (table) {
        val sum = if (p.kind == "share") p.series.firstOrNull()?.v?.sumOf { it ?: 0.0 } ?: 0.0 else 0.0
        MdTable(listOf("") + p.series.map { pen.b.t(it.name).ifEmpty { unit.ifEmpty { "数值" } } } + if (sum > 0) listOf("占比") else emptyList(),
            p.x.mapIndexed { i, x -> listOf(pen.b.t(x)) + p.series.map { s -> s.v.getOrNull(i)?.let(::adeShow) ?: "—" } + if (sum > 0) listOf("${((p.series[0].v.getOrNull(i) ?: 0.0) / sum * 100).roundToInt()}%") else emptyList() }, pen.host.copy)
        return
    }
    if (p.kind == "share") { ShareView(pen, p, unit); return }
    var at by remember(p.at, pen.b.key) { mutableStateOf<Int?>(null) }
    val i = at?.takeIf { it in p.x.indices }
    // 平时是图例；点了哪一处，就在同一行写那一处的数
    if (p.series.size > 1 || i != null) Legend(pen, p, i, unit)
    else if (p.kind == "line" || p.x.size > 12) Text("点一下看数值", fontSize = 12.sp, color = AdeWeak)
    Plot(pen, p, i) { at = if (at == it) null else it }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(pen: Pen, p: AdePart, at: Int?, unit: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (at != null) Text(pen.b.t(p.x[at]), fontSize = 12.5.sp, color = AdeText, fontWeight = FontWeight.SemiBold)
        p.series.forEachIndexed { j, s ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(9.dp).background(hue(j), RoundedCornerShape(3.dp)))
                val name = pen.b.t(s.name).ifEmpty { if (p.series.size > 1) "${j + 1}" else "" }
                if (name.isNotEmpty()) Text(name, fontSize = 12.5.sp, color = AdeDim)
                if (at != null) Text(s.v.getOrNull(at)?.let { "${adeShow(it)} $unit".trim() } ?: "—", fontSize = 12.5.sp, color = AdeText, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun ShareView(pen: Pen, p: AdePart, unit: String) {
    val v = p.series.firstOrNull()?.v.orEmpty()
    var l = p.x.mapIndexed { i, x -> pen.b.t(x) to (v.getOrNull(i) ?: 0.0) }.sortedByDescending { it.second }
    if (l.size > 6) l = l.take(5) + ("其他" to l.drop(5).sumOf { it.second })
    val sum = l.sumOf { it.second }.takeIf { it > 0 } ?: 1.0
    Row(Modifier.fillMaxWidth().height(22.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        l.forEachIndexed { i, x -> if (x.second > 0) Box(Modifier.weight(max(0.004f, (x.second / sum).toFloat())).fillMaxHeight().background(hue(i), RoundedCornerShape(4.dp))) }
    }
    l.forEachIndexed { i, (n, x) ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(9.dp).background(hue(i), RoundedCornerShape(3.dp)))
            Text(n, Modifier.weight(1f), fontSize = 13.5.sp, color = AdeText)
            Text("${adeShow(x)} $unit".trim(), fontSize = 12.5.sp, color = AdeDim)
            Text("${(x / sum * 100).roundToInt()}%", Modifier.width(42.dp), fontSize = 13.5.sp, color = AdeText, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
        }
    }
}

@Composable
private fun Plot(pen: Pen, p: AdePart, at: Int?, onTap: (Int) -> Unit) {
    val n = p.x.size
    if (n == 0) return
    val m = rememberTextMeasurer()
    val ticks = remember(p) { adeTicks(p) }
    val bars = p.kind != "line"; val stack = p.kind == "stack"
    val style = TextStyle(fontSize = 11.sp, color = AdeDim)
    val left = with(LocalDensity.current) { ticks.maxOf { m.measure(adeShort(it), style).size.width }.toDp() } + 8.dp
    val right = if (bars) 2.dp else 8.dp
    val grid = AdeBorder; val base = AdeWeak; val ink = AdeText; val bg = AdeBg
    val say = (pen.b.t(p.title).ifEmpty { "图表" }) + "，" + p.x.indices.take(12).joinToString("；") { i -> pen.b.t(p.x[i]) + " " + p.series.joinToString("、") { s -> pen.b.t(s.name) + (s.v.getOrNull(i)?.let(::adeShow) ?: "—") } }
    Canvas(Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = say }.pointerInput(p) {
        detectTapGestures { o ->
            val l = left.toPx(); val w = size.width - l - right.toPx()
            onTap((if (bars) floor((o.x - l) / w * n).toInt() else if (n == 1) 0 else ((o.x - l) / w * (n - 1)).roundToInt()).coerceIn(0, n - 1))
        }
    }) {
        val l = left.toPx(); val w = size.width - l - right.toPx(); val tp = 16.dp.toPx(); val ih = size.height - tp - 24.dp.toPx()
        val lo = ticks.first(); val hi = ticks.last()
        fun y(v: Double) = (tp + ih - (v - lo) / (hi - lo) * ih).toFloat()
        fun x(i: Int) = if (bars) l + (i + .5f) * w / n else if (n == 1) l + w / 2 else l + i * w / (n - 1)
        ticks.forEach { t ->
            drawLine(if (abs(t) < 1e-12) base else grid, Offset(l, y(t)), Offset(l + w, y(t)), 1.dp.toPx())
            val s = m.measure(adeShort(t), style); drawText(s, topLeft = Offset(l - 8.dp.toPx() - s.size.width, y(t) - s.size.height / 2))
        }
        // 横轴的字：放不下就隔几个写一个
        val cw = 90.dp.toPx()
        val names = p.x.map { m.measure(pen.b.t(it), style, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = androidx.compose.ui.unit.Constraints(maxWidth = cw.roundToInt())) }
        val step = w / max(1, if (bars) n else n - 1)
        val every = max(1, ceil((names.maxOf { it.size.width } + 10.dp.toPx()) / step).toInt())
        names.forEachIndexed { i, s ->
            if (i % every != 0) return@forEachIndexed
            val c = (x(i) - s.size.width / 2f).coerceIn(if (bars) 0f else l - 4.dp.toPx(), size.width - s.size.width)
            drawText(s, topLeft = Offset(c, size.height - s.size.height - 2.dp.toPx()))
        }
        if (at != null) drawLine(base, Offset(x(at), tp), Offset(x(at), tp + ih), 1.dp.toPx())
        if (bars) {
            val slot = w / n; val k = if (stack) 1 else p.series.size; val g = 2.dp.toPx()
            val bw = ((slot * .72f - (k - 1) * g) / k).coerceIn(2.dp.toPx(), 24.dp.toPx())
            fun bar(x0: Float, y0: Float, y1: Float, c: Color, round: Boolean) {
                val h = abs(y0 - y1); if (h < .5f) return
                val r = CornerRadius(if (round) min(4.dp.toPx(), min(bw / 2, h)) else 0f)
                val z = CornerRadius.Zero; val box = Rect(x0, min(y0, y1), x0 + bw, max(y0, y1))
                drawPath(Path().apply { addRoundRect(if (y1 <= y0) RoundRect(box, r, r, z, z) else RoundRect(box, z, z, r, r)) }, c)
            }
            for (i in 0 until n) {
                if (stack) {
                    var acc = 0.0
                    val last = p.series.indexOfLast { (it.v.getOrNull(i) ?: 0.0) > 0 }
                    p.series.forEachIndexed { j, s ->
                        val v = s.v.getOrNull(i) ?: 0.0
                        if (v <= 0) return@forEachIndexed
                        val y0 = y(acc) - if (acc > 0) g else 0f
                        acc += v
                        bar(x(i) - bw / 2, y0, min(y0, y(acc)), hue(j), j == last)
                    }
                } else p.series.forEachIndexed { j, s ->
                    val v = s.v.getOrNull(i) ?: return@forEachIndexed
                    val x0 = x(i) - (k * bw + (k - 1) * g) / 2 + j * (bw + g)
                    bar(x0, y(max(0.0, lo)), y(v), hue(j), true)
                    if (k == 1 && n <= 12) {
                        val t = m.measure(adeShort(v), style.copy(color = ink))
                        if (t.size.width < slot - 3.dp.toPx()) drawText(t, topLeft = Offset(x(i) - t.size.width / 2f, if (v < 0) y(v) + 1.dp.toPx() else y(v) - t.size.height - 1.dp.toPx()))
                    }
                }
            }
        } else p.series.forEachIndexed { j, s ->
            val path = Path(); var on = false
            for (i in 0 until n) { val v = s.v.getOrNull(i); if (v == null) { on = false; continue }; if (on) path.lineTo(x(i), y(v)) else path.moveTo(x(i), y(v)); on = true }
            drawPath(path, hue(j), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val e = s.v.indexOfLast { it != null }
            for (i in 0 until n) {
                val v = s.v.getOrNull(i) ?: continue
                // 最后一个点、前后都断开的点、点中的那一处
                if (i == e || i == at || n <= 2 || (s.v.getOrNull(i - 1) == null && s.v.getOrNull(i + 1) == null)) {
                    drawCircle(bg, 6.dp.toPx(), Offset(x(i), y(v))); drawCircle(hue(j), 4.dp.toPx(), Offset(x(i), y(v)))
                }
            }
        }
    }
}

// ---------- 普通表格、diff、JSON、文件树 ----------
/** 三行以上：点表头排序（合计行留在最下面）；右上角能整张复制 */
@Composable
internal fun MdTable(headers: List<String>, rows: List<List<String>>, copy: (String) -> Unit) {
    val many = rows.size >= 3
    var sort by androidx.compose.runtime.saveable.rememberSaveable(headers) { mutableStateOf(-1 to 0) }
    var query by androidx.compose.runtime.saveable.rememberSaveable(headers) { mutableStateOf<String?>(null) }
    val shown = remember(rows, sort, query) {
        sortRows(rows, sort.first, sort.second).let { l -> query?.trim()?.takeIf { it.isNotEmpty() }?.let { q -> l.filter { r -> r.any { cellText(it).contains(q, true) } } } ?: l }
    }
    Column {
        val big = rows.size >= 8
        val copyAll = { copy((listOf(headers) + shown).joinToString("\n") { r -> r.joinToString("\t") { cellText(it).replace('\n', ' ') } }) }
        if (big) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (query != null) Input(query!!, "筛选", Modifier.weight(1f)) { query = it } else Spacer(Modifier.weight(1f))
            Tool(if (query == null) "筛选" else "不筛选", if (query == null) Icons.Default.Search else Icons.Default.Close) { query = if (query == null) "" else null }
            CopyIcon("复制表格", copyAll)
        }
        Row {
        Column(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()).clip(SMALL).border(1.dp, AdeBorder, SMALL)) {
            // 每一列按里面最宽的来，短的列不白占地方
            val m = rememberTextMeasurer()
            val d = LocalDensity.current
            val widths = remember(headers, rows) {
                headers.indices.map { c ->
                    val w = (listOf(headers[c]) + rows.take(200).map { it.getOrElse(c) { "" } }).maxOf { m.measure(cellText(it).take(60), TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold), softWrap = false).size.width }
                    with(d) { w.toDp() + (if (many) 32.dp else 18.dp) }.coerceIn(48.dp, 200.dp)
                }
            }
            Row(Modifier.background(AdeSubtle)) {
                headers.forEachIndexed { c, h ->
                    val on = sort.first == c && sort.second != 0
                    Row(
                        Modifier.width(widths[c]).then(if (many) Modifier.clickable(onClickLabel = "排序") { sort = if (!on) c to 1 else if (sort.second == 1) c to -1 else -1 to 0 } else Modifier).padding(8.dp, 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(buildInlineMarkdown(h), Modifier.weight(1f, fill = false), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = if (on) AdeBlue else AdeText)
                        if (on) Text(if (sort.second > 0) " ↑" else " ↓", fontSize = 12.sp, color = AdeBlue)
                    }
                }
            }
            shown.forEachIndexed { i, r ->
                HorizontalDivider(Modifier.width(widths.fold(0.dp) { a, b -> a + b }), color = AdeBorder)
                Row(Modifier.background(if (i % 2 == 0) AdeCodeBg else AdeBg)) {
                    headers.indices.forEach { c -> Text(buildInlineMarkdown(r.getOrElse(c) { "" }), Modifier.width(widths[c]).padding(8.dp, 6.dp), fontSize = 12.5.sp, lineHeight = 18.sp, color = AdeText) }
                }
            }
        }
        // 行少的表：复制放在旁边，不另占一行
        if (many && !big) CopyIcon("复制表格", copyAll)
        }
    }
}

/** 代码块里认得出的几种：diff 上色、JSON 能折叠、目录能收起；认不出给 false，照普通代码画 */
@Composable
internal fun SmartCode(code: String, lang: String): Boolean {
    val kind = remember(code, lang) {
        val l = lang.lowercase(); val lines = code.split('\n')
        when {
            l == "diff" || l == "patch" || (l.isEmpty() && lines.any { Regex("^@@ .*@@").containsMatchIn(it) }) -> "diff"
            (l == "json" || (l.isEmpty() && Regex("^\\s*[\\[{]").containsMatchIn(code))) && code.length < 100_000 && lines.size !in 2..8 && jsonOf(code) != null -> "json"
            l.isEmpty() || l == "text" || l == "tree" -> if (treeOf(lines) != null) "tree" else ""
            else -> ""
        }
    }
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 19.sp, color = AdeText)
    when (kind) {
        "diff" -> Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp).width(IntrinsicSize.Max)) {
            code.split('\n').take(2000).forEach { l ->
                val head = Regex("^(\\+\\+\\+|---|diff |index |@@)").containsMatchIn(l)
                Text(l.ifEmpty { " " }, Modifier.fillMaxWidth().background(if (head) Color.Transparent else when (l.firstOrNull()) { '+' -> AdeGreen.copy(alpha = 0.17f); '-' -> AdeRed.copy(alpha = 0.17f); else -> Color.Transparent }).padding(horizontal = 10.dp), style = mono, color = if (head) AdeDim else AdeText, softWrap = false)
            }
        }
        "json" -> {
            val shut = remember(code) { mutableStateMapOf<String, Boolean>() }
            val rows = remember(code, shut.toMap()) { jsonRows(jsonOf(code)!!, shut) }
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                rows.forEach { r ->
                    Row(Modifier.then(if (r.path != null) Modifier.clickable(onClickLabel = if (r.open) "收起" else "展开") { shut[r.path] = r.open } else Modifier).padding(start = (8 + r.depth * 14).dp, end = 10.dp)) {
                        Text(if (r.path == null) "  " else if (r.open) "▾ " else "▸ ", style = mono, color = AdeDim)
                        if (r.name.isNotEmpty()) Text(r.name + ": ", style = mono, color = AdeBlue, softWrap = false)
                        Text(r.text, style = mono, color = if (r.str) AdeGreen else if (r.leaf) AdeAmber else AdeText, softWrap = false)
                    }
                }
            }
        }
        "tree" -> {
            val lines = remember(code) { code.split('\n') }
            val info = remember(code) { treeOf(lines)!! }
            val shut = remember(code) { mutableStateMapOf<Int, Boolean>() }
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                var hide = Int.MAX_VALUE
                lines.forEachIndexed { i, l ->
                    val (d, dir) = info[i]
                    if (d > hide) return@forEachIndexed
                    hide = if (shut[i] == true) d else Int.MAX_VALUE
                    Text(if (shut[i] == true) "$l  …" else l, Modifier.then(if (dir) Modifier.clickable(onClickLabel = if (shut[i] == true) "展开" else "收起") { shut[i] = shut[i] != true } else Modifier).padding(horizontal = 10.dp), style = mono, fontWeight = if (dir) FontWeight.SemiBold else null, softWrap = false)
                }
            }
        }
        else -> return false
    }
    return true
}

private fun jsonOf(t: String): Any? = runCatching {
    val k = org.json.JSONTokener(t)
    k.nextValue().takeIf { (it is org.json.JSONObject || it is org.json.JSONArray) && k.nextClean() == '\u0000' }
}.getOrNull()

private class JsonRow(val depth: Int, val name: String, val text: String, val path: String?, val open: Boolean, val leaf: Boolean = false, val str: Boolean = false)

private fun jsonRows(root: Any, shut: Map<String, Boolean>): List<JsonRow> {
    val out = mutableListOf<JsonRow>()
    fun go(v: Any?, name: String, path: String, d: Int, tail: String) {
        val kids: List<Pair<String, Any?>> = when (v) {
            is org.json.JSONObject -> v.keys().asSequence().map { org.json.JSONObject.quote(it) to v.opt(it) }.toList()
            is org.json.JSONArray -> List(v.length()) { "" to v.opt(it) }
            else -> { out += JsonRow(d, name, (if (v is String) org.json.JSONObject.quote(v).replace("\\/", "/") else v.toString()) + tail, null, false, true, v is String); return }
        }
        val (a, z) = if (v is org.json.JSONArray) "[" to "]" else "{" to "}"
        if (kids.isEmpty()) { out += JsonRow(d, name, a + z + tail, null, false); return }
        val open = !(shut[path] ?: (d >= 2 || kids.size > 60))
        out += JsonRow(d, name, if (open) a else "$a ${kids.size} 项 $z$tail", path, open)
        if (!open) return
        kids.take(300).forEachIndexed { i, (k, x) -> go(x, k, "$path/$i", d + 1, if (i < kids.lastIndex) "," else "") }
        if (kids.size > 300) out += JsonRow(d + 1, "", "… 还有 ${kids.size - 300} 项", null, false)
        out += JsonRow(d, "", z + tail, null, false)
    }
    go(root, "", "", 0, "")
    return out
}
