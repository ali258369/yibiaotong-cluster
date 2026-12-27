package com.yibiaotong.cluster.data.protocol

import kotlin.math.abs

/**
 * 多协议 BMS 兼容层。
 *
 * 依据：小O BMS 1.2.267（com.oo.antbms）`Protocol` 类的 dexdump 反汇编
 * （/tmp/antbms/protocol.txt），逐方法对照：
 *  · `parseAnt`        → 本项目 `AntBmsProtocol.parse`（已在实车 20 串上核过）
 *  · `parseJbd`        → 本文件 `parseJbd`（0x03 基本信息帧 / 0x04 单体帧）
 *  · `parseJk` + `parseJkLive` → 本文件 `parseJk`（55 AA EB 90 实时帧，jkMajor ≥ 11 的标准布局）
 *  · `parseDaly` + `parseDalyD2` → 本文件 `parseDaly`（D2 03 … 0x94/0x95 帧）
 *  · `parseModbus` / `parseFm` / `parseGeneric` → 本文件 `parseGeneric`（scanCells 通用扫描单体）
 *  · `jkCmd` / `allCmds` / `modbusCmd` → 本文件 `pollFrames`
 *
 * 原则：字段偏移拿不到可信依据的一律不猜 —— 解析不出来就返回 null，界面显示 `--`。
 */
object BmsCompat {

    /** 协议族（写法取自小O `protoLabel`：蚂蚁 ANT / 嘉佰达 JBD / 极空 JK / 达锂 DALY / 彦阳 YANYANG / Modbus / 弗铭 FM） */
    enum class Kind(val label: String) {
        NONE("未识别"),
        ANT("蚂蚁 ANT"),
        JBD("嘉佰达 JBD"),
        JK("极空 JK"),
        DALY("达锂 DALY"),
        YANYANG("彦阳 YANYANG"),
        MODBUS("Modbus"),
        FM("弗铭 FM"),
        GENERIC("通用识别"),
    }

    /** 当前锁定的协议族（收到能认的帧后自动升级；界面显示用） */
    @Volatile
    var active: Kind = Kind.NONE
        private set

    /** 本次连接里已收到过的协议族（用于多板混接时不清零） */
    @Volatile
    var locked: Kind = Kind.NONE
        private set

    val label: String get() = active.label

    fun reset() {
        active = Kind.NONE
        locked = Kind.NONE
        yy = YyState()
    }

    // ------------------------------------------------------------------ 彦阳 YANYANG / 弗铭 FM

    /**
     * 彦阳（弗铭同族）的跨帧累积状态。
     * 依据 `Protocol.parseYanyang` 用到的实例字段：yySlave / yyCellNum / yyThermalOk /
     * yyMosSensors / yyBatterySensors / yyBalanceSensors / yyRawCurrent / yyCurState /
     * yyMbsProto / yyVerSeen。这套协议把数据拆在不同帧里发（0xA0 主数据、0x9E 版本与总压电流、
     * 0x54 第 18 串之后的单体、0x2C 均衡位图），所以必须把前几帧的结果留着合并，不能一帧一清。
     */
    private class YyState {
        var slave = 1
        var cellNum = 0
        var thermalOk = false
        var mosSensors = 0
        var batSensors = 0
        var balSensors = 0
        var rawCurrent = 0.0
        var curState = 0
        var verSeen = false
        var totalV = 0.0
        var soc = -1
        var soh: Int? = null
        var totalAh: Double? = null
        var remainAh: Double? = null
        var cycles: Int? = null
        var chargeMos: Boolean? = null
        var dischargeMos: Boolean? = null
        var balBits: Long? = null
        var staticBalMv = 0
        val cells = arrayOfNulls<Double>(25)
        val temps = ArrayList<Int>(8)
    }

    private var yy = YyState()

