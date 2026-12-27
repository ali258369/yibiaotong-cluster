package com.yibiaotong.cluster.data

/**
 * 左右竖灯条的状态（1.0 的 `#stage.vb-*`，七个类）。
 * 判定与优先级逐条照 1.0 的 `updateAmbient`（真源 5760~5810 行）：
 * 刹车 > 定速巡航 > 超 60 码 > 急加速（1 秒涨 ≥10km/h，保持 1.2 秒）> 大油门(转把≥70% 且放电≥8A) > 行驶(≥1km/h) > 静止
 */
enum class VbMood { IDLE, MOVE, BOOST, BRAKE, ACC, HOT, CRUISE }

/** 一帧仪表数据。所有字段「读不到就是 null」，UI 一律画 `--`，绝不用 0 或上一次的值冒充。 */
data class Telemetry(
    // 连接
    val ctrlName: String? = null,
    val ctrlReady: Boolean = false,
    val bmsName: String? = null,
    val bmsReady: Boolean = false,
    val gpsReady: Boolean = false,

    // 行车
    val speedKmh: Float? = null,
    val rpm: Int? = null,

    // 电气（BMS 侧，1.0 的 S.bmsVolt / S.ampSigned：只有真收到 0x11 帧才有值）
    val voltV: Double? = null,
    val ampA: Double? = null,
    /** 控制器 0x62 自报的母线电压/电流/功率（1.0 的 S.ctrlVolt / S.ctrlAmp / S.ctrlPow，**只做功率兜底**，不当总电压/电流显示） */
    val ctrlVoltV: Double? = null,
    val ctrlAmpA: Double? = null,
    val ctrlPowW: Double? = null,
    /** 实时功率（放电为正、回充为负）与它的来源："BMS" / "CTRL" / ""（1.0 的 powerNow().disp + tPowSrc） */
    val powerW: Double? = null,
    val powerSrc: String = "",

    // 温度
    val ecuTempC: Int? = null,
    val motorTempC: Int? = null,

    // 电池
    val soc: Int? = null,
    val cells: List<Double> = emptyList(),
    val bmsTemps: List<Int> = emptyList(),
    val diffMv: Int? = null,
    val chargeMos: Boolean? = null,
    val dischargeMos: Boolean? = null,
    val faultBits: Long? = null,
    /** 电池化学体系（0x11 帧 P+60 代码 → 名称：三元锂/磷酸铁锂/…；读不到 null） */
    val chem: String? = null,
    /** 保护板自报 SOH（P+10，0~100；读不到 null） */
    val soh: Int? = null,
    /** 保护板自报额定容量 Ah（P+16 u32×1e-6；读不到 null） */
    val packTotalAh: Double? = null,
    /** 保护板自报均衡状态字（P+14，4 = 正在均衡；读不到 null） */
    val balState: Int? = null,
    /** 均衡位图（P+36 u32 非 0 才有；读不到 null） */
    val balanceBits: Long? = null,
    /** 保护板自报循环次数（JBD f[12] / 极空 u32le(f,182)；ANT 无 → null） */
    val cycles: Int? = null,
    /** 当前 BMS 协议族名称（蚂蚁 ANT / 嘉佰达 JBD / 极空 JK / 达锂 DALY / 通用识别…） */
    val bmsProto: String? = null,

    // 控制器 0x62 状态字（真实位定义：状态字1 bit0 EBS/bit1 定速/bit2 刹车；状态字2 bit0-3 档位/bit4 TCS/bit6 P 档）
    val stateWord1: Int? = null,
    val stateWord2: Int? = null,

    // 天气（Open-Meteo 中国气象局 GRAPES 模式 + 直射辐射订正，WMO code；没数据就是 null）
    val weatherTempC: Int? = null,
    val weatherCode: Int? = null,
    /** 未来 2 小时内的天气转折提醒（「35分后雨停 / 50分后下雨 / 25分后出太阳」）；没有转折就是 null，不编 */
    val wxHint: String? = null,

    // 转把百分比（0x62 payload +0x16 u8）；读不到 null
    val thrPct: Int? = null,

    /** 左右灯条当前状态（1.0 的 vb-*） */
    val vbMood: VbMood = VbMood.IDLE,

    /** 超 60 码黄红硬闪的周期：60~70 用 2 秒，70 以上 1 秒（1.0 的 --hotT） */
    val hotSec: Float = 2f,

    // 急加速（1 秒内车速涨 ≥10km/h，成立后保持 1.2 秒，只认真实车速）= 1.0 的 vb-acc
    val boostActive: Boolean = false,

    // 里程
    val tripKm: Float = 0f,
    /** 剩余容量 Ah（1.0 remainAh：保护板上报优先，否则 额定容量×SOC；都没有就是 null） */
    val remainAh: Float? = null,
    /** 剩余续航 km（1.0 rangeEstimate：剩余能量 Wh ÷ 能耗率 Wh/km；算不出就是 null → 界面 --） */
    val rangeKm: Float? = null,

    // 最近一次定位（只用于显示起点/终点、给「高德导航」做默认终点）
    val lastLat: Double? = null,
    val lastLon: Double? = null,

    // 诊断
    val ctrlFrames: Long = 0,
    val bmsFrames: Long = 0,
    // ---- 小哈换电云端（4G，不经过蓝牙；和上面蓝牙 BMS 的字段完全隔离，界面会标明来源）----
    /** 云端电量百分比（getBindBatteryDetail → bindBatteries[].batteryLife，真机 83 = 83%） */
    val cloudSoc: Int? = null,
    /** 这一帧云端数据的时间戳（毫秒，0 = 没有） */
    val cloudAt: Long = 0L,
    /** 云端电池编号（如 8911007467） */
    val cloudBattery: String? = null,
    /** 云端电池型号（如 48V/50Ah） */
    val cloudType: String? = null,
    val lastError: String? = null,

    // 这个车速是「霍尔（控制器转速 × 周长）」折算的，还是 GPS 实测的（码表下方那个小字）
    val speedFromHall: Boolean = false,

    // 卫星实测车速（不管当前档位是哪一档都照实记下，给「霍尔 vs GPS」对照用）
    val gpsSpeedKmh: Float? = null,

    // 长线能耗（Wh/km）：只在「车在走且有功率」时按 ∫P·dt 与 ∫v·dt 累计，每 15 秒结算一次（1.0 energyTick）
    val energyWhPerKm: Float? = null,

    // 折算车速（km/h，带符号，负值 = 电机倒转）：控制器转速 × 当前轮周长，未超上限才有值
    val hallKmhSigned: Float? = null
) {
    val connected: Boolean get() = ctrlReady || bmsReady

    /** 单体压差：优先保护板上报的统计块，没有就用单体数组自己算（仅当单体齐全时） */
    val deltaMv: Int?
        get() = diffMv ?: if (cells.size >= 2) {
            ((cells.max() - cells.min()) * 1000).toInt()
        } else null

    /**
     * 功能格：位定义逐条照 1.0 parseCtrlBits（真源 5668~5682 行）：
     *   状态字1：bit0 EBS / bit1 定速 / bit2 刹车 / bit5 倒车(rev) / bit14 陡坡(hdc)
     *   状态字2：bit0-3 档位（1~15 有效，0 视为未知）/ bit4 TCS / bit6 驻车位
     * 注意 bit6 的极性：1.0 实车核对（2026-12-18）为「=1 已解除 P 可行驶、=0 才是驻车 P」，
     * 所以这里 parkOn 取反；档位 0 不再当 N，而是 null → 界面显示 --。
     */
    val parkOn: Boolean? get() = stateWord2?.let { ((it shr 6) and 1) == 0 }
    val cruiseOn: Boolean? get() = stateWord1?.let { (it shr 1) and 1 == 1 }
    val brakeOn: Boolean? get() = stateWord1?.let { (it shr 2) and 1 == 1 }
    val ebsOn: Boolean? get() = stateWord1?.let { it and 1 == 1 }
    val revOn: Boolean? get() = stateWord1?.let { (it shr 5) and 1 == 1 }
    val hdcOn: Boolean? get() = stateWord1?.let { (it shr 14) and 1 == 1 }
    val gearIndex: Int? get() = stateWord2?.let { w -> (w and 0x0F).takeIf { it in 1..15 } }

    /** 天气文案：只给文字（晴/多云…），温度由顶栏大字单独显示；没数据 null */
    val weatherLabel: String?
        get() {
            val code = weatherCode ?: return null
            val txt = when (code) {
                0 -> "晴"
                1 -> "少云"
                2 -> "多云"
                3 -> "阴"
                45, 48 -> "雾"
                in 51..57 -> "毛毛雨"
                in 61..67 -> "雨"
                in 71..77 -> "雪"
                in 80..82 -> "阵雨"
                in 85..86 -> "阵雪"
                in 95..99 -> "雷雨"
                else -> "未知"
            }
            return txt
        }

    val cellMax: Double? get() = if (cells.isEmpty()) null else cells.max()
    val cellMin: Double? get() = if (cells.isEmpty()) null else cells.min()
    val cellMaxIndex: Int get() = if (cells.isEmpty()) -1 else cells.indexOf(cells.max()) + 1
    val cellMinIndex: Int get() = if (cells.isEmpty()) -1 else cells.indexOf(cells.min()) + 1
}
