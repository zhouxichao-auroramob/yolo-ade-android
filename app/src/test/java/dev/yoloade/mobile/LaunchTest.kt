package dev.yoloade.mobile

import org.junit.Assert.*
import org.junit.Test

class LaunchTest {
    @Test fun leavingAndComingStraightBackStopsItOnlyAfterItIsUp() {
        val l = Launch()
        l.asked(); assertTrue(l.drop()); assertTrue(l.arrived())
        assertFalse(l.drop())                       // 已经起来过：直接停
        l.asked(); l.drop(); l.asked(); assertFalse(l.arrived()) // 又离开了：还要它
        l.asked(); assertFalse(l.arrived()); assertFalse(l.drop())
    }
}
