package dev.yoloade.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val AdeBlue get() = Looks.now.blue
internal val AdeAmber get() = Looks.now.amber
internal val AdeGreen get() = Looks.now.green
internal val AdeRed get() = Looks.now.red
internal val AdeDim get() = Looks.now.dim
internal val AdeText get() = Looks.now.text
internal val AdeCard get() = Looks.now.card
internal val AdeSubtle get() = Looks.now.subtle
internal val AdeCodeBg get() = Looks.now.card
internal val AdeBg get() = Looks.now.bg
internal val AdeBorder get() = Looks.now.border
internal val AdeWash get() = Looks.now.wash
internal val AdeWeak get() = Looks.now.weak
internal val AdeInline get() = Looks.now.code
internal val AdeOnBlue get() = Looks.now.onBlue
/** 提醒的底色：橙色淡淡盖在卡片上 */
internal val AdeWarnBg get() = Looks.now.run { androidx.compose.ui.graphics.lerp(card, amber, 0.18f) }
internal val AdeShape = RoundedCornerShape(16.dp)

private val INLINE_TOKEN_RE = Regex(
    "`([^`]+)`|\\*\\*([^*]+)\\*\\*|\\*([^*\n]+)\\*|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|\\[([^\\]]+)]\\(<([^>]+)>\\)|\\[([^\\]]+)]\\(([^)\\s]+)\\)|(https?://[^\\s<>\"）)，。、]+)" +
        // 直接写在句子里的电脑路径：/…/报告.html、~/…/录屏.mp4
        "|(?<![\\w/.~:-])((?:/|~/)[^\\s<>\"`）)，。、；]+\\.[A-Za-z0-9]{2,8})(?![\\w/])"
)

private fun AnnotatedString.Builder.fileLink(label: String, target: String) {
    val path = cleanPath(target)
    val style = SpanStyle(fontFamily = FontFamily.Monospace, color = AdeBlue, background = AdeInline)
    if (LocalFiles.isLocal(path)) {
        pushLink(LinkAnnotation.Clickable("file", TextLinkStyles(style.copy(textDecoration = TextDecoration.Underline))) { LocalFiles.open?.invoke(path) })
    } else pushStyle(style)
    append(label)
    pop()
}

