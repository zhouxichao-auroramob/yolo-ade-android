package dev.yoloade.mobile

import android.media.MediaDataSource
import android.media.MediaPlayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** 电脑说这个视频在：bitmap 是封面，没有封面（webm 之类）为 null。整个返回 null 就是要不到 */
class Poster(val bitmap: ImageBitmap?)
typealias PosterLoader = suspend (String) -> Poster?

/** 对话里的一个视频：封面上一个播放按钮，点了就放。only 为真时（回复里提到的）电脑确认文件在才显示 */
@Composable
internal fun ChatVideo(path: String, mine: Boolean, only: Boolean, load: PosterLoader?, onOpen: (String) -> Unit) {
    val got by produceState<Poster?>(null, path, load) { value = load?.invoke(path) }
    if (only && got == null) return
    val shape = RoundedCornerShape(10.dp)
    Surface(
        color = if (mine) AdeWash else AdeCard, shape = shape, border = BorderStroke(1.dp, AdeBorder),
        modifier = Modifier.padding(vertical = 2.dp).clip(shape).clickable { onOpen(path) }
    ) {
        Box(Modifier.width(220.dp).height(if (got?.bitmap != null) 150.dp else 72.dp), contentAlignment = Alignment.Center) {
            got?.bitmap?.let { Image(it, "视频封面", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            Box(Modifier.size(42.dp).clip(CircleShape).background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, "播放", tint = Color.White, modifier = Modifier.size(26.dp))
            }
            Text(
                path.substringAfterLast('/'), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (got?.bitmap != null) Color.White else AdeDim,
                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .background(if (got?.bitmap != null) Color(0x66000000) else Color.Transparent).padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

/**
 * 电脑上的一个文件，按段取到手机缓存里。播放器要哪段先取哪段，其余的顺着往后取，所以不用等整个下完就能放。
 * ask(offset) 向电脑要一段：{wait} 是电脑还在转小；否则 {data,size,tag,ext}
 */
internal class RemoteFile(private val dir: File, private val ask: suspend (Long) -> JSONObject) : MediaDataSource() {
    private val lock = Object()
    private var have = BooleanArray(0)
    private var raf: RandomAccessFile? = null
    private var tag = ""
    private var chunk = 1L
    private var total = -1L
    private var want = -1
    private var closed = false
    private var failed = ""

    lateinit var file: File
        private set

    /** 问到大小、拿到第一段；onWait：电脑还在转 */
    suspend fun open(onWait: () -> Unit = {}) {
        var r = part(0)
        while (r.optBoolean("wait")) { onWait(); delay(700); r = part(0) }
        val first = bytes(r)
        tag = r.getString("tag"); total = r.getLong("size"); chunk = first.size.toLong().coerceAtLeast(1)
        dir.mkdirs()
        // 只留最近看过的几个
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(6)?.forEach { it.delete() }
        file = File(dir, "$tag.${r.optString("ext").filter { it.isLetterOrDigit() }.ifEmpty { "bin" }}")
        have = BooleanArray(((total + chunk - 1) / chunk).toInt())
        val done = file.length() == total && File(dir, "$tag.ok").isFile
        if (!done) File(dir, "$tag.ok").delete()
        raf = RandomAccessFile(file, "rw")
        if (done) have.fill(true) else { put(0, first) }
        file.setLastModified(System.currentTimeMillis())
    }

    /** 把剩下的都取回来；progress 0..1 */
    suspend fun fetchAll(progress: (Float) -> Unit = {}) {
        try {
            while (true) {
                val i = synchronized(lock) {
                    if (closed) return
                    want.takeIf { it in have.indices && !have[it] } ?: have.indexOfFirst { !it }.also { want = -1 }
                }
                if (i < 0) break
                val r = part(i * chunk)
                if (r.optString("tag") != tag) throw IOException("电脑上的文件变了，关掉再点一次")
                put(i, bytes(r))
                progress(synchronized(lock) { have.count { it } } / have.size.toFloat())
            }
            File(dir, "$tag.ok").createNewFile()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            synchronized(lock) { failed = e.message ?: "连接中断"; lock.notifyAll() }
            throw e
        }
    }

    private suspend fun part(at: Long): JSONObject {
        var tries = 0
        while (true) {
            try { return ask(at) } catch (e: CancellationException) { throw e } catch (e: IOException) {
                // 网断一下接着取；电脑明确说不行的不重试
                if (e is Rejected || ++tries > 4) throw e
                delay(600L * tries)
            }
        }
    }

    private fun bytes(r: JSONObject): ByteArray = java.util.Base64.getDecoder().decode(r.optString("data"))

    private fun put(i: Int, b: ByteArray) = synchronized(lock) {
        val f = raf ?: return@synchronized
        f.seek(i * chunk); f.write(b); have[i] = true
        lock.notifyAll()
    }

    override fun getSize() = total

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int = synchronized(lock) {
        if (position >= total) return@synchronized -1
        val i = (position / chunk).toInt()
        while (!have[i]) {
            if (closed) return@synchronized -1
            if (failed.isNotEmpty()) throw IOException(failed)
            want = i
            lock.wait(1000)
        }
        val f = raf ?: return@synchronized -1
        val n = minOf(size.toLong(), (i + 1) * chunk - position, total - position).toInt()
        f.seek(position); f.readFully(buffer, offset, n)
        n
    }

    override fun close() = synchronized(lock) { closed = true; runCatching { raf?.close() }; raf = null; lock.notifyAll() }
}

private fun clock(ms: Int) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

/** 点开的视频：铺满屏幕，边取边放。点画面暂停 / 继续，拖进度条跳 */
@Composable
internal fun VideoViewer(path: String, dir: File, ask: suspend (Long) -> JSONObject, openOutside: (File) -> Unit, onClose: () -> Unit) {
    var note by remember { mutableStateOf("正在从电脑取…") }
    var bad by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var ratio by remember { mutableStateOf(16f / 9f) }
    var pos by remember { mutableStateOf(0) }
    var len by remember { mutableStateOf(0) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var got by remember { mutableStateOf(0f) }
    var surface by remember { mutableStateOf<android.view.Surface?>(null) }
    val source = remember(path) { RemoteFile(dir, ask) }
    val player = remember(path) { MediaPlayer() }

    DisposableEffect(path) { onDispose { source.close(); runCatching { player.release() } } }
    LaunchedEffect(path) {
        try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { source.open { note = "电脑正在把视频转小，马上就好…" } }
            note = "正在打开…"
            player.setOnPreparedListener { len = it.duration; ready = true; note = ""; it.start(); playing = true }
            player.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0) ratio = w / h.toFloat() }
            player.setOnCompletionListener { playing = false; pos = len }
            player.setOnErrorListener { _, _, _ -> bad = true; ready = false; note = "这个视频在这里放不了"; true }
            player.setDataSource(source)
            player.prepareAsync()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { source.fetchAll { got = it } }
            got = 1f
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!ready) { bad = true; note = e.message ?: "没取到" }
        }
    }
    LaunchedEffect(surface, player) { runCatching { player.setSurface(surface) } }
    LaunchedEffect(ready) { while (ready) { if (drag == null) runCatching { pos = player.currentPosition; playing = player.isPlaying }; delay(250) } }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { ctx ->
                    android.view.TextureView(ctx).apply {
                        keepScreenOn = true
                        surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(t: android.graphics.SurfaceTexture, w: Int, h: Int) { surface = android.view.Surface(t) }
                            override fun onSurfaceTextureSizeChanged(t: android.graphics.SurfaceTexture, w: Int, h: Int) = Unit
                            override fun onSurfaceTextureDestroyed(t: android.graphics.SurfaceTexture): Boolean { surface = null; return true }
                            override fun onSurfaceTextureUpdated(t: android.graphics.SurfaceTexture) = Unit
                        }
                    }
                },
                modifier = Modifier.aspectRatio(ratio).clickable(enabled = ready) {
                    runCatching { if (player.isPlaying) player.pause() else player.start(); playing = player.isPlaying }
                }
            )
            if (ready && !playing) Icon(Icons.Default.PlayArrow, "继续放", tint = Color.White, modifier = Modifier.size(64.dp).clip(CircleShape).background(Color(0x66000000)).padding(10.dp))
            if (!ready) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(24.dp)) {
                if (!bad) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                Text(note, color = Color.White, fontSize = 14.sp)
                if (bad && got >= 1f) Text("用别的应用打开", color = AdeBlue, fontSize = 14.sp, modifier = Modifier.clickable { openOutside(source.file) }.padding(8.dp))
            }
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(path.substringAfterLast('/'), color = Color(0xCCFFFFFF), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                IconButton(onClose) { Icon(Icons.Default.Close, "关闭", tint = Color.White) }
            }
            if (ready) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(clock(drag?.let { (it * len).toInt() } ?: pos), color = Color.White, fontSize = 12.sp)
                Slider(
                    value = drag ?: if (len > 0) (pos / len.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { drag = it },
                    onValueChangeFinished = { drag?.let { runCatching { player.seekTo((it * len).toLong(), MediaPlayer.SEEK_CLOSEST) }; pos = (it * len).toInt() }; drag = null },
                    modifier = Modifier.weight(1f)
                )
                Text(clock(len), color = Color.White, fontSize = 12.sp)
            }
        }
    }
}