    /**
     * 彦阳 / 弗铭解析。依据 `Protocol.parseYanyang`（0x322c5c 起）逐分支：
     *  · 前置：帧长 ≥ 8 且 f[1] == 0x83（-125），f[2] 是命令字，f[0] 是从机地址；
     *  · cmd 2：f[0] ∈ 1…247 → 记从机地址（无数据）；
     *  · cmd 8：帧长 ≥ 12 且 u32le(f,3) == 0x4D444253（"SBMD"）→ 版本已确认；
     *  · cmd 0x5E：帧长 ≥ 99；f[15] = 串数（1…25）、f[16] ≤ 4；总压 = u32be(f,25) mV（1000…200000）；
     *    单体 = u16be(f, 47+2i) mV（i < min(串数, 18)，500…6000）；温度取 f[84]/f[83]/f[86]/f[85]，值 −40 ℃；
     *    电流 = s16be(f,29) / 100 A；
     *  · cmd 0x54：帧长 ≥ 89；第 18 串之后的单体 = u16be(f, 43+2(i−18))；
     *  · cmd 0x2C：帧长 ≥ 47；均衡位图 = i32be(f,43)；
     *  · cmd 0x9E：帧长 ≥ 163；u32le(f,47) 校验 "SBMD"；f[151] = 串数、f[106] = 电池温度探针数、
     *    f[107] = MOS 探针数、f[108] = 均衡探针数；f[5..8] 四位型号 → `yyThermalOk`；
     *    总压 = i32le(f,153) mV（1000…200000）；电流 = i32le(f,157) / 100 A；
     *  · cmd 0xA0：帧长 ≥ 165；单体 = u16le(f, 5+2i) mV（0/20/35/36/&gt;5000 视为空位）；
     *    温度 f[67]（MOS）/ f[68]（均衡）/ f[69+k]（电池）；SOC = f[83]、SOH = f[84]；
     *    额定容量 = u16le(f,79)/10、剩余容量 = u16le(f,81)/10、循环 = f[98]；
     *    u32le(f,147)：bit0 放电 MOS、bit1 充电 MOS、bit26-27 电流方向；均衡位图 = u32le(f,121)。
     *
     * 电流符号：小O 的 curState 1 = 充电（取 −|I|）、2 = 放电（取 +|I|）；
     * 本 App 与 ANT 一致按「放电为负」显示，所以这里把符号翻过来。
     */
    private fun parseYy(f: ByteArray): AntBmsProtocol.Snapshot? {
        if (f.size < 8 || u8(f, 1) != 0x83) return null
        val st = yy
        when (u8(f, 2)) {
            2 -> {
                val slave = u8(f, 0)
                if (slave in 1..247) st.slave = slave
                return null
            }
            8 -> {
                if (f.size >= 12 && u32le(f, 3) == 0x4D444253L) st.verSeen = true
                return null
            }
            0x5E -> {
                if (f.size < 99) return null
                val n = u8(f, 15)
                if (n !in 1..25) return null
                val mv = u32be(f, 25)
                if (mv < 1000 || mv > 200_000) return null
                st.cellNum = n
                st.totalV = mv / 1000.0
                for (i in 0 until minOf(n, 18)) {
                    val v = u16be(f, 47 + 2 * i)
                    st.cells[i] = if (v in 500..6000) v / 1000.0 else 0.0
                }
                st.temps.clear()
                for (off in intArrayOf(84, 83, 86, 85)) {
                    val t = u8(f, off)
                    if (t in 1..127) st.temps.add(t - 40)
                }
                st.rawCurrent = i16be(f, 29) / 100.0
            }
            0x54 -> {
                if (f.size < 89) return null
                val n = if (st.cellNum > 0) st.cellNum else 25
                for (i in 18 until minOf(n, 25)) {
                    val v = u16be(f, 43 + 2 * (i - 18))
                    st.cells[i] = if (v in 500..6000) v / 1000.0 else 0.0
                }
            }
            0x2C -> {
                if (f.size < 47) return null
                st.balBits = i32be(f, 43).toLong()
            }
            0x9E -> {
                if (f.size < 163) return null
                if (u32le(f, 47) != 0x4D444253L) return null
                val n = u8(f, 151)
                if (n !in 1..25) return null
                st.cellNum = n
                st.batSensors = minOf(u8(f, 106), 8)
                st.mosSensors = u8(f, 107)
                st.balSensors = u8(f, 108)
                val model = String.format(
                    "%02X%02X%02X%02X", u8(f, 5), u8(f, 6), u8(f, 7), u8(f, 8)
                )
                // 小O：型号属于这 6 个值时温度不走 f[67..] 那套偏移（yyThermalOk）
                st.thermalOk = model == "0001" || model == "5948" || model == "0008" ||
                    model == "0009" || model == "000A" || model == "010A"
                val mv = i32le(f, 153)
                if (mv in 1000..200_000) st.totalV = mv / 1000.0
                st.rawCurrent = i32le(f, 157) / 100.0
            }
            0xA0 -> {
                if (f.size < 165) return null
                val n = st.cellNum
                if (n !in 1..25) return null
                for (i in 0 until n) {
                    val v = u16le(f, 5 + 2 * i)
                    // 小O 把 0 / 20 / 35 / 36 / >5000 都当空位
                    st.cells[i] = if (v in 500..5000 && v != 20 && v != 35 && v != 36) v / 1000.0 else 0.0
                }
                st.temps.clear()
                if (!st.thermalOk) {
                    if (st.mosSensors > 0) {
                        val t = u8(f, 67)
                        if (t != 0 && t != 166) st.temps.add(t - 40)
                    }
                    if (st.balSensors > 0) {
                        val t = u8(f, 68)
                        if (t != 0 && t != 166) st.temps.add(t - 40)
                    }
                    for (k in 0 until st.batSensors) {
                        val t = u8(f, 69 + k)
                        if (t != 0 && t != 166) st.temps.add(t - 40)
                    }
                }
                val soc = u8(f, 83)
                st.soc = if (soc <= 100) soc else -1
                val soh = u8(f, 84)
                st.soh = if (soh in 1..100) soh else null
                st.totalAh = u16le(f, 79) / 10.0
                st.remainAh = u16le(f, 81) / 10.0
                st.cycles = u8(f, 98)
                val bits = u32le(f, 147)
                st.dischargeMos = (bits and 1L) != 0L
                st.chargeMos = (bits and 2L) != 0L
                st.curState = ((bits shr 26) and 3L).toInt()
                st.balBits = u32le(f, 121)
                st.staticBalMv = i16le(f, 125)
            }
            else -> return null
        }

        val cells = ArrayList<Double>(25)
        var sum = 0.0
        for (i in 0 until 25) {
            val v = st.cells[i] ?: continue
            if (v > 0.1) { cells.add(v); sum += v }
        }
        if (cells.isEmpty()) return null
        val total = if (st.totalV in 3.0..200.0) st.totalV else sum
        val amp = when (st.curState) {
            1 -> abs(st.rawCurrent)     // 充电 → 本 App 记正
            2 -> -abs(st.rawCurrent)    // 放电 → 本 App 记负
            else -> st.rawCurrent
        }
        return AntBmsProtocol.Snapshot(
            cellCount = cells.size,
            cellsVolt = cells,
            tempsC = ArrayList(st.temps),
            totalVolt = total,
            currentAmp = amp,
            socPercent = st.soc,
            fullPercent = st.soh,
            chargeMos = st.chargeMos,
            dischargeMos = st.dischargeMos,
            alarmBits = null,
            diffMv = null,
            avgCellVolt = null,
            deviceId = null,
            sohPercent = st.soh,
            totalAh = st.totalAh?.takeIf { it > 0.0 && it < 10_000.0 },
            remainAh = st.remainAh?.takeIf { it >= 0.0 && it < 10_000.0 },
            balState = if ((st.balBits ?: 0L) != 0L) 4 else 0,
            balanceBits = st.balBits?.takeIf { it != 0L },
            cycles = st.cycles,
            hasCurrent = st.curState != 0
        )
    }

