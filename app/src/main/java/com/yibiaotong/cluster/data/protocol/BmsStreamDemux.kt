package com.yibiaotong.cluster.data.protocol

/**
 * BMS 蓝牙字节流拆帧分发器 —— **每个品牌协议各自独立识别，互不干扰**。
 *
 * 为什么要有它：BLE 默认 MTU 23 时一次通知只有 20 字节，蚂蚁 ANT 的 0x11 复合帧 178 字节、
 * 极空 JK 的实时帧 300 字节、嘉佰达 JBD 一帧 40~262 字节，都必然被拆成几次通知。
 * alpha79 之前 collectBms 只有一个 if/else：按「这一块开头的字节」猜是哪家协议，极空分支一加进来
 * 就把蚂蚁 ANT 的攒包分支挤掉了 —— 蚂蚁 178 字节帧的第 2~9 个分片开头不是 0x7E，全掉进别的分支
 * 被丢掉，永远拼不出整帧（真机现象：蓝牙已连上、等待数据…）。
 *
 * 现在的规则：
 *  · 所有流式协议（ANT / JBD / JK）的字节进同一个流缓冲，但**每个品牌只认自己的帧头、
 *    自己的整帧长度、自己的校验**，只有「帧头对齐 + 长度够 + 校验过」才消费字节；
 *    校验不过只丢 1 字节重新同步，任何一家协议都不会吃掉另一家的字节。
 *  · 达锂 / 彦阳（弗铭）/ Modbus / 通用扫描是「一次通知一帧」型的，不进缓冲，整包原样解析。
 *  · 缓冲末尾最多留 3 字节（可能是被拆开的帧头前缀），其余在确认无帧头后立即丢弃。
 */
class BmsStreamDemux(private val capacity: Int = 2048) {

    data class Hit(val kind: BmsCompat.Kind, val snap: AntBmsProtocol.Snapshot)

    private val buf = ByteArray(capacity)
    private var len = 0
    /** 当前「差字节等后续」的候选帧头位置（-1 = 没有） */
    private var waitAt = -1
    private var waitSince = 0L

    fun reset() {
        len = 0
        waitAt = -1
        waitSince = 0L
    }

    /** 缓冲里还压着没拼完的字节数（测试 / 排查用） */
    val pending: Int get() = len

    /**
     * 喂入一块 BLE 通知字节，返回这块字节（连同之前攒下的）里拼出来的完整有效帧。
     * @param now 单调时间（毫秒），只用来判断「一个假帧头是否卡太久」
     */
    fun feed(chunk: ByteArray, now: Long = System.currentTimeMillis()): List<Hit> {
        if (chunk.isEmpty()) return emptyList()
        val out = ArrayList<Hit>(2)

        // ---- 1) 整包型协议（达锂 / 彦阳 / 弗铭 / Modbus / 通用）：一次通知就是一帧，直接解析，不碰流缓冲
        val direct = BmsCompat.detect(chunk)
        if (direct != null && direct != BmsCompat.Kind.ANT && direct != BmsCompat.Kind.JBD && direct != BmsCompat.Kind.JK) {
            BmsCompat.parse(chunk, direct)?.let { out.add(Hit(direct, it)); return out }
            // 认出来了但校验/解析不过：也可能是流式协议的中间分片「碰巧」撞了别家的帧头特征
            // （例如某个分片第 2 字节正好是 0x83）→ 不丢，继续往下走流式缓冲
        }

        // ---- 2) 流式协议（ANT / JBD / JK）：进缓冲，按各自帧头 + 长度 + 校验拆
        if (chunk.size >= capacity) { reset(); return out }
        if (len + chunk.size > capacity) { len = 0; waitAt = -1 }   // 溢出 = 全是残渣，清掉重新同步
        chunk.copyInto(buf, len)
        len += chunk.size
        demux(now, out)
        return out
    }

    private sealed class Probe {
        class Match(val kind: BmsCompat.Kind, val frame: ByteArray) : Probe()
        object WaitMore : Probe()
        object No : Probe()
    }

    private fun demux(now: Long, out: MutableList<Hit>) {
        var i = 0
        var waited = -1      // 第一个「帧头对上但还差字节」的位置（先记着，继续往后找有没有已经成帧的）
        while (i < len) {
            when (val m = probe(i)) {
                is Probe.Match -> {
                    // 帧头 / 长度 / 校验都过了才走到这；交给同一套解析器落成 Snapshot
                    BmsCompat.parse(m.frame, m.kind)?.let { out.add(Hit(m.kind, it)) }
                    i += m.frame.size
                    waitAt = -1
                    waited = -1
                }
                Probe.WaitMore -> {
                    if (waited < 0) waited = i
                    i += 1
                }
                Probe.No -> i += 1
            }
        }
        if (waited >= 0) {
            if (waitAt != waited) {
                waitAt = waited
                waitSince = now
            } else if (now - waitSince > WAIT_TIMEOUT_MS) {
                // 这个候选等了太久（对端根本没把后续字节发来，是假帧头）→ 丢掉它 1 字节重新找
                dropFront(waited + 1)
                waitAt = -1
                waitSince = 0L
                demux(now, out)
                return
            }
            dropFront(waited)
            return
        }
        // 没有待拼的候选：只留末尾「可能是被拆在块尾的帧头前缀」的那 0~3 字节，其余全丢
        val keep = tailPrefixLen(len)
        dropFront(len - keep)
        waitAt = -1
    }

