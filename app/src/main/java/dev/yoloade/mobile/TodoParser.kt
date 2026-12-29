package dev.yoloade.mobile

const val TODO_OTHER = "其他…"

private val TODO_HEAD_RE = Regex(
    "^\\s*(#{1,4}\\s*)?(\\*\\*)?\\s*(要你做的|需要你的|需要你做的|需要你定的|要你定的|For you|Your turn|What I need from you)\\s*[:：]?\\s*(\\*\\*)?\\s*[:：]?\\s*$",
    RegexOption.IGNORE_CASE
)
private val TODO_INLINE_RE = Regex(
    "^\\s*(?:#{1,4}\\s*)?(?:\\*\\*)?\\s*(要你做的|需要你的|需要你做的|需要你定的|要你定的|For you|Your turn|What I need from you)\\s*(?:\\*\\*)?\\s*[:：]\\s*(.+)$",
    RegexOption.IGNORE_CASE
)
private val HEAD_RE = Regex("^\\s*(#{1,4}\\s+\\S|\\*\\*[^*]+\\*\\*\\s*[:：]?\\s*$)")
// 「A（推荐）：」「A（建议）：」「A (recommended):」都算
private val CHOICE_LINE_RE = Regex("^\\s*(?:[-*•]\\s*)?(?:\\*\\*)?\\s*(?:方案|选项)?\\s*([A-F])\\s*([（(]\\s*(?:推荐|建议|[Rr]ecommended)\\s*[)）])?\\s*(?:\\*\\*)?\\s*[.、．:：)）]\\s*(.+)$")
private val TAG_RE = Regex("^\\s*\\[(单选|填写|操作|引用|choice|input|action|ref)]\\s*", RegexOption.IGNORE_CASE)
private val REPLY_BLOCK_RE = Regex(
    "(?:回复?|答|reply(?: with)?)\\s*[：:]?\\s*((?:[「“\"][^」”\"\\n]{1,160}[」”\"]\\s*(?:[（(][^（）()\\n]{0,40}[)）])?\\s*(?:或者|或是|还是|或|、|/|，|,|or)?\\s*)+)",
    RegexOption.IGNORE_CASE
)
private val REPLY_START_RE = Regex("(?:回复?|答|reply(?: with)?)\\s*[：:]?\\s*(?=[「“\"])", RegexOption.IGNORE_CASE)
private val QUOTE_SEP_RE = Regex("^\\s*(?:[（(][^（）()\\n]{0,40}[)）])?\\s*(?:或者|或是|还是|或|、|/|，|,|；|;|or)?\\s*(?:回复?\\s*(?=[「“\"]))?", RegexOption.IGNORE_CASE)