    // ------------------------------------------------------------------ 字节工具

    private fun u8(f: ByteArray, i: Int) = f[i].toInt() and 0xFF
    private fun u16be(f: ByteArray, i: Int) = (u8(f, i) shl 8) or u8(f, i + 1)
    private fun u16le(f: ByteArray, i: Int) = u8(f, i) or (u8(f, i + 1) shl 8)
    private fun i16be(f: ByteArray, i: Int) = u16be(f, i).toShort().toInt()
    private fun i16le(f: ByteArray, i: Int) = u16le(f, i).toShort().toInt()
    private fun u32le(f: ByteArray, i: Int): Long =
        (u8(f, i).toLong()) or (u8(f, i + 1).toLong() shl 8) or
            (u8(f, i + 2).toLong() shl 16) or (u8(f, i + 3).toLong() shl 24)
    private fun i32le(f: ByteArray, i: Int): Int =
        u8(f, i) or (u8(f, i + 1) shl 8) or (u8(f, i + 2) shl 16) or (u8(f, i + 3) shl 24)
    private fun u32be(f: ByteArray, i: Int): Long =
        (u8(f, i).toLong() shl 24) or (u8(f, i + 1).toLong() shl 16) or
            (u8(f, i + 2).toLong() shl 8) or u8(f, i + 3).toLong()
    private fun i32be(f: ByteArray, i: Int): Int = u32be(f, i).toInt()

    fun hex(s: String): ByteArray =
        s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    // ------------------------------------------------------------------ 识别

    /**
     * 帧头识别（依据 `Protocol.consume` 的分派条件 / 各 parse 方法自己校验的首字节）：
     *  · 7E A1 …            → ANT
     *  · DD …  77           → JBD（f[1] = 0x03 / 0x04）
     *  · D2 03 …            → DALY（Modbus 封装，f[2] = 0x94 / 0x95）
     *  · 55 AA EB 90 …      → 极空 JK（`hasJkHeader`）
     *  · f[1] = 0x83        → 彦阳 YANYANG（`parseYanyang` 第一件事就是校验 f[1] == -125 = 0x83）
     * 弗铭 FM 的帧与彦阳同族（`parseFm` 直接调 `parseYanyang`，只换显示名），
     * 帧本身分不出来，所以识别一律给 YANYANG；要显示成「弗铭 FM」得靠设备名（`brandFromName` 的 FM 关键字）。
     */
    fun detect(f: ByteArray): Kind? {
        if (f.size < 4) return null
        val b0 = u8(f, 0); val b1 = u8(f, 1)
        return when {
            b0 == 0x7E && b1 == 0xA1 -> Kind.ANT
            b0 == 0xDD && (b1 == 0x03 || b1 == 0x04 || b1 == 0x05) && u8(f, f.size - 1) == 0x77 -> Kind.JBD
            b0 == 0xD2 && b1 == 0x03 -> Kind.DALY
            b0 == 0x55 && b1 == 0xAA && f.size > 5 && u8(f, 2) == 0xEB && u8(f, 3) == 0x90 -> Kind.JK
            b1 == 0x83 && f.size >= 8 -> Kind.YANYANG
            else -> null
        }
    }

