package dev.yoloade.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

// 回复里的组件（```ade 代码块）：电脑解析好了发过来，这里只管记住你的选择、把它写成一句话。
// 算法和电脑页面（app/ui/blocks.js）一样，样例共用 app/src/test/resources/blocks_cases.json

/** 一段字，或者引用另一处的值 */
data class AdeSeg(val text: String, val ref: Boolean)
/** 直接写的字；或者算式（后缀式：Double、"+"、AdeSeg 引用） */
data class AdeVal(val text: String, val expr: List<Any>?, val unit: String)
data class AdeField(val name: String, val kind: String, val def: String, val min: Double, val max: Double, val step: Double, val unit: String, val opts: List<String>)
data class AdeItem(val label: String, val note: String, val on: Boolean, val s: String, val cells: List<Pair<String, String>>, val say: List<AdeSeg>, val value: AdeVal?, val pct: Double?, val risky: Boolean)
data class AdeSeries(val name: String, val v: List<Double?>)
data class AdeNode(val label: String, val col: Int, val row: Int)
data class AdeEdge(val a: Int, val b: Int, val label: String)
data class AdePane(val title: String, val parts: List<AdePart>)
data class AdePart(
    val at: String, val t: String, val id: String, val title: String, val kind: String, val text: String,
    val items: List<AdeItem>, val fields: List<AdeField>, val one: Boolean, val unit: String,
    val x: List<String>, val series: List<AdeSeries>, val nodes: List<AdeNode>, val edges: List<AdeEdge>, val panes: List<AdePane>, val height: Int
)
data class AdeSent(val text: String, val at: Long)
data class AdeBlock(val key: String, val parts: List<AdePart>, val send: List<AdeSeg>, val tr: Map<String, String>, val sent: AdeSent?, val done: Boolean, /** 后面又问了一遍同样的事 */ val newer: Boolean = false) {
    /** 原文的记号：正文里的代码块按它找到是哪一块 */
    val mark: String get() = key.substringAfterLast('-')
    fun t(s: String) = tr[s] ?: s
    val all: List<AdePart> by lazy { flat(parts) }
    /** 要你操作的那几处 */
    val asks: List<AdePart> by lazy { all.filter { it.t in ASKS } }
    /** 有没有要你答的（和电脑端 blocks::asks 一样） */
    val asking: Boolean get() = send.isNotEmpty() || all.any { it.t == "buttons" }
    /** 快捷按钮里已经带上了表单的值：不用再另给一个「发送」 */
    val selfSent: Boolean by lazy { all.any { p -> p.t == "buttons" && p.items.any { i -> i.say.any { it.ref } } } }

    private fun flat(l: List<AdePart>): List<AdePart> = l.flatMap { listOf(it) + it.panes.flatMap { x -> flat(x.parts) } }
    companion object { private val ASKS = setOf("form", "pick", "compare", "review", "rank") }
}

private fun <T> JSONArray?.each(f: (Any) -> T): List<T> = if (this == null) emptyList() else List(length()) { f(get(it)) }
private fun JSONArray?.strings() = each { it.toString() }
private fun JSONObject.dbl(k: String, or: Double) = if (has(k) && !isNull(k)) optDouble(k, or) else or
private fun segs(a: JSONArray?) = a.each { if (it is JSONObject) AdeSeg(it.optString("r"), true) else AdeSeg(it.toString(), false) }

private fun valOf(v: Any?): AdeVal? = when (v) {
    null, JSONObject.NULL -> null
    is JSONObject -> AdeVal("", v.optJSONArray("expr").each { if (it is JSONObject) AdeSeg(it.optString("r"), true) else (it as? Number)?.toDouble() ?: it.toString() }, v.optString("unit"))
    else -> AdeVal(v.toString(), null, "")
}