/** 消息里一条看着能跑的命令：点了用 ! 在电脑上这个任务的终端里跑（Claude Code / Gemini / Codex 都认行首的 !），对齐 Mac */
internal object RunCmd {
    @Volatile var run: ((String) -> Unit)? = null
    private val WORDS = "bash sh zsh source cd npm npx pnpm yarn bun node deno python python3 pip pip3 uv git gh brew open make cargo go swift xcodebuild xcrun chmod cat tail head grep rg curl docker kubectl adb flutter gradle mvn java ssh scp rsync tar unzip mkdir cp mv lsof kill pkill env export ade codex claude agy gemini".split(" ").toSet()
    private val BANG = Regex("^\\s*!\\s*[A-Za-z_./~][\\w./~=-]*\\s+\\S")
    private val ENV = Regex("^(?:[A-Z_][A-Z0-9_]*=(?:\"[^\"]*\"|'[^']*'|\\S*)\\s+)+")
    private val NOT_CMD = "select insert update delete alter create drop with const let var return import from def class function error warning usage".split(" ").toSet()
    /** 名单里没有的命令看写法：英文小写开头、带「-x / --xx」参数，或者 for … done 这种整句；前面可以有 A=b */
    private fun shape(t: String): Boolean {
        val b = t.replace(ENV, "")
        if (Regex("^(for|while|until)\\s.+;\\s*do\\s.+;\\s*done\\b").containsMatchIn(b) || Regex("^if\\s.+;\\s*then\\s.+;\\s*fi\\b").containsMatchIn(b)) return true
        return Regex("^[a-z][a-z0-9._+-]*\\s").containsMatchIn(b) && b.substringBefore(' ') !in NOT_CMD && Regex("\\s-{1,2}[a-zA-Z][\\w-]*(?=[\\s=]|$)").containsMatchIn(b) &&
            !Regex("[\\u4e00-\\u9fff]").containsMatchIn(b.replace(Regex("\"[^\"]*\"|'[^']*'"), "").replace(Regex("\\s#.*$"), ""))
    }
    private fun lines(code: String) = code.replace(Regex("\\\\\\n\\s*"), " ").split("\n").map { it.trim().replace(Regex("^\\$\\s+"), "") }.filter { it.isNotEmpty() && !it.startsWith("#") }
    /** 并成一行才能用「!」跑；有 heredoc、引号跨行、行尾注释的并了会变样，不给按钮 */
    private fun oneLine(ls: List<String>): String? {
        if (ls.size < 2) return ls.firstOrNull()
        if (ls.any { l -> l.contains("<<") || Regex("\\s#").containsMatchIn(l) || l.count { it == '"' } % 2 == 1 || l.count { it == '\'' } % 2 == 1 }) return null
        return ls.reduce { a, l -> a + (if (Regex("(\\||&&|&|;|\\bdo|\\bthen|\\belse|[{(])$").containsMatchIn(a)) " " else "; ") + l }
    }
    /** 代码块里能跑的命令：写明是 shell 的都算；写明是别的语言的不算；没写的看写法（多行的每一行都得像）。对齐电脑 */
    fun block(raw: String, language: String): String? {
        // 它自己写了「! 命令」：就是让你跑的，去掉 ! 当 shell 命令
        val bang = BANG.containsMatchIn(raw)
        val code = if (bang) raw.replace(Regex("(?m)^\\s*!\\s*"), "") else raw
        val lang = language.trim().lowercase().ifEmpty { if (bang) "sh" else "" }
        if (lang.isNotEmpty() && lang !in setOf("sh", "bash", "zsh", "shell", "console", "terminal", "shell-session")) return null
        val ls = lines(code.trim()); val one = oneLine(ls) ?: return null
        if (one.length > 4000 || Regex("<[^\\s<>|&;]*[\\u4e00-\\u9fff][^<>]*>").containsMatchIn(one)) return null
        if (lang.isNotEmpty()) return one
        return one.takeIf { isCmd(one) && (ls.size < 2 || (shape(one) && Regex("^(for|while|until|if)\\s").containsMatchIn(one)) || ls.all(::isCmd)) }
    }
    /** 常见命令 + 至少一个参数；bash/sh 要跟脚本路径或 -c；「bash 3.2」「/bin/bash」「git」不算 */
    fun isCmd(raw: String): Boolean {
        val t = raw.trim()
        if (t.length > 2000 || t.contains('\n')) return false
        if (Regex("^\\./\\S").containsMatchIn(t)) return true
        val w = t.split(Regex("\\s+"))
        if (w.size < 2 || (w[0] !in WORDS && !shape(t))) return false
        if (Regex("^v?\\d+(\\.\\d+)*[a-z]?$", RegexOption.IGNORE_CASE).matches(w[1])) return false
        if (w[0] in setOf("bash", "sh", "zsh", "source")) return Regex("^-c$|/|\\.(sh|bash|zsh)$").containsMatchIn(w[1])
        return true
    }
    /** 句子里夹着的（`swift test`、`bash .../start.sh`）多半是在说它：行内的要带路径 / 参数、没有省略号才算 */
    fun isInlineCmd(raw: String): Boolean = isCmd(raw) && !raw.contains("...") && !raw.contains('…') && Regex("\\s(-{1,2}\\w|\\.{0,2}/|~/)").containsMatchIn(raw)
}

