package dev.yoloade.mobile

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

/** 「写成专业 prompt」：电脑上的模型看最近的对话和这次写的，指出哪里没说清，替你写成一段专业的 prompt，再给几个方向点选。写成的话和电脑上的 app/ui/expert.js 一样 */
internal data class AskOpt(val see: String, val term: String)
internal data class AskQ(val q: String, val look: Boolean, val opts: List<AskOpt>)
/** names：专业的叫法和它是什么；from：没写新的时候，根据你说的哪句写的 */
internal data class AskHelp(val prompt: String, val ask: List<AskQ>, val goal: String = "", val issues: List<String> = emptyList(), val names: List<Pair<String, String>> = emptyList(), val from: String = "")
/** 用户反复提、一直没说清要改成什么样的那件事；at：看到他几点说的那句为止 */
data class Nudge(val about: String, val times: Int, val term: String, val at: Long)
/** 选了「做成样例」 */
internal const val ASK_LOOK = -1
/** to：填回哪个输入框（任务 id，空的是新建任务）；not：给过、都没看上的方向 */
internal data class AskSheet(val to: String, val text: String, val res: AskHelp? = null, val picks: Map<Int, Int> = emptyMap(), val not: List<String> = emptyList(), val nudge: Nudge? = null)

internal fun parseAsk(j: JSONObject): AskHelp? {
    // 电脑还是旧版：只有 say
    val prompt = j.optString("prompt").ifBlank { j.optString("say") }.trim().ifEmpty { return null }
    val list = j.optJSONArray("ask")
    val issues = j.optJSONArray("issues")?.let { l -> (0 until l.length()).map(l::optString).filter { it.isNotBlank() } }.orEmpty()
    val names = j.optJSONArray("names")?.let { l -> (0 until l.length()).mapNotNull { l.optJSONObject(it)?.let { n -> n.optString("term") to n.optString("what") } }.filter { it.first.isNotBlank() } }.orEmpty()
    return AskHelp(prompt, (0 until (list?.length() ?: 0)).mapNotNull { i ->
        val a = list!!.optJSONObject(i) ?: return@mapNotNull null
        val o = a.optJSONArray("opts") ?: return@mapNotNull null
        val opts = (0 until o.length()).mapNotNull { k -> o.optJSONObject(k)?.let { AskOpt(it.optString("see"), it.optString("term")) } }
        if (opts.size < 2) null else AskQ(a.optString("q"), a.optBoolean("look"), opts)
    }, if (j.isNull("goal")) "" else j.optString("goal").trim(), issues, names, if (j.isNull("from")) "" else j.optString("from").trim())
}

/** 换进输入框的那段：写好的 prompt，点选的结果接在后面 */
internal fun askText(res: AskHelp, picks: Map<Int, Int>): String {
    val lines = mutableListOf<String>()
    var left = false
    res.ask.forEachIndexed { i, a ->
        val p = picks[i]
        val o = p?.let { a.opts.getOrNull(it) }
        when {
            o != null -> lines += "- ${a.q}：${o.term}（${o.see}）"
            p == ASK_LOOK -> lines += "- ${a.q}：还没定，先把这几种各做一个能直接看的小样例，放在一个本地网页里让我选，选好再改正式的内容：${a.opts.joinToString("；") { it.term }}"
            else -> left = true
        }
    }
    if (left) lines += "- 其他没提到的，你按最合适的定，开头用一句话告诉我怎么定的。"
    return listOf(res.prompt, lines.joinToString("\n")).filter { it.isNotEmpty() }.joinToString("\n\n")
}