private fun partOf(o: JSONObject, at: String): AdePart = AdePart(
    at, o.optString("t"), o.optString("id"), o.optString("title"), o.optString("kind"), o.optString("text"),
    o.optJSONArray("items").each { x ->
        x as JSONObject
        AdeItem(
            x.optString("label"), x.optString("note"), x.optBoolean("on"), x.optString("s"),
            x.optJSONArray("cells").each { c -> (c as JSONArray).let { it.optString(0) to it.optString(1) } },
            segs(x.optJSONArray("say")), valOf(x.opt("val")), if (x.has("pct")) x.optDouble("pct") else null, x.optBoolean("risky")
        )
    },
    o.optJSONArray("fields").each { f ->
        f as JSONObject
        AdeField(f.optString("name"), f.optString("kind"), f.optString("val"), f.dbl("min", 0.0), f.dbl("max", 100.0), f.dbl("step", 1.0), f.optString("unit"), f.optJSONArray("opts").strings())
    },
    o.optBoolean("one"), o.optString("unit"), o.optJSONArray("x").strings(),
    o.optJSONArray("series").each { s -> s as JSONObject; AdeSeries(s.optString("name"), s.optJSONArray("v").each { (it as? Number)?.toDouble() }) },
    o.optJSONArray("nodes").each { n -> n as JSONObject; AdeNode(n.optString("label"), n.optInt("col"), n.optInt("row")) },
    o.optJSONArray("edges").each { e -> e as JSONObject; AdeEdge(e.optInt("a"), e.optInt("b"), e.optString("label")) },
    o.optJSONArray("panes").each { it as JSONObject }.mapIndexed { j, p -> AdePane(p.optString("title"), p.optJSONArray("parts").each { it as JSONObject }.mapIndexed { i, q -> partOf(q, "${at}_${j}_$i") }) },
    o.optInt("height", 320)
)

fun adeBlocksOf(a: JSONArray?): List<AdeBlock> = a.each { it as JSONObject }.mapNotNull { o ->
    runCatching {
        val tr = o.optJSONObject("tr")
        AdeBlock(
            o.getString("key"), o.optJSONArray("parts").each { it as JSONObject }.mapIndexed { i, p -> partOf(p, "$i") }, segs(o.optJSONArray("send")),
            tr?.keys()?.asSequence()?.associateWith { tr.getString(it) }.orEmpty(),
            o.optJSONObject("sent")?.let { AdeSent(it.optString("text"), it.optLong("at")) }, o.optBoolean("done"), o.optBoolean("newer")
        )
    }.getOrNull()
}

/** 32 位 FNV-1a，和电脑一样按 UTF-16 算 */
fun adeHash(t: String): String {
    var h = 0x811c9dc5.toInt()
    for (c in t.trim()) h = (h xor c.code) * 0x01000193
    return Integer.toHexString(h)
}

// ---------- 找出 ```ade（规则和电脑一样：收尾的反引号不比开头的少，后面不写字） ----------
internal fun fenceOf(l: String): Pair<Int, String>? {
    val t = l.trim()
    val n = t.takeWhile { it == '`' }.length
    return if (n >= 3 && '`' !in t.substring(n)) n to t.substring(n).trim() else null
}

private fun adeRanges(lines: List<String>): List<IntRange> {
    val out = mutableListOf<IntRange>()
    var i = 0
    while (i < lines.size) {
        val f = fenceOf(lines[i])
        if (f == null) { i++; continue }
        val end = (i + 1 until lines.size).firstOrNull { j -> fenceOf(lines[j])?.let { it.first >= f.first && it.second.isEmpty() } == true } ?: lines.size
        if (f.second.equals("ade", true)) out += i..minOf(end, lines.lastIndex)
        i = end + 1
    }
    return out
}

/** 去掉组件，只留普通文字 */
fun withoutAde(text: String): String {
    if (!text.contains("```")) return text
    val lines = text.split('\n')
    val r = adeRanges(lines)
    return if (r.isEmpty()) text else lines.filterIndexed { i, _ -> r.none { i in it } }.joinToString("\n")
}

/** 只留组件（「要你做的」那节收起来时，里面的组件还要摆着） */
fun onlyAde(text: String): String {
    val lines = text.split('\n')
    return adeRanges(lines).joinToString("\n\n") { lines.subList(it.first, it.last + 1).joinToString("\n") }
}

