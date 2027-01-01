package dev.yoloade.mobile

import androidx.compose.ui.graphics.asImageBitmap

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.net.ssl.SSLException

enum class Panel {
    Tasks, Tags, EditTags, New, Help, Disconnect,
    Perm, Translate, Target, Stash, Context, Away,
    ModelPicker, CrossReview, Usage, Terminal, TaskMenu, FileView,
    Handoff, NewProject, CliVersions, Order, Looks, Trash, Stats, Schedules, Diff, Subs, Ask
}

enum class ModelPickerMode { Task, Kid, ReviewSpec, CrossReview, Reception }

data class StashEntry(val text: String, val at: Long)

data class FileContent(val name: String, val kind: String, val text: String, val loading: Boolean = false)

const val DEFAULT_AWAY_TEXT = "我睡觉了，按最佳实践来处理问题吧，不要碰线上的代码和配置"

class MobileState(app: Application) : AndroidViewModel(app) {
    private val bridge = Bridge(app)
    private val uiPrefs = app.getSharedPreferences("ade_ui", Context.MODE_PRIVATE)
    private fun text(id: Int) = getApplication<Application>().getString(id)
    var signedIn by mutableStateOf(false)
    var restoring by mutableStateOf(true)
    var working by mutableStateOf(false)
    var online by mutableStateOf(false)
    var settings by mutableStateOf(false)
    var panel by mutableStateOf<Panel?>(null)
    var overview by mutableStateOf(Overview(emptyList(), emptyList()))
    var taskId by mutableStateOf("")
    var projectId by mutableStateOf("")
    var tag by mutableStateOf("")
    // 会话列表的搜索（标题、项目名里有这几个字的）
    var query by mutableStateOf("")
    var detail by mutableStateOf<Detail?>(null)
    /** 刚发出去、电脑那边还没回显的话（任务 id, 内容）：先摆在对话里，不等 */
    var outbox by mutableStateOf<Pair<String, String>?>(null)
    /** 输入框里 @ 过的任务：标题 → 任务 id（发的时候一起带上，电脑附上它的结论） */
    val mentions = mutableMapOf<String, String>()
    /** 首页项目列表滚到的位置（离开首页也留着） */
    val homeList = androidx.compose.foundation.lazy.LazyListState()
    /** 每个任务上次拿到的内容（最多 30 个），打开任务时先摆它 */
    private val detailCache = LinkedHashMap<String, Detail>()
    var error by mutableStateOf("")
    var notice by mutableStateOf("")
    /** 刚点了确认 / 回答的任务 → 时间：要你处理横条 8 秒内不再提同一个确认 */
    val menuPickedAt = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    /** 刚批完的几步（编号 → 什么时候）：电脑过几秒才更新，先收起 */
    val approved = androidx.compose.runtime.mutableStateMapOf<String, Long>()
    fun justPicked(): Set<String> { val now = System.currentTimeMillis(); return menuPickedAt.filterValues { now - it < 8000 }.keys }
    /** 点了消息里命令后面的「!」：先问一句再在电脑上跑 */
    var runAsk by mutableStateOf<Pair<String, String>?>(null)
    var newPrompt by mutableStateOf("")
    var newCli by mutableStateOf("")
    var awayText by mutableStateOf(uiPrefs.getString("away_text", DEFAULT_AWAY_TEXT)?.ifBlank { DEFAULT_AWAY_TEXT } ?: DEFAULT_AWAY_TEXT)
    var focusMode by mutableStateOf(false)
    var modelPickerMode by mutableStateOf(ModelPickerMode.Task)
    var reviewFocus by mutableStateOf("")
    var reviewDraftSpec by mutableStateOf<ModelSpec?>(null)
    val feedExpanded = mutableStateListOf<String>()
    val drafts = mutableStateMapOf<String, String>()
    val sendTargets = mutableStateMapOf<String, String>() // mainTaskId -> childTaskId
    val stashes = mutableStateMapOf<String, List<StashEntry>>()
    val hiddenTodos = mutableStateListOf<String>()
    /** 收成一行的卡片；换了新问题就是新的一张，照样展开 */
    val foldedCards = mutableStateListOf<String>()
    fun foldCard(key: String) { if (key in foldedCards) foldedCards.remove(key) else foldedCards.add(key) }
    val msgLimits = mutableStateMapOf<String, Int>()
    private val lastTask = mutableMapOf<String, String>()
    private val requests = mutableMapOf<Triple<String, String, String>, UUID>()

    val selected get() = overview.tasks.find { it.id == taskId }
    val parent get() = selected?.let { t -> overview.roots.find { it.id == t.parent } ?: t }

    /** App 自己的新版：直连看不到 / 下不动时，找已配对的电脑帮忙 */
    internal val update = AppUpdate(app) { body, ms -> if (signedIn && device.isNotEmpty()) bridge.ask(device, body, ms) else null }
    fun installUpdate() { viewModelScope.launch { update.install() } }
    fun checkUpdate() { viewModelScope.launch { val ok = update.check(); notice = if (!ok) "没连上更新地址，稍后再试" else if (update.release == null) "已经是最新版" else "有新版 ${update.release!!.version}"; update.hidden = 0 } }

    init {
        loadStashes()
        viewModelScope.launch {
            delay(5000)
            while (true) { update.check(); delay(600_000L) }
        }
        viewModelScope.launch {
            signedIn = bridge.restore()
            device = bridge.chosenDevice
            // 先摆上次看到的，再去连电脑
            if (signedIn) bridge.savedOverview(device)?.let { overview = edits.take(it) }
            restoring = false
        }
    }

    val email get() = bridge.email
    var device by mutableStateOf("")
    var devices by mutableStateOf<Map<String, String>>(emptyMap())
    var streamKey by mutableStateOf(0)
    var sendingTask by mutableStateOf("")
    var requestingCode by mutableStateOf(false)
    var resendAt by mutableLongStateOf(0L)
    var sentTo by mutableStateOf("")

    private fun loadStashes() {
        val raw = uiPrefs.getString("stashes", null) ?: return
        runCatching {
            val obj = JSONObject(raw)
            obj.keys().forEach { tid ->
                val arr = obj.optJSONArray(tid) ?: return@forEach
                val list = List(arr.length()) { i ->
                    val item = arr.getJSONObject(i)
                    StashEntry(item.optString("text"), item.optLong("at"))
                }.filter { it.text.isNotBlank() }
                if (list.isNotEmpty()) stashes[tid] = list
            }
        }
    }

    private fun persistStashes() {
        val obj = JSONObject()
        stashes.forEach { (tid, list) ->
            if (list.isNotEmpty()) {
                val arr = JSONArray()
                list.take(20).forEach { arr.put(JSONObject().put("text", it.text).put("at", it.at)) }
                obj.put(tid, arr)
            }
        }
        uiPrefs.edit().putString("stashes", obj.toString()).apply()
    }

    fun stashList(id: String): List<StashEntry> = stashes[id].orEmpty()

    fun stashDraft(id: String) {
        val cur = drafts[id].orEmpty()
        if (cur.isBlank()) return
        val updated = (listOf(StashEntry(cur, System.currentTimeMillis())) + stashList(id)).take(20)
        stashes[id] = updated
        persistStashes()
        drafts.remove(id)
        notice = text(R.string.stashed)
    }

    fun restoreStash(id: String, index: Int) {
        val list = stashList(id).toMutableList()
        if (index !in list.indices) return
        val picked = list.removeAt(index)
        val cur = drafts[id].orEmpty()
        if (cur.isNotBlank()) list.add(0, StashEntry(cur, System.currentTimeMillis()))
        if (list.isEmpty()) stashes.remove(id) else stashes[id] = list.take(20)
        persistStashes()
        drafts[id] = picked.text
        panel = null
    }

    fun deleteStash(id: String, index: Int) {
        val list = stashList(id).toMutableList()
        if (index !in list.indices) return
        list.removeAt(index)
        if (list.isEmpty()) stashes.remove(id) else stashes[id] = list
        persistStashes()
    }

    fun saveAwayText(value: String) {
        val clean = value.trim().ifBlank { DEFAULT_AWAY_TEXT }
        awayText = clean
        uiPrefs.edit().putString("away_text", clean).apply()
        panel = null
        notice = text(R.string.away_saved)
    }

    fun hideTodo(key: String) {
        if (key.isNotEmpty() && key !in hiddenTodos) hiddenTodos.add(key)
    }

    fun activeSendTarget(mainId: String): Task? {
        val chosen = sendTargets[mainId] ?: return null
        val kid = overview.tasks.find { it.id == chosen && it.parent == mainId && it.terminal }
        if (kid == null) {
            sendTargets.remove(mainId)
            return null
        }
        return kid
    }

    fun liveChildren(mainId: String): List<Task> = overview.children(mainId).filter { it.terminal }

    fun loadMoreMessages(id: String) {
        val current = msgLimits[id] ?: 60
        msgLimits[id] = (current + 200).coerceAtMost(600)
        streamKey++
    }

    fun login(action: String, email: String, value: String) = launchAction {
        requestingCode = action == "mail"
        try {
            bridge.login(action, email, value)
        } finally {
            requestingCode = false
        }
        if (action == "mail") {
            sentTo = email.trim()
            resendAt = SystemClock.elapsedRealtime() + 60_000L
            notice = text(R.string.mail_requested)
        } else {
            signedIn = true
            settings = false
            error = ""
            pairNow()
        }
    }