    /** 把一帧交给对应的解析器；认不出/解析不成立都返回 null（不猜） */
    fun parse(f: ByteArray, kindHint: Kind? = null): AntBmsProtocol.Snapshot? {
        val k = kindHint ?: detect(f) ?: return null
        val snap = when (k) {
            Kind.ANT -> if (AntBmsProtocol.crcOk(f)) AntBmsProtocol.parse(f) else null
            Kind.JBD -> parseJbd(f)
            Kind.JK -> parseJk(f)
            Kind.DALY -> parseDaly(f)
            Kind.YANYANG, Kind.FM -> parseYy(f)
            Kind.MODBUS, Kind.GENERIC -> parseGeneric(f, 0, true)
            Kind.NONE -> null
        }
        if (snap != null) {
            active = k
            locked = k
        }
        return snap
    }

    // ------------------------------------------------------------------ 轮询命令

    /**
     * 每个协议族的轮询帧（出处见各行注释）。JBD 两帧交替发：
     *  · DD A5 03 00 FF FD 77  读基本信息（小O `allCmds()` 第 5 项 + 嘉佰达官方通用协议 §3.1 示例，逐字节一致）
     *  · DD A5 04 00 FF FC 77  读单体电压（嘉佰达官方通用协议 §3.2 原文「Host sends: DD A5 04 00 FF FC 77」）
     *
     * 校验规则（官方规范 §1 帧结构）：校验范围 = 命令码 + 长度字节 + 数据字节（即 f[2..n-4]），
     * 校验值 = 0x10000 - 和，大端两字节，后跟 0x77。
     *  · 03：0x10000 - 0x0003 = 0xFFFD ✓（本机实测板子认这个帧并正常回包）
     *  · 04：0x10000 - 0x0004 = 0xFFFC —— alpha71 及之前这里错写成 FF FD（照抄了 03 的校验），
     *    板子回 `DD 04 80 00 FF 80 77`（status=0x80 失败），所以单体电压一直读不到。
     */
    fun pollFrames(kind: Kind): List<ByteArray> = when (kind) {
        Kind.ANT -> listOf(hex(AntBmsProtocol.POLL_HEX))
        Kind.JBD -> listOf(hex("DDA50300FFFD77"), hex("DDA50400FFFC77"))
        // 极空：jkCmd(0x96) = AA 55 90 EB 96 + 14×00 + 校验(前 19 字节和 & 0xFF)
        Kind.JK -> listOf(jkCmd(0x96))
        // 彦阳/弗铭：小O `nextYyCmd()` 版本确认后的 6 帧轮转序列，从机地址默认 1（yySlave）
        Kind.YANYANG, Kind.FM -> listOf(
            yyCmd(1, 0xA0, 81), yyCmd(1, 0x3F, 4), yyCmd(1, 0x4F, 1),
            yyCmd(1, 0x50, 80), yyCmd(1, 0x01, 47), yyCmd(1, 0x30, 42)
        )
        // Modbus：小O `modbusCmd()` = 6 字节头 + MODBUS CRC16（低、高）
        Kind.MODBUS -> listOf(modbusCmd())
        else -> listOf(hex(AntBmsProtocol.POLL_HEX))
    }

    /**
     * 彦阳 Modbus-RTU 读请求帧：`[slave, 0x03, cmdHi, cmdLo, regHi, regLo, crcLo, crcHi]`。
     * 依据 `Protocol.yyCmd(III)` 反汇编（0x320bcc）：第 0 字节 = slave，第 1 字节固定 0x03，
     * 第 2/3 字节 = 寄存器地址（大端），第 4/5 字节 = 读取数量（大端），
     * 最后两字节 = `crc16(buf, 6)` 的低字节在前。
     */
    fun yyCmd(slave: Int, cmd: Int, reg: Int): ByteArray {
        val b = byteArrayOf(
            (slave and 0xFF).toByte(), 0x03,
            ((cmd shr 8) and 0xFF).toByte(), (cmd and 0xFF).toByte(),
            ((reg shr 8) and 0xFF).toByte(), (reg and 0xFF).toByte(), 0, 0
        )
        val c = AntBmsProtocol.crc16(b, 0, 6)
        b[6] = (c and 0xFF).toByte()
        b[7] = ((c shr 8) and 0xFF).toByte()
        return b
    }

    /** 极空命令帧：AA 55 90 EB <cmd> 00×14 <sum>，sum = 前 19 字节累加 & 0xFF（小O `jkCmd(I)` 反汇编） */
    fun jkCmd(cmd: Int): ByteArray {
        val b = ByteArray(20)
        b[0] = 0xAA.toByte(); b[1] = 0x55; b[2] = 0x90.toByte(); b[3] = 0xEB.toByte(); b[4] = cmd.toByte()
        var s = 0
        for (i in 0 until 19) s += b[i].toInt() and 0xFF
        b[19] = (s and 0xFF).toByte()
        return b
    }

