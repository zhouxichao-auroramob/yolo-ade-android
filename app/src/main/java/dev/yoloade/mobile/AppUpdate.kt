package dev.yoloade.mobile

import androidx.compose.ui.text.style.TextOverflow
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AppRelease(val version: String, val code: Int, val url: String, val sha256: String, val size: Long, val notes: List<String>, val mirror: String = "", val skipped: List<Pair<String, List<String>>> = emptyList())

private fun lines(o: JSONObject) = o.optJSONArray("notes")?.let { n -> (0 until n.length()).map { n.optString(it) } }.orEmpty()

/** 版本说明里安卓那一份；比现在装的新才返回 */
internal fun newerRelease(android: JSONObject?, current: Int): AppRelease? {
    val a = android ?: return null
    val r = AppRelease(
        a.optString("version"), a.optInt("code"), a.optString("url"), a.optString("sha256").lowercase(), a.optLong("size"),
        lines(a), a.optString("mirror"),
        // 隔了几版没更新：中间那几版改了什么也列出来
        a.optJSONArray("history")?.let { h -> (0 until h.length()).mapNotNull { h.optJSONObject(it) } }.orEmpty()
            .filter { it.optInt("code") > current }.map { it.optString("v") to lines(it) }
    )
    return r.takeIf { it.code > current && it.url.startsWith("https://") && it.sha256.length == 64 }
}

/**
 * App 自己的新版：打开时和之后每 6 小时看一次，有新的就在首页提示，点了下载、核对、交给系统安装。
 * 直连下不动就让已配对的电脑代下。装不装得上由系统把关：签名和现在这个不一样的包，系统不让装
 */
internal class AppUpdate(private val ctx: Context, private val ask: suspend (JSONObject, Int) -> JSONObject?) {
    var release by mutableStateOf<AppRelease?>(null)
    /** null = 没在下 */
    var progress by mutableStateOf<Float?>(null)
    var error by mutableStateOf("")
    private val prefs = ctx.getSharedPreferences("ade_update", Context.MODE_PRIVATE)
    var hidden by mutableIntStateOf(prefs.getInt("hidden", 0))

    fun hide() { release?.let { hidden = it.code; prefs.edit().putInt("hidden", it.code).apply() } }

    /** 看有没有新版。两边都没连上返回 false */
    suspend fun check(): Boolean {
        val direct = withContext(Dispatchers.IO) {
            FEEDS.firstNotNullOfOrNull { u -> runCatching { JSONObject(JSONObject(text(u)).getString("payload")).optJSONObject("android") }.getOrNull() }
        }
        val a = direct ?: runCatching { ask(JSONObject().put("action", "update_info"), 15_000)?.optJSONObject("android") }.getOrNull() ?: return false
        release = newerRelease(a, BuildConfig.VERSION_CODE)
        return true
    }

    suspend fun install() {
        val r = release ?: return
        if (progress != null) return
        progress = 0f; error = ""
        try {
            val dir = File(ctx.cacheDir, "update").apply { mkdirs() }
            val apk = File(dir, "YOLO-ADE-${r.code}.apk")
            if (!good(apk, r)) {
                dir.listFiles()?.forEach { it.delete() }
                val part = File(dir, "part")
                // 先官网，再 GitHub，都不行就让电脑代下
                val got = listOf(r.url, r.mirror).filter { it.startsWith("https://") }.any { u -> runCatching { direct(u, r, part) }.isSuccess && good(part, r) }
                if (!got) viaMac(r, part)
                if (!good(part, r)) throw IOException("下载的文件不完整，再试一次")
                part.renameTo(apk)
            }
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "没下载下来"
        } finally {
            progress = null
        }
    }

    private suspend fun good(f: File, r: AppRelease) = withContext(Dispatchers.IO) { f.isFile && sha256(f) == r.sha256 }

