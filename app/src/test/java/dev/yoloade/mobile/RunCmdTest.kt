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
    @Test fun byShape() {
        fun eq(a: String?, b: String?) = org.junit.Assert.assertEquals(a, b)
        eq("aws codepipeline enable-stage-transition --profile pp", RunCmd.block("aws codepipeline enable-stage-transition --profile pp", ""))
        eq("for p in a b; do aws x --name \$p; done", RunCmd.block("for p in a b; do aws x --name \$p; done", ""))
        eq("npm i; npm run build", RunCmd.block("npm i\nnpm run build", ""))
        eq("curl -s  -H \"a: b\"  http://x", RunCmd.block("curl -s \\\n  -H \"a: b\" \\\n  http://x", ""))
        eq("for p in a; do echo \$p; done", RunCmd.block("for p in a; do\n  echo \$p\ndone", "bash"))
        eq("terraform apply -auto-approve", RunCmd.block("# 说明\nterraform apply -auto-approve", ""))
        eq("ls", RunCmd.block("ls", "sh"))
        eq("export A=prod; aws iam x --name y", RunCmd.block("! export A=prod; aws iam x --name y", ""))
        eq(null, RunCmd.block("!important", ""))
        listOf("cat <<EOF\nx\nEOF" to "bash", "{\"a\": 1}" to "", "select a from b -- x" to "", "Error: x -a failed" to "", "print(1)" to "python", "kubectl get pods -n <命名空间>" to "", "aws s3 ls\n结果 ok" to "").forEach { (c, l) -> eq(null, RunCmd.block(c, l)) }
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
        org.junit.Assert.assertEquals(listOf("1A", "1B"), replyOpts("要回「1A」，不用回「1B」"))
        org.junit.Assert.assertEquals(listOf("继续"), replyOpts("不要回「好」，回「继续」"))
    }
}