/** 从 i 开始连着的几个引号选项；引号里还套着引号（「2B 试试「选中改写」和「右 Option」」）按层数配对，取最外层（对齐 Mac） */
internal fun quotedRun(str: String, start: Int): List<String> {
    val out = mutableListOf<String>()
    var i = start
    while (i < str.length) {
        val open = str[i]
        val close = when (open) { '「' -> '」'; '“' -> '”'; '"' -> '"'; else -> break }
        var depth = 0
        var j = i
        while (j < str.length && str[j] != '\n') {
            if (str[j] == open && (open != '"' || j == i)) depth++
            else if (str[j] == close) { depth--; if (depth == 0) break }
            j++
        }
        if (depth != 0 || j >= str.length) break
        val inner = str.substring(i + 1, j).trim()
        if (inner.isNotEmpty() && inner.length <= 160) out.add(inner)
        i = j + 1
        i += QUOTE_SEP_RE.find(str.substring(i))?.value?.length ?: 0
    }
    return out
}
private val OPTION_CODE_RE = Regex("^\\d*[A-F](?![A-Za-z])")
private val NEG_REPLY_RE = Regex("(不要|别|不用|无需|don'?t|do not)\\s*$", RegexOption.IGNORE_CASE)
private val QUOTED_RE = Regex("[「“\"]([^」”\"\\n]{1,60})[」”\"]")
private val CHOOSE_TWO_RE = Regex(
    "(?:选|挑|choose|pick)\\s*[「“\"]([^」”\"\\n]{1,12})[」”\"][^「“\"\\n]{0,40}?(?:还是|或者|或|or)\\s*[「“\"]([^」”\"\\n]{1,12})[」”\"]",
    RegexOption.IGNORE_CASE
)
private val NOTICE_RE = Regex(
    "(不用|无需|不需要)(你)?(再)?做什么|不用再做|无需(你)?(操作|处理|回复|动手)(?![^，。；,;]{0,6}(数据库|代码|配置|文件))|不用(你)?(操作|处理|管|回复|回(?![滚退]))|不需要你(操作|处理|做|回)|只是(提醒|告知|说一声)|仅供参考|\\bFYI\\b|no action (is )?(needed|required)",
    RegexOption.IGNORE_CASE
)
private val ASK_RE = Regex(
    "请|麻烦|确认|提供|给(我|出)|告诉我|选(一|个|择)?|决定|填|回「|please|confirm|provide|choose|decide|let me know",
    RegexOption.IGNORE_CASE
)
private val WANTS_OTHER_RE = Regex("或(者)?(说|写|告诉|直接写)|直接写|\\bor (tell|write|say)\\b", RegexOption.IGNORE_CASE)
private val REC_RE = Regex("[（(]\\s*推荐\\s*[)）]|\\(recommended\\)|，?推荐$", RegexOption.IGNORE_CASE)
private val NOT_REC_RE = Regex("不推荐|不建议|not recommended", RegexOption.IGNORE_CASE)
private val PLACEHOLDER_HOLE_RE = Regex("\\{([^}]+)\\}")
private val ASK_HINT_RE = Regex("(?:直接写|或(?:者)?(?:说|写|告诉我))([^。；;\\n]{1,40})|\\b(?:write|tell me)\\s+([^.;\\n]{1,60})", RegexOption.IGNORE_CASE)
private val RANGE_REF_RE = Regex("第\\s*(\\d+)\\s*[–\\-~～到至]\\s*(\\d+)\\s*(条|个|题)")
private val EARLIER_REF_RE = Regex("(上面|前面|之前|刚才|上一条|那)\\s*(的)?\\s*(\\d+)\\s*个(问题|事|选择|决定|待定)")
private val ASKS_PICK_RE = Regex("选|哪(个|种|一|套|版|条)|还是|which|choose|prefer|pick", RegexOption.IGNORE_CASE)
private val NUMBERED_ITEM_RE = Regex("^\\s*(\\d+)[.、)）]\\s*(.+)$")
private val BULLET_ITEM_RE = Regex("^\\s*[-*•]\\s*(.+)$")
private val TOP_BULLET_RE = Regex("^[-*•]\\s*(.+)$")

data class ChoiceOption(
    val letter: String,
    val title: String,
    val desc: String,
    val recommended: Boolean
)

data class TodoItem(
    val number: Int,
    val text: String,
    val subs: List<String>,
    /** 上一版问的、答了还没发，新的一版里没有了：留一行在最后 */
    val was: Boolean = false
)

data class TodoOption(
    val label: String,
    val value: String,
    val raw: Boolean = false
)

data class EarlierQuestions(
    val key: String,
    val items: List<TodoItem>
)

sealed class TodoCardModel {
    abstract val key: String

    data class Choices(
        override val key: String,
        val options: List<ChoiceOption>,
        val body: String?
    ) : TodoCardModel()

    data class Form(
        override val key: String,
        val items: List<TodoItem>,
        val body: String
    ) : TodoCardModel()
}

internal fun tagOf(text: String): String = TAG_RE.find(text)?.groupValues?.get(1)?.lowercase().orEmpty()
internal fun untag(text: String): String = text.replaceFirst(TAG_RE, "")

/** 末尾那句「回「1A …」或「1B …」」下面已经有按钮了，卡片里不再写一遍；整句就只有它时照样留着 */
private val REPLY_TAIL = Regex("[，,;；\\s]*(?:请|可以|直接)?回复?\\s*「[^」]*」(?:\\s*[（(][^（）()\\n]{0,40}[)）])?(?:\\s*(?:、|，|,|或者|还是|或|/)?\\s*(?:回\\s*)?「[^」]*」(?:\\s*[（(][^（）()\\n]{0,40}[)）])?)*\\s*[。.]?\\s*$")
internal fun askOnly(text: String): String = untag(text).let { t -> t.replace(REPLY_TAIL, "").trimEnd().ifBlank { t } }

