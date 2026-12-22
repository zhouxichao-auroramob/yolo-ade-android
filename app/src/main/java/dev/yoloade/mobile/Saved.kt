package dev.yoloade.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 一台电脑的项目、任务列表（原样的 JSON）和各段的指纹 */
class SavedList(val fields: JSONObject, val hash: JSONObject)

/** 一个任务的内容：detail 是除消息外的部分，messages 每条带指纹 h */
class SavedTask(val detail: JSONObject, val messages: List<JSONObject>)

/** 收到一次更新后手里的消息：开头滑走 skip 条，留 keep 条，接上新的 */
internal fun <T> mergeMessages(before: List<T>, skip: Int, keep: Int, tail: List<T>): List<T> {
    if (skip < 0 || keep < 0 || skip + keep > before.size) throw java.io.IOException("消息顺序异常，正在重新同步")
    return before.subList(skip, skip + keep) + tail
}

/** 连上时告诉电脑手机里已经有什么（一行 JSON），电脑只发不一样的 */
internal fun haveHeader(list: SavedList?, task: SavedTask?): String {
    val have = JSONObject()
    list?.hash?.let { h -> h.keys().forEach { if (list.fields.has(it)) have.put(it, h.getString(it)) } }
    // 旧版电脑发来的消息没有指纹：当作没存过，整份重发
    val marks = task?.messages?.map { it.optString("h") }.orEmpty()
    if (marks.isNotEmpty() && marks.none { it.isEmpty() }) have.put("msgs", JSONArray(marks))
    return have.toString()
}

/** 上次看到的内容存在手机上（App 自己的目录，退出登录就删）：打开 App 先摆它，不用等电脑 */
class Saved(private val root: File) {
    private val lists = java.util.concurrent.ConcurrentHashMap<String, SavedList>()
    private val tasks = java.util.concurrent.ConcurrentHashMap<String, SavedTask>()

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
    private fun listFile(device: String) = File(root, "list-${safe(device)}.json")
    private fun taskFile(id: String) = File(root, "task-${safe(id)}.json")
    private fun read(file: File) = runCatching { JSONObject(file.readText()) }.getOrNull()

    fun list(device: String): SavedList? = if (device.isEmpty()) null else lists[device] ?: read(listFile(device))?.let { o ->
        val fields = o.optJSONObject("fields") ?: return null
        SavedList(fields, o.optJSONObject("hash") ?: JSONObject()).also { lists.putIfAbsent(device, it) }
    }

    fun task(id: String): SavedTask? = if (id.isEmpty()) null else tasks[id] ?: read(taskFile(id))?.let { o ->
        val rows = o.optJSONArray("messages") ?: return null
        SavedTask(o.optJSONObject("detail") ?: JSONObject(), List(rows.length()) { rows.getJSONObject(it) }).also { tasks.putIfAbsent(id, it) }
    }

    fun keep(device: String, list: SavedList) { lists[device] = list }
    fun keep(id: String, task: SavedTask) { tasks[id] = task }

    @Synchronized
    private fun write(file: File, body: JSONObject) {
        runCatching {
            root.mkdirs()
            val tmp = File(root, file.name + ".tmp")
            tmp.writeText(body.toString())
            tmp.renameTo(file)
        }
    }

    /** 写到手机上；任务只留最近看过的 30 个 */
    fun flush(device: String, id: String) {
        lists[device]?.let { write(listFile(device), JSONObject().put("fields", it.fields).put("hash", it.hash)) }
        tasks[id]?.let { write(taskFile(id), JSONObject().put("detail", it.detail).put("messages", JSONArray(it.messages))) }
        root.listFiles { f -> f.name.startsWith("task-") }.orEmpty().sortedByDescending { it.lastModified() }.drop(30).forEach { it.delete() }
    }

    @Synchronized
    fun clear() {
        lists.clear()
        tasks.clear()
        root.deleteRecursively()
    }
}
