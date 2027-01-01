package dev.yoloade.mobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb

/** 系统控件（按钮、开关、弹窗）也用当前外观的颜色 */
private fun palette(l: Look) = (if (l.dark) darkColorScheme() else lightColorScheme()).copy(
    primary = l.blue, onPrimary = l.onBlue, background = l.bg, onBackground = l.text,
    surface = l.card, surfaceVariant = l.subtle, surfaceContainerLowest = l.bg, surfaceContainerLow = l.card, surfaceContainer = l.card,
    surfaceContainerHigh = l.subtle, surfaceContainerHighest = l.subtle,
    primaryContainer = l.wash, onPrimaryContainer = l.text, secondaryContainer = l.wash, onSecondaryContainer = l.blue,
    onSurface = l.text, onSurfaceVariant = l.dim, outline = l.weak, outlineVariant = l.border, error = l.red, onError = l.onBlue,
    inverseSurface = l.text, inverseOnSurface = l.bg, inversePrimary = l.wash
)

class MainActivity : ComponentActivity() {
    private val state by viewModels<MobileState>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Looks.load(this)
        setContent {
            // 换外观时状态栏的字、窗口底色一起换
            val sys = androidx.compose.foundation.isSystemInDarkTheme()
            LaunchedEffect(sys) { Looks.systemDark = sys }
            val look = Looks.now
            LaunchedEffect(look) {
                val bar = if (look.dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(bar, bar)
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(look.bg.toArgb()))
            }
            // 整体字号小一号（跟着系统字号设置走，再乘 0.92）
            val d = androidx.compose.ui.platform.LocalDensity.current
            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, d.fontScale * 0.92f)) {
            MaterialTheme(colorScheme = palette(look)) {
                Ade(state)
            }
            }
        }
        openFromNotification(intent)
        // 后台提醒要通知权限（Android 13 起要问）；没给就只是不弹，App 照常用
        if (android.os.Build.VERSION.SDK_INT >= 33 && NotifyService.enabled(this) &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        openFromNotification(intent)
    }

    // 点了通知：打开那个任务
    private fun openFromNotification(intent: android.content.Intent?) {
        val id = intent?.getStringExtra("task").orEmpty()
        if (id.isNotEmpty()) { state.openTask(id); intent?.removeExtra("task") }
    }

    // 回到前台：App 自己连着，后台提醒停掉；离开前台：后台提醒接手
    override fun onStart() {
        super.onStart()
        NotifyService.stop(this)
    }

    override fun onStop() {
        super.onStop()
        if (state.signedIn && !isChangingConfigurations) NotifyService.start(this, state.device)
    }
}

@Composable
private fun Ade(s: MobileState) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(s.signedIn, s.taskId, s.streamKey) {
        if (s.signedIn) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { s.stream() }
    }
    val toast = remember { SnackbarHostState() }
    LaunchedEffect(s.notice) {
        if (s.notice.isNotBlank()) {
            toast.showSnackbar(s.notice)
            s.notice = ""
        }
    }
    BackHandler(s.panel != null || (s.signedIn && (s.settings || s.taskId.isNotEmpty()))) {
        when {
            s.panel != null -> s.panel = null
            s.taskId.isNotEmpty() -> s.openTask("")
            else -> s.settings = false
        }
    }
    // 不要底部的「会话 / 设置」两个 tab：设置在首页左上角
    // 键盘：内容区用 safeDrawing 的边距（底部取导航栏、键盘里大的那个），输入框贴着键盘，最后一条消息不会被挡；不再另外 imePadding（会叠两次）
    Scaffold(snackbarHost = {
        // 提示条：一张小卡片，前面一个图标（出错的标红），跟电脑上的一样
        SnackbarHost(toast) { data ->
            val msg = data.visuals.message
            val bad = Regex("失败|出错|不行|没改成|断了|错误|连不上|没找到|没连").containsMatchIn(msg)
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(AdeSubtle).border(1.dp, AdeBorder, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(20.dp).background((if (bad) AdeRed else AdeGreen).copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                    Text(if (bad) "!" else "✓", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (bad) AdeRed else AdeGreen)
                }
                Text(msg, Modifier.padding(start = 10.dp).weight(1f), fontSize = 13.5.sp, color = AdeText, lineHeight = 19.sp)
                data.visuals.actionLabel?.let { l -> Text(l, Modifier.padding(start = 10.dp).clickable { data.performAction() }, fontSize = 13.sp, color = AdeBlue, fontWeight = FontWeight.Medium) }
            }
        }
    }, contentWindowInsets = WindowInsets.safeDrawing) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (s.working) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (s.error.isNotEmpty() && s.panel == null) Warning(s.error)
            if (s.selected == null) UpdateBanner(s.update) { s.installUpdate() }
            when {
                s.restoring -> CircularProgressIndicator(Modifier.padding(24.dp))
                !s.signedIn -> Login(s)
                s.selected != null -> Conversation(s, s.selected!!)
                s.settings -> Settings(s)
                else -> Sessions(s)
            }
        }
    }
    s.panel?.let { panel -> key(panel) { PanelContent(s, panel) } }
}

@Composable
private fun Warning(message: String) {
    Text(
        message,
        color = AdeAmber,
        fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().background(AdeWarnBg).padding(14.dp, 10.dp)
    )
}

@Composable
private fun Login(s: MobileState) {
    var email by remember { mutableStateOf("") }
    var credential by remember { mutableStateOf("") }
    var code by remember { mutableStateOf(true) }
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(s.resendAt, email) {
        do {
            seconds = resendSeconds(s.sentTo, email, s.resendAt, SystemClock.elapsedRealtime())
            if (seconds > 0) delay(1000)
        } while (seconds > 0)
    }
    val scanPrompt = stringResource(R.string.scan_prompt)
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(s::scan)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp, 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ade), null, Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)))
            Text(stringResource(R.string.app_name), Modifier.padding(start = 12.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(34.dp))
        Text(stringResource(R.string.login_title), fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.login_intro),
            color = AdeDim,
            lineHeight = 23.sp,
            modifier = Modifier.padding(top = 10.dp, bottom = 22.dp)
        )
        Button(
            {
                scanner.launch(
                    ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt(scanPrompt).setBeepEnabled(false).setOrientationLocked(false)
                )
            },
            Modifier.fillMaxWidth().height(52.dp),
            enabled = !s.working,
            shape = AdeShape
        ) {
            Text(stringResource(R.string.scan_login), fontSize = 16.sp)
        }
        Row(Modifier.padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f))
            Text(stringResource(R.string.email_alternative), Modifier.padding(horizontal = 14.dp), color = AdeDim, fontSize = 13.sp)
            HorizontalDivider(Modifier.weight(1f))
        }
        OutlinedTextField(
            email, { email = it }, Modifier.fillMaxWidth(), singleLine = true, enabled = !s.working,
            label = { Text(stringResource(R.string.email)) }, shape = AdeShape,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email)
        )
        Spacer(Modifier.height(10.dp))
        if (code) {
            OutlinedTextField(
                credential, { credential = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.code)) }, shape = AdeShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                trailingIcon = {
                    TextButton({ s.login("mail", email, "") }, enabled = !s.working && seconds == 0 && email.isNotBlank()) {
                        Text(
                            when {
                                s.requestingCode -> stringResource(R.string.requesting_code)
                                seconds > 0 -> stringResource(R.string.resend_after, seconds)
                                else -> stringResource(R.string.request_code)
                            }
                        )
                    }
                }
            )
            Text(stringResource(R.string.code_signup), Modifier.padding(top = 8.dp), color = AdeDim, fontSize = 13.sp)
        } else {
            OutlinedTextField(
                credential, { credential = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.password)) }, shape = AdeShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation()
            )
        }
        Spacer(Modifier.height(18.dp))
        OutlinedButton(
            { s.login(if (code) "code" else "login", email, credential) },
            Modifier.fillMaxWidth().height(52.dp),
            enabled = !s.working && email.isNotBlank() && (if (code) credential.length == 6 else credential.isNotBlank()),
            shape = AdeShape
        ) {
            Text(if (s.working && !s.requestingCode) stringResource(R.string.please_wait) else stringResource(R.string.login), fontSize = 16.sp)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ code = !code; credential = ""; s.error = "" }, enabled = !s.working) {
                Text(if (code) stringResource(R.string.password_login) else stringResource(R.string.code_login))
            }
            TextButton({ s.panel = Panel.Help }) { Text(stringResource(R.string.help)) }
        }
    }
}

private fun projectAvatarColor(name: String): Color {
    val hue = name.fold(7) { h, c -> (h * 31 + c.code) % 360 }.let { if (it < 0) it + 360 else it }.toFloat()
    return Color.hsv(hue, 0.42f, 0.36f)
}

