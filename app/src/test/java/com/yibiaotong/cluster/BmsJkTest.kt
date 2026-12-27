package com.yibiaotong.cluster

import com.yibiaotong.cluster.data.protocol.BmsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * 极空 JK02 帧解析回归测试。
 *
 * 测试帧 1 = `syssi/esphome-jk-bms` 源码注释里抓的真机 300 字节应答（16 串在用的 24S 布局），
 * 官方注释同时标了每个字节的含义，所以这里断言的期望值全部来自那帧原始数据本身：
 * 单体 3.327~3.329 V、总压 53.251 V、SOC 84%、SOH 100%、温度 19.0/19.1 ℃、充放电 MOS 均开。
 */
class BmsJkTest {

    /** esphome-jk-bms 抓包样例：`55 AA EB 90 02 8C …`，crc(前 299 字节和 & 0xFF) = 0xCD */
    private val realFrame = hex(
            "55AAEB90028CFF0C010D010DFF0C010D010DFF0C010D010D010D010DFF0C010D010D010D01" +
            "0D00000000000000000000000000000000FFFF0000000D000000009D0196018C0187018401" +
            "84018301840185018101830186018201820183018501000000000000000000000000000000" +
            "0000000000000003D000000000000000000000BE00BF00D2000000000000548E0B0100683C" +
            "0100000000003D04000064007904CA0310000101AA06000000000000000000000000070001" +
            "000000D50200000000AED63B400000000058AAFDFF0000000100020000ECE64F0000000000" +
            "00000000000000000000000000000000000000000000000000000000000000000000000000" +
            "00000000000000000000000000000000000000000000000000000000000000000000000000" +
            "000000CD"
    )

    @Test
    fun `真机 JK02_24S 帧解析出单体 总压 电流 SOC 温度 MOS`() {
        assertEquals(300, realFrame.size)
        assertTrue("整帧校验应通过", BmsCompat.jkSumOk(realFrame, 300))
        val snap = BmsCompat.parse(realFrame, BmsCompat.Kind.JK)
        assertNotNull("300 字节真机帧必须解析成功", snap)
        val s = snap!!
        assertEquals(16, s.cellCount)
        assertEquals(3.327, s.cellsVolt[0], 1e-9)
        assertEquals(3.329, s.cellsVolt[1], 1e-9)
        assertEquals(53.251, s.totalVolt, 1e-9)
        assertEquals(0.0, s.currentAmp, 1e-9)
        assertEquals(84, s.socPercent)
        assertEquals(100, s.sohPercent ?: -1)
        assertEquals(68.494, s.remainAh ?: -1.0, 1e-9)
        assertEquals(81.0, s.totalAh ?: -1.0, 1e-9)
        assertEquals(0, s.cycles ?: -1)
        assertEquals(listOf(19, 19), s.tempsC)
        assertEquals(true, s.chargeMos)
        assertEquals(true, s.dischargeMos)
        assertEquals(0, s.balState)
    }

    @Test
    fun `32S 布局（字段整体后移 16 字节）也能认出来`() {
        val f = buildJk02(cells = 32, cellMv = 3300, mosOn = true)
        val s = BmsCompat.parse(f, BmsCompat.Kind.JK)
        assertNotNull("32S 帧必须解析成功", s)
        assertEquals(32, s!!.cellCount)
        assertEquals(105.6, s.totalVolt, 1e-9)
        assertEquals(-20.0, s.currentAmp, 1e-9)   // 极空：正=充电，负=放电
        assertEquals(55, s.socPercent)
    }

    @Test
    fun `校验不通过的帧一律丢弃，不猜字段`() {
        val bad = realFrame.copyOf()
        bad[299] = (bad[299] + 1).toByte()
        assertNull(BmsCompat.parse(bad, BmsCompat.Kind.JK))
        // 设置帧（0x01）不含实时数据
        val settings = realFrame.copyOf()
        settings[4] = 0x01
        settings[299] = crcOf(settings, 300)
        assertNull(BmsCompat.parse(settings, BmsCompat.Kind.JK))
    }

    @Test
    fun `320 字节固件帧按前 300 字节校验（官方注释：crc 固定在 300 处）`() {
        val tail = ByteArray(20) { 0x11 }
        val long = realFrame + tail
        assertTrue(BmsCompat.jkSumOk(long, 300))
        val s = BmsCompat.parse(long.copyOfRange(0, 300), BmsCompat.Kind.JK)
        assertNotNull(s)
        assertEquals(84, s!!.socPercent)
    }

    // ---------------------------------------------------------------- 造帧

    private fun crcOf(f: ByteArray, size: Int): Byte {
        var s = 0
        for (i in 0 until size - 1) s += f[i].toInt() and 0xFF
        return (s and 0xFF).toByte()
    }

    /** 造一帧 JK02 实时帧：cells=24 走 24S 布局，cells=32 走 32S 布局（字段 +16） */
    private fun buildJk02(cells: Int, cellMv: Int, mosOn: Boolean): ByteArray {
        val off = if (cells > 24) 16 else 0
        val b = ByteArray(300)
        b[0] = 0x55; b[1] = 0xAA.toByte(); b[2] = 0xEB.toByte(); b[3] = 0x90.toByte()
        b[4] = 0x02
        b[5] = 0x01
        for (i in 0 until cells) {
            val v = cellMv
            b[6 + 2 * i] = (v and 0xFF).toByte()
            b[6 + 2 * i + 1] = ((v shr 8) and 0xFF).toByte()
        }
        fun u32(at: Int, v: Long) {
            b[at] = (v and 0xFF).toByte()
            b[at + 1] = ((v shr 8) and 0xFF).toByte()
            b[at + 2] = ((v shr 16) and 0xFF).toByte()
            b[at + 3] = ((v shr 24) and 0xFF).toByte()
        }
        u32(118 + off, cells.toLong() * cellMv)              // 总压 mV → ×0.001 V
        u32(126 + off, (-20000L) and 0xFFFFFFFFL)            // 电流 -20.000 A（放电）
        b[130 + off] = 0xBE.toByte(); b[131 + off] = 0x00    // 19.0 ℃
        b[132 + off] = 0xBF.toByte(); b[133 + off] = 0x00    // 19.1 ℃
        b[141 + off] = 55                                    // SOC 55%
        u32(142 + off, 30_000)                               // 30.000 Ah
        u32(146 + off, 50_000)                               // 50.000 Ah
        u32(150 + off, 12)                                   // 循环 12
        b[158 + off] = 100                                   // SOH
        b[166 + off] = if (mosOn) 1 else 0
        b[167 + off] = if (mosOn) 1 else 0
        b[299] = crcOf(b, 300)
        return b
    }

    private fun hex(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i + 1 < s.length) {
            out.write(s.substring(i, i + 2).toInt(16))
            i += 2
        }
        return out.toByteArray()
    }
}
