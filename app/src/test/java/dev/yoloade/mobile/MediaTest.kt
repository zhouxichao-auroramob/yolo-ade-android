package dev.yoloade.mobile

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.Base64

class MediaTest {
    @Test fun findsPicturesAndVideosInAReply() {
        val t = "录好了：/tmp/a/录屏.mp4，截图在 `~/x/b.png`，还有 [成片](<out dir/c.mov>) 和 [图](file:///tmp/%E5%9B%BE.jpg#1)。\n看 https://e.com/v.mp4\n```\nffmpeg -i /tmp/no.mp4\n```\n再说一遍 /tmp/a/录屏.mp4"
        assertEquals(listOf("/tmp/a/录屏.mp4", "~/x/b.png", "out dir/c.mov", "/tmp/图.jpg"), mentionedMedia(t))
        assertEquals(listOf("/u/v.mp4"), attachedVideos("[图1：/u/a.png] 看 [视频1：/u/v.mp4]"))
        assertTrue(LocalFiles.isLocal("docs/a.pdf") && LocalFiles.isLocal("/tmp/a.mp4") && LocalFiles.isLocal("/tmp/a.md"))
        assertFalse(LocalFiles.isLocal("https://e.com/a/b.mp4") || LocalFiles.isLocal("a.mp4 文件") || LocalFiles.isLocal("/usr/bin/bash"))
    }

    private val data = ByteArray(1050) { (it * 7).toByte() }
    private fun reply(at: Long) = JSONObject().put("size", data.size).put("tag", "t").put("ext", "mp4")
        .put("data", Base64.getEncoder().encodeToString(data.copyOfRange(at.toInt(), minOf(at.toInt() + 100, data.size))))
    private fun dir() = File(System.getProperty("java.io.tmpdir"), "ade-media-" + System.nanoTime())

    /** 播放器先要末尾（时长写在那里）：先取末尾那段，不用等前面都下完；断一次接着取；第二次打开不用再下 */
    @Test fun playerGetsTheTailFirstAndTheFileArrivesWhole() = runBlocking {
        val d = dir(); val asked = java.util.Collections.synchronizedList(mutableListOf<Long>()); var waits = 2; var broken = false
        val f = RemoteFile(d) { at ->
            asked += at
            if (waits-- > 0) JSONObject().put("wait", true)
            else { if (at == 300L && !broken) { broken = true; throw IOException("断了") }; delay(15); reply(at) }
        }
        f.open()
        val job = launch(Dispatchers.IO) { f.fetchAll() }
        val tail = withContext(Dispatchers.IO) { val b = ByteArray(80); val n = f.readAt(1000, b, 0, 80); b.copyOf(n) }
        assertArrayEquals(data.copyOfRange(1000, 1050), tail)
        assertTrue("末尾那段要插队：$asked", asked.indexOf(1000L) in 0 until asked.size && asked.size < 9)
        job.join()
        assertArrayEquals(data, f.file.readBytes())
        assertEquals(-1, f.readAt(1050, ByteArray(4), 0, 4))
        f.close()
        asked.clear()
        val g = RemoteFile(d) { asked += it; reply(it) }
        g.open(); g.fetchAll(); g.close()
        assertEquals(listOf(0L), asked.toList())
        d.deleteRecursively(); Unit
    }

    /** 关掉播放器：等着数据的线程马上放开 */
    @Test fun closingFreesAWaitingReader() = runBlocking {
        val d = dir(); val f = RemoteFile(d) { reply(it) }
        f.open()
        val r = async(Dispatchers.IO) { f.readAt(900, ByteArray(4), 0, 4) }
        delay(80); f.close()
        assertEquals(-1, withTimeout(2000) { r.await() })
        d.deleteRecursively(); Unit
    }
}