@Composable
private fun StatusPill(text: String, color: Color, filled: Boolean = false) {
    Surface(
        color = if (filled) color.copy(alpha = 0.2f) else AdeSubtle,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, color.copy(alpha = if (filled) 0.65f else 0.35f))
    ) {
        Row(
            Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(Modifier.size(6.dp).background(color, CircleShape))
            Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun ProjectHeader(
    project: Project,
    summary: ProjectSummary,
    rows: List<Task>,
    onOpenProject: () -> Unit,
    onOpenTasks: () -> Unit
) {
    val latestText = if (summary.latestAt > 0L) formatTime(summary.latestAt) else ""
    // 项目和它下面的任务是一张卡：项目在卡的顶上，任务一行行接在下面
    val bottom = if (rows.isEmpty()) 12.dp else 0.dp
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(12.dp, 12.dp, bottom, bottom))
            .background(CardBg)
            .clickable(onClick = onOpenProject)
            .padding(start = 12.dp, end = 4.dp, top = 9.dp, bottom = 7.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // 项目头像 + Mac 同款角标（橙色 ! = 询问/要你处理，蓝色 = 进行中，绿色 = 等你回复）
            Box(Modifier.size(28.dp)) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(projectAvatarColor(project.name)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(projectInitials(project.name), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                if (summary.dot == "attn") {
                    Box(Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).background(CardBg, RoundedCornerShape(4.dp)).padding(1.5.dp)) { NeedsYouIcon(12.dp) }
                } else {
                    val dot = when (summary.dot) { "run" -> AdeBlue; "idle" -> AdeGreen; else -> null }
                    if (dot != null) Box(
                        Modifier.align(Alignment.BottomEnd).size(9.dp).background(dot, CircleShape).border(1.5.dp, CardBg, CircleShape)
                    )
                }
            }
            Column(Modifier.weight(1f).padding(start = 9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (project.pinned != 0L) Text("置顶 ", color = AdeBlue, fontSize = 11.sp)
                    Text(project.name, color = AdeText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // 一行小字：询问 1 · 进行中 1 · 等你回复 2 · 最近 刚刚
                val parts = buildList {
                    if (summary.attentionCount > 0) add("询问 ${summary.attentionCount}" to AdeAmber)
                    if (summary.runningCount > 0) add("进行中 ${summary.runningCount}" to AdeBlue)
                    if (summary.idleCount > 0) add("等你回复 ${summary.idleCount}" to AdeGreen)
                    if (latestText.isNotEmpty()) add("最近 $latestText" to AdeDim)
                }
                if (parts.isNotEmpty()) Row {
                    parts.forEachIndexed { i, (t, c) ->
                        if (i > 0) Text("  ·  ", color = AdeDim, fontSize = 11.sp)
                        Text(t, color = c, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
            TextButton(onClick = onOpenTasks, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text(stringResource(R.string.task_count, rows.size), color = AdeDim, fontSize = 11.5.sp)
            }
        }
    }
}

/** 首页里项目卡的底色（项目头和它的任务同一个颜色，看得出是一组） */
private val CardBg get() = AdeCard

@Composable
private fun Sessions(s: MobileState) {
    val data = s.overview
    val projectsAll = data.sortedProjects(s.tag)
    val q = s.query.trim()
    val nameOf = data.projects.associate { it.id to it.name }
    val groups = data.roots.filter { s.tag.isBlank() || s.tag in it.tags }
        .filter { q.isEmpty() || it.title.contains(q, true) || nameOf[it.project].orEmpty().contains(q, true) }
        .groupBy { it.project }
    val projects = if (q.isEmpty()) projectsAll else projectsAll.filter { it.id in groups }

    // 搜任务不常用：收在右上角的放大镜里，点了才出搜索框
    var searchOpen by remember { mutableStateOf(s.query.isNotEmpty()) }
    // 顶栏：左上角设置；标题 + 连接点；右边三个图标（加项目、筛选、新建）
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ s.settings = true }) { Icon(Icons.Default.Settings, stringResource(R.string.settings), tint = AdeDim) }
        Text(stringResource(R.string.sessions), fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        Box(
            Modifier.padding(start = 8.dp).size(8.dp)
                .background(if (s.online) AdeGreen else AdeAmber, CircleShape)
                .clickable { s.settings = true }
        )
        Spacer(Modifier.weight(1f))
        IconButton({ searchOpen = !searchOpen; if (!searchOpen) s.query = "" }) { Icon(Icons.Default.Search, "搜任务", tint = if (searchOpen || s.query.isNotEmpty()) AdeBlue else AdeDim) }
        IconButton({ s.panel = Panel.NewProject }, enabled = s.online) { Icon(painterResource(R.drawable.ic_folder_add), "加项目", tint = AdeDim) }
        IconButton({ s.panel = Panel.Tags }) { Icon(painterResource(R.drawable.ic_filter), stringResource(R.string.filter), tint = if (s.tag.isEmpty()) AdeDim else AdeBlue) }
        FilledIconButton(
            { s.projectId = s.projectId.ifEmpty { projects.firstOrNull()?.id.orEmpty() }; s.panel = Panel.New },
            enabled = data.projects.isNotEmpty() && s.online,
            modifier = Modifier.size(40.dp)
        ) { Icon(Icons.Default.Add, "新建任务", Modifier.size(22.dp)) }
    }
    // 刚打开、还在连：写在下面那一行原来放电脑名的位置，连上后列表不会跳一下
    val connecting = !s.online && s.error.isEmpty()
    if (!s.online && !connecting) {
        Text(
            stringResource(R.string.disconnected),
            Modifier.padding(horizontal = 16.dp).clickable { s.settings = true },
            fontSize = 12.sp, color = AdeAmber
        )
    }
    if (data.usage.any { it.windows.isNotEmpty() } || s.devices[s.device] != null || connecting) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 现在看的是哪台电脑：一直写着，点了去切换
            (s.devices[s.device] ?: if (connecting) "正在连接…" else null)?.let { name ->
                Row(
                    Modifier.padding(end = 8.dp).height(30.dp).clip(RoundedCornerShape(10.dp)).background(AdeCard).border(1.dp, AdeBorder, RoundedCornerShape(10.dp)).clickable { s.settings = true }.padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(6.dp).background(if (s.online) AdeGreen else AdeAmber, CircleShape))
                    Text(name, Modifier.padding(start = 6.dp).widthIn(max = 140.dp), fontSize = 12.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            UsageHudChip(usage = data.usage, onClick = { s.panel = Panel.Usage })
        }
    }
    // 搜任务：标题或项目名里有这几个字
    // 矮一点的搜索框（默认的输入框有 56dp 高，占地方）
    if (searchOpen || s.query.isNotEmpty()) Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).height(38.dp)
            .background(AdeCard, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Default.Search, null, Modifier.size(17.dp), tint = AdeDim)
        Box(Modifier.weight(1f).padding(start = 8.dp)) {
            if (s.query.isEmpty()) Text("搜任务", fontSize = 13.5.sp, color = AdeDim)
            androidx.compose.foundation.text.BasicTextField(
                s.query, { s.query = it }, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(color = AdeText, fontSize = 13.5.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(AdeBlue),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (s.query.isNotEmpty()) Icon(Icons.Default.Close, "清空", Modifier.size(17.dp).clickable { s.query = "" }, tint = AdeDim)
    }
    if (s.tag.isNotEmpty()) {
        TextButton({ s.tag = "" }, Modifier.padding(start = 12.dp)) {
            Text(stringResource(R.string.active_filter, s.tag))
        }
    }
    if (projects.isEmpty()) {
        val hint = when {
            !s.online && s.error.isEmpty() -> R.string.connecting
            !s.online -> R.string.waiting_connection
            s.tag.isNotEmpty() || s.query.isNotBlank() -> R.string.no_matches
            else -> R.string.no_projects
        }
        Text(stringResource(hint), Modifier.padding(22.dp), color = AdeDim)
    }
    // 滚到哪儿记在 s 里：进任务再退回来还在原来的位置
    val listState = s.homeList
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 28.dp)) {
        projects.forEach { project ->
            val rows = groups[project.id].orEmpty()
            val summary = data.projectSummary(project)
            // 电脑左栏排好的分割线；筛选、搜索的时候不显示
            if (project.divider != null && project.pinned == 0L && q.isEmpty() && s.tag.isEmpty()) item("d:" + project.id) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (project.divider.isNotEmpty()) Text(project.divider, Modifier.padding(end = 10.dp), fontSize = 12.sp, color = AdeDim)
                    HorizontalDivider(Modifier.weight(1f), color = AdeBorder)
                }
            }
            item("p:" + project.id) {
                ProjectHeader(
                    project = project,
                    summary = summary,
                    rows = rows,
                    onOpenProject = { s.openProject(project, rows) },
                    onOpenTasks = { s.projectId = project.id; s.panel = Panel.Tasks }
                )
            }
            val shown = if (q.isNotEmpty() || rows.size <= 3) rows else rows.take(2)
            val more = rows.size - shown.size
            itemsIndexed(shown, key = { _, t -> "t:" + t.id }) { idx, task ->
                TaskRow(s, task, first = false, last = idx == shown.lastIndex && more == 0, inProject = true)
            }
            if (more > 0) item("m:" + project.id) {
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(0.dp, 0.dp, 12.dp, 12.dp))
                        .background(CardBg)
                        .clickable { s.projectId = project.id; s.panel = Panel.Tasks }
                        .padding(start = 32.dp, end = 14.dp, top = 8.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("还有 $more 个任务", color = AdeBlue, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text("›", color = AdeBlue, fontSize = 14.sp)
                }
            }
        }
    }
    JumpButton(visible = listState.firstVisibleItemIndex > 1, label = "回到顶部", up = true) { scope.launch { listState.animateScrollToItem(0) } }
    }
}

private fun statusColor(st: String): Color = when (st) {
    "attn", "asking" -> AdeAmber
    "busy", "bgrun", "wait" -> AdeBlue
    "idle", "handed" -> AdeGreen
    else -> AdeDim
}