    /** 缓冲末尾有几个字节可能是某个协议帧头的前缀（0~3）；用来决定「末尾留不留」 */
    private fun tailPrefixLen(n: Int): Int {
        if (n <= 0) return 0
        fun at(k: Int) = buf[n - k].toInt() and 0xFF
        // k = 3：55 AA EB
        if (n >= 3 && at(3) == 0x55 && at(2) == 0xAA && at(1) == 0xEB) return 3
        // k = 2：7E A1 / 55 AA / DD 03|04|05
        if (n >= 2) {
            val a = at(2); val b = at(1)
            if (a == 0x7E && b == 0xA1) return 2
            if (a == 0x55 && b == 0xAA) return 2
            if (a == 0xDD && (b == 0x03 || b == 0x04 || b == 0x05)) return 2
        }
        // k = 1：帧头首字节
        val a = at(1)
        return if (a == 0x7E || a == 0xDD || a == 0x55) 1 else 0
    }

    /** 在下标 [i] 处按各家协议各自的规则判断：成帧 / 还差字节 / 不是帧头 */
    private fun probe(i: Int): Probe {
        val b0 = buf[i].toInt() and 0xFF

        // —— 蚂蚁 ANT：7E A1 | CMD | 00 00 | LEN | payload(LEN) | CRC16(低,高) | AA 55，整帧 = LEN + 10
        if (b0 == 0x7E) {
            if (i + 1 >= len) return Probe.WaitMore
            if ((buf[i + 1].toInt() and 0xFF) != 0xA1) return Probe.No
            if (i + 6 > len) return Probe.WaitMore
            val lenByte = buf[i + 5].toInt() and 0xFF
            if (lenByte < 20 || lenByte > 245) return Probe.No
            val total = lenByte + 10
            if (i + total > len) return Probe.WaitMore
            val frame = buf.copyOfRange(i, i + total)
            val tailOk = (frame[total - 2].toInt() and 0xFF) == 0xAA && (frame[total - 1].toInt() and 0xFF) == 0x55
            return if (tailOk && AntBmsProtocol.crcOk(frame)) Probe.Match(BmsCompat.Kind.ANT, frame) else Probe.No
        }

        // —— 嘉佰达 JBD：DD | CMD(03/04/05) | 状态 | LEN | data(LEN) | crcH crcL | 77，整帧 = LEN + 7
        if (b0 == 0xDD) {
            if (i + 1 >= len) return Probe.WaitMore
            val cmd = buf[i + 1].toInt() and 0xFF
            if (cmd != 0x03 && cmd != 0x04 && cmd != 0x05) return Probe.No
            if (i + 4 > len) return Probe.WaitMore
            val total = 4 + (buf[i + 3].toInt() and 0xFF) + 3
            if (i + total > len) return Probe.WaitMore
            val frame = buf.copyOfRange(i, i + total)
            return if (BmsCompat.jbdSumOk(frame)) Probe.Match(BmsCompat.Kind.JBD, frame) else Probe.No
        }

        // —— 极空 JK：55 AA EB 90，整帧固定 300 字节，校验 = 前 299 字节和 & 0xFF == f[299]
        if (b0 == 0x55) {
            val head = intArrayOf(0x55, 0xAA, 0xEB, 0x90)
            var n = 0
            while (n < 4 && i + n < len && (buf[i + n].toInt() and 0xFF) == head[n]) n++
            if (n == 0) return Probe.No
            if (n < 4) return if (i + n == len) Probe.WaitMore else Probe.No   // 帧头被块尾截断
            if (i + JK_FRAME > len) return Probe.WaitMore
            val frame = buf.copyOfRange(i, i + JK_FRAME)
            return if (BmsCompat.jkSumOk(frame, JK_FRAME)) Probe.Match(BmsCompat.Kind.JK, frame) else Probe.No
        }

        return Probe.No
    }

    private fun dropFront(n: Int) {
        if (n <= 0) return
        if (n >= len) { len = 0; waitAt = -1; return }
        System.arraycopy(buf, n, buf, 0, len - n)
        len -= n
        if (waitAt >= 0) waitAt = if (waitAt - n >= 0) waitAt - n else -1
    }

    companion object {
        /** 极空 JK 实时帧整帧长度（CRC 固定在 f[299]，官方注释「Even if the frame is 320 bytes long the CRC is at position 300」） */
        const val JK_FRAME = 300

        /** 一个候选帧头等后续字节的最长时间：超过就认为帧头是假的，跳过 1 字节重新同步 */
        const val WAIT_TIMEOUT_MS = 3_000L
    }
}