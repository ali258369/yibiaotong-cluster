package com.yibiaotong.cluster.data.protocol

/**
 * 凌博（Lingbo）控制器串口帧协议：AA 55 | LEN | CMD+DATA | SUM
 *
 * 帧结构、命令字、字段偏移全部来自官方 App「凌博智控 2026.1020.1314.73」
 * libLingbo_Gui_Mobile_V2_arm64-v8a.so 的反汇编（ControllerLogic::parseBuffer、
 * FOCMotorParameter::ParseFOCMonitor），已在实车上逐项核对过（见项目《协议速查》）。
 *
 * 这里只做「纯字节 → 数值」的事，不碰蓝牙、不碰 UI，方便单元测试。
 */
object LingboProtocol {

    const val HEAD0 = 0xAA
    const val HEAD1 = 0x55

    /** 读 FOC 监控：0x22 → 完整帧 AA 55 02 22 23 */
    val FOC_QUERY: ByteArray = build(0x22, ByteArray(0))

    /** 组帧：SUM = 帧头到载荷末逐字节累加的低 8 位 */
    fun build(cmd: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        val f = ByteArray(len + 3)
        f[0] = HEAD0.toByte()
        f[1] = HEAD1.toByte()
        f[2] = len.toByte()
        f[3] = cmd.toByte()
        payload.copyInto(f, 4)
        var sum = 0
        for (i in 0 until f.size - 1) sum += f[i].toInt() and 0xFF
        f[f.size - 1] = (sum and 0xFF).toByte()
        return f
    }

    data class Frame(val cmd: Int, val payload: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is Frame && cmd == other.cmd && payload.contentEquals(other.payload)
        override fun hashCode(): Int = 31 * cmd + payload.contentHashCode()
    }

    /**
     * 从字节流里按帧头同步、校验、切帧。
     * @return 解析出的帧；未成帧的尾巴通过 [tailOffset] 告知调用方保留多少字节
     */
    fun parseStream(buf: ByteArray, length: Int): Pair<List<Frame>, Int> {
        val out = ArrayList<Frame>()
        var i = 0
        var consumed = 0
        while (i + 2 < length) {
            if ((buf[i].toInt() and 0xFF) != HEAD0 || (buf[i + 1].toInt() and 0xFF) != HEAD1) {
                i++
                continue
            }
            val flen = buf[i + 2].toInt() and 0xFF
            if (flen < 2 || flen > 250) {
                i += 2
                continue
            }
            val total = flen + 3
            if (i + total > length) break
            var sum = 0
            for (k in 0 until total - 1) sum += buf[i + k].toInt() and 0xFF
            if ((sum and 0xFF) != (buf[i + total - 1].toInt() and 0xFF)) {
                i++
                continue
            }
            val payload = buf.copyOfRange(i + 4, i + total - 1)
            out.add(Frame(buf[i + 3].toInt() and 0xFF, payload))
            i += total
            consumed = i
        }
        return out to consumed
    }

    /** 0x62（读 FOC 监控的应答）解析结果；读不到的字段保持 null，绝不填 0 假装正常 */
    data class FocMonitor(
        val rpm: Int? = null,
        val rawVolt: Int? = null,
        val rawAmp: Int? = null,
        val ecuTemp: Int? = null,
        val motorTemp: Int? = null,
        val faultBits: Long? = null,
        val throttleRaw: Int? = null,
        /** 1.0 的 thrPct：payload +0x16 u8，官方 ParseFOCMonitor 转把百分比 */
        val thrPct: Int? = null,
        val stateWord1: Int? = null,
        val stateWord2: Int? = null
    )

    fun decodeFoc(data: ByteArray): FocMonitor? {
        if (data.size < 4) return null
        fun u16At(i: Int): Int? =
            if (i + 1 < data.size) (data[i].toInt() and 0xFF) or ((data[i + 1].toInt() and 0xFF) shl 8) else null
        fun s16At(i: Int): Int? = u16At(i)?.let { if (it > 32767) it - 65536 else it }
        fun u32At(i: Int): Long? =
            if (i + 3 < data.size) ((data[i].toLong() and 0xFF) or ((data[i + 1].toLong() and 0xFF) shl 8) or
                ((data[i + 2].toLong() and 0xFF) shl 16) or ((data[i + 3].toLong() and 0xFF) shl 24)) else null

        val rpm = s16At(0)
        val ecu = u16At(0x0a)?.takeIf { it in 0..200 }
        val mot = u16At(0x0c)?.takeIf { it in 0..250 }
        return FocMonitor(
            rpm = rpm?.takeIf { kotlin.math.abs(it) <= 20000 },
            rawVolt = u16At(0x06)?.takeIf { it > 0 },
            rawAmp = s16At(0x08),
            ecuTemp = ecu,
            motorTemp = mot,
            faultBits = u32At(0x0e),
            throttleRaw = u16At(0x12),
            thrPct = data.getOrNull(0x16)?.toInt()?.and(0xFF),
            stateWord1 = u16At(0x14),
            stateWord2 = data.getOrNull(0x17)?.toInt()?.and(0xFF)
        )
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString(" ") { String.format("%02X", it.toInt() and 0xFF) }
}