@Composable
private fun TaskRow(s: MobileState, task: Task, first: Boolean = true, last: Boolean = true, inProject: Boolean = false) {
    val shown = s.overview.shownStatus(task)
    val pending = s.overview.pending(task)
    val draft = s.drafts[task.id].orEmpty()
    val latest = s.overview.latestAt(task)
    val top = if (first) 12.dp else 0.dp
    val bottom = if (last) 12.dp else 0.dp
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(top, top, bottom, bottom))
            .background(if (inProject) CardBg else AdeCard)
            .clickable { s.openTask(task.id) }
            .padding(start = if (inProject) 21.dp else 15.dp, end = 14.dp)
    ) {
        if (!first) HorizontalDivider(color = AdeSubtle.copy(alpha = 0.6f))
        Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .padding(end = 8.dp)
                    .size(7.dp)
                    .background(statusColor(shown), CircleShape)
            )
            Text(
                task.title,
                Modifier.weight(1f),
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
                color = AdeText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                if (s.taskId == task.id) stringResource(R.string.current_task) else formatTime(latest),
                Modifier.padding(start = 8.dp),
                color = AdeDim,
                fontSize = 11.sp
            )
        }
        val color = statusColor(shown)
        val statusText = when {
            pending.isNotBlank() -> pending
            draft.isNotBlank() -> stringResource(R.string.draft, draft)
            task.doing.isNotBlank() && shown != "ended" -> task.doing
            else -> "${task.note.ifBlank { statusLabel(shown) }}  ·  ${taskSpecLabel(task, s.overview.models)}"
        }
        Row(Modifier.padding(start = 15.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            if (pending.isNotBlank()) NeedsYouIcon(12.dp)
            val now = statusText === task.doing
            Text(statusText, color = if (now) AdeText.copy(alpha = 0.78f) else color, fontSize = if (now) 12.5.sp else 11.5.sp, lineHeight = 17.sp, maxLines = if (now) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        val children = s.overview.children(task.id)
        if (task.tags.isNotEmpty() || children.isNotEmpty() || task.jobs > 0 || task.pinned != 0L || task.subs.isNotEmpty()) {
            Row(
                Modifier.padding(start = 15.dp, top = 4.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (task.pinned != 0L) {
                    Text("置顶", Modifier.background(AdeBlue.copy(alpha = 0.16f), RoundedCornerShape(6.dp)).padding(7.dp, 3.dp), fontSize = 11.5.sp, color = AdeBlue)
                }
                task.tags.forEach {
                    Text(
                        it,
                        Modifier.background(AdeSubtle, RoundedCornerShape(6.dp)).padding(7.dp, 3.dp),
                        fontSize = 11.5.sp,
                        color = AdeDim
                    )
                }
                if (task.jobs > 0) {
                    Text(
                        "后台 ${task.jobs} 条命令",
                        Modifier.background(AdeBlue.copy(alpha = 0.16f), RoundedCornerShape(6.dp)).padding(7.dp, 3.dp),
                        fontSize = 11.5.sp,
                        color = AdeBlue
                    )
                }
                if (task.subs.isNotEmpty()) {
                    val run = task.subs.count { it.running }
                    Text(
                        if (run > 0) "子代理 $run 在跑" else "子代理 ${task.subs.size} 做完了",
                        Modifier.clip(RoundedCornerShape(6.dp)).background(AdeBlue.copy(alpha = 0.14f)).clickable { s.openSubs(task) }.padding(7.dp, 3.dp),
                        fontSize = 11.sp, color = if (run > 0) AdeBlue else AdeDim
                    )
                }
                if (children.isNotEmpty()) {
                    val busyKids = children.count { s.overview.working(it) }
                    val kidLabel = if (busyKids > 0) "子任务 ${children.size} · $busyKids 在干活" else "子任务 ${children.size}"
                    Text(kidLabel, fontSize = 11.5.sp, color = if (busyKids > 0) AdeBlue else AdeDim)
                }
            }
        }
        Spacer(Modifier.height(9.dp))
    }
}

@Composable
private fun ColumnScope.Conversation(s: MobileState, task: Task) {
    val parent = s.parent ?: return
    val roles = s.overview.children(parent.id)
    val detail = s.detail
    val context = LocalContext.current
    val copyText: (String) -> Unit = { content ->
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("YOLO ADE", content))
        s.notice = context.getString(R.string.copied)
    }

    val shown = s.overview.shownStatus(task)
    // 顶栏一直在（收起来以后不知道在哪个任务、怎么返回）：做成一行，紧凑
    ConversationHeader(s = s, task = task, parent = parent, shownStatus = shown)
    if (!s.focusMode) SubTaskTabs(s = s, parent = parent, roles = roles, current = task)
    // 接待：看的是别人的消息和怎么回的，不是跟 agent 的对话
    if (task.role == RECEPTION_ROLE) { Reception(s, task); return }

    val real = detail?.messages.orEmpty()
    // 刚发的那句：电脑那边回显之前先摆上（回显了就用电脑的）
    val out = s.outbox?.takeIf { it.first == task.id }
    val echoed = out != null && (real.takeLast(6).any { it.role == "user" && it.text.contains(out.second.take(40)) } || detail?.queued.orEmpty().any { it.text.contains(out.second.take(40)) })
    LaunchedEffect(echoed) { if (echoed) s.outbox = null }
    val sentAt = remember(out) { System.currentTimeMillis() }
    val messages = remember(real, out, echoed) { if (out != null && !echoed) real + Line("user", out.second, sentAt) else real }
    val displayMessages = remember(messages) { groupMessages(messages) }
    val shownPics = remember(displayMessages) { displayMessages.flatMap { if (it.role == "image" || it.role == "user-image") it.parts else if (it.role == "user") attachedImages(it.text) else emptyList() }.toSet() }
    val todoCard = remember(task.id, task.status, task.parent, messages, s.hiddenTodos.toList(), s.sendingTask) {
        extractTodoCard(task, messages, s.hiddenTodos, s.sendingTask == task.id)
            ?: TodoDrafts.stay(task, messages, s.hiddenTodos, s.sendingTask == task.id)
    }
    val hasActiveMenuCard = detail?.asking != null || detail?.termMenu != null
    val showTodoCard = todoCard != null && !hasActiveMenuCard
    val lastAssistantId = remember(displayMessages) {
        displayMessages.lastOrNull { it.role == "assistant" }?.id
    }
    // 那一节后面又接了别的话：原文不收，免得把后面的话一起藏掉
    val askIsLast = remember(messages, todoCard) { messages.lastOrNull { it.role == "assistant" }?.let { todoKey(task, it) } == todoCard?.key }

    val scroll = key(task.id) { rememberLazyListState() }
    FollowLatest(scroll, displayMessages.lastOrNull()?.let { listOf(it.id, it.text.length, it.raws.sumOf(String::length), it.ran.size) })
    // 自己刚发了一句：回到最下面看它
    LaunchedEffect(out) { if (out != null) scroll.scrollToItem(0) }

    val convScope = rememberCoroutineScope()
    Box(Modifier.weight(1f)) {
    SelectionContainer(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = scroll,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            if (displayMessages.isEmpty()) {
                item("empty") {
                    if (detail == null) {
                        // 第一次打开、还没拿到：几条浅色占位条，不弹字
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf(0.9f, 0.7f, 0.82f, 0.5f).forEach { w -> Box(Modifier.fillMaxWidth(w).height(14.dp).clip(RoundedCornerShape(7.dp)).background(AdeSubtle)) }
                        }
                    } else Text(stringResource(R.string.no_messages), color = AdeDim)
                }
            }
            // 列表是倒着排的：最后发的在最下面
            itemsIndexed(detail?.queued.orEmpty().asReversed(), key = { i, _ -> "queued$i" }) { _, q ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("排队中，做完手上这一步就会收到", fontSize = 12.sp, color = AdeDim)
                        IconButton(onClick = { s.recall(task.id, q) }, enabled = !s.working && s.online, modifier = Modifier.size(36.dp)) {
                            Icon(painterResource(R.drawable.ic_recall), "撤回，放回输入框", Modifier.size(16.dp), tint = AdeBlue)
                        }
                    }
                    Text(
                        q.text, fontSize = 14.sp, color = AdeDim, maxLines = 4, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(AdeSubtle).padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
            detail?.stuck?.let { st ->
                item("stuck") {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
                        Text(
                            if (st.hung && st.why.isNotBlank()) st.why else "还没送到：它的终端起来又关了${if (st.why.isNotBlank()) "（${st.why.take(60)}）" else ""}，电脑在重试",
                            fontSize = 12.sp, color = AdeRed
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(st.text.take(120), fontSize = 13.sp, color = AdeDim, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            OutlinedButton(onClick = { s.takeBack(task.id) }) { Text("取回", fontSize = 12.sp) }
                        }
                    }
                }
            }
            val reversed = displayMessages.asReversed()
            val imageLoader: ImageLoader = { path, size -> s.loadImage(path, size) }
            val posterLoader: PosterLoader = { path -> s.loadPoster(path) }
            LocalFiles.open = { path -> s.openFile(path) }
            RunCmd.run = { cmd -> s.runAsk = task.id to cmd }
            val adeHost = AdeHost(task.id, { b, t, ok -> s.sendAde(task.id, b.key, t, ok) }, { s.putInDraft(task.id, it) }, copyText, imageLoader, s.working || !s.online)
            itemsIndexed(reversed, key = { _, m -> m.id }) { _, msg ->
                Column {
                MessageBubble(
                    msg = msg,
                    task = task,
                    // 卡片收着的时候，原文照样在对话里看得到
                    foldTodo = showTodoCard && askIsLast && todoCard?.key !in s.foldedCards && msg.id == lastAssistantId,
                    onCopy = copyText,
                    onOpenShortId = { shortId ->
                        s.overview.tasks.find { it.id.startsWith(shortId) }?.let { s.openTask(it.id) }
                    },
                    loadImage = imageLoader,
                    loadPoster = posterLoader,
                    shown = shownPics,
                    ade = adeHost
                )
                RanSteps(msg.ran, s::openDiff) { step, out -> s.copyStep(step, out, copyText) }
                }
            }
            if (detail?.more == true) {
                item("more-up") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        OutlinedButton(
                            onClick = { s.loadMoreMessages(task.id) },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, AdeBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("更早还有对话 · 往前看", fontSize = 12.5.sp, color = AdeBlue)
                        }
                    }
                }
            }
        }
    }
    JumpButton(visible = awayFromLatest(scroll), label = "回到最新", up = false) { convScope.launch { scroll.animateScrollToItem(0) } }
    }

    if (s.sendingTask == task.id) {
        Text(stringResource(R.string.sending), color = AdeBlue, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp))
    }

    // 眼下在做什么：平时一行，点开看每一步；打断只在输入框右边那一个
    if (detail?.asking == null) {
        LiveActivityBar(
            task = task,
            detail = detail,
            children = roles,
            expanded = task.id in s.feedExpanded,
            tap = s.tap,
            onStopJob = { s.stopJob(task.id, it.pid) },
            onToggleExpand = { s.toggleFeedExpanded(task.id) }
        )
    }

    // 点了命令后面的「!」：问一句再跑，免得手滑
    s.picture?.let { p -> ImageViewer(p, { path, size -> s.loadImage(path, size) }) { s.picture = null } }
    s.video?.let { (tid, p) ->
        val dir = java.io.File(LocalContext.current.cacheDir, "media")
        VideoViewer(p, dir, { s.mediaPart(tid, p, it) }, s::openOutside) { s.video = null }
    }
    s.runAsk?.let { (tid, cmd) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { s.runAsk = null },
            title = { Text("在电脑上跑这条命令？", fontSize = 16.sp) },
            text = { Text(cmd, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 13.sp) },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { s.runAsk = null; s.sendFixed(tid, "!$cmd") }) { Text("跑") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { s.runAsk = null }) { Text("取消") } }
        )
    }

    // 要你处理横条（与下方交互卡去重，参考 Mac attnBanner）
    val cardedTargetId = detail?.asking?.targetId ?: detail?.termMenu?.targetId
    val approvals = detail?.approvals.orEmpty().filter { it.id !in s.approved }
    AttentionBanner(
        task = task,
        items = s.overview.attentionItems(task),
        cardedTargetId = cardedTargetId,
        hasTodoCard = showTodoCard,
        onJumpToRole = s::openTask,
        answered = s.sendingTask == task.id || displayMessages.lastOrNull()?.role == "user",
        justPicked = s.justPicked(),
        hasSecretCard = detail?.secrets.orEmpty().isNotEmpty(),
        hasApproval = approvals.isNotEmpty() || s.approved.values.any { System.currentTimeMillis() - it < 8000 }
    )
    ApprovalCards(s, task, approvals)

    // 要输密码的命令
    detail?.secrets.orEmpty().forEach { j ->
        key(j.id) {
            val group = Tap.CARD + "secret" + j.id
            SecretCard(j, s.working || !s.online, s.tap, group, group in s.foldedCards, { s.foldCard(group) }) { text ->
                s.act(group + if (text == null) "/no" else "/go") { s.answerSecret(task.id, j.id, text) }
            }
        }
    }

    // 提问卡 / 终端确认菜单卡（对齐 Mac menucard）
    when {
        detail?.asking != null -> AskingCard(
            asking = detail.asking,
            working = s.working,
            tap = s.tap,
            group = Tap.CARD + detail.asking.tool,
            folded = detail.asking.tool in s.foldedCards,
            onFold = { s.foldCard(detail.asking.tool) },
            onAttach = { uri, put -> s.attachMedia(task.id, uri, put) },
            onSubmit = { answers -> s.act(Tap.CARD + detail.asking.tool + "/submit") { s.answerQuestion(detail.asking.targetId, detail.asking.tool, answers) } }
        )
        detail?.termMenu != null -> TermMenuCard(
            menu = detail.termMenu,
            working = s.working,
            tap = s.tap,
            group = menuGroup(detail.termMenu),
            folded = menuGroup(detail.termMenu) in s.foldedCards,
            onFold = { s.foldCard(menuGroup(detail.termMenu)) },
            onChoose = { key -> s.act(menuGroup(detail.termMenu) + "/" + key) { s.chooseMenu(detail.termMenu.targetId, key, detail.termMenu.question) } },
            onTermKey = { keyName -> s.act(menuGroup(detail.termMenu) + "/" + keyName) { s.sendTermKey(detail.termMenu.targetId, keyName) } }
        )
        detail?.menu == true -> Warning(stringResource(R.string.confirm_on_desktop))
    }

    // 「要你做的」/「要你选」交互卡（对齐 Mac todocard）
    if (showTodoCard) {
        TodoCard(
            model = todoCard!!,
            messages = messages,
            working = s.working,
            onSend = { reply -> s.sendFixed(task.id, reply) },
            onAttach = { uri, put -> s.attachMedia(task.id, uri, put) },
            folded = todoCard.key in s.foldedCards,
            onFold = { s.foldCard(todoCard.key) }
        )
    }

    val draft = s.drafts[task.id].orEmpty()
    detail?.swap?.let { (from, to, auto) ->
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${prettyModel(from)} 的安全检查拦了一下，已自动换成 ${prettyModel(to)}${if (auto) "，这轮结束后自动换回" else ""}", Modifier.weight(1f), fontSize = 12.5.sp, lineHeight = 17.sp, color = AdeDim)
            IconButton(onClick = { s.swapBack(task.id) }, enabled = s.online && !s.working) { Icon(Icons.Default.Refresh, "换回 ${prettyModel(from)}", Modifier.size(18.dp), tint = AdeDim) }
        }
    }
    ConversationComposer(s = s, task = task, detail = detail, draft = draft)
}

