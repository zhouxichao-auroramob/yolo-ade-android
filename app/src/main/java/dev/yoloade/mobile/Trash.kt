package dev.yoloade.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class Trashed(val id: String, val title: String, val project: String, val at: Long)

internal fun parseTrash(o: org.json.JSONObject): List<Trashed> {
    val a = o.optJSONArray("list") ?: return emptyList()
    return List(a.length()) { a.getJSONObject(it) }
        .map { Trashed(it.getString("id"), it.optString("title"), if (it.isNull("project_name")) "" else it.optString("project_name"), it.optLong("deleted_at")) }
        .sortedByDescending { it.at }
}

/** 回收站：删掉的任务，点一下就回来 */
@Composable
internal fun TrashPanel(s: MobileState) {
    val list = s.trash
    when {
        s.trashErr.isNotEmpty() -> Text(s.trashErr, fontSize = 13.5.sp, color = AdeAmber)
        list == null -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        list.isEmpty() -> Text("回收站是空的", fontSize = 14.sp, color = AdeDim)
        else -> Column {
            Text("7 天后自动清掉", Modifier.padding(bottom = 6.dp), fontSize = 12.sp, color = AdeDim)
            list.forEach { t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.title, fontSize = 14.5.sp, color = AdeText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(t.project, "${formatTime(t.at)}删的").filter { it.isNotEmpty() }.joinToString(" · "), fontSize = 12.sp, color = AdeDim, maxLines = 1)
                    }
                    TextButton({ s.restore(t) }, enabled = s.online) { Text("恢复") }
                }
            }
        }
    }
}
