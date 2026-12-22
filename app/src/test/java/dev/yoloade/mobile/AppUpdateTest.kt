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
    @Test fun nothingToOfferWithoutAFeed() = assertNull(newerRelease(null, 16))
}