@Composable
private fun Settings(s: MobileState) {
    LaunchedEffect(s.streamKey) { s.refreshDevices() }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var notifyOn by remember { mutableStateOf(NotifyService.enabled(ctx)) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ s.settings = false }, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(stringResource(R.string.settings), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        // 账号
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AdeCard).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(AdeBlue.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Text(s.email.take(1).uppercase(), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = AdeBlue)
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(s.email, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (s.online) "已连接 · 端到端加密" else "正在重连…", fontSize = 12.sp, color = if (s.online) AdeGreen else AdeAmber)
            }
        }
        // 电脑：现在看的这台 + 其他的（点了切换）
        SettingsGroup("电脑") {
            s.devices.entries.sortedBy { it.key != s.device }.forEach { (id, name) ->
                val cur = id == s.device
                SettingsRow(name, if (cur) "正在看" else "切换到这台", valueColor = if (cur) AdeGreen else AdeBlue, onClick = if (cur || s.working) null else ({ s.switchDevice(id) }))
            }
            if (s.devices.isEmpty()) SettingsRow(stringResource(R.string.waiting_desktop), "")
            val fp = s.pinnedFingerprint()
            if (fp.isNotEmpty()) SettingsRow("安全码", pairCode(fp, PhoneKey.fingerprint()), mono = true, sub = "跟电脑「多设备」里这部手机的安全码一样，才说明中间没人冒充", action = "重新信任" to { s.retrust() })
        }
        if (s.devices.size > 1 && (s.drafts.values.any { it.isNotBlank() } || s.newPrompt.isNotBlank())) {
            Text(stringResource(R.string.switch_warning), color = AdeAmber, fontSize = 12.sp)
        }
        SettingsGroup("定时") {
            SettingsRow("定时任务", "看、停、删", onClick = { s.openScheds() })
        }
        SettingsGroup("任务") {
            SettingsRow("回收站", "删掉的留 7 天", onClick = if (s.online) ({ s.openTrash() }) else null)
        }
        SettingsGroup("用量") {
            SettingsRow("用量统计", "今天 / 近 7 天 / 全部", onClick = { s.openStats() })
            SettingsRow("我的习惯", "怎么交代活、常说什么", onClick = if (s.online) ({ s.openPage("habits_page", "我的习惯") }) else null)
            SettingsRow("电脑上的 CLI 版本", "", onClick = if (s.online) ({ s.panel = Panel.CliVersions }) else null)
        }
        SettingsGroup("外观") {
            SettingsRow("外观", if (Looks.picked == LOOK_SYSTEM) "跟随系统" else Looks.now.name, onClick = { s.panel = Panel.Looks })
        }
        SettingsGroup("提醒") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("后台提醒", fontSize = 14.5.sp, color = AdeText)
                    Text("App 不在前台时，有事要你处理或任务做完了会发通知", fontSize = 12.sp, color = AdeDim)
                }
                Switch(checked = notifyOn, onCheckedChange = { notifyOn = it; NotifyService.setEnabled(ctx, it) })
            }
            SettingsRow("「我先睡了」说的话", "", onClick = { s.panel = Panel.Away })
        }
        SettingsGroup("帮助") {
            SettingsRow("看有没有新版", "现在是 ${BuildConfig.VERSION_NAME}", onClick = { s.checkUpdate() })
            SettingsRow("使用说明", "", onClick = if (s.online) ({ s.openGuide() }) else null)
            SettingsRow(stringResource(R.string.settings_help).trimEnd('›', ' '), "", onClick = { s.panel = Panel.Help })
        }
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AdeCard).clickable(enabled = !s.working) { s.panel = Panel.Disconnect }.padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.logout), color = AdeRed, fontSize = 14.5.sp)
        }
        Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), Modifier.fillMaxWidth().padding(bottom = 24.dp), color = AdeDim, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(title, Modifier.padding(start = 4.dp, bottom = 6.dp), fontSize = 12.sp, color = AdeDim)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AdeCard), content = content)
    }
}