internal fun todoSectionRange(text: String): Pair<Int, Int>? {
    val lines = text.split('\n')
    var code = false
    var at = -1
    for (i in lines.indices) {
        val l = lines[i]
        if (l.trimStart().startsWith("```")) {
            code = !code
        } else if (!code && TODO_HEAD_RE.matches(l)) {
            at = i
        }
    }
    if (at < 0) {
        code = false
        for (i in lines.indices) {
            val l = lines[i]
            if (l.trimStart().startsWith("```")) {
                code = !code
            } else if (!code && TODO_INLINE_RE.matches(l)) {
                at = i
            }
        }
    }
    if (at < 0) return null
    var end = lines.size
    code = false
    for (i in (at + 1) until lines.size) {
        val l = lines[i]
        if (l.trimStart().startsWith("```")) {
            code = !code
        } else if (!code && HEAD_RE.matches(l)) {
            end = i
            break
        }
    }
    return at to end
}

fun todoOf(text: String): String? {
    val lines = text.split('\n')
    val (at, end) = todoSectionRange(text) ?: return null
    val inline = TODO_INLINE_RE.matchEntire(lines[at])?.groupValues?.get(2)?.replace("**", "")?.trim().orEmpty()
    val body = (listOf(inline) + lines.subList(at + 1, end)).joinToString("\n").trim()
    return body.ifEmpty { null }
}

/**
 * 与 Mac foldTodoSection 一致：当「要你做的」卡片展示时，折叠最后一条助手气泡末尾重复的那一节。
 */
fun stripTodoSection(text: String): String {
    val lines = text.split('\n')
    val (at, end) = todoSectionRange(text) ?: return text
    if (end != lines.size) return text
    // 组件还要在这儿操作，不跟着收起来
    val before = listOf(lines.subList(0, at).joinToString("\n").trimEnd(), onlyAde(lines.subList(at, end).joinToString("\n"))).filter { it.isNotEmpty() }.joinToString("\n\n")
    return before.ifEmpty { text }
}

/** 选项已经做成按钮，问题里不再列一遍（和 Mac 的 noChoiceLines 一样） */
internal fun noChoiceLines(body: String): String = body.split('\n').filterNot { CHOICE_LINE_RE.matches(it) }.joinToString("\n").trim()

fun choicesOf(text: String): List<ChoiceOption>? {
    val out = mutableListOf<ChoiceOption>()
    for (l in text.split('\n')) {
        val m = CHOICE_LINE_RE.matchEntire(l) ?: continue
        val letter = m.groupValues[1]
        val rest = (if (m.groupValues[2].isNotEmpty()) "（推荐）" else "") + m.groupValues[3]
        if (letter[0] - 'A' != out.size) {
            if (letter == "A") out.clear() else continue
        }
        val boldMatch = Regex("^(.*?)\\*\\*\\s*[:：]?\\s*(.*)$").matchEntire(rest)
            ?: Regex("^(.{2,40}?)[：:]\\s*(.+)$").matchEntire(rest)
        val rawTitle = (boldMatch?.groupValues?.get(1) ?: rest).replace("**", "").replace(Regex("[:：]\\s*$"), "").trim()
        val desc = (boldMatch?.groupValues?.get(2) ?: "").replace("**", "").trim()
        val cleanTitle = rawTitle.replace(Regex("[（(]推荐[)）]"), "").trim().ifEmpty { desc.ifEmpty { rest.replace("**", "").trim() } }
        val plainRest = rest.replace("**", "").trim()
        val rec = REC_RE.containsMatchIn(plainRest) && !NOT_REC_RE.containsMatchIn(rawTitle)
        out.add(ChoiceOption(letter, cleanTitle, desc, rec))
    }
    return if (out.size >= 2) out else null
}

