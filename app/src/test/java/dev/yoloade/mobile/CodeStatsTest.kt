package dev.yoloade.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeStatsTest {
    @Test fun `one huge day does not flatten the others`() {
        assertEquals(1.0, barTop(listOf(0L, 0L)), 0.0)
        assertEquals(45.0, barTop(listOf(10L, 31, 45)), 0.0)
        val days = List(28) { 10L } + listOf(20L, 248L)
        assertEquals(12.5, barTop(List(28) { 10L } + listOf(200L, 248L)), 0.0)
        assertEquals(12.5, barTop(days), 0.0)
        assertEquals("45K", shortNum(45_022))
    }
}
