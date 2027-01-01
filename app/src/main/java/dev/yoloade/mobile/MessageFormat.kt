package dev.yoloade.mobile

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val PASTED_TAG_RE = Regex("</?pasted_content[^>]*>")
private val NOTE_ITEM_RE = Regex(
    "([0-9a-f]{8})「([^」]*)」\\s*(阶段进展|交回了|在问|停下来了|的终端关了|在等用户确认|等的确认用户已经处理了)|「([^」]*)」[（(]([0-9a-f]{8})[）)]\\s*(阶段进展)"
)
private val SKILL_DIR_RE = Regex("^Base directory for this skill:\\s*(\\S+)")

// 你发的话里带的附件：ADE 发出去时写成「[图1：/路径]」。气泡里只留「[图1]」，图在气泡下面摆缩略图
private val ATT_RE = Regex("\\[(图|视频|文件|Image|Video|File)\\s*(\\d+)[：:]\\s*([^\\]\\n]+?)\\]")
private val IMG_EXT_RE = Regex("\\.(png|jpe?g|gif|webp|heic)$", RegexOption.IGNORE_CASE)
private val VID_EXT_RE = Regex("\\.(mp4|mov|m4v|webm|3gp|mkv)$", RegexOption.IGNORE_CASE)
private val DOC_EXT_RE = Regex("\\.(pdf|docx?|xlsx?|pptx?|zip|mp3|m4a|wav|aac|ogg)$", RegexOption.IGNORE_CASE)
fun isImagePath(p: String) = IMG_EXT_RE.containsMatchIn(p)
fun isVideoPath(p: String) = VID_EXT_RE.containsMatchIn(p)
/** 手机自己不显示、取过来交给别的应用打开的 */
fun isDocPath(p: String) = DOC_EXT_RE.containsMatchIn(p)

/** 链接里写的路径 → 干净的路径：去掉 file://（%E6… 还原成中文）、末尾的 ?t=1 #L3 */
fun cleanPath(raw: String): String {
    var p = raw.trim()
    if (p.startsWith("file://", true)) {
        p = p.drop(7).removePrefix("localhost")
        p = runCatching { java.net.URLDecoder.decode(p.replace("+", "%2B"), "UTF-8") }.getOrDefault(p)
    }
    return p.removeSurrounding("<", ">").replace(Regex("[?#].*$"), "")
}

private val CODE_BLOCK_RE = Regex("(?ms)^\\s*```.*?(^\\s*```|\\z)")
private val MENTION_FILE_RE = Regex("]\\(<([^>\\n]+)>\\)|]\\(([^)\\s]+)\\)|`((?:/|~/)[^`\\n]+)`|(?<![\\w/.~:-])((?:/|~/)[^\\s<>\"`）)，。、；]+)")

/** 回复里提到的图和视频（对齐电脑：摆在这段话下面，最多 6 个）；代码块里的不算 */
fun mentionedMedia(text: String): List<String> =
    MENTION_FILE_RE.findAll(CODE_BLOCK_RE.replace(text, "")).map { m -> cleanPath(m.groupValues.drop(1).first { it.isNotEmpty() }) }
        .filter { !it.startsWith("http", true) && (isImagePath(it) || isVideoPath(it)) }.distinct().take(6).toList()

/** 这句话里带的图片路径（按出现顺序） */
fun attachedImages(text: String): List<String> =
    ATT_RE.findAll(text).map { it.groupValues[3].trim() }.filter { IMG_EXT_RE.containsMatchIn(it) }.toList()

/** 这句话里带的视频 */
fun attachedVideos(text: String): List<String> = ATT_RE.findAll(text).map { it.groupValues[3].trim() }.filter(::isVideoPath).toList()

/** 「[图1：/路径]」→「[图1]」 */
fun hideAttachmentPaths(text: String): String = ATT_RE.replace(text) { "[${it.groupValues[1]}${it.groupValues[2]}]" }

/**
 * 发出去之前：输入框里的「[图1]」换成「[图1：路径]」（跟 Mac 一样，agent 才知道图在哪）；
 * 记号被删掉了的图放在最后
 */
