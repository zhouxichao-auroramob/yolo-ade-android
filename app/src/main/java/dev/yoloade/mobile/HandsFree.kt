package dev.yoloade.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 从音量听出你在不在说话。底噪边听边学：安静下来马上跟上，吵起来慢慢跟，风扇、空调不会一直算成你在说。
 * 时间都由外面给（毫秒）
 */
internal class Ear {
    private var floor = 0.3f
    private var run = 0
    private var spoke = false
    /** 最后一次听到说话是什么时候；还没说过是 0 */
    var last = 0L; private set
    private var gap = 0L

    fun hear(level: Float, now: Long) {
        floor += (level - floor) * (if (level < floor) 0.3f else 0.004f)
        // 连着三下都响才算说话：敲一下桌子、关门不算
        run = if (level > floor + 0.14f) run + 1 else 0
        if (run < 3) return
        if (spoke && now - last >= 700) gap = now - last
        spoke = true; last = now
    }
    fun quiet(now: Long): Long = if (spoke) now - last else Long.MAX_VALUE
    /** 刚才那次停顿有多长，取一次就清掉；没停过是 0 */
    fun takeGap(): Long = gap.also { gap = 0 }
}

private val GO = Regex("^(发|发了|发吧|发送|发出去|发出去吧|直接发|就这样发|发送吧)$")
/** 停顿之后单独说的一句「发了」 */
internal fun isGo(s: String) = GO.matches(VoiceText.key(s))

/**
 * 连续语音：点一下麦克风就一直听着，不用按住。说完自己发，发完接着听下一句；再点一下停。
 * 切走、锁屏、五分钟没说话也停，不偷偷开着麦克风
 */
internal class HandsFree(private val s: MobileState, private val scope: CoroutineScope, private val voice: VoiceInput, private val tid: String) {
    var on by mutableStateOf(false); private set
    private var brain: VoiceBrain? = null
    private var idle: Job? = null
    private var next: Job? = null
    var buttons: () -> List<String> = { emptyList() }

    fun start() {
        if (on) return
        if (!s.online) { s.notice = "没连上电脑，先按住麦克风说"; return }
        on = true; rest(); round()
    }

    /** 停下：说过的字留在输入框里，不发 */
    fun stop(why: String = "") {
        if (!on) return
        on = false; idle?.cancel(); next?.cancel()
        brain?.close(); brain = null
        voice.cancel()
        if (why.isNotEmpty()) s.notice = why
    }

    /** 又说话了：五分钟重新数 */
    fun rest() { idle?.cancel(); idle = scope.launch { delay(300_000); stop("五分钟没说话，先不听了") } }

    private fun round() {
        next = scope.launch {
            delay(200)   // 上一段录音收好再开下一段
            if (!on) return@launch
            lateinit var b: VoiceBrain
            b = VoiceBrain(PhoneDesk(s, tid, buttons()), scope, voice, hands = true, onWords = ::rest) { again ->
                if (on && brain === b) { brain = null; voice.cancel(); if (again) round() else stop() }
            }
            brain = b
            voice.log = b::log
            s.warmVoice(tid)
            voice.start(
                onFinal = { t -> b.onFinal(t, false) }, onError = { msg -> b.failed(msg) },
                toText = { bytes -> s.transcribe(tid, bytes) }, macReady = true, onLive = b::onLive, hands = true
            )
        }
    }
}
