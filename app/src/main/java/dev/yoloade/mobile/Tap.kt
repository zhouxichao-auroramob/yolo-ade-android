package dev.yoloade.mobile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** 点了哪一个、还在等电脑回话：那一个转圈，同一组其他的变灰。编号写成「组/哪一个」 */
class Tap {
    var key by mutableStateOf("")
        private set

    fun on(k: String) = key == k
    fun busy(group: String) = key.startsWith("$group/")
    fun start(k: String) { key = k }

    /** 做完了。卡片要等电脑那边的新内容到了才会收，成功后先别恢复成能点的样子（返回 true：过一会儿再清） */
    fun done(ok: Boolean): Boolean {
        if (ok && key.startsWith(CARD)) return true
        key = ""
        return false
    }

    fun clear(k: String) { if (key == k) key = "" }

    companion object { const val CARD = "card:" }
}

/** 同一组里点的不是这一个：变灰 */
internal fun Modifier.dimIfOther(tap: Tap, group: String, k: String) = alpha(if (tap.busy(group) && !tap.on("$group/$k")) 0.38f else 1f)

@Composable
internal fun TapSpinner(tap: Tap, key: String, color: Color = AdeBlue) {
    if (tap.on(key)) CircularProgressIndicator(Modifier.size(15.dp), color = color, strokeWidth = 2.dp)
}

/** 按钮里的字，点了以后前面多一个圈 */
@Composable
internal fun TapLabel(tap: Tap, key: String, content: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TapSpinner(tap, key, LocalContentColor.current)
        content()
    }
}
