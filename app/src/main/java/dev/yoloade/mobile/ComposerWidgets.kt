package dev.yoloade.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun SlashCommandPopup(
    draft: String,
    commands: List<SlashCommand>,
    onPick: (SlashCommand) -> Unit
) {
    val match = Regex("^/([\\w:.-]*)$").matchEntire(draft) ?: return
    val query = match.groupValues[1].lowercase()
    val defaults = if (commands.isNotEmpty()) commands else listOf(
        SlashCommand("compact", "压缩上下文，接着聊"),
        SlashCommand("clear", "清空这段对话，重新开始"),
        SlashCommand("plan", "先制定计划再执行"),
        SlashCommand("review", "审一下当前改动")
    )
    val filtered = (
        defaults.filter { it.name.lowercase().startsWith(query) } +
            defaults.filter {
                !it.name.lowercase().startsWith(query) &&
                    (it.name.lowercase().contains(query) || it.desc.lowercase().contains(query))
            }
        ).take(6)
    if (filtered.isEmpty()) return

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(AdeCard)
            .border(1.dp, AdeBorder, RoundedCornerShape(14.dp))
    ) {
        filtered.forEachIndexed { idx, cmd ->
            if (idx > 0) HorizontalDivider(color = AdeBorder.copy(alpha = 0.6f))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onPick(cmd) }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "/${cmd.name}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AdeBlue
                )
                if (cmd.desc.isNotBlank()) {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        cmd.desc,
                        fontSize = 12.sp,
                        color = AdeDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/** 电脑猜的下一句。你已经回过了、它又在干活：那句是接着上一轮猜的，过时了，不显示 */
internal fun freshSuggest(detail: Detail?, busy: Boolean): String {
    val last = detail?.messages?.lastOrNull { it.role == "assistant" || (it.role == "user" && !it.text.trimStart().let { t -> t.startsWith("（ADE ") || (t.startsWith("[ADE · ") && !t.startsWith("[ADE · Updated instructions")) }) }
    return if (busy || last?.role == "user") "" else detail?.suggest.orEmpty()
}

/** 按住说话，只把字放进输入框、不自动发：用在话会发给别人的地方 */
@Composable
internal fun DictateButton(s: MobileState, id: String, voice: VoiceInput, onCancelZone: (Boolean) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val askMic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { ok -> s.notice = if (ok) "可以了，按住麦克风说话" else "没给麦克风权限，用不了语音输入" }
    val cancelPx = with(androidx.compose.ui.platform.LocalDensity.current) { 70.dp.toPx() }
    Box(
        Modifier.size(44.dp).pointerInput(id) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    askMic.launch(android.Manifest.permission.RECORD_AUDIO); return@awaitEachGesture
                }
                val before = s.drafts[id].orEmpty()
                val put = { t: String -> s.drafts[id] = listOf(before, t).filter { it.isNotBlank() }.joinToString(if (before.endsWith("\n")) "" else " ") }
                s.warmVoice(id)
                voice.start(
                    onFinal = { t -> if (t.isNotBlank()) { put(t); s.voiceIn.add(id); s.polishVoice(id, t) } },
                    onError = { msg -> s.notice = msg },
                    toText = { bytes -> s.transcribe(id, bytes) }, macReady = s.online,
                    onLive = { t -> put(t) },
                    onSegment = { }
                )
                var cancel = false
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    cancel = down.position.y - ch.position.y > cancelPx
                    onCancelZone(cancel)
                    ch.consume()
                    if (!ch.pressed) break
                }
                if (cancel) { voice.cancel(); s.drafts[id] = before } else voice.stop()
                onCancelZone(false)
            }
        },
        contentAlignment = Alignment.Center
    ) { Icon(painterResource(R.drawable.ic_mic), "按住说话", Modifier.size(20.dp), tint = if (voice.listening) AdeRed else AdeDim) }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ConversationComposer(
    s: MobileState,
    task: Task,
    detail: Detail?,
    draft: String
) {
    val isMain = task.parent.isBlank()
    val liveKids = if (isMain) s.liveChildren(task.id) else emptyList()
    val activeTarget = if (isMain) s.activeSendTarget(task.id) else null
    val stashCount = s.stashList(task.id).size
    val showStash = draft.isNotBlank() || stashCount > 0
    val isBusy = task.status == "busy"
    // 选一张手机里的图：系统相册选择器（不用申请存储权限）
    val pickImage = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) s.attachImage(task.id, uri) }
    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) s.attachFile(task.id, uri) }
    // 语音：按住麦克风说，松手放进输入框，上滑取消
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val voiceScope = androidx.compose.runtime.rememberCoroutineScope()
    val voice = androidx.compose.runtime.remember { VoiceInput(ctx, voiceScope) }
    androidx.compose.runtime.DisposableEffect(task.id) { onDispose { voice.cancel() } }
    val askMic = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { ok -> s.notice = if (ok) "可以了：按住麦克风说话，点一下就一直听" else "没给麦克风权限，用不了语音输入" }
    // 连续语音：点一下麦克风一直听，再点一下停；切走、锁屏就停，开着时屏幕不自己熄
    val hands = androidx.compose.runtime.remember(task.id) { HandsFree(s, voiceScope, voice, task.id) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(hands, owner) {
        val ob = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) hands.stop() }
        owner.lifecycle.addObserver(ob)
        onDispose { owner.lifecycle.removeObserver(ob); hands.stop() }
    }
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(hands.on) { view.keepScreenOn = hands.on; onDispose { view.keepScreenOn = false } }
    val curDraft = androidx.compose.runtime.rememberUpdatedState(draft)
    var voiceCancel by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val cancelPx = with(density) { 70.dp.toPx() }
    // 底下展开的：工具（「＋」）或者设置；换任务就收起
    var tray by androidx.compose.runtime.remember(task.id) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val canSend = s.online && !s.working && detail != null &&
        (activeTarget != null || (!detail.menu && !s.conflict)) &&
        draft.isNotBlank()

    // 电脑猜的下一句放最前面（点了只填进输入框）
    val sug = freshSuggest(detail, isBusy)
    val quickList = listOfNotNull(sug.takeIf { it.isNotBlank() }) + s.overview.quickPrompts.ifEmpty {
        listOf("现在进度怎么样了？", "继续", "推", "好的", "还需要我做什么？")
    }.filter { it != sug }

    SlashCommandPopup(
        draft = draft,
        commands = detail?.slash.orEmpty(),
        onPick = { cmd -> s.changeDraft("/${cmd.name} ") }
    )

    MentionPopup(s = s, task = task, draft = draft)

    val placeholder = when {
        activeTarget != null -> "跟「${activeTarget.role.ifBlank { activeTarget.model }}」说…"
        task.parent.isNotBlank() -> "给${task.role.ifBlank { task.model }}发消息…"
        else -> "接着说…（输入 / 看指令）"
    }

    // 三行，什么都看得见、写着现在是什么（不藏在图标后面）：
    // ① 常用的话（输入框空着才有；电脑猜的那句在最前面，蓝色）——点了填进输入框，长按直接发
    // ② 输入框 + 发送（在干活、没打字时是打断）
    // ③ 一排带字的设置：模型 / 权限 / 交叉评审 / 图片 / 文件 / 我先睡了 / 暂存 / 发给 / 子任务用 / 上下文
    val perm = detail?.perm.orEmpty()
    val permWarn = perm == "bypassPermissions"
    val canQuick = detail != null && !detail.menu && activeTarget == null

    Column(
        Modifier
            .fillMaxWidth()
            .background(AdeBg)
    ) {
        HorizontalDivider(color = AdeBorder.copy(alpha = 0.45f))

        if (s.askBusy(task.id) && s.panel != Panel.Ask) AskBusyChip(s::closeAsk)
        else if (canQuick && s.online) s.nudgeOf(task.id)?.let { NudgeChip(it) { s.toggleAsk(task.id) } }

        // 在干活时不摆：这时候多半在看它做事，屏幕留给对话
        if (canQuick && draft.isBlank() && !isBusy) {
            // 不横着滑（手机底部左右滑会被当成切应用）：只一行，放得下几个放几个
            FlowRow(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                maxLines = 1
            ) {
                quickList.forEach { q ->
                    val isSug = q == sug
                    Text(
                        if (isSug) "✦ $q" else q, fontSize = 12.5.sp, maxLines = 1,
                        color = if (isSug) AdeBlue else AdeText,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isSug) AdeBlue.copy(alpha = 0.14f) else AdeSubtle)
                            .combinedClickable(
                                enabled = s.online && !s.working,
                                // 点了就发；想先改一下的长按
                                onClick = { s.sendFixed(task.id, q) },
                                onLongClick = { s.changeDraft(q) }
                            )
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // 说的名字对不上一个人：点一个
        s.whoPick?.takeIf { it.first == task.id && draft.contains("@@「${it.second}」") }?.let { (_, said, list) ->
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (list.isEmpty()) "通讯录里没找到「$said」" else "发给哪一位？", Modifier.padding(vertical = 7.dp), color = AdeDim, fontSize = 13.sp)
                list.forEach { n ->
                    Text(n, Modifier.clip(RoundedCornerShape(999.dp)).background(AdeBlue.copy(alpha = 0.14f)).clickable { s.changeDraft(draft.replace("@@「$said」", "@@「$n」")); s.whoPick = null }.padding(horizontal = 14.dp, vertical = 7.dp), color = AdeBlue, fontSize = 13.5.sp)
                }
            }
        }

        // 语音判断你说完了：一圈倒计时，转到 0 就发；点一下就不发
        s.autoSend?.takeIf { it.first == task.id }?.let { (_, at) ->
            var left by androidx.compose.runtime.remember(at) { androidx.compose.runtime.mutableFloatStateOf(1f) }
            androidx.compose.runtime.LaunchedEffect(at) {
                while (true) { left = (1f - (System.currentTimeMillis() - at) / s.autoSendMs.toFloat()).coerceIn(0f, 1f); if (left <= 0f) break; kotlinx.coroutines.delay(30) }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(22.dp))
                    .background(AdeBlue.copy(alpha = 0.12f)).border(1.dp, AdeBlue.copy(alpha = 0.6f), RoundedCornerShape(22.dp))
                    .clickable { s.autoSendCancel?.invoke(); s.autoSend = null }.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(22.dp)) {
                    val st = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawArc(AdeBlue.copy(alpha = 0.22f), 0f, 360f, false, style = st)
                    drawArc(AdeBlue, -90f, 360f * left, false, style = st)
                }
                Spacer(Modifier.width(10.dp))
                val to = whoIn(draft)
                Text(if (to.isEmpty()) "说完了？转完一圈就发 · 点这里不发" else "发给 ${to.joinToString("、")} · 点这里不发", color = AdeText, fontSize = 13.sp)
            }
        }

        if ((!voice.listening || hands.on) && s.voiceHint.isNotBlank()) Text(s.voiceHint, Modifier.padding(start = 16.dp, top = 8.dp), color = AdeDim, fontSize = 13.sp)

        // 字直接写在输入框里，小胶囊只告诉你在听 / 在转文字、上滑取消
        if (hands.on) VoiceCapsule("一直听着，说完自己发", voice.level, false, "点麦克风停")
        else if (voice.listening) VoiceCapsule(if (voice.converting) voice.text else "", voice.level, voiceCancel)

        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 10.dp, top = 6.dp, bottom = 2.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(Modifier.size(40.dp, 44.dp).clip(RoundedCornerShape(12.dp)).clickable { tray = if (tray == "tools") null else "tools" }, contentAlignment = Alignment.Center) {
                if (s.uploading) androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp), color = AdeBlue, strokeWidth = 2.dp)
                else Icon(painterResource(R.drawable.ic_add_circle), "工具", Modifier.size(23.dp), tint = if (tray == "tools") AdeBlue else AdeText)
            }
            Spacer(Modifier.width(2.dp))
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(AdeSubtle)
                    .border(1.dp, if (draft.isNotBlank()) AdeBlue.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(16.dp)),
                verticalAlignment = Alignment.Bottom
            ) {
                Box(Modifier.weight(1f).padding(start = 14.dp, end = 12.dp, top = 11.dp, bottom = 11.dp)) {
                    if (draft.isEmpty()) {
                        Text(placeholder, color = AdeDim.copy(alpha = 0.7f), fontSize = 15.sp, lineHeight = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = s::changeDraft,
                        textStyle = TextStyle(color = AdeText, fontSize = 15.sp, lineHeight = 22.sp),
                        cursorBrush = SolidColor(AdeBlue),
                        visualTransformation = MentionHighlight,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .pointerInput(task.id) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val granted = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                if (!granted) { askMic.launch(android.Manifest.permission.RECORD_AUDIO); return@awaitEachGesture }
                                // 正一直听着：点一下就停
                                if (hands.on) {
                                    down.consume()
                                    while (awaitPointerEvent().changes.any { it.pressed }) Unit
                                    hands.stop(); return@awaitEachGesture
                                }
                                voiceCancel = false
                                val pressedAt = System.currentTimeMillis()
                                // 说的字实时写进输入框；每段交给电脑上的快模型读：整理全文、听出指令、看你说完了没有（见 VoiceBrain）
                                val tid = task.id
                                val opts = quickList + (s.detail?.let { d -> extractTodoCard(task, d.messages, emptyList(), false) }?.let { m ->
                                    when (m) {
                                        is TodoCardModel.Choices -> m.options.map { o -> "选 ${o.letter}：${o.title}" }
                                        is TodoCardModel.Form -> m.items.flatMap { it -> optsOf(it).orEmpty().map { o -> o.value } }
                                    }
                                }.orEmpty())
                                val brain = VoiceBrain(PhoneDesk(s, tid, opts.distinct()), voiceScope, voice)
                                var segmented = false
                                voice.log = brain::log
                                s.warmVoice(tid)
                                voice.start(
                                    onFinal = { t -> brain.onFinal(t, segmented) },
                                    onError = { msg -> brain.failed(msg) },
                                    toText = { bytes -> s.transcribe(tid, bytes) }, macReady = s.online,
                                    onLive = { t -> brain.onLive(t) },
                                    onSegment = { seg -> segmented = true; brain.onSegment(seg) }
                                )
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } 
                                    // 系统把手势收走时也会来一个「抬起」，但已经被标成处理过：那不是你松手
                                    if (ch == null || (!ch.pressed && ch.isConsumed)) { brain.broken = true; brain.log("手势被系统收走"); break }
                                    voiceCancel = down.position.y - ch.position.y > cancelPx
                                    ch.consume()
                                    if (!ch.pressed) break
                                }
                                // 上滑取消：说的字不要了，输入框回到开始前
                                if (voiceCancel) { voice.cancel(); brain.cancel() }
                                // 只点了一下：一直听着
                                else if (!brain.broken && System.currentTimeMillis() - pressedAt < 350) { voice.cancel(); brain.cancel(); hands.buttons = { opts.distinct() }; hands.start() }
                                else voice.stop()
                                voiceCancel = false
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(painterResource(R.drawable.ic_mic), if (hands.on) "点一下停" else "按住说话，点一下一直听", Modifier.size(20.dp), tint = if (voice.listening || hands.on) AdeRed else AdeDim)
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                if (isBusy && draft.isBlank()) {
                    Row(
                        Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(AdeRed.copy(alpha = 0.16f)).border(1.dp, AdeRed.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                            .clickable(enabled = s.online && !s.working) { s.interrupt(task.id) }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(10.dp).background(AdeRed, RoundedCornerShape(2.dp)))
                        Text("打断", Modifier.padding(start = 6.dp), fontSize = 13.sp, color = AdeRed)
                    }
                } else {
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(if (canSend) AdeBlue else AdeSubtle)
                            .clickable(enabled = canSend) { s.submit("send", task.id, draft) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(painterResource(R.drawable.ic_arrow_up), "发送", Modifier.size(20.dp), tint = if (canSend) AdeBg else AdeDim)
                    }
                }
            }
        }

        // 底下一行小字：现在的模型和权限，点开改设置；右边是上下文用了多少
        Row(
            Modifier.fillMaxWidth().padding(start = 40.dp, end = 8.dp, bottom = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val summary = listOfNotNull(
                detail?.swap?.let { "现在用 ${prettyModel(it.to)}" } ?: taskSpecLabel(task, s.overview.models),
                if (task.cli in setOf("claude", "codex", "agy", "")) permLabel(perm, task.cli) else null
            ).joinToString(" · ")
            Box(Modifier.weight(1f)) {
                BarChip(summary, warn = permWarn, on = tray == "settings") { tray = if (tray == "settings") null else "settings" }
            }
            detail?.context?.let { ctx ->
                val hot = ctx.percent >= (detail.compactAt ?: 80)
                BarChip("上下文 ${ctx.percent}%", warn = hot) { s.panel = Panel.Context }
            }
        }

        when (tray) {
            "tools" -> FlowRow(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ToolTile(R.drawable.ic_image, "图片 / 视频", enabled = s.online && !s.uploading) {
                    tray = null
                    pickImage.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }
                ToolTile(R.drawable.ic_attach, "文件", enabled = s.online && !s.uploading) { tray = null; pickFile.launch(arrayOf("*/*")) }
                ToolTile(R.drawable.ic_expert, if (s.askOn(task.id)) "恢复原文" else "专业 prompt", highlight = s.askOn(task.id), enabled = s.online || s.askOn(task.id)) { tray = null; s.toggleAsk(task.id) }
                if (isMain) {
                    ToolTile(R.drawable.ic_moon, "我先睡了", enabled = s.online && !s.working && detail != null && !detail.menu, onLongClick = { s.panel = Panel.Away }) {
                        tray = null
                        val text = if (draft.isBlank()) s.awayText else "${draft.trim()}\n${s.awayText}"
                        if (draft.isBlank()) s.sendFixed(task.id, text) else s.submit("send", task.id, text)
                    }
                }
                if (showStash) {
                    ToolTile(R.drawable.ic_inbox, if (stashCount > 0) "暂存 $stashCount" else "暂存", highlight = stashCount > 0) {
                        tray = null
                        if (draft.isNotBlank() && stashCount == 0) s.stashDraft(task.id) else s.panel = Panel.Stash
                    }
                }
                if (liveKids.isNotEmpty()) {
                    ToolTile(R.drawable.ic_compare, "发给：" + (activeTarget?.let { it.role.ifBlank { it.model } } ?: "主 agent"), highlight = activeTarget != null) { tray = null; s.panel = Panel.Target }
                }
            }
            "settings" -> Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp)) {
                SettingRow("模型", taskSpecLabel(task, s.overview.models) + if (detail?.ultra == true) " · Ultracode" else "") { tray = null; s.openModelPicker(ModelPickerMode.Task) }
                if (task.cli in setOf("claude", "codex", "agy", "")) {
                    SettingRow("权限", permLabel(perm, task.cli), valueColor = if (permWarn) AdeAmber else null) { tray = null; s.panel = Panel.Perm }
                }
                detail?.translate?.let { (mine, its) ->
                    SettingRow("翻译", when { mine && its -> "我说的、它说的都翻"; mine -> "我说的转英文"; its -> "它说的转中文"; else -> "关" }) { tray = null; s.panel = Panel.Translate }
                }
                if (isMain) {
                    val revOff = detail?.reviewOff ?: true
                    val revSpec = detail?.reviewSpec
                    SettingRow("交叉评审", when { revOff -> "关"; revSpec == null -> "另一个模型"; else -> specShortLabel(revSpec, s.overview.models) }) {
                        tray = null
                        if (revOff) s.setReviewOff(task.id, false) else s.openModelPicker(ModelPickerMode.ReviewSpec)
                    }
                }
                val kidSpec = detail?.kidSpec
                if (isMain && (s.overview.children(task.id).isNotEmpty() || kidSpec != null)) {
                    SettingRow("子任务用", if (kidSpec == null) "跟主 agent" else specShortLabel(kidSpec, s.overview.models)) { tray = null; s.openModelPicker(ModelPickerMode.Kid) }
                }
                detail?.context?.let { ctx -> SettingRow("上下文", "${ctx.percent}%") { tray = null; s.panel = Panel.Context } }
            }
        }
    }
}