fun todoItems(body: String): List<TodoItem> {
    val items = mutableListOf<TodoItem>()
    for (l in body.split('\n')) {
        val n = NUMBERED_ITEM_RE.matchEntire(l)
        val b = BULLET_ITEM_RE.matchEntire(l)
        when {
            n != null -> items.add(TodoItem(n.groupValues[1].toInt(), n.groupValues[2].replace("**", "").trim(), emptyList()))
            b != null && items.isNotEmpty() -> {
                val last = items.removeAt(items.lastIndex)
                items.add(last.copy(subs = last.subs + b.groupValues[1].replace("**", "").trim()))
            }
            l.trim().isNotEmpty() && items.isNotEmpty() && items.last().subs.isEmpty() -> {
                val last = items.removeAt(items.lastIndex)
                items.add(last.copy(text = last.text + "\n" + l.trim()))
            }
        }
    }
    if (items.isNotEmpty()) return items.map(::oneOf)
    val top = body.split('\n').mapNotNull { TOP_BULLET_RE.matchEntire(it)?.groupValues?.get(1) }
    if (top.isNotEmpty()) {
        return top.mapIndexed { idx, t -> TodoItem(idx + 1, t.replace("**", "").trim(), emptyList()) }
    }
    val plain = body.replace("**", "").trim()
    return if (plain.isNotEmpty()) listOf(TodoItem(1, plain, emptyList())) else emptyList()
}

/** 一件事的几种选法各写一行（「- 回「1A 发」：…」）：合成一组单选。和电脑上同一套规则 */
private val NOT_ONE_RE = Regex("多选|分别|各自|逐[条个]|都要(回|答|定)|\\beach\\b|all that apply", RegexOption.IGNORE_CASE)
private val PICK_ONE_RE = Regex("[二两三四五2-5]\\s*选\\s*[一1]|选(一|1|哪)|哪(个|种|一)|任选|(pick|choose) one|which", RegexOption.IGNORE_CASE)
private val BARE_REPLY_RE = Regex("(回复?|答|reply(?: with)?)\\s*[：:]?\\s*`?[「“\"]", RegexOption.IGNORE_CASE)
private val LETTER_RE = Regex("^(\\d*)([A-Z])(?![A-Za-z])")
internal fun oneOf(it: TodoItem): TodoItem {
    val own = it.subs.mapNotNull(::replyOpts)
    if (own.size < 2 || own.any { o -> o.size != 1 } || tagOf(it.text).isNotEmpty() || replyOpts(it.text) != null) return it
    if (NOT_ONE_RE.containsMatchIn(it.text)) return it
    val ab = own.map { o -> LETTER_RE.find(o[0])?.groupValues }
    val run = ab.withIndex().all { (i, m) -> m != null && m[1] == ab[0]?.get(1) && m[2][0] == 'A' + i }
    val bare = it.subs.all { q -> replyOpts(q) == null || q.split(BARE_REPLY_RE, 2)[0].none { c -> c == '?' || c == '？' } }
    return if (run || bare || PICK_ONE_RE.containsMatchIn(it.text)) it.copy(text = it.text + "\n\n" + it.subs.joinToString("\n") { q -> "- $q" }, subs = emptyList()) else it
}

fun replyOpts(text: String): List<String>? {
    val plain = text.replace("`", "")
    val qs = mutableListOf<String>()
    for (m in REPLY_START_RE.findAll(plain)) {
        val before = plain.substring(maxOf(0, m.range.first - 6), m.range.first)
        // 「要回「1A」，不用回「1B」」：引号里是选项编号，「不用」是在说这个选项的意思，照样给按钮
        val not = NEG_REPLY_RE.containsMatchIn(before)
        for (v in quotedRun(plain, m.range.last + 1)) if (v !in qs && (!not || OPTION_CODE_RE.containsMatchIn(v))) qs.add(v)
    }
    if (qs.isEmpty()) {
        val m = CHOOSE_TWO_RE.find(plain)
        if (m != null) {
            qs.add(m.groupValues[1].trim())
            qs.add(m.groupValues[2].trim())
        }
    }
    return qs.ifEmpty { null }
}

/** 整条就一句「没有」「目前没有要你做的事」（和电脑上 app.js 的 NONE_RE 一样） */
private val NONE_RE = Regex(
    "^[\\s\\d.、)）*-]*(目前|现在|暂时|这次|今天)?[都，]?((没有|没什么|没|暂无|无)(了|事了?|事情|(需要|要)你(做|处理|定)的事?)?|none|nothing( right now| for now| needed)?)[\\s。.！!*]*$",
    RegexOption.IGNORE_CASE
)