    /** Modbus 读请求：00 03 01 00 08 00 + CRC16（小O `modbusCmd()` 的 fill-array-data + crc16(buf,6)） */
    fun modbusCmd(): ByteArray {
        val b = byteArrayOf(0x00, 0x03, 0x01, 0x00, 0x08, 0x00, 0x00, 0x00)
        val c = AntBmsProtocol.crc16(b, 0, 6)
        b[6] = (c and 0xFF).toByte()
        b[7] = ((c shr 8) and 0xFF).toByte()
        return b
    }

    // ------------------------------------------------------------------ JBD（嘉佰达）

    /**
     * 嘉佰达 JBD 帧：DD | cmd | status | len | data… | crc | 77
     *
     * 0x04（单体）：`Protocol.parseJbd` 第一分支（0x321b4c 起）
     *   · len 必须偶数（`f[3] & 1` → 直接返回 null），N = len/2，1..64；
     *   · 单体从 f[4] 起，**大端** u16 × 0.001 → V；值 0 / 0xFFFF 视为无效位（写 0 且不计入有效数）；
     *   · 有效单体数为 0 → 返回 null；总压 = 有效单体之和。
     * 0x03（基本信息）：第二分支
     *   · 校验和（官方规范）：f[2..n-4] 累加，取 0x10000 - 和（16 位），大端写在 f[n-3..n-2]、f[n-1]=0x77；
     *     已用本机实收的两帧核对：`DD 03 … FA 5D 77` 与 `DD 04 80 00 FF 80 77` 都精确吻合。不通过直接丢弃；
     *   · 要求帧长 ≥ 27；status（f[2]）必须为 0x00（0x80 = 板子拒绝执行）；总压 = u16be(f,4) × 0.01 V；
     *   · 电流 = -s16be(f,6) × 系数（系数默认 0.01；串数 > 10 且 f[27+2T+4] 的 bit7 置位 → 0.1），|电流| < 2000 才采信；
     *   · 剩余容量 = u16be(f,8) × 0.01 Ah；额定容量 = u16be(f,10) × 0.01 Ah（≤0 或 >2000 → 不显示）；
     *   · 循环次数 = u16be(f,12)；
     *   · 均衡位图 = (u16be(f,18) << 16) | u16be(f,16)；
     *   · f[23] = SOC（≤100）、f[24] = MOS 状态（bit0 充电 / bit1 放电）、f[25] = 串数、f[26] = 温度个数 T；
     *   · 温度从 f[27] 起，T 个 u16be，(v - 2731) / 10 → ℃（开尔文 ×10）。
     */
    /**
     * 嘉佰达响应帧校验（官方通用协议帧结构，实测两帧吻合）：
     *   f[0]=0xDD，f[n-1]=0x77，f[n-3..n-2] = (0x10000 - Σ f[2..n-4]) 的大端 16 位。
     */
    fun jbdSumOk(f: ByteArray): Boolean {
        val n = f.size
        if (n < 6 || u8(f, 0) != 0xDD || u8(f, n - 1) != 0x77) return false
        var s = 0
        for (i in 2 until n - 3) s += u8(f, i)
        val expect = (-s) and 0xFFFF
        val got = (u8(f, n - 3) shl 8) or u8(f, n - 2)
        return expect == got
    }

    private fun parseJbd(f: ByteArray): AntBmsProtocol.Snapshot? {
        if (f.size < 8 || u8(f, 0) != 0xDD) return null
        if (!jbdSumOk(f)) return null
        val cmd = u8(f, 1)
        if (u8(f, 2) != 0x00) return null          // 0x80 = 板子拒绝执行（如校验错），不是数据帧
        if (cmd == 0x04) return parseJbdCells(f)
        if (cmd != 0x03 || f.size < 27) return null

        val packV = u16be(f, 4) * 0.01
        if (packV < 3.0 || packV > 200.0) return null

        val cellsN = u8(f, 25)
        val tempN = u8(f, 26)
        // 电流量程位：小O `parseJbd` 读的是 f[2T+27] 的 bit7（T=温度个数），置位则量程 0.1；不存在时按 0.01
        val rangeOff = 27 + 2 * tempN
        val coef = if (cellsN > 10 && rangeOff < f.size && (u8(f, rangeOff) and 0x80) != 0) 0.1 else 0.01
        val curRaw = i16be(f, 6) * coef
        val current = if (abs(curRaw) < 2000.0) -curRaw else null

        val remainAh = u16be(f, 8) * 0.01
        val totalAh = u16be(f, 10) * 0.01
        val cycles = u16be(f, 12)
        val balBits = (u16be(f, 18).toLong() shl 16) or u16be(f, 16).toLong()

        val soc = u8(f, 23)
        if (soc > 100) return null
        val mos = u8(f, 24)

        val temps = ArrayList<Int>(tempN)
        for (k in 0 until tempN) {
            val i = 27 + 2 * k
            if (i + 1 >= f.size) break
            val c = ((u16be(f, i) - 2731) / 10.0)
            if (c > -40.0 && c < 120.0) temps.add(Math.round(c).toInt())
        }

        return AntBmsProtocol.Snapshot(
            cellCount = if (cellsN in 1..64) cellsN else 0,
            cellsVolt = emptyList(),          // 单体由 0x04 帧提供（本帧不含单体）
            tempsC = temps,
            totalVolt = packV,
            currentAmp = current ?: 0.0,
            socPercent = soc,
            fullPercent = null,
            chargeMos = (mos and 1) != 0,
            dischargeMos = (mos and 2) != 0,
            alarmBits = null,
            diffMv = null,
            avgCellVolt = null,
            deviceId = null,
            chemCode = null,
            chem = null,
            sohPercent = null,
            totalAh = if (totalAh > 0.0 && totalAh < 2000.0) totalAh else null,
            remainAh = if (remainAh >= 0.0 && remainAh < 2000.0) remainAh else null,
            balState = if (balBits != 0L) 4 else 0,
            balanceBits = if (balBits != 0L) balBits else null,
            cycles = cycles,
            hasCurrent = current != null
        )
    }

