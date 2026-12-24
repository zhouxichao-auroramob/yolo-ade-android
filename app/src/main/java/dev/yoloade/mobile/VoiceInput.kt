package dev.yoloade.mobile

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 输入框的语音输入（照 Typeless 的手感，对齐 Mac）：按住麦克风说话，松手把说的字放进输入框，上滑取消。
 * 先用手机自己的语音识别（能离线就离线），边说边出字。
 * 手机没有能用的语音识别（国内很多安卓机没有）：照样按住说，录音交给电脑转，也是边说边出字。
 * 系统的识别一停顿就结束：还按着就接着再听，前面听到的接在一起。
 */
internal class VoiceInput(private val ctx: Context, private val scope: CoroutineScope) {
    var listening by mutableStateOf(false); private set
    var text by mutableStateOf(""); private set
    var level by mutableFloatStateOf(0f); private set
    /** 松手后在等电脑转文字 */
    var converting by mutableStateOf(false); private set

    private var rec: SpeechRecognizer? = null
    private var done = ""          // 前几段已经定下来的
    private var holding = false
    private var part = ""          // 这一段听到一半、还没定下来的
    private var tries = 0          // 识别服务连着报错几次
    /** 这次听写的经过：排查「没说完就停了」用 */
    var log: (String) -> Unit = {}
    private var onFinal: ((String) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null
    private var toText: (suspend (ByteArray) -> String)? = null
    /** 说到现在的全部字（实时写进输入框） */
    private var onLive: ((String) -> Unit)? = null
    /** 一段定下来了（手机识别一停顿就交一段）：拿去改错字 */
    private var onSegment: ((String) -> Unit)? = null

    // 交给电脑转：手机的识别用不了：10 分钟内只用电脑的（多半只是当时没连上它的服务器）
    private var macUntil = 0L
    private val useMac get() = System.currentTimeMillis() < macUntil
    /** 电脑刚转失败过：先用手机自己的，过 2 分钟再试电脑 */
    private var macBadUntil = 0L
    private var pressedAt = 0L
    private var mic: Mic? = null
    private var meter: Job? = null
    private var peek: Job? = null
    private var job: Job? = null
    /** 这次是录音给电脑转的：字隔一两秒来一批，不是每个字都来 */
    val viaMac get() = mic != null

    private fun phoneAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(ctx) ||
        (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx))

    fun start(
        onFinal: (String) -> Unit, onError: (String) -> Unit, toText: suspend (ByteArray) -> String, macReady: Boolean,
        onLive: (String) -> Unit = {}, onSegment: (String) -> Unit = {}
    ) {
        cancel()
        this.onFinal = onFinal; this.onError = onError; this.toText = toText
        this.onLive = onLive; this.onSegment = onSegment
        done = ""; part = ""; tries = 0; text = ""; level = 0f; holding = true; listening = true
        pressedAt = System.currentTimeMillis()
        // 先用电脑转：它认得这个任务的术语和常联系的人名，吵的地方也稳；连不上电脑才用手机自己的
        val mac = useMac || !phoneAvailable() || (macReady && System.currentTimeMillis() > macBadUntil)
        log(if (mac) "开始：录音给电脑转" else "开始：手机识别")
        if (mac) record() else listen()
    }

    /** 这段识别到一半就断了：听到的先收下，不丢 */
    private fun keep() {
        if (part.isBlank()) return
        done = join(done, part); part = ""; text = done
        onLive?.invoke(done)
    }

    /** 还按着就一直听；隔一会儿再接，识别服务刚停马上又开会报忙 */
    private fun again(ms: Long) {
        job?.cancel()
        job = scope.launch { delay(ms); if (holding) listen() else if (listening) finish() }
    }