// ---------- 你的选择 ----------
class AdeDraft(b: AdeBlock, kept: JSONObject? = null) {
    val form = mutableStateMapOf<String, String>()
    val pick = mutableStateMapOf<String, List<Int>>()
    /** 每一条：同意 y / 不同意 n / 还没选，和一句意见 */
    val review = mutableStateMapOf<String, List<Pair<String, String>>>()
    val rank = mutableStateMapOf<String, List<Int>>()
    val ui = mutableStateMapOf<String, Int>()
    var at = 0L
    /** 刚在这台手机上发的：电脑那份跟上之前先用它 */
    var sent by mutableStateOf<AdeSent?>(null)
    /** 点了「改一下再发」时，已经发过的是哪一次 */
    private var againAt by mutableLongStateOf(0L)
    /** 改一次加一：过一会儿存一次 */
    var tick by mutableIntStateOf(0)

    /** 已经发出去的那句；正在改了再发的不算 */
    fun shown(b: AdeBlock): AdeSent? = listOfNotNull(b.sent, sent).maxByOrNull { it.at }?.takeIf { it.at > againAt }
    fun again(b: AdeBlock) { againAt = shown(b)?.at ?: againAt; reopened = true }
    private var reopened by mutableStateOf(false)
    /** 它问完以后你已经说了别的：这一块过去了，不能再点（要改主意点「重新选择」） */
    fun over(b: AdeBlock) = (b.done || b.newer) && b.sent == null && sent == null && !reopened && b.asking

    init {
        for (p in b.asks) when (p.t) {
            "form" -> p.fields.forEach { form[it.name] = it.def }
            "pick", "compare" -> pick[p.id] = p.items.indices.filter { p.items[it].on }
            "review" -> review[p.id] = p.items.map { "" to "" }
            else -> rank[p.id] = p.items.indices.toList()
        }
        kept?.let { k ->
            at = k.optLong("at")
            k.optJSONObject("form")?.let { o -> o.keys().forEach { if (it in form) form[it] = o.getString(it) } }
            k.optJSONObject("pick")?.let { o -> o.keys().forEach { if (it in pick) pick[it] = o.getJSONArray(it).each { n -> (n as Number).toInt() } } }
            k.optJSONObject("rank")?.let { o -> o.keys().forEach { q -> val l = o.getJSONArray(q).each { n -> (n as Number).toInt() }; if (rank[q]?.sorted() == l.sorted()) rank[q] = l } }
            k.optJSONObject("review")?.let { o -> o.keys().forEach { q -> val l = o.getJSONArray(q).each { x -> (x as JSONArray).let { it.optString(0) to it.optString(1) } }; if (review[q]?.size == l.size) review[q] = l } }
            k.optJSONObject("ui")?.let { o -> o.keys().forEach { ui[it] = o.optInt(it) } }
        }
    }

    fun json(): JSONObject = JSONObject().put("at", at).put("form", JSONObject(form.toMap())).put("ui", JSONObject(ui.toMap()))
        .put("pick", JSONObject().also { o -> pick.forEach { (k, v) -> o.put(k, JSONArray(v)) } })
        .put("rank", JSONObject().also { o -> rank.forEach { (k, v) -> o.put(k, JSONArray(v)) } })
        .put("review", JSONObject().also { o -> review.forEach { (k, v) -> o.put(k, JSONArray(v.map { JSONArray(listOf(it.first, it.second)) })) } })
}

/** 没发的选择存在手机上（和上次看到的内容放一起，退出登录就删）：切走、重开都还在 */
object AdeDrafts {
    private const val KEEP = 80
    private val live = mutableMapOf<String, AdeDraft>()
    private var stored: JSONObject? = null
    @Volatile var file: File? = null

    private fun disk(): JSONObject = stored ?: (runCatching { JSONObject(file!!.readText()) }.getOrNull() ?: JSONObject()).also { stored = it }

    @Synchronized
    fun of(task: String, b: AdeBlock): AdeDraft = "$task|${b.key}".let { k -> live.getOrPut(k) { AdeDraft(b, disk().optJSONObject(k)) } }

    fun edited(d: AdeDraft) { d.at = System.currentTimeMillis(); d.tick++ }

