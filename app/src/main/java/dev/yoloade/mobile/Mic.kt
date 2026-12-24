package dev.yoloade.mobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import java.io.File
import java.nio.ByteBuffer

/**
 * 自己采麦克风、边录边压成 AAC。不用系统的 MediaRecorder：很多手机用硬件直接压缩，读不到音量（波形一动不动），
 * 录着的时候也拿不到已经录好的部分，没法边说边出字。
 */
internal class Mic(private val cache: File) {
    @Volatile var level = 0f; private set
    /** 已经录了多少毫秒 */
    val ms: Long get() = samples * 1000 / RATE

    @Volatile private var samples = 0L
    @Volatile private var on = true
    private var format: MediaFormat? = null
    private val frames = ArrayList<Pair<ByteArray, Long>>()
    private val rec: AudioRecord
    private val enc: MediaCodec
    private val worker: Thread

    init {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        @SuppressLint("MissingPermission")
        rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); error("麦克风打不开") }
        enc = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 32000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, STEP * 2)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        } catch (e: Exception) { rec.release(); throw e }
        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); enc.release(); error("麦克风打不开") }
        worker = Thread({ runCatching { loop() }; runCatching { rec.stop() }; rec.release(); runCatching { enc.stop() }; enc.release() }, "mic").apply { start() }
    }

    private fun loop() {
        val pcm = ShortArray(STEP)
        while (on) {
            val n = rec.read(pcm, 0, STEP)
            if (n <= 0) break
            var sum = 0.0
            for (i in 0 until n) sum += pcm[i].toDouble() * pcm[i]
            level = loudness(kotlin.math.sqrt(sum / n))
            feed(pcm, n); drain(false)
        }
        level = 0f
        val i = enc.dequeueInputBuffer(200_000)
        if (i >= 0) { enc.queueInputBuffer(i, 0, 0, samples * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM); drain(true) }
    }

    private fun feed(pcm: ShortArray, n: Int) {
        val i = enc.dequeueInputBuffer(200_000)
        if (i < 0) return
        val b = enc.getInputBuffer(i) ?: return
        b.clear(); b.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().put(pcm, 0, n)
        enc.queueInputBuffer(i, 0, n * 2, samples * 1_000_000 / RATE, 0)
        samples += n
    }

    private fun drain(end: Boolean) {
        val info = MediaCodec.BufferInfo()
        var idle = 0
        while (true) {
            val o = enc.dequeueOutputBuffer(info, if (end) 20_000 else 0)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> synchronized(frames) { format = enc.outputFormat }
                o >= 0 -> {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val a = ByteArray(info.size)
                        enc.getOutputBuffer(o)?.apply { position(info.offset); get(a) }
                        synchronized(frames) { frames.add(a to info.presentationTimeUs) }
                    }
                    enc.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                !end || ++idle > 25 -> return
            }
        }
    }

    /** 停下来（等最后几帧压完） */
    fun stop() { on = false; worker.join(1500) }

    /** 录到现在的，装成一个 m4a；还没有内容就是 null。会读写文件，别在主线程调 */
    fun pack(): ByteArray? {
        val (fmt, list) = synchronized(frames) { format to frames.toList() }
        if (fmt == null || list.isEmpty()) return null
        val f = File(cache, "voice-${System.nanoTime()}.m4a")
        try {
            val m = MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val t = m.addTrack(fmt); m.start()
                val info = MediaCodec.BufferInfo()
                for ((a, at) in list) { info.set(0, a.size, at, MediaCodec.BUFFER_FLAG_KEY_FRAME); m.writeSampleData(t, ByteBuffer.wrap(a), info) }
                m.stop()
            } finally { m.release() }
            return f.readBytes()
        } finally { f.delete() }
    }

    companion object {
        const val RATE = 16000
        private const val STEP = 1024
        /** 音量 → 波形高度 0~1：平时说话在中间偏上，安静时贴底 */
        fun loudness(rms: Double): Float = ((20 * kotlin.math.log10(maxOf(rms, 1.0) / 32767) + 58) / 42).toFloat().coerceIn(0f, 1f)
    }
}