    private fun listen() {
        rec?.destroy()
        val r = if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx)) SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
        else SpeechRecognizer.createSpeechRecognizer(ctx)
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onPartialResults(partial: Bundle?) {
                val p = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (p.isNotBlank()) { part = p; tries = 0 }
                text = join(done, part)
                onLive?.invoke(text)
            }
            override fun onResults(results: Bundle?) {
                val p = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                part = ""; tries = 0
                log("一段定了 ${p.length} 字，还按着=$holding")
                done = join(done, p); text = done
                onLive?.invoke(done)
                if (p.isNotBlank()) onSegment?.invoke(p)
                if (holding) listen() else finish()
            }
            override fun onError(error: Int) {
                // 没听到话 / 说完停顿太久：还按着就接着听，松手了就交出已经听到的
                val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                log("识别报错 $error，还按着=$holding，已听到 ${done.length + part.length} 字")
                keep()
                when {
                    holding && quiet -> listen()
                    // 还按着就不算说完：以前识别服务一报错（忙、断开）就当成松手，没说完就发出去了
                    holding && done.isNotBlank() && ++tries <= 3 -> again(150L * tries)
                    !holding && (quiet || done.isNotBlank()) -> finish()
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail("没有麦克风权限：请在「设置 → 应用 → YOLO ADE → 权限」里打开麦克风")
                    // 手机的识别服务用不了（没装、不支持中文、连不上它的服务器）：改成录音交给电脑转，还按着就接着录
                    else -> {
                        macUntil = System.currentTimeMillis() + 600_000
                        rec?.destroy(); rec = null
                        if (holding) record() else fail("手机的语音识别用不了，已改成电脑转文字，再按住说一次")
                    }
                }
            }
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
        r.startListening(i)
    }

    /** 录音交给电脑转：录着的时候隔一会儿把录到现在的转一次，字跟着出来；松手再转一次完整的 */
    private fun record() {
        val m = try { Mic(ctx.cacheDir) } catch (e: Exception) { log("麦克风打不开：${e.message}"); fail("麦克风打不开，可能别的 App 正在用"); return }
        mic = m; text = done
        meter = scope.launch {
            while (isActive) {
                level = m.level
                if (m.ms > 180_000) { stop(); break }   // 一次最多 3 分钟，跟电脑上一样
                delay(50)
            }
        }
        val conv = toText ?: return
        peek = scope.launch {
            var had = 0L; var bad = 0
            while (isActive && bad < 2) {
                delay(120)
                val now = m.ms
                // 说了一秒多新的才转一次；太长的不边说边转，每次都要整段重来
                if (now - had < 700 || now > 60_000) continue
                had = now
                try {
                    val t = withContext(Dispatchers.IO) { m.pack()?.let { conv(it) } }?.trim().orEmpty()
                    if (!holding || mic !== m) break
                    if (t.isNotEmpty()) { text = join(done, t); onLive?.invoke(text) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) { bad++; log("边说边转没成：${e.message}") }
            }
        }
    }

    /** 录音停下，返回这次录的 */
    private fun stopRecording(): Mic? {
        meter?.cancel(); meter = null
        peek?.cancel(); peek = null
        val m = mic; mic = null
        return m
    }

    /** 松手：停下，等最后一段结果 */
    fun stop() {
        if (!listening || converting) return
        holding = false
        val held = System.currentTimeMillis() - pressedAt
        log("松手（按了 ${held / 100 / 10f} 秒）")
        // 只是点了一下：不算说话，更不能当成手机的识别坏了
        if (held < 400 && done.isBlank() && part.isBlank()) { rec?.cancel(); fail("按住麦克风说话，说完再松手"); return }
        if (mic == null) {
            // 正等着接上下一段：没有在听的，直接交
            if (job?.isActive == true) { job?.cancel(); finish() } else rec?.stopListening()
            return
        }
        val m = stopRecording() ?: run { finish(); return }
        val conv = toText ?: run { finish(); return }
        converting = true; level = 0f; text = "在转文字…"
        job = scope.launch {
            try {
                val t = withContext(Dispatchers.IO) { m.stop(); m.pack()?.also { log("录了 ${m.ms / 100 / 10f} 秒 ${it.size / 1024} KB，交给电脑转") }?.let { conv(it) }.orEmpty() }
                converting = false
                log("电脑转出 ${t.length} 字")
                if (t.isBlank() && done.isBlank()) { fail("没听到说话，再按住说一次"); return@launch }
                done = join(done, t.trim())
                finish()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                converting = false; macBadUntil = System.currentTimeMillis() + 120_000
                fail(e.message ?: "电脑没转出来，再说一次")
            }
        }
    }

    /** 上滑取消（转文字的路上也能取消） */
    fun cancel() {
        holding = false
        job?.cancel(); job = null
        stopRecording()?.let { m -> scope.launch(Dispatchers.IO) { m.stop() } }
        rec?.cancel(); rec?.destroy(); rec = null
        listening = false; converting = false; text = ""; level = 0f
        onFinal = null; onError = null; onLive = null; onSegment = null
    }

    private fun finish() {
        val t = done.trim()
        val cb = onFinal
        rec?.destroy(); rec = null
        listening = false; level = 0f; onFinal = null; onError = null; onLive = null; onSegment = null
        if (t.isNotEmpty()) cb?.invoke(t)
        text = ""
    }

    private fun fail(msg: String) {
        val cb = onError
        rec?.destroy(); rec = null
        stopRecording()?.let { m -> scope.launch(Dispatchers.IO) { m.stop() } }
        listening = false; converting = false; level = 0f; text = ""; onFinal = null; onError = null
        cb?.invoke(msg)
    }

    private fun join(a: String, b: String) = when {
        a.isBlank() -> b
        b.isBlank() -> a
        else -> "$a$b"
    }
}
