package dev.yoloade.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunCmdTest {
    @Test fun blocks() {
        assertTrue(RunCmd.isCmd("bash \"/Users/x/.yolo/ade/仿typeless/start.sh\""))
        assertTrue(RunCmd.isCmd("tail -f /tmp/typeless-server.log"))
        assertTrue(RunCmd.isCmd("curl -s http://127.0.0.1:8787/health"))
        assertFalse(RunCmd.isCmd("bash 3.2"))
        assertFalse(RunCmd.isCmd("/bin/bash"))
    }
    @Test fun inline() {
        assertFalse(RunCmd.isInlineCmd("swift test"))
        assertFalse(RunCmd.isInlineCmd("bash .../start.sh"))
        assertTrue(RunCmd.isInlineCmd("bash /Users/x/start.sh"))
    }
}

class NestedQuoteTest {
    @Test fun nested() {
        org.junit.Assert.assertEquals(
            listOf("2A 测本机", "2B 试试「选中改写」和「右 Option」", "2C 先用几天"),
            replyOpts("回「2A 测本机」「2B 试试「选中改写」和「右 Option」」「2C 先用几天」")
        )
        org.junit.Assert.assertEquals(listOf("1A", "1B"), replyOpts("回「1A」或「1B」"))
    }
}
