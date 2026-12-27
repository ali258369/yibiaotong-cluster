package com.yibiaotong.cluster

import com.yibiaotong.cluster.data.protocol.AntBmsProtocol
import com.yibiaotong.cluster.data.protocol.BmsCompat
import com.yibiaotong.cluster.data.protocol.BmsStreamDemux
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 蓝牙拆包回归测试（主人 20:05 真机：蚂蚁 BMS 与凌博控制器都「蓝牙已连上，等待数据…」）。
 *
 * 根因：BLE 默认 MTU 23 时一次通知只有 20 字节，蚂蚁 0x11 复合帧 178 字节必然被拆成 9 块；
 * alpha79 加的极空分支把蚂蚁的攒包分支挤掉了 → 第 2~9 块开头不是 0x7E，全被丢掉。
 * 这里验证 BmsStreamDemux 能让每个品牌各自把被拆开的帧拼回来，且互不干扰。
 */
class BmsStreamDemuxTest {

    // ------------------------------------------------------------ 蚂蚁 ANT

    /** 造一帧真实布局的 0x11 复合帧（178 字节）：20 串 × 3300 mV / 总压 66.00 V / 电流 −12.0 A / SOC 80% */
    private fun buildAntFrame(
        cells: Int = 20,
        cellMv: Int = 3300,
        curRaw: Int = -120,
        soc: Int = 80
    ): ByteArray {
        val lenByte = 168
        val f = ByteArray(lenByte + 10)          // 178
        f[0] = 0x7E
        f[1] = 0xA1.toByte()
        f[2] = 0x11
        f[5] = lenByte.toByte()
        f[8] = 4                                  // 温度探针数 T
        f[9] = cells.toByte()                     // 串数 N
        fun u16(at: Int, v: Int) {
            f[at] = (v and 0xFF).toByte()
            f[at + 1] = ((v shr 8) and 0xFF).toByte()
        }
        fun u32(at: Int, v: Long) {
            f[at] = (v and 0xFF).toByte()
            f[at + 1] = ((v shr 8) and 0xFF).toByte()
            f[at + 2] = ((v shr 16) and 0xFF).toByte()
            f[at + 3] = ((v shr 24) and 0xFF).toByte()
        }
        for (k in 0 until cells) u16(34 + 2 * k, cellMv)
        val tOff = 34 + 2 * cells                 // 74
        for (t in 0 until 4) u16(tOff + 2 * t, 25)
        val p = tOff + 8                          // 82
        u16(p + 0, 30)                            // MOS 温度 ℃
        u16(p + 2, 28)                            // 均衡温度 ℃
        u16(p + 4, cells * cellMv / 10)           // 总压 ×0.01 V
        u16(p + 6, curRaw and 0xFFFF)             // 电流 ×0.1 A（放电为负）
        u16(p + 8, soc)
        u16(p + 10, 100)                          // SOH
        f[p + 12] = 1                             // 放电 MOS
        f[p + 13] = 1                             // 充电 MOS
        f[p + 14] = 0                             // 均衡状态
        u32(p + 16, 50_000_000L)                  // 额定 50 Ah（×1e-6）
        u32(p + 20, 40_000_000L)                  // 剩余 40 Ah
        u16(p + 60, 1)                            // 三元锂
        val crc = AntBmsProtocol.crc16(f, 1, f.size - 5)
        val n = f.size
        f[n - 4] = (crc and 0xFF).toByte()
        f[n - 3] = ((crc shr 8) and 0xFF).toByte()
        f[n - 2] = 0xAA.toByte()
        f[n - 1] = 0x55
        return f
    }

    @Test
    fun `造出来的蚂蚁帧本身就是合法帧`() {
        val f = buildAntFrame()
        assertEquals(178, f.size)
        assertTrue(AntBmsProtocol.crcOk(f))
        val s = AntBmsProtocol.parse(f)
        assertEquals(20, s!!.cellCount)
        assertEquals(66.0, s.totalVolt, 1e-9)
        assertEquals(-12.0, s.currentAmp, 1e-9)
        assertEquals(80, s.socPercent)
    }