    private fun open(u: String) = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 8000; readTimeout = 15_000 }
    private fun text(u: String): String = open(u).run { try { if (responseCode != 200) throw IOException("$responseCode"); inputStream.bufferedReader().use { it.readText() } } finally { disconnect() } }

    private suspend fun direct(url: String, r: AppRelease, to: File) = withContext(Dispatchers.IO) {
        val c = open(url)
        try {
            if (c.responseCode != 200) throw IOException("${c.responseCode}")
            c.inputStream.use { i ->
                to.outputStream().use { o ->
                    val buf = ByteArray(1 shl 16); var got = 0L
                    val began = System.currentTimeMillis()
                    while (true) {
                        val n = i.read(buf); if (n < 0) break
                        o.write(buf, 0, n); got += n
                        progress = (got.toFloat() / r.size.coerceAtLeast(1)).coerceAtMost(1f)
                        // 太慢（20 秒了平均还不到 30KB/s）：换电脑代下
                        val sec = (System.currentTimeMillis() - began) / 1000
                        if (sec > 20 && got / sec < 30_000) throw IOException("太慢")
                    }
                }
            }
        } finally { c.disconnect() }
    }

    private suspend fun viaMac(r: AppRelease, to: File) {
        progress = 0f
        withContext(Dispatchers.IO) {
            to.outputStream().use { o ->
                var got = 0L; var waited = 0
                while (got < r.size) {
                    val x = ask(JSONObject().put("action", "update_part").put("offset", got), 60_000) ?: throw IOException("没连上下载地址，电脑也不在线")
                    if (x.optBoolean("wait")) { if (++waited > 150) throw IOException("电脑也没下载下来，过会儿再试"); delay(2000); continue }
                    val b = android.util.Base64.decode(x.optString("data"), android.util.Base64.DEFAULT)
                    if (b.isEmpty()) break
                    o.write(b); got += b.size
                    progress = (got.toFloat() / r.size).coerceAtMost(1f)
                }
            }
        }
    }

    companion object {
        private val FEEDS = listOf(
            "https://zhouxichao-auroramob.github.io/yolo-ade/latest.json",
            "https://github.com/zhouxichao-auroramob/yolo-ade/releases/latest/download/latest.json"
        )
        internal fun sha256(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** 一条说明「标题：说明」拆开；「修复：…」整句当标题 */
internal fun splitNote(n: String): Pair<String, String> =
    if (n.startsWith("修复：") || '：' !in n) n to "" else n.substringBefore('：') to n.substringAfter('：')

/** 平时只列前 3 个标题，点开看全部和说明 */
@Composable
private fun ReleaseNotes(notes: List<String>, open: Boolean) {
    val list = notes.map(::splitNote)
    (if (open) list else list.take(3)).forEach { (t, d) ->
        Text("· $t", Modifier.padding(top = if (open) 6.dp else 2.dp), fontSize = 12.5.sp, lineHeight = 18.sp, color = AdeText, maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis)
        if (open && d.isNotEmpty()) Text(d, Modifier.padding(start = 9.dp), fontSize = 12.sp, lineHeight = 17.sp, color = AdeDim)
    }
    if (!open) Text(if (list.size > 3) "还有 ${list.size - 3} 条，点开看" else "点开看说明", Modifier.padding(top = 3.dp), fontSize = 12.sp, color = AdeDim)
}

@Composable
internal fun UpdateBanner(u: AppUpdate, onInstall: () -> Unit) {
    val r = u.release ?: return
    var open by remember(r.code) { mutableStateOf(false) }
    if (u.hidden == r.code && u.progress == null && u.error.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(AdeBlue.copy(alpha = 0.13f)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable(enabled = r.notes.isNotEmpty()) { open = !open }) {
                Text("有新版 ${r.version}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AdeText)
                val sub = u.error.ifEmpty { if (u.progress != null) "正在下载 ${(u.progress!! * 100).toInt()}%" else "" }
                if (sub.isEmpty()) {
                    ReleaseNotes(r.notes, open)
                    if (open) r.skipped.forEach { (v, notes) ->
                        Text(v, Modifier.padding(top = 10.dp), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = AdeText)
                        ReleaseNotes(notes, true)
                    }
                } else Text(sub, fontSize = 12.sp, lineHeight = 17.sp, color = if (u.error.isEmpty()) AdeDim else AdeAmber, maxLines = 3)
            }
            if (u.progress == null) {
                Text(if (u.error.isEmpty()) "更新" else "再试", Modifier.padding(start = 10.dp).clip(RoundedCornerShape(16.dp)).background(AdeBlue).clickable(onClick = onInstall).padding(horizontal = 14.dp, vertical = 7.dp), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AdeOnBlue)
                Text("✕", Modifier.clickable { u.error = ""; u.hide() }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp), fontSize = 13.sp, color = AdeDim)
            }
        }
        u.progress?.let { p -> LinearProgressIndicator({ p }, Modifier.fillMaxWidth().padding(top = 8.dp)) }
    }
}