    @Synchronized
    fun save() {
        val f = file ?: return
        val o = disk()
        live.forEach { (k, d) -> if (d.at > 0L) o.put(k, d.json()) }
        val keys = o.keys().asSequence().toList()
        if (keys.size > KEEP) keys.sortedBy { o.optJSONObject(it)?.optLong("at") ?: 0L }.take(keys.size - KEEP).forEach { o.remove(it) }
        runCatching { f.parentFile?.mkdirs(); val t = File(f.path + ".tmp"); t.writeText(o.toString()); t.renameTo(f) }
    }

    @Synchronized
    fun clear() { live.clear(); stored = null }
}

// ---------- 值 ----------
private val CJK = Regex("[\\u3400-\\u9fff]")
private fun cjk(t: String) = CJK.containsMatchIn(t)
fun adeUnit(v: String, u: String) = when (u) { "" -> v; "%" -> v + u; else -> "$v $u" }

/** 界面上的数：1,204.5 */
fun adeShow(v: Double): String = if (v.isNaN() || v.isInfinite()) "—" else NumberFormat.getNumberInstance(Locale.US).apply {
    maximumFractionDigits = if (Math.abs(v) < 10) 2 else 1
    roundingMode = RoundingMode.HALF_UP
}.format(v).let { if (it == "-0") "0" else it }

/** 引用的值写成一句话；还没选好给 null */
fun adeValue(b: AdeBlock, st: AdeDraft, name: String): String? {
    for (p in b.asks) {
        if (p.t == "form") {
            val f = p.fields.find { it.name == name } ?: continue
            val v = st.form[name].orEmpty()
            val zh = cjk(name) || cjk(p.title)
            return when (f.kind) {
                "toggle" -> if (v == "on") (if (zh) "开" else "on") else if (zh) "关" else "off"
                "range", "num" -> if (v.isBlank()) null else adeUnit(v, f.unit)
                else -> v.trim().ifEmpty { if (zh) "不填" else "blank" }
            }
        }
        if (p.id != name) continue
        val zh = cjk(p.title) || p.items.any { cjk(it.label) }
        return when (p.t) {
            "pick" -> st.pick[name].orEmpty().mapNotNull { p.items.getOrNull(it)?.label }.let { l -> if (l.isNotEmpty()) l.joinToString(if (zh) "、" else ", ") else if (p.one) null else if (zh) "都不选" else "none" }
            "compare" -> st.pick[name]?.firstOrNull()?.let { p.items.getOrNull(it)?.label }
            "rank" -> st.rank[name].orEmpty().mapIndexed { n, i -> "${n + 1}. ${p.items.getOrNull(i)?.label}" }.joinToString(if (zh) "，" else ", ")
            else -> {
                val l = st.review[name].orEmpty()
                if (l.size < p.items.size || l.any { it.first.isEmpty() }) null
                else l.mapIndexed { i, (v, note) ->
                    val said = note.trim()
                    p.items[i].label + (if (zh) "：" else ": ") + (if (v == "y") (if (zh) "同意" else "agree") else if (zh) "不同意" else "disagree") + if (said.isEmpty()) "" else if (zh) "（$said）" else " ($said)"
                }.joinToString(if (zh) "；" else "; ")
            }
        }
    }
    return null
}

fun adeFill(b: AdeBlock, st: AdeDraft, segs: List<AdeSeg>): String? {
    val out = StringBuilder()
    for (s in segs) out.append(if (s.ref) adeValue(b, st, s.text) ?: return null else s.text)
    return out.toString()
}

fun adeCalc(st: AdeDraft, expr: List<Any>): Double {
    val k = ArrayDeque<Double>()
    for (t in expr) when (t) {
        is Double -> k.addLast(t)
        is AdeSeg -> k.addLast(st.form[t.text]?.trim()?.toDoubleOrNull() ?: Double.NaN)
        else -> {
            val y = k.removeLastOrNull() ?: Double.NaN
            val x = k.removeLastOrNull() ?: Double.NaN
            k.addLast(when (t) { "+" -> x + y; "-" -> x - y; "*" -> x * y; else -> if (y == 0.0) Double.NaN else x / y })
        }
    }
    return k.lastOrNull() ?: Double.NaN
}

/** 3.0 → 3，0.30000000000000004 → 0.3 */
fun adePlain(v: Double): String = java.math.BigDecimal(v).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

