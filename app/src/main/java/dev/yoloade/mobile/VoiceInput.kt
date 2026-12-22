package dev.yoloade.mobile

import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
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
import java.io.File

/**
 * 输入框的语音输入（照 Typeless 的手感，对齐 Mac）：按住麦克风说话，松手把说的字放进输入框，上滑取消。
 * 先用手机自己的语音识别（能离线就离线），边说边出字。
 * 手机没有能用的语音识别（国内很多安卓机没有）：照样按住说，录下来交给电脑转成字，松手一两秒就出来。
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
    private var onFinal: ((String) -> Unit)? = null
    private var onError: ((String) -> Unit)? = null
    private var toText: (suspend (ByteArray) -> String)? = null
    /** 说到现在的全部字（实时写进输入框） */
    private var onLive: ((String) -> Unit)? = null
    /** 一段定下来了（手机识别一停顿就交一段）：拿去改错字 */
    private var onSegment: ((String) -> Unit)? = null

    // 交给电脑转：手机的识别用不了时一直用这个（这次打开 App 里记住，不再每次先试一遍）
    private var useMac = false
    private var recorder: MediaRecorder? = null
    private var audio: File? = null
    private var meter: Job? = null
    private var job: Job? = null
    private var startedAt = 0L

    private fun phoneAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(ctx) ||
        (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx))

    fun start(
        onFinal: (String) -> Unit, onError: (String) -> Unit, toText: suspend (ByteArray) -> String,
        onLive: (String) -> Unit = {}, onSegment: (String) -> Unit = {}
    ) {
        cancel()
        this.onFinal = onFinal; this.onError = onError; this.toText = toText
        this.onLive = onLive; this.onSegment = onSegment
        done = ""; text = ""; level = 0f; holding = true; listening = true
        if (useMac || !phoneAvailable()) { useMac = true; record() } else listen()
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
                text = join(done, p)
                onLive?.invoke(text)
            }
            override fun onResults(results: Bundle?) {
                val p = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                done = join(done, p); text = done
                onLive?.invoke(done)
                if (p.isNotBlank()) onSegment?.invoke(p)
                if (holding) listen() else finish()
            }
            override fun onError(error: Int) {
                // 没听到话 / 说完停顿太久：还按着就接着听，松手了就交出已经听到的
                val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                when {
                    holding && quiet -> listen()
                    quiet || done.isNotBlank() -> finish()
                    error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail("没有麦克风权限：请在「设置 → 应用 → YOLO ADE → 权限」里打开麦克风")
                    // 手机的识别服务用不了（没装、不支持中文、连不上它的服务器）：改成录音交给电脑转，还按着就接着录
                    else -> {
                        useMac = true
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

    /** 录音（交给电脑转）：AAC 单声道 16kHz，一分钟两百多 KB，传得快 */
    private fun record() {
        val f = File(ctx.cacheDir, "voice-${System.nanoTime()}.m4a")
        val m = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            m.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            m.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            m.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            m.setAudioChannels(1)
            m.setAudioSamplingRate(16000)
            m.setAudioEncodingBitRate(32000)
            m.setMaxDuration(180_000) // 一次最多 3 分钟，跟电脑上一样
            m.setOutputFile(f.absolutePath)
            m.prepare()
            m.start()
        } catch (e: Exception) {
            m.release(); f.delete()
            fail("麦克风打不开，可能别的 App 正在用")
            return
        }
        recorder = m; audio = f; startedAt = System.currentTimeMillis()
        text = "在听…（松手后电脑转成字）"
        meter = scope.launch {
            while (isActive) {
                val a = runCatching { m.maxAmplitude }.getOrDefault(0)
                val db = 20 * kotlin.math.log10(maxOf(a, 1) / 32767f)   // 约 -90（安静）到 0（很响）
                level = ((db + 50f) / 45f).coerceIn(0f, 1f)
                delay(60)
            }
        }
    }

    /** 录音停下：录到的字节；太短（误触）就是 null */
    private fun stopRecording(): ByteArray? {
        meter?.cancel(); meter = null
        val m = recorder ?: return null
        recorder = null
        val ok = runCatching { m.stop() }.isSuccess
        m.release()
        val f = audio; audio = null
        val long = System.currentTimeMillis() - startedAt > 400
        val bytes = if (ok && long) runCatching { f?.readBytes() }.getOrNull() else null
        f?.delete()
        return bytes
    }

    /** 松手：停下，等最后一段结果 */
    fun stop() {
        if (!listening || converting) return
        holding = false
        if (recorder == null) { rec?.stopListening(); return }
        val bytes = stopRecording()
        if (bytes == null || bytes.isEmpty()) { finish(); return }
        val conv = toText ?: run { finish(); return }
        converting = true; level = 0f; text = "在转文字…"
        job = scope.launch {
            try {
                val t = withContext(Dispatchers.IO) { conv(bytes) }
                converting = false
                done = t.trim()
                finish()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                converting = false
                fail(e.message ?: "电脑没转出来，再说一次")
            }
        }
    }

    /** 上滑取消（转文字的路上也能取消） */
    fun cancel() {
        holding = false
        job?.cancel(); job = null
        stopRecording()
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
        stopRecording()
        listening = false; converting = false; level = 0f; text = ""; onFinal = null; onError = null
        cb?.invoke(msg)
    }

    private fun join(a: String, b: String) = when {
        a.isBlank() -> b
        b.isBlank() -> a
        else -> "$a$b"
    }
}
