package dev.yoloade.mobile

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

data class Project(
    val id: String,
    val name: String,
    val addedAt: Long = 0L,
    val pathDisplay: String = "",
    val status: String = "",
    /** 置顶的时间（毫秒），0 是没置顶 */
    val pinned: Long = 0L,
    /** 在电脑左栏里排第几（你排的顺序） */
    val order: Int = Int.MAX_VALUE,
    /** 电脑左栏里这个项目上面有条分割线：线上的字（可以没字），null 是没有线 */
    val divider: String? = null
)

data class JobCmd(val cmd: String, val secs: Long, val pid: Long = 0, val service: Boolean = false, val who: String = "")

data class Task(
    val id: String,
    val project: String,
    val parent: String,
    val role: String,
    val title: String,
    val status: String,
    val attention: String,
    val tags: List<String>,
    val model: String,
    val lastAt: Long,
    val jobs: Int,
    val createdAt: Long = 0L,
    val effort: String = "",
    val terminal: Boolean = false,
    val cli: String = "",
    val jobCmds: List<JobCmd> = emptyList(),
    val reportKind: String = "",
    /** 置顶的时间（毫秒），0 是没置顶 */
    val pinned: Long = 0L,
    /** CLI 自己开的子代理 */
    val subs: List<SubAgent> = emptyList(),
    /** 状态的具体说法（接待：正在处理谁的消息 / 在等消息），没有就按状态写 */
    val note: String = "",
    /** 现在在做什么 / 做完了是什么结果，电脑上的小模型写的一句 */
    val doing: String = ""
)

data class Line(val role: String, val text: String, val at: Long, val ran: List<LiveStep> = emptyList(), val voice: Boolean = false, val raw: String = "", val ade: List<AdeBlock> = emptyList(), val from: String = "")

private fun lineOf(o: JSONObject) = Line(o.string("role"), o.string("text"), o.optLong("at", 0L), o.optJSONArray("ran")?.items(::stepOf).orEmpty(), o.optBoolean("voice"), o.string("raw"), adeBlocksOf(o.optJSONArray("ade")), o.string("from"))

data class ContextUsage(val used: Long, val window: Long) {
    val percent: Int get() = if (window <= 0L) 0 else ((used * 100L + window / 2L) / window).toInt().coerceIn(0, 100)
}

data class ActivityInfo(val doing: String, val said: String, val recent: List<String>)

data class AskOption(val label: String, val description: String)

data class AskQuestion(
    val question: String,
    val header: String,
    val multi: Boolean,
    val options: List<AskOption>
)

data class AskingPrompt(
    val targetId: String,
    val fromRole: String,
    val tool: String,
    val questions: List<AskQuestion>
)

data class TermMenuOption(val key: String, val rawLabel: String, val shownLabel: String)

/** 要输密码、验证码的命令。state：ask 还没跑 / running 在跑 / again 又来问了 */
data class SecretAsk(val id: String, val from: String, val why: String, val cmd: String, val state: String, val prompt: String, val hidden: Boolean)

data class TermMenuPrompt(
    val targetId: String,
    val fromRole: String,
    val question: String,
    val title: String,
    val detail: List<String>,
    val options: List<TermMenuOption>,
    val screen: String
)

data class SlashCommand(val name: String, val desc: String)

/** works：Mac 检测时这个型号试过一句，回不上来是 false（套餐里没有、下线了）；没试过为 null */
data class ModelVariant(val id: String, val name: String, val efforts: List<String>, val works: Boolean? = null, val fail: String = "")

/** 这台电脑上装了、但检测没过的工具（选模型时收起来，点开看原因） */
data class BadModel(val name: String, val fail: String)

data class ModelInfo(
    val cli: String,
    val name: String,
    val defaultVariant: String,
    val defaultEffort: String,
    val variants: List<ModelVariant>
)

data class ModelSpec(val cli: String, val model: String = "", val effort: String = "")

data class UsageWindow(val label: String, val used: Double, val resetsAt: Long)

data class AccountUsage(
    val cli: String,
    val plan: String,
    val windows: List<UsageWindow>,
    val note: String,
    val at: Long
) {
    /** 顶上那个小表显示的：每周的额度（有好几个每周的取最高）；没有每周的才看别的。跟电脑上一样 */
    val peakPercent: Int get() = (windows.filter { it.label.contains("周") || it.label.contains("week", true) }.ifEmpty { windows })
        .maxOfOrNull { it.used }?.let { kotlin.math.round(it).toInt() } ?: 0
}

/** 远程机器上的一个 CLI：检测能不能用、为什么，有哪些型号 */
data class HostModel(val cli: String, val name: String, val works: Boolean?, val fail: String, val variants: List<ModelVariant>)

data class HostInfo(val id: String, val name: String, val target: String = "", val models: List<HostModel> = emptyList())

/** 一步。done：几点做完；0 = 还没结果（在跑）；-1 = 电脑上的 ADE 旧，没说 */
data class LiveStep(val text: String, val at: Long, val cmd: String = "", val done: Long = -1L, val out: String = "", val failed: Boolean = false, val id: String = "", val files: List<Edited> = emptyList(), val sum: String = "")

/** 这一步改了的文件：加了几行、删了几行 */
data class Edited(val path: String, val add: Int, val del: Int)

