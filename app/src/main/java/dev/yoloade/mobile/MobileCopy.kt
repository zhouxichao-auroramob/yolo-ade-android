package dev.yoloade.mobile

import android.content.Context
import androidx.annotation.StringRes

// 现有协议用原文判断登录失效和写入结果未知。只转换展示文案，保留原始错误供状态判断。
@StringRes
internal fun errorText(message: String?): Int = when (message) {
    "请求过多，请稍后再试" -> R.string.rate_limit
    "请重新登录" -> R.string.session_expired
    "邮件服务暂不可用，请使用密码或扫码登录", "尚未配置发信服务，请使用密码或扫码登录" -> R.string.mail_unavailable
    "二维码已过期或已使用，请重新生成" -> R.string.qr_expired
    "请在电脑端生成二维码" -> R.string.qr_desktop
    "请输入有效邮箱" -> R.string.invalid_email
    "验证码不正确或已失效" -> R.string.invalid_code
    "请设置至少 12 位的密码" -> R.string.password_length
    "请在电脑端注册" -> R.string.register_desktop
    "邮箱已注册，请登录" -> R.string.already_registered
    "邮箱或密码不正确" -> R.string.wrong_password
    "设备类型无效", "设备类型不符", "证书过长" -> R.string.incompatible_device
    "请求无效", "无效操作", "缺少请求编号" -> R.string.invalid_request
    "不支持的操作" -> R.string.unsupported
    "请求过长" -> R.string.too_large
    "没有找到任务", "任务不存在" -> R.string.task_missing
    "项目不存在" -> R.string.project_missing
    "提交结果未知，请先核对电脑会话" -> R.string.unconfirmed
    "最多 16 个标签，每个不超过 32 字" -> R.string.tag_limit
    "消息为空、过长或有控制字符" -> R.string.invalid_content
    "该任务已移除或归档" -> R.string.task_gone
    "电脑终端正在输入，请等电脑提交后再试" -> R.string.desktop_typing
    "请在电脑端处理当前终端确认，再发送消息", "它在等你确认，先在上面选一下" -> R.string.confirm_on_desktop
    "任务已关闭" -> R.string.task_closed
    "电脑会话有更新，请核对后重新发送" -> R.string.conversation_changed
    "它的终端已经关了", "它的终端已经关了，没发出去", "它已经没在跑了" -> R.string.send_stopped
    "远程机器上的任务，暂时不能在这里接着做" -> R.string.remote_task
    "这个任务还在别的终端里开着，先在那边退出，再回来接着聊" -> R.string.task_in_use
    "电脑已离线，请稍后再试" -> R.string.offline_retry
    "菜单已关闭", "这个确认框已经没了", "这个问题已经答过了" -> R.string.prompt_expired
    "问题已经变了，再看一眼", "选项变了，再看一眼", "问题变了，再看一眼" -> R.string.prompt_changed
    "每个问题都要选一个或写一句" -> R.string.answer_incomplete
    else -> R.string.unexpected_error
}

internal fun toolName(cli: String) = when (cli) {
    "claude" -> "Claude"
    "codex" -> "Codex"
    "agy" -> "Gemini"
    else -> cli
}

private val prettyClaudeRe = Regex("^claude-(opus|sonnet|haiku|fable)-(\\d+)(?:-(\\d{1,2}))?$")
private val shortClaudeRe = Regex("^(opus|sonnet|haiku|fable)$")

internal fun prettyModel(model: String): String {
    if (shortClaudeRe.matches(model)) return model.replaceFirstChar { it.uppercase() }
    val m = prettyClaudeRe.matchEntire(model) ?: return model
    val family = m.groupValues[1].replaceFirstChar { it.uppercase() }
    val major = m.groupValues[2]
    val minor = m.groupValues[3]
    return if (minor.isNotEmpty()) "$family $major.$minor" else "$family $major"
}

internal fun effortLabel(effort: String): String = when (effort) {
    "none" -> "不思考"
    "low" -> "低"
    "medium" -> "中"
    "high" -> "高"
    "xhigh" -> "很高"
    "max" -> "最高"
    "ultra" -> "全力"
    else -> effort
}

/** 记着的型号对不上任何一个（比如只记了个「Gemini」）：按这家自己的默认型号显示，别只写厂商名（对齐 Mac） */
internal fun usableVariant(model: String, cli: String, info: ModelInfo?): String {
    if (model.isBlank()) return info?.defaultVariant.orEmpty()
    val known = info?.variants?.any { it.id == model || it.id.contains("-$model-") } == true
    val bogus = model == toolName(cli) || !model.contains(Regex("[-\\d]"))
    return if (!known && bogus && !info?.defaultVariant.isNullOrBlank() && info?.variants?.isNotEmpty() == true) info.defaultVariant else model
}

/** Gemini 的型号名前面不写「Gemini」（跟 Claude 只写「Opus 5.5」一样，对齐 Mac） */
private fun noVendor(cli: String, vid: String, name: String): String =
    if (cli == "agy" && vid.isNotBlank()) name.replace(Regex("^Gemini\\s+(?=\\S)"), "") else name