internal fun buildInlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (m in INLINE_TOKEN_RE.findAll(text)) {
        if (m.range.first > cursor) {
            append(text.substring(cursor, m.range.first))
        }
        when {
            // 代码样式里写的是电脑上的文件路径（汇报、日志）：点了在手机上打开
            m.groupValues[1].isNotEmpty() && LocalFiles.isLocal(m.groupValues[1]) -> {
                val path = cleanPath(m.groupValues[1])
                pushLink(LinkAnnotation.Clickable("file", TextLinkStyles(SpanStyle(fontFamily = FontFamily.Monospace, color = AdeBlue, background = AdeInline, textDecoration = TextDecoration.Underline))) { LocalFiles.open?.invoke(path) })
                append(" $path ")
                pop()
            }
            m.groupValues[1].isNotEmpty() && RunCmd.run != null && RunCmd.isInlineCmd(m.groupValues[1]) -> {
                val cmd = m.groupValues[1].trim()
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = AdeInline, color = AdeText, fontSize = 13.sp))
                append("\u2009$cmd\u2009")
                pop()
                pushLink(LinkAnnotation.Clickable("run", TextLinkStyles(SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = AdeBlue, background = AdeInline))) { RunCmd.run?.invoke(cmd) })
                append(" ! ")
                pop()
            }
            m.groupValues[1].isNotEmpty() -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        background = AdeInline,
                        color = AdeText,
                        fontSize = 13.sp
                    )
                )
                append("\u2009${m.groupValues[1]}\u2009")
                pop()
            }
            m.groupValues[2].isNotEmpty() -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold, color = AdeText))
                append(m.groupValues[2])
                pop()
            }
            m.groupValues[3].isNotEmpty() -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(m.groupValues[3])
                pop()
            }
            m.groupValues[4].isNotEmpty() && m.groupValues[5].isNotEmpty() -> {
                pushLink(
                    LinkAnnotation.Url(
                        url = m.groupValues[5],
                        styles = TextLinkStyles(SpanStyle(color = AdeBlue, textDecoration = TextDecoration.Underline))
                    )
                )
                append(m.groupValues[4])
                pop()
            }
            // [文字](<路径>)、[文字](路径)：指向电脑上的文件，点了在手机上打开（看不了的类型只显示）
            m.groupValues[6].isNotEmpty() && m.groupValues[7].isNotEmpty() -> fileLink(m.groupValues[6], m.groupValues[7])
            m.groupValues[8].isNotEmpty() && m.groupValues[9].isNotEmpty() -> fileLink(m.groupValues[8], m.groupValues[9])
            m.groupValues[11].isNotEmpty() -> if (LocalFiles.isLocal(m.value)) fileLink(m.value, m.value) else append(m.value)
            m.groupValues[10].isNotEmpty() -> {
                val url = m.groupValues[10]
                pushLink(
                    LinkAnnotation.Url(
                        url = url,
                        styles = TextLinkStyles(SpanStyle(color = AdeBlue, textDecoration = TextDecoration.Underline))
                    )
                )
                append(url)
                pop()
            }
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