@Composable
private fun SettingsRow(label: String, value: String, valueColor: Color = AdeDim, mono: Boolean = false, sub: String = "", action: Pair<String, () -> Unit>? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.5.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (mono || sub.isNotEmpty()) {
                if (mono) Text(value, fontSize = 13.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, color = AdeText, modifier = Modifier.padding(top = 2.dp))
                if (sub.isNotEmpty()) Text(sub, fontSize = 11.5.sp, color = AdeDim)
            }
        }
        if (!mono && value.isNotEmpty()) Text(value, fontSize = 13.sp, color = valueColor, maxLines = 1)
        action?.let { (l, f) -> TextButton(f) { Text(l, fontSize = 12.5.sp) } }
        if (onClick != null) Text(" ›", fontSize = 16.sp, color = AdeDim)
    }
}

/** 用量统计：几个大数字 + 一条折线（今天每小时 / 近 14 天每天 / 全部每天）+ 按工具、按模型 */
@Composable
private fun StatsView(s: MobileState) {
    val st = s.stats
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("today" to "今天", "d14" to "近 14 天", "all" to "全部").forEach { (k, l) ->
            Text(l, Modifier.clip(RoundedCornerShape(8.dp)).background(if (s.statsRange == k) AdeBlue.copy(alpha = 0.18f) else AdeCard).clickable { s.statsRange = k }.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 13.sp, color = if (s.statsRange == k) AdeBlue else AdeDim)
        }
    }
    if (st == null) { Text(if (s.online) "在算…" else "连上电脑才看得到", color = AdeDim, fontSize = 13.sp); return }
    // 电脑还是旧版时没有 14 天的合计，先用 7 天的
    val r = if (s.statsRange == "d14" && st.optJSONObject("total")?.has("d14") != true) "week" else s.statsRange
    // 电脑没装 gh 就没有第二个标签
    st.optJSONObject("github")?.let { g ->
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AdeSubtle).padding(3.dp)) {
            listOf(false to "Token 用量", true to "GitHub 代码量").forEach { (k, l) ->
                val on = s.statsCode == k
                Text(l, Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (on) AdeCard else Color.Transparent).clickable { s.statsCode = k }.padding(vertical = 8.dp), fontSize = 13.5.sp, color = if (on) AdeText else AdeDim, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        if (s.statsCode) { CodeStats(g, if (r == "week") "d14" else r); return }
    }
    fun sum(o: org.json.JSONObject?): Long = if (o == null) 0 else o.optLong("input") + o.optLong("output") + o.optLong("cache_read") + o.optLong("cache_write")
    fun tok(n: Long) = shortNum(n)
    val t = st.optJSONObject("total")?.optJSONObject(r)
    val cache = (t?.optLong("cache_read") ?: 0) + (t?.optLong("cache_write") ?: 0)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("合计" to tok(sum(t)), "输入" to tok(t?.optLong("input") ?: 0), "输出" to tok(t?.optLong("output") ?: 0), "缓存" to tok(cache)).forEach { (k, v) ->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(AdeCard).padding(10.dp)) {
                Text(v, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (k == "合计") AdeBlue else AdeText, maxLines = 1)
                Text(k, fontSize = 11.sp, color = AdeDim)
            }
        }
    }
    // 折线
    val arr = if (r == "today") st.optJSONArray("hours") else st.optJSONArray("days")
    val len = arr?.length() ?: 0
    val days = when (r) { "today", "all" -> len; "week" -> 7; else -> 14 }
    // 今天还没到的钟点不画线，横轴照样留满 24 小时
    val rows = ((len - days).coerceAtLeast(0) until len).map { arr!!.getJSONArray(it) }
    val pts = rows.filter { it.optLong(0) <= System.currentTimeMillis() }.map { sum(it.optJSONObject(1)) }
    if (pts.isNotEmpty()) {
        val max = (pts.maxOrNull() ?: 1L).coerceAtLeast(1L)
        Text(when (r) { "today" -> "今天每小时"; "all" -> "最近 30 天（每天）"; else -> "最近 $days 天（每天）" } + " · 最高 ${tok(max)}", fontSize = 12.sp, color = AdeDim)
        val line = AdeBlue
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(10.dp)).background(AdeCard).padding(10.dp)) {
            val w = size.width; val h = size.height; val n = rows.size
            val path = androidx.compose.ui.graphics.Path()
            pts.forEachIndexed { i, v ->
                val x = if (n > 1) i * w / (n - 1) else w / 2; val y = h - (v.toFloat() / max) * h
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val area = androidx.compose.ui.graphics.Path().apply { addPath(path); lineTo(if (n > 1) (pts.size - 1) * w / (n - 1) else w / 2, h); lineTo(0f, h); close() }
            drawPath(area, line.copy(alpha = 0.14f))
            drawPath(path, line, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()))
            pts.forEachIndexed { i, v -> drawCircle(line, 2.5.dp.toPx(), androidx.compose.ui.geometry.Offset(if (n > 1) i * w / (n - 1) else w / 2, h - (v.toFloat() / max) * h)) }
        }
        // 横轴：头、中、尾
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val f = java.text.SimpleDateFormat(if (r == "today") "H点" else "M-d E", java.util.Locale.CHINA)
            listOf(0, rows.size / 2, rows.size - 1).distinct().forEach { Text(f.format(java.util.Date(rows[it].optLong(0))), fontSize = 11.sp, color = AdeDim) }
        }
    }
    // 按工具
    val tools = st.optJSONArray("tools")
    if (tools != null && tools.length() > 0) {
        val rows = (0 until tools.length()).map { tools.getJSONArray(it) }.map { it.optString(0) to sum(it.optJSONObject(1)?.optJSONObject(r)) }.filter { it.second > 0 }.sortedByDescending { it.second }
        val all = rows.sumOf { it.second }.coerceAtLeast(1)
        Text("按工具", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AdeText)
        rows.forEach { (cli, n) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrandIcon(cli, 16.dp)
                Text(toolName(cli), Modifier.padding(start = 8.dp).width(96.dp), fontSize = 13.sp, color = AdeText, maxLines = 1)
                Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(AdeSubtle)) {
                    Box(Modifier.fillMaxWidth(n.toFloat() / all).fillMaxHeight().background(AdeBlue))
                }
                Text(tok(n), Modifier.padding(start = 8.dp).width(54.dp), fontSize = 12.5.sp, color = AdeDim, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
    // 按模型
    val models = st.optJSONArray("models")
    if (models != null && models.length() > 0) {
        Text("按模型", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AdeText)
        (0 until models.length()).map { models.getJSONArray(it) }.map { it.optString(0) to sum(it.optJSONObject(1)?.optJSONObject(r)) }.filter { it.second > 0 }.sortedByDescending { it.second }.take(8).forEach { (m, n) ->
            Row { Text(m, Modifier.weight(1f), fontSize = 13.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis); Text(tok(n), fontSize = 13.sp, color = AdeDim) }
        }
    }
}

/** 内容滑到头以后剩下的那段都收下，不传给弹层，弹层就不会跟着往下走 */
private object KeepSheet : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource) = available
    override suspend fun onPostFling(consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity) = available
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PanelContent(s: MobileState, panel: Panel) {
    val close = { if (panel == Panel.Ask) s.closeAsk() else s.panel = null }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height
    val tallest = with(androidx.compose.ui.platform.LocalDensity.current) { (window - WindowInsets.statusBars.getTop(this)).coerceAtLeast(1).toDp() }
    ModalBottomSheet(
        onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // 往下拉不关：翻内容时很容易误关，写了一半的也没了。点右上角的叉、点外面、按返回才关
        dragHandle = null,
        // 后面那页只稍微压暗一点：面板短的时候后面的字还看得清
        scrimColor = Color.Black.copy(alpha = 0.28f),
        containerColor = AdeCard,
        // 底色不是主题里的颜色时，Compose 会给黑字：明着给浅色字
        contentColor = AdeText
    ) {
        val sheetScroll = rememberScrollState()
        val sheetScope = rememberCoroutineScope()
        // 标题和叉一直在顶上；最高到状态栏下面
        Column(Modifier.nestedScroll(KeepSheet).heightIn(max = tallest)) {
            val title = when (panel) {
                Panel.New -> stringResource(R.string.new_task)
                Panel.Tasks -> stringResource(R.string.switch_task)
                Panel.Tags -> stringResource(R.string.filter_by_tag)
                Panel.EditTags -> stringResource(R.string.edit_task_tags)
                Panel.Help -> stringResource(R.string.help)
                Panel.Disconnect -> stringResource(R.string.logout_title)
                Panel.Perm -> "权限模式"
                Panel.Translate -> "转翻译"
                Panel.Target -> "发给谁"
                Panel.Stash -> "暂存的话"
                Panel.Context -> "上下文用量"
                Panel.Away -> "编辑「我先睡了」要发的话"
                Panel.ModelPicker -> when (s.modelPickerMode) {
                    ModelPickerMode.Task -> "切换模型与档位"
                    ModelPickerMode.Kid -> "子任务模型"
                    ModelPickerMode.ReviewSpec -> "自动交叉评审模型"
                    ModelPickerMode.CrossReview -> "选择评审模型"
                    ModelPickerMode.Reception -> "回消息用的模型"
                }
                Panel.CrossReview -> "交叉评审"
                Panel.Usage -> "各账号用量"
                Panel.Terminal -> "电脑终端预览"
                Panel.TaskMenu -> "这个任务"
                Panel.Order -> "调整项目顺序"
                Panel.Looks -> "外观"
                Panel.Trash -> "回收站"
                Panel.Ask -> "写成专业 prompt"
                Panel.Subs -> "子代理"
                Panel.Stats -> "用量统计"
                Panel.Schedules -> "定时任务"
                Panel.Diff -> s.diffPath.substringAfterLast('/')
                Panel.Handoff -> "交给其他机器"
                Panel.NewProject -> "加项目"
                Panel.CliVersions -> "电脑上的 CLI 版本"
                Panel.FileView -> s.fileView?.name ?: "文件"
            }
            Row(
                // 标题不在滚动区里，往下拉也要自己收下
                Modifier.fillMaxWidth().draggable(rememberDraggableState {}, androidx.compose.foundation.gestures.Orientation.Vertical).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                IconButton(close) { Icon(Icons.Default.Close, stringResource(R.string.close)) }
            }
        Box(Modifier.weight(1f, fill = false)) {
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(sheetScroll)
                .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (s.error.isNotEmpty() && panel != Panel.Help) Warning(s.error)
            when (panel) {
                Panel.Help -> listOf(
                    stringResource(R.string.help_login) to stringResource(R.string.help_login_text),
                    stringResource(R.string.help_switch) to stringResource(R.string.help_switch_text),
                    stringResource(R.string.help_pending) to stringResource(R.string.help_pending_text),
                    stringResource(R.string.help_tags) to stringResource(R.string.help_tags_text),
                    stringResource(R.string.help_drafts) to stringResource(R.string.help_drafts_text),
                    stringResource(R.string.help_create) to stringResource(R.string.help_create_text),
                    stringResource(R.string.help_sync) to stringResource(R.string.help_sync_text)
                ).forEach { (heading, body) ->
                    Text(heading, color = AdeBlue, fontWeight = FontWeight.SemiBold)
                    Text(body, color = AdeDim, lineHeight = 22.sp, fontSize = 14.sp)
                }

                Panel.Disconnect -> {
                    Text(stringResource(R.string.logout_description))
                    Button(s::forget) { Text(stringResource(R.string.logout)) }
                }

                Panel.Tasks -> {
                    val proj = s.overview.projects.find { it.id == s.projectId }
                    if (proj != null) {
                        val summary = s.overview.projectSummary(proj)
                        val meta = listOfNotNull(
                            formatCreatedAt(summary.createdAt).ifEmpty { null },
                            formatTime(summary.latestAt).takeIf { it.isNotEmpty() }?.let { "最近 $it" }
                        ).joinToString(" · ")
                        Text(if (meta.isNotEmpty()) "${proj.name}  ·  $meta" else proj.name, color = AdeDim, fontSize = 13.sp)
                    }
                    if (proj != null) {
                        var pname by remember(proj.id) { mutableStateOf(proj.name) }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(pname, { pname = it }, label = { Text("项目名") }, singleLine = true, modifier = Modifier.weight(1f))
                            TextButton({ s.renameProject(proj.id, pname.trim()) }, enabled = s.online && pname.isNotBlank() && pname.trim() != proj.name) { TapLabel(s.tap, "btn/renameProject") { Text("改名") } }
                            TextButton({ s.setPin("project", proj.id, proj.pinned == 0L) }, enabled = s.online) { TapLabel(s.tap, "btn/setPin-project") { Text(if (proj.pinned != 0L) "取消置顶" else "置顶") } }
                            TextButton({ s.panel = Panel.Order }, enabled = s.online) { Text("排序") }
                        }
                    }
                    Button({ s.panel = Panel.New }, enabled = s.online) { Text(stringResource(R.string.add_task)) }
                    val rows = s.overview.roots.filter { it.project == s.projectId }
                    rows.forEachIndexed { idx, t -> TaskRow(s, t, idx == 0, idx == rows.lastIndex) }
                }

                Panel.Tags -> {
                    val tags = s.overview.roots.flatMap { it.tags }.distinct().sorted()
                    if (tags.isEmpty()) Text(stringResource(R.string.no_tags), color = AdeDim)
                    (listOf("") + tags).forEach { tag ->
                        TextButton({ s.tag = tag; close() }, Modifier.fillMaxWidth()) {
                            Text(tag.ifEmpty { stringResource(R.string.all_tags) }, Modifier.weight(1f))
                            if (s.tag == tag) Icon(Icons.Default.Check, stringResource(R.string.selected))
                        }
                    }
                }

                Panel.EditTags -> {
                    val target = s.parent ?: return@Column
                    var value by remember { mutableStateOf(target.tags.joinToString(" ")) }
                    OutlinedTextField(value, { value = it }, label = { Text(stringResource(R.string.tag_separator)) }, modifier = Modifier.fillMaxWidth())
                    Button({ s.setTags(target.id, value) }, enabled = s.online, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.save_tags))
                    }
                }

                Panel.New -> {
                    val sorted = s.overview.sortedProjects()
                    var expanded by remember { mutableStateOf(false) }
                    val p = sorted.find { it.id == s.projectId } ?: sorted.firstOrNull()
                    Box {
                        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth(), shape = AdeShape) {
                            Text(p?.name ?: stringResource(R.string.choose_project), Modifier.weight(1f))
                            Icon(Icons.Default.ArrowDropDown, null)
                        }
                        DropdownMenu(expanded, { expanded = false }) {
                            sorted.forEach { project ->
                                DropdownMenuItem(text = { Text(project.name) }, onClick = { s.projectId = project.id; expanded = false })
                            }
                        }
                    }
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        mapOf(
                            "" to stringResource(R.string.default_tool),
                            "claude" to stringResource(R.string.claude),
                            "codex" to stringResource(R.string.codex),
                            "agy" to stringResource(R.string.gemini)
                        ).forEach { (id, name) ->
                            FilterChip(s.newCli == id, { s.newCli = id }, label = { Text(name) })
                        }
                    }
                    OutlinedTextField(
                        s.newPrompt, { s.newPrompt = it }, label = { Text(stringResource(R.string.task_description)) },
                        minLines = 4, maxLines = 8, modifier = Modifier.fillMaxWidth(), shape = AdeShape, enabled = !s.working
                    )
                    TextButton({ s.toggleAsk("") }, enabled = !s.working && (s.online || s.askOn(""))) {
                        Icon(painterResource(R.drawable.ic_expert), null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (s.askBusy("")) "正在写，点一下取消" else if (s.askOn("")) "恢复原文" else "写成专业 prompt")
                    }
                    Text(stringResource(R.string.task_permission), color = AdeDim, fontSize = 13.sp)
                    Button(
                        { p?.let { s.act("btn/create") { s.submit("create", it.id, s.newPrompt) } } },
                        enabled = !s.working && p != null && s.newPrompt.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = AdeShape
                    ) { TapLabel(s.tap, "btn/create") { Text(stringResource(R.string.start_task)) } }
                }

                Panel.Perm -> {
                    val task = s.selected ?: return@Column
                    val cur = s.detail?.perm?.ifBlank { if (task.cli == "agy") "bypassPermissions" else "auto" } ?: "auto"
                    val opts = PERM_OPTIONS.filter { it.clis == null || task.cli.isEmpty() || task.cli in it.clis }
                    opts.forEach { opt ->
                        val selected = opt.id == cur
                        Surface(
                            color = if (selected) AdeWash else AdeCard,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (selected) AdeBlue else AdeBorder),
                            modifier = Modifier.fillMaxWidth().dimIfOther(s.tap, "perm", opt.id).clickable(enabled = s.online && !s.working) {
                                s.act("perm/" + opt.id) { s.setPerm(task.id, opt.id) }
                            }
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(opt.label, fontWeight = FontWeight.SemiBold, color = AdeText, fontSize = 15.sp)
                                    Text(opt.desc, color = AdeDim, fontSize = 12.5.sp)
                                }
                                if (s.tap.busy("perm")) TapSpinner(s.tap, "perm/" + opt.id) else if (selected) Icon(Icons.Default.Check, null, tint = AdeBlue)
                            }
                        }
                    }
                    Text("正在跑的任务：下次接着跑时生效；现在就要换，可在电脑终端按 Shift+Tab。", color = AdeDim, fontSize = 12.sp)
                }

                Panel.Translate -> {
                    val task = s.selected ?: return@Column
                    val (mine, its) = s.detail?.translate ?: (false to false)
                    listOf(
                        Triple("我说的转英文", "你照常打中文，发给它的是英文", mine),
                        Triple("它说的转中文", "从打开之后的回复开始翻", its)
                    ).forEachIndexed { i, (name, sub, on) ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AdeCard).padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(name, fontWeight = FontWeight.SemiBold, color = AdeText, fontSize = 15.sp)
                                Text(sub, color = AdeDim, fontSize = 12.5.sp)
                            }
                            Switch(checked = on, enabled = s.online && !s.working, onCheckedChange = { if (i == 0) s.setTranslate(task.id, it, its) else s.setTranslate(task.id, mine, it) })
                        }
                    }
                    Text("用哪个模型翻，跟着电脑上选的走。", color = AdeDim, fontSize = 12.sp)
                }

                Panel.Target -> {
                    val task = s.selected ?: return@Column
                    val cur = s.activeSendTarget(task.id)?.id.orEmpty()
                    val options = listOf(Triple("", "主 agent", "由它决定怎么做、派给谁")) +
                        s.liveChildren(task.id).map { Triple(it.id, it.role.ifBlank { it.model }, it.title) }
                    options.forEach { (id, name, desc) ->
                        val selected = id == cur
                        Surface(
                            color = if (selected) AdeWash else AdeCard,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (selected) AdeBlue else AdeBorder),
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (id.isEmpty()) s.sendTargets.remove(task.id) else s.sendTargets[task.id] = id
                                close()
                            }
                        ) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(name, fontWeight = FontWeight.SemiBold, color = AdeText, fontSize = 15.sp)
                                    Text(desc, color = AdeDim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (selected) Icon(Icons.Default.Check, null, tint = AdeBlue)
                            }
                        }
                    }
                }

                Panel.Stash -> {
                    val task = s.selected ?: return@Column
                    val draft = s.drafts[task.id].orEmpty()
                    val list = s.stashList(task.id)
                    Button(
                        onClick = { s.stashDraft(task.id); if (list.isEmpty()) close() },
                        enabled = draft.isNotBlank(),
                        shape = AdeShape,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("暂存输入框里的话") }
                    if (list.isEmpty()) {
                        Text("还没有暂存的话。", color = AdeDim, fontSize = 13.sp)
                    } else {
                        Text(
                            if (draft.isNotBlank()) "点一条放回输入框（当前输入框里的会先存起来）" else "点一条放回输入框",
                            color = AdeDim,
                            fontSize = 12.5.sp
                        )
                        list.forEachIndexed { idx, entry ->
                            Surface(
                                color = AdeCard,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, AdeBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    Modifier.clickable { s.restoreStash(task.id, idx) }.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            entry.text.replace(Regex("\\s+"), " "),
                                            color = AdeText,
                                            fontSize = 14.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(formatTime(entry.at), color = AdeDim, fontSize = 11.5.sp)
                                    }
                                    IconButton({ s.deleteStash(task.id, idx) }) {
                                        Icon(Icons.Default.Delete, "删掉", tint = AdeDim)
                                    }
                                }
                            }
                        }
                    }
                }

                Panel.Context -> {
                    val task = s.selected ?: return@Column
                    val ctx = s.detail?.context
                    val compactAt = s.detail?.compactAt
                    if (ctx != null) {
                        val fmt: (Long) -> String = { n ->
                            if (n >= 1_000_000L) String.format("%.1fM", n / 1_000_000.0) else "${n / 1000}k"
                        }
                        Text("上下文已用 ${fmt(ctx.used)} / ${fmt(ctx.window)}（${ctx.percent}%）", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        LinearProgressIndicator(
                            progress = { ctx.percent / 100f },
                            color = if (ctx.percent >= (compactAt ?: 80)) AdeAmber else AdeBlue,
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                        )
                    }
                    Text("自动压缩阈值（所有任务）", color = AdeDim, fontSize = 12.5.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(null to "各家默认", 50 to "50%", 60 to "60%", 70 to "70%", 80 to "80%", 90 to "90%").forEach { (pct, label) ->
                            FilterChip(
                                selected = compactAt == pct,
                                onClick = { s.setCompactAt(task.id, pct) },
                                label = { Text(label) }
                            )
                        }
                    }
                    Button(
                        onClick = { close(); s.sendFixed(task.id, "/compact") },
                        enabled = s.online && !s.working && task.status != "busy",
                        shape = AdeShape,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (task.status == "busy") "正在执行，等停下来再压缩" else "现在就压缩上下文（/compact）") }
                }

                Panel.ModelPicker -> {
                    val task = s.selected ?: return@Column
                    ModelPickerPanel(s = s, task = task, close = close)
                }

                Panel.CrossReview -> {
                    val task = s.selected ?: return@Column
                    CrossReviewPanel(s = s, task = task)
                }

                Panel.Usage -> {
                    UsagePanel(usage = s.overview.usage)
                    // Codex 免费重置：有就显示，点了再确认一次才用（只有一次机会）
                    if (s.overview.usage.any { it.cli == "codex" }) {
                        LaunchedEffect(Unit) { s.loadCodexResets() }
                        val credits = s.codexResets?.optJSONArray("credits")
                        val n = s.codexResets?.optInt("availableCount") ?: 0
                        var confirm by remember { mutableStateOf(false) }
                        Text("Codex 免费重置：${if (s.codexResets == null) "正在查…" else if (n > 0) "$n 次" else "没有"}", fontSize = 13.sp, color = AdeDim)
                        if (n > 0 && credits != null && credits.length() > 0) {
                            if (!confirm) OutlinedButton({ confirm = true }, enabled = s.online && !s.working) { Text("用掉一次免费重置…") }
                            else {
                                Text("Codex 的周额度会清零重来，这次机会用了就没了。", fontSize = 12.5.sp, color = AdeAmber)
                                Button({ s.act("btn/useCodexReset") { s.useCodexReset(credits.getJSONObject(0).optString("id")); confirm = false } }, enabled = s.online && !s.working) { TapLabel(s.tap, "btn/useCodexReset") { Text("确定重置") } }
                            }
                        }
                    }
                }

                Panel.Order -> ProjectOrder(s)
                Panel.Looks -> LooksPanel()
                Panel.Trash -> TrashPanel(s)
                Panel.Ask -> AskPanel(s)
                Panel.Stats -> StatsView(s)
                Panel.Schedules -> SchedulesPanel(s)
                Panel.Diff -> DiffPanel(s)
                Panel.Subs -> SubAgentsPanel(s)
                Panel.TaskMenu -> {
                    val target = s.parent ?: return@Column
                    var name by remember(target.id) { mutableStateOf(target.title) }
                    var confirmRemove by remember(target.id) { mutableStateOf(false) }
                    OutlinedButton({ s.setPin("task", target.id, target.pinned == 0L) }, enabled = s.online, modifier = Modifier.fillMaxWidth()) {
                        TapLabel(s.tap, "btn/pin") { Text(if (target.pinned != 0L) "取消置顶" else "置顶") }
                    }
                    Text("改名", fontSize = 13.sp, color = AdeDim)
                    OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button({ s.taskAction("rename", target.id, name.trim()) }, enabled = s.online && name.isNotBlank() && name.trim() != target.title, modifier = Modifier.fillMaxWidth()) { TapLabel(s.tap, "btn/taskAction-rename") { Text("保存名字") } }
                    val others = s.overview.models.filter { it.cli != target.cli }
                    if (others.isNotEmpty()) {
                        Text("换一家接着做（额度用完、想换个模型时）：停下这个任务，新开一个读交接接着做，这个归档", fontSize = 13.sp, color = AdeDim)
                        others.forEach { m ->
                            OutlinedButton(
                                { s.act("task/vendor-" + m.cli) { s.taskAction("switch_vendor", target.id, spec = ModelSpec(m.cli, m.defaultVariant, m.defaultEffort)) } },
                                enabled = s.online && !s.working && target.status != "busy",
                                modifier = Modifier.fillMaxWidth()
                            ) { TapLabel(s.tap, "task/vendor-" + m.cli) { Text("换成 ${m.name} 接着做") } }
                        }
                        if (target.status == "busy") Text("它还在干活，等这一轮停下来再换（或者先打断）", fontSize = 12.sp, color = AdeAmber)
                    }
                    val homes = s.overview.sortedProjects().filter { it.id != target.project }
                    if (homes.isNotEmpty()) {
                        var picking by remember(target.id) { mutableStateOf(false) }
                        Box {
                            OutlinedButton({ picking = true }, enabled = s.online, modifier = Modifier.fillMaxWidth()) {
                                Text("移到其他项目")
                                Icon(Icons.Default.ArrowDropDown, null)
                            }
                            DropdownMenu(picking, { picking = false }) {
                                homes.forEach { p -> DropdownMenuItem(text = { Text(p.name) }, onClick = { picking = false; s.taskAction("move", target.id, p.id) }) }
                            }
                        }
                    }
                    OutlinedButton({ s.taskAction("archive", target.id) }, enabled = s.online, modifier = Modifier.fillMaxWidth()) { TapLabel(s.tap, "btn/taskAction-archive") { Text("归档（电脑上还能找回）") } }
                    if (!confirmRemove) {
                        TextButton({ confirmRemove = true }, modifier = Modifier.fillMaxWidth()) { Text("删掉这个任务…", color = AdeRed) }
                    } else {
                        Text("删掉后任务和它派出去的人都会从 ADE 里移除，终端也会关掉（CLI 自己的对话记录还在）。", fontSize = 12.5.sp, color = AdeRed)
                        Button({ s.taskAction("remove", target.id) }, enabled = s.online, colors = ButtonDefaults.buttonColors(containerColor = AdeRed), modifier = Modifier.fillMaxWidth()) { TapLabel(s.tap, "btn/taskAction-remove") { Text("确定删掉") } }
                    }
                }

                Panel.Handoff -> {
                    val target = s.parent ?: return@Column
                    Text("交出去、收回来会让这个任务里的 agent 按 mini-handoff 去做（写交接说明、推分支、核对改动）。", fontSize = 12.5.sp, color = AdeDim)
                    var picking by remember { mutableStateOf<String?>(null) }
                    s.overview.hosts.forEach { h ->
                        val (fit, why) = s.handoffFit(target, h)
                        Text(h.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (fit != null) "那边用 ${fit.label} 接着做" else "$why，交出去要换一个那边能用的",
                            fontSize = 12.5.sp, color = if (fit != null) AdeDim else AdeRed
                        )
                        if (picking == h.id) {
                            Text("换了模型缓存用不上，那边第一轮会慢一点、多花点额度。本机这个任务的模型不变，收回来还用原来的。", fontSize = 12.sp, color = AdeDim)
                            val ch = s.handoffChoices(h)
                            if (ch.isEmpty()) Text("那边现在没有能用的模型，先在 Mac 的「模型」里给它重新检测", fontSize = 12.5.sp, color = AdeAmber)
                            ch.forEach { c ->
                                OutlinedButton({ picking = null; s.handoffTell(target.id, h, take = false, pick = c) }, enabled = s.online && !s.working, modifier = Modifier.fillMaxWidth()) { Text(c.label) }
                            }
                            TextButton({ picking = null }) { Text("取消") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ if (fit != null) s.handoffTell(target.id, h, take = false, pick = fit) else picking = h.id }, enabled = s.online && !s.working) { Text("交出去") }
                            OutlinedButton({ s.act("btn/take-" + h.id) { s.handoffTell(target.id, h, take = true) } }, enabled = s.online && !s.working) { TapLabel(s.tap, "btn/take-" + h.id) { Text("收回来") } }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton({ s.handoffLog(target.id, h) }) { Text("看日志") }
                            TextButton({ s.act("btn/stop-" + h.id) { s.handoffStop(target.id, h) } }, enabled = s.online && !s.working) { TapLabel(s.tap, "btn/stop-" + h.id) { Text("暂停那边", color = AdeAmber) } }
                        }
                    }
                }

                Panel.NewProject -> {
                    var name by remember { mutableStateOf("") }
                    var dir by remember { mutableStateOf("") }
                    OutlinedTextField(name, { name = it }, label = { Text("项目名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(dir, { dir = it }, label = { Text("电脑上的目录（可不填）") }, placeholder = { Text("~/code/xxx", fontSize = 13.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("不填：在 ADE 的工作区里新建一个文件夹；填了：必须是电脑上已有的目录。", fontSize = 12.sp, color = AdeDim)
                    Button({ s.act("btn/addProject") { s.addProject(name.trim(), dir.trim()) } }, enabled = s.online && !s.working && (name.isNotBlank() || dir.isNotBlank()), modifier = Modifier.fillMaxWidth()) { TapLabel(s.tap, "btn/addProject") { Text("加项目") } }
                }

                Panel.CliVersions -> {
                    LaunchedEffect(Unit) { s.loadCliVersions() }
                    val data = s.cliVersions
                    if (data == null) Text("正在问电脑…", color = AdeDim)
                    else {
                        val list = data.optJSONArray("list") ?: org.json.JSONArray()
                        for (i in 0 until list.length()) {
                            val u = list.getJSONObject(i)
                            val res = when {
                                u.optString("state") == "running" -> "正在检查 / 升级"
                                u.optString("state") == "waiting" -> "等 Codex 任务闲下来再升"
                                u.optString("result") == "upgraded" -> "从 ${u.optString("from")} 升到了 ${u.optString("version")}"
                                u.optString("result") == "latest" -> "已是最新"
                                u.optString("result") == "failed" -> "升级失败"
                                else -> "还没检查过"
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("${u.optString("name")}  ${u.optString("version")}", fontSize = 14.sp)
                                    Text(res, fontSize = 12.sp, color = if (u.optString("result") == "failed") AdeRed else AdeDim)
                                }
                                TextButton({ s.act("btn/cli-" + u.optString("cli")) { s.updateCli(u.optString("cli")) } }, enabled = s.online && !s.working && u.optString("state") == "idle") { TapLabel(s.tap, "btn/cli-" + u.optString("cli")) { Text("检查更新") } }
                            }
                        }
                        Text(if (data.optBoolean("auto")) "电脑上开着自动更新（每 6 小时）" else "电脑上自动更新关着", fontSize = 12.sp, color = AdeDim)
                    }
                }

                Panel.FileView -> {
                    val f = s.fileView ?: return@Column
                    when {
                        f.loading -> Text("正在从电脑取…", color = AdeDim)
                        f.kind == "error" -> Text(f.text, color = AdeAmber)
                        f.kind == "html" -> HtmlView(f.text, Modifier.fillMaxWidth().height((androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.8f).dp))
                        f.kind == "md" -> MarkdownContent(f.text, onCopyCode = {})
                        else -> Text(f.text.take(200_000), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp, color = AdeText)
                    }
                }

                Panel.Terminal -> {
                    val task = s.selected ?: return@Column
                    val context = LocalContext.current
                    TerminalPanel(
                        s = s,
                        task = task,
                        screen = s.detail?.terminalScreen.orEmpty(),
                        onCopy = { content ->
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("YOLO ADE Terminal", content))
                            s.notice = context.getString(R.string.copied)
                        }
                    )
                }

                Panel.Away -> {
                    var draftAway by remember(s.awayText) { mutableStateOf(s.awayText) }
                    OutlinedTextField(
                        value = draftAway,
                        onValueChange = { draftAway = it },
                        minLines = 3,
                        maxLines = 6,
                        shape = AdeShape,
                        label = { Text("点「我先睡了」时发的话") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { draftAway = DEFAULT_AWAY_TEXT },
                            shape = AdeShape,
                            modifier = Modifier.weight(1f)
                        ) { Text("恢复默认") }
                        Button(
                            onClick = { s.saveAwayText(draftAway) },
                            shape = AdeShape,
                            modifier = Modifier.weight(1f)
                        ) { Text("保存") }
                    }
                }
            }
        }
        JumpButton(visible = panel == Panel.Tasks && sheetScroll.value > 600, label = "回到最新", up = true) { sheetScope.launch { sheetScroll.animateScrollTo(0) } }
        }
        }
    }
}


