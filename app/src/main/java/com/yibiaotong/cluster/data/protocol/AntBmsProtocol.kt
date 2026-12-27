package com.yibiaotong.cluster.data.protocol

/**
 * 蚂蚁保护板（ANT-BLE 系列）协议：7E | A1 | cmd | 00 00 | len | payload | CRC16(低,高) | AA 55
 *
 * - CRC：CRC-16/MODBUS（初值 0xFFFF，多项式 0xA001），覆盖范围 = 前缀第 2 字节到载荷末尾；
 * - 应答命令字 = 请求命令字 + 0x10（发 01 → 回 11）；
 * - 0x11 复合帧（本机 178 字节）的字段偏移已在实车 20 串电池上逐项核对，见项目《协议速查》。
 *
 * 未定位到可信位置的字段（剩余容量 / 额定容量 / 循环次数）一律返回 null，界面显示 `--`。
 */
object AntBmsProtocol {

    /** 官方 App 的握手/实时数据轮询帧（0x01），实测必须每 1000ms 重发，设备只在被问时回一帧 */
    const val POLL_HEX = "7EA1010000F55862AA55"

    fun crc16(d: ByteArray, off: Int, len: Int): Int {
        var c = 0xFFFF
        for (i in 0 until len) {
            c = c xor (d[off + i].toInt() and 0xFF)
            for (k in 0 until 8) {
                c = if (c and 1 != 0) (c shr 1) xor 0xA001 else c shr 1
            }
        }
        return c and 0xFFFF
    }

    fun build(prefixHex: String, bodyHex: String): ByteArray {
        val body = bodyHex.replace(" ", "")
        val seedHex = prefixHex.substring(2, 4) + body
        val seed = seedHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val c = crc16(seed, 0, seed.size)
        val full = prefixHex + body + String.format("%02X%02X", c and 0xFF, (c shr 8) and 0xFF) + "AA55"
        return full.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }

    /** 在一段缓冲里切出完整帧，返回（帧列表, 已消费字节数） */
    fun extract(buf: ByteArray, n: Int): Pair<List<ByteArray>, Int> {
        val out = ArrayList<ByteArray>()
        var i = 0
        while (i < n) {
            if ((buf[i].toInt() and 0xFF) != 0x7E) {
                i++
                continue
            }
            var end = -1
            var j = i + 4
            while (j + 1 < n) {
                if ((buf[j].toInt() and 0xFF) == 0xAA && (buf[j + 1].toInt() and 0xFF) == 0x55) {
                    end = j + 2
                    break
                }
                j++
            }
            if (end < 0) break
            out.add(buf.copyOfRange(i, end))
            i = end
        }
        return out to i
    }

    fun crcOk(frame: ByteArray): Boolean {
        val len = frame.size
        if (len < 8) return false
        val crc = crc16(frame, 1, len - 5)
        val got = ((frame[len - 3].toInt() and 0xFF) shl 8) or (frame[len - 4].toInt() and 0xFF)
        return crc == got
    }

    /** 0x11 复合帧解析结果 */
    data class Snapshot(
        val cellCount: Int,
        val cellsVolt: List<Double>,
        val tempsC: List<Int>,
        val totalVolt: Double,
        val currentAmp: Double,
        val socPercent: Int,
        val fullPercent: Int?,
        val chargeMos: Boolean?,
        val dischargeMos: Boolean?,
        val alarmBits: Int?,
        val diffMv: Int?,
        val avgCellVolt: Double?,
        val deviceId: String?,
        /** 化学体系（0x11 帧 P+60 u16 → [chemName]），1 三元锂 / 2 磷酸铁锂 / 3 钛酸锂 / 4 钠电 / 5 磷酸锰铁锂 */
        val chemCode: Int? = null,
        val chem: String? = null,
        /** 保护板自报 SOH（P+10 i16，0~100） */
        val sohPercent: Int? = null,
        /** 额定容量 Ah（P+16 u32 ×1e-6） */
        val totalAh: Double? = null,
        /** 剩余容量 Ah（P+20 u32 ×1e-6） */
        val remainAh: Double? = null,
        /** 均衡状态字（P+14 u8，4 = 正在均衡） */
        val balState: Int? = null,
        /** 均衡位图（P+36 u32，非 0 才有） */
        val balanceBits: Long? = null,
        /** 循环次数（ANT 0x11 无可信偏移 → 恒 null；JBD f[12] / 极空 u32le(f,182) 才有） */
        val cycles: Int? = null,
        /** 本帧是否带可信电流（JBD 0x04 单体帧 / 通用扫描 → false，界面保留上一个电流值） */
        val hasCurrent: Boolean = true
    )