/** 输入框下面那排的一个：「名字 现在是什么」，或者带图标的一个动作 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun BarChip(label: String, value: String = "", on: Boolean = false, warn: Boolean = false, enabled: Boolean = true, icon: Int? = null, onLong: (() -> Unit)? = null, onClick: () -> Unit) {
    val fg = when { warn -> AdeAmber; on -> AdeBlue; else -> AdeDim }
    Row(
        Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLong)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(15.dp).padding(end = 0.dp), tint = if (enabled) fg else AdeDim)
        if (icon != null) Spacer(Modifier.width(5.dp))
        Text(label, fontSize = 12.5.sp, color = if (value.isEmpty()) (if (enabled) fg else AdeDim) else AdeDim, maxLines = 1)
        if (value.isNotEmpty()) Text(" $value", fontSize = 12.5.sp, color = fg, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
    }
}

@Composable
private fun ToolTile(icon: Int, label: String, enabled: Boolean = true, highlight: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Column(
        Modifier
            .width(68.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(AdeSubtle), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), label, Modifier.size(22.dp), tint = if (highlight) AdeBlue else if (enabled) AdeText else AdeDim)
        }
        Text(label, fontSize = 12.sp, color = if (enabled) AdeDim else AdeDim.copy(alpha = 0.5f), maxLines = 1, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun SettingRow(label: String, value: String, valueColor: Color? = null, onReset: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 14.sp, color = AdeDim, modifier = Modifier.width(76.dp))
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = valueColor ?: AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onReset != null) {
            Text("恢复", fontSize = 12.5.sp, color = AdeDim, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onReset).padding(horizontal = 8.dp, vertical = 6.dp))
        }
        Icon(Icons.Default.KeyboardArrowRight, null, Modifier.size(18.dp), tint = AdeDim)
    }
}

@Composable
private fun ComposerPill(
    text: String,
    accent: Color,
    active: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        color = if (active) accent.copy(alpha = 0.16f) else AdeSubtle,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.6f) else AdeBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text,
            fontSize = 11.5.sp,
            color = accent,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun ResettablePill(
    text: String,
    accent: Color,
    onClick: () -> Unit,
    onReset: () -> Unit
) {
    Surface(
        color = accent.copy(alpha = 0.16f),
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                fontSize = 11.5.sp,
                color = accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.clickable(onClick = onClick).padding(start = 9.dp, end = 4.dp, top = 5.dp, bottom = 5.dp)
            )
            Text(
                "×",
                fontSize = 13.sp,
                color = AdeDim,
                modifier = Modifier.clickable(onClick = onReset).padding(start = 3.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)
            )
        }
    }
}


/** 打 @（行首或空格后）：列出能提到的主任务——同项目在活跃的、别的项目在活跃的、其余的；项目名在前。点了填成 @「标题」 */
@Composable
internal fun MentionPopup(s: MobileState, task: Task, draft: String) {
    val m = Regex("(^|\\s)@([^\\s@「」]{0,30})$").find(draft) ?: return
    val q = m.groupValues[2].lowercase()
    val now = System.currentTimeMillis()
    val proj = task.project
    val pname = { id: String -> s.overview.projects.find { it.id == id }?.name.orEmpty() }
    fun active(t: Task) = t.terminal || t.status !in setOf("ended", "handed", "done", "stopped", "idle") || now - t.lastAt < 6 * 3_600_000L
    fun tier(t: Task) = if (active(t)) (if (t.project == proj) 0 else 1) else (if (t.project == proj) 2 else 3)
    val list = s.overview.tasks
        .filter { it.parent.isBlank() && it.id != task.id && (q.isEmpty() || it.title.lowercase().contains(q) || pname(it.project).lowercase().contains(q)) }
        .sortedWith(compareBy<Task> { tier(it) }.thenByDescending { it.lastAt })
        .take(6)
    if (list.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(AdeSubtle).border(1.dp, AdeBorder, RoundedCornerShape(14.dp)).padding(vertical = 4.dp)
    ) {
        Text("提到哪个任务（它的结论会一起发过去）", Modifier.padding(horizontal = 14.dp, vertical = 6.dp), fontSize = 11.5.sp, color = AdeDim)
        list.forEach { t ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    val title = t.title.replace(Regex("[「」\\n]"), " ").trim().take(40)
                    s.mentions[title] = t.id
                    s.changeDraft(draft.substring(0, m.range.first) + m.groupValues[1] + "@「$title」 ")
                }.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(pname(t.project), fontSize = 12.sp, color = AdeDim, maxLines = 1, modifier = Modifier.widthIn(max = 110.dp))
                Text(t.title, Modifier.padding(start = 8.dp).weight(1f), fontSize = 14.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (active(t)) Box(Modifier.padding(start = 8.dp).size(7.dp).background(AdeGreen, CircleShape))
            }
        }
    }
}