/** 长列表右下角的一个按钮：项目列表「回到顶部」，任务列表、对话「回到最新」 */
@Composable
private fun BoxScope.JumpButton(visible: Boolean, label: String, up: Boolean, onClick: () -> Unit) {
    if (!visible) return
    Row(
        Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 20.dp).height(36.dp).clip(RoundedCornerShape(18.dp))
            .background(AdeSubtle).border(1.dp, AdeBorder, RoundedCornerShape(18.dp)).clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (up) "↑" else "↓", fontSize = 14.sp, color = AdeBlue, fontWeight = FontWeight.SemiBold)
        Text(label, Modifier.padding(start = 6.dp), fontSize = 13.sp, color = AdeText)
    }
}


/** 调整项目顺序：按住右边的把手上下拖，松手就排好；点「保存」写回电脑（两边一样） */
@Composable
private fun ProjectOrder(s: MobileState) {
    val list = remember { mutableStateListOf<Project>().apply { addAll(s.overview.projects.sortedWith(compareByDescending<Project> { it.pinned }.thenBy { it.order })) } }
    var dragging by remember { mutableStateOf(-1) }
    var offset by remember { mutableStateOf(0f) }
    val rowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.toPx() }
    Text("按住右边的 ≡ 上下拖；置顶的总在最上面", fontSize = 12.sp, color = AdeDim)
    Column {
        list.forEachIndexed { i, p ->
            val isDrag = i == dragging
            Row(
                Modifier.fillMaxWidth().height(52.dp)
                    .graphicsLayer { translationY = if (isDrag) offset else 0f; shadowElevation = if (isDrag) 8f else 0f }
                    .zIndex(if (isDrag) 1f else 0f)
                    .clip(RoundedCornerShape(10.dp)).background(if (isDrag) AdeSubtle else Color.Transparent)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(projectAvatarColor(p.name)), contentAlignment = Alignment.Center) {
                    Text(projectInitials(p.name), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Text(p.name, Modifier.padding(start = 10.dp).weight(1f), fontSize = 14.5.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.pinned != 0L) Text("置顶", fontSize = 11.sp, color = AdeBlue, modifier = Modifier.padding(end = 8.dp))
                Box(
                    Modifier.size(44.dp).pointerInput(p.id) {
                        detectDragGestures(
                            onDragStart = { dragging = list.indexOfFirst { it.id == p.id }; offset = 0f },
                            onDragEnd = { dragging = -1; offset = 0f },
                            onDragCancel = { dragging = -1; offset = 0f },
                            onDrag = { change, d ->
                                change.consume()
                                offset += d.y
                                val cur = dragging
                                if (cur < 0) return@detectDragGestures
                                val to = (cur + (offset / rowPx).toInt()).coerceIn(0, list.lastIndex)
                                if (to != cur) {
                                    val item = list.removeAt(cur); list.add(to, item)
                                    offset -= (to - cur) * rowPx
                                    dragging = to
                                }
                            }
                        )
                    },
                    contentAlignment = Alignment.Center
                ) { Text("≡", fontSize = 20.sp, color = AdeDim) }
            }
        }
    }
    Button({ s.setProjectOrder(list.map { it.id }) }, enabled = s.online, modifier = Modifier.fillMaxWidth()) { Text("保存") }
}

/** 终端菜单换了一页就是另一组 */
private fun menuGroup(m: TermMenuPrompt) = Tap.CARD + m.targetId + (m.question + m.title).hashCode()
