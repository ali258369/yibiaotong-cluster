package com.yibiaotong.cluster

import com.yibiaotong.cluster.data.ble.BleLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BleLog 两条环形缓冲的回归测试（2026-12-23）：
 * 收包行再多也不能把「断开 status=N」这类事件行挤掉。
 */
class BleLogTest {

    @After fun tearDown() {
        BleLog.enabled = false
        BleLog.clear()
    }

    @Test fun eventsSurvivePacketFlood() {
        BleLog.enabled = false
        BleLog.clear()
        BleLog.enabled = true
        BleLog.add("BMS", "断开 status=19（本次连接 321s，最后收帧在 0s 前） → 对端断开")
        BleLog.add("CTRL", "自动重连 10 次都没连上，已停手")
        // 模拟 3 分钟逐包明细：远超 2000 行
        repeat(3000) { i ->
            BleLog.add("CTRL", "收 FFF1 41B: AA 55 26 62 00 00")
            if (i % 2 == 0) BleLog.add("BMS", "写 FFE1 wt=2 ok: 7E A1 01")
        }
        assertEquals("事件行必须两行都在", 2, BleLog.eventCount())
        assertEquals("逐包行封顶 2000", 2000, BleLog.packetCount())
        val snap = BleLog.snapshot(Int.MAX_VALUE)
        assertTrue(snap.any { it.contains("断开 status=19") })
        assertTrue(snap.any { it.contains("自动重连 10 次") })
    }

    @Test fun packetLinesDoNotCountAsEvents() {
        BleLog.enabled = false
        BleLog.clear()
        BleLog.enabled = true
        BleLog.add("LOG", "开始记录")
        BleLog.add("SCAN", "扫到 AA:BB 「X」 rssi=-60 服务=无")
        BleLog.add("BMS", "收 FFE1 178B: 7E A1")
        BleLog.add("CTRL", "写 FFF2 wt=1 被拒")
        assertEquals(2, BleLog.eventCount())   // LOG + 写…被拒（事件）
        assertEquals(2, BleLog.packetCount())  // 扫到 + 收
        assertFalse(BleLog.snapshot(1).isEmpty())
    }
}