    @Test
    fun `蚂蚁 178 字节帧被拆成 20 字节通知也能拼回来（alpha79 就是在这里断的）`() {
        val f = buildAntFrame()
        val demux = BmsStreamDemux()
        val hits = ArrayList<BmsStreamDemux.Hit>()
        var off = 0
        var now = 0L
        while (off < f.size) {
            val end = minOf(off + 20, f.size)
            hits += demux.feed(f.copyOfRange(off, end), now)
            now += 50
            off = end
        }
        assertEquals("9 个 20 字节分片应拼出 1 帧", 1, hits.size)
        val h = hits[0]
        assertEquals(BmsCompat.Kind.ANT, h.kind)
        assertEquals(20, h.snap.cellCount)
        assertEquals(66.0, h.snap.totalVolt, 1e-9)
        assertEquals(-12.0, h.snap.currentAmp, 1e-9)
        assertEquals(80, h.snap.socPercent)
        // 蚂蚁帧尾是 AA 55 —— 0x55 正好是极空帧头的首字节，保守留 1 字节等下一块，不会丢数据
        assertTrue(demux.pending <= 1)
    }

    @Test
    fun `连续两帧蚂蚁数据粘在一起也各自解析`() {
        val demux = BmsStreamDemux()
        val a = buildAntFrame(soc = 80)
        val b = buildAntFrame(soc = 41)
        val both = a + b
        val hits = ArrayList<BmsStreamDemux.Hit>()
        var off = 0
        while (off < both.size) {
            val end = minOf(off + 20, both.size)
            hits += demux.feed(both.copyOfRange(off, end), 0)
            off = end
        }
        assertEquals(2, hits.size)
        assertEquals(80, hits[0].snap.socPercent)
        assertEquals(41, hits[1].snap.socPercent)
    }

    // ------------------------------------------------------------ 极空 JK

    /** 真机 JK02_24S 300 字节帧（与 BmsJkTest 同一份：syssi/esphome-jk-bms 源码注释里的抓包） */
    private val realJk = hex(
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
    fun `极空 300 字节帧被拆成 20 字节通知也能拼回来`() {
        val demux = BmsStreamDemux()
        val hits = ArrayList<BmsStreamDemux.Hit>()
        var off = 0
        while (off < realJk.size) {
            val end = minOf(off + 20, realJk.size)
            hits += demux.feed(realJk.copyOfRange(off, end), 0)
            off = end
        }
        assertEquals(1, hits.size)
        assertEquals(BmsCompat.Kind.JK, hits[0].kind)
        assertEquals(16, hits[0].snap.cellCount)
        assertEquals(53.251, hits[0].snap.totalVolt, 1e-9)
        assertEquals(84, hits[0].snap.socPercent)
        assertEquals(0, demux.pending)
    }

    // ------------------------------------------------------------ 互不干扰

    @Test
    fun `蚂蚁帧前面混进乱码或极空半截帧头 也不影响蚂蚁整帧`() {
        val demux = BmsStreamDemux()
        val f = buildAntFrame()
        // 先来一段垃圾 + 一个假极空帧头（不是完整 300 字节，校验过不了）
        val noise = byteArrayOf(0x00, 0x13, 0x37, 0x41, 0x55, 0xAA.toByte(), 0xEB.toByte(), 0x90.toByte(), 0x02) +
                ByteArray(20) { 0x5A }
        val hits = ArrayList<BmsStreamDemux.Hit>()
        hits += demux.feed(noise, 0)
        var off = 0
        var now = 100L
        while (off < f.size) {
            val end = minOf(off + 20, f.size)
            hits += demux.feed(f.copyOfRange(off, end), now)
            now += 50
            off = end
        }
        // 假极空帧头会在攒够 300 字节/超时后被跳过；蚂蚁帧自己必须被认出来
        val ant = hits.filter { it.kind == BmsCompat.Kind.ANT }
        assertEquals(1, ant.size)
        assertEquals(80, ant[0].snap.socPercent)
    }

    @Test
    fun `乱码永远凑不出帧 缓冲不会无限涨`() {
        val demux = BmsStreamDemux()
        val garbage = ByteArray(300) { (it * 7 + 3).toByte() }
        repeat(30) { demux.feed(garbage, it * 10L) }
        assertTrue("缓冲里最多只剩等后续的候选，不该囤到溢出：${demux.pending}", demux.pending <= 300)
    }

    @Test
    fun `校验坏的蚂蚁帧不消费也不猜`() {
        val demux = BmsStreamDemux()
        val bad = buildAntFrame()
        bad[40] = (bad[40] + 1).toByte()       // 改单体区字节，CRC 必不过
        val hits = demux.feed(bad, 0)
        assertNull(hits.firstOrNull { it.kind == BmsCompat.Kind.ANT })
    }

    private fun hex(s: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i + 1 < s.length) {
            out.write(s.substring(i, i + 2).toInt(16))
            i += 2
        }
        return out.toByteArray()
    }
}