    private fun parseJbdCells(f: ByteArray): AntBmsProtocol.Snapshot? {
        if (f.size < 6) return null
        val len = u8(f, 3)
        if (len % 2 != 0 || len < 2) return null
        val n = len / 2
        if (n !in 1..64) return null
        val cells = ArrayList<Double>(n)
        var sum = 0.0
        var valid = 0
        for (k in 0 until n) {
            val i = 4 + 2 * k
            if (i + 1 >= f.size) break
            val mv = u16be(f, i)
            if (mv == 0 || mv == 0xFFFF) continue
            if (mv < 500 || mv > 5000) continue
            cells.add(mv / 1000.0)
            sum += mv / 1000.0
            valid++
        }
        if (valid == 0) return null
        return AntBmsProtocol.Snapshot(
            cellCount = n,
            cellsVolt = cells,
            tempsC = emptyList(),
            totalVolt = sum,                    // 小O 也是「有效单体之和」（仅当原总压 ≤1.0 且和 >3.0 时写入）
            currentAmp = 0.0,
            socPercent = -1,
            fullPercent = null,
            chargeMos = null,
            dischargeMos = null,
            alarmBits = null,
            diffMv = null,
            avgCellVolt = null,
            deviceId = null,
            hasCurrent = false
        )
    }

    // ------------------------------------------------------------------ 极空 JK

    /**
     * 极空（JK BMS）帧格式 —— 出处：极空官方 BLE 固件抓包 + 社区长期验证的开源实现
     * `syssi/esphome-jk-bms` 的 `components/jk_bms_ble/jk_bms_ble.cpp`（main 分支，2026-12 取），逐行对照：
     *
     *  **命令帧（20 字节，主机→BMS）**：AA 55 90 EB | 寄存器 | 长度 | 4 字节值 | 9×00 | 校验(前 19 字节和 & 0xFF)
     *   · 0x96 = COMMAND_CELL_INFO（实时数据，必须周期性重发当保活）
     *   · 0x97 = COMMAND_DEVICE_INFO（连上先问一次，回型号/固件版本）
     *   官方 `crc()` 就是逐字节无符号累加取低 8 位。
     *
     *  **应答帧（固定 300 字节，BMS→主机）**：55 AA EB 90 | 帧类型 | 帧计数器 | 数据… | CRC(前 299 字节和 & 0xFF)
     *   · 帧类型 f[4]：0x01 设置、0x02 实时数据、0x03 设备信息、0x05 日志簿
     *   · 官方注释原文：“Even if the frame is 320 bytes long the CRC is at position 300”
     *   · 一次 BLE 通知只有 20~512 字节，BMS 还会把 `AT\r\n` 与 20 字节 ACK 混进同一包
     *     → 必须按 55 AA EB 90 找帧头、攒满 300、校验通过，才是完整一帧。
     *
     *  **0x02 实时帧字段（JK02 协议，24S / 32S 两种布局）**：
     *   · 单体：`u16 小端 ×0.001 V`，**从 f[6] 起每 2 字节一串**；24S 共 24 串（6…54），
     *     32S 共 32 串（6…70）。这与 JK04 老协议（IEEE-754 float32 单体）不同，绝不能混。
     *   · 32S 布局：单体区以外的 4 字节字段整体后移 16 字节（官方 `offset = 16`，`cells = 24 + offset/2`）。
     *   · 其余字段（+off，off = 0 或 16）：54 使能位图、62 最高单体号、63 最低单体号、64 起 24/32 串内阻(u16)、
     *     114 线阻告警位图、**118 总压 u32 ×0.001 V**、122 功率、**126 电流 i32 ×0.001 A（正 = 充电）**、
     *     130/132 温度 1/2 i16 ×0.1 ℃、134 MOS 温度、138 均衡电流 i16、140 均衡动作(0关/1充/2放)、
     *     **141 SOC u8**、142 剩余容量 u32 ×0.001 Ah、146 额定容量 u32 ×0.001 Ah、150 循环次数 u32、
     *     154 循环容量、**158 SOH u8**、166 充电 MOS、167 放电 MOS。
     *   旧实现（alpha78 及以前照小O 反汇编）把单体当 u16 但基址/总压/电流/SOC 全用错位的 150/158/173/190，
     *   且不区分 24S/32S —— 这就是「极空连不上、连上也没数据」的直接原因之一。
     */
    private fun parseJk(raw: ByteArray): AntBmsProtocol.Snapshot? {
        if (raw.size < 300) return null
        if (u8(raw, 0) != 0x55 || u8(raw, 1) != 0xAA || u8(raw, 2) != 0xEB || u8(raw, 3) != 0x90) return null
        // 整帧 300 字节校验：前 299 字节和 & 0xFF == f[299]
        if (!jkSumOk(raw, 300)) return null
        // 0x01 设置帧 / 0x03 设备信息帧不含实时数据
        if (u8(raw, 4) != 0x02) return null
        // 两种布局各解一遍，选「单体全合法且单体之和 ≈ 总压」的那个
        val a = jkDecode(raw, 0)      // JK02_24S（16 串/20 串/24 串机型都是这一套）
        val b = jkDecode(raw, 16)     // JK02_32S
        val sa = if (a != null) jkScore(raw, 0) else -1.0
        val sb = if (b != null) jkScore(raw, 16) else -1.0
        return if (sa >= sb) a ?: b else b ?: a
    }