private fun stepOf(o: JSONObject) = LiveStep(o.string("text"), o.optLong("at", 0L), o.string("cmd"), if (o.has("done")) o.optLong("done", 0L) else -1L, o.string("out"), o.optBoolean("failed"), o.string("id"),
    o.optJSONArray("files")?.let { a -> List(a.length()) { i -> a.getJSONObject(i).let { Edited(it.string("path"), it.optInt("add"), it.optInt("del")) } } }.orEmpty(), o.string("sum"))

/** 哪几步正在做：同时发了几步时，先发的可能还在跑，不能拿最后一步当正在做的 */
internal fun runningSteps(steps: List<LiveStep>): List<LiveStep> =
    if (steps.any { it.done >= 0L }) steps.filter { it.done == 0L } else steps.takeLast(1)

data class LiveProgress(
    val status: String,
    val steps: List<LiveStep>,
    val started: Long,
    val ended: Long,
    val count: Int,
    val interrupted: Boolean,
    val problem: String,
    val problemKind: String
)

data class ModelSwap(val from: String, val to: String, val auto: Boolean)

data class Detail(
    val messages: List<Line>,
    val menu: Boolean,
    val context: ContextUsage? = null,
    /** Claude Code 自己换了型号还没换回来：auto 是这轮停下来电脑会自动换回 */
    val swap: ModelSwap? = null,
    val activity: ActivityInfo? = null,
    val perm: String = "",
    /** Claude 的 Ultracode 开着没；别家、电脑版本旧时是空 */
    val ultra: Boolean? = null,
    /** 转翻译：我说的转英文 / 它说的转中文；电脑版本旧、不支持时是空 */
    val translate: Pair<Boolean, Boolean>? = null,
    val more: Boolean = false,
    val asking: AskingPrompt? = null,
    val termMenu: TermMenuPrompt? = null,
    val secrets: List<SecretAsk> = emptyList(),
    /** 它的接待里等你同意的几步 */
    val approvals: List<RcApproval> = emptyList(),
    val slash: List<SlashCommand> = emptyList(),
    val live: LiveProgress? = null,
    val kidSpec: ModelSpec? = null,
    val reviewSpec: ModelSpec? = null,
    val reviewOff: Boolean = true,
    val compactAt: Int? = null,
    val terminalScreen: String = "",
    /** 你的话还没送到（终端起来又关了，电脑在重试）：对齐 Mac 的「还没送到 · 取回」 */
    val stuck: StuckSend? = null,
    /** 它在干活时发的、还排着没收到的：能撤回 */
    val queued: List<QueuedSend> = emptyList(),
    /** 电脑猜的下一句（一轮做完才有） */
    val suggest: String = "",
    /** 同一件事提了几次还没说清：电脑告诉的专业叫法 */
    val nudge: Nudge? = null
) {
    val lastAt get() = messages.lastOrNull()?.at ?: 0L
}

/** sent 是真正送进去的那句（开了翻译时是英文），text 是你写的 */
data class QueuedSend(val text: String, val sent: String)

/** hung：收下话没动静，电脑已经重开再送（why 是整句说明） */
data class StuckSend(val text: String, val tries: Int, val why: String, val hung: Boolean = false)

data class ProjectSummary(
    val dot: String,
    val attentionCount: Int,
    val runningCount: Int,
    val idleCount: Int,
    val taskCount: Int,
    val createdAt: Long,
    val latestAt: Long
)

