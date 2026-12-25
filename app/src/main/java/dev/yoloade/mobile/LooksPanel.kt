package dev.yoloade.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 外观：点哪种，整个界面马上变成那种，不满意再点别的 */
@Composable
internal fun LooksPanel() {
    val ctx = LocalContext.current
    Text("点一下马上换，后面的页面就是换好的样子", fontSize = 12.sp, color = AdeDim)
    for (dark in listOf(false, true)) {
        Text(if (dark) "深色" else "浅色", fontSize = 12.5.sp, color = AdeDim)
        LOOKS.filter { it.dark == dark }.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { l -> Sample(l, Looks.picked == l.id, Modifier.weight(1f)) { Looks.pick(ctx, l.id) } }
            }
        }
    }
    val sys = Looks.picked == LOOK_SYSTEM
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (sys) AdeWash else AdeSubtle)
            .clickable { Looks.pick(ctx, LOOK_SYSTEM) }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("跟随系统", fontSize = 14.5.sp, color = AdeText)
            Text("白天用你上次选的浅色，晚上用上次选的深色", fontSize = 12.sp, color = AdeDim)
        }
        if (sys) Text("已选", fontSize = 12.5.sp, color = AdeBlue)
    }
}

@Composable
private fun Sample(l: Look, on: Boolean, modifier: Modifier, pick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = pick), horizontalAlignment = Alignment.CenterHorizontally) {
        val shape = RoundedCornerShape(10.dp)
        Column(
            Modifier.fillMaxWidth().height(62.dp).clip(shape).background(l.bg)
                .border(if (on) 2.dp else 1.dp, if (on) AdeBlue else AdeWeak.copy(alpha = 0.6f), shape).padding(9.dp)
        ) {
            Column(Modifier.fillMaxSize().clip(RoundedCornerShape(5.dp)).background(l.card).padding(7.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Bar(0.85f, l.text); Bar(0.6f, l.weak); Bar(0.4f, l.blue)
            }
        }
        Text(l.name, Modifier.padding(vertical = 5.dp), fontSize = 12.sp, maxLines = 1, color = if (on) AdeText else AdeDim, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun Bar(w: Float, c: Color) = Box(Modifier.fillMaxWidth(w).height(4.dp).clip(RoundedCornerShape(2.dp)).background(c))