    /** 极空整帧校验：低 8 位累加（前 size-1 字节）== 第 size 字节 */
    fun jkSumOk(f: ByteArray, size: Int): Boolean {
        if (f.size < size) return false
        var s = 0
        for (i in 0 until size - 1) s += f[i].toInt() and 0xFF
        return (s and 0xFF) == (f[size - 1].toInt() and 0xFF)
    }

    /** 布局打分：单体之和与总压的贴合度（越大越可信）；单体区/总压不成立返回 -1 */
    private fun jkScore(f: ByteArray, off: Int): Double {
        val n = 24 + off / 2
        var sum = 0.0
        var cnt = 0
        for (i in 0 until n) {
            val v = u16le(f, 6 + 2 * i) / 1000.0
            if (v > 0.5 && v < 5.0) { sum += v; cnt++ }
        }
        val pack = u32le(f, 118 + off) / 1000.0
        if (cnt < 4 || pack < 3.0 || pack > 200.0) return -1.0
        return cnt - kotlin.math.abs(sum - pack) * 20.0
    }

    /** 按指定布局解一帧；单体/总压/电流不成立就返回 null（绝不猜） */
    private fun jkDecode(f: ByteArray, off: Int): AntBmsProtocol.Snapshot? {
        if (jkScore(f, off) < 0.0) return null
        val n = 24 + off / 2
        val cells = ArrayList<Double>(n)
        for (i in 0 until n) {
            val v = u16le(f, 6 + 2 * i) / 1000.0
            if (v > 0.5 && v < 5.0) cells.add(v)
        }
        if (cells.size < 4) return null
        val packV = u32le(f, 118 + off) / 1000.0
        val curA = i32le(f, 126 + off) / 1000.0
        if (abs(curA) >= 3000.0) return null
        val soc = u8(f, 141 + off)
        if (soc > 100) return null
        val sohRaw = u8(f, 158 + off)
        val remainAh = u32le(f, 142 + off) / 1000.0
        val totalAh = u32le(f, 146 + off) / 1000.0
        val cycles = u32le(f, 150 + off)
        val temps = ArrayList<Int>(3)
        for (o in intArrayOf(130, 132)) {
            val c = i16le(f, o + off) / 10.0
            if (c > -40.0 && c < 120.0) temps.add(Math.round(c).toInt())
        }
        return AntBmsProtocol.Snapshot(
            cellCount = cells.size,
            cellsVolt = cells,
            tempsC = temps,
            totalVolt = packV,
            currentAmp = curA,
            socPercent = soc,
            fullPercent = sohRaw.takeIf { it in 1..100 },
            chargeMos = u8(f, 166 + off) != 0,
            dischargeMos = u8(f, 167 + off) != 0,
            alarmBits = null,
            diffMv = null,
            avgCellVolt = null,
            deviceId = null,
            chemCode = null,
            chem = null,
            sohPercent = sohRaw.takeIf { it in 1..100 },
            totalAh = totalAh.takeIf { it > 0.0 && it < 10000.0 },
            remainAh = remainAh.takeIf { it >= 0.0 && it < 10000.0 },
            balState = if (u8(f, 140 + off) != 0) 4 else 0,
            balanceBits = null,
            cycles = cycles.takeIf { it in 0 until 1_000_000L }?.toInt(),
            hasCurrent = true
        )
    }