data class Overview(
    val projects: List<Project>,
    val tasks: List<Task>,
    val quickPrompts: List<String> = emptyList(),
    val models: List<ModelInfo> = emptyList(),
    val usage: List<AccountUsage> = emptyList(),
    val hosts: List<HostInfo> = emptyList(),
    val badModels: List<BadModel> = emptyList()
) {
    // 性能：列表每次重组都会反复问「谁的子任务」「显示什么状态」，以前每问一次就把全部任务扫一遍（O(n²)）。
    // Overview 不会变（每次推来都是新的一份），算过的记下来
    private val kidsOf by lazy { tasks.groupBy { it.parent } }
    private val byId by lazy { tasks.associateBy { it.id } }
    private val descMemo = java.util.concurrent.ConcurrentHashMap<String, List<Task>>()
    private val shownMemo = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val latestMemo = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val summaryMemo = java.util.concurrent.ConcurrentHashMap<String, ProjectSummary>()

    fun children(id: String): List<Task> = kidsOf[id].orEmpty()

    fun descendants(id: String): List<Task> = descMemo.getOrPut(id) {
        val direct = children(id)
        direct + direct.flatMap { children(it.id) }
    }

    fun working(task: Task) = task.status == "busy"

    fun shownStatus(task: Task): String = shownMemo.getOrPut(task.id) { shownStatusOf(task) }

    private fun shownStatusOf(task: Task): String {
        if (task.attention.isNotEmpty()) return "attn"
        if (!working(task) && task.jobs > 0) return "bgrun"
        if (task.parent.isEmpty() && descendants(task.id).any { it.attention.isNotEmpty() }) return "attn"
        if (task.status == "idle" && children(task.id).any { it.note.isEmpty() && (working(it) || it.jobs > 0) }) return "wait"
        if (task.parent.isNotEmpty() && !working(task)) {
            return when {
                task.reportKind == "ask" -> "asking"
                task.reportKind.isNotEmpty() -> "handed"
                task.status == "idle" -> "stopped"
                else -> task.status
            }
        }
        // 「等你回复」只算 24 小时：一天都没回就当没在跑（跟电脑上一样）
        if (task.status == "idle" && task.lastAt > 0 && System.currentTimeMillis() - task.lastAt > 24 * 3_600_000L) return "ended"
        return task.status
    }

    fun latestAt(task: Task): Long = latestMemo.getOrPut(task.id) {
        maxOf(task.lastAt, descendants(task.id).maxOfOrNull { it.lastAt } ?: 0L)
    }

    fun pending(task: Task): String = task.attention.ifEmpty {
        descendants(task.id).firstOrNull { it.attention.isNotEmpty() }?.let {
            listOf(it.role.ifBlank { it.model }, it.attention)
                .filter { text -> text.isNotBlank() }
                .joinToString(" · ")
        }.orEmpty()
    }

    fun attentionItems(task: Task): List<Task> = tasks.filter {
        it.attention.isNotEmpty() && (
            it.id == task.id ||
                it.parent == task.id ||
                byId[it.parent]?.parent == task.id
            )
    }

    val roots by lazy {
        val ids = tasks.mapTo(hashSetOf()) { it.id }
        // 置顶的在最前面（新置顶的在前），其余按最近有动静的
        tasks.filter { it.parent !in ids }.sortedWith(
            compareByDescending<Task> { it.pinned }
                .thenByDescending { latestAt(it) }
                .thenByDescending { it.createdAt }
                .thenBy { it.id }
        )
    }

    fun projectSummary(project: Project): ProjectSummary = summaryMemo.getOrPut(project.id) { projectSummaryOf(project) }

    private fun projectSummaryOf(project: Project): ProjectSummary {
        val all = tasks.filter { it.project == project.id }
        val projectRoots = roots.filter { it.project == project.id }
        val attnCount = projectRoots.count { shownStatus(it) == "attn" }
        val runCount = all.count {
            val st = shownStatus(it)
            working(it) || st == "bgrun" || st == "wait" || it.jobs > 0
        }
        val idleCount = projectRoots.count {
            val st = shownStatus(it)
            st == "idle" || (st !in setOf("attn", "busy", "bgrun", "wait") && it.terminal)
        }
        val dot = when {
            all.any { it.attention.isNotEmpty() } || attnCount > 0 -> "attn"
            runCount > 0 -> "run"
            all.any { it.terminal || it.status == "idle" } -> "idle"
            project.status == "run" -> "run"
            project.status == "idle" -> "idle"
            else -> "done"
        }
        val earliestTask = all.mapNotNull { t ->
            when {
                t.createdAt > 0L -> t.createdAt
                t.lastAt > 0L -> t.lastAt
                else -> null
            }
        }.minOrNull() ?: 0L
        val createdAt = if (project.addedAt > 0L) project.addedAt else earliestTask
        val latestTaskAt = all.maxOfOrNull { it.lastAt } ?: 0L
        val latestAt = maxOf(latestTaskAt, createdAt)
        return ProjectSummary(dot, attnCount, runCount, idleCount, projectRoots.size, createdAt, latestAt)
    }

    fun sortedProjects(filterTag: String = ""): List<Project> {
        val groups = roots.filter { filterTag.isBlank() || filterTag in it.tags }.groupBy { it.project }
        // 顺序固定：置顶的在前，其余跟电脑左栏一样按你排的（从任务退回来还在原来的位置）
        return projects
            .filter { filterTag.isEmpty() || it.id in groups }
            .sortedWith(compareByDescending<Project> { it.pinned }.thenBy { it.order }.thenBy { it.name.lowercase() })
    }

    val pendingCount get() = roots.count { pending(it).isNotEmpty() }
}

private fun JSONObject.string(key: String) = if (!has(key) || isNull(key)) "" else optString(key, "")
private fun <T> JSONArray.items(block: (JSONObject) -> T) = List(length()) { block(getJSONObject(it)) }
private fun JSONArray.strings() = List(length()) { optString(it, "") }

class Rejected(message: String) : IOException(message)

internal const val OFFLINE = "电脑已离线，请稍后再试"
/** 中转一时接不上电脑时的回话，过一会儿就好 */
private val PASSING = setOf(OFFLINE, "服务暂时不可用，请稍后再试")

/** 还没跟电脑说上话就没连成：可以放心再试 */
internal class NotReady(val why: IOException?) : IOException("电脑暂时没接上")

/** [go] 报 [NotReady] 就隔一会儿再来（越隔越久），过了 [wait] 毫秒再试最后一次；它的参数 = 这是最后一次了 */
internal fun <T> retryUntilReady(wait: Long, now: () -> Long, sleep: (Long) -> Unit, go: (last: Boolean) -> T): T {
    val until = now() + wait
    var pause = 300L
    while (true) {
        val last = now() >= until
        try { return go(last) } catch (e: NotReady) { if (last) throw e.why ?: e }
        sleep(pause)
        pause = minOf(pause * 2, 2_000)
    }
}
internal const val LINK_WAIT = 8_000L

/** 一次请求用的网络连接。重试会换新的；[close] 之后不再等、也不再开新的 */
internal class Wire {
    private var raw: Socket? = null
    private val closed = CountDownLatch(1)
    @Synchronized fun open(): Socket {
        if (closed.count == 0L) throw IOException("已取消")
        return Socket().also { raw = it }
    }
    @Synchronized fun close() { closed.countDown(); raw?.close() }
    fun pause(ms: Long) { closed.await(ms, TimeUnit.MILLISECONDS) }
}

data class Update(val device: String, val devices: Map<String, String>, val overview: Overview?, val detail: Detail?)