    /**
     * 化学体系代码 → 名称。
     * 依据：小O BMS 1.2.267 `Protocol.antChem(int)` 反汇编（smali 0x324588）：
     * 1→三元锂、2→磷酸铁锂、3→钛酸锂、4→钠电、5→磷酸锰铁锂，其余返回空串（空 → null，不猜）。
     */
    fun chemName(code: Int): String? = when (code) {
        1 -> "三元锂"
        2 -> "磷酸铁锂"
        3 -> "钛酸锂"
        4 -> "钠电"
        5 -> "磷酸锰铁锂"
        else -> null
    }

    private fun u16(f: ByteArray, i: Int): Int =
        (f[i].toInt() and 0xFF) or ((f[i + 1].toInt() and 0xFF) shl 8)

    private fun i16(f: ByteArray, i: Int): Int = u16(f, i).toShort().toInt()

    private fun u32(f: ByteArray, i: Int): Long =
        (f[i].toLong() and 0xFF) or ((f[i + 1].toLong() and 0xFF) shl 8) or
            ((f[i + 2].toLong() and 0xFF) shl 16) or ((f[i + 3].toLong() and 0xFF) shl 24)

    /**
     * 解析 0x11 复合帧；帧不成立（偏移对不上、单体电压超范围）返回 null，
     * 不做「大概能读」的兜底——宁可显示 --，也不给假数据。
     *
     * 帧内布局（与小O BMS 1.2.267 `Protocol.parseAnt` 反汇编逐项对齐）：
     *   f[9]            = 单体串数 N（1..32）
     *   f[8]            = 温度探针数 T（0..16）
     *   f[34 .. 34+2N)  = N 个单体电压，u16 小端，mV
     *   其后 2T 字节   = T 个温度，i16 小端，℃
     *   P = 34+2N+2T    = 尾部块起点：
     *     P+0  i16 MOS 温度；P+2 i16 均衡温度；P+4 u16 总压×0.01V；P+6 i16 电流×0.1A（放电为负）；
     *     P+8  i16 SOC；P+10 i16 SOH；P+12 u8 放电 MOS；P+13 u8 充电 MOS；P+14 u8 均衡状态；
     *     P+16 u32 额定容量×1e-6 Ah；P+20 u32 剩余容量×1e-6 Ah；P+36 u32 均衡位图；P+60 u16 化学体系代码
     * 注：P+12/P+13 的「放/充 MOS」顺序按小O 反汇编记（P+12=放电、P+13=充电），与 1.0 速查里写作「充/放」的旧注释相反，待实车核一次。
     */
    fun parse(f: ByteArray): Snapshot? {
        if (f.size < 140 || (f[0].toInt() and 0xFF) != 0x7E) return null
        val cells = f[9].toInt() and 0xFF
        if (cells !in 1..32) return null
        val tempN = f[8].toInt() and 0xFF
        if (tempN !in 0..16) return null
        val tOff = 34 + cells * 2
        val p = tOff + tempN * 2
        if (p + 24 > f.size) return null

        val cellVolts = ArrayList<Double>(cells)
        var sumMv = 0
        for (k in 0 until cells) {
            val mv = u16(f, 34 + 2 * k)
            if (mv < 500 || mv > 5000) return null
            cellVolts.add(mv / 1000.0)
            sumMv += mv
        }
        val voltRaw = u16(f, p + 4)
        if (voltRaw < 1000 || voltRaw > 12000) return null
        // 单体合计(mV→0.01V) 与总压字段必须自洽（差 >3V 判为错帧）
        if (kotlin.math.abs(sumMv / 10.0 - voltRaw) > 300) return null

        val mosTRaw = i16(f, p)
        val balTRaw = i16(f, p + 2)
        if (mosTRaw !in -60..120 || balTRaw !in -60..120) return null

        val temps = ArrayList<Int>(tempN + 2)
        for (k in 0 until tempN) {
            val v = i16(f, tOff + 2 * k)
            if (v in -60..120) temps.add(v)
        }
        temps.add(mosTRaw)
        temps.add(balTRaw)

        val socRaw = i16(f, p + 8)
        if (socRaw !in 0..100) return null
        val curRaw = i16(f, p + 6)
        val curA = curRaw / 10.0
        if (kotlin.math.abs(curA) >= 600.0) return null
        val sohRaw = i16(f, p + 10)
        val soh = if (sohRaw in 1..100) sohRaw else null

        val dischargeMos = (f[p + 12].toInt() and 0xFF) != 0
        val chargeMos = (f[p + 13].toInt() and 0xFF) != 0
        val balState = f[p + 14].toInt() and 0xFF

        val totalAh: Double? = u32(f, p + 16).let { if (it > 500_000) it * 1e-6 else 0.0 }
            .let { if (it > 0.5 && it < 2000.0) it else null }
        val remainAh: Double? = u32(f, p + 20).let { it * 1e-6 }
            .let { if (it >= 0.0 && it < 2000.0) it else null }

        var balanceBits: Long? = null
        if (p + 40 <= f.size) {
            val bb = u32(f, p + 36)
            if (bb != 0L) balanceBits = bb
        }
        var chemCode: Int? = null
        var chem: String? = null
        if (p + 62 <= f.size) {
            val code = u16(f, p + 60)
            val name = chemName(code)
            if (name != null) { chemCode = code; chem = name }
        }

        var diffMv: Int? = null
        var avgVolt: Double? = null
        var devId: String? = null
        val bOff = tOff + 46
        if (bOff + 20 <= f.size) {
            // 逐条照 1.0 AntV2.parseComposite 的 blockOk：最高/最低的 mV 与序号都要和单体数组对得上才采信
            val mx = cellVolts.maxOf { it } * 1000.0
            val mn = cellVolts.minOf { it } * 1000.0
            val mxI = cellVolts.indexOfFirst { it * 1000.0 == mx } + 1
            val mnI = cellVolts.indexOfFirst { it * 1000.0 == mn } + 1
            val fMax = u16(f, bOff + 2)
            val fMaxI = u16(f, bOff + 4)
            val fMin = u16(f, bOff + 6)
            val fMinI = u16(f, bOff + 8)
            val d = u16(f, bOff + 10)
            val avg = u16(f, bOff + 12)
            val ok = kotlin.math.abs(fMax - mx) <= 2 && kotlin.math.abs(fMin - mn) <= 2 &&
                fMaxI == mxI && fMinI == mnI && kotlin.math.abs(d - (mx - mn)) <= 2
            if (ok) {
                diffMv = d
                avgVolt = avg / 1000.0
            }
            val dOff = bOff + 20
            if (dOff + 20 <= f.size) {
                devId = (0 until 4).joinToString("") { String.format("%02X", f[dOff + 2 + it].toInt() and 0xFF) }
            }
        }

        return Snapshot(
            cellCount = cells,
            cellsVolt = cellVolts,
            tempsC = temps,
            totalVolt = voltRaw / 100.0,
            currentAmp = curA,
            socPercent = socRaw,
            fullPercent = if (soh != null) soh else null,
            chargeMos = chargeMos,
            dischargeMos = dischargeMos,
            alarmBits = null,
            diffMv = diffMv,
            avgCellVolt = avgVolt,
            deviceId = devId,
            chemCode = chemCode,
            chem = chem,
            sohPercent = soh,
            totalAh = totalAh,
            remainAh = remainAh,
            balState = balState,
            balanceBits = balanceBits
        )
    }
}