    fun scan(contents: String) {
        val ticket = loginTicket(contents)
        val fp = loginFingerprint(contents)
        fp?.let { bridge.rememberScanned(it) }
        pairing = loginSecret(contents)?.let { fp!! to it }
        if (ticket == null) error = text(R.string.wrong_qr)
        else login("redeem", "", ticket)
    }

    /** 刚扫的 v3 码：登录成功后马上交给那台电脑 */
    private var pairing: Pair<String, String>? = null
    private fun pairNow() {
        val (fp, secret) = pairing ?: return
        pairing = null
        viewModelScope.launch {
            repeat(3) {
                try { if (bridge.pair(fp, secret)) { streamKey++; return@launch } }
                catch (e: CancellationException) { throw e }
                catch (e: Rejected) { notice = e.message.orEmpty(); return@launch }
                catch (e: Exception) { }
                delay(1500)
            }
        }
    }

    fun pinnedFingerprint(): String = if (device.isEmpty()) "" else bridge.pinned(device)

    /** 核对过安全码以后：忘掉记住的指纹，下次连上时重新记 */
    fun retrust() {
        if (device.isEmpty()) return
        bridge.forgetPin(device)
        notice = "下次连上时记住这台电脑新的安全码"
        streamKey++
    }

    fun forget() {
        val old = bridge.disconnect()
        if (old.isNotEmpty()) viewModelScope.launch { runCatching { bridge.revoke(old) } }
        signedIn = false
        sentTo = ""
        resendAt = 0L
        devices = emptyMap()
        switchDevice("")
    }

    fun switchDevice(id: String) {
        streamKey++
        device = id
        bridge.chosenDevice = id
        edits.clear()
        overview = Overview(emptyList(), emptyList())
        drafts.clear()
        sendTargets.clear()
        msgLimits.clear()
        requests.clear()
        lastTask.clear()
        newPrompt = ""
        tag = ""
        projectId = ""
        error = ""
        notice = ""
        online = false
        settings = false
        openTask("")
        if (id.isNotEmpty()) viewModelScope.launch {
            val old = bridge.savedOverview(id)
            if (device == id && !online && overview.projects.isEmpty() && old != null) overview = edits.take(old)
        }
    }

    suspend fun refreshDevices() {
        val key = streamKey
        runCatching { bridge.devices() }.onSuccess { if (key == streamKey) devices = it }
    }

    // 连不上电脑：别把屏幕清空，留着上一次的项目、任务和对话照常能看（只是不能操作），连上了自动换成新的
    private fun offline() {
        online = false
        // 正在写新任务：面板留着，网络抖一下不能把它关掉
        if (panel != Panel.Disconnect && panel != Panel.Help && panel != Panel.New) panel = null
    }

    private fun fail(e: Exception) {
        if (e is CancellationException) throw e
        outbox = null
        if (e is Rejected) {
            if (e.message == "请重新登录") forget()
            error = text(errorText(e.message))
        } else {
            if (signedIn && working && online) {
                error = text(R.string.unconfirmed)
                return
            }
            if (signedIn) offline()
            error = text(
                when {
                    e is SSLException -> R.string.secure_failure
                    signedIn -> R.string.connection_lost
                    else -> R.string.login_network
                }
            )
        }
    }

