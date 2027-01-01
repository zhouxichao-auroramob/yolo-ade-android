package dev.yoloade.mobile

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun AttentionBanner(
    task: Task,
    items: List<Task>,
    cardedTargetId: String?,
    hasTodoCard: Boolean,
    onJumpToRole: (String) -> Unit,
    /** 你已经回了（正在发 / 最后一条是你的话）：「要你定」那句不再提，对齐 Mac */
    answered: Boolean = false,
    /** 刚在卡片上点了确认的任务：后台状态要过几秒才更新，这几秒里别再喊同一个确认（对齐 Mac） */
    justPicked: Set<String> = emptySet(),
    /** 要输密码的卡片正摆在下面：横条不再说一遍（对齐 Mac） */
    hasSecretCard: Boolean = false,
    /** 接待里等你同意的卡片正摆在下面，或刚批完 */
    hasApproval: Boolean = false
) {
    val visible = items.filter { x ->
        val coveredByMenu = (x.id == cardedTargetId || x.id in justPicked) &&
            (x.attention.contains("确认") || x.attention.contains("待回复") || x.attention.contains("问你"))
        // 下面已经有「要你做的」卡：这个任务自己的那条不再重复（它说的就是卡里的事）
        val coveredByTodo = hasTodoCard && x.id == task.id
        val decide = x.attention.contains("要你定") || x.attention.contains("decision")
        // 「要你定 N 件」说的是这个任务自己的上一条话：在它的页面上不提（下面马上就是「要你做的」卡，对齐 Mac）
        val coveredByAnswer = decide && (x.status == "busy" || x.id == task.id)
        val coveredBySecret = hasSecretCard && (x.attention.startsWith("要你输一下") || x.attention.startsWith("Needs your input"))
        val coveredByApproval = hasApproval && x.role == RECEPTION_ROLE && Regex("等你[批同]").containsMatchIn(x.attention)
        !coveredByApproval && !coveredBySecret && !coveredByMenu && !coveredByTodo && !coveredByAnswer
    }
    if (visible.isEmpty()) return
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(AdeWarnBg)
            .border(1.dp, AdeAmber.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("要你处理", color = AdeAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        visible.forEach { x ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val prefix = if (x.id == task.id) "" else "「${x.role.ifBlank { "子任务" }}」"
                Text(
                    "$prefix${x.attention}",
                    color = AdeText,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.weight(1f)
                )
                if (x.id != task.id) {
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        onClick = { onJumpToRole(x.id) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("查看", color = AdeAmber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun LiveActivityBar(
    task: Task,
    detail: Detail?,
    children: List<Task>,
    expanded: Boolean,
    tap: Tap,
    onStopJob: (JobCmd) -> Unit,
    onToggleExpand: () -> Unit
) {
    val live = detail?.live
    val busy = task.status == "busy"
    val jobs = otherJobs(task.jobCmds, if (busy) runningSteps(live?.steps.orEmpty()) else emptyList())
    if (!task.terminal && !busy && jobs.isEmpty() && live == null) return

    var nowMs by remember(task.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(task.id, busy, live?.started) {
        if (busy) {
            while (true) {
                nowMs = System.currentTimeMillis()
                kotlinx.coroutines.delay(1000)
            }
        } else {
            nowMs = System.currentTimeMillis()
        }
    }

    val ended = when {
        live != null && live.ended > 0L -> live.ended
        !busy && live != null && live.started > 0L && task.lastAt >= live.started -> task.lastAt
        else -> 0L
    }
    val busyKids = if (busy) emptyList() else children.filter { it.status == "busy" }.map { it.role.ifBlank { it.title.substringBefore("：") } }.distinct()
    val waitFor = if (busyKids.isNotEmpty()) {
        "在等 ${busyKids.take(3).joinToString("、")}${if (busyKids.size > 3) " 等 ${busyKids.size} 个" else ""} 交回"
    } else ""

    // 这一轮说完了、但还在等后台（本地服务不算）：别写「做完了」
    val askers = jobs.map { it.who }.filter { it.isNotBlank() }.distinct().joinToString("、")
    val stillOn = if (askers.isNotEmpty()) "在等 $askers 看完" else if (jobs.any { !it.service }) "这一轮说完了，后台命令还在跑" else ""

    val hasProblem = !live?.problem.isNullOrBlank()
    // 连不上、正在自己重试：提醒一下，不算出错
    val problemColor = if (live?.problemKind == "retry") AdeAmber else AdeRed
    // 你最后说的那句后面什么都没有、它也没在干活：不能写「做完了」
    val unanswered = !busy && waitFor.isEmpty() && unanswered(detail?.messages.orEmpty(), nowMs)
    val headColor = when {
        hasProblem -> problemColor
        unanswered -> AdeAmber
        busy -> AdeBlue
        waitFor.isNotEmpty() -> AdeBlue
        task.attention.isNotBlank() -> AdeAmber
        else -> AdeGreen
    }
    val headText = when {
        hasProblem -> if (live?.problemKind == "error") "出错了：${live.problem}" else live?.problem.orEmpty()
        busy -> live?.status?.ifBlank { detail?.activity?.doing?.ifBlank { "在想…" } } ?: detail?.activity?.doing?.ifBlank { "在想…" } ?: "在想…"
        live != null && live.started > 0L && ended > 0L -> when {
            waitFor.isNotEmpty() -> waitFor
            task.attention.isNotBlank() -> "这一轮停了，有事等你处理"
            stillOn.isNotEmpty() -> stillOn
            live.interrupted -> "打断了，在等你说话"
            unanswered -> UNANSWERED
            else -> "这一轮做完了"
        }
        unanswered -> UNANSWERED
        stillOn.isNotEmpty() -> stillOn
        waitFor.isNotEmpty() -> waitFor
        task.attention.isNotBlank() -> "有事等你处理"
        else -> "在等你说话"
    }
    val elapsedText = when {
        // 上一轮已经结束、新的还没开始记的那一会儿不写用时，不然会从很早以前那句话算起
        busy && live != null && live.started > 0L && live.ended == 0L -> "已经跑了 ${formatDuration(maxOf(0L, (nowMs - live.started) / 1000L))}"
        !busy && live != null && live.started > 0L && ended > live.started -> "用了 ${formatDuration((ended - live.started) / 1000L)}"
        else -> ""
    }

    val allSteps = live?.steps.orEmpty()
    val stepCount = live?.count ?: allSteps.size
    val canExpand = allSteps.isNotEmpty() || jobs.isNotEmpty()
    val open = expanded && canExpand
    val running = if (busy) runningSteps(allSteps) else emptyList()
    val visibleSteps = if (open) allSteps else emptyList()
    // 收起时只有一行，屏幕留给对话：在干活就写正在做的那一步，点这一行展开看每一步、原命令和后台命令
    val lineText = if (busy && !hasProblem && !open) (running.lastOrNull()?.text ?: headText) else headText
    val lineTime = if (open) elapsedText else elapsedText.removePrefix("已经跑了 ")

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(AdeCard)
            .then(if (hasProblem) Modifier.border(1.dp, problemColor.copy(alpha = 0.55f), RoundedCornerShape(10.dp)) else Modifier)
            .then(if (canExpand) Modifier.clickable(onClick = onToggleExpand) else Modifier)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(7.dp).background(headColor, CircleShape))
            Text(
                lineText,
                fontSize = 12.5.sp,
                color = if (busy && !hasProblem) AdeText else headColor,
                maxLines = if (hasProblem) 3 else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (jobs.isNotEmpty() && !open) Text("后台 ${jobs.size}", fontSize = 11.5.sp, color = AdeGreen, maxLines = 1)
            if (lineTime.isNotEmpty()) Text(lineTime, fontSize = 11.5.sp, color = AdeDim, maxLines = 1)
            if (canExpand) Text("${if (stepCount > 0) "$stepCount 步 " else ""}${if (open) "↑" else "↓"}", fontSize = 11.5.sp, color = AdeBlue, maxLines = 1)
        }

        // 展开：最近 20 步，可以滚动
        if (visibleSteps.isNotEmpty()) {
            val stepsMod = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState(Int.MAX_VALUE))   // 一展开就在最新那步
            Column(stepsMod, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                if (stepCount > allSteps.size) {
                    Text("更早还有 ${stepCount - allSteps.size} 步", fontSize = 11.sp, color = AdeDim.copy(alpha = 0.7f))
                }
                visibleSteps.forEach { step ->
                    val realIdx = allSteps.indexOf(step)
                    val nextAt = if (step.done > 0L) step.done else if (step in running) nowMs else allSteps.getOrNull(realIdx + 1)?.at ?: if (ended > 0L) ended else nowMs
                    val secs = maxOf(0L, (nextAt - step.at) / 1000L)
                    // 没出结果的才是「正在做」（蓝点在跳），做完的变淡，跟电脑上一样
                    val cur = step in running
                    val pulse = if (cur) androidx.compose.animation.core.rememberInfiniteTransition(label = "step").animateFloat(
                        initialValue = 1f, targetValue = 0.3f,
                        animationSpec = androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(600), androidx.compose.animation.core.RepeatMode.Reverse),
                        label = "dot"
                    ).value else 1f
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("•", color = if (cur) AdeBlue.copy(alpha = pulse) else AdeDim.copy(alpha = 0.45f), fontSize = 12.sp, modifier = Modifier.padding(end = 6.dp))
                        Text(
                            step.text,
                            fontSize = 12.sp,
                            color = if (cur) AdeText else AdeDim.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            formatDuration(secs),
                            fontSize = 11.sp,
                            color = if (secs >= 120L) AdeAmber else AdeDim.copy(alpha = 0.7f)
                        )
                    }
                    CommandText(step.cmd)
                }
            }
        }

        // 后台命令行（对齐 Mac jobRow）
        if (open) jobs.forEach { first ->
            // 点命令展开看全文，再点收起
            var whole by remember(first.pid, first.cmd) { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (first.who.isNotBlank()) "${first.who} 在看：" else if (first.service) "本地服务：" else "后台在跑：",
                    fontSize = 11.5.sp,
                    color = AdeGreen,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    first.cmd,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = AdeDim,
                    maxLines = if (whole) 20 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable(onClickLabel = if (whole) "收起" else "展开完整命令") { whole = !whole }.padding(vertical = 6.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(formatDuration(first.secs), fontSize = 11.sp, color = AdeDim)
                // 停掉这一条，任务不受影响（旧版电脑不带编号，就不显示）
                if (first.pid > 0) IconButton({ onStopJob(first) }, Modifier.size(34.dp), enabled = !tap.busy("job")) {
                    if (tap.on("job/${first.pid}")) TapSpinner(tap, "job/${first.pid}")
                    else Box(Modifier.size(11.dp).clip(RoundedCornerShape(2.5.dp)).background(AdeRed).semantics { contentDescription = "停掉这条命令" })
                }
            }
        }
    }
}

/** 要你处理的卡片外框：标题那行一直在，点一下收成一行、再点展开（不是关掉）。
 *  展开时最高占屏幕四成，里面自己滚，上面的对话始终看得到 */
@Composable
private fun CardFrame(title: String, brief: String, color: Color, folded: Boolean, onFold: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val most = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.4f).dp
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(AdeCard)
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (folded) "展开" else "收起", onClick = onFold).padding(start = 12.dp, end = 8.dp).heightIn(min = 38.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, color = color, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(if (folded) brief.replace(Regex("\\s+"), " ") else "", Modifier.weight(1f).padding(horizontal = 8.dp), color = AdeText, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(if (folded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, if (folded) "展开" else "收起", tint = AdeDim, modifier = Modifier.size(22.dp))
        }
        if (!folded) Column(
            Modifier.fillMaxWidth().heightIn(max = most).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            content = content
        )
    }
}

/** 要输密码的命令：看清楚命令，输了电脑上才开始跑。输的字不存（切走就没了） */
@Composable
internal fun SecretCard(j: SecretAsk, off: Boolean, tap: Tap, group: String, folded: Boolean, onFold: () -> Unit, onAnswer: (String?) -> Unit) {
    val run = j.state == "running"
    val title = (if (j.from.isNotBlank()) "「${j.from}」" else "") + when (j.state) { "again" -> "还要你输一下"; "running" -> "命令正在跑"; else -> "要你输一下密码" }
    var text by remember(j.state, j.prompt) { mutableStateOf("") }
    val go = { if (text.isNotEmpty() && !off) { onAnswer(text); text = "" } }
    CardFrame(title, j.why, AdeAmber, folded, onFold) {
        Text(j.why, color = AdeText, fontSize = 13.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
        Text(
            j.cmd, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp, color = AdeDim,
            modifier = Modifier.fillMaxWidth().heightIn(max = 140.dp).clip(RoundedCornerShape(8.dp)).background(AdeCodeBg).verticalScroll(rememberScrollState()).padding(8.dp)
        )
        if (j.prompt.isNotBlank()) Text(j.prompt, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = AdeDim)
        if (!run) {
            androidx.compose.material3.OutlinedTextField(
                value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(if (j.hidden) "在这里输密码" else "在这里回答", fontSize = 14.sp) },
                visualTransformation = if (j.hidden) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = if (j.hidden) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Text,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Send
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { go() })
            )
            Text("只交给这条命令：不保存，不进对话，它也看不到", color = AdeDim, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onAnswer(null) }, enabled = !off && !tap.busy(group), shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                TapLabel(tap, "$group/no") { Text(if (j.state == "ask") "不输了" else "停掉", fontSize = 13.sp) }
            }
            if (!run) Button(onClick = { go() }, enabled = !off && text.isNotEmpty() && !tap.busy(group), shape = RoundedCornerShape(10.dp), modifier = Modifier.weight(1f)) {
                TapLabel(tap, "$group/go") { Text(if (j.state == "ask") "开始跑" else "交给它", fontSize = 13.sp) }
            }
        }
    }
}

@Composable
internal fun TermMenuCard(
    menu: TermMenuPrompt,
    working: Boolean,
    tap: Tap,
    group: String,
    folded: Boolean,
    onFold: () -> Unit,
    onChoose: (String) -> Unit,
    onTermKey: (String) -> Unit
) {
    val ask = menu.title.ifBlank { "要你选一下" }
    CardFrame(if (menu.fromRole.isNotBlank()) "「${menu.fromRole}」在问" else "在问你", ask, AdeAmber, folded, onFold) {
        Text(ask, color = AdeText, fontSize = 13.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
        if (menu.detail.isNotEmpty()) {
            Text(
                menu.detail.joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = AdeDim,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(AdeCodeBg)
                    .padding(8.dp)
            )
        }
        if (menu.options.isEmpty() && menu.screen.isNotBlank()) {
            Text(
                menu.screen,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = AdeDim,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 120.dp)
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(8.dp))
                    .background(AdeCodeBg)
                    .padding(8.dp)
            )
        }
        if (menu.options.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                menu.options.forEach { opt ->
                    OutlinedButton(
                        onClick = { onChoose(opt.key) },
                        enabled = !working && !tap.busy(group),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AdeBorder),
                        modifier = Modifier.fillMaxWidth().dimIfOther(tap, group, opt.key),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(opt.shownLabel, color = AdeText, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                        TapSpinner(tap, "$group/${opt.key}")
                    }
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onTermKey("enter") },
                    enabled = !working && !tap.busy(group),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) { TapLabel(tap, "$group/enter") { Text("确认（回车）", fontSize = 13.sp) } }
                OutlinedButton(
                    onClick = { onTermKey("esc") },
                    enabled = !working && !tap.busy(group),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) { TapLabel(tap, "$group/esc") { Text("取消（Esc）", fontSize = 13.sp) } }
            }
        }
    }
}