@Composable
internal fun MarkdownContent(
    text: String,
    onCopyCode: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val blocks = remember(text) { parseMarkdownBlocks(text) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val size = when {
                        block.level <= 2 -> 16.sp
                        block.level == 3 -> 15.sp
                        else -> 14.5.sp
                    }
                    Text(
                        text = buildInlineMarkdown(block.text),
                        fontSize = size,
                        fontWeight = FontWeight.Bold,
                        color = AdeText,
                        lineHeight = (size.value + 6).sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                is MdBlock.Paragraph -> {
                    Text(
                        text = buildInlineMarkdown(block.lines.joinToString("\n")),
                        fontSize = 14.5.sp,
                        lineHeight = 21.sp,
                        color = AdeText
                    )
                }

                is MdBlock.CodeBlock -> {
                    // 回复里的组件：电脑认得出的画成组件，认不出的按原文摆
                    val ade = LocalAde.current
                    val hit = if (ade != null && block.language.equals("ade", true)) ade.second[remember(block) { adeHash(block.code) }]?.takeIf { it.parts.isNotEmpty() } else null
                    if (hit != null) androidx.compose.runtime.key(hit.key) { AdeBlockView(hit, ade!!.first) }
                    else Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AdeCodeBg)
                            .border(1.dp, AdeBorder, RoundedCornerShape(10.dp))
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(AdeCard)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                block.language.ifBlank { "code" },
                                fontSize = 11.sp,
                                color = AdeDim,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            val cmd = remember(block) { RunCmd.block(block.code, block.language) }
                            if (RunCmd.run != null && cmd != null) Text(
                                "! 跑",
                                fontSize = 11.sp,
                                color = AdeBlue,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { RunCmd.run?.invoke(cmd) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                            Text(
                                "复制",
                                fontSize = 11.sp,
                                color = AdeBlue,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onCopyCode(block.code) }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        if (!SmartCode(block.code, block.language)) Text(
                            text = block.code,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                            color = AdeText,
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(10.dp)
                        )
                    }
                }

                is MdBlock.ListBlock -> {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        block.items.forEach { item ->
                            Row(Modifier.fillMaxWidth().padding(start = (18 * item.depth.coerceAtMost(4)).dp), verticalAlignment = Alignment.Top) {
                                if (item.number == null) Text(if (item.depth % 2 == 0) "•" else "◦", color = AdeBlue, fontSize = 15.sp, modifier = Modifier.width(16.dp))
                                else Text(
                                    "${item.number}.",
                                    color = AdeBlue,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.widthIn(min = 22.dp).padding(end = 4.dp)
                                )
                                Text(
                                    text = buildInlineMarkdown(item.text),
                                    fontSize = 14.5.sp,
                                    lineHeight = 20.sp,
                                    color = AdeText,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                is MdBlock.Blockquote -> {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AdeCard)
                            .padding(vertical = 8.dp, horizontal = 10.dp)
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .heightIn(min = 20.dp)
                                .background(AdeBlue, RoundedCornerShape(2.dp))
                        )
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = buildInlineMarkdown(block.lines.joinToString("\n")),
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                            color = AdeDim,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdBlock.Table -> MdTable(block.headers, block.rows, onCopyCode)

                MdBlock.HorizontalRule -> {
                    HorizontalDivider(color = AdeBorder, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}

/** 别的任务、别的会话发来的：放左边，跟你说的分开；点名字打开那个任务 */
@Composable
private fun PeerMessage(msg: DisplayMessage, onCopy: (String) -> Unit, onOpenShortId: (String) -> Unit) {
    val body = msg.text.substringAfter('\n', "").trim()
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val task = msg.from != "session"
            Text(
                msg.text.substringBefore('\n'),
                fontSize = 12.sp,
                color = if (task) AdeBlue else AdeDim,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).clip(RoundedCornerShape(4.dp)).clickable(enabled = task) { onOpenShortId(msg.from.take(8)) }.padding(vertical = 2.dp)
            )
            if (msg.at > 0L) Text(formatTime(msg.at), fontSize = 11.sp, color = AdeDim.copy(alpha = 0.72f))
            Text("复制", fontSize = 11.sp, color = AdeDim.copy(alpha = 0.78f), modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { onCopy(body) }.padding(horizontal = 4.dp, vertical = 1.dp))
        }
        Surface(color = AdeCard, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, AdeBorder), modifier = Modifier.padding(top = 3.dp).widthIn(max = 560.dp)) {
            MarkdownContent(body, onCopy, Modifier.padding(12.dp, 9.dp))
        }
    }
}

@Composable
internal fun MessageBubble(
    msg: DisplayMessage,
    task: Task,
    foldTodo: Boolean,
    onCopy: (String) -> Unit,
    onOpenShortId: (String) -> Unit,
    loadImage: ImageLoader? = null,
    loadPoster: PosterLoader? = null,
    /** 这段对话里单独摆出来过的图，回复里再提到就不重复摆 */
    shown: Set<String> = emptySet(),
    ade: AdeHost? = null
) {
    if (ade != null && msg.ades.isNotEmpty()) {
        val by = remember(msg.ades) { msg.ades.associateBy { it.mark } }
        androidx.compose.runtime.CompositionLocalProvider(LocalAde provides (ade to by)) { MessageBubble(msg, task, foldTodo, onCopy, onOpenShortId, loadImage, loadPoster, shown) }
        return
    }
    // 点开看的那张图
    var viewing by remember { mutableStateOf<String?>(null) }
    viewing?.let { ImageViewer(it, loadImage) { viewing = null } }
    when (msg.role) {
        "compact" -> {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HorizontalDivider(Modifier.weight(1f), color = AdeBorder)
                Text(
                    msg.text.ifBlank { "上下文已压缩" },
                    fontSize = 11.sp,
                    color = AdeDim,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
                HorizontalDivider(Modifier.weight(1f), color = AdeBorder)
            }
        }

        // 定时任务到点：一行小字，点开看它要做的事
        "command" -> if (msg.text.startsWith("定时到点：")) {
            var open by remember(msg.at) { mutableStateOf(false) }
            val all = msg.text.removePrefix("定时到点：").trim()
            Text(
                "⏱ 定时到点 · " + if (open) all else all.replace(Regex("^【[^】]*】\\s*"), "").lineSequence().first().substringBefore("。"),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = AdeDim,
                maxLines = if (open) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp)
            )
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(color = AdeWash, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, AdeBorder)) {
                    Text(
                        msg.text,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = AdeBlue,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // 子代理交回的报告、别的会话发来的消息：第一行是谁，点开看正文
        "relayed" -> if (msg.from.isNotEmpty() && msg.from != "ade") PeerMessage(msg, onCopy, onOpenShortId) else {
            var open by androidx.compose.runtime.saveable.rememberSaveable(msg.id) { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth()) {
                Text(
                    (if (open) "▾ " else "▸ ") + msg.text.substringBefore('\n'),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = AdeDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp)
                )
                if (open) MarkdownContent(msg.text.substringAfter('\n', "").trim(), onCopy, Modifier.padding(start = 12.dp))
            }
        }

        "command-out" -> {
            Text(
                msg.text,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = AdeDim,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(AdeCodeBg)
                    .padding(10.dp)
            )
        }

        "skill" -> {
            val name = extractSkillName(msg.text)
            Surface(color = AdeCard, shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, AdeBorder)) {
                Text(
                    "用了技能「$name」",
                    fontSize = 12.sp,
                    color = AdeDim,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }

        "image", "user-image" -> {
            val mine = msg.role == "user-image"
            Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                msg.parts.forEach { path ->
                    val fileName = path.substringAfterLast('/')
                    ChatImage(path, if (mine) "图片：$fileName" else "查看了图片：$fileName", mine, loadImage) { viewing = it }
                }
            }
        }

        "note" -> {
            val chips = parseAdeNotes(msg.text)
            if (chips.isEmpty()) return
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("收到", fontSize = 11.sp, color = AdeDim)
                    chips.take(6).forEach { chip ->
                        val chipColor = when {
                            chip.what == "交回了" -> AdeGreen
                            chip.what == "在问" || chip.what == "在等用户确认" -> AdeAmber
                            chip.what == "阶段进展" || chip.what.startsWith("等的确认") -> AdeBlue
                            else -> AdeDim
                        }
                        Surface(
                            color = AdeCard,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, chipColor.copy(alpha = 0.4f)),
                            modifier = Modifier.clickable { onOpenShortId(chip.shortId) }
                        ) {
                            Text(
                                "${chip.role} ${if (chip.what.startsWith("等的确认")) "已处理确认" else chip.what}",
                                fontSize = 11.5.sp,
                                color = chipColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    if (msg.at > 0L) {
                        Text(formatTime(msg.at), fontSize = 11.sp, color = AdeDim.copy(alpha = 0.7f))
                    }
                }
            }
        }

        else -> {
            val mine = msg.role == "user"
            val sender = when {
                mine -> "我"
                msg.role == "assistant" -> toolName(task.cli.ifBlank { "claude" })  // 对齐 Mac：写哪家，不写型号原名
                else -> "系统"
            }
            // 你发的话：「[图1：/路径]」只留「[图1]」，图摆在气泡下面
            val shots = if (mine) attachedImages(msg.text) else emptyList()
            val displayText = if (!mine && foldTodo) stripTodoSection(msg.text) else if (mine) hideAttachmentPaths(msg.text) else msg.text
            // 开了转翻译：真正发给 agent 的那句平时收着，标一个「已翻译」，点了在原话下面展开
            val sent = remember(msg.raws, mine) { if (mine) msg.raws.map { hideAttachmentPaths(ownWords(it)) }.filter { it.isNotBlank() }.joinToString("\n") else "" }
            var sentOpen by androidx.compose.runtime.saveable.rememberSaveable(msg.id) { mutableStateOf(false) }
            val showSent = sentOpen && sent.isNotBlank()
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (msg.voice) Icon(painterResource(R.drawable.ic_mic), "语音输入", Modifier.size(13.dp), tint = AdeBlue)
                    Text(sender, fontSize = 12.sp, color = AdeDim, fontWeight = FontWeight.Medium)
                    if (msg.at > 0L) {
                        Text(formatTime(msg.at), fontSize = 11.sp, color = AdeDim.copy(alpha = 0.72f))
                    }
                    if (sent.isNotBlank()) Text(
                        "已翻译",
                        fontSize = 11.sp,
                        color = if (showSent) AdeBlue else AdeDim.copy(alpha = 0.78f),
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable { sentOpen = !sentOpen }.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                    Text(
                        "复制",
                        fontSize = 11.sp,
                        color = AdeDim.copy(alpha = 0.78f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { onCopy(msg.text) }
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
                // 你的话：浅一点的蓝气泡；它的回复：不套卡片，直接排在页面上（读起来像文档）
                Box(
                    if (mine) Modifier
                        .padding(top = 3.dp)
                        .widthIn(max = 560.dp)
                        .clip(RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp))
                        .background(AdeWash)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                    else Modifier.padding(top = 3.dp).fillMaxWidth()
                ) {
                    if (mine) {
                        Column {
                            Text(
                                text = withMentionMarks(buildInlineMarkdown(displayText)),
                                fontSize = 14.5.sp,
                                lineHeight = 21.sp,
                                color = AdeText
                            )
                            if (showSent) Text(sent, Modifier.padding(top = 5.dp), fontSize = 12.5.sp, lineHeight = 18.sp, color = AdeDim)
                        }
                    } else if (msg.raws.any { it.isNotBlank() }) {
                        // 原文在上（浅一点），译文在下
                        val pairs = remember(msg.parts, msg.raws, foldTodo) {
                            msg.parts.flatMapIndexed { i, t -> twoLang(msg.raws.getOrElse(i) { "" }, if (foldTodo && i == msg.parts.lastIndex) stripTodoSection(t) else t) }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            pairs.forEach { (src, t) ->
                                if (src.isNotBlank()) MarkdownContent(src, onCopyCode = onCopy, modifier = Modifier.alpha(0.6f))
                                MarkdownContent(t, onCopyCode = onCopy)
                            }
                        }
                    } else {
                        MarkdownContent(displayText, onCopyCode = onCopy)
                    }
                }
                shots.forEach { path -> ChatImage(path, "图片：${path.substringAfterLast('/')}", true, loadImage) { viewing = it } }
                if (mine) attachedVideos(msg.text).forEach { path -> ChatVideo(path, true, false, loadPoster) { LocalFiles.open?.invoke(it) } }
                else if (msg.role == "assistant") remember(displayText, shown) { mentionedMedia(displayText).filter { it !in shown } }.forEach { path ->
                    if (isVideoPath(path)) ChatVideo(path, false, true, loadPoster) { LocalFiles.open?.invoke(it) }
                    else ChatImage(path, path.substringAfterLast('/'), false, loadImage, only = true) { viewing = it }
                }
            }
        }
    }
}


private val MENTION_RE = Regex("@「[^」\\n]{1,60}」")
private val MENTION_STYLE get() = androidx.compose.ui.text.SpanStyle(color = AdeBlue, background = AdeBlue.copy(alpha = 0.18f), fontWeight = FontWeight.Medium)

/** @「任务」：蓝字蓝底的一块（发出去的话里、输入框里一样） */
internal fun withMentionMarks(t: androidx.compose.ui.text.AnnotatedString): androidx.compose.ui.text.AnnotatedString {
    val hits = MENTION_RE.findAll(t.text).toList()
    if (hits.isEmpty()) return t
    return androidx.compose.ui.text.AnnotatedString.Builder(t).apply { hits.forEach { addStyle(MENTION_STYLE, it.range.first, it.range.last + 1) } }.toAnnotatedString()
}

/** 输入框用：只上色，不改字（光标位置不变） */
internal val MentionHighlight = androidx.compose.ui.text.input.VisualTransformation { text ->
    androidx.compose.ui.text.input.TransformedText(withMentionMarks(text), androidx.compose.ui.text.input.OffsetMapping.Identity)
}