    // 对话里的图：按「路径 + 大小」缓存最近 40 张，滚来滚去不重复要
    private val images = object : LinkedHashMap<String, androidx.compose.ui.graphics.ImageBitmap>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, androidx.compose.ui.graphics.ImageBitmap>?) = size > 40
    }

    /** 向电脑要这张图；电脑离线、图不在了、不让看都返回 null（界面上退回只写文件名） */
    suspend fun loadImage(path: String, size: Int): androidx.compose.ui.graphics.ImageBitmap? {
        val key = "$size:$path"
        synchronized(images) { images[key] }?.let { return it }
        val id = taskId
        if (device.isEmpty() || id.isEmpty()) return null
        val bytes = runCatching { bridge.image(device, id, path, size) }.getOrNull() ?: return null
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val img = bmp.asImageBitmap()
        if (size < SHARP) synchronized(images) { images[key] = img } // 最清楚的那张太占内存，看完就放掉
        return img
    }

    /** 视频的封面；要不到（文件不在、电脑版本旧）返回 null */
    private val posters = java.util.concurrent.ConcurrentHashMap<String, Poster>()
    suspend fun loadPoster(path: String): Poster? {
        val id = taskId
        if (device.isEmpty() || id.isEmpty()) return null
        posters["$id:$path"]?.let { return it }
        val r = runCatching { bridge.imageOf(device, id, path, 480) }.getOrNull() ?: return null
        val b = android.util.Base64.decode(r.optString("data"), android.util.Base64.DEFAULT)
        return Poster(if (b.isEmpty()) null else android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap()).also { if (posters.size > 40) posters.clear(); posters["$id:$path"] = it }
    }

    // 点开的图 / 视频（任务、路径）
    var picture by mutableStateOf<String?>(null)
    var video by mutableStateOf<Pair<String, String>?>(null)
    suspend fun mediaPart(id: String, path: String, offset: Long): org.json.JSONObject = try {
        bridge.ask(device, org.json.JSONObject().put("action", "media_part").put("id", id).put("path", path).put("offset", offset), 60_000)
    } catch (e: Rejected) {
        throw if (e.message == "不支持的操作") Rejected("电脑上的 ADE 要先更新，才能传视频和文档") else e
    }
    /** 交给手机上别的应用打开 */
    fun openOutside(f: java.io.File) {
        val c = getApplication<android.app.Application>()
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
        val uri = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".files", f)
        runCatching {
            c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { notice = "手机上没有能打开它的应用" }
    }
    private fun openDoc(id: String, path: String) {
        val name = path.substringAfterLast('/')
        notice = "正在从电脑取 $name…"
        viewModelScope.launch {
            val f = RemoteFile(java.io.File(getApplication<android.app.Application>().cacheDir, "media")) { mediaPart(id, path, it) }
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { f.open(); f.fetchAll { notice = "正在取 $name ${(it * 100).toInt()}%" } }
                notice = ""
                openOutside(f.file)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { notice = e.message ?: "没取到" } finally { f.close() }
        }
    }

    /** 连不上从什么时候开始的（0 = 连着）：网络抖一下不算断，悄悄重连；连续 12 秒都不行才说「电脑断开」 */
    private var downSince = 0L
    private fun shaky(): Boolean {
        val now = System.currentTimeMillis()
        if (downSince == 0L) downSince = now
        return now - downSince < 12_000
    }

    suspend fun stream() {
        val key = streamKey
        val id = taskId
        val limit = msgLimits[id] ?: 60
        downSince = 0L // 上次断开是切到后台之前的事，回来重新算
        while (signedIn && key == streamKey && taskId == id) {
            try {
                bridge.watch(device, id, limit).collect { update ->
                    if (key != streamKey || taskId != id) return@collect
                    devices = update.devices
                    if (update.overview == null) {
                        // 连着试了 8 秒都没接上（见 Bridge.route）才到这里
                        offline()
                        error = text(R.string.desktop_offline)
                    } else if (device.isNotEmpty() && update.device != device) {
                        // 不是你选的那台（服务器把你分到了另一台）：不认，当成你那台暂时连不上
                        offline()
                        error = "${devices[device] ?: "你选的电脑"} 暂时连不上，显示的是上次的内容；要看别的电脑去「设置 → 切换电脑」"
                    } else {
                        if (device.isEmpty()) { device = update.device; bridge.chosenDevice = update.device }
                        overview = edits.take(update.overview)
                        if (id.isNotEmpty() && selected == null && id == justCreated.first && System.currentTimeMillis() - justCreated.second < 60_000) {
                            // 刚建好，电脑的列表还没轮到它：等着，别当成「任务不在了」退回首页
                            detail = update.detail
                        } else if (id.isNotEmpty() && selected == null) {
                            openTask("")
                            notice = text(R.string.task_gone)
                        } else {
                            detail = update.detail
                            update.detail?.let { if (id.isNotEmpty()) { detailCache[id] = it; if (detailCache.size > 30) detailCache.keys.firstOrNull()?.let(detailCache::remove) } }
                        }
                        if (!online) error = ""
                        online = true
                        downSince = 0L
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // 刚断的头 12 秒：界面照旧（还算连着），每隔一会儿再连；超过了才报断开
                if (key == streamKey && taskId == id && (e is Rejected || !shaky())) fail(e)
            }
            delay(if (downSince != 0L && online) 600 else 1200)
        }
    }

    val tap = Tap()

    /** 刚新建的任务和时间 */
    private var justCreated = "" to 0L

    /** 点了会等电脑回话的按钮都走这里：[key] 那一个转圈，直到做完 */
    fun act(key: String, block: () -> Unit) {
        // 新建自己会连电脑，网络抖着也能点
        if (working || (!online && key != "btn/create")) return
        tap.start(key)
        block()
        if (!working) tap.clear(key)
    }

    private val edits = Edits()
    /** 一个一个来：置顶又取消，后点的不能先到 */
    private val editTurn = Mutex()

    /** 先改好给你看，再告诉电脑；没改成就恢复原样并说一声。不占着别的按钮 */
    private fun quick(done: String, change: (Overview) -> Overview, body: org.json.JSONObject, key: String = "") {
        val to = device
        val e = edits.begin(key, change)
        overview = edits.show()
        panel = null
        notice = done
        viewModelScope.launch {
            try {
                editTurn.withLock { bridge.writeFull(to, body) }
                edits.end(e, true)
            } catch (c: CancellationException) { throw c } catch (x: Exception) {
                edits.end(e, false)
                if (device == to) overview = edits.show()
                notice = if (x is Rejected) "没改成，恢复原样了：${x.message}" else "网络断了，不确定改没改成，等下以列表为准"
            }
        }
    }

    fun setTags(id: String, typed: String) {
        if (!online || id.isEmpty()) return
        quick(text(R.string.tags_saved), tagged(id, tagsOf(typed)), writeBody("tags", id).put("text", tagsOf(typed).joinToString(" ")))
        tag = ""
    }

    private fun launchAction(block: suspend () -> Unit) {
        if (working) return
        working = true
        error = ""
        val tapped = tap.key
        viewModelScope.launch {
            var ok = false
            try {
                block()
                ok = true
            } catch (e: Exception) {
                fail(e)
            } finally {
                working = false
                if (tap.done(ok)) viewModelScope.launch { delay(6000); tap.clear(tapped) }
            }
            sendingTask = ""
        }
    }

    fun openTask(id: String) {
        panel = null
        if (taskId == id && id.isNotEmpty()) return
        taskId = id
        // 进过的任务：先摆上次的内容（不再每次都「正在加载消息…」），新的到了再换
        detail = if (id.isEmpty()) null else detailCache[id]
        if (id.isNotEmpty() && detail == null) viewModelScope.launch {
            val old = bridge.savedDetail(id)
            if (taskId == id && detail == null) detail = old
        }
        if (id.isNotEmpty()) {
            settings = false
            parent?.let { lastTask[it.project] = it.id; projectId = it.project }
        }
    }

    fun openProject(project: Project, tasks: List<Task>) {
        projectId = project.id
        val target = tasks.find { it.id == lastTask[project.id] } ?: tasks.firstOrNull()
        if (target == null) panel = Panel.New else openTask(target.id)
    }

    /** 草稿里有语音说的：发出去要标一个小麦克风 */
    val voiceIn = mutableSetOf<String>()

    fun changeDraft(value: String) {
        drafts[taskId] = value
        if (value.isBlank()) voiceIn.remove(taskId)
    }

    // 发送固定短语（要你做的、常用的话、我先睡了、/compact）：不动输入框里写了一半的草稿
    fun sendFixed(id: String, text: String, onSent: () -> Unit = {}) {
        if (working || !online || text.isBlank()) return
        val at = detail?.lastAt ?: 0L
        val key = Triple("send-fixed", id, text)
        val requestId = requests.getOrPut(key) { UUID.randomUUID() }
        val keyAtStart = streamKey
        sendingTask = id
        outbox = id to text.trim()
        launchAction {
            try {
                bridge.write(device, "send", id, text, requestId, at, "")
            } catch (e: Rejected) {
                if (e.message?.contains("结果未知") != true) requests.remove(key)
                throw e
            }
            onSent()
            if (keyAtStart != streamKey) return@launchAction
            requests.remove(key)
            notice = this.text(R.string.sent)
        }
    }

    /** 回复里的组件：发出去，再告诉电脑这一块已经发过（两边都显示「已发送」） */
    fun sendAde(id: String, key: String, text: String, onSent: () -> Unit) {
        // 它正用选项问你：这时发过去会被当成那个问题的回答
        if (detail?.asking != null || detail?.termMenu != null) { notice = "先回答下面卡片里的问题，再发这个"; return }
        if (!online) { notice = "电脑不在线，连上了再发"; return }
        val to = device
        sendFixed(id, text) {
            onSent()
            viewModelScope.launch { runCatching { bridge.writeJson(to, writeBody("ade_sent", id).put("key", key).put("text", text)) } }
        }
    }

    /** 接到输入框里，先不发 */
    fun putInDraft(id: String, text: String) {
        val cur = drafts[id].orEmpty()
        drafts[id] = if (cur.isBlank()) text else cur.trimEnd() + "\n" + text
        notice = "放进输入框了"
    }

    /** 「还没送到 · 取回」：电脑不再重试，那句话放回输入框（输入框里有字就接在后面） */
    fun takeBack(id: String) = bringBack("take_back", id, "", "取回了，在输入框里")

    /** 排着、它还没收到的话撤回来，放回输入框改 */
    fun recall(id: String, q: QueuedSend) = bringBack("recall", id, q.sent, "撤回了，在输入框里")

    private fun bringBack(action: String, id: String, sent: String, done: String) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        launchAction {
            val r = bridge.writeFull(device, org.json.JSONObject().put("action", action).put("id", id).put("text", sent).put("requestId", requestId.toString()))
            val back = r.optString("text").trim()
            if (back.isNotEmpty()) {
                val cur = drafts[id].orEmpty()
                drafts[id] = if (cur.isBlank()) back else cur + "\n" + back
            }
            outbox = null
            notice = if (back.isNotEmpty()) done else "已停止重试"
        }
    }

    /** 任务菜单：改名 / 归档 / 删掉 / 换一家接着做（跟电脑上任务菜单一样） */
    fun taskAction(action: String, id: String, text: String = "", spec: ModelSpec? = null) {
        if (!online || id.isEmpty()) return
        val body = writeBody(action, id).put("text", text)
        when (action) {
            "rename" -> return quick("改好了", renamed(id, text), body)
            "move" -> return quick("移过去了，对话都在，还在原来的目录里干活", moved(id, text), body.put("project", text))
            "archive" -> { openTask(""); return quick("归档了，电脑上还能找回", gone(id), body) }
            "remove" -> { openTask(""); return quick("删掉了，7 天内能在「设置 → 回收站」恢复", gone(id), body, "gone:$id") }
        }
        if (working) return
        launchAction {
            if (spec != null) body.put(
                "spec",
                org.json.JSONObject().put("cli", spec.cli)
                    .put("model", spec.model.ifBlank { null } ?: org.json.JSONObject.NULL)
                    .put("effort", spec.effort.ifBlank { null } ?: org.json.JSONObject.NULL)
            )
            val r = bridge.writeFull(device, body)
            panel = null
            when (action) {
                "switch_vendor" -> { notice = "换好了，新任务读了交接接着做"; openTask(r.optString("id")) }
            }
        }
    }

    // 定时任务（跟电脑上那页同一份）
    internal var scheds by mutableStateOf<List<Sched>?>(null)
    internal var schedZone by mutableStateOf<java.time.ZoneId>(java.time.ZoneId.systemDefault())
    internal var schedCancel by mutableStateOf(emptySet<String>())
    /** 刚删掉的：名字和撤销要用的东西 */
    internal var schedGone by mutableStateOf<Pair<String, org.json.JSONObject>?>(null)
    var schedScanning by mutableStateOf(false)
    var schedErr by mutableStateOf("")
    private var schedDevice = ""
    /** 从哪个任务点进来的；空 = 设置里看全部 */
    internal var schedTask by mutableStateOf<String?>(null)
    fun openScheds(task: String? = null) { schedTask = task; schedGone = null; panel = Panel.Schedules }
    fun loadScheds() {
        if (!online) return
        viewModelScope.launch { fetchScheds() }
    }
    private suspend fun fetchScheds() {
        val dev = device
        // 换了电脑：上一台的先清掉，别看着这台的名字、列着那台的定时
        if (schedDevice != dev) { scheds = null; schedCancel = emptySet(); schedGone = null; schedDevice = dev }
        try {
            var n = 0
            do {
                val r = bridge.writeFull(dev, org.json.JSONObject().put("action", "schedules").put("id", "schedules"))
                if (dev != device) return
                scheds = parseScheds(r); schedScanning = r.optBoolean("scanning"); schedErr = ""
                r.optString("zone").takeIf { it.isNotBlank() && it != "null" }?.let { z -> runCatching { schedZone = java.time.ZoneId.of(z) } }
                schedCancel = schedCancel.filter { id -> scheds.orEmpty().any { it.id == id } }.toSet()
                // 电脑第一次要翻一遍对话：等它翻完再取
                if (schedScanning) kotlinx.coroutines.delay(3000)
            } while (schedScanning && ++n < 10)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            schedErr = if (e.message == "不支持的操作") "电脑上的 ADE 要先更新到 0.2.6" else "没取到，稍后再试"
        }
    }
    private fun schedWrite(action: String, x: Sched) = writeBody(action, "schedules").put("target", x.id).put("on", x.on)
    internal fun setSched(x: Sched, on: Boolean) {
        if (working || !online) return
        launchAction {
            bridge.writeFull(device, schedWrite("schedule_set", x).put("on", on))
            notice = if (on) "接着按时跑了" else "停了，随时能再开"
            fetchScheds()
        }
    }
    internal fun deleteSched(x: Sched) {
        if (working || !online) return
        launchAction {
            val r = bridge.writeFull(device, schedWrite("schedule_delete", x))
            schedGone = r.optJSONObject("token")?.let { x.what to it }
            fetchScheds()
        }
    }
    internal fun undoSched() {
        val (_, token) = schedGone ?: return
        if (working || !online) return
        launchAction {
            bridge.writeFull(device, writeBody("schedule_undo", "schedules").put("token", token))
            schedGone = null; notice = "恢复了"; fetchScheds()
        }
    }
    internal fun cancelSched(x: Sched) {
        if (working || !online) return
        launchAction {
            bridge.writeFull(device, schedWrite("schedule_cancel", x))
            schedCancel = schedCancel + x.id; notice = "已经让它取消了"
            viewModelScope.launch { kotlinx.coroutines.delay(32_000); fetchScheds() }
        }
    }

    /** 用量统计（跟电脑上「用量」面板同一份） */
    var stats by mutableStateOf<org.json.JSONObject?>(null)
    var statsRange by mutableStateOf("d14")
    var statsCode by mutableStateOf(false)
    fun openStats() {
        panel = Panel.Stats
        if (!online) return
        viewModelScope.launch {
            stats = runCatching {
                bridge.writeFull(device, org.json.JSONObject().put("action", "stats").put("id", "stats").put("tz", java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()).toLong()))
            }.getOrNull() ?: stats
        }
    }

    /** 项目顺序：写回电脑左栏（两边一样） */
    fun setProjectOrder(ids: List<String>) {
        if (!online) return
        quick("顺序排好了，电脑上也一样", ordered(ids), writeBody("set_order", "rail").put("ids", org.json.JSONArray(ids)))
    }

    /** 置顶 / 取消置顶（任务或项目） */
    fun setPin(kind: String, id: String, on: Boolean) {
        if (!online || id.isEmpty()) return
        quick(if (on) "置顶了" else "取消置顶了", pinnedAs(kind, id, if (on) System.currentTimeMillis() else 0L), writeBody("pin", id).put("text", kind).put("on", on))
    }

    // 接待：(哪个接待, 内容)；常联系的人；按名字搜到的
    var reception by mutableStateOf<Pair<String, RcData>?>(null)
    var people by mutableStateOf<List<RcPerson>>(emptyList())
    var found by mutableStateOf<Pair<String, List<RcPerson>>>("" to emptyList())

    suspend fun loadReception(id: String) {
        try { reception = id to parseReception(ask(org.json.JSONObject().put("action", "reception").put("id", id))) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { if (reception?.first != id) notice = e.message ?: "没取到接待的内容" }
    }

    /** 看过了这个会话：消息渠道那边的未读数跟着减；没标成不要紧 */
    suspend fun receptionRead(id: String, message: String) {
        try { ask(org.json.JSONObject().put("action", "reception_read").put("id", id).put("target", message)) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) {}
    }

    /** 能发消息的是哪台：连着的那台没装消息桥，就借你另一台电脑发（话还在这个任务里，电脑不换） */
    private var peopleDevice: String? = null
    private suspend fun askPeople(q: String): org.json.JSONArray? {
        val body = org.json.JSONObject().put("action", "people").put("text", q)
        val order = (listOfNotNull(peopleDevice) + device + devices.keys).distinct().filter { it == device || it in devices }
        return firstGood(order, 6_000) { d -> bridge.ask(d, body, 20_000).optJSONArray("list").also { peopleDevice = d } }
    }

    /** 说的话是给人的（@@「某人」）：替你发过去，不发给 agent */
    private fun sayToPeople(id: String, typed: String) {
        val to = whoIn(typed); val body = WHO.replace(typed, "").trim()
        if (body.isEmpty()) { notice = "写上要跟 ${to.joinToString("、")} 说的话"; return }
        if (attachments[id].orEmpty().isNotEmpty()) { notice = "发给人的话暂时带不了图片和文件，先去掉附件"; return }
        launchAction {
            if (peopleDevice == null) askPeople("")
            val d = peopleDevice ?: device
            var left = typed
            for (n in to) {
                bridge.ask(d, writeBody("reception_send", id).put("target", n).put("text", body).put("on", true), 40_000)
                // 发给几个人、发到一半断了：发过的先去掉，再点发送不会重复发给他
                left = left.replace("@@「$n」", "")
                if (n != to.last()) drafts[id] = left.trimStart()
            }
            drafts.remove(id); whoPick = null
            notice = "已发给 " + to.joinToString("、")
        }
    }
    /** 说的名字对不上一个人：任务、说的名字、可能是谁（空 = 通讯录里没有） */
    var whoPick by mutableStateOf<Triple<String, String, List<String>>?>(null)

    suspend fun loadPeople(q: String) {
        val l = try { askPeople(q) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { if (q.isNotEmpty()) notice = e.message ?: "搜不了人"; null }
        val got = (0 until (l?.length() ?: 0)).mapNotNull { l?.optJSONObject(it) }.map { RcPerson(it.optString("name"), it.optString("avatar"), it.optString("tag"), it.optString("note")) }
        if (q.isEmpty()) { if (l != null) people = got } else found = q to got
    }

    private suspend fun receptionWrite(action: String, id: String, target: String, text: String, on: Boolean) =
        bridge.ask(device, writeBody(action, id).put("target", target).put("text", text).put("on", on), 40_000).optString("text")

    fun receptionAct(action: String, id: String, target: String = "", text: String = "", on: Boolean = true, clear: Boolean = false, done: () -> Unit = {}) {
        if (working || !online) return
        launchAction {
            notice = receptionWrite(action, id, target, text, on)
            if (clear) drafts[id] = ""
            done()
            loadReception(id)
        }
    }

    /** 接待里打的一句：给谁由电脑判断；done(true) 是拿不准，要你点一下 */
    fun receptionSay(id: String, chat: org.json.JSONObject, text: String, force: String, done: (Boolean) -> Unit) {
        if (working || !online) return
        launchAction {
            val r = bridge.ask(device, writeBody("reception_say", id).put("chat", chat).put("text", text).apply { if (force.isNotEmpty()) put("force", force) }, 60_000)
            if (r.optBoolean("unsure")) return@launchAction done(true)
            notice = r.optString("text")
            if (drafts[id]?.trim() == text) drafts[id] = ""
            done(false)
            loadReception(id)
        }
    }

    fun receptionSend(id: String, to: List<String>, text: String, sent: (String) -> Unit) {
        if (working || !online) return
        launchAction {
            for (n in to) { receptionWrite("reception_send", id, n, text, true); sent(n) }
            notice = "已发给 " + to.joinToString("、")
            drafts[id] = ""
            loadReception(id)
        }
    }

    // 回复里提到的文件（HTML 汇报、.md、日志）：向电脑要内容，在手机上看
    var fileView by mutableStateOf<FileContent?>(null)
    fun openFile(path: String) {
        if (!online) { notice = "连上电脑才打得开"; return }
        val id = taskId
        if (isImagePath(path)) { picture = path; return }
        if (isVideoPath(path)) { video = id to path; return }
        if (isDocPath(path)) return openDoc(id, path)
        fileView = FileContent(path.substringAfterLast('/'), "", "", loading = true)
        panel = Panel.FileView
        viewModelScope.launch {
            fileView = try {
                val r = bridge.writeFull(device, org.json.JSONObject().put("action", "file").put("id", id).put("path", path))
                FileContent(r.optString("name"), r.optString("kind"), r.optString("text"))
            } catch (e: Exception) {
                FileContent(path.substringAfterLast('/'), "error", e.message ?: "打不开")
            }
        }
    }

    /** 只读请求（git、交接状态、版本……）：电脑回什么就给什么 */
    private suspend fun ask(body: org.json.JSONObject) = bridge.writeFull(device, body.put("id", body.optString("id", taskId)))
    private fun writeBody(action: String, id: String) = org.json.JSONObject().put("action", action).put("id", id).put("requestId", UUID.randomUUID().toString())

    /** 点开的那个文件改了什么：路径；内容（null 是还在读） */
    var diffPath by mutableStateOf("")
    var diff by mutableStateOf<org.json.JSONObject?>(null)
    fun openDiff(path: String, steps: List<String>) {
        if (!online) { notice = "连上电脑才看得到改动"; return }
        diffPath = path; diff = null; panel = Panel.Diff
        val body = org.json.JSONObject().put("action", "step_diff").put("id", taskId).put("path", path).put("steps", org.json.JSONArray(steps))
        viewModelScope.launch {
            val r = runCatching { ask(body) }.getOrElse { org.json.JSONObject().put("err", "这次没读到，关掉再点一次") }
            if (diffPath == path) diff = r
        }
    }

    /** 复制一步的命令 / 报错：手机上是截过的，向电脑要全文；要不到就复制看得见的这段，并说清楚 */
    fun copyStep(step: LiveStep, out: Boolean, put: (String) -> Unit) {
        val shown = if (out) step.out else step.cmd.ifBlank { step.text.removePrefix("运行 ") }
        if (!shown.endsWith("…")) { put(shown); return }
        val task = taskId
        viewModelScope.launch {
            val body = org.json.JSONObject().put("action", "step_text").put("id", task).put("step", step.id).put("out", out).put("shown", shown)
            val full = if (online && step.id.isNotEmpty()) runCatching { ask(body).optString("text") }.getOrNull()?.takeIf { it.isNotEmpty() } else null
            put(full ?: shown)
            if (full == null) notice = "只复制到看得见的这段"
        }
    }

    // 这个任务的 git：分支、几处没提交的改动、几个没推的提交
    var git by mutableStateOf<org.json.JSONObject?>(null)
    fun loadGit(id: String) {
        git = null
        if (!online || id.isEmpty()) return
        viewModelScope.launch { git = runCatching { ask(org.json.JSONObject().put("action", "git").put("id", id)) }.getOrNull()?.takeIf { it.optBoolean("repo") } }
    }

    // 远程交接（对齐 Mac）：交出去 / 收回来是让任务里的 agent 按 mini-handoff 去做；看日志、暂停是电脑直接跑脚本
    /** 交给远程机器用哪个模型：任务自己的在那边能用就用；用不了返回原因，让用户换一个那边能用的 */
    data class HandoffPick(val cli: String, val model: String, val label: String)
    fun handoffChoices(host: HostInfo): List<HandoffPick> = host.models
        .filter { it.works != false && it.cli in listOf("agy", "codex") }
        .flatMap { m ->
            val vs = m.variants.filter { it.id.isNotBlank() && it.works != false }
            if (vs.isEmpty()) listOf(HandoffPick(m.cli, "", m.name)) else vs.map { HandoffPick(m.cli, it.id, "${m.name} · ${it.name.ifBlank { it.id }}") }
        }
    fun handoffFit(task: Task, host: HostInfo): Pair<HandoffPick?, String> {
        val cli = task.cli.ifBlank { "claude" }
        val tool = toolName(cli)
        if (cli !in listOf("agy", "codex")) return null to "$tool 在那边接不了"
        val m = host.models.find { it.cli == cli } ?: return null to "那边没装 $tool"
        if (m.works == false) return null to "那边的 $tool 用不了${if (m.fail.isNotBlank()) "：${m.fail}" else ""}"
        val v = if (task.model.isBlank()) null else m.variants.find { it.id == task.model || it.id.contains("-${task.model}-") }
        if (task.model.isNotBlank() && m.variants.isNotEmpty() && (v == null || v.works == false)) return null to "那边的 $tool 没有 ${prettyModel(task.model)}"
        return HandoffPick(cli, v?.id ?: task.model, v?.name ?: m.name) to ""
    }
    fun handoffTell(id: String, host: HostInfo, take: Boolean, wait: Boolean = false, pick: HandoffPick? = null) {
        val env = "（运行 handoff.sh 时加环境变量 HANDOFF_MINI=${host.target}）"
        val task = overview.tasks.find { it.id == id }
        val flags = pick?.let { " -e ${it.cli}${if (it.model.isNotBlank()) " -m ${it.model}" else ""}" }.orEmpty()
        val own = task?.let { taskSpecLabel(it, overview.models) }.orEmpty()
        val text = if (!take) "用 mini-handoff 把这个任务交给 ${host.name}$env：按 SKILL 的模板写好 .handoff/HANDOFF.md，再 handoff.sh send$flags，最后告诉我提交号和那边开始了没有。"
        else "用 mini-handoff 把 ${host.name} 上的活收回本机$env${if (wait) "，等它跑完当前这轮再收（take -w）" else ""}：按 SKILL 的「收回来」核实它做的改动，然后跟我汇报做了什么、有没有卡住、接下来本机做什么。本机接着用这个任务原来的模型${if (own.isNotBlank()) "（$own）" else ""}，不要换成那边用的。"
        panel = null
        submit("send", id, text)
    }
    fun handoffLog(id: String, host: HostInfo) {
        fileView = FileContent("${host.name} 的交接日志", "", "", loading = true)
        panel = Panel.FileView
        viewModelScope.launch {
            fileView = try {
                FileContent("${host.name} 的交接日志", "text", ask(org.json.JSONObject().put("action", "handoff").put("id", id).put("host", host.id).put("text", "log")).optString("text").ifBlank { "还没有日志" })
            } catch (e: Exception) { FileContent("${host.name} 的交接日志", "error", e.message ?: "看不了") }
        }
    }
    fun handoffStop(id: String, host: HostInfo) {
        if (working || !online) return
        launchAction { bridge.writeFull(device, writeBody("handoff_stop", id).put("host", host.id)); panel = null; notice = "${host.name} 已暂停" }
    }

    // 项目：加一个（只写名字就在 ADE 工作区里建；写了电脑上的目录要是已有的）、改名
    fun addProject(name: String, dir: String) {
        if (working || !online) return
        launchAction {
            val r = bridge.writeFull(device, writeBody("add_project", "").put("name", name).put("text", dir))
            panel = null; projectId = r.optString("id"); notice = "项目加好了"
        }
    }
    fun renameProject(id: String, name: String) {
        if (!online) return
        quick("改好了", projectRenamed(id, name), writeBody("rename_project", id).put("text", name))
    }

    // Codex 免费重置：只有一次机会，界面上要再确认一次才发
    var codexResets by mutableStateOf<org.json.JSONObject?>(null)
    fun loadCodexResets() {
        if (!online) return
        viewModelScope.launch { codexResets = runCatching { ask(org.json.JSONObject().put("action", "codex_resets")) }.getOrNull() }
    }
    fun useCodexReset(creditId: String) {
        if (working || !online) return
        launchAction {
            val out = bridge.writeFull(device, writeBody("codex_reset", taskId).put("text", creditId)).optString("text")
            notice = when (out) { "reset" -> "Codex 周额度已重置"; "nothingToReset" -> "现在没用掉额度，不用重置（次数没扣）"; "noCredit" -> "这次重置已经没了"; "alreadyRedeemed" -> "这次重置之前已经用过了"; else -> "发出去了，看一下用量变了没有" }
            codexResets = null; loadCodexResets()
        }
    }

    // 各 CLI 的版本和升级（电脑上的）
    var cliVersions by mutableStateOf<org.json.JSONObject?>(null)
    fun loadCliVersions() {
        if (!online) return
        viewModelScope.launch { cliVersions = runCatching { ask(org.json.JSONObject().put("action", "cli_updates")) }.getOrNull() }
    }
    fun updateCli(cli: String) {
        if (working || !online) return
        launchAction { bridge.writeFull(device, writeBody("update_cli", taskId).put("text", cli)); notice = "电脑开始检查更新了" }
        viewModelScope.launch { kotlinx.coroutines.delay(8000); loadCliVersions() }
    }

    // 使用说明：电脑上那一页
    /** 回收站：删掉的任务；null 是还在读 */
    internal var trash by mutableStateOf<List<Trashed>?>(null)
    var trashErr by mutableStateOf("")
    // ---- 写成专业 prompt ----
    internal var asking by mutableStateOf<AskSheet?>(null)
    /** 哪个输入框 → 原文、换上去的 */
    private val askSwap = mutableStateMapOf<String, Pair<String, String>>()
    private var askJob: kotlinx.coroutines.Job? = null
    private fun askBox(to: String) = if (to.isEmpty()) newPrompt else drafts[to].orEmpty()
    private fun setAskBox(to: String, v: String) { if (to.isEmpty()) newPrompt = v else drafts[to] = v }
    fun askOn(to: String) = askSwap[to]?.second == askBox(to)
    /** 任务 → 点过的是哪次提醒；你又说了新的、还没说清才再提醒 */
    private val nudgeSeen = mutableStateMapOf<String, Long>()
    internal fun nudgeOf(id: String): Nudge? = detail?.nudge?.takeIf { it.at != nudgeSeen[id] }
    fun toggleAsk(to: String) {
        if (askBusy(to)) { closeAsk(); return }
        val cur = askBox(to); val last = askSwap.remove(to)
        if (last?.second == cur) { setAskBox(to, last.first); return }
        // 任务里空着也行：从最近说的几句里挑没说清的
        if (cur.isBlank() && to.isEmpty()) { notice = "先写一句你想要的，再点这里"; return }
        val nudge = if (to.isEmpty()) null else nudgeOf(to)
        nudge?.let { nudgeSeen[to] = it.at }
        asking = AskSheet(to, cur.trim(), nudge = nudge); loadAsk()
    }
    /** 正在写：不弹面板，输入框上面一条小字；写好了才打开 */
    internal fun askBusy(to: String) = asking?.let { it.to == to && it.res == null } == true
    fun loadAsk() {
        val a = asking ?: return
        val open = panel == Panel.Ask
        asking = a.copy(res = null, picks = emptyMap())
        askJob?.cancel()
        askJob = viewModelScope.launch {
            val body = org.json.JSONObject().put("action", "ask_help").put("id", a.to).put("text", a.text).put("not", org.json.JSONArray(a.not)).put("fine", true)
            var say = "没答上来，再试一次"
            val res = try { bridge.ask(device, body, 60_000).let { if (it.optBoolean("fine")) { say = if (a.text.isEmpty()) "最近说的都清楚，不用改写。想改哪句，写在输入框里再点" else "已经说清楚了，不用改"; null } else parseAsk(it) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { say = if (e.message == "不支持的操作") "电脑上的 ADE 要先更新，才能用这个" else e.message ?: say; null }
            if (asking?.to != a.to) return@launch
            // 没有要改的、没答上来：一句话说完；重写时没成，原来那份留着
            if (res == null) { notice = say; if (open) asking = a else asking = null; return@launch }
            // 正开着别的面板：等关了再打开，不抢；已经走开了就算了
            if (a.to.isNotEmpty()) snapshotFlow { panel }.first { it == null || it == Panel.Ask }
            if (if (a.to.isEmpty()) panel != Panel.New && panel != Panel.Ask else taskId != a.to) { asking = null; return@launch }
            // 等的时候又改了字：不拿旧的盖掉
            if (askBox(a.to).trim() != a.text) { asking = null; notice = "内容改过了，再点一次"; if (panel == Panel.Ask) panel = null; return@launch }
            asking = asking?.copy(res = res); panel = Panel.Ask
        }
    }
    fun pickAsk(i: Int, k: Int) { asking = asking?.let { it.copy(picks = if (it.picks[i] == k) it.picks - i else it.picks + (i to k)) } }
    fun otherAsk() {
        val a = asking ?: return
        asking = a.copy(not = (a.not + a.res?.ask.orEmpty().flatMap { q -> q.opts.map { it.term } }).takeLast(24)); loadAsk()
    }
    fun useAsk() {
        val a = asking ?: return; val now = askText(a.res ?: return, a.picks)
        askSwap[a.to] = askBox(a.to) to now; setAskBox(a.to, now); closeAsk()
    }
    /** 从新建任务来的，回到新建任务 */
    fun closeAsk() { askJob?.cancel(); panel = if (asking?.to == "") Panel.New else null; asking = null }

    fun openTrash() {
        trash = null; trashErr = ""; panel = Panel.Trash
        val dev = device
        viewModelScope.launch {
            try { val l = parseTrash(ask(org.json.JSONObject().put("action", "trash"))); if (dev == device) trash = l }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { trashErr = e.message ?: "没取到" }
        }
    }
    internal fun restore(t: Trashed) {
        if (!online) return
        val dev = device
        trash = trash?.filter { it.id != t.id }
        viewModelScope.launch {
            try {
                bridge.writeFull(dev, writeBody("trash_restore", t.id))
                if (dev == device) overview = edits.drop("gone:${t.id}")
                notice = "恢复了「${t.title.take(20)}」"
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (dev == device && trash?.none { it.id == t.id } == true) trash = (trash.orEmpty() + t).sortedByDescending { it.at }
                notice = "恢复失败：${e.message ?: "网络断了"}"
            }
        }
    }

    fun openGuide() = openPage("guide", "使用说明")

    /** 电脑上现成的一页（使用说明、我的习惯），按手机现在的外观配色 */
    fun openPage(action: String, name: String) {
        fileView = FileContent(name, "", "", loading = true)
        panel = Panel.FileView
        viewModelScope.launch {
            fileView = try {
                val r = ask(org.json.JSONObject().put("action", action).put("look", Looks.now.id))
                val l = Looks.now
                FileContent(name, r.optString("kind"), if (action == "habits_page") inLook(r.optString("text"), l) else r.optString("text"))
            } catch (e: Exception) { FileContent(name, "error", e.message ?: "打不开") }
        }
    }

    // 正在看的子代理：哪个任务的、哪一个
    var subTask by mutableStateOf("")
    var subId by mutableStateOf("")
    val subDrafts = androidx.compose.runtime.mutableStateMapOf<String, String>()

    fun openSubs(task: Task) {
        // 老版本电脑不给编号，点开也取不到内容
        if (task.subs.any { it.id.isEmpty() }) { notice = "更新电脑上的 ADE 后才能查看子代理"; return }
        subTask = task.id; subId = (task.subs.firstOrNull { it.running } ?: task.subs.first()).id; panel = Panel.Subs
    }

    suspend fun subLines(task: String, sub: String): List<Line> =
        ask(org.json.JSONObject().put("action", "subagent").put("id", task).put("path", sub)).optJSONArray("messages")
            ?.let { l -> (0 until l.length()).map { l.getJSONObject(it) } }.orEmpty()
            .map { Line(it.optString("role"), it.optString("text"), it.optLong("at")) }

    fun subTell(task: String, x: SubAgent, text: String) = act("sub/say") {
        launchAction {
            bridge.write(device, "send", task, subSay(x, text), UUID.randomUUID())
            if (subDrafts[x.id] == text) subDrafts.remove(x.id)
            notice = "已交给主代理转过去"
        }
    }

    fun subHalt(task: String, x: SubAgent) = act("sub/stop") {
        launchAction {
            bridge.write(device, "send", task, subStop(x), UUID.randomUUID())
            notice = "已经让主代理去停了"
        }
    }

    /** 停掉一条后台命令（任务不受影响） */
    fun stopJob(id: String, pid: Long) = act("job/$pid") {
        launchAction {
            bridge.write(device, "stop_job", id, pid.toString(), UUID.randomUUID())
            notice = "停掉了"
        }
    }

    fun interrupt(id: String) {
        if (working || !online) return
        val key = Triple("interrupt", id, System.currentTimeMillis().toString())
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            bridge.write(device, "interrupt", id, "", requestId)
            if (keyAtStart != streamKey) return@launchAction
            notice = text(R.string.interrupted)
        }
    }

    fun setTranslate(id: String, mine: Boolean, its: Boolean) {
        if (working || !online) return
        launchAction {
            val t = bridge.ask(device, writeBody("translate", id).put("in", mine).put("out", its), 20_000).optJSONObject("translate") ?: return@launchAction
            if (taskId == id) detail = detail?.copy(translate = t.optBoolean("in") to t.optBoolean("out"))
        }
    }

    /** Claude 的 Ultracode：拨了马上变，没存上再拨回去 */
    fun setUltra(id: String, on: Boolean) {
        if (!online || detail?.ultra == null) return
        if (taskId == id) detail = detail?.copy(ultra = on)
        viewModelScope.launch {
            try { notice = bridge.ask(device, writeBody("ultra", id).put("on", on), 20_000).optString("note") }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (taskId == id) detail = detail?.copy(ultra = !on); notice = e.message ?: "没改成" }
        }
    }

    fun setPerm(id: String, perm: String) {
        if (working || !online) return
        val key = Triple("perm", id, perm)
        val requestId = requests.getOrPut(key) { UUID.randomUUID() }
        val keyAtStart = streamKey
        launchAction {
            try {
                bridge.write(device, "perm", id, perm, requestId)
            } catch (e: Rejected) {
                if (e.message?.contains("结果未知") != true) requests.remove(key)
                throw e
            }
            if (keyAtStart != streamKey) return@launchAction
            requests.remove(key)
            panel = null
            notice = text(R.string.perm_saved)
        }
    }

    fun chooseMenu(targetId: String, optionKey: String, question: String) {
        if (working || !online) return
        menuPickedAt[targetId] = System.currentTimeMillis()
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val body = JSONObject()
                .put("action", "choose_menu")
                .put("id", targetId)
                .put("requestId", requestId.toString())
                .put("key", optionKey)
                .put("question", question)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            notice = text(R.string.sent)
        }
    }

    /** 密码直接交给电脑上那条命令：手机上不留、不进草稿和对话。text 为空就是不输了、停掉 */
    fun answerSecret(id: String, job: String, text: String?) {
        if (working || !online) return
        launchAction {
            val body = JSONObject().put("action", if (text == null) "secret_cancel" else "secret_answer").put("id", id)
                .put("requestId", UUID.randomUUID().toString()).put("job", job)
            if (text != null) body.put("text", text)
            bridge.writeJson(device, body)
        }
    }

    fun sendTermKey(targetId: String, keyName: String) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val body = JSONObject()
                .put("action", "term_key")
                .put("id", targetId)
                .put("requestId", requestId.toString())
                .put("key", keyName)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            notice = text(R.string.sent)
        }
    }

    fun toggleFeedExpanded(id: String) {
        if (id in feedExpanded) feedExpanded.remove(id) else feedExpanded.add(id)
    }

    fun openModelPicker(mode: ModelPickerMode) {
        modelPickerMode = mode
        panel = Panel.ModelPicker
    }

    fun openCrossReview(task: Task) {
        val saved = detail?.reviewSpec
        val defaultCli = if (task.cli == "codex") "claude" else "codex"
        val fallbackModel = overview.models.find { it.cli == defaultCli } ?: overview.models.firstOrNull()
        reviewDraftSpec = saved ?: ModelSpec(
            cli = fallbackModel?.cli ?: defaultCli,
            model = fallbackModel?.defaultVariant.orEmpty(),
            effort = fallbackModel?.defaultEffort?.ifBlank { "high" } ?: "high"
        )
        reviewFocus = ""
        panel = Panel.CrossReview
    }

    fun setTaskModel(id: String, model: String, effort: String) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val body = JSONObject()
                .put("action", "set_task_model")
                .put("id", id)
                .put("requestId", requestId.toString())
                .put("model", model)
                .put("effort", effort)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            panel = null
            notice = "已更新模型设置"
        }
    }

    /** 换回自己选的型号（安全检查拦下来以后，Claude Code 会自己换成别的） */
    fun swapBack(id: String) {
        if (working || !online) return
        launchAction { notice = bridge.ask(device, writeBody("model_swap_back", id), 40_000).optString("note") }
    }

    /** 接待回消息用的模型；null 是改回跟主任务 */
    fun setReceptionModel(id: String, spec: ModelSpec?) {
        if (working || !online) return
        launchAction {
            notice = bridge.ask(device, writeBody("reception_model", id).put("spec", spec?.let { JSONObject().put("model", it.model).put("effort", it.effort) } ?: JSONObject.NULL), 40_000).optString("text")
            panel = null
            loadReception(id)
        }
    }

    fun setKidSpec(id: String, spec: ModelSpec?) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val specJson = spec?.let {
                JSONObject().put("cli", it.cli)
                    .apply {
                        if (it.model.isNotBlank()) put("model", it.model)
                        if (it.effort.isNotBlank()) put("effort", it.effort)
                    }
            } ?: JSONObject.NULL
            val body = JSONObject()
                .put("action", "set_kid_spec")
                .put("id", id)
                .put("requestId", requestId.toString())
                .put("spec", specJson)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            panel = null
            notice = if (spec == null) "子任务已改回跟随主 agent" else "已设置子任务模型"
        }
    }

    fun setReviewSpec(id: String, spec: ModelSpec?) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            // 之前关了自动评审：选了模型就是要用，先打开（两次请求放在一起，分开点第二次会被当成重复点击丢掉）
            if (spec != null && detail?.reviewOff == true) bridge.writeJson(device, JSONObject().put("action", "set_review_off").put("id", id).put("requestId", UUID.randomUUID().toString()).put("off", false))
            val specJson = spec?.let {
                JSONObject().put("cli", it.cli)
                    .apply {
                        if (it.model.isNotBlank()) put("model", it.model)
                        if (it.effort.isNotBlank()) put("effort", it.effort)
                    }
            } ?: JSONObject.NULL
            val body = JSONObject()
                .put("action", "set_review_spec")
                .put("id", id)
                .put("requestId", requestId.toString())
                .put("spec", specJson)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            panel = null
            notice = if (spec == null) "交叉评审已改回自动换模型" else "已设置交叉评审模型"
        }
    }

    fun setReviewOff(id: String, off: Boolean) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val body = JSONObject()
                .put("action", "set_review_off")
                .put("id", id)
                .put("requestId", requestId.toString())
                .put("off", off)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            notice = if (off) "已关闭自动交叉评审" else "已开启自动交叉评审"
        }
    }

    fun startCrossReview(targetId: String, spec: ModelSpec?, focus: String) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val specJson = spec?.let {
                JSONObject().put("cli", it.cli)
                    .apply {
                        if (it.model.isNotBlank()) put("model", it.model)
                        if (it.effort.isNotBlank()) put("effort", it.effort)
                    }
            } ?: JSONObject.NULL
            val body = JSONObject()
                .put("action", "cross_review")
                .put("id", targetId)
                .put("requestId", requestId.toString())
                .put("spec", specJson)
                .put("focus", focus)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            panel = null
            notice = "交叉评审已派出，审完会交回主 agent"
        }
    }

    fun setCompactAt(taskId: String, pct: Int?) {
        if (working || !online) return
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val body = JSONObject()
                .put("action", "set_compact_at")
                .put("id", taskId)
                .put("requestId", requestId.toString())
                .put("pct", pct ?: JSONObject.NULL)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            notice = if (pct == null) "已改回各家默认自动压缩" else "已设为上下文 $pct% 自动压缩"
        }
    }

    fun answerQuestion(targetId: String, tool: String, answers: JSONArray) {
        if (working || !online) return
        menuPickedAt[targetId] = System.currentTimeMillis()
        val requestId = UUID.randomUUID()
        val keyAtStart = streamKey
        launchAction {
            val body = JSONObject()
                .put("action", "answer_question")
                .put("id", targetId)
                .put("requestId", requestId.toString())
                .put("tool", tool)
                .put("answers", answers)
            bridge.writeJson(device, body)
            if (keyAtStart != streamKey) return@launchAction
            notice = text(R.string.sent)
        }
    }

    // 网络结果未知时沿用请求 ID，收到明确结果后再允许同样的话作为新消息发出。
    // 手机传到电脑上的图（每个任务一串，按「[图1]」「[图2]」的顺序）；发出去后清掉
    val attachments = mutableStateMapOf<String, List<String>>()
    var uploading by mutableStateOf(false)

    /** 选了一张图：缩到最长边 2000、转成 JPEG 传给电脑，输入框里插一个「[图N]」；别的文件原样传，插「[文件N]」 */
    /** 手机没有能用的语音识别：录音交给电脑转成字 */
    suspend fun transcribe(id: String, audio: ByteArray): String {
        val body = org.json.JSONObject().put("action", "transcribe").put("id", id)
            .put("data", android.util.Base64.encodeToString(audio, android.util.Base64.NO_WRAP))
        // 连着的那台先转；它转不了（没给语音识别权限）或者几秒没回音，你的另一台电脑也转，谁先出来用谁的。
        // 只借它转字，话还是发到你选的那台
        val order = (listOfNotNull(asrDevice) + device + devices.keys).distinct().filter { it == device || it in devices }
        return firstGood(order, 3_000L + audio.size / 40) { d ->
            try {
                bridge.ask(d, body, 45_000).optString("text").also { asrDevice = d }
            } catch (e: Rejected) {
                throw if (e.message == "不支持的操作") Rejected("电脑上的 ADE 要更新到新版，才能帮手机转文字") else e
            } catch (e: java.io.IOException) {
                throw Rejected("${devices[d] ?: "电脑"} 没回音，没转成字，再说一次")
            }
        }
    }
    /** 上次是哪台转成的：下次先找它 */
    private var asrDevice: String? = null

    /** 语音判断你说完了：哪个任务、什么时候开始倒计时（转完就发）；点倒计时就不发 */
    var autoSend by mutableStateOf<Pair<String, Long>?>(null)
    /** 这一圈转多久 */
    var autoSendMs = 2000L
    var autoSendCancel: (() -> Unit)? = null
    /** 松手后在判断说完没有：输入框上面写一行，不用猜它在干嘛 */
    var voiceHint by mutableStateOf("")

    /** 一次说话结束：让电脑换一个干净的模型会话备着（同一个会话攒着前面的口述会变慢、被带偏） */
    fun endVoiceSession(log: String = "") {
        val head = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + " " + android.os.Build.MODEL
        viewModelScope.launch { runCatching { bridge.ask(device, org.json.JSONObject().put("action", "voice_end").put("id", "").put("log", if (log.isEmpty()) "" else "$head\n$log"), 10_000) } }
    }

    /** 一段说完了：交给电脑上的快模型读（整理全文 / 是不是指令 / 说完了没有），读不了就是 null */
    suspend fun readVoice(id: String, text: String, ctx: org.json.JSONObject): org.json.JSONObject? = runCatching {
        val body = org.json.JSONObject().put("action", "voice_read").put("id", id).put("text", text).put("ctx", ctx)
        // 连着的那台答不上来（没有能用的模型）：你另一台电脑来读
        val order = (listOfNotNull(readDevice) + device + devices.keys).distinct().filter { it == device || it in devices }
        firstGood(order, 5_000) { d -> (bridge.ask(d, body, 12_000).optJSONObject("res") ?: error("没答上来")).also { readDevice = d } }
    }.getOrNull()
    private var readDevice: String? = null

    /** 说着话：把听到的改对错字。返回电脑上 hearfix 的答复（{text} / "clear" / "wait" / "fail"）；电脑太旧是 null */
    suspend fun liveVoice(id: String, x: org.json.JSONObject): Any? = runCatching {
        bridge.ask(readDevice ?: device, x.put("action", "voice_live").put("id", id), 5_000).opt("res")
    }.getOrElse { if (it is CancellationException) throw it; if (it is Rejected && it.message == "不支持的操作") null else "fail" }

    /** 按下麦克风：让电脑先把改错字的模型起好（第一句要等它起来） */
    fun warmVoice(id: String) {
        for (d in (devices.keys + device)) viewModelScope.launch { runCatching { bridge.ask(d, org.json.JSONObject().put("action", "voice_warm").put("id", id), 10_000) } }
        if (people.isEmpty()) viewModelScope.launch { loadPeople("") }
    }

    /** 改一段：改好了回调（改不了就不回调） */
    fun fixVoice(id: String, raw: String, done: (String) -> Unit) {
        if (raw.trim().length < 2) return
        viewModelScope.launch {
            val fixed = runCatching {
                val r = bridge.ask(device, org.json.JSONObject().put("action", "voice_polish").put("id", id).put("text", raw), 30_000)
                if (r.isNull("text")) null else r.optString("text").trim().ifBlank { null }
            }.getOrNull() ?: return@launch
            if (fixed != raw.trim()) done(fixed)
        }
    }

    /** 说的话放进输入框后，电脑再改一遍错字、补标点；改好时那段话还在输入框里就换掉（跟电脑上一样） */
    fun polishVoice(id: String, raw: String) {
        if (raw.trim().length < 4) return
        viewModelScope.launch {
            val fixed = runCatching {
                val r = bridge.ask(device, org.json.JSONObject().put("action", "voice_polish").put("id", id).put("text", raw), 40_000)
                if (r.isNull("text")) null else r.optString("text").trim().ifBlank { null }
            }.getOrNull() ?: return@launch
            val cur = drafts[id].orEmpty()
            if (fixed != raw && cur.contains(raw)) drafts[id] = cur.replace(raw, fixed)
        }
    }

    fun attachImage(id: String, uri: android.net.Uri) = attachMedia(id, uri)
    /** 相册里选的：图照旧压一下再传；视频原样分段传 */
    fun attachMedia(id: String, uri: android.net.Uri, put: ((String, String) -> Unit)? = null) {
        val type = getApplication<Application>().contentResolver.getType(uri).orEmpty()
        if (type.startsWith("video/")) attachBig(id, uri, "视频", put) else attach(id, uri, image = true, put)
    }
    fun attachFile(id: String, uri: android.net.Uri) {
        val type = getApplication<Application>().contentResolver.getType(uri).orEmpty()
        when {
            type.startsWith("image/") -> attach(id, uri, image = true)
            type.startsWith("video/") -> attachBig(id, uri, "视频")
            sizeOf(uri) > 6L shl 20 -> attachBig(id, uri, "文件")
            else -> attach(id, uri, image = false)
        }
    }
    private fun sizeOf(uri: android.net.Uri): Long =
        getApplication<Application>().contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L } ?: -1L

    /** 大文件（视频）：每 3MB 一段发给电脑，电脑收齐了拼起来；输入框里放「[视频1]」 */
    private fun attachBig(id: String, uri: android.net.Uri, kind: String, put: ((String, String) -> Unit)? = null) {
        if (!online || uploading || id.isEmpty()) return
        uploading = true
        viewModelScope.launch {
            try {
                val cr = getApplication<Application>().contentResolver
                var name = if (kind == "视频") "手机的视频.mp4" else "手机文件"
                cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
                val size = sizeOf(uri)
                if (size > 300L shl 20) throw java.io.IOException("太大了（超过 300MB），请用电脑上传")
                val part = 3 shl 20
                val total = if (size > 0) ((size + part - 1) / part).toInt().coerceAtLeast(1) else -1
                val up = UUID.randomUUID().toString()
                var path = ""
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    cr.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(part)
                        var index = 0
                        // 读满一段再发；长度不知道的，按读到最后一段才定总段数
                        var next = readFull(input, buf)
                        while (next > 0) {
                            val chunk = buf.copyOf(next)
                            val peek = ByteArray(part)
                            val after = readFull(input, peek)
                            val n = if (total > 0) total else if (after > 0) index + 2 else index + 1
                            notice = "在传$kind ${index + 1}/${if (total > 0) total else "…"}"
                            val r = bridge.writeFull(device, org.json.JSONObject().put("action", "upload_part").put("id", id).put("requestId", UUID.randomUUID().toString())
                                .put("upload", up).put("index", index).put("total", if (after > 0) maxOf(n, index + 2) else index + 1).put("name", name)
                                .put("data", android.util.Base64.encodeToString(chunk, android.util.Base64.NO_WRAP)))
                            if (after <= 0) path = r.optString("path")
                            System.arraycopy(peek, 0, buf, 0, after.coerceAtLeast(0))
                            next = after
                            index++
                        }
                    } ?: throw java.io.IOException("读不出这个文件")
                }
                if (path.isEmpty()) throw java.io.IOException("$kind 没传完，再试一次")
                if (put != null) { put(kind, path); notice = "${kind}传到电脑了"; return@launch }
                val list = attachments[id].orEmpty() + "$kind:$path"
                attachments[id] = list
                val tag = "[$kind${list.count { it.startsWith("$kind:") }}]"
                val cur = drafts[id].orEmpty()
                drafts[id] = if (cur.isBlank()) tag else "$cur $tag"
                notice = "${kind}传到电脑了"
            } catch (e: Exception) {
                error = e.message ?: "${kind}没传上"
            } finally {
                uploading = false
            }
        }
    }
    private fun readFull(input: java.io.InputStream, buf: ByteArray): Int {
        var got = 0
        while (got < buf.size) {
            val r = input.read(buf, got, buf.size - got)
            if (r < 0) break
            got += r
        }
        return got
    }
    private fun attach(id: String, uri: android.net.Uri, image: Boolean, /** 不放进大输入框，交给调用的地方（卡片里的回答框） */ put: ((String, String) -> Unit)? = null) {
        if (!online || uploading || id.isEmpty()) return
        uploading = true
        viewModelScope.launch {
            try {
                val (name, data) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { if (image) encodeImage(uri) else encodeFile(uri) }
                val r = bridge.writeFull(
                    device,
                    org.json.JSONObject().put("action", "upload").put("id", id).put("requestId", UUID.randomUUID().toString()).put("name", name).put("data", data)
                )
                val kind = if (image) "图" else "文件"
                if (put != null) { put(kind, r.getString("path")); notice = "${if (image) "图片" else "文件"}传到电脑了"; return@launch }
                val list = attachments[id].orEmpty() + "$kind:${r.getString("path")}"
                attachments[id] = list
                val tag = "[$kind${list.count { it.startsWith("$kind:") }}]"
                val cur = drafts[id].orEmpty()
                drafts[id] = if (cur.isBlank()) tag else "$cur $tag"
                notice = if (image) "图片传到电脑了" else "文件传到电脑了"
            } catch (e: Exception) {
                error = e.message ?: "图片没传上"
            } finally {
                uploading = false
            }
        }
    }

    // 别的文件：原样传（8MB 以内），名字用文件本来的名字
    private fun encodeFile(uri: android.net.Uri): Pair<String, String> {
        val cr = getApplication<Application>().contentResolver
        var name = "手机文件"
        cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: throw java.io.IOException("读不出这个文件")
        if (bytes.size > 8 shl 20) throw java.io.IOException("文件太大（超过 8MB），请用电脑上传")
        return name to android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    private fun encodeImage(uri: android.net.Uri): Pair<String, String> {
        val cr = getApplication<Application>().contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri).use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4000) sample *= 2
        val bmp = cr.openInputStream(uri).use {
            android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw java.io.IOException("读不出这张图")
        val scale = minOf(1f, 2000f / maxOf(bmp.width, bmp.height))
        val out = if (scale < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val buf = java.io.ByteArrayOutputStream()
        out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, buf)
        val name = "手机图片-" + java.text.SimpleDateFormat("MMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + ".jpg"
        return name to android.util.Base64.encodeToString(buf.toByteArray(), android.util.Base64.NO_WRAP)
    }

    fun submit(action: String, id: String, typed: String) {
        if (working || (!online && action != "create")) return
        if (action == "send" && whoIn(typed).isNotEmpty()) return sayToPeople(id, typed)
        // 输入框里的「[图1]」换成带路径的，agent 才找得到图
        val text = if (action == "send") expandAll(typed, attachments[id].orEmpty()) else typed
        val directTarget = if (action == "send" && selected?.parent.isNullOrEmpty()) activeSendTarget(id) else null
        val targetId = directTarget?.id ?: id
        val isDirect = directTarget != null
        val at = if (isDirect) 0L else (detail?.lastAt ?: 0L)
        val cli = if (action == "create") newCli else ""
        val key = Triple(action, targetId, text)
        val requestId = requests.getOrPut(key) { UUID.randomUUID() }
        val keyAtStart = streamKey
        if (action == "send") { sendingTask = id; outbox = id to text.trim() }
        launchAction {
            val named = mentions.filterKeys { text.contains("@「$it」") }
            val to = device
            // 告诉电脑这句是语音说的（老版本电脑不认就算了，不耽误发）
            if (action == "send" && voiceIn.remove(id)) viewModelScope.launch { runCatching { bridge.ask(to, org.json.JSONObject().put("action", "voiced").put("id", targetId).put("text", text), 10_000) } }
            // 网断了就用同一个编号再交：电脑按编号认，不会做两遍
            var n = 0
            val result = try {
                var got: String? = null
                while (got == null) {
                    try { got = bridge.write(to, action, targetId, text, requestId, at, cli, direct = isDirect, mentions = named) }
                    catch (e: java.io.IOException) {
                        if (e is Rejected || ++n >= 4) throw e
                        delay(1000L * n)
                    }
                }
                got
            } catch (e: Rejected) {
                // 前面有一次发出去没等到回话、现在又连不上：电脑可能已经做了，编号留着，再点也不会做两遍
                if (e.message?.contains("结果未知") != true && !(n > 0 && e.message == OFFLINE)) requests.remove(key)
                throw e
            }
            if (keyAtStart != streamKey) return@launchAction
            requests.remove(key)
            when (action) {
                "send" -> {
                    if (drafts[id] == typed) drafts.remove(id)
                    attachments.remove(id)
                    notice = if (isDirect) {
                        getApplication<Application>().getString(R.string.sent_to_role, directTarget.role.ifBlank { directTarget.model })
                    } else {
                        text(R.string.sent)
                    }
                }
                "create" -> {
                    newPrompt = ""
                    tag = ""
                    justCreated = result to System.currentTimeMillis()
                    taskId = result
                    detail = null
                    panel = null
                    settings = false
                    lastTask[id] = result
                    notice = text(R.string.started)
                }
                "tags" -> {
                    panel = null
                    tag = ""
                    notice = text(R.string.tags_saved)
                }
            }
        }
    }
}