@Composable
internal fun AskingCard(
    asking: AskingPrompt,
    working: Boolean,
    tap: Tap,
    group: String,
    folded: Boolean,
    onFold: () -> Unit,
    onAttach: AttachTo,
    onSubmit: (JSONArray) -> Unit
) {
    @Suppress("NAME_SHADOWING") val working = working || tap.busy(group)
    val askDraft = remember(asking.tool) { AskDraft.of(asking.tool) }
    val singlePick = askDraft.single
    val multiPick = askDraft.multi
    val freeText = askDraft.text
    val atts = askDraft.atts

    val multiMode = asking.questions.size > 1 || asking.questions.any { it.multi || it.options.isEmpty() }

    fun isAnswered(qi: Int): Boolean {
        val q = asking.questions[qi]
        return when {
            freeText[qi]?.isNotBlank() == true -> true
            q.multi -> multiPick[qi]?.isNotEmpty() == true
            else -> singlePick[qi] != null
        }
    }

    fun buildAnswersJson(): JSONArray = JSONArray().apply {
        asking.questions.forEachIndexed { qi, q ->
            val obj = JSONObject()
            val text = freeText[qi]?.trim().orEmpty()
            when {
                text.isNotEmpty() -> {
                    obj.put("pick", JSONObject.NULL)
                    obj.put("picks", JSONArray())
                    obj.put("text", expandAll(text, atts, keepMissing = false))
                }
                q.multi -> {
                    obj.put("pick", JSONObject.NULL)
                    obj.put("picks", JSONArray(multiPick[qi].orEmpty().sorted()))
                    obj.put("text", JSONObject.NULL)
                }
                else -> {
                    obj.put("pick", singlePick[qi] ?: JSONObject.NULL)
                    obj.put("picks", JSONArray())
                    obj.put("text", JSONObject.NULL)
                }
            }
            put(obj)
        }
    }

    val doneCount = asking.questions.indices.count { isAnswered(it) }
    val header = if (asking.fromRole.isNotBlank()) {
        "「${asking.fromRole}」在问你${if (multiMode) " ${asking.questions.size} 个问题" else ""}"
    } else {
        "在问你${if (multiMode) " ${asking.questions.size} 个问题" else ""}"
    }

    CardFrame(header, asking.questions.firstOrNull()?.question.orEmpty(), AdeBlue, folded, onFold) {
        asking.questions.forEachIndexed { qi, q ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        append(if (asking.questions.size > 1) "${qi + 1}. ${q.question}" else q.question)
                        if (q.multi) {
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = AdeDim, fontSize = 12.sp, fontWeight = FontWeight.Normal))
                            append("  可多选")
                            pop()
                        }
                    },
                    color = AdeText,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 19.sp
                )
                if (q.options.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = freeText[qi].orEmpty(),
                            onValueChange = { freeText[qi] = it },
                            placeholder = { Text("在这里写", fontSize = 13.sp) },
                            trailingIcon = { PickImage(onAttach) { k, p -> freeText[qi] = addTag(atts, k, p, freeText[qi].orEmpty()) } },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = { freeText[qi] = "不用" },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) { Text("不用", fontSize = 12.sp) }
                    }
                } else {
                    q.options.forEachIndexed { oi, opt ->
                        val selected = if (q.multi) oi in multiPick[qi].orEmpty() else singlePick[qi] == oi
                        Surface(
                            color = if (selected) AdeWash else AdeCard,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, if (selected) AdeBlue else AdeBorder),
                            modifier = Modifier.fillMaxWidth().alpha(if (tap.busy(group) && !selected) 0.38f else 1f).toggleable(
                                value = selected,
                                enabled = !working,
                                role = if (q.multi) androidx.compose.ui.semantics.Role.Checkbox else androidx.compose.ui.semantics.Role.RadioButton
                            ) {
                                freeText.remove(qi)
                                if (q.multi) {
                                    val cur = multiPick[qi].orEmpty().toMutableSet()
                                    if (oi in cur) cur.remove(oi) else cur.add(oi)
                                    multiPick[qi] = cur
                                } else {
                                    singlePick[qi] = oi
                                    if (!multiMode) {
                                        onSubmit(buildAnswersJson())
                                    }
                                }
                            }
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                PickMark(selected, q.multi)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(opt.label, color = AdeText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    if (opt.description.isNotBlank()) {
                                        Text(opt.description, color = AdeDim, fontSize = 12.sp, lineHeight = 16.sp)
                                    }
                                }
                                if (selected && !multiMode) TapSpinner(tap, "$group/submit")
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (tap.busy(group)) "正在发给电脑…" else if (multiMode) "已选 $doneCount / ${asking.questions.size}" else "点一个就发出去",
                color = AdeDim,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
            if (multiMode) {
                Button(
                    onClick = { onSubmit(buildAnswersJson()) },
                    enabled = !working && doneCount == asking.questions.size,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) { TapLabel(tap, "$group/submit") { Text("提交", fontSize = 13.sp) } }
            }
        }
    }
}

