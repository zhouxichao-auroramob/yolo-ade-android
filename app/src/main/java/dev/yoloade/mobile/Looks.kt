package dev.yoloade.mobile

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** 一种外观。颜色跟电脑上同名的那种一样（电脑在 app.css 的 data-skin 里） */
internal class Look(val id: String, val name: String, val dark: Boolean, c: LongArray) {
    val bg = Color(c[0]); val side = Color(c[1]); val card = Color(c[2]); val subtle = Color(c[3]); val wash = Color(c[4])
    val text = Color(c[5]); val dim = Color(c[6]); val weak = Color(c[7]); val border = Color(c[8])
    val blue = Color(c[9]); val onBlue = Color(c[10]); val green = Color(c[11]); val amber = Color(c[12]); val red = Color(c[13]); val code = Color(c[14])
}

// 顺序：底、侧栏、卡片、浮起、选中底色、字、次要的字、更淡的字、线、主色、主色上的字、绿、橙、红、代码底
internal val LOOKS = listOf(
    Look("light", "浅灰", false, longArrayOf(0xFFE0E0DC, 0xFFD4D4CF, 0xFFEBEBE7, 0xFFCACAC5, 0xFFC6D5EB, 0xFF25272B, 0xFF43474F, 0xFF555A63, 0xFFC6C6C1, 0xFF1F4A9C, 0xFFF2F2EF, 0xFF125239, 0xFF653E04, 0xFF8E2130, 0xFFD5D5D0)),
    Look("mist", "雾灰", false, longArrayOf(0xFFCED2D8, 0xFFC1C6CD, 0xFFDADDE2, 0xFFB6BCC5, 0xFFB3C8E8, 0xFF1C2026, 0xFF363C45, 0xFF464C56, 0xFFB1B7C0, 0xFF17397A, 0xFFEBEEF2, 0xFF0D432C, 0xFF553402, 0xFF7A1C2A, 0xFFC3C8CF)),
    Look("paper", "纸张", false, longArrayOf(0xFFE6DDCB, 0xFFD9CEBA, 0xFFEFE7D8, 0xFFCFC3AD, 0xFFCBD7E3, 0xFF2F281F, 0xFF4A4136, 0xFF5A4F42, 0xFFCCC1AC, 0xFF24497A, 0xFFF4EFE4, 0xFF2F5228, 0xFF683E02, 0xFF8C2A20, 0xFFDBD1BE)),
    Look("green", "护眼绿", false, longArrayOf(0xFFD5E0D3, 0xFFC7D4C5, 0xFFE0E9DE, 0xFFBBCAB9, 0xFFBFD3E4, 0xFF1E2A23, 0xFF38463D, 0xFF47564C, 0xFFB8C8B6, 0xFF1C4A80, 0xFFEFF5ED, 0xFF15502B, 0xFF5E4104, 0xFF862727, 0xFFCAD7C8)),
    Look("dark", "深灰", true, longArrayOf(0xFF15171B, 0xFF101216, 0xFF1F2228, 0xFF272B32, 0xFF253653, 0xFFF0F1F3, 0xFFC3C8D1, 0xFFA3ACBD, 0xFF2B2E35, 0xFF91B5FF, 0xFF14161A, 0xFF66D6A1, 0xFFF0BD68, 0xFFFF9090, 0xFF2B2F37)),
    Look("night", "夜蓝", true, longArrayOf(0xFF121A2A, 0xFF0C1320, 0xFF1B2538, 0xFF233049, 0xFF1F3A66, 0xFFE3E9F4, 0xFFB7C3D8, 0xFF98A7C1, 0xFF26324A, 0xFF8FB8FF, 0xFF0E1626, 0xFF6FD3A8, 0xFFEDBE72, 0xFFFF9696, 0xFF26344E)),
    Look("coffee", "咖啡", true, longArrayOf(0xFF1E1A17, 0xFF171310, 0xFF2A2521, 0xFF342D28, 0xFF4A3822, 0xFFEFE6DA, 0xFFCDBFAE, 0xFFB0A08D, 0xFF362F29, 0xFFE8B378, 0xFF1E1A17, 0xFF9CCB8B, 0xFFEBBE6B, 0xFFFF9A8A, 0xFF383029)),
    Look("black", "纯黑", true, longArrayOf(0xFF000000, 0xFF0B0C0E, 0xFF131416, 0xFF1C1E21, 0xFF1B2D4D, 0xFFE4E6EA, 0xFFB4B9C2, 0xFF9299A5, 0xFF202226, 0xFF8AB0FF, 0xFF0A0B0D, 0xFF5FD09A, 0xFFEBB860, 0xFFFF8C8C, 0xFF202226)),
    Look("dracula", "德古拉", true, longArrayOf(0xFF282A36, 0xFF21222C, 0xFF343746, 0xFF3C3F51, 0xFF3A3659, 0xFFF8F8F2, 0xFFD0D2E0, 0xFFB0B6D0, 0xFF3D4052, 0xFFBD93F9, 0xFF21222C, 0xFF50FA7B, 0xFFFFB86C, 0xFFFF8585, 0xFF454860)),
    Look("nord", "Nord", true, longArrayOf(0xFF2E3440, 0xFF272C36, 0xFF3B4252, 0xFF434C5E, 0xFF35465C, 0xFFECEFF4, 0xFFD8DEE9, 0xFFBCC5D4, 0xFF414A5B, 0xFF88C0D0, 0xFF272C36, 0xFFA9C492, 0xFFEBCB8B, 0xFFF0A3AA, 0xFF4A5469)),
    Look("tokyo", "Tokyo Night", true, longArrayOf(0xFF1A1B26, 0xFF16161E, 0xFF24283B, 0xFF2B3048, 0xFF283B6B, 0xFFC8D3F5, 0xFFA9B1D6, 0xFF969FC7, 0xFF292E42, 0xFF7AA2F7, 0xFF16161E, 0xFF9ECE6A, 0xFFE0AF68, 0xFFF7869B, 0xFF323852)),
    Look("gruvbox", "Gruvbox", true, longArrayOf(0xFF282828, 0xFF1F2021, 0xFF32302F, 0xFF3C3836, 0xFF3A4A48, 0xFFEBDBB2, 0xFFD5C4A1, 0xFFBDAE93, 0xFF3F3A37, 0xFF93B7AA, 0xFF1F2021, 0xFFB8BB26, 0xFFFE9A45, 0xFFFF8370, 0xFF47413E)),
)

