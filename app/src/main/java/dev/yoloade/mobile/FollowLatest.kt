package dev.yoloade.mobile

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first

/**
 * 倒着排的对话（第 0 个在最下面）要不要跟着最新的走。
 * 只看手指把它停在哪：停在最底下才跟；往上翻过一点就不跟，哪怕还在最新那条很长的回复里。
 */
internal class Follow {
    var on = true
        private set
    private var moving = false
    private var key: Any? = null
    private var size = 0
    /** 刚来了新字，还没排进去 */
    var grown = false

    /** 列表滚动时、刚停下时各报一次；没人动它的时候位置变了（来了新消息）不算 */
    fun at(scrolling: Boolean, index: Int, offset: Int) {
        if (scrolling || moving) on = index == 0 && offset <= NEAR
        moving = scrolling
    }

    /** 正看着的那条在下面长了多少：不跟着走的时候要补上，不然眼前的字会往上跑 */
    fun shift(nowKey: Any?, nowSize: Int): Int {
        val d = if (nowKey == key && grown && !on) nowSize - size else 0
        if (nowKey != key || nowSize != size) { if (nowKey == key) grown = false; key = nowKey; size = nowSize }
        return d
    }

    private companion object { const val NEAR = 24 }
}

/** [sign]：最新内容的样子，变了就是来了新东西 */
@Composable
internal fun FollowLatest(list: LazyListState, sign: Any?) {
    val f = remember(list) { Follow() }
    val last = remember(list) { arrayOf(sign) }
    SideEffect { if (last[0] != sign) { last[0] = sign; f.grown = true } }
    LaunchedEffect(list) {
        snapshotFlow { Triple(list.isScrollInProgress, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }
            .collect { (moving, i, o) -> f.at(moving, i, o) }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }?.let { it.key to it.size } }
            .collect { now ->
                val d = f.shift(now?.first, now?.second ?: 0)
                if (d != 0) list.dispatchRawDelta(d.toFloat()) // 不打断正在滑的手指
            }
    }
    LaunchedEffect(list, sign) {
        // 手指正滑着就等它停，再看停在哪
        if (list.isScrollInProgress) snapshotFlow { list.isScrollInProgress }.first { !it }
        repeat(2) { withFrameNanos { } }
        f.grown = false
        if (f.on && !list.isScrollInProgress && list.canScrollBackward) list.scrollToItem(0)
    }
}

/** 离最新的有一屏左右了：给「回到最新」。最新那条很长、还在它里面也算 */
@Composable
internal fun awayFromLatest(list: LazyListState): Boolean {
    val away = remember(list) { androidx.compose.runtime.derivedStateOf {
        list.firstVisibleItemIndex > 2 || list.firstVisibleItemScrollOffset > list.layoutInfo.viewportSize.height.coerceAtLeast(1)
    } }
    return away.value
}