/** 选项前面的记号：单选是圆点，多选是方框打勾 */
@Composable
private fun PickMark(on: Boolean, multi: Boolean) {
    val edge = if (on) AdeBlue else AdeDim
    val tick = AdeOnBlue
    androidx.compose.foundation.Canvas(Modifier.size(16.dp)) {
        val w = 1.5.dp.toPx()
        val line = androidx.compose.ui.graphics.drawscope.Stroke(w)
        if (multi) {
            val r = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
            if (on) {
                drawRoundRect(edge, cornerRadius = r)
                val p = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * .25f, size.height * .52f)
                    lineTo(size.width * .43f, size.height * .70f)
                    lineTo(size.width * .76f, size.height * .32f)
                }
                drawPath(p, tick, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            } else {
                drawRoundRect(edge, androidx.compose.ui.geometry.Offset(w / 2, w / 2), androidx.compose.ui.geometry.Size(size.width - w, size.height - w), r, style = line)
            }
        } else {
            drawCircle(edge, (size.minDimension - w) / 2, style = line)
            if (on) drawCircle(edge, size.minDimension * .27f)
        }
    }
}

/** 从相册选一张图 / 一段视频放进卡片的回答框：传到电脑，框里多一个「[图1]」 */
typealias AttachTo = (uri: android.net.Uri, put: (kind: String, path: String) -> Unit) -> Unit