fun expandAttachments(text: String, paths: List<String>): String {
    if (paths.isEmpty()) return text
    var out = text
    val missing = mutableListOf<String>()
    paths.forEachIndexed { i, p ->
        val tag = "[图${i + 1}]"
        if (out.contains(tag)) out = out.replaceFirst(tag, "[图${i + 1}：$p]") else missing += "[图${i + 1}：$p]"
    }
    return if (missing.isEmpty()) out else (out.trimEnd() + " " + missing.joinToString(" ")).trim()
}

/** 图和文件一起换：附件记成「图:路径」「文件:路径」，各自从 1 数 */
fun expandAll(text: String, items: List<String>, /** 记号被删掉了的：放在最后；false 就是不要了 */ keepMissing: Boolean = true): String {
    var out = text
    val missing = mutableListOf<String>()
    val n = mutableMapOf<String, Int>()
    items.forEach { item ->
        val kind = item.substringBefore(':')
        val path = item.substringAfter(':')
        val i = (n[kind] ?: 0) + 1
        n[kind] = i
        val tag = "[$kind$i]"
        if (out.contains(tag)) out = out.replaceFirst(tag, "[$kind$i：$path]") else missing += "[$kind$i：$path]"
    }
    return if (missing.isEmpty() || !keepMissing) out else (out.trimEnd() + " " + missing.joinToString(" ")).trim()
}

data class AdeNoteChip(
    val shortId: String,
    val role: String,
    val what: String,
    val detail: String
)

data class DisplayMessage(
    val id: String,
    val role: String, // user, assistant, note, command, command-out, relayed, skill, compact, image, user-image
    val text: String,
    val at: Long,
    val parts: List<String> = listOf(text),
    val ran: List<LiveStep> = emptyList(), // 说完以后做的步骤
    val voice: Boolean = false, // 语音说的
    val ades: List<AdeBlock> = emptyList(), // 回复里的组件
    val raws: List<String> = emptyList(), // 开了转翻译：每段（跟 parts 对着）真正的原文，没翻的是空
    val from: String = "" // 别处发来的：另一个任务的 id；session = 别的会话；ade = ADE 自动发的
)

data class ListItem(val depth: Int, val number: Int?, val text: String)

private class ListLevel(val indent: Int, val ordered: Boolean, var next: Int)

private fun indentOf(line: String): Int = line.takeWhile { it == ' ' || it == '\t' }.sumOf { c -> if (c == '\t') 4.toInt() else 1 }

sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class CodeBlock(val language: String, val code: String) : MdBlock()
    /** 列表：各项按顺序排，depth 是缩进到第几层，number 为空的是圆点 */
    data class ListBlock(val items: List<ListItem>) : MdBlock()
    data class Blockquote(val lines: List<String>) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    object HorizontalRule : MdBlock()
    data class Paragraph(val lines: List<String>) : MdBlock()
}

/** 电脑上 @ 了别的任务时，ADE 在你的话后面补的一段上下文（从这里到结尾都是 ADE 加的，不是你说的） */
private const val MENTION_BLOCK = "\n\n[ADE · 提到的任务]"

fun ownWords(raw: String): String {
    var t = raw.substringBefore(MENTION_BLOCK).replace(PASTED_TAG_RE, "").trim()
    if (t.startsWith("[ADE · Updated instructions")) {
        val i = t.lastIndexOf("\n---\n")
        t = if (i >= 0) t.substring(i + 5).trim() else ""
    }
    return t
}

fun parseAdeNotes(text: String): List<AdeNoteChip> {
    val body = text.replaceFirst(Regex("^\\[ADE · [^\\]]*\\]\\s*"), "")
    val matches = NOTE_ITEM_RE.findAll(body).toList()
    val out = mutableListOf<AdeNoteChip>()
    matches.forEachIndexed { idx, m ->
        val short = m.groupValues[1].ifEmpty { m.groupValues[5] }
        val role = m.groupValues[2].ifEmpty { m.groupValues[4] }
        val what = m.groupValues[3].ifEmpty { m.groupValues[6] }
        val nextStart = matches.getOrNull(idx + 1)?.range?.first ?: body.length
        val rest = body.substring(m.range.last + 1, nextStart)
            .replaceFirst(Regex("^[（(][^）)]*[）)]"), "")
            .replaceFirst(Regex("^[：:\\s]+"), "")
            .replace(Regex("（(验收|ade send|ade read)[^）]*）|[；;]\\s*$"), "")
            .trim()
            .take(200)
        val existingIdx = out.indexOfFirst { it.shortId == short && it.what == what }
        if (existingIdx >= 0) {
            if (rest.isNotEmpty()) out[existingIdx] = out[existingIdx].copy(detail = rest)
        } else {
            out.add(AdeNoteChip(short, role, what, rest))
        }
    }
    return out
}