/** 说话时浮在输入框上面的胶囊：红点 + 跟着声音跳的波形 + 说到现在的字；上滑到取消区变红 */
@Composable
internal fun VoiceCapsule(text: String, level: Float, cancelling: Boolean, tip: String = "松手结束 · 上滑取消") {
    val bars = 16
    val seed = androidx.compose.runtime.remember { java.util.Random() }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(if (cancelling) AdeRed.copy(alpha = 0.22f) else AdeCard)
            .border(1.dp, if (cancelling) AdeRed.copy(alpha = 0.6f) else AdeBorder, RoundedCornerShape(22.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(AdeRed))
        Spacer(Modifier.width(10.dp))
        androidx.compose.foundation.Canvas(Modifier.width(70.dp).height(26.dp)) {
            val w = size.width / bars
            for (i in 0 until bars) {
                val shape = 1f - kotlin.math.abs(i - (bars - 1) / 2f) / bars * 1.4f
                val h = (4f + level * 20f * shape * (0.6f + seed.nextFloat() * 0.4f)).coerceAtLeast(3f) * density
                drawRoundRect(AdeBlue, topLeft = androidx.compose.ui.geometry.Offset(i * w + w * 0.2f, (size.height - h) / 2), size = androidx.compose.ui.geometry.Size(w * 0.6f, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.3f))
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(text.ifBlank { if (cancelling) "松手就不要这次说的" else "在听…" }.takeLast(40), color = AdeText, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Clip, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(if (cancelling) "松手取消" else tip, color = if (cancelling) AdeRed else AdeDim, fontSize = 11.5.sp, maxLines = 1)
    }
}
