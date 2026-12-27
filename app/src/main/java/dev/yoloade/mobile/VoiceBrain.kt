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
    private val s: MobileState,
    private val tid: String,
    private val scope: CoroutineScope,
    private val voice: VoiceInput,
    /** 屏幕上能点的：常用的话 + 要你选的选项 */
    private val buttons: List<String>
) {
    private val d0 = s.drafts[tid].orEmpty()
    private val hadVoice = tid in s.voiceIn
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
    private var pause: Job? = null
    private var armed: Job? = null
    private var ringEnd = 0L

    private fun shown(): String {
        val c = clean ?: return said
        return VoiceText.merge(said, c.first, c.second)
    }

    private fun write() {
        if (edited || ended) return
        // 松手后：框里还是上次写的（你没动过）才写
        val cur = s.drafts[tid].orEmpty()
        if (!live && written.isNotEmpty() && cur != written) { edited = true; return }
        written = before + shown()
        s.changeDraft(written)
        if (written != d0) s.voiceIn.add(tid)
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
        if (at in 1..said.length && ts - before >= 700) lines.add(Triple(at, ts - t0, ts - before))
        lastWordAt = ts
        disarm()
        write()
        // 一直说着没停：每多说十几个字就整理一次，边说边纠错
        if (!busy && VoiceText.key(said).length - readLen >= 14) read("speaking")
        // 0.6 秒没新字：读一次
        pause?.cancel()
        pause = scope.launch { delay(if (voice.viaMac) 1400 else 400); read("pause") }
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
        if (broken) { s.notice = "刚才被打断了，字留着，没发"; end(); return }
        // 停顿时已经读过、之后没再说新字：直接用那次的判断，不再等一轮
        val d = decided
        when {
            d != null && d.first == rev -> settle(d.second)
            else -> {
                s.voiceHint = "在看你说完没有…"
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
        end()
        // 就写在麦克风旁边：底部弹的提示容易错过，看着像没反应
        s.voiceHint = msg
        scope.launch { kotlinx.coroutines.delay(6000); if (s.voiceHint == msg) s.voiceHint = "" }
    }

    /** 上滑取消 */
    fun cancel() {
        log("取消")
        disarm(); pause?.cancel(); ended = true; s.voiceHint = ""
        s.changeDraft(d0); if (!hadVoice) s.voiceIn.remove(tid)
        s.endVoiceSession(trace.toString())
    }

    private fun end() {
        if (ended) return
        ended = true; disarm(); pause?.cancel()
        s.voiceHint = ""
        s.endVoiceSession(trace.toString())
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

    private fun ctx(trigger: String): JSONObject {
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
            .put("before", before).put("after", "")
            .put("timeline", timeline())
            .put("prev_clean", clean?.second.orEmpty())
            .put("dictated", said)
            .put("trigger", trigger)
    }

    /** 一次只读一份，读的时候又说了就排一份最新的 */
    private fun read(trigger: String) {
        if (ended || edited || said.isBlank()) return
        if (busy) { pending = trigger; return }
        if (rev == readRev) return
        busy = true; readRev = rev; readLen = VoiceText.key(said).length
        val snapRev = rev; val basis = said; val snapConsumed = consumed
        val c = ctx(trigger)
        scope.launch {
            val res = s.readVoice(tid, basis.substring(snapConsumed.coerceAtMost(basis.length)), c)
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
            else if (released) {
                // 模型没答上来：成句的照原话发，太短的（可能是指令）留着
                if (VoiceText.key(said).length >= 5) { decided = rev to "countdown"; settle("countdown") } else { s.notice = "没整理成，字留着，你自己看一下再发"; end() }
                return@launch
            }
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
        val to = res.optJSONArray("to")
        val bad = (0 until (to?.length() ?: 0)).mapNotNull { to?.optJSONObject(it) }.firstOrNull { it.optString("name").isEmpty() }
        s.whoPick = bad?.let { b -> Triple(tid, b.optString("said"), b.optJSONArray("options")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()) }
    }

    private fun apply(res: JSONObject, snapRev: Int, basis: String, from: Int) {
        if (ended || edited) return
        clean(res, basis)
        val fresh = rev == snapRev
        val a = res.optJSONObject("act")
        if (a != null) { if (fresh && inNew(basis, from, a.optString("src"))) { consumed = basis.length; act(a) }; if (fresh) { disarm(); decided = rev to "hold"; if (released) end() }; return }
        if (!fresh) return
        val send = res.optString("send")
        val v = if (send == "now" && !inNew(basis, from, res.optString("sendSrc"))) "slow" else send
        decided = rev to v
        log("判断 $v，松手=$released")
        // 还按着就是还在说，听着像「发了」也等松手：松手时直接用这次的判断，不用再等
        if (released) settle(v)
    }

    private fun settle(send: String) {
        s.voiceHint = ""
        when (send) {
            "now" -> { disarm(); sendNow() }
            "countdown", "slow", "wait" -> {
                // 圈已经在转：说完了的接着转，字刚改过也至少留 0.7 秒看清；拿不准的、像没说完的重新转一圈长的
                val left = ringEnd - System.currentTimeMillis()
                if (armed != null && send == "countdown") { if (left < 700) arm(700) } else arm(voiceRingMs(send))
                if (armed == null) end()
            }
            else -> { disarm(); if (s.whoPick == null) s.notice = "先不发，字留着"; end() }
        }
    }

    private fun sendNow() {
        val cur = s.drafts[tid].orEmpty().trim()
        if (cur.isEmpty()) { s.notice = "输入框是空的，没东西可发"; end(); return }
        log("发出")
        voice.cancel(); live = false
        s.submit("send", tid, cur)
        if (whoIn(cur).isEmpty()) s.notice = "发了"
        end()
    }

    private fun disarm() {
        armed?.cancel(); armed = null
        if (s.autoSend?.first == tid) s.autoSend = null
    }

    private fun arm(ms: Long) {
        disarm()
        if (s.drafts[tid].orEmpty().isBlank()) return
        val snap = rev
        // 输入框上面出一圈倒计时，转到 0 就发；点它、接着说、改输入框都不发
        ringEnd = System.currentTimeMillis() + ms
        s.autoSendMs = ms; s.autoSend = tid to System.currentTimeMillis()
        s.autoSendCancel = { disarm(); end() }
        armed = scope.launch {
            delay(ms)
            // 圈转完了还没判断：先不发，等它答（答了会走 settle）
            if (decided?.first != rev) { s.voiceHint = "在看你说完没有…"; if (s.autoSend?.first == tid) s.autoSend = null
                delay(3500)   // 还是没答：照原话发，不干等
                if (!ended && decided?.first != rev) { decided = rev to "countdown"; log("等太久，照原话发"); settle("countdown") }
                return@launch }
            armed = null
            if (s.autoSend?.first == tid) s.autoSend = null
            val cur = s.drafts[tid].orEmpty()
            if (rev != snap || cur != written || cur.isBlank()) { end(); return@launch }
            sendNow()
        }
    }

    /** 这句是指令，不是要发的话：输入框回到说之前 */
    private fun leave() { voice.cancel(); live = false; s.changeDraft(d0); if (!hadVoice) s.voiceIn.remove(tid); s.voiceHint = ""; end() }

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

    private fun act(a: JSONObject) {
        val id = a.optString("id")
        when (a.optString("do")) {
            "interrupt" -> { s.interrupt(tid); s.notice = "打断了" }
            "clear" -> { skip += VoiceText.key(said).length; said = ""; decided = null; clean = null; consumed = 0; lines.clear(); rev++; write(); s.notice = "清掉了" }
            "undo" -> clean?.let { (_, t) ->
                val parts = t.split(Regex("(?<=[。？！?!])")).filter { it.isNotBlank() }
                clean = said to parts.dropLast(1).joinToString(""); write()
            }
            "cancel" -> { voice.cancel(); cancel() }
            "click" -> {
                val hit = buttons.firstOrNull { it.trim() == id.trim() }
                if (hit != null) { voice.cancel(); s.changeDraft(d0); if (!hadVoice) s.voiceIn.remove(tid); s.sendFixed(tid, hit); s.notice = "点了「${hit.take(20)}」"; end() }
                else s.notice = "屏幕上没找到「${id.take(20)}」"
            }
            "mention" -> { clean = said to (clean?.second.orEmpty() + "@「$id」${a.optString("text")}"); write() }
            "open" -> {
                val t = s.overview.tasks.firstOrNull { it.title == id }
                if (t != null) { leave(); s.openTask(t.id) } else s.notice = "没找到任务「${id.take(20)}」"
            }
            "new" -> { leave(); s.projectId = s.overview.tasks.firstOrNull { it.id == tid }?.project ?: s.projectId; s.newPrompt = a.optString("text"); s.panel = Panel.New }
            "terminal" -> { leave(); s.panel = Panel.Terminal }
            "run" -> { val f = doable()[id]; if (f != null) { leave(); f() } else s.notice = "手机上没有「${id.take(20)}」" }
        }
    }
}