fun extractSkillName(text: String): String {
    val dir = SKILL_DIR_RE.find(text)?.groupValues?.get(1).orEmpty()
    return dir.trimEnd('/').substringAfterLast('/').ifEmpty { "技能" }
}

/** 连不上模型的几种原因，跟电脑上 neterr.rs 的说法一致 */
private val NET_WHY = listOf(
    "firewall|econnrefused" to "连接被拦下了，可能是代理没开或防火墙拦截",
    "mid-response|stopped arriving|connection lost" to "回复到一半断了",
    "went to sleep" to "电脑睡着，回复断了",
    "proxy" to "代理连不上",
    "overloaded|\\b529\\b" to "模型那边太忙",
    "rate limit|too many requests|\\b429\\b" to "请求太多，被限流了",
    "internet|network|enet|econn|etimedout|timed? ?out|connection (error|failed|dropped)" to "网络不通",
    "internal server error|\\b50[0234]\\b" to "模型服务出错"
).map { (re, why) -> Regex(re, RegexOption.IGNORE_CASE) to why }

/** 接口报错是 CLI 自己写的英文，换成一句中文；认不出的照原样 */
fun apiErrorText(t: String): String = NET_WHY.firstOrNull { it.first.containsMatchIn(t) }?.let { "（${it.second}）" } ?: t

private val LIST_START = Regex("^\\s*([-*•]|\\d+[.)])\\s")

/** 翻过的回复：一段原文、对着这段的译文；段数对不上就整篇对整篇。原文是空的就是这段没翻 */
fun twoLang(raw: String, text: String): List<Pair<String, String>> {
    fun cut(t: String): List<String> {
        val out = mutableListOf<String>(); val buf = mutableListOf<String>(); var fence = false
        fun end() {
            val b = buf.joinToString("\n"); buf.clear(); if (b.isBlank()) return
            if (out.isNotEmpty() && LIST_START.containsMatchIn(b) && LIST_START.containsMatchIn(out.last())) out[out.lastIndex] += "\n\n" + b else out.add(b)
        }
        t.split('\n').forEach { l -> if (l.trimStart().startsWith("```")) fence = !fence; if (l.isBlank() && !fence) end() else buf.add(l) }
        end(); return out
    }
    if (raw.isBlank()) return listOf("" to text)
    val a = cut(raw); val b = cut(text)
    return if (a.size == b.size) a.zip(b) { x, y -> (if (x == y) "" else x) to y } else listOf(withoutAde(raw) to text)
}

fun groupMessages(rawMessages: List<Line>): List<DisplayMessage> {
    val cleaned = rawMessages.mapNotNull { m ->
        if (m.role == "user") {
            val own = ownWords(m.text)
            if (own.isEmpty()) null else m.copy(text = own)
        } else if (m.role == "assistant" && m.text.startsWith("API Error: ")) m.copy(text = apiErrorText(m.text))
        else m
    }
    val groups = mutableListOf<DisplayMessage>()
    // 编号不能带「第几条」：只留最近几十条，来一条新的前面就整体挪一位，编号全变，列表会跳
    val used = HashMap<String, Int>()
    fun idOf(role: String, m: Line): String {
        val base = if (m.at > 0L) "$role:${m.at}" else "$role:t${m.text.hashCode()}"
        val n = used.merge(base, 1, Int::plus)!!
        return if (n == 1) base else "$base:$n"
    }
    cleaned.forEach { m ->
        val role = if (m.role == "user" && m.text.startsWith("[ADE · ")) "note" else m.role
        val prev = groups.lastOrNull()
        val mergeable = prev != null && (
            (role == "assistant" && prev.role == "assistant") ||
                (role == "image" && prev.role == "image") ||
                (role == "user-image" && prev.role == "user-image")
            )
        if (mergeable) {
            val combined = if (role == "assistant") prev.text + "\n\n" + m.text else prev.text + "\n" + m.text
            groups[groups.lastIndex] = prev.copy(
                text = combined,
                at = maxOf(prev.at, m.at),
                parts = prev.parts + m.text,
                ran = prev.ran + m.ran,
                raws = prev.raws + m.raw,
                ades = prev.ades + m.ade
            )
        } else {
            groups.add(DisplayMessage(idOf(role, m), role, m.text, m.at, listOf(m.text), m.ran, m.voice, m.ade, listOf(m.raw), m.from))
        }
    }
    return groups
}