fun isNotice(text: String): Boolean {
    if (NONE_RE.matches(text)) return true
    if (!NOTICE_RE.containsMatchIn(text)) return false
    return !ASK_RE.containsMatchIn(text.replace(NOTICE_RE, ""))
}

fun wantsOther(text: String): Boolean = WANTS_OTHER_RE.containsMatchIn(text)

fun guessOpts(text: String): List<String>? {
    val t = untag(text).replace("**", "").replace("`", "").substringBefore('\n')
    val i = t.indexOf("还是")
    if (i > 0) {
        val left = t.substring(0, i).split(Regex("[，,：:；;。\\s]|用|选|是|走|要|改成|换成|先")).filter { it.isNotBlank() }.lastOrNull()?.trim()
        val right = t.substring(i + 2).split(Regex("[，,。；;？?!！\\s（(]")).firstOrNull()?.trim()
        if (!left.isNullOrEmpty() && !right.isNullOrEmpty() && left.length <= 16 && right.length <= 16) {
            return listOf(left, right)
        }
    }
    if (!t.contains('？') && !t.contains('?')) return null
    return when {
        t.contains("要不要") -> listOf("要", "不要")
        t.contains("是否") || t.contains("是不是") -> listOf("是", "否")
        t.contains("需不需要") || Regex("需要.*吗[？?]").containsMatchIn(t) -> listOf("需要", "不需要")
        Regex("能不能|可不可以|可以吗|行不行|行吗").containsMatchIn(t) -> listOf("可以", "不行")
        Regex("同不同意|同意吗").containsMatchIn(t) -> listOf("同意", "不同意")
        Regex("对不对|对吗").containsMatchIn(t) -> listOf("对", "不对")
        Regex("要.*吗[？?]").containsMatchIn(t) -> listOf("要", "不要")
        Regex("吗[？?]").containsMatchIn(t) -> listOf("好", "不用")
        else -> null
    }
}

fun optsOf(item: TodoItem): List<TodoOption>? = optsOf(item.text, item.subs)

fun optsOf(text: String, subs: List<String> = emptyList()): List<TodoOption>? {
    val tag = tagOf(text)
    val other = listOf(TodoOption(TODO_OTHER, TODO_OTHER))
    if (tag == "单选" || tag == "choice") {
        val os = subs.map { x ->
            val rec = REC_RE.containsMatchIn(x) && !NOT_REC_RE.containsMatchIn(x)
            val clean = x.replace(Regex("[（(]推荐[)）]|\\(recommended\\)", RegexOption.IGNORE_CASE), "").trim()
            TodoOption(if (rec) "$clean（推荐）" else clean, clean)
        }
        return if (os.isNotEmpty()) os + other else null
    }
    if (tag == "操作" || tag == "action") return listOf(TodoOption("做完了", "做完了"))
    if (tag in setOf("填写", "input", "引用", "ref")) return null
    val said = replyOpts(text)
    if (said != null) {
        val base = said.map { TodoOption(it, it, raw = true) }
        return if (wantsOther(text) || said.size < 2) base + other else base
    }
    val abc = choicesOf(text)
    if (abc != null) {
        return abc.map { o ->
            TodoOption("${o.letter}${if (o.recommended) "（推荐）" else ""}", "选 ${o.letter}：${o.title}")
        } + other
    }
    val guessed = guessOpts(text)
    if (guessed != null) {
        return guessed.map { TodoOption(it, it) } + other
    }
    return null
}

