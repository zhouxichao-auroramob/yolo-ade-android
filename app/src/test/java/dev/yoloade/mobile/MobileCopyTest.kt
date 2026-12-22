package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class MobileCopyTest {
    @Test fun loginAndWriteFailuresShowTheCorrectNextStep() {
        val cases = mapOf(
            "验证码不正确或已失效" to R.string.invalid_code,
            "请重新登录" to R.string.session_expired,
            "请在电脑端处理当前终端确认，再发送消息" to R.string.confirm_on_desktop,
            "提交结果未知，请先核对电脑会话" to R.string.unconfirmed,
            "电脑终端正在输入，请等电脑提交后再试" to R.string.desktop_typing,
            "系统异常 /private/example" to R.string.unexpected_error
        )
        assertEquals(cases, cases.keys.associateWith(::errorText))
    }

    @Test fun fallbackToolNamesUseRecognizableNamesAndPreserveUnknownTools() {
        assertEquals(listOf("Claude", "Codex", "Gemini", "自定义工具"),
            listOf("claude", "codex", "agy", "自定义工具").map(::toolName))
    }

    @Test fun countdownOnlyAppliesToTheConfirmedAddressUntilTheDeadline() {
        val address = "ade@example.org"
        val until = 60_000L
        assertEquals(listOf(60, 1, 0, 0, 0), listOf(
            resendSeconds(address, " ADE@example.org ", until, 0L),
            resendSeconds(address, address, until, until - 1),
            resendSeconds(address, address, until, until),
            resendSeconds(address, "other@example.org", until, 0L),
            resendSeconds("", address, until, 0L)
        ))
    }
}