private val TABLE_ROW_RE = Regex("^\\s*\\|.*\\|\\s*$")
private val TABLE_SEP_RE = Regex("^\\s*\\|?\\s*:?-{2,}")
private val HR_RE = Regex("^\\s*([-*_])\\s*\\1\\s*\\1(?:\\s|\\1)*$")
private val HEADING_RE = Regex("^(#{1,6})\\s+(.*)$")
private val QUOTE_RE = Regex("^\\s*>\\s?(.*)$")
private val UL_RE = Regex("^\\s*[-*•]\\s+(.*)$")
private val OL_RE = Regex("^\\s*(\\d+)[.)]\\s+(.*)$")

fun parseMarkdownBlocks(text: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    val lines = text.replace("\r\n", "\n").split('\n')

    val para = mutableListOf<String>()
    val listItems = mutableListOf<ListItem>()
    val levels = mutableListOf<ListLevel>() // 现在开着的各层
    val tableRows = mutableListOf<String>()
    val quoteLines = mutableListOf<String>()

    fun flushPara() {
        if (para.isNotEmpty()) {
            out.add(MdBlock.Paragraph(para.toList()))
            para.clear()
        }
    }
    fun flushList() {
        if (listItems.isNotEmpty()) {
            out.add(MdBlock.ListBlock(listItems.toList()))
            listItems.clear()
        }
        levels.clear()
    }
    fun addItem(indent: Int, number: Int?, text: String) {
        while (levels.size > 1 && indent < levels.last().indent) levels.removeAt(levels.lastIndex)
        val top = levels.lastOrNull()
        if (top == null || indent >= top.indent + 2) levels.add(ListLevel(indent, number != null, number ?: 1))
        else if (top.ordered != (number != null)) {
            if (levels.size == 1) flushList() else levels.removeAt(levels.lastIndex)
            levels.add(ListLevel(indent, number != null, number ?: 1))
        }
        val level = levels.last()
        listItems.add(ListItem(levels.size - 1, if (level.ordered) level.next++ else null, text))
    }
    fun flushTable() {
        if (tableRows.isNotEmpty()) {
            val contentRows = tableRows.filterNot { TABLE_SEP_RE.containsMatchIn(it) }
            if (contentRows.isNotEmpty()) {
                val splitCells: (String) -> List<String> = { row ->
                    row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }
                }
                val headers = splitCells(contentRows.first())
                val rows = contentRows.drop(1).map(splitCells)
                out.add(MdBlock.Table(headers, rows))
            }
            tableRows.clear()
        }
    }
    fun flushQuote() {
        if (quoteLines.isNotEmpty()) {
            out.add(MdBlock.Blockquote(quoteLines.toList()))
            quoteLines.clear()
        }
    }
    fun flushAll() {
        flushPara(); flushList(); flushTable(); flushQuote()
    }

    var inCode = 0 // 开头用了几个反引号
    var codeLang = ""
    val codeBuf = mutableListOf<String>()

    for (line in lines) {
        val fence = fenceOf(line)
        if (fence != null && (inCode == 0 || (fence.first >= inCode && fence.second.isEmpty()))) {
            if (inCode == 0) {
                flushAll()
                inCode = fence.first
                codeLang = fence.second.substringBefore(' ')
                codeBuf.clear()
            } else {
                out.add(MdBlock.CodeBlock(codeLang, codeBuf.joinToString("\n")))
                inCode = 0
                codeLang = ""
                codeBuf.clear()
            }
            continue
        }
        if (inCode > 0) {
            codeBuf.add(line)
            continue
        }
        if (line.isBlank()) {
            flushPara(); flushTable(); flushQuote() // 各项之间空一行的还是同一个列表
            continue
        }
        if (TABLE_ROW_RE.matches(line)) {
            flushPara(); flushList(); flushQuote()
            tableRows.add(line)
            continue
        }
        if (HR_RE.matches(line)) {
            flushAll()
            out.add(MdBlock.HorizontalRule)
            continue
        }
        val h = HEADING_RE.matchEntire(line)
        if (h != null) {
            flushAll()
            out.add(MdBlock.Heading(h.groupValues[1].length, h.groupValues[2].trim()))
            continue
        }
        val q = QUOTE_RE.matchEntire(line)
        if (q != null) {
            flushPara(); flushList(); flushTable()
            quoteLines.add(q.groupValues[1])
            continue
        }
        val ul = UL_RE.matchEntire(line)
        val ol = if (ul == null) OL_RE.matchEntire(line) else null
        if (ul != null || ol != null) {
            flushPara(); flushTable(); flushQuote()
            addItem(indentOf(line), ol?.groupValues?.get(1)?.toIntOrNull(), ul?.groupValues?.get(1) ?: ol!!.groupValues[2])
            continue
        }
        if (listItems.isNotEmpty() && indentOf(line) >= levels.first().indent + 2) {
            // 缩进的续行接在上一项后面
            listItems[listItems.lastIndex] = listItems.last().let { it.copy(text = it.text + "\n" + line.trim()) }
            continue
        }
        flushList(); flushTable(); flushQuote()
        para.add(line)
    }
    if (inCode > 0 && codeBuf.isNotEmpty()) {
        out.add(MdBlock.CodeBlock(codeLang, codeBuf.joinToString("\n")))
    }
    flushAll()
    return out
}