/** 话没说完、要跟着给东西的选项（「去查了，结果如下」「编号是 xxx」「我截图给你」）：和电脑上同一套规则 */
private val FILL_RE = Regex("(如下|见下|以下|[:：]|…|\\.{3}|_{2,}|[xX]{3,}|as follows|(?:is|are) below)\\s*[。.]?\\s*$|我(来|去)?(贴|发|截图)(一下)?(内容|结果|截图|日志|文件|链接|给你|出来|过来)$|^(发|贴)(截图|日志|结果|内容|链接)$", RegexOption.IGNORE_CASE)
fun isFill(value: String?): Boolean = value != null && value != TODO_OTHER && !PLACEHOLDER_HOLE_RE.containsMatchIn(value) && FILL_RE.containsMatchIn(value)
internal fun fillIn(value: String, note: String): String {
    val head = value.replace(Regex("\\s*(…|\\.{3}|_{2,}|[xX]{3,}|[:：]|。)\\s*$"), "").replace(Regex("\\s*[:：]\\s*$"), "")
    return if ('\n' in note) "$head：\n$note" else if (Regex("(是|为|is)$", RegexOption.IGNORE_CASE).containsMatchIn(head)) "$head $note" else "$head：$note"
}

fun needNote(value: String?): Boolean = value == TODO_OTHER || (value != null && PLACEHOLDER_HOLE_RE.containsMatchIn(value)) || isFill(value)

fun notePlaceholder(text: String, selectedValue: String?): String {
    val hole = selectedValue?.let { PLACEHOLDER_HOLE_RE.find(it)?.groupValues?.get(1) }
    if (!hole.isNullOrBlank()) return "填 $hole"
    if (isFill(selectedValue)) return "贴在这里，文字、截图都行"
    val clean = text.replace("`", "").replace("**", "")
    val ask = ASK_HINT_RE.find(clean)
    val hint = ask?.groupValues?.get(1)?.ifBlank { ask.groupValues[2] }?.trim()
    return if (!hint.isNullOrBlank()) hint else "在这里回这一条"
}

fun earlierQs(text: String, messages: List<Line>): EarlierQuestions? {
    val r = RANGE_REF_RE.find(text)
    val ref = EARLIER_REF_RE.find(text)
    val n = when {
        r != null -> r.groupValues[2].toInt() - r.groupValues[1].toInt() + 1
        ref != null -> ref.groupValues[3].toInt()
        else -> 0
    }
    if (n < 2) return null
    // 从正在问的那条往前找（它后面可能还有别的话）
    val now = openAsk(messages)
    for (m in (if (now != null) messages.takeWhile { it !== now } else messages.dropLast(1)).asReversed()) {
        if (m.role != "assistant") continue
        val b = todoOf(m.text) ?: continue
        val its = todoItems(b)
        if (its.size == n) return EarlierQuestions("${m.at}:${m.text.length}", its)
    }
    return null
}

fun buildTodoReply(
    items: List<TodoItem>,
    picks: Map<String, String>,
    notes: Map<String, String>,
    messages: List<Line>
): String {
    val short: (String) -> String = { t -> if (t.length > 24) t.take(24) + "…" else t }
    // 选了、但该写的还没写：不算答完
    val keys = (picks.filter { (k, v) -> !needNote(v) || !notes[k].isNullOrBlank() }.keys + notes.filterValues { it.isNotBlank() }.keys).distinct()
    if (keys.size == 1 && notes[keys[0]].isNullOrBlank() && ':' !in keys[0] && items.getOrNull(keys[0].toIntOrNull() ?: -1)?.was != true) {
        val parts = keys[0].split('-')
        val i = parts[0].toIntOrNull()
        val j = parts.getOrNull(1)?.toIntOrNull()
        val it = i?.let { items.getOrNull(it) }
        val pk = picks[keys[0]]
        if (it != null && pk != null) {
            val os = if (j == null) optsOf(it) else optsOf(it.subs.getOrNull(j).orEmpty())
            if (os?.any { it.raw && it.value == pk } == true) return pk
        }
    }
    val sortedKeys = keys.sortedWith { a, b -> naturalCompare(a, b) }
    return sortedKeys.mapNotNull { k ->
        val n = notes[k]?.trim().orEmpty()
        val pk = picks[k]
        val v = when {
            pk == TODO_OTHER -> n
            pk != null && isFill(pk) -> fillIn(pk, n)
            pk != null && PLACEHOLDER_HOLE_RE.containsMatchIn(pk) -> pk.replace(PLACEHOLDER_HOLE_RE) { n.ifEmpty { "…" } }
            pk != null && n.isNotEmpty() -> "$pk，$n"
            pk != null -> pk
            else -> n
        }
        if (v.isEmpty()) return@mapNotNull null
        if (':' in k) {
            val parts = k.split(':')
            val i = parts[0].toInt()
            val j = parts[1].toInt()
            val p = earlierQs(items[i].text, messages)?.items?.getOrNull(j)
            return@mapNotNull "第 ${items[i].number} 条里的 ${p?.number ?: (j + 1)}：$v"
        }
        val parts = k.split('-')
        val i = parts[0].toInt()
        val j = parts.getOrNull(1)?.toIntOrNull()
        val it = items[i]
        if (it.was) return@mapNotNull "之前问的「${short(untag(it.text).lines().first().replace(REPLY_TAIL_RE, "").trim())}」：$v"
        if (Regex("^${it.number}(?!\\d)").containsMatchIn(v)) return@mapNotNull v
        if (items.size == 1 && j == null) return@mapNotNull v
        if (j == null) "第 ${it.number} 条：$v"
        else "第 ${it.number} 条「${short(it.subs[j])}」：$v"
    }.joinToString("；")
}