internal fun taskSpecLabel(task: Task, models: List<ModelInfo> = emptyList()): String {
    val cli = task.cli.ifBlank { task.model }
    val info = models.find { it.cli == cli }
    val vid = usableVariant(task.model, cli, info)
    val variantName = info?.variants?.find { it.id == vid || it.id.contains("-$vid-") }?.name
    val name = noVendor(cli, vid, variantName ?: prettyModel(vid.ifBlank { info?.name ?: toolName(cli) }))
    val eff = effortLabel(task.effort.ifBlank { info?.defaultEffort.orEmpty() })
    return if (eff.isNotBlank()) "$name $eff" else name
}

internal fun specShortLabel(spec: ModelSpec, models: List<ModelInfo> = emptyList()): String {
    val info = models.find { it.cli == spec.cli }
    val vid = usableVariant(spec.model, spec.cli, info)
    val variantName = info?.variants?.find { it.id == vid || it.id.contains("-$vid-") }?.name
    val name = noVendor(spec.cli, vid, variantName ?: prettyModel(vid.ifBlank { info?.name ?: toolName(spec.cli) }))
    val eff = effortLabel(spec.effort.ifBlank { info?.defaultEffort.orEmpty() })
    return if (eff.isNotBlank()) "$name $eff" else name
}

internal fun brandShortName(cli: String): String = when (cli) {
    "claude" -> "Claude"
    "codex" -> "Codex"
    "agy" -> "Gemini"
    "kimi" -> "Kimi"
    "cursor-agent" -> "Cursor"
    else -> toolName(cli)
}

internal fun formatResetTime(resetsAt: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (resetsAt <= 0L) return ""
    if (resetsAt <= nowMs) return "已重置"
    val mins = maxOf(1L, (resetsAt - nowMs + 30_000L) / 60_000L)
    if (mins < 60L) return "$mins 分钟后重置"
    if (mins < 24L * 60L) return "${(mins + 30L) / 60L} 小时后重置"
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = resetsAt }
    val days = "日一二三四五六"
    val dow = days[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1]
    val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(java.util.Date(resetsAt))
    return "周$dow $hm 重置"
}

data class PermOption(val id: String, val label: String, val desc: String, val clis: Set<String>? = null)

internal val PERM_OPTIONS = listOf(
    PermOption("auto", "自动", "安全的直接做，有风险的才问你"),
    PermOption("manual", "先问我", "改文件、跑命令前都先问"),
    PermOption("acceptEdits", "自动改文件", "改文件不问，跑命令还是先问", setOf("claude", "agy")),
    PermOption("plan", "只出方案", "只看不改，先给方案"),
    PermOption("bypassPermissions", "全放开", "什么都不问，直接做（小心）")
)

internal fun permLabel(perm: String, cli: String = ""): String {
    val effective = perm.ifBlank { if (cli == "agy") "bypassPermissions" else "auto" }
    return PERM_OPTIONS.find { it.id == effective }?.label ?: effective
}

internal fun statusLabel(status: String): String = when (status) {
    "attn" -> "要你处理"
    "busy" -> "进行中"
    "bgrun" -> "后台在跑"
    "listen" -> "在等消息"
    "wait" -> "等子任务"
    "idle" -> "等你回复"
    "ended" -> "没在跑"
    "asking" -> "在问主任务"
    "handed" -> "交回了"
    "stopped" -> "停下了"
    else -> "没在跑"
}

private val inactive = Regex("屏幕 ([0-9]+) 分钟没动了，可能在等你确认，去终端看看")
private val decisions = Regex("要你定 ([0-9]+) 件|([0-9]+) decision[(]s[)] for you")

// 仅处理桌面端生成的固定提示。实际问题、任务名和消息正文原样保留。
internal fun Context.attentionText(raw: String): String {
    if (raw.isBlank()) return ""
    if (raw == "在等你确认（权限或选项）") return getString(R.string.confirm_choice)
    if (raw.startsWith("在等你确认：")) return getString(R.string.confirm_action, raw.removePrefix("在等你确认："))
    if (raw.startsWith("在问你：")) return getString(R.string.answer_question, raw.removePrefix("在问你："))
    if (raw.startsWith("要你登录或授权：")) return getString(R.string.authorize_action, raw.removePrefix("要你登录或授权："))
    inactive.matchEntire(raw)?.let { return getString(R.string.inactive, it.groupValues[1]) }
    decisions.matchEntire(raw)?.let { return getString(R.string.decision_count, it.groupValues[1].ifEmpty { it.groupValues[2] }) }
    return raw
}

internal fun resendSeconds(sentTo: String, email: String, resendAt: Long, now: Long): Int {
    if (sentTo.isEmpty() || !sentTo.equals(email.trim(), ignoreCase = true)) return 0
    return ((resendAt - now).coerceAtLeast(0L) + 999L).div(1000L).toInt()
}