/** 按顺序试，前一个失败了、或者 [wait] 毫秒还没好，就叫上下一个一起；第一个成的算数，全不成报第一个的原因 */
internal suspend fun <T> firstGood(list: List<String>, wait: Long, run: suspend (String) -> T): T = kotlinx.coroutines.coroutineScope {
    val out = kotlinx.coroutines.channels.Channel<Result<T>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    var next = 0; var open = 0; var first: Throwable? = null
    val jobs = mutableListOf<kotlinx.coroutines.Job>()
    fun more() { val d = list.getOrNull(next++) ?: return; open++; jobs += launch { out.send(try { Result.success(run(d)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }) } }
    more()
    while (true) {
        val r = if (next < list.size) kotlinx.coroutines.withTimeoutOrNull(wait) { out.receive() } else out.receive()
        if (r == null) { more(); continue }
        if (r.isSuccess) { jobs.forEach { it.cancel() }; return@coroutineScope r.getOrThrow() }
        open--; if (first == null) first = r.exceptionOrNull()
        if (next < list.size) more() else if (open == 0) throw first ?: IllegalStateException("没转成字")
    }
    @Suppress("UNREACHABLE_CODE") error("")
}

internal val WHO = Regex("@@「([^」\n]{1,60})」")
/** 这句话写给谁 */
internal fun whoIn(t: String): List<String> = WHO.findAll(t).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.distinct().toList()