fun loginTicket(contents: String): String? = Regex("ade-login:v[123]:([a-zA-Z0-9_-]{43})(?::[0-9a-f]{64})?(?::[0-9a-f]{32})?").matchEntire(contents)?.groupValues?.get(1)

/** 扫码登录的二维码里带的电脑证书指纹（v2 才有） */
fun loginFingerprint(contents: String): String? = Regex("ade-login:v[23]:[a-zA-Z0-9_-]{43}:([0-9a-f]{64})(?::[0-9a-f]{32})?").matchEntire(contents)?.groupValues?.get(1)

/** v3 二维码里电脑给的一次性密钥：连上那台电脑后交回去，它就认下这部手机（中转看不到） */
fun loginSecret(contents: String): String? = Regex("ade-login:v3:[a-zA-Z0-9_-]{43}:[0-9a-f]{64}:([0-9a-f]{32})").matchEntire(contents)?.groupValues?.get(1)

fun sha256Hex(bytes: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** 给人对的安全码：指纹前 24 位，四个一组（跟电脑上显示的一样） */
fun safetyCode(fp: String): String = fp.take(24).uppercase().chunked(4).joinToString(" ")

class Bridge(private val context: Context) {
    private val preferences = context.getSharedPreferences("relay", Context.MODE_PRIVATE)
    private val saved = Saved(java.io.File(context.filesDir, "last").also { AdeDrafts.file = java.io.File(it, "ade-drafts.json") })
    @Volatile private var token = ""

    /** 上次看到的项目和任务列表 */
    suspend fun savedOverview(device: String): Overview? = withContext(Dispatchers.IO) {
        runCatching { saved.list(device)?.let { overview(it.fields) } }.getOrNull()
    }

    /** 上次看到的对话：当时的确认、正在做的步骤现在多半过时了，不摆 */
    suspend fun savedDetail(id: String): Detail? = withContext(Dispatchers.IO) {
        runCatching {
            saved.task(id)?.let { t ->
                detail(t.detail).copy(messages = t.messages.map(::lineOf), menu = false, asking = null, termMenu = null, secrets = emptyList(), approvals = emptyList(), live = null, activity = null, stuck = null, suggest = "", terminalScreen = "")
            }
        }.getOrNull()
    }
    var email = ""
        private set
    private val cloudCert by lazy { context.resources.openRawResource(R.raw.cloud).use { it.readBytes() } }

    internal fun tls(socket: Socket, host: String, der: ByteArray, me: Boolean = false, handshakeMs: Int = 12_000): SSLSocket {
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("peer", certificate)
        }
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(trust)
        val sockets = SSLContext.getInstance("TLS").apply { init(if (me) arrayOf(PhoneKey.manager) else null, factory.trustManagers, null) }.socketFactory
        val secure = sockets.createSocket(socket, host, 443, true) as SSLSocket
        secure.soTimeout = handshakeMs
        secure.startHandshake()
        secure.soTimeout = 12_000
        certificate.checkValidity()
        if (secure.session.peerCertificates.firstOrNull() != certificate) throw SSLException("证书不匹配")
        return secure
    }

    // ---- 证书钉住：服务器只负责转发，证书是它转过来的；手机自己记住每台电脑证书的指纹，换了就不连 ----
    // 扫码登录时二维码里带着指纹（不经过服务器）；邮箱登录的，第一次连上时记住
    fun rememberScanned(fp: String) {
        val set = preferences.getStringSet("scanned-fp", emptySet()).orEmpty() + fp
        preferences.edit().putStringSet("scanned-fp", set).apply()
    }

    /** 你选的那台电脑：记在手机上，重启、升级后还是它；连不上也不自己换到别的电脑 */
    var chosenDevice: String
        get() = preferences.getString("chosen-device", "").orEmpty()
        set(v) { preferences.edit().putString("chosen-device", v).apply() }

    fun pinned(device: String): String = preferences.getString("pin:$device", "").orEmpty()

    /** 重新信任这台电脑（用户在两边核对过安全码以后） */
    fun forgetPin(device: String) { preferences.edit().remove("pin:$device").apply() }

    private fun checkPin(device: String, der: ByteArray) {
        if (device.isEmpty()) return
        val fp = sha256Hex(der)
        val pin = pinned(device)
        if (pin.isEmpty()) {
            preferences.edit().putString("pin:$device", fp).apply()
            return
        }
        if (pin != fp) {
            val scanned = preferences.getStringSet("scanned-fp", emptySet()).orEmpty()
            // 刚扫码登录过这台电脑的新证书：换成新的
            if (fp in scanned) { preferences.edit().putString("pin:$device", fp).apply(); return }
            throw SSLException("这台电脑的安全码变了（${safetyCode(fp)}），没连。确认是你自己重装或换了电脑：在电脑上打开「多设备」重新扫码登录，或在手机「设置」里点「重新信任」")
        }
    }

    private fun cipherKey(): SecretKey {
        val alias = "ade.mobile.relay"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey()
    }

    suspend fun restore() = withContext(Dispatchers.IO) {
        preferences.edit().remove("session").apply()
        val stored = preferences.getString("cloud", null) ?: return@withContext false
        runCatching {
            val data = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, cipherKey(), GCMParameterSpec(128, data.copyOf(12)))
            val session = JSONObject(String(cipher.doFinal(data, 12, data.size - 12)))
            email = session.getString("email")
            token = session.getString("token")
            true
        }.getOrDefault(false)
    }

    suspend fun login(action: String, email: String, value: String) = withContext(Dispatchers.IO) {
        val field = when (action) {
            "redeem" -> "ticket"
            "code" -> "code"
            else -> "password"
        }
        val session = account(JSONObject().put("action", action).put("kind", "phone").put("email", email.trim()).put(field, value))
        if (action != "mail") {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, cipherKey())
            val bytes = cipher.iv + cipher.doFinal(session.toString().toByteArray())
            preferences.edit().putString("cloud", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
            signedOut = false
            this@Bridge.email = session.getString("email")
            token = session.getString("token")
        }
    }

    fun disconnect(): String {
        preferences.edit().clear().apply()
        signedOut = true
        saved.clear()
        AdeDrafts.clear()
        val old = token
        token = ""
        email = ""
        return old
    }

    suspend fun revoke(old: String) = withContext(Dispatchers.IO) {
        account(JSONObject().put("action", "logout").put("token", old))
    }

    @Volatile private var retryDnsAt = 0L
    /** 退出登录后，还没断干净的连接不能再把内容写回手机 */
    @Volatile private var signedOut = false

    private fun cloud(raw: Socket, body: JSONObject): SSLSocket {
        val address = if (SystemClock.elapsedRealtime() < retryDnsAt) "121.43.132.225" else try {
            InetAddress.getByName("ade.apitonx.com").hostAddress!!
        } catch (_: UnknownHostException) {
            retryDnsAt = SystemClock.elapsedRealtime() + 300_000L
            "121.43.132.225"
        }
        raw.connect(InetSocketAddress(address, 443), 8000)
        raw.soTimeout = 12000
        raw.tcpNoDelay = true
        raw.getOutputStream().write(65)
        return tls(raw, "ade.apitonx.com", cloudCert).apply { send(body) }
    }

    private fun Socket.send(body: JSONObject) {
        getOutputStream().apply { write((body.toString() + "\n").toByteArray()); flush() }
    }

    private fun parse(line: String?): JSONObject {
        val result = JSONObject(line ?: throw IOException("已断开连接"))
        if (result.has("error")) throw Rejected(result.getString("error"))
        return result
    }

    /** 一屏图片同时要的话会把备用连接占光，发消息都得排队：最多同时取 3 张 */
    private val pictures = Semaphore(3)

    private fun account(body: JSONObject) = Socket().use { raw ->
        cloud(raw, body).use { parse(it.getInputStream().bufferedReader().readLine()) }
    }

    private fun devices(data: JSONObject): Map<String, String> {
        val rows = data.getJSONObject("devices")
        return rows.keys().asSequence().associateWith { rows.getString(it) }
    }

    suspend fun devices() = withContext(Dispatchers.IO) {
        devices(account(JSONObject().put("action", "devices").put("token", token)))
    }

    /**
     * 连上电脑再做事；[block] 拿到 null = 电脑真的不在线。
     * 电脑在中转那边只挂着两条备用连接，刚被别的请求用掉时要几百毫秒才补上；电脑换网、睡醒后也会留下几条已经断掉的。
     * 这些时候什么都还没发给电脑，再试一次不会重复，所以先自己试几秒，别急着说离线
     */
    private fun route(device: String, wire: Wire, patient: Boolean = true, block: (JSONObject, SSLSocket?) -> Unit) {
        val req = JSONObject().put("action", "connect").put("device", device).put("token", token)
        retryUntilReady(if (patient) LINK_WAIT else 0, SystemClock::elapsedRealtime, wire::pause) { last ->
            wire.open().use { raw ->
                // 手机没网就马上说；连上了中转又被挂断（它一时忙）才再试
                val link = try { cloud(raw, req) } catch (e: IOException) { throw if (raw.isConnected) NotReady(e) else e }
                link.use { outer ->
                    val data = try {
                        parse(outer.getInputStream().bufferedReader().readLine())
                    } catch (e: Rejected) {
                        if (e.message in PASSING) throw NotReady(e)
                        throw e
                    } catch (e: IOException) {
                        throw NotReady(e) // 分到一条已经断掉的备用连接，中转直接挂断
                    }
                    if (data.optBoolean("offline")) {
                        if (!last) throw NotReady(null)
                        return@retryUntilReady block(data, null)
                    }
                    // 第二层 TLS 直达 Mac。外层连接仅用于认证和分配同账号的在线电脑。
                    val der = Base64.decode(data.getString("cert"), Base64.DEFAULT)
                    checkPin(data.optString("device", device), der)
                    val inner = try { tls(outer, "desktop.local", der, me = true, handshakeMs = 4_000) } catch (e: IOException) { throw NotReady(e) }
                    inner.use { block(data, it) }
                }
            }
        }
    }

    fun watch(device: String, id: String, limit: Int = 60, patient: Boolean = true): Flow<Update> = callbackFlow {
        val wire = Wire()
        val job = launch(Dispatchers.IO) {
            var from = ""
            val flush = { if (from.isNotEmpty() && !signedOut) saved.flush(from, id) }
            try {
                route(device, wire, patient) { link, socket ->
                    val available = devices(link)
                    if (socket == null) {
                        trySend(Update(device, available, null, null))
                        return@route
                    }
                    require(id.none { it.isISOControl() })
                    val name = link.getString("device")
                    var list = saved.list(name)
                    var task = saved.task(id)
                    val have = haveHeader(list, task)
                    socket.getOutputStream().apply {
                        val extra = (if (limit > 60) "X-ADE-Limit: $limit\r\n" else "") + "X-ADE-Zip: 1\r\nX-ADE-Phone: ${PhoneKey.name}\r\nX-ADE-Have: $have\r\n"
                        write("GET /events HTTP/1.1\r\nHost: desktop.local\r\nAccept: text/event-stream\r\nX-ADE-Task: $id\r\n$extra\r\n".toByteArray())
                        flush()
                    }
                    val reader = socket.getInputStream().bufferedReader()
                    socket.soTimeout = 8000
                    val status = reader.readLine()
                    // 电脑不让连（没允许这部手机）：说清楚怎么办
                    if (status?.startsWith("{") == true) parse(status)
                    if (status != "HTTP/1.1 200 OK") throw IOException("订阅失败")
                    while (reader.readLine()?.isNotEmpty() == true) { }
                    var current: Detail? = null
                    var first = true
                    var flushedAt = SystemClock.elapsedRealtime()
                    while (isActive) {
                        val line = reader.readLine() ?: throw IOException("电脑已断开")
                        val data = parse(unpackLine(line) ?: continue)
                        fillSame(data, list?.fields, task?.detail)
                        val marks = data.optJSONObject("hash")
                        val fields = JSONObject()
                        val hash = JSONObject()
                        for (field in listOf("projects", "tasks", "quickPrompts", "models", "badModels", "usage", "hosts")) {
                            if (data.has(field) && !data.isNull(field)) {
                                fields.put(field, data.getJSONArray(field))
                                marks?.string(field)?.takeIf { it.isNotEmpty() }?.let { hash.put(field, it) }
                            } else if (marks != null || !first) {
                                // 没发来的就是没变（旧版电脑连上时发全份，那时没有的就是真没有）
                                list?.fields?.optJSONArray(field)?.let { fields.put(field, it) }
                                list?.hash?.string(field)?.takeIf { it.isNotEmpty() }?.let { hash.put(field, it) }
                            }
                        }
                        val nextList = SavedList(fields, hash)
                        list = nextList
                        if (data.has("detail")) {
                            val delta = data.optJSONObject("detail")
                            if (delta == null) { task = null; current = null }
                            else {
                                val tail = delta.optJSONArray("messages")?.items { it }.orEmpty()
                                val skip = delta.optInt("skip")
                                val keep = delta.optInt("keep")
                                // 第一次：留下的那些来自手机存的；之后接着手里的
                                val shown = current?.messages ?: if (keep > 0) task?.messages.orEmpty().map(::lineOf) else emptyList()
                                val rows = if (skip + keep > 0) mergeMessages(task?.messages.orEmpty(), skip, keep, tail) else tail
                                current = detail(delta).let { it.copy(messages = if (skip + keep > 0) mergeMessages(shown, skip, keep, it.messages) else it.messages) }
                                delta.remove("messages")
                                task = SavedTask(delta, rows).also { if (id.isNotEmpty() && !signedOut) saved.keep(id, it) }
                            }
                        }
                        if (!signedOut) saved.keep(name, nextList)
                        from = name
                        trySend(Update(name, available, overview(fields), current))
                        // 第一份马上存，之后最多 10 秒写一次；离开时再写一次
                        if (first || SystemClock.elapsedRealtime() - flushedAt > 10_000) { flush(); flushedAt = SystemClock.elapsedRealtime() }
                        first = false
                    }
                }
                close()
            } catch (e: Exception) {
                close(e)
            } finally {
                flush()
            }
        }
        awaitClose { wire.close(); job.cancel() }
    }.conflate()

    private fun overview(data: JSONObject): Overview {
        val projects = data.optJSONArray("projects")?.items {
            Project(
                id = it.string("id"),
                name = it.string("name"),
                addedAt = it.optLong("addedAt", 0L),
                pathDisplay = it.string("pathDisplay"),
                status = it.string("status"),
                pinned = it.optLong("pinned", 0L),
                order = it.optLong("order", Int.MAX_VALUE.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                divider = if (it.isNull("divider")) null else it.optString("divider")
            )
        }.orEmpty()
        val tasks = data.optJSONArray("tasks")?.items { row ->
            val tags = row.optJSONArray("tags")?.strings().orEmpty()
            val cli = row.string("cli")
            val rawModel = row.string("model")
            val modelDisplay = rawModel.ifBlank { toolName(cli) }
            val jobCmds = row.optJSONArray("jobCmds")?.items { j ->
                JobCmd(j.string("cmd"), j.optLong("secs", 0L), j.optLong("pid", 0L), j.optBoolean("service", false), j.string("who"))
            }.orEmpty()
            val reportKind = row.optJSONObject("report")?.string("kind").orEmpty()
            Task(
                id = row.string("id"),
                project = row.string("project"),
                parent = row.string("parent"),
                role = row.string("role"),
                title = row.string("title"),
                status = row.string("status"),
                attention = context.attentionText(row.string("attention")),
                tags = tags,
                model = modelDisplay,
                lastAt = row.optLong("lastAt", 0L),
                jobs = row.optInt("jobs", 0),
                createdAt = row.optLong("createdAt", 0L),
                effort = row.string("effort"),
                terminal = row.optBoolean("terminal", false),
                cli = cli,
                jobCmds = jobCmds,
                reportKind = reportKind,
                pinned = row.optLong("pinned", 0L),
                subs = row.optJSONArray("subs")?.items { x -> SubAgent(x.string("id"), x.string("name"), x.optBoolean("running", false)) }.orEmpty(),
                note = row.string("note"),
                doing = row.string("doing")
            )
        }.orEmpty()
        val quickPrompts = data.optJSONArray("quickPrompts")?.strings()?.filter { it.isNotBlank() }.orEmpty()
        val models = data.optJSONArray("models")?.items { m ->
            val variants = m.optJSONArray("variants")?.items { v ->
                ModelVariant(
                    v.string("id"), v.string("name"), v.optJSONArray("efforts")?.strings().orEmpty(),
                    works = if (v.has("works") && !v.isNull("works")) v.optBoolean("works") else null,
                    fail = v.string("fail")
                )
            }.orEmpty()
            ModelInfo(
                cli = m.string("cli"),
                name = m.string("name"),
                defaultVariant = m.string("defaultVariant"),
                defaultEffort = m.string("defaultEffort"),
                variants = variants
            )
        }.orEmpty()
        val usage = data.optJSONArray("usage")?.items { u ->
            val windows = u.optJSONArray("windows")?.items { w ->
                UsageWindow(w.string("label"), w.optDouble("used", 0.0), w.optLong("resets_at", 0L))
            }.orEmpty()
            AccountUsage(
                cli = u.string("cli"),
                plan = u.string("plan"),
                windows = windows,
                note = u.string("note"),
                at = u.optLong("at", 0L)
            )
        }.orEmpty()
        val hosts = data.optJSONArray("hosts")?.items { h ->
            HostInfo(
                h.string("id"), h.string("name"), h.string("target"),
                h.optJSONArray("models")?.items { m ->
                    HostModel(
                        m.string("cli"), m.string("name"),
                        if (m.has("works") && !m.isNull("works")) m.optBoolean("works") else null,
                        m.string("fail"),
                        m.optJSONArray("variants")?.items { v ->
                            ModelVariant(v.string("id"), v.string("name"), v.optJSONArray("efforts")?.strings().orEmpty(),
                                works = if (v.has("works") && !v.isNull("works")) v.optBoolean("works") else null, fail = v.string("fail"))
                        }.orEmpty()
                    )
                }.orEmpty()
            )
        }.orEmpty()
        val badModels = data.optJSONArray("badModels")?.items { b -> BadModel(b.string("name"), b.string("fail")) }.orEmpty()
        return Overview(projects, tasks, quickPrompts, models, usage, hosts, badModels)
    }

    private fun parseSpec(obj: JSONObject?): ModelSpec? {
        if (obj == null) return null
        val cli = obj.string("cli")
        if (cli.isBlank()) return null
        return ModelSpec(cli, obj.string("model"), obj.string("effort"))
    }

    private fun detail(data: JSONObject): Detail {
        val messages = data.optJSONArray("messages")?.items(::lineOf).orEmpty()
        val ctx = data.optJSONObject("context")?.let {
            val w = it.optLong("window", 0L)
            if (w > 0L) ContextUsage(it.optLong("used", 0L), w) else null
        }
        val swap = data.optJSONObject("swap")?.let { ModelSwap(it.string("from"), it.string("to"), it.optBoolean("auto", false)) }?.takeIf { it.from.isNotBlank() && it.to.isNotBlank() }
        val act = data.optJSONObject("activity")?.let {
            val doing = it.string("doing")
            val said = it.string("said")
            val recent = it.optJSONArray("recent")?.strings()?.filter { s -> s.isNotBlank() }.orEmpty()
            if (doing.isNotBlank() || said.isNotBlank() || recent.isNotEmpty()) ActivityInfo(doing, said, recent) else null
        }
        val asking = data.optJSONObject("asking")?.let { a ->
            val qs = a.optJSONArray("questions")?.items { q ->
                val opts = q.optJSONArray("options")?.items { o ->
                    AskOption(o.string("label"), o.string("description"))
                }.orEmpty()
                AskQuestion(q.string("question"), q.string("header"), q.optBoolean("multi", false), opts)
            }.orEmpty()
            if (qs.isNotEmpty()) {
                AskingPrompt(a.string("targetId"), a.string("fromRole"), a.string("tool"), qs)
            } else null
        }
        val termMenu = data.optJSONObject("termMenu")?.let { m ->
            val rawOpts = m.optJSONArray("options")
            val shownArr = m.optJSONArray("shown")
            val opts = if (rawOpts != null) {
                List(rawOpts.length()) { idx ->
                    val pair = rawOpts.optJSONArray(idx)
                    val k = pair?.optString(0, "").orEmpty()
                    val raw = pair?.optString(1, "").orEmpty()
                    val shown = shownArr?.optString(idx, raw)?.ifBlank { raw } ?: raw
                    TermMenuOption(k, raw, shown)
                }
            } else emptyList()
            val detailLines = m.optJSONArray("detail")?.strings().orEmpty()
            TermMenuPrompt(
                targetId = m.string("targetId"),
                fromRole = m.string("fromRole"),
                question = m.string("question"),
                title = m.string("title"),
                detail = detailLines,
                options = opts,
                screen = m.string("screen")
            )
        }
        val slash = data.optJSONArray("slash")?.items {
            SlashCommand(it.string("name"), it.string("desc"))
        }.orEmpty()
        val live = data.optJSONObject("live")?.let { l ->
            val steps = l.optJSONArray("steps")?.items(::stepOf).orEmpty()
            LiveProgress(
                status = l.string("status"),
                steps = steps,
                started = l.optLong("started", 0L),
                ended = l.optLong("ended", 0L),
                count = l.optInt("count", steps.size),
                interrupted = l.optBoolean("interrupted", false),
                problem = l.string("problem"),
                problemKind = l.string("problem_kind")
            )
        }
        val compactAt = if (data.has("compactAt") && !data.isNull("compactAt")) data.optInt("compactAt") else null
        return Detail(
            messages = messages,
            menu = data.optBoolean("menu", false),
            context = ctx,
            swap = swap,
            activity = act,
            perm = data.string("perm"),
            ultra = if (data.isNull("ultra")) null else data.optBoolean("ultra"),
            translate = data.optJSONObject("translate")?.let { it.optBoolean("in") to it.optBoolean("out") },
            more = data.optBoolean("more", false),
            asking = asking,
            termMenu = termMenu,
            secrets = data.optJSONArray("secrets")?.items { SecretAsk(it.string("id"), it.string("from"), it.string("why"), it.string("cmd"), it.string("state"), it.string("prompt"), it.optBoolean("hidden", true)) }.orEmpty(),
            approvals = grouped(parseApprovals(data.optJSONArray("approvals"))),
            slash = slash,
            live = live,
            kidSpec = parseSpec(data.optJSONObject("kidSpec")),
            reviewSpec = parseSpec(data.optJSONObject("reviewSpec")),
            reviewOff = data.optBoolean("reviewOff", true),
            compactAt = compactAt,
            terminalScreen = data.string("terminalScreen"),
            queued = data.optJSONArray("queued")?.items { QueuedSend(it.string("text"), it.string("sent")) }.orEmpty(),
            stuck = data.optJSONObject("stuck")?.let { StuckSend(it.string("text"), it.optInt("tries", 1), it.string("why"), it.optBoolean("hung")) },
            suggest = data.string("suggest"),
            nudge = data.optJSONObject("nudge")?.let { Nudge(it.string("about"), it.optInt("times"), it.string("term"), it.optLong("at")) }?.takeIf { it.term.isNotBlank() }
        )
    }

    suspend fun write(
        device: String,
        action: String,
        id: String,
        text: String,
        requestId: UUID,
        lastAt: Long = 0,
        cli: String = "",
        direct: Boolean = false,
        mentions: Map<String, String> = emptyMap()
    ): String {
        val body = JSONObject()
            .put("action", action)
            .put("id", id)
            .put("requestId", requestId.toString())
            .put("text", text)
            .put("lastAt", lastAt) // 只有 0.2.79 和更早的电脑要看
            .put("cli", cli)
        if (direct) body.put("direct", true)
        if (mentions.isNotEmpty()) body.put("mentions", JSONObject(mentions as Map<*, *>))
        return writeJson(device, body)
    }

    /** 向电脑要一张图（电脑缩好的 JPEG）。size 480 是缩略图，1600 是点开看的大图 */
    suspend fun image(device: String, id: String, path: String, size: Int): ByteArray = withContext(Dispatchers.IO) {
        android.util.Base64.decode(imageOf(device, id, path, size).optString("data"), android.util.Base64.DEFAULT)
    }

    /** 同上，要整个回复：视频没有封面时 data 是空的，但说明文件在 */
    suspend fun imageOf(device: String, id: String, path: String, size: Int): JSONObject = pictures.withPermit {
        ask(device, JSONObject().put("action", "image").put("id", id).put("path", path).put("size", size), 12_000)
    }

    /** 刚扫的码：连上码里那台电脑，把一次性密钥交回去，它就认下这部手机。只交给证书跟二维码里一样的那台 */
    suspend fun pair(macFp: String, secret: String) = withContext(Dispatchers.IO) {
        for (d in devices().keys) {
            val ok = runCatching {
                var done = false
                route(d, Wire()) { _, socket ->
                    if (socket == null || sha256Hex(socket.session.peerCertificates.first().encoded) != macFp) return@route
                    socket.send(JSONObject().put("action", "pair").put("secret", secret).put("phone", PhoneKey.name))
                    parse(socket.getInputStream().bufferedReader().readLine())
                    done = true
                }
                done
            }
            if (ok.getOrNull() == true) return@withContext true
            (ok.exceptionOrNull() as? Rejected)?.let { throw it }
        }
        false
    }

    /** 要等电脑做一会儿的请求（录音转文字、改错字）：单独放宽等待时间 */
    suspend fun ask(device: String, body: JSONObject, waitMs: Int): JSONObject = coroutineScope {
        val wire = Wire()
        // 不要了（切走、另一台先给了结果）就马上断，别等完、也别再发出去
        val guard = launch(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { wire.close() } }
        try {
            withContext(Dispatchers.IO) {
                var result: JSONObject? = null
                route(device, wire) { _, socket ->
                    if (socket == null) throw Rejected(OFFLINE)
                    socket.soTimeout = waitMs
                    socket.send(body.put("phone", PhoneKey.name))
                    result = parse(socket.getInputStream().bufferedReader().readLine())
                }
                result ?: throw IOException("连接中断")
            }
        } finally { guard.cancel() }
    }

    /** 写操作，要回复里的全部字段（比如取回时电脑还回来的那句话） */
    suspend fun writeFull(device: String, body: JSONObject): JSONObject = ask(device, body, 12_000)

    suspend fun writeJson(device: String, body: JSONObject): String = writeFull(device, body).optString("id", "")
}