fun formatTime(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (ms <= 0L) return ""
    val diffSec = (nowMs - ms) / 1000L
    if (diffSec < 60) return "刚刚"
    if (diffSec < 3600) return "${diffSec / 60} 分钟前"
    val dCal = Calendar.getInstance().apply { timeInMillis = ms }
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
    val hm = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ms))
    if (dCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
        dCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR)
    ) {
        return hm
    }
    val yCal = Calendar.getInstance().apply {
        timeInMillis = nowMs
        add(Calendar.DAY_OF_YEAR, -1)
    }
    if (dCal.get(Calendar.YEAR) == yCal.get(Calendar.YEAR) &&
        dCal.get(Calendar.DAY_OF_YEAR) == yCal.get(Calendar.DAY_OF_YEAR)
    ) {
        return "昨天 $hm"
    }
    return if (dCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR)) {
        SimpleDateFormat("M-dd", Locale.CHINA).format(Date(ms))
    } else {
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ms))
    }
}

fun formatCreatedAt(ms: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (ms <= 0L) return ""
    val dCal = Calendar.getInstance().apply { timeInMillis = ms }
    val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
    val hm = SimpleDateFormat("HH:mm", Locale.CHINA).format(Date(ms))
    if (dCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR) &&
        dCal.get(Calendar.DAY_OF_YEAR) == nowCal.get(Calendar.DAY_OF_YEAR)
    ) {
        return "建于今天 $hm"
    }
    val yCal = Calendar.getInstance().apply {
        timeInMillis = nowMs
        add(Calendar.DAY_OF_YEAR, -1)
    }
    if (dCal.get(Calendar.YEAR) == yCal.get(Calendar.YEAR) &&
        dCal.get(Calendar.DAY_OF_YEAR) == yCal.get(Calendar.DAY_OF_YEAR)
    ) {
        return "建于昨天 $hm"
    }
    return if (dCal.get(Calendar.YEAR) == nowCal.get(Calendar.YEAR)) {
        "建于 " + SimpleDateFormat("M月d日", Locale.CHINA).format(Date(ms))
    } else {
        "建于 " + SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(ms))
    }
}

fun formatDuration(secs: Long): String {
    if (secs < 60) return "${secs}秒"
    val min = secs / 60
    if (min < 60) return "${min}分${if (secs % 60 > 0) "${secs % 60}秒" else ""}"
    return "${min / 60}小时${min % 60}分"
}

fun projectInitials(name: String): String {
    val parts = name.split(Regex("[-_\\s.]+")).filter { it.isNotEmpty() }
    val raw = if (parts.size > 1) "${parts[0].first()}${parts[1].first()}" else name.take(2)
    return raw.uppercase()
}
