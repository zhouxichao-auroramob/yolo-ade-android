package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateTest {
    @Test fun hashOfAFile() {
        val f = java.io.File.createTempFile("ade", ".t").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", AppUpdate.sha256(f))
        f.delete()
    }
    @Test fun skippedVersionsAreListed() {
        val a = org.json.JSONObject("""{"version":"0.7.3","code":20,"url":"https://x/a.apk","sha256":"${"a".repeat(64)}","notes":["新"],"history":[{"v":"0.7.2","code":19,"notes":["中间"]},{"v":"0.7.1","code":18,"notes":["旧"]}]}""")
        org.junit.Assert.assertEquals(listOf("0.7.2" to listOf("中间")), newerRelease(a, 18)!!.skipped)
    }
    @Test fun nothingToOfferWithoutAFeed() = assertNull(newerRelease(null, 16))
}