@Composable
internal fun AskPanel(s: MobileState) {
    val a = s.asking ?: return
    val res = a.res
    when {
        res == null -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text("在重写…", fontSize = 14.sp, color = AdeDim)
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            a.nudge?.let { Text("「${it.about}」提了 ${it.times} 次，还没说清要改成什么样", fontSize = 13.sp, lineHeight = 19.sp, color = AdeDim) }
            if (res.from.isNotEmpty()) Text("根据你最近说的：「${hideAttachmentPaths(res.from)}」", fontSize = 13.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, color = AdeDim)
            if (res.goal.isNotEmpty()) AskPart("你要办的事") { Text(res.goal, fontSize = 14.sp, lineHeight = 21.sp, color = AdeText) }
            if (res.names.isNotEmpty()) AskPart("专业的叫法") { res.names.forEach { (term, what) ->
                Text(term, fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = AdeText)
                if (what.isNotBlank()) Text(what, fontSize = 13.sp, lineHeight = 19.sp, color = AdeDim)
            } }
            if (res.issues.isNotEmpty()) AskPart("原来写的问题") { res.issues.forEach { Text("· $it", fontSize = 14.sp, lineHeight = 21.sp, color = AdeDim) } }
            Surface(shape = AdeShape, color = AdeCard, border = BorderStroke(1.dp, AdeDim.copy(alpha = 0.3f)), modifier = Modifier.fillMaxWidth()) {
                SelectionContainer { Text(res.prompt, Modifier.padding(horizontal = 14.dp, vertical = 11.dp), fontSize = 14.sp, lineHeight = 22.sp, color = AdeText) }
            }
            res.ask.forEachIndexed { i, q ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(q.q, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = AdeText)
                    q.opts.forEachIndexed { k, o -> AskRow(o.see, o.term, a.picks[i] == k) { s.pickAsk(i, k) } }
                    if (q.look) AskRow("看了才知道", "每种做一个小样例给我选", a.picks[i] == ASK_LOOK) { s.pickAsk(i, ASK_LOOK) }
                }
            }
            Text(if (res.ask.isEmpty()) "填进去以后还能改，再点一下图标恢复原文" else "不选的由 AI 按最合适的定", fontSize = 12.5.sp, color = AdeDim)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ s.otherAsk() }) { Text(if (res.ask.isNotEmpty()) "换一批" else "重写") }
                Button({ s.useAsk() }, Modifier.weight(1f).height(48.dp), shape = AdeShape) { Text("填进输入框") }
            }
        }
    }
}

/** 正在写 prompt：一条小字，点了不写了 */
@Composable
internal fun AskBusyChip(cancel: () -> Unit) {
    Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp).heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = AdeBlue)
        Spacer(Modifier.width(8.dp))
        Text("正在看最近的对话，写专业 prompt…", Modifier.weight(1f, fill = false), fontSize = 13.sp, color = AdeText)
        TextButton(cancel) { Text("取消", fontSize = 13.sp) }
    }
}

/** 同一件事提了几次还没说清：呼吸亮的一条，点了用专业的说法写成 prompt */
@Composable
internal fun NudgeChip(n: Nudge, onClick: () -> Unit) {
    val glow by rememberInfiniteTransition(label = "nudge").animateFloat(0.25f, 0.9f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "glow")
    Surface(onClick = onClick, shape = AdeShape, color = AdeWash, border = BorderStroke(1.5.dp, AdeBlue.copy(alpha = glow)), modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_expert), null, Modifier.size(17.dp), tint = AdeBlue)
            Spacer(Modifier.width(8.dp))
            Text("换个问法：${n.term}", fontSize = 13.sp, color = AdeBlue, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AskPart(title: String, body: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(title, fontSize = 12.5.sp, color = AdeDim)
    body()
}

@Composable
private fun AskRow(see: String, term: String, on: Boolean, pick: () -> Unit) {
    Surface(
        onClick = pick, shape = AdeShape, color = if (on) AdeWash else AdeCard,
        border = BorderStroke(if (on) 1.5.dp else 1.dp, if (on) AdeBlue else AdeDim.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().semantics { role = Role.RadioButton; selected = on }
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text(see, fontSize = 14.sp, lineHeight = 20.sp, color = AdeText)
            Text(term, fontSize = 12.5.sp, lineHeight = 18.sp, color = AdeDim)
        }
    }
}