/** 往这个框里加一张：编号接着这张卡片已有的往下排 */
private fun addTag(atts: MutableList<String>, kind: String, path: String, text: String): String {
    atts.add("$kind:$path")
    val tag = "[$kind${atts.count { it.startsWith("$kind:") }}]"
    return if (text.isBlank()) tag else "$text $tag"
}

@Composable
private fun PickImage(attach: AttachTo, onPut: (String, String) -> Unit) {
    val put = rememberUpdatedState(onPut)
    val pick = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) attach(uri) { k, p -> put.value(k, p) } }
    IconButton(onClick = { pick.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }) {
        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_image), "加图片", tint = AdeDim, modifier = Modifier.size(20.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TodoCard(
    model: TodoCardModel,
    messages: List<Line>,
    working: Boolean,
    onSend: (String) -> Unit,
    onAttach: AttachTo,
    folded: Boolean,
    onFold: () -> Unit
) {
    val brief = when (model) {
        is TodoCardModel.Choices -> model.options.joinToString("  ") { "${it.letter} ${it.title}" }
        is TodoCardModel.Form -> model.items.firstOrNull()?.text?.let { askOnly(it).replace(Regex("[*`]"), "") }.orEmpty()
    }
    val title = when (model) {
        is TodoCardModel.Choices -> "要你选"
        is TodoCardModel.Form -> "要你做的" + if (model.items.size > 1) " ${model.items.size}" else ""
    }
    CardFrame(title, brief, AdeAmber, folded, onFold) {
        when (model) {
            is TodoCardModel.Choices -> {
                val ask = noChoiceLines(model.body.orEmpty())
                if (ask.isNotEmpty()) {
                    Text(buildInlineMarkdown(askOnly(ask)), color = AdeText, fontSize = 13.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
                }
                model.options.forEach { opt ->
                    Surface(
                        color = AdeCard,
                        shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(1.dp, if (opt.recommended) AdeBlue.copy(alpha = 0.7f) else AdeBorder),
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !working) {
                            onSend("选 ${opt.letter}：${opt.title}")
                        }
                    ) {
                        Row(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), verticalAlignment = Alignment.Top) {
                            Box(
                                Modifier.size(20.dp).background(AdeSubtle, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(opt.letter, color = AdeBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(opt.title, color = AdeText, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                                    if (opt.recommended) {
                                        Text(
                                            "推荐",
                                            color = AdeOnBlue,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.background(AdeBlue, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                                if (opt.desc.isNotBlank()) {
                                    Text(opt.desc, color = AdeDim, fontSize = 12.sp, lineHeight = 16.sp)
                                }
                            }
                        }
                    }
                }
            }

            is TodoCardModel.Form -> {
                val draft = remember(model.key) { TodoDrafts.open(model, messages) }
                val items = draft.items
                val picks = draft.picks
                val notes = draft.notes
                val atts = draft.atts
                val expanded = draft.expanded

                // 检测是否只有一组纯按钮且没有输入框（点了直接发，与 Mac 对齐）
                val controlGroups = remember(items, expanded.toList()) {
                    var btnGroups = 0
                    var hasInputs = false
                    items.forEachIndexed { i, it ->
                        val tag = tagOf(it.text)
                        val choice = tag == "单选" || tag == "choice"
                        val qs = if (choice) emptyList() else it.subs.filter { q -> !it.was && replyOpts(q) != null }
                        val prev = if (qs.isEmpty() && !it.was) earlierQs(it.text, messages) else null
                        val o = optsOf(it)
                        when {
                            prev != null -> {
                                if (i in expanded) {
                                    prev.items.forEach { p ->
                                        if (optsOf(p) != null) btnGroups++ else hasInputs = true
                                    }
                                } else {
                                    btnGroups += 2
                                }
                            }
                            qs.isNotEmpty() -> {
                                qs.forEach { q -> if (optsOf(q) != null) btnGroups++ else hasInputs = true }
                            }
                            o == null && !it.was && isNotice(it.text) -> Unit
                            o != null -> btnGroups++
                            else -> hasInputs = true
                        }
                    }
                    btnGroups == 1 && !hasInputs
                }

                @Composable
                fun OptionControls(controlKey: String, opts: List<TodoOption>?, itemText: String) {
                    val selectedVal = picks[controlKey]
                    if (opts != null) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            opts.forEach { opt ->
                                val on = selectedVal == opt.value
                                Surface(
                                    color = if (on) AdeBlue else AdeSubtle,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, if (on) AdeBlue else AdeBorder),
                                    modifier = Modifier.clickable(enabled = !working) {
                                        if (on) {
                                            picks.remove(controlKey)
                                        } else {
                                            picks[controlKey] = opt.value
                                            if (controlGroups && !needNote(opt.value)) {
                                                val reply = buildTodoReply(items, picks, notes, messages)
                                                if (reply.isNotBlank()) { draft.sent = true; onSend(expandAll(reply, atts, keepMissing = false)) }
                                            }
                                        }
                                    }
                                ) {
                                    Text(
                                        if (isFill(opt.value) && !opt.label.endsWith("…")) opt.label + "…" else opt.label,
                                        color = if (on) AdeBg else AdeText,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (opts == null || needNote(selectedVal)) {
                        OutlinedTextField(
                            value = notes[controlKey].orEmpty(),
                            onValueChange = { notes[controlKey] = it },
                            placeholder = { Text(notePlaceholder(itemText, selectedVal), fontSize = 12.5.sp, color = AdeDim) },
                            trailingIcon = { PickImage(onAttach) { k, p -> notes[controlKey] = addTag(atts, k, p, notes[controlKey].orEmpty()) } },
                            maxLines = 6,
                            shape = RoundedCornerShape(10.dp),
                            textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, color = AdeText),
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                        )
                    }
                }

                items.forEachIndexed { i, it ->
                    val tag = tagOf(it.text)
                    val choice = tag == "单选" || tag == "choice"
                    val qs = if (choice) emptyList() else it.subs.filter { q -> !it.was && replyOpts(q) != null }
                    val prev = if (qs.isEmpty() && !it.was) earlierQs(it.text, messages) else null
                    val isExpanded = prev != null && i in expanded
                    val opts = optsOf(it)

                    key(draft.uids[i]) { Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(AdeCard)
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(verticalAlignment = Alignment.Top) {
                            if (items.size > 1 || it.was) Box(
                                Modifier.padding(top = 1.dp).size(18.dp).background(AdeSubtle, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(if (it.was) "·" else it.number.toString(), color = AdeAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            if (items.size > 1 || it.was) Spacer(Modifier.width(8.dp))
                            Text(
                                buildInlineMarkdown(if (opts != null) askOnly(it.text) else untag(it.text)),
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp,
                                color = AdeText,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (it.was) Text("上一版问的，你答了还没发", color = AdeDim, fontSize = 12.sp, modifier = Modifier.padding(start = 28.dp))
                        when {
                            prev != null && !isExpanded -> {
                                OutlinedButton(
                                    onClick = { expanded.add(i) },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) { Text("展开这 ${prev.items.size} 个问题", fontSize = 12.sp) }
                            }
                            prev != null && isExpanded -> {
                                prev.items.forEachIndexed { j, sub ->
                                    Column(Modifier.padding(start = 16.dp, top = 6.dp)) {
                                        Text("${sub.number}. ${sub.text}", fontSize = 13.sp, color = AdeText)
                                        OptionControls("$i:$j", optsOf(sub), sub.text)
                                    }
                                }
                            }
                            qs.isNotEmpty() -> {
                                it.subs.forEachIndexed { j, q ->
                                    Column(Modifier.padding(start = 16.dp, top = 4.dp)) {
                                        Text(q, fontSize = 13.sp, color = AdeDim)
                                        if (replyOpts(q) != null) {
                                            OptionControls("$i-$j", optsOf(q), q)
                                        }
                                    }
                                }
                            }
                            opts == null && !it.was && isNotice(it.text) -> Unit
                            else -> OptionControls("$i", opts, it.text)
                        }
                    } }
                }

                val selectedCount = (picks.filter { (k, v) -> !needNote(v) || !notes[k].isNullOrBlank() }.keys + notes.filterValues { it.isNotBlank() }.keys).distinct().size
                if (!controlGroups) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (selectedCount > 0) "选了 $selectedCount 项" else "点选后发送，也可以直接在下面写",
                            color = AdeDim,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val reply = buildTodoReply(items, picks, notes, messages)
                                if (reply.isNotBlank()) { draft.sent = true; onSend(expandAll(reply, atts, keepMissing = false)) }
                            },
                            enabled = !working && selectedCount > 0,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) { Text("发送", fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

/** 命令原文：平时一行，点一下看全 */
@Composable
internal fun CommandText(cmd: String, onCopy: (() -> Unit)? = null) {
    if (cmd.isBlank()) return
    var all by remember(cmd) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$ $cmd", fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp, color = AdeDim.copy(alpha = 0.8f),
            maxLines = if (all) 14 else 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).clickable { all = !all }.padding(start = 12.dp, bottom = 2.dp)
        )
        if (onCopy != null) CopyIcon("复制命令", onCopy)
    }
}

/** 小复制图标：看着小，手指点的范围有 36dp */
@Composable
internal fun CopyIcon(label: String, onClick: () -> Unit) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_copy), label, Modifier.size(15.dp), tint = AdeDim)
    }
}

/** 对话里：说完一段话以后做的步骤收成一行，点开看每一步和原命令 */
@Composable
internal fun RanSteps(ran: List<LiveStep>, onEdit: (String, List<String>) -> Unit, onCopy: (LiveStep, Boolean) -> Unit) {
    if (ran.isEmpty()) return
    val edits = remember(ran) { editsOf(ran) }
    var open by remember(ran.first().at) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        var allFiles by remember(ran.first().at) { mutableStateOf(false) }
        (if (allFiles) edits else edits.take(6)).forEach { (e, ids) ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp)).background(AdeCard).clickable { onEdit(e.path, ids) }.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(e.path.substringAfterLast('/'), Modifier.weight(1f, fill = false), fontSize = 12.5.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (e.add > 0) Text("+${e.add}", fontSize = 12.sp, color = AdeGreen)
                if (e.del > 0) Text("−${e.del}", fontSize = 12.sp, color = AdeRed)
            }
        }
        if (!allFiles && edits.size > 6) Text("还有 ${edits.size - 6} 个文件 ↓", Modifier.clickable { allFiles = true }.padding(vertical = 5.dp), fontSize = 12.sp, color = AdeBlue)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { open = !open }.padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(ranSummary(ran), Modifier.weight(1f, fill = false), fontSize = 12.5.sp, color = AdeDim, maxLines = if (open) 3 else 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${ran.size} 步${ran.count { it.failed }.let { n -> if (n > 0) "（$n 步没成）" else "" }} ${if (open) "↑" else "↓"}",
                fontSize = 11.5.sp, color = AdeDim.copy(alpha = 0.7f), maxLines = 1
            )
        }
        if (!open) failReason(ran)?.let { Text("没成的原因：$it", fontSize = 11.5.sp, color = AdeRed.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        if (open) { ran.forEach { step ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(step.text, Modifier.weight(1f), fontSize = 12.sp, color = if (step.failed) AdeRed else AdeText.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (step.done > 0L) Text(formatDuration(maxOf(0L, (step.done - step.at) / 1000L)), Modifier.padding(start = 8.dp), fontSize = 11.sp, color = AdeDim)
                if (step.cmd.isBlank() && step.text.startsWith("运行 ")) CopyIcon("复制命令") { onCopy(step, false) }
            }
            CommandText(step.cmd) { onCopy(step, false) }
            if (step.out.isNotBlank()) Row(Modifier.fillMaxWidth()) {
                Text(step.out, Modifier.weight(1f).padding(start = 12.dp, bottom = 4.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp, color = AdeRed.copy(alpha = 0.85f), maxLines = 8, overflow = TextOverflow.Ellipsis)
                CopyIcon("复制报错") { onCopy(step, true) }
            }
        }
            // 步骤多时不用翻回去收
            Text("收起 ↑", Modifier.align(Alignment.End).clip(RoundedCornerShape(6.dp)).clickable { open = false }.padding(horizontal = 10.dp, vertical = 8.dp), fontSize = 12.sp, color = AdeBlue)
        }
    }
}

/** 没成的几步为什么：被拦下的先说；「Exit code 1」这种只有编号的往下找一行 */
internal fun failReason(ran: List<LiveStep>): String? =
    ran.filter { it.failed }.mapNotNull { st -> st.out.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() && !EXIT_CODE.matches(it) } }
        .let { whys -> whys.firstOrNull { "拦下" in it || "没有执行" in it } ?: whys.firstOrNull() }

private val EXIT_CODE = Regex("Exit code \\d+")

/** 这几步做了什么：电脑写好的一句总结；还没写好（或电脑上的 ADE 旧）就列每步的说明 */
internal fun ranSummary(ran: List<LiveStep>): String =
    ran.map { it.sum }.filter { it.isNotBlank() }.joinToString("；")
        .ifEmpty { ran.map { it.text.removePrefix("运行 ") }.distinct().take(6).joinToString("、") }

/** 一段回复里改过的文件：同一个文件改几次的合成一条，带上是哪几步 */
internal fun editsOf(ran: List<LiveStep>): List<Pair<Edited, List<String>>> =
    ran.flatMap { st -> st.files.map { it to st.id } }.groupBy { it.first.path }.map { (p, l) ->
        Edited(p, l.sumOf { it.first.add }, l.sumOf { it.first.del }) to l.map { it.second }.distinct()
    }

/** 正在做的那步本身就在跑的命令，不再当「后台」列一遍 */
internal const val UNANSWERED = "你最后这句它还没回就停了，发「继续」让它接着"

/** 最后一条是你说的、过了 20 秒还没有任何回应 */
internal fun unanswered(messages: List<Line>, now: Long): Boolean =
    messages.lastOrNull()?.let { (it.role == "user" && !it.text.trimStart().startsWith("（ADE") || it.from.isNotEmpty() && it.from != "ade") && it.at > 0 && now - it.at > 20_000 } == true

internal fun otherJobs(jobs: List<JobCmd>, running: List<LiveStep>): List<JobCmd> {
    val flat = { t: String -> t.removePrefix("运行 ").replace(Regex("\\s+"), "").take(50) }
    val doing = running.map { flat(it.cmd.ifBlank { it.text }) }.toSet()
    return jobs.filter { flat(it.cmd) !in doing }
}

/** 一个文件改了哪几行：不折行，左右滑着看 */
@Composable
internal fun DiffPanel(s: MobileState) {
    Text(s.diffPath, fontSize = 12.sp, color = AdeDim)
    val r = s.diff ?: run { Text("在读改动…", fontSize = 13.sp, color = AdeDim); return }
    val files = r.optJSONArray("files")?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty().filter { it.optString("path") == s.diffPath }
    val hunks = files.flatMap { f -> f.getJSONArray("hunks").let { a -> List(a.length()) { a.getJSONObject(it) } } }
    if (hunks.isEmpty()) {
        Text(r.optString("err").ifBlank { if (files.any { it.optString("kind") == "deleted" }) "这个文件被删掉了" else "记录和 git 里都没找到具体改了哪几行" }, fontSize = 13.sp, color = AdeDim)
        return
    }
    files.map { it.optString("from") }.firstOrNull { it.isNotEmpty() }?.let { Text("改动来自 $it", fontSize = 12.sp, color = AdeDim) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AdeCodeBg).horizontalScroll(rememberScrollState()).padding(vertical = 6.dp).width(IntrinsicSize.Max)) {
        hunks.forEachIndexed { i, h ->
            if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp), color = AdeBorder)
            var a = if (h.isNull("old")) null else h.optInt("old")
            var b = if (h.isNull("new")) null else h.optInt("new")
            val lines = h.getJSONArray("lines")
            for (k in 0 until lines.length()) {
                val l = lines.getString(k); val c = l.firstOrNull() ?: ' '
                val n = if (c == '-') a else b
                if (c != '+') a = a?.plus(1)
                if (c != '-') b = b?.plus(1)
                val tone = when (c) { '+' -> AdeGreen; '-' -> AdeRed; else -> null }
                Row(Modifier.fillMaxWidth().background(tone?.copy(alpha = 0.14f) ?: Color.Transparent).padding(end = 12.dp)) {
                    Text(n?.toString().orEmpty(), Modifier.width(38.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 17.sp, color = AdeDim.copy(alpha = 0.6f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
                    Text(if (c == '-') "−" else c.toString(), Modifier.width(18.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 17.sp, color = tone ?: AdeDim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text(l.drop(1), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 17.sp, color = AdeText, softWrap = false, maxLines = 1)
                }
            }
        }
    }
    if (r.optBoolean("cut")) Text("改动太长，后面的到电脑上看", fontSize = 12.sp, color = AdeDim)
}
