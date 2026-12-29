package dev.yoloade.mobile

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 比对只看字、不看标点：识别器停顿后补个问号、改个逗号，不是你又说话了（跟电脑上的 voice-core.js 一样） */
internal object VoiceText {
    private val lead = Regex("^[\\s，。？！、,.!?；;：:]+")
    fun key(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
    /** 第 n 个字后面的位置（标点不算字） */
    fun at(s: String, n: Int): Int {
        if (n <= 0) return 0
        var k = 0
        s.forEachIndexed { i, c -> if (c.isLetterOrDigit() && ++k == n) return i + 1 }
        return s.length
    }
    /** 整理好的 + 之后新说的。识别器回头改了前面一两个字也不退回原文，免得跳 */
    /** 说到现在的字还接得上 [basis]（识别器回头改了前面几个字也算）：整理好的那份还能用 */
    fun fits(raw: String, basis: String): Boolean {
        val now = key(raw); val old = key(basis)
        return now.startsWith(old) || old.takeLast(4).let { it.isNotEmpty() && now.indexOf(it, (old.length - 10).coerceAtLeast(0)) in 0..old.length + 6 }
    }
    fun merge(raw: String, basis: String, clean: String): String {
        val now = key(raw); val old = key(basis); val tail = old.takeLast(4)
        var n = old.length
        if (!now.startsWith(old) && tail.isNotEmpty()) {
            val i = now.indexOf(tail, (n - 10).coerceAtLeast(0))
            if (i >= 0 && i <= n + 6) n = i + tail.length
        }
        val rest = raw.substring(at(raw, n))
        if (key(rest).isEmpty()) return clean
        val glue = if (clean.isEmpty() || clean.last() in "。？！，、；：,.!?;:") "" else lead.find(rest)?.value?.trim().orEmpty()
        return clean + glue + rest.replace(lead, "")
    }
}

/** 听着像没说完：先别转圈，等判断 */
private val openEnd = Regex("(然后|还有|另外|而且|如果|因为|但是|不过|所以|或者|以及|比如|比如说|就是|就是说|的话|之后|那个|这个|[嗯呃和跟把给在与及])$")
internal fun voiceOpen(s: String) = openEnd.containsMatchIn(VoiceText.key(s))

/** 停下这么久模型还没答上来：不等了 */
private const val GIVE_UP = 15_000L
/** 边说边改：连着这么多次没答上来就不再试 */
private const val FIX_TRIES = 3
/** 不超过这么多字就整段给它改；更长的只给最后 FIX_TAIL 个字，前面改好的不再动 */
private const val FIX_WHOLE = 200
private const val FIX_TAIL = 80

/** 发之前的圈转多久 */
internal fun voiceRingMs(send: String): Long = when (send) { "countdown" -> 2500L; "slow" -> 3000L; else -> 5000L }

/**
 * 一次按住说话的「大脑」（v3，跟电脑上一样，方案和 GPT、Gemini 一起定的）：
 * - 说的字实时写进输入框（按下前框里的字不动）
 * - 停顿（0.6 秒没新字）、松手时，把带停顿的时间线、这次说的全文、上次整理好的、最近的对话、能点的选项交给电脑上的快模型：
 *   它整理全文（合并重说、按改口改、纠正听错的名字），听出指令，判断发不发（now / countdown / slow / wait）
 * - 按住说话：松手就是说完了。说了「发了」马上发；说完了的转 2.5 秒的圈再发，拿不准的 3 秒，像没说完的 5 秒；只有明说先别发（hold）才不发
 * - 模型只出主意，这里把关：读的是旧的（之后又说了）、你改了输入框、读失败了，都不发；指令原文必须真在最新那截里
 */
internal class VoiceBrain(
    private val s: VoiceDesk,
    private val scope: CoroutineScope,
    private val voice: VoiceEar,
    /** 连续语音：没有松手这回事，停下来就判断 */
    private val hands: Boolean = false,
    private val onWords: () -> Unit = {},
    /** 这一句结束了；false 是别再听了 */
    private val onDone: (Boolean) -> Unit = {}
) {
    private val d0 = s.draft
    private val hadVoice = s.spoken
    private val before = if (d0.isBlank()) "" else d0.trimEnd() + " "
    private var said = ""
    private var skip = 0
    private var rev = 0
    private var clean: Pair<String, String>? = null
    /** 指令只能出在这之后的原文里 */
    private var consumed = 0
    private var live = true
    private var released = false
    private var edited = false
    /** 按着的时候被系统打断了（来电、手势被抢走）：不是你松的手，字留着，不发 */
    var broken = false
    private val trace = StringBuilder()
    fun log(t: String) { if (trace.length < 15_000) trace.append("  [%.1fs] %s\n".format((System.currentTimeMillis() - t0) / 1000.0, t)) }
    private var ended = false
    private var written = ""
    private val t0 = System.currentTimeMillis()
    private var lastWordAt = t0
    /** 时间线：每次停顿后另起一行（原文里的位置、时间、停了多久） */
    private val lines = mutableListOf<Triple<Int, Long, Long>>()
    private var busy = false
    private var pending: String? = null
    private var readRev = -1
    private var readLen = 0
    private var fails = 0
    /** 最近一次判断：对应哪一版的字、发不发 */
    private var decided: Pair<Int, String>? = null
    /** 边说边改：最近改好的那份（照哪段原文改的、改成什么）；清一次、去掉一截就作废 */
    private var fixed: Pair<String, String>? = null
    private var fixing = false
    private var fixKey = ""
    /** 电脑太旧、连着几次没答上来：不再边说边改，换回原来的读法 */
    private var fixFails = 0
    private val canFix get() = fixFails < FIX_TRIES
    private var pause: Job? = null
    private var armed: Job? = null
    private var ringEnd = 0L

    private fun shown(): String {
        val c = best() ?: return said
        return VoiceText.merge(said, c.first, c.second)
    }
    /** 整理好的和边说边改的，用管到最后面的那份；一样远的用整理好的 */
    private fun best(): Pair<String, String>? {
        val f = fixed; val c = clean
        return if (f != null && VoiceText.key(f.first).length > VoiceText.key(c?.first.orEmpty()).length) f else c
    }

    /** 边说边改：一次改一整段，改完字又变了就接着改。跟电脑上 voice-core.js 的 fix 一样 */
    private fun fix() {
        val key = VoiceText.key(said)
        if (fixing || ended || edited || !live || !canFix || key.length < 2 || key == fixKey) return
        fixing = true; fixKey = key
        val basis = said; val snapSkip = skip
        // 说得太长了只给后面那截，前面改好的不再动
        val base = if (key.length > FIX_WHOLE) best()?.takeIf { VoiceText.key(it.first).length <= key.length - FIX_TAIL && VoiceText.fits(basis, it.first) } else null
        val from = base?.let { VoiceText.at(basis, VoiceText.key(it.first).length) } ?: 0
        val done = base?.second.orEmpty()
        val now = shown()
        scope.launch {
            val r = s.live(JSONObject().put("done", done).put("text", basis.substring(from).dropWhile { !it.isLetterOrDigit() }).put("shown", if (now.startsWith(done)) now.substring(done.length) else "").put("dictated", basis))
            fixing = false
            if (ended || edited || snapSkip != skip) return@launch
            val text = (r as? JSONObject)?.optString("text").orEmpty()
            // 还没起好、正忙：过一会儿再来，不算没答上来
            if (r == "wait") { delay(500); fixKey = ""; fix(); return@launch }
            // null：电脑太旧，不再试
            fixFails = if (r == null) FIX_TRIES else if (text.isNotEmpty() || r == "clear") 0 else fixFails + 1
            if (r == "clear" && VoiceText.key(said) == key) { log("说了都擦掉"); disarm(); pause?.cancel(); act(JSONObject().put("do", "clear")); return@launch }
            if (text.isNotEmpty() && live && VoiceText.fits(said, basis) && VoiceText.key(clean?.first.orEmpty()).length < key.length) { 
                val head = basis.substring(0, from); val gap = basis.substring(from).takeWhile { !it.isLetterOrDigit() }
                fixed = basis to if (from == 0) text else VoiceText.merge(head + gap + text, head, done)
                write()
            }
            fix()
        }
    }

    init {
        // 一直听着时你可能自己点了发送（框空了）：接着听下一句；自己动手改字：不跟你抢，先停下
        if (hands) scope.launch {
            while (!ended) {
                delay(150)
                val cur = s.draft
                if (ended || written.isBlank() || cur == written) continue
                if (cur.isNotBlank()) { edited = true; s.notice = "你在改字，先不听了" }
                finish(cur.isBlank())
            }
        }
    }

    private fun write() {
        if (edited || ended) return
        if (hands && written.isNotBlank() && s.draft != written) return
        // 松手后：框里还是上次写的（你没动过）才写
        val cur = s.draft
        if (!live && written.isNotEmpty() && cur != written) { edited = true; return }
        written = before + shown()
        s.draft = written
        if (written != d0) s.spoken = true
    }

    /** 新识别出来的全文。返回是不是真多说了字（只变标点不算） */
    private fun hear(t: String): Boolean {
        val now = t.substring(VoiceText.at(t, skip))
        if (VoiceText.key(now).isEmpty() && said.isNotEmpty()) return false
        val more = VoiceText.key(now) != VoiceText.key(said)
        said = now
        if (more) { rev++; fails = 0 }
        return more
    }

    fun onLive(t: String) {
        if (ended) return
        val at = said.length; val ts = System.currentTimeMillis(); val before = lastWordAt
        if (!hear(t)) { write(); return }
        // 电脑转的字一批一批来，隔多久出字不算停顿，听声音停没停
        val gap = if (voice.viaMac) voice.takeGap() else (ts - before).takeIf { it >= 700 } ?: 0
        if (at in 1..said.length && gap > 0) lines.add(Triple(at, ts - t0, gap))
        lastWordAt = ts
        onWords()
        disarm()
        write()
        fix()
        // 电脑还不会边说边改：一直说着没停，每多说十几个字整理一次
        if (!canFix && !busy && VoiceText.key(said).length - readLen >= 14) read("speaking")
        // 0.6 秒没新字：读一次
        pause?.cancel()
        pause = scope.launch {
            if (hands) { delay(300); quietDown(2500); if (go()) return@launch }
            else delay(if (voice.viaMac) 1400 else 400)
            read("pause")
        }
    }

    /** 等到真停下来、说过的都出字了；一直有杂音听不出停没停的，最多等 [max] 毫秒 */
    private suspend fun quietDown(max: Long) { val t = System.currentTimeMillis(); while (!voice.settled && System.currentTimeMillis() - t < max) delay(80) }

    /** 停顿后单独说了句「发了」：不用问模型，前面的直接发 */
    private fun go(): Boolean {
        val at = lines.lastOrNull()?.first ?: 0
        if (at < consumed || at > said.length || !isGo(said.substring(at))) return false
        if (at == 0 && before.isBlank()) return false
        val head = said.substring(0, at)
        val c = clean
        val text = (if (c != null && VoiceText.fits(head, c.first)) VoiceText.merge(head, c.first, c.second) else head).trimEnd(' ', '，', ',', '、')
        clean = said to text; log("说了发"); write(); sendNow()
        return true
    }

    fun onSegment(@Suppress("UNUSED_PARAMETER") seg: String) {}

    /** 松手：最后的结果写上，读最后一次（电脑转的一整段也一样） */
    fun onFinal(t: String, @Suppress("UNUSED_PARAMETER") segmented: Boolean) {
        if (ended) return
        hear(t)
        write()
        live = false; released = true
        pause?.cancel()
        log("交字 ${said.length} 字：${said.takeLast(200)}")
        if (said.isBlank()) { end(); return }
        if (go()) return
        if (broken) { s.notice = "刚才被打断了，字留着，没发"; end(); return }
        // 停顿时已经读过、之后没再说新字：直接用那次的判断，不再等一轮
        val d = decided
        when {
            d != null && d.first == rev -> settle(d.second)
            else -> {
                s.hint = "在看你说完没有…"
                if (!(busy && readRev == rev)) read("release")
                // 松手就是说完了：圈先转起来，判断在圈里同时做；没答回来就等它，不会没判断就发
                if (!voiceOpen(said) && VoiceText.key(said).length >= 5) arm(voiceRingMs("countdown"))
            }
        }
    }

    /** 听写自己失败了：说过的字留着，不发 */
    fun failed(msg: String) {
        if (ended) return
        log("失败：$msg")
        finish(false)
        // 就写在麦克风旁边：底部弹的提示容易错过，看着像没反应
        s.hint = msg
        scope.launch { kotlinx.coroutines.delay(6000); if (s.hint == msg) s.hint = "" }
    }

    /** 上滑取消 */
    fun cancel() {
        log("取消")
        disarm(); pause?.cancel(); ended = true; s.hint = ""
        s.draft = d0; if (!hadVoice) s.spoken = false
        s.ended(trace.toString())
    }

    /** 连续语音停了：字留着 */
    fun close() = finish(false)

    /** 模型一直没答上来：没纠过错字的话不自动发（跟电脑上一样），留在框里说一声 */
    private fun giveUp() {
        log("没整理成，不发")
        disarm()
        s.notice = "AI 没回应，字没纠过，先不发。看一眼没错就点发送${if (hands) "，或说「发了」" else ""}"
        if (released) end() else s.hint = ""
    }

    private fun end() = finish(true)
    private fun finish(again: Boolean) {
        if (ended) return
        ended = true; disarm(); pause?.cancel()
        s.hint = ""
        s.ended(trace.toString())
        onDone(again)
    }

    private fun timeline(): String {
        val out = mutableListOf<String>()
        val marks = listOf(Triple(0, 0L, 0L)) + lines.filter { it.first in 1..said.length }
        marks.forEachIndexed { i, m ->
            val endAt = marks.getOrNull(i + 1)?.first ?: said.length
            val text = said.substring(m.first, endAt.coerceAtLeast(m.first)).trim()
            if (text.isEmpty()) return@forEachIndexed
            if (m.third > 0) out.add("[%.1fs] (停顿 %.1f 秒)".format((m.second - m.third) / 1000.0, m.third / 1000.0))
            out.add("[%.1fs]%s %s".format(m.second / 1000.0, if (m.first + text.length > consumed) " [NEW]" else "", text))
        }
        val quiet = System.currentTimeMillis() - lastWordAt
        out.add("[%.1fs] (停顿中，已 %.1f 秒)".format((System.currentTimeMillis() - t0) / 1000.0, quiet / 1000.0))
        return out.joinToString("\n")
    }

    private fun ctx(trigger: String): JSONObject = s.about()
        .put("before", before).put("after", "")
        .put("timeline", timeline())
        .put("prev_clean", best()?.second.orEmpty())
        .put("dictated", said)
        .put("trigger", trigger)

    /** 一次只读一份，读的时候又说了就排一份最新的 */
    private fun read(trigger: String) {
        if (ended || edited || said.isBlank()) return
        if (busy) { pending = trigger; return }
        if (rev == readRev) return
        busy = true; readRev = rev; readLen = VoiceText.key(said).length
        val snapRev = rev; val basis = said; val snapConsumed = consumed
        val c = ctx(trigger)
        scope.launch {
            val res = s.read(basis.substring(snapConsumed.coerceAtMost(basis.length)), c)
            busy = false
            if (ended) return@launch
            pending = null
            if (res != null && trigger == "speaking" && !released) {
                // 还在说：只拿它改好的字，不看指令、不判断发不发；停下来再读一次
                clean(res, basis); readRev = -1; fails = 0
                return@launch
            }
            if (res != null) apply(res, snapRev, basis, snapConsumed)
            else if (++fails < 2) { readRev = -1; read(if (released) "release" else trigger); return@launch }
            else if (released || (hands && rev == snapRev)) { giveUp(); return@launch }
            // 读的时候又说了新的：读最新的
            if (!ended && rev != snapRev) read(if (released) "release" else "pause")
        }
    }

    private fun inNew(basis: String, from: Int, src: String?): Boolean =
        !src.isNullOrBlank() && VoiceText.key(src).let { it.isNotEmpty() && VoiceText.key(basis.substring(from.coerceAtMost(basis.length))).contains(it) }

    /** 换上改好的字；要发给谁拿不准的，列出来让你点 */
    private fun clean(res: JSONObject, basis: String) {
        if (ended || edited || !res.has("clean") || !VoiceText.fits(said, basis)) return
        clean = basis to res.optString("clean"); write()
        s.askWho(res.optJSONArray("to"))
    }

    private fun apply(res: JSONObject, snapRev: Int, basis: String, from: Int) {
        if (ended || edited) return
        clean(res, basis)
        val fresh = rev == snapRev
        val a = res.optJSONObject("act")
        if (a != null) { if (fresh && inNew(basis, from, a.optString("src"))) { consumed = basis.length; act(a) }; if (fresh) { disarm(); decided = rev to "hold"; if (released || (hands && shown().isBlank())) end() }; return }
        if (!fresh) return
        val send = res.optString("send")
        val v = if (send == "now" && !inNew(basis, from, res.optString("sendSrc"))) "slow" else send
        decided = rev to v
        log("判断 $v，松手=$released")
        // 还按着就是还在说，听着像「发了」也等松手：松手时直接用这次的判断，不用再等
        if (released || hands) settle(v)
    }

    private fun settle(send: String) {
        s.hint = ""
        when (send) {
            "now" -> { disarm(); sendNow() }
            "countdown", "slow", "wait" -> {
                // 圈已经在转：说完了的接着转，字刚改过也至少留 0.7 秒看清；拿不准的、像没说完的重新转一圈长的
                val left = ringEnd - System.currentTimeMillis()
                if (armed != null && send == "countdown") { if (left < 700) arm(700) } else arm(voiceRingMs(send))
                if (armed == null && released) end()
            }
            else -> { disarm(); if (!s.askingWho) s.notice = "先不发，字留着"; if (released) end() }
        }
    }

    private fun sendNow() {
        val cur = s.draft.trim()
        if (cur.isEmpty()) { s.notice = "输入框是空的，没东西可发"; end(); return }
        log("发出")
        voice.cancel(); live = false
        s.send(cur)
        if (whoIn(cur).isEmpty()) s.notice = "发了"
        end()
    }

    private fun disarm() {
        armed?.cancel(); armed = null
        s.unring()
    }

    private fun arm(ms: Long) {
        disarm()
        if (s.draft.isBlank()) return
        val snap = rev
        // 输入框上面出一圈倒计时，转到 0 就发；点它、接着说、改输入框都不发
        ringEnd = System.currentTimeMillis() + ms
        s.ring(ms) { disarm(); end() }
        armed = scope.launch {
            delay(ms)
            // 圈转完了还没判断：先不发，等它答（答了会走 settle）
            if (decided?.first != rev) { s.hint = "在看你说完没有…"; s.unring()
                delay(GIVE_UP - ms)
                if (!ended && decided?.first != rev) giveUp()
                return@launch }
            // 圈转完时你正好又开口了、字还没出来：等一下，出了字这圈就作废
            if (hands) quietDown(900)
            armed = null
            s.unring()
            val cur = s.draft
            if (rev != snap || cur != written || cur.isBlank()) { end(); return@launch }
            sendNow()
        }
    }

    /** 这句是指令，不是要发的话：输入框回到说之前 */
    private fun leave() { voice.cancel(); live = false; s.draft = d0; if (!hadVoice) s.spoken = false; s.hint = ""; end() }

    private fun act(a: JSONObject) {
        val id = a.optString("id")
        when (a.optString("do")) {
            "interrupt" -> { s.interrupt(); s.notice = "打断了" }
            "clear" -> { skip += VoiceText.key(said).length; said = ""; decided = null; clean = null; fixed = null; fixKey = ""; consumed = 0; lines.clear(); rev++; write(); s.notice = "清掉了" }
            "undo" -> clean?.let { (_, t) ->
                val parts = t.split(Regex("(?<=[。？！?!])")).filter { it.isNotBlank() }
                clean = said to parts.dropLast(1).joinToString(""); write()
            }
            "cancel" -> { voice.cancel(); if (hands) { s.draft = d0; finish(false) } else cancel() }
            "click" -> s.button(id)?.let { tap -> voice.cancel(); s.draft = d0; if (!hadVoice) s.spoken = false; tap(); s.notice = "点了「${id.take(20)}」"; end() }
                ?: run { s.notice = "屏幕上没找到「${id.take(20)}」" }
            "mention" -> { clean = said to (clean?.second.orEmpty() + "@「$id」${a.optString("text")}"); write() }
            else -> s.opener(a)?.let { f -> leave(); f() } ?: run { s.notice = "手机上没找到「${id.take(20)}」" }
        }
    }
}

/** 语音要用到的录音那头 */
internal interface VoiceEar {
    val viaMac: Boolean
    val settled: Boolean
    fun takeGap(): Long
    fun cancel()
}

/** 语音要用到的页面这头：输入框、提示、倒计时、发送。跟判断分开，判断才能单独测 */
internal interface VoiceDesk {
    var draft: String
    /** 框里有没有说出来的字 */
    var spoken: Boolean
    var notice: String
    var hint: String
    val askingWho: Boolean
    fun askWho(to: JSONArray?)
    fun about(): JSONObject
    suspend fun read(text: String, ctx: JSONObject): JSONObject?
    /** 边说边改一次；null 是电脑还不会 */
    suspend fun live(x: JSONObject): Any? = null
    fun ring(ms: Long, stop: () -> Unit)
    fun unring()
    fun send(text: String)
    fun interrupt()
    fun button(id: String): (() -> Unit)?
    /** 打开任务、新建、终端、各个面板；没有这一项是 null */
    fun opener(a: JSONObject): (() -> Unit)?
    fun ended(log: String)
}

internal class PhoneDesk(
    private val s: MobileState, private val tid: String,
    /** 屏幕上能点的：常用的话 + 要你选的选项 */
    private val buttons: List<String>
) : VoiceDesk {
    override var draft: String
        get() = s.drafts[tid].orEmpty()
        set(v) = s.changeDraft(v)
    override var spoken: Boolean
        get() = tid in s.voiceIn
        set(v) { if (v) s.voiceIn.add(tid) else s.voiceIn.remove(tid) }
    override var notice: String
        get() = s.notice.orEmpty()
        set(v) { s.notice = v }
    override var hint: String
        get() = s.voiceHint
        set(v) { s.voiceHint = v }
    override val askingWho get() = s.whoPick != null
    override fun askWho(to: JSONArray?) {
        val bad = (0 until (to?.length() ?: 0)).mapNotNull { to?.optJSONObject(it) }.firstOrNull { it.optString("name").isEmpty() }
        s.whoPick = bad?.let { b -> Triple(tid, b.optString("said"), b.optJSONArray("options")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()) }
    }
    override fun about(): JSONObject {
        val recent = s.detail?.messages.orEmpty().filter { it.role == "user" || it.role == "assistant" }.takeLast(4)
            .joinToString("\n") { "- ${it.role}: ${it.text.takeLast(600)}" }
        val project = s.overview.tasks.firstOrNull { it.id == tid }?.project
        val tasks = s.overview.tasks.filter { it.parent.isBlank() && it.id != tid }.sortedByDescending { it.project == project }.map { it.title }.take(30)
        val caps = JSONObject()
            .put("interrupt", true).put("terminal", true)
            .put("people", if (s.people.isEmpty()) false else JSONArray(s.people.map { it.name }))
            .put("actions", JSONArray(doable().keys.map { JSONObject().put("id", it) }))
            .put("buttons", JSONArray(buttons.take(24).map { JSONObject().put("id", it).put("label", it) }))
            .put("tasks", JSONArray(tasks.map { JSONObject().put("id", it).put("name", it) }))
        return JSONObject()
            .put("title", s.overview.tasks.firstOrNull { it.id == tid }?.title.orEmpty())
            .put("recent", recent)
            .put("capabilities", caps)
    }
    override suspend fun read(text: String, ctx: JSONObject) = s.readVoice(tid, text, ctx)
    override suspend fun live(x: JSONObject) = s.liveVoice(tid, x)
    override fun ring(ms: Long, stop: () -> Unit) { s.autoSendMs = ms; s.autoSend = tid to System.currentTimeMillis(); s.autoSendCancel = stop }
    override fun unring() { if (s.autoSend?.first == tid) s.autoSend = null }
    override fun send(text: String) = s.submit("send", tid, text)
    override fun interrupt() = s.interrupt(tid)
    override fun button(id: String) = buttons.firstOrNull { it.trim() == id.trim() }?.let { hit -> { s.sendFixed(tid, hit) } }
    override fun opener(a: JSONObject): (() -> Unit)? {
        val id = a.optString("id")
        return when (a.optString("do")) {
            "open" -> s.overview.tasks.firstOrNull { it.title == id }?.let { t -> { s.openTask(t.id) } }
            "new" -> { -> s.projectId = s.overview.tasks.firstOrNull { it.id == tid }?.project ?: s.projectId; s.newPrompt = a.optString("text"); s.panel = Panel.New }
            "terminal" -> { -> s.panel = Panel.Terminal }
            "run" -> doable()[id]
            else -> null
        }
    }
    override fun ended(log: String) = s.endVoiceSession(log)

    /** 说出来就能打开的 */
    private fun doable(): Map<String, () -> Unit> = buildMap {
        put("用量、额度统计") { s.openStats() }
        put("这个任务的定时") { s.openScheds(tid) }
        put("所有定时任务") { s.openScheds() }
        put("上下文用了多少") { s.panel = Panel.Context }
        put("换模型") { s.openModelPicker(ModelPickerMode.Task) }
        s.overview.tasks.firstOrNull { it.id == tid && it.parent.isBlank() }?.let { t -> put("交叉评审") { s.openCrossReview(t) } }
        put("暂存的话") { s.panel = Panel.Stash }
        put("任务列表") { s.panel = Panel.Tasks }
        put("改名、归档、换一家") { s.panel = Panel.TaskMenu }
        put("加项目") { s.panel = Panel.NewProject }
        put("CLI 版本") { s.panel = Panel.CliVersions }
        put("使用说明") { s.openGuide() }
    }
}
