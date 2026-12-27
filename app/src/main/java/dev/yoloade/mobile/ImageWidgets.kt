package dev.yoloade.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/** 向电脑要图的函数：路径、大小（480 缩略图 / 1600 大图）→ 图；要不到返回 null */
typealias ImageLoader = suspend (String, Int) -> ImageBitmap?

/**
 * 对话里的一张图：先占一个框写文件名，电脑把缩略图传过来就换成图；要不到（电脑离线、图删了）就一直只写文件名。
 * 点一下看大图。
 */
@Composable
internal fun ChatImage(path: String, label: String, mine: Boolean, load: ImageLoader?, /** 回复里提到的：取到了才显示 */ only: Boolean = false, onOpen: (String) -> Unit) {
    val img by produceState<ImageBitmap?>(null, path, load) { value = load?.invoke(path, 480) }
    if (only && img == null) return
    val shape = RoundedCornerShape(10.dp)
    Surface(
        color = if (mine) AdeWash else AdeCard,
        shape = shape,
        border = BorderStroke(1.dp, AdeBorder),
        modifier = Modifier.padding(vertical = 2.dp).clip(shape).clickable { onOpen(path) }
    ) {
        val bmp = img
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = label,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.width(220.dp).height(150.dp)
            )
        } else {
            Text(
                label,
                fontSize = 12.sp,
                color = AdeBlue,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

/** 放大了多少、挪到哪。坐标都从屏幕中心算起 */
internal data class Zoom(val scale: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    /** 两指张合 [by] 倍（以 cx,cy 为中心）再拖 dx,dy；图 iw×ih 摆在 w×h 的屏幕里，拖不出边 */
    fun move(by: Float, cx: Float, cy: Float, dx: Float, dy: Float, iw: Float, ih: Float, w: Float, h: Float): Zoom {
        val s = (scale * by).coerceIn(1f, MAX)
        val k = s / scale
        val mx = ((iw * s - w) / 2).coerceAtLeast(0f); val my = ((ih * s - h) / 2).coerceAtLeast(0f)
        return Zoom(s, (cx - (cx - x) * k + dx).coerceIn(-mx, mx) + 0f, (cy - (cy - y) * k + dy).coerceIn(-my, my) + 0f)
    }

    companion object {
        const val MAX = 10f
        /** 图整张放进屏幕时的宽高 */
        fun fit(iw: Int, ih: Int, w: Float, h: Float): Pair<Float, Float> = minOf(w / iw, h / ih).let { iw * it to ih * it }
        /** 双击放到多大：至少 2.5 倍；长截图放到跟屏幕一样宽，正好能读 */
        fun tapScale(fittedW: Float, w: Float) = maxOf(2.5f, w / fittedW.coerceAtLeast(1f)).coerceAtMost(MAX)
    }
}

/** 点开的大图：两指放大、拖着看，双击放大 / 还原，点一下关掉 */
@Composable
internal fun ImageViewer(path: String, load: ImageLoader?, onClose: () -> Unit) {
    val img by produceState<ImageBitmap?>(null, path, load) { value = load?.invoke(path, 1600) ?: load?.invoke(path, 480) }
    var zoom by remember(path) { mutableStateOf(Zoom()) }
    val near by remember(path) { derivedStateOf { zoom.scale > 1.3f } }
    // 放大了再要一张更清楚的；要不到就用手上这张
    val sharp by produceState<ImageBitmap?>(null, path, near) { if (near && value == null) value = load?.invoke(path, SHARP) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val first = img
        if (first == null) Box(Modifier.fillMaxSize().background(Color(0xF0000000)).clickable { onClose() }, contentAlignment = Alignment.Center) {
            Text("正在从电脑取图… ${path.substringAfterLast('/')}", color = AdeDim, fontSize = 13.sp)
        } else Box(
            Modifier.fillMaxSize().background(Color(0xF0000000)).clipToBounds()
                .pointerInput(first) {
                    detectTransformGestures { c, pan, by, _ ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        val (iw, ih) = Zoom.fit(first.width, first.height, w, h)
                        zoom = zoom.move(by, c.x - w / 2, c.y - h / 2, pan.x, pan.y, iw, ih, w, h)
                    }
                }
                .pointerInput(first) {
                    detectTapGestures(onDoubleTap = { p ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        val (iw, ih) = Zoom.fit(first.width, first.height, w, h)
                        zoom = if (zoom.scale > 1.05f) Zoom() else zoom.move(Zoom.tapScale(iw, w), p.x - w / 2, p.y - h / 2, 0f, 0f, iw, ih, w, h)
                    }) { onClose() }
                },
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = sharp ?: first, contentDescription = path.substringAfterLast('/'), contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = zoom.scale; scaleY = zoom.scale; translationX = zoom.x; translationY = zoom.y }
            )
        }
    }
}

/** 放大后要的那张：长边最多这么多像素 */
internal const val SHARP = 3200

/**
 * 汇报多半是照电脑宽度写的：换成手机宽度，再用 fit.js 把放不下的多栏、表格、图重排。
 * 页面自己的脚本照旧不让跑（只放行带这次口令的 fit.js）
 */
internal fun phoneHtml(html: String, fit: String, nonce: String): String =
    "<!doctype html><meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"script-src 'nonce-$nonce'\">" +
        "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><script nonce=\"$nonce\">$fit</script>" +
        html.replaceFirst(Regex("^\\s*<!doctype[^>]*>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<meta[^>]*name=[\"']?viewport[^>]*>", RegexOption.IGNORE_CASE), "")

/** 电脑上的 HTML 汇报：放进 WebView 看。不跑它自己的脚本、不让它取本地文件，只显示 */
@Composable
internal fun HtmlView(html: String, modifier: Modifier = Modifier) {
    val app = androidx.compose.ui.platform.LocalContext.current
    val page = androidx.compose.runtime.remember(html) {
        phoneHtml(html, app.assets.open("fit.js").bufferedReader().use { it.readText() }, java.util.UUID.randomUUID().toString())
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                settings.javaScriptEnabled = true // 只有 phoneHtml 放进去的 fit.js 能跑
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                setBackgroundColor(android.graphics.Color.WHITE)
                // 放在会滑动的面板里：手指在网页上时让网页自己滚，别让外面的面板抢走
                isNestedScrollingEnabled = true
                setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
            }
        },
        // 内容没变就不重新载入（不然面板一刷新就跳回开头）
        update = { if (it.tag != page) { it.tag = page; it.loadDataWithBaseURL(null, page, "text/html", "utf-8", null) } },
        modifier = modifier
    )
}

/** 回复里指向电脑上文件的链接 / 路径：点了在手机上打开（MainActivity 设成 s.openFile） */
internal object LocalFiles {
    @Volatile var open: ((String) -> Unit)? = null
    private val PATH_RE = Regex("^(~|/Users|/private|/tmp|/opt|/var)/\\S+\\.(html?|md|markdown|txt|log|json|jsonl|csv|tsv|ya?ml|toml|xml|rs|kt|js|ts|py|sh|sql|diff)$", RegexOption.IGNORE_CASE)
    /** 图、视频、文档：相对路径也行（电脑从任务目录算起） */
    fun isLocal(s: String): Boolean {
        val p = cleanPath(s)
        if (PATH_RE.matches(p)) return true
        return !p.contains("://") && !p.contains('\n') && (isImagePath(p) || isVideoPath(p) || isDocPath(p)) && (p.startsWith("/") || p.startsWith("~/") || p.contains('/'))
    }
}
