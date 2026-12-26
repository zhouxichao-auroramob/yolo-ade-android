package dev.yoloade.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp


/** 各家的标志：跟电脑上用量表里的同一套图（LobeHub icons） */
@Composable
internal fun BrandIcon(cli: String, size: androidx.compose.ui.unit.Dp) {
    val res = when (cli) {
        "claude" -> R.drawable.brand_claude
        "codex" -> R.drawable.brand_codex
        "agy" -> R.drawable.brand_agy
        "kimi" -> R.drawable.brand_kimi
        "gemini" -> R.drawable.brand_gemini
        "cursor-agent", "cursor" -> R.drawable.brand_cursor
        else -> 0
    }
    if (res != 0) androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(res), null, Modifier.size(size))
    else Box(Modifier.size(size).background(AdeBlue, CircleShape))
}

private fun usageLevelColor(pct: Int): Color = when {
    pct >= 85 -> AdeRed
    pct >= 60 -> AdeAmber
    else -> AdeText
}

@Composable
internal fun UsageHudChip(
    usage: List<AccountUsage>,
    onClick: () -> Unit
) {
    val active = usage.filter { it.windows.isNotEmpty() }
    Surface(
        color = AdeCard,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, AdeBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        if (active.isEmpty()) {
            Text("用量", fontSize = 11.5.sp, color = AdeDim, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp))
        } else {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                active.forEach { u ->
                    val pct = u.peakPercent
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        BrandIcon(u.cli, 14.dp)
                        Text("$pct%", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = usageLevelColor(pct), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** 「轮到你了」的小图标：一个带三个点的对话气泡，用画的（不靠字体里的「!」，小尺寸也清楚，也不像报错） */
@Composable
internal fun NeedsYouIcon(size: androidx.compose.ui.unit.Dp, color: Color = AdeAmber, dots: Color = AdeBg) {
    androidx.compose.foundation.Canvas(Modifier.size(size)) {
        val u = this.size.width / 18f
        drawRoundRect(color, size = androidx.compose.ui.geometry.Size(18 * u, 14 * u), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5 * u))
        drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(3 * u, 12 * u); lineTo(3 * u, 18 * u); lineTo(9 * u, 13 * u); close() }, color)
        listOf(5f, 9f, 13f).forEach { drawCircle(dots, 1.25f * u, androidx.compose.ui.geometry.Offset(it * u, 7 * u)) }
    }
}

/** 对话页顶栏：返回、标题（点了看这个项目的任务）、副标题「项目 · 状态 · 模型」；右边交叉评审和「⋯」（标签、交给别的电脑、终端、用量、专注、改名归档） */
@Composable
internal fun ConversationHeader(s: MobileState, task: Task, parent: Task, shownStatus: String) {
    var menu by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(task.id) { s.loadGit(task.id) }
    // 一行：返回 · 状态点 + 标题（点了看这个项目的任务）· 交叉评审 · ⋯。模型、状态在下面的输入框和进展条里都看得到，这里不再占第二行
    Row(Modifier.fillMaxWidth().height(46.dp).padding(end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ s.openTask("") }, Modifier.size(42.dp)) {
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, "返回", Modifier.size(22.dp), tint = AdeText)
        }
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { s.projectId = parent.project; s.panel = Panel.Tasks }.padding(vertical = 6.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(7.dp).background(statusDotColor(shownStatus), CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(parent.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(6.dp))
            Text(s.overview.projects.find { it.id == task.project }?.name.orEmpty(), fontSize = 12.sp, color = AdeWeak, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (s.focusMode) {
            TextButton({ s.focusMode = false }) { Text("退出专注", color = AdeBlue, fontSize = 13.sp) }
        }
        IconButton({ s.openCrossReview(task) }, Modifier.size(40.dp), enabled = s.online && !s.working) {
            Icon(painterResource(R.drawable.ic_compare), "交叉评审", Modifier.size(20.dp), tint = if (s.online && !s.working) AdeText else AdeDim)
        }
        Box {
            IconButton({ menu = true }, Modifier.size(40.dp)) { Icon(painterResource(R.drawable.ic_more_horiz), "更多", Modifier.size(22.dp), tint = AdeText) }
            DropdownMenu(menu, { menu = false }, containerColor = AdeCard) {
                val item: @Composable (String, String?, () -> Unit) -> Unit = { label, sub, act ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(label, fontSize = 14.sp, color = AdeText)
                                if (!sub.isNullOrBlank()) Text(sub, fontSize = 12.sp, color = AdeDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        },
                        onClick = { menu = false; act() }
                    )
                }
                // git：分支、没提交的改动、没推的提交（只是看）
                s.git?.let { g ->
                    val changed = g.optInt("changed")
                    val ahead = if (g.isNull("ahead")) 0 else g.optInt("ahead")
                    Text(
                        listOfNotNull(g.optString("branch").ifBlank { null }, if (changed > 0) "$changed 处改动" else null, if (ahead > 0) "$ahead 个没推" else null).joinToString(" · "),
                        fontSize = 12.sp, color = if (changed > 0 || ahead > 0) AdeAmber else AdeDim,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    HorizontalDivider(color = AdeBorder.copy(alpha = 0.6f))
                }
                item("标签", task.tags.joinToString("、").ifBlank { "还没加" }) { s.panel = Panel.EditTags }
                if (s.overview.hosts.isNotEmpty()) {
                    item(if (s.overview.hosts.size == 1) "交给 ${s.overview.hosts[0].name}" else "交给别的电脑", "那边接着做，随时收回来") { s.panel = Panel.Handoff }
                }
                // 这个任务建过定时：写几个、下次几点
                LaunchedEffect(task.id) { s.loadScheds() }
                item("定时任务", s.scheds?.let { schedSummary(it, task.id, System.currentTimeMillis(), s.schedZone) } ?: "看、停、删") { s.openScheds(task.id) }
                item("终端", if (task.terminal) "看它在电脑上的终端" else "终端没开着") { s.panel = Panel.Terminal }
                item("用量", s.overview.usage.filter { it.windows.isNotEmpty() }.joinToString("  ") { "${brandShortName(it.cli)} ${it.peakPercent}%" }) { s.panel = Panel.Usage }
                item(if (s.focusMode) "退出专注" else "专注", "只看对话") { s.focusMode = !s.focusMode }
                item("改名、换一家、归档…", null) { s.panel = Panel.TaskMenu }
            }
        }
    }
}

private fun statusDotColor(st: String): Color = when (st) {
    "attn", "asking" -> AdeAmber
    "busy", "bgrun", "wait" -> AdeBlue
    "idle", "handed" -> AdeGreen
    else -> AdeDim
}

/** 子任务切换：主任务 + 最多 3 个，选中的蓝字 + 下划线；多的收进「⌄ N」。名字用角色，没有角色用短标题，重名加序号 */
@Composable
internal fun SubTaskTabs(s: MobileState, parent: Task, roles: List<Task>, current: Task) {
    if (roles.isEmpty()) return
    val names = subTaskNames(roles)
    var open by remember { mutableStateOf(false) }
    // 当前看的子任务不在前 3 个里：把它换进来
    val first = roles.take(3).let { if (current.id != parent.id && current.id !in it.map { r -> r.id } && it.isNotEmpty()) it.dropLast(1) + current else it }
    val rest = roles.size - first.size
    Row(
        Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            (listOf(parent) + first).forEach { t ->
                val on = t.id == current.id
                val st = s.overview.shownStatus(t)
                Column(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable { s.openTask(t.id) }.padding(horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(Modifier.height(38.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (t.id != parent.id) {
                            if (st == "attn" || st == "asking") NeedsYouIcon(10.dp) else Box(Modifier.size(6.dp).background(statusDotColor(st), CircleShape))
                        }
                        Text(
                            if (t.id == parent.id) "主任务" else names[t.id].orEmpty(),
                            fontSize = 14.sp, lineHeight = 20.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (on) AdeBlue else AdeText, maxLines = 1
                        )
                    }
                    Box(Modifier.width(22.dp).height(2.dp).background(if (on) AdeBlue else Color.Transparent, RoundedCornerShape(1.dp)))
                }
            }
        }
        if (rest > 0) {
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = true }.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(androidx.compose.material.icons.Icons.Default.KeyboardArrowDown, null, Modifier.size(20.dp), tint = AdeDim)
                    Text("$rest", fontSize = 13.sp, color = AdeDim)
                }
                DropdownMenu(open, { open = false }, containerColor = AdeCard) {
                    roles.forEach { t ->
                        val st = s.overview.shownStatus(t)
                        DropdownMenuItem(
                            leadingIcon = { if (st == "attn" || st == "asking") NeedsYouIcon(12.dp) else Box(Modifier.size(7.dp).background(statusDotColor(st), CircleShape)) },
                            text = {
                                Column {
                                    Text(names[t.id].orEmpty(), fontSize = 14.sp, color = if (t.id == current.id) AdeBlue else AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${taskSpecLabel(t, s.overview.models)} · ${t.note.ifBlank { statusLabel(st) }}", fontSize = 12.sp, color = AdeDim, maxLines = 1)
                                }
                            },
                            onClick = { open = false; s.openTask(t.id) }
                        )
                    }
                }
            }
        }
    }
    HorizontalDivider(color = AdeBorder.copy(alpha = 0.5f))
}

/** 子任务显示的名字：角色名 → 标题前 6 个字 → 「子任务 N」；重名的加序号 */
internal fun subTaskNames(roles: List<Task>): Map<String, String> {
    val base = roles.mapIndexed { i, t ->
        t.id to (t.role.ifBlank { t.title.replace(Regex("\\s+"), "").take(6) }.ifBlank { "子任务 ${i + 1}" })
    }
    val count = base.groupingBy { it.second }.eachCount()
    val seen = mutableMapOf<String, Int>()
    return base.associate { (id, n) ->
        if ((count[n] ?: 0) > 1) { val k = (seen[n] ?: 0) + 1; seen[n] = k; id to "$n $k" } else id to n
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelPickerPanel(s: MobileState, task: Task, close: () -> Unit) {
    val models = s.overview.models
    val mode = s.modelPickerMode
    val canSwitchCli = mode != ModelPickerMode.Task && mode != ModelPickerMode.Reception

    val initialSpec = when (mode) {
        ModelPickerMode.Task -> ModelSpec(task.cli.ifBlank { "claude" }, task.model, task.effort)
        ModelPickerMode.Kid -> s.detail?.kidSpec ?: ModelSpec(task.cli.ifBlank { "claude" }, task.model, task.effort)
        ModelPickerMode.ReviewSpec -> s.detail?.reviewSpec ?: ModelSpec(if (task.cli == "codex") "claude" else "codex", "", "high")
        ModelPickerMode.CrossReview -> s.reviewDraftSpec ?: ModelSpec(if (task.cli == "codex") "claude" else "codex", "", "high")
        ModelPickerMode.Reception -> s.reception?.takeIf { it.first == task.id }?.second?.spec ?: ModelSpec("claude", "", "")
    }

    val reception = s.reception?.takeIf { it.first == task.id }?.second
    // 电脑那边改了：开着的这张也跟着变
    var selectedCli by remember(mode, task.id, initialSpec) { mutableStateOf(initialSpec.cli) }
    val cliModelInfo = models.find { it.cli == selectedCli }
    var selectedVariant by remember(selectedCli, mode, task.id, initialSpec) {
        mutableStateOf(
            if (selectedCli == initialSpec.cli && initialSpec.model.isNotBlank()) initialSpec.model
            else cliModelInfo?.defaultVariant.orEmpty()
        )
    }
    val variantObj = cliModelInfo?.variants?.find { it.id == selectedVariant || it.id.contains("-$selectedVariant-") }
        ?: cliModelInfo?.variants?.firstOrNull()
    // 各型号档数不一样，电脑报几档就几档；不分档的不显示。电脑没给型号时才用这三档
    val efforts = variantObj?.efforts ?: listOf("low", "medium", "high")
    var selectedEffort by remember(selectedCli, selectedVariant, mode, task.id, initialSpec) {
        mutableStateOf(
            listOf(if (selectedCli == initialSpec.cli) initialSpec.effort else "", cliModelInfo?.defaultEffort.orEmpty(), "high")
                .firstOrNull { it in efforts } ?: efforts.lastOrNull().orEmpty()
        )
    }

    if (canSwitchCli && models.isNotEmpty()) {
        Text("选择工具", color = AdeDim, fontSize = 12.5.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            models.forEach { m ->
                val on = m.cli == selectedCli
                FilterChip(
                    selected = on,
                    onClick = { selectedCli = m.cli },
                    label = { Text(m.name.ifBlank { toolName(m.cli) }) }
                )
            }
        }
        // 整家用不了的（检测没过）：收起来，点开看原因，选不了
        val bad = s.overview.badModels
        if (bad.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            Text(
                "用不了的 ${bad.size} 家 " + if (open) "▴" else "▾",
                color = AdeDim, fontSize = 12.5.sp,
                modifier = Modifier.clickable { open = !open }.padding(vertical = 4.dp)
            )
            if (open) bad.forEach { b ->
                Text("${b.name}：${b.fail.ifBlank { "没回复" }}", color = AdeRed, fontSize = 12.5.sp, maxLines = 2)
            }
        }
    }

    val allVariants = cliModelInfo?.variants.orEmpty()
    // 检测时回不上来的型号收进「用不了的」；正在用的那个照样显示
    val isCur = { v: ModelVariant -> v.id == selectedVariant || (selectedVariant.isBlank() && v.id == cliModelInfo?.defaultVariant) }
    val variants = allVariants.filter { it.works != false || isCur(it) }
    val badVariants = allVariants.filter { it.works == false && !isCur(it) }
    if (variants.isNotEmpty()) {
        Text("选择型号", color = AdeDim, fontSize = 12.5.sp)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (badVariants.isNotEmpty()) {
                var open by remember(selectedCli) { mutableStateOf(false) }
                Text(
                    "用不了的 ${badVariants.size} 个 " + if (open) "▴" else "▾",
                    color = AdeDim, fontSize = 12.5.sp,
                    modifier = Modifier.clickable { open = !open }.padding(vertical = 4.dp)
                )
                if (open) badVariants.forEach { v ->
                    Text("${v.name.ifBlank { prettyModel(v.id) }}：${v.fail.ifBlank { "没回复" }}", color = AdeRed, fontSize = 12.5.sp, maxLines = 2)
                }
            }
            variants.forEach { v ->
                val on = v.id == selectedVariant || (selectedVariant.isBlank() && v.id == cliModelInfo?.defaultVariant)
                Surface(
                    color = if (on) AdeWash else AdeCard,
                    shape = RoundedCornerShape(11.dp),
                    border = BorderStroke(1.dp, if (on) AdeBlue else AdeBorder),
                    modifier = Modifier.fillMaxWidth().clickable { selectedVariant = v.id }
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(v.name.ifBlank { prettyModel(v.id) }, color = AdeText, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        if (on) Icon(Icons.Default.Check, null, tint = AdeBlue)
                    }
                }
            }
        }
    } else if (models.isEmpty()) {
        Text("当前电脑未返回可用模型列表，请确认 Mac 端已更新并在线。", color = AdeDim, fontSize = 13.sp)
    }

    if (efforts.isNotEmpty()) {
        Text("思考档位" + if (selectedEffort.isNotEmpty()) " · $selectedEffort" else "", color = AdeDim, fontSize = 12.5.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            efforts.forEach { eff ->
                FilterChip(
                    selected = selectedEffort == eff,
                    onClick = { selectedEffort = eff },
                    label = { Text(effortLabel(eff)) }
                )
            }
        }
    }

    // Claude 的 Ultracode：跟档位分开，拨了就生效，不用点确定
    val ultra = s.detail?.ultra
    if (mode == ModelPickerMode.Task && ultra != null && selectedCli == "claude" && "xhigh" in efforts) {
        Row(Modifier.fillMaxWidth().clickable(enabled = s.online) { s.setUltra(task.id, !ultra) }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ultracode", color = AdeText, fontSize = 14.sp)
                Text("每件事都可以拆成多个 agent 一起做，做得更细，也更费额度", color = AdeDim, fontSize = 12.sp)
            }
            androidx.compose.material3.Switch(checked = ultra, enabled = s.online, onCheckedChange = { s.setUltra(task.id, it) })
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        when (mode) {
            ModelPickerMode.Kid -> OutlinedButton(
                onClick = { s.act("model/follow") { s.setKidSpec(task.id, null) } },
                enabled = s.online && !s.working,
                shape = AdeShape,
                modifier = Modifier.weight(1f)
            ) { TapLabel(s.tap, "model/follow") { Text("跟随主 agent", fontSize = 13.sp) } }

            ModelPickerMode.Reception -> if (reception?.own == true) OutlinedButton(
                onClick = { s.act("model/follow") { s.setReceptionModel(task.id, null) } },
                enabled = s.online && !s.working,
                shape = AdeShape,
                modifier = Modifier.weight(1f)
            ) { TapLabel(s.tap, "model/follow") { Text("跟主任务", fontSize = 13.sp) } }

            ModelPickerMode.ReviewSpec -> {
                OutlinedButton(
                    onClick = { s.setReviewOff(task.id, true); close() },
                    enabled = s.online && !s.working,
                    shape = AdeShape,
                    modifier = Modifier.weight(1f)
                ) { Text("关闭自动评审", fontSize = 13.sp) }
            }

            else -> Unit
        }
        Button(
            onClick = {
                val spec = ModelSpec(selectedCli, selectedVariant, selectedEffort)
                if (mode == ModelPickerMode.CrossReview) { s.reviewDraftSpec = spec; s.panel = Panel.CrossReview } else s.act("model/ok") { when (mode) {
                    ModelPickerMode.Task -> s.setTaskModel(task.id, selectedVariant, selectedEffort)
                    ModelPickerMode.Kid -> s.setKidSpec(task.id, spec)
                    ModelPickerMode.ReviewSpec -> {
                        s.setReviewSpec(task.id, spec)
                    }
                    ModelPickerMode.Reception -> s.setReceptionModel(task.id, spec)
                    ModelPickerMode.CrossReview -> Unit
                } }
            },
            enabled = s.online && !s.working,
            shape = AdeShape,
            modifier = Modifier.weight(1f)
        ) { TapLabel(s.tap, "model/ok") { Text("确定", fontSize = 14.sp) } }
    }
}

@Composable
internal fun CrossReviewPanel(s: MobileState, task: Task) {
    val spec = s.reviewDraftSpec
    Text(
        "换一个模型独立审「${task.title.take(36)}」的产出（当前用 ${taskSpecLabel(task, s.overview.models)}），按「必须改 / 建议改」列问题，审完交回给主 agent。",
        color = AdeDim,
        fontSize = 13.sp,
        lineHeight = 20.sp
    )
    OutlinedTextField(
        value = s.reviewFocus,
        onValueChange = { s.reviewFocus = it },
        label = { Text("重点关注（选填）") },
        placeholder = { Text("不写就对照你的要求全面看") },
        minLines = 3,
        maxLines = 6,
        shape = AdeShape,
        modifier = Modifier.fillMaxWidth()
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("评审模型", color = AdeDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
        OutlinedButton(
            onClick = { s.openModelPicker(ModelPickerMode.CrossReview) },
            shape = RoundedCornerShape(999.dp)
        ) {
            Text(spec?.let { specShortLabel(it, s.overview.models) } ?: "自动选另一个模型", color = AdeBlue, fontSize = 13.sp)
        }
    }
    Button(
        onClick = { s.act("review/go") { s.startCrossReview(task.id, spec, s.reviewFocus) } },
        enabled = s.online && !s.working,
        shape = AdeShape,
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) { TapLabel(s.tap, "review/go") { Text("开始评审", fontSize = 15.sp) } }
}

@Composable
internal fun UsagePanel(usage: List<AccountUsage>) {
    if (usage.isEmpty()) {
        Text("暂无各账号用量数据（请确认 Mac 端已更新并开启对应工具的用量统计）。", color = AdeDim, fontSize = 13.5.sp)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        usage.forEach { u ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AdeCard)
                    .border(1.dp, AdeBorder, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BrandIcon(u.cli, 18.dp)
                    Text(brandShortName(u.cli), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AdeText)
                    if (u.plan.isNotBlank()) {
                        Text(u.plan, fontSize = 11.5.sp, color = AdeDim, modifier = Modifier.background(AdeSubtle, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    if (u.at > 0L) {
                        Text(formatTime(u.at), fontSize = 11.sp, color = AdeDim)
                    }
                }
                if (u.windows.isEmpty()) {
                    Text(u.note.ifBlank { "暂无额度窗口信息" }, fontSize = 12.5.sp, color = AdeDim)
                } else {
                    u.windows.forEach { w ->
                        val pct = kotlin.math.round(w.used).toInt().coerceIn(0, 100)
                        val barColor = when {
                            pct >= 85 -> AdeRed
                            pct >= 60 -> AdeAmber
                            else -> AdeBlue
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(w.label, fontSize = 12.5.sp, color = AdeText, modifier = Modifier.weight(1f))
                                if (w.resetsAt > 0L) {
                                    Text(formatResetTime(w.resetsAt), fontSize = 11.5.sp, color = AdeDim, modifier = Modifier.padding(end = 8.dp))
                                }
                                Text("$pct%", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = barColor)
                            }
                            LinearProgressIndicator(
                                progress = { pct / 100f },
                                color = barColor,
                                trackColor = AdeSubtle,
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TerminalPanel(
    s: MobileState,
    task: Task,
    screen: String,
    onCopy: (String) -> Unit
) {
    if (!task.terminal) {
        Text("这个任务的电脑终端目前未开启。发送消息后电脑会自动恢复终端。", color = AdeDim, fontSize = 13.5.sp)
        return
    }
    Text(
        screen.ifBlank { "（终端暂无输出内容）" },
        fontFamily = FontFamily.Monospace,
        fontSize = 11.5.sp,
        lineHeight = 16.5.sp,
        color = AdeText,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 160.dp, max = 340.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AdeCodeBg)
            .border(1.dp, AdeBorder, RoundedCornerShape(10.dp))
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState())
            .padding(10.dp)
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (task.status == "busy") {
            OutlinedButton(
                onClick = { s.interrupt(task.id) },
                enabled = s.online && !s.working,
                shape = AdeShape,
                modifier = Modifier.weight(1f)
            ) { Text("打断（Esc）", color = AdeRed, fontSize = 13.sp) }
        }
        OutlinedButton(
            onClick = { if (screen.isNotBlank()) onCopy(screen) },
            enabled = screen.isNotBlank(),
            shape = AdeShape,
            modifier = Modifier.weight(1f)
        ) { Text("复制终端内容", fontSize = 13.sp) }
    }
}