private fun naturalCompare(a: String, b: String): Int {
    val pa = a.split('-', ':').map { it.toIntOrNull() ?: 0 }
    val pb = b.split('-', ':').map { it.toIntOrNull() ?: 0 }
    for (idx in 0 until maxOf(pa.size, pb.size)) {
        val cmp = (pa.getOrNull(idx) ?: -1).compareTo(pb.getOrNull(idx) ?: -1)
        if (cmp != 0) return cmp
    }
    return a.compareTo(b)
}

/** ADE 自己塞的（子任务 / 交叉评审交回来、重启提示），不是你说的话 */
internal fun isAdeNote(x: Line) = (x.role != "user" && x.role != "assistant") || (x.role == "user" && ADE_NOTE_RE.containsMatchIn(x.text))
private val ADE_NOTE_RE = Regex("^\\s*(\\[ADE · |（ADE )")

/** 卡片的编号：是哪条回复问的 */
internal fun todoKey(task: Task, m: Line) = "${task.id.take(8)}:${m.at}:${m.text.length}"

/**
 * 你还没回的那次提问：从你最后说的话往后，最新一条在问你的回复。它后来又说了别的（后台命令跑完、别人交回来了、接着干活）
 * 不算你回了；后来换成了能点的组件，就在组件里答（和电脑端 openAsk 一样）
 */
internal fun openAsk(messages: List<Line>): Line? {
    for (m in messages.asReversed()) {
        if (isAdeNote(m)) continue
        if (m.role == "user") return null
        val text = withoutAde(m.text) // 组件自己带发送，不进「要你处理的」
        if (todoOf(text) != null || asksPick(text) && choicesOf(text) != null) return m
        if (m.ade.any { it.asking && it.sent == null }) return null
    }
    return null
}

fun extractTodoCard(
    task: Task,
    messages: List<Line>,
    hiddenKeys: Collection<String>,
    sending: Boolean
): TodoCardModel? {
    if (task.parent.isNotEmpty() || sending) return null
    val m = openAsk(messages) ?: return null
    val key = todoKey(task, m)
    return if (key in hiddenKeys) null else cardOf(key, withoutAde(m.text))
}

/** 最后一句问的是选哪个 */
private fun asksPick(text: String): Boolean {
    val lastLine = text.trim().split('\n').lastOrNull { it.isNotBlank() }.orEmpty()
    return Regex("[?？]\\s*$").containsMatchIn(lastLine) && ASKS_PICK_RE.containsMatchIn(lastLine)
}

/** 说的是「不用你做」的不出卡片 */
private fun cardOf(key: String, text: String): TodoCardModel? {
    val body = todoOf(text)
    val items = body?.let(::todoItems).orEmpty()
    val opts = if (items.size < 2) choicesOf(text) else null

    if (opts != null) {
        return TodoCardModel.Choices(key, opts, body)
    }
    if (body == null) return null
    if (items.isNotEmpty() && items.all { optsOf(it) == null && isNotice(it.text) && it.subs.none { q -> replyOpts(q) != null } }) {
        return null
    }
    if (items.isEmpty() && isNotice(body) && !body.contains('?') && !body.contains('？')) {
        return null
    }
    return TodoCardModel.Form(key, items, body)
}
