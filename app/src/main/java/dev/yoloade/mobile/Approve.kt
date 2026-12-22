package dev.yoloade.mobile

import android.annotation.SuppressLint
import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/** 对方的回答：null 要（重新）登录；"" 办成了；别的是没办成的原因 */
internal fun approveResult(raw: String, relogin: List<Int>): String? {
    val v = runCatching { JSONObject(raw) }.getOrNull() ?: return "没看懂对方的回答"
    val b = runCatching { JSONObject(v.optString("b")) }.getOrNull()
    return approveVerdict(v.optInt("s"), b?.optInt("code") ?: 0, b?.optString("msg").orEmpty(), relogin)
}

internal fun approveVerdict(status: Int, code: Int, msg: String, relogin: List<Int>): String? = when {
    status == 401 || code in relogin -> null
    status == 200 && code == 200 -> ""
    status == 0 -> "没连上，没批成，再点一次"
    else -> msg.ifEmpty { "没批成（$status）" }
}

/** 在页面里跑的那段（跟电脑上一样）：反复跑只发一次。返回 load / login / wait / {"s":状态码,"b":返回} */
internal fun approveJs(how: JSONObject, origin: String, approve: Boolean, once: String): String {
    fun q(x: String) = JSONObject.quote(x)
    val body = (how.optJSONObject(if (approve) "yes" else "no") ?: JSONObject()).toString()
    return "(()=>{if(location.origin!==${q(origin)})return 'load';const k=${q(once)};if(window[k])return window[k];let t=null;" +
        "try{const v=JSON.parse(localStorage.getItem(${q(how.optString("token"))}));if(v&&!(v.expiresTime&&v.expiresTime<Date.now()))t=v.value}catch(e){}" +
        "if(!t)return 'login';window[k]='wait';fetch(${q(how.optString("post"))},{method:'POST',headers:{'Content-Type':'application/json',Authorization:'Bearer '+t},body:${q(body)}})" +
        ".then(async r=>{const b=await r.text();window[k]=JSON.stringify({s:r.status,b:b.slice(0,2000)})}).catch(()=>{window[k]=JSON.stringify({s:0,b:''})});return 'wait'})()"
}

/** 点了「同意 / 不同意」：用你自己在那边的登录直接提交，不跳页面。没登录过才出一次登录页，登完接着提交 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun Approver(how: JSONObject, approve: Boolean, done: (String) -> Unit) {
    val ctx = LocalContext.current
    var login by remember { mutableStateOf(false) }
    val origin = remember { how.optString("page").let { p -> Regex("^https://[^/]+").find(p)?.value.orEmpty() } }
    val web = remember {
        WebView(ctx).apply {
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            settings.allowFileAccess = false; settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                // 登录时可能要唤起消息 App
                override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                    if (r.url.scheme == "https" || r.url.scheme == "http") return false
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                    return true
                }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { web.destroy() } }
    LaunchedEffect(Unit) {
        if (origin.isEmpty() || !how.optString("post").startsWith("$origin/")) { done("审批地址不对"); return@LaunchedEffect }
        web.loadUrl(how.optString("page"))
        val js = approveJs(how, origin, approve, "ade" + System.nanoTime())
        val relogin = how.optJSONArray("relogin")?.let { l -> (0 until l.length()).map { l.optInt(it) } }.orEmpty()
        val began = System.currentTimeMillis()
        while (true) {
            val raw = withTimeoutOrNull(3000) { suspendCancellableCoroutine<String> { c -> web.evaluateJavascript(js) { if (c.isActive) c.resume(it ?: "") } } }.orEmpty()
            val got = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
            var need = got == "login"
            if (got.startsWith("{")) { val r = approveResult(got, relogin); if (r != null) { done(r); return@LaunchedEffect }; need = true }
            if (need && !login) { login = true; web.loadUrl(how.optString("login")) }
            if (System.currentTimeMillis() - began > if (login) 300_000 else 20_000) { done(if (login) "一直没登录，这条还没批" else "没连上，没批成，再点一次"); return@LaunchedEffect }
            delay(if (need) 1500 else 150)
        }
    }
    if (login) Dialog(onDismissRequest = { done("没登录，这条还没批") }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(AdeBg).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("先登录一次，登完自动提交", Modifier.weight(1f), color = AdeText, fontSize = 15.sp)
                Text("取消", Modifier.clickable { done("没登录，这条还没批") }.padding(4.dp), color = AdeBlue, fontSize = 14.sp)
            }
            AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
        }
    }
}