/** 滑块拖到的位置落到最近的一格 */
fun adeSnap(f: AdeField, v: Double): String = adePlain((f.min + Math.round((v - f.min) / f.step) * f.step).coerceIn(f.min, f.max))

// ---------- 普通表格：排序、复制 ----------
private val TOTAL = Regex("^(合计|总计|总共|小计|共计|平均|total|sum|overall|average|avg)", RegexOption.IGNORE_CASE)
private val EMPTY = Regex("^(|-|–|—|n/a|无|null)$", RegexOption.IGNORE_CASE)
private val TIME = Regex("(\\d+(?:\\.\\d+)?)\\s*(天|d|小时|时|h|分钟|分|min|m|秒|s|毫秒|ms)(?![a-z])", RegexOption.IGNORE_CASE)
private val MS = mapOf("天" to 864e5, "d" to 864e5, "小时" to 36e5, "时" to 36e5, "h" to 36e5, "分钟" to 6e4, "分" to 6e4, "min" to 6e4, "m" to 6e4, "秒" to 1e3, "s" to 1e3, "毫秒" to 1.0, "ms" to 1.0)
private val TIMES = mapOf("k" to 1e3, "K" to 1e3, "KB" to 1e3, "M" to 1e6, "MB" to 1e6, "G" to 1e9, "GB" to 1e9, "T" to 1e12, "TB" to 1e12, "万" to 1e4, "亿" to 1e8)
private val AMOUNT = Regex("^([+-]?\\d+(?:\\.\\d+)?)\\s*(%|[^\\d\\s:./-][^\\d]{0,7})?$")

/** 一格里的数：「1,204」「$3.2」「70%」「3 分 20 秒」「1.2 万」；不是数给 NaN */
fun amountOf(raw: String): Double {
    val t = raw.trim().replace(Regex("[,，]"), "").replace(Regex("^[~≈约$¥￥€]\\s*"), "")
    val time = TIME.findAll(t).toList()
    if (time.isNotEmpty() && TIME.replace(t, "").isBlank()) return time.sumOf { it.groupValues[1].toDouble() * MS.getValue(it.groupValues[2].lowercase()) }
    val m = AMOUNT.matchEntire(t) ?: return Double.NaN
    return m.groupValues[1].toDouble() * (TIMES[m.groupValues[2].trim()] ?: 1.0)
}

internal fun cellText(s: String) = s.replace("**", "").replace("`", "").trim()

/** 点表头排序：dir 1 小到大、-1 大到小、0 原来的样子；合计行一直在最下面，空的排在后面 */
fun sortRows(rows: List<List<String>>, col: Int, dir: Int): List<List<String>> {
    if (dir == 0) return rows
    val at = { r: List<String> -> cellText(r.getOrElse(col) { "" }) }
    val (fix, l) = rows.partition { TOTAL.containsMatchIn(cellText(it.firstOrNull().orEmpty())) }
    val (none, full) = l.partition { EMPTY.matches(at(it)) }
    val nums = full.isNotEmpty() && full.count { !amountOf(at(it)).isNaN() } >= full.size * .8
    val sorted = if (nums) {
        val (bad, good) = full.partition { amountOf(at(it)).isNaN() }
        (if (dir > 0) good.sortedBy { amountOf(at(it)) } else good.sortedByDescending { amountOf(at(it)) }) + bad
    } else {
        val c = java.text.Collator.getInstance(Locale.CHINA)
        full.sortedWith { a, b -> c.compare(at(a), at(b)) * dir }
    }
    return sorted + none + fix
}

/** 文件树：每行的层数和是不是目录 */
internal fun treeOf(lines: List<String>): List<Pair<Int, Boolean>>? {
    if (lines.count { '├' in it || '└' in it } < 3) return null
    val d = lines.map { l -> val m = l.takeWhile { it in " \t│├└─┬|\u00a0" }; if (m.replace("─", "").isEmpty()) 0 else Math.round(m.length / 4f) }
    return d.mapIndexed { i, x -> x to (lines[i].isNotBlank() && (d.getOrNull(i + 1) ?: 0) > x) }
}