internal const val LOOK_SYSTEM = "system"

/** 选的哪种外观。所有颜色都从 [now] 取，换了整个界面马上跟着变 */
internal object Looks {
    var picked by mutableStateOf("dark")
        private set
    var systemDark by mutableStateOf(true)
    private var lastLight by mutableStateOf("light")
    private var lastDark by mutableStateOf("dark")

    fun of(id: String) = LOOKS.find { it.id == id }

    /** 跟随系统：白天用上次选的浅色，晚上用上次选的深色 */
    val now: Look get() = of(picked) ?: of(if (systemDark) lastDark else lastLight) ?: LOOKS.first { it.id == "dark" }

    fun load(ctx: Context) {
        val p = prefs(ctx)
        lastLight = p.getString("look-light", null) ?: "light"
        lastDark = p.getString("look-dark", null) ?: "dark"
        choose(p.getString("look", null) ?: "dark")
    }

    fun pick(ctx: Context, id: String) {
        choose(id)
        prefs(ctx).edit().putString("look", picked).putString("look-light", lastLight).putString("look-dark", lastDark).apply()
    }

    internal fun choose(id: String) {
        val l = of(id)
        picked = l?.id ?: LOOK_SYSTEM
        if (l != null) { if (l.dark) lastDark = l.id else lastLight = l.id }
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("ade_ui", Context.MODE_PRIVATE)
}

/** 「我的习惯」那页自带的几个颜色，换成手机现在的外观 */
internal fun inLook(html: String, l: Look): String {
    fun hex(c: Color) = "#%06x".format((c.value shr 32).toLong() and 0xFFFFFF)
    return html.replaceFirst("</head>", "<style>:root{--bg:${hex(l.bg)};--card:${hex(l.card)};--ink:${hex(l.text)};--muted:${hex(l.dim)};--line:${hex(l.border)};--accent:${hex(l.blue)};--warn:${hex(l.red)}}</style></head>")
}
