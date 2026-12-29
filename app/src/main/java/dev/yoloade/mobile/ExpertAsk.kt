package dev.yoloade.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 「帮我提问」：不熟悉的领域先用大白话写，点一种整理成懂行的问法。文字和电脑上的 app/ui/expert.js 一样 */
internal class ExpertKind(val name: String, val sub: String, val ask: String)

internal val EXPERT = listOf(
    ExpertKind("专家会怎么做", "给出 2～3 种专业做法和验收标准，你选了再动手", "先不要动手。我对这块不熟，上面说得可能不专业。请先以这个领域专家的角度回答：\n1. 我想要的是什么：用行业里的说法重新描述，每个术语用一句大白话解释。\n2. 专家通常怎么解决：给 2～3 种做法，说清区别、代价和适用情况，推荐一种。\n3. 怎么验收：列出能看到或能测量的标准。\n会影响做法的疑问一起问我。等我选了再开始。"),
    ExpertKind("换成专业说法", "把大白话换成行业术语，你确认没理解错再做", "先不要动手。我不知道这些在行业里怎么说，请先帮我把话说准：\n1. 列出我说的每一点对应的专业术语，各用一句大白话解释，有几种可能的都列出来让我选。\n2. 用这些术语把我的要求重写成一段完整、准确的描述，我没说到但必须定下来的，给出建议值。\n等我确认没有理解错，再按这段描述做。"),
    ExpertKind("先看样例再选", "做几个能直接看的样例，适合界面风格和动效", "我说不清想要的样子，看到了才知道。先不要改正式的代码：\n1. 做 3～4 个差别明显的样例，放在同一个本地网页里，能直接看、能操作，动效要能重复播放。\n2. 每个样例标上名字、行业里叫什么、适合什么情况，以及关键参数（颜色、字号、间距、时长、缓动曲线）。\n3. 说明你推荐哪个、为什么。\n我选定或说出想怎么调整后，再改到正式的代码里。"),
    ExpertKind("先定验收标准", "先说好怎样才算做好，做完逐条核对", "先不要动手。我不知道怎样才算做好，请先定验收标准：\n1. 按行业里的通行要求，列出必须达到的几条，每条都要能看到或能测量，写明具体数值和检查方法。\n2. 标出哪些是必须的，哪些是锦上添花，常见的坑有哪些。\n等我确认后再做。做完逐条核对，给出实际结果，没达到的直接说明。")
)
internal const val EXPERT_BLANK = "（在这里用大白话写你想要的）"

/** 已经整理过的：取回你原来写的那句（换一种问法、恢复都用它）；没整理过返回 null */
internal fun expertRaw(text: String): String? =
    EXPERT.firstOrNull { text.endsWith("\n\n" + it.ask) }?.let { text.removeSuffix("\n\n" + it.ask).let { r -> if (r == EXPERT_BLANK) "" else r } }

internal fun expertText(kind: ExpertKind, text: String): String =
    (expertRaw(text) ?: text).trim().ifEmpty { EXPERT_BLANK } + "\n\n" + kind.ask

/** 四种问法；整理过的多一行「恢复我原来写的」 */
@Composable
internal fun ExpertList(text: String, modifier: Modifier = Modifier, onText: (String) -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Text("先用大白话写下来，再选一种问法，发送前可以修改", Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = AdeDim, fontSize = 12.5.sp)
        EXPERT.forEach { k ->
            Column(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable { onText(expertText(k, text)) }.padding(horizontal = 8.dp, vertical = 7.dp)
            ) {
                Text(k.name, color = AdeText, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                Text(k.sub, color = AdeDim, fontSize = 12.5.sp)
            }
        }
        expertRaw(text)?.let { raw ->
            Text(
                "恢复我原来写的", color = AdeBlue, fontSize = 14.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onText(raw) }.padding(horizontal = 8.dp, vertical = 12.dp)
            )
        }
    }
}