    // ------------------------------------------------------------------ 达锂 DALY

    /**
     * 达锂 DALY（D2 03 … 的 Modbus 封装帧）。依据 `Protocol.parseDaly`（0x3216e8 起）：
     *  · f[2] = 0x94：总压 = u16be(f,4) × 0.1 V；电流 = (u16be(f,6) - 3000) × 0.1 A（|x| < 400 才采信）；
     *    SOC = u16be(f,8) × 0.1 %；剩余容量 = u16be(f,10) × 0.1 Ah；
     *  · f[2] = 0x95：单体电压 → 走通用扫描（小O 也是 `scanCells(f, 4, true)`，大端）。
     */
    private fun parseDaly(f: ByteArray): AntBmsProtocol.Snapshot? {
        if (f.size < 6 || u8(f, 0) != 0xD2) return null
        when (u8(f, 2)) {
            0x94 -> {
                if (f.size < 12) return null
                val packV = u16be(f, 4) * 0.1
                if (packV < 3.0 || packV > 200.0) return null
                val cur = (u16be(f, 6) - 3000) * 0.1
                val socRaw = u16be(f, 8) * 0.1
                if (socRaw < 0.0 || socRaw > 100.0) return null
                val remain = u16be(f, 10) * 0.1
                return AntBmsProtocol.Snapshot(
                    cellCount = 0,
                    cellsVolt = emptyList(),
                    tempsC = emptyList(),
                    totalVolt = packV,
                    currentAmp = cur,
                    socPercent = Math.round(socRaw).toInt(),
                    fullPercent = null,
                    chargeMos = null,
                    dischargeMos = null,
                    alarmBits = null,
                    diffMv = null,
                    avgCellVolt = null,
                    deviceId = null,
                    remainAh = if (remain >= 0.0 && remain < 2000.0) remain else null
                )
            }
            0x95 -> return parseGeneric(f, 4, true)
            else -> return null
        }
    }

    // ------------------------------------------------------------------ 通用扫描（Modbus / 弗铭 / 认不出的板子）

    /**
     * 通用单体扫描（小O `Protocol.scanCells` + `fillCells` + `parseGeneric` / `parseModbus`）：
     *  · 从 start 起逐 1 字节试探，把每 2 字节读成一个 u16（大端或小端）；
     *  · 只统计 1500…4600 mV 的连续段，取有效个数最多（个数相同则压差更小）的那一段；
     *  · 有效个数 < 4 视为没找到；总压 = 单体之和。
     * 这是给「认得帧但没专门解析器」的板子的兜底：单体、总压可信，电流/SOC 一律不填。
     */
    private fun parseGeneric(f: ByteArray, start: Int, be: Boolean): AntBmsProtocol.Snapshot? {
        var scan = scanCells(f, start, be)
        if (scan[1] < 4 && be) scan = scanCells(f, start, false)   // 小O：BE 不够就再试 LE
        if (scan[1] < 4) return null
        val off = scan[0]
        val n = scan[1]
        val cells = ArrayList<Double>(n)
        var sum = 0.0
        for (k in 0 until n) {
            val i = off + 2 * k
            if (i + 1 >= f.size) break
            val mv = if (be) u16be(f, i) else u16le(f, i)
            if (mv in 1500..4600) {
                cells.add(mv / 1000.0)
                sum += mv / 1000.0
            }
        }
        if (cells.size < 4) return null
        return AntBmsProtocol.Snapshot(
            cellCount = cells.size,
            cellsVolt = cells,
            tempsC = emptyList(),
            totalVolt = sum,
            currentAmp = 0.0,
            socPercent = -1,
            fullPercent = null,
            chargeMos = null,
            dischargeMos = null,
            alarmBits = null,
            diffMv = null,
            avgCellVolt = null,
            deviceId = null,
            hasCurrent = false
        )
    }

    /** 返回 [最佳起点, 该段有效单体数]（照 `scanCells`：count 更多优先，等 count 时压差更小优先） */
    private fun scanCells(f: ByteArray, start: Int, be: Boolean): IntArray {
        var bestStart = -1
        var bestCount = 0
        var bestSpread = Float.MAX_VALUE
        var s = start
        while (s + 1 < f.size) {
            var cnt = 0
            var mn = 9999
            var mx = 0
            var p = s
            while (p + 1 < f.size) {
                val v = if (be) u16be(f, p) else u16le(f, p)
                if (v < 1500 || v > 4600) break
                cnt++
                if (v < mn) mn = v
                if (v > mx) mx = v
                p += 2
            }
            if (cnt >= 2) {
                val spread = (mx - mn).toFloat()
                if (cnt > bestCount || (cnt == bestCount && spread < bestSpread)) {
                    bestCount = cnt
                    bestSpread = spread
                    bestStart = s
                }
            }
            s++
        }
        return intArrayOf(if (bestStart < 0) start else bestStart, bestCount)
    }
}
