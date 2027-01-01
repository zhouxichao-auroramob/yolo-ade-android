package dev.yoloade.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 后台提醒叫了还没起来的那一小会儿：这时候不能直接停，记下来等它起来再停 */
internal class Launch {
    private var waiting = false
    private var unwanted = false
    /** 叫它起来 */
    @Synchronized fun asked() { waiting = true; unwanted = false }
    /** 不要了。true = 还没起来，等它起来自己停 */
    @Synchronized fun drop(): Boolean { if (waiting) unwanted = true; return waiting }
    /** 起来了。true = 这会儿已经不要它了 */
    @Synchronized fun arrived(): Boolean = (waiting && unwanted).also { waiting = false; unwanted = false }
}

/**
 * App 不在前台时，跟电脑保持一条连接，有事就发通知（国内没有 Google 推送，只能自己连着）：
 * - 主任务新冒出「要你处理」（在等你确认、在问你、要你定、出问题）
 * - 主任务这一轮做完了（在干活 → 停下）
 * 回到 App 就停掉（App 自己有连接，不重复连），设置里能关。点通知打开那个任务。
 */
class NotifyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        channels(this)
        val ongoing = Notification.Builder(this, QUIET)
            .setSmallIcon(R.drawable.ade)
            .setContentTitle("YOLO ADE")
            .setContentText("在接收电脑上的提醒")
            .setContentIntent(openApp(this, ""))
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, ongoing, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        else startForeground(1, ongoing)
        // 刚离开就又回来了：系统要求先亮出常驻通知才能停
        if (launch.arrived()) { stopSelf(); return START_NOT_STICKY }
        val device = intent?.getStringExtra("device").orEmpty()
        if (job?.isActive != true) job = scope.launch { watch(device) }
        return START_STICKY
    }

    private suspend fun watch(device: String) {
        val bridge = Bridge(applicationContext)
        if (!bridge.restore()) { stopSelf(); return }
        val seen = HashMap<String, Pair<String, String>>() // 任务 → (状态, 要你处理的那句)
        var first = true
        while (scope.isActive) {
            try {
                bridge.watch(device, "", patient = false).collect { update ->
                    val ov = update.overview ?: return@collect
                    for (t in ov.tasks.filter { it.parent.isBlank() }) {
                        val before = seen[t.id]
                        seen[t.id] = t.status to t.attention
                        if (first || before == null) continue
                        val (wasStatus, wasAttn) = before
                        when {
                            t.attention.isNotBlank() && t.attention != wasAttn ->
                                post(t.id, "「${t.title}」要你处理", t.attention)
                            wasStatus == "busy" && t.status != "busy" && t.attention.isBlank() ->
                                post(t.id, "「${t.title}」这一轮做完了", "点开看它说了什么")
                        }
                    }
                    first = false
                }
            } catch (_: Exception) {
                // 断了（换网、电脑离线）：过一会儿重连；重连后的第一批不算变化，免得一下弹一堆
            }
            first = true
            delay(5_000)
        }
    }

    private fun post(id: String, title: String, text: String) {
        val n = Notification.Builder(this, ALERT)
            .setSmallIcon(R.drawable.ade)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp(this, id))
            .setAutoCancel(true)
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(id.hashCode(), n) }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val QUIET = "ade-link"
        private const val ALERT = "ade-alert"
        private const val PREF = "notify"
        private val launch = Launch()

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(QUIET, "保持连接", NotificationManager.IMPORTANCE_MIN))
            nm.createNotificationChannel(NotificationChannel(ALERT, "任务提醒", NotificationManager.IMPORTANCE_HIGH))
        }

        fun openApp(ctx: Context, id: String): PendingIntent = PendingIntent.getActivity(
            ctx, id.hashCode(),
            Intent(ctx, MainActivity::class.java).putExtra("task", id).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun enabled(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean("on", true)
        fun setEnabled(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
            if (!on) stop(ctx)
        }

        fun start(ctx: Context, device: String) {
            if (!enabled(ctx)) return
            launch.asked()
            runCatching { ctx.startForegroundService(Intent(ctx, NotifyService::class.java).putExtra("device", device)) }
                .onFailure { launch.arrived() }
        }

        fun stop(ctx: Context) {
            if (launch.drop()) return // 还没起来：等它亮出通知再自己停，现在停系统会让 App 崩掉
            runCatching { ctx.stopService(Intent(ctx, NotifyService::class.java)) }
        }
    }
}
