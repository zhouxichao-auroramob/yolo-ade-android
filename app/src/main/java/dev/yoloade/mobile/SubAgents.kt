package dev.yoloade.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** CLI 自己开的子代理；id 是它在电脑上的记录文件 */
data class SubAgent(val id: String, val name: String, val running: Boolean)

/** 给主代理看的称呼：名字 + 它认得的编号（跟电脑上写的一样） */
internal fun subRef(x: SubAgent) = "「${x.name}」（ID：${x.id.substringAfterLast('/').removeSuffix(".jsonl").removeSuffix(".db").removePrefix("agent-")}）"

/** 子代理没有自己的输入口：话和「停」都由主代理原样转过去 */
internal fun subSay(x: SubAgent, text: String) = "把下面这段话原样转给子代理${subRef(x)}，它做完了就接着叫它做；你手上的事照常，转不过去就直接告诉我：\n\n${text.trim()}"
internal fun subStop(x: SubAgent) = "停掉子代理${subRef(x)}，只停它，别的照常；停好后用一句话告诉我它做到哪了。"

@Composable
internal fun SubAgentsPanel(s: MobileState) {
    val task = s.overview.tasks.firstOrNull { it.id == s.subTask } ?: return
    // 做完一阵的会从列表里消失：正看着的那个留着
    var seen by remember { mutableStateOf<SubAgent?>(null) }
    val list = task.subs
    val x = list.firstOrNull { it.id == s.subId } ?: seen?.copy(running = false) ?: list.firstOrNull()
    if (x == null) { Text("子代理都做完了", fontSize = 14.sp, color = AdeDim); return }
    LaunchedEffect(x) { seen = x }
    if (list.size > 1) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        list.forEach {
            Text(
                (if (it.running) "● " else "") + it.name,
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (it.id == x.id) AdeBlue.copy(alpha = 0.18f) else AdeSubtle)
                    .clickable { seen = null; s.subId = it.id }.padding(10.dp, 8.dp),
                fontSize = 13.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    } else Text(x.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AdeText)

    var lines by remember(x.id) { mutableStateOf<List<Line>?>(null) }
    var err by remember(x.id) { mutableStateOf("") }
    LaunchedEffect(x.id, x.running, s.online) {
        while (true) {
            try { lines = s.subLines(task.id, x.id); err = "" }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (lines == null) err = e.message ?: "没取到" }
            delay(if (x.running) 4000 else 15_000)
        }
    }
    val shown = lines
    var brief by remember(x.id) { mutableStateOf(false) }
    when {
        err.isNotEmpty() -> Text(err, fontSize = 13.5.sp, color = AdeAmber)
        shown == null -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        shown.isEmpty() -> Text("还没有内容", fontSize = 14.sp, color = AdeDim)
        else -> shown.forEachIndexed { i, m ->
            if (i == 0 && m.role == "user") Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(AdeSubtle).clickable { brief = !brief }.padding(12.dp, 9.dp)) {
                Text("交给它的任务", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AdeText)
                if (brief) MarkdownContent(m.text, {}, Modifier.padding(top = 6.dp))
                else Text(m.text.replace(Regex("[#*`>\\s]+"), " ").trim(), fontSize = 12.5.sp, color = AdeDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else Column(Modifier.fillMaxWidth()) {
                Text("${if (m.role == "user") "后来给它的" else "它说"}　${formatTime(m.at)}", fontSize = 12.sp, color = AdeDim)
                MarkdownContent(m.text, {}, Modifier.padding(top = 3.dp))
            }
        }
    }
    val draft = s.subDrafts[x.id].orEmpty()
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(draft, { s.subDrafts[x.id] = it }, Modifier.weight(1f), placeholder = { Text("给它补充要求…", fontSize = 14.sp) }, maxLines = 5, shape = AdeShape)
        IconButton({ s.subTell(task.id, x, draft) }, enabled = s.online && !s.working && draft.isNotBlank()) {
            TapLabel(s.tap, "sub/say") { Icon(Icons.AutoMirrored.Filled.Send, "发送") }
        }
        if (x.running) IconButton({ s.subHalt(task.id, x) }, enabled = s.online && !s.working) {
            TapLabel(s.tap, "sub/stop") { Box(Modifier.size(14.dp).background(AdeText, RoundedCornerShape(3.dp)).semantics { contentDescription = "停掉这个子代理" }) }
        }
    }
}
