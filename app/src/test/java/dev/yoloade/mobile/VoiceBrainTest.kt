package dev.yoloade.mobile

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** 假的录音、假的模型，时间是真的：几种情况一起跑，最长的等 16 秒 */
class VoiceBrainTest {
    private class Phone(var answer: suspend (String) -> JSONObject?) : VoiceDesk, VoiceEar {
        override var draft = ""; override var spoken = false; override var notice = ""; override var hint = ""
        override val askingWho = false
        override fun askWho(to: JSONArray?) {}
        override fun about() = JSONObject()
        var asked = 0; val sent = mutableListOf<String>(); var ringing = false; var stopRing: () -> Unit = {}
        val ends = mutableListOf<Boolean>()
        override suspend fun read(text: String, ctx: JSONObject): JSONObject? { asked++; return answer(ctx.getString("dictated")) }
        /** 边说边改：默认当电脑还是旧版 */
        var fixer: (JSONObject) -> Any? = { null }
        override suspend fun live(x: JSONObject): Any? { delay(100); return fixer(x) }
        override fun ring(ms: Long, stop: () -> Unit) { ringing = true; stopRing = stop }
        override fun unring() { ringing = false }
        override fun send(text: String) { sent.add(text); draft = "" }
        override fun interrupt() {}
        override fun button(id: String): (() -> Unit)? = null
        override fun opener(a: JSONObject): (() -> Unit)? = null
        override fun ended(log: String) {}
        override val viaMac = true; override var settled = true; var gap = 0L
        override fun takeGap() = gap.also { gap = 0 }
        override fun cancel() {}
    }
    private fun ok(clean: String, send: String = "countdown", src: String? = null) = JSONObject().put("clean", clean).put("send", send).put("sendSrc", src ?: JSONObject.NULL)
    private suspend fun run(p: Phone, hands: Boolean = true, body: suspend CoroutineScope.(VoiceBrain) -> Unit) = coroutineScope {
        val job = Job(coroutineContext[Job]); val sc = CoroutineScope(coroutineContext + job)
        body(VoiceBrain(p, sc, p, hands, onDone = { p.ends.add(it) }))
        job.cancelChildren(); job.cancel()
    }

    @Test fun talking() = runBlocking {
        listOf<suspend () -> Unit>(
            { // 一直听着：停下来就整理，转一圈自己发，接着听下一句
                val p = Phone { ok("先放进缓存里。") }
                run(p) { b -> b.onLive("先放进缓村里"); delay(1500); assertEquals("先放进缓存里。", p.draft); assertEquals(true, p.ringing); assertEquals(0, p.sent.size)
                    delay(2500); assertEquals(listOf("先放进缓存里。"), p.sent); assertEquals(listOf(true), p.ends) }
            },
            { // 转圈时又接着说：这圈作废，等说完再发，只发一次
                val p = Phone { ok(it) }
                run(p) { b -> b.onLive("看一下昨天的留存"); delay(1500); assertEquals(true, p.ringing); b.onLive("看一下昨天的留存和收入"); assertEquals(false, p.ringing)
                    delay(1500); assertEquals(0, p.sent.size); delay(2500); assertEquals(listOf("看一下昨天的留存和收入"), p.sent) }
            },
            { // 模型一直报错：不自动发，说一声；再说「发了」就发，不带「发了」
                val p = Phone { null }
                run(p) { b -> b.onLive("先办法群里边"); delay(6000); assertEquals(0, p.sent.size); assertEquals(true, p.notice.contains("先不发")); assertEquals(0, p.ends.size)
                    p.gap = 1500; b.onLive("先办法群里边发了"); delay(800); assertEquals(listOf("先办法群里边"), p.sent) }
            },
            { // 模型卡死：等 15 秒也不发原字
                val p = Phone { awaitCancellation() }
                run(p, hands = false) { b -> b.onLive("先办法群里边"); b.onFinal("先办法群里边", false); delay(8000); assertEquals(0, p.sent.size); delay(7600); assertEquals(0, p.sent.size)
                    assertEquals("先办法群里边", p.draft); assertEquals(true, p.notice.contains("先不发")); assertEquals(1, p.ends.size) }
            },
            { // 按住说、松手：判断好就发（老用法不变）
                val p = Phone { ok("看一下昨天的留存。") }
                run(p, hands = false) { b -> b.onFinal("看一下昨天的留存", false); delay(1500); assertEquals(0, p.sent.size); delay(1700); assertEquals(listOf("看一下昨天的留存。"), p.sent) }
            },
            { // 说了先别发：留着，继续听
                val p = Phone { ok("看一下昨天的留存", "hold") }
                run(p) { b -> b.onLive("看一下昨天的留存先别发"); delay(5000); assertEquals(0, p.sent.size); assertEquals("看一下昨天的留存", p.draft); assertEquals(0, p.ends.size) }
            },
            { // 边说边改：还在说的时候字就改对了，不用等停下来
                val p = Phone { awaitCancellation() }
                p.fixer = { JSONObject().put("text", it.getString("text").replace("缓村", "缓存")) }
                run(p) { b -> b.onLive("先放进缓村里"); delay(300); assertEquals("先放进缓存里", p.draft)
                    b.onLive("先放进缓村里再清一次"); delay(300); assertEquals("先放进缓存里再清一次", p.draft) }
            },
            { // 说「都擦掉」：马上清空，不等停下来判断，也不发
                val p = Phone { awaitCancellation() }
                p.fixer = { if (it.getString("text").endsWith("都擦掉")) "clear" else JSONObject().put("text", it.getString("text")) }
                run(p) { b -> b.onLive("改一下登录页"); delay(300); b.onLive("改一下登录页都擦掉"); delay(400); assertEquals("", p.draft); assertEquals(0, p.sent.size)
                    b.onLive("改一下登录页都擦掉看看首页"); delay(300); assertEquals("看看首页", p.draft) }
            },
            { // 点了倒计时：不发，字留着，接着听
                val p = Phone { ok(it) }
                run(p) { b -> b.onLive("看一下昨天的留存"); delay(1500); p.stopRing(); delay(3500); assertEquals(0, p.sent.size); assertEquals("看一下昨天的留存", p.draft); assertEquals(listOf(true), p.ends) }
            },
            { // 自己动手改字：停下，不覆盖你改的
                val p = Phone { ok(it) }
                run(p) { b -> b.onLive("看一下昨天的留存"); delay(1000); p.draft = "看一下前天的留存"; b.onLive("看一下昨天的留存和"); delay(4000); assertEquals("看一下前天的留存", p.draft); assertEquals(0, p.sent.size); assertEquals(listOf(false), p.ends) }
            },
            { // 自己点了发送：接着听下一句，不会再发一遍
                val p = Phone { ok(it) }
                run(p) { b -> b.onLive("看一下昨天的留存"); delay(1000); p.draft = ""; delay(4000); assertEquals(0, p.sent.size); assertEquals("", p.draft); assertEquals(listOf(true), p.ends) }
            },
            { // 还在出声、字没转完：不急着判断
                val p = Phone { ok(it) }; p.settled = false
                run(p) { b -> b.onLive("看一下昨天的"); delay(1500); assertEquals(0, p.asked); p.settled = true; delay(400); assertEquals(1, p.asked) }
            },
            { // 正文里的「已经发了」不是口令
                val p = Phone { ok(it) }
                run(p) { b -> b.onLive("昨天那版已经发了"); delay(600); assertEquals(0, p.sent.size) }
            }
        ).map { async { it() } }.awaitAll(); Unit
    }
}
