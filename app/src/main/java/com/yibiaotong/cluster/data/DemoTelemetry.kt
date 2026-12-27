package com.yibiaotong.cluster.data

/**
 * 功能演示（设置里的「功能演示」开关）：**合成一帧帧假数据**，专门用来看界面动效。
 *
 * 三条硬约束，跟「绝不伪造数据」那条铁律不冲突：
 *  1. **只在开关打开时生效**，关掉立刻回到真实数据；
 *  2. 演示帧里所有身份字段都写明「演示」，屏幕上设备胶囊直接显示「演示数据·非真实」，不会被当成实车读数；
 *  3. **不写历史、不进本次会话统计**——那两条链走的是 `TelemetryRepository.state`（真实数据），
 *     演示只在 ViewModel 出口处替换，仓库里的累计/轨迹/均速一个都不碰。
 *
 * 一轮 [CYCLE] 秒，把七种灯条状态、码表弧、急加速涟漪、回充负功率、超速硬闪、单体柱状图全跑一遍。
 */
object DemoTelemetry {

    /** 一轮时长（秒） */
    const val CYCLE = 56f

    private const val CELLS_N = 20

    private data class Seg(
        val t0: Float,
        val t1: Float,
        val v0: Float,
        val v1: Float,
        val mood: VbMood,
        /** 转把百分比 */
        val thr: Int,
        val brake: Boolean = false,
        val cruise: Boolean = false,
        val ebs: Boolean = false,
        val park: Boolean = false,
        /** 档位：驻车给 0（界面显示 --），行驶给 3 */
        val gear: Int = 3
    )

    // 0~4 驻车 → 起步 → 提速 → 定速巡航 → 超 60 硬闪 → 急加速 → 高速 → 刹车回充 → 滑行停 … → 大油门 ACC → 市区巡航
    private val SEGS = listOf(
        Seg(0f, 4f, 0f, 0f, VbMood.IDLE, 0, park = true, gear = 0),
        Seg(4f, 7f, 0f, 18f, VbMood.MOVE, 38),
        Seg(7f, 12f, 18f, 46f, VbMood.MOVE, 58),
        Seg(12f, 18f, 46f, 46f, VbMood.CRUISE, 44, cruise = true),
        Seg(18f, 24f, 46f, 72f, VbMood.HOT, 72),
        Seg(24f, 28f, 72f, 94f, VbMood.BOOST, 96),
        Seg(28f, 33f, 94f, 94f, VbMood.HOT, 88),
        Seg(33f, 37f, 94f, 36f, VbMood.BRAKE, 0, brake = true, ebs = true),
        Seg(37f, 40f, 36f, 0f, VbMood.MOVE, 4, brake = true),
        Seg(40f, 44f, 0f, 0f, VbMood.IDLE, 0, park = true, gear = 0),
        Seg(44f, 48f, 0f, 22f, VbMood.ACC, 78),
        Seg(48f, CYCLE, 22f, 22f, VbMood.MOVE, 32)
    )

    /** 每段起点的累计里程（km），按梯形积分一次算好，循环时接着累 */
    private val CUM: FloatArray = run {
        val out = FloatArray(SEGS.size)
        var acc = 0f
        SEGS.forEachIndexed { i, s ->
            out[i] = acc
            acc += (s.v0 + s.v1) / 2f / 3.6f * (s.t1 - s.t0) / 1000f
        }
        out
    }

    /** 一轮跑完的里程（km） */
    private val LOOP_KM: Float = CUM.last() +
        (SEGS.last().v0 + SEGS.last().v1) / 2f / 3.6f * (CYCLE - SEGS.last().t0) / 1000f

    private fun segAt(t: Float): Int {
        for (i in SEGS.indices) if (t < SEGS[i].t1) return i
        return SEGS.size - 1
    }

    private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k.coerceIn(0f, 1f)

    /**
     * @param elapsedSec 从打开演示那一刻起累计的秒数（可超过一轮，自动取模 + 里程继续累）
     */
    fun frame(elapsedSec: Float): Telemetry {
        val loops = (elapsedSec / CYCLE).toInt()
        val t = elapsedSec - loops * CYCLE
        val i = segAt(t)
        val s = SEGS[i]
        val k = if (s.t1 > s.t0) (t - s.t0) / (s.t1 - s.t0) else 0f
        val speed = lerp(s.v0, s.v1, k)

        // 电量随演示缓慢下降（78% → 69% 一圈），单体跟着轻微下垂；电压 20S 三元 ≈ 4.10V/串
        val soc = (78f - 9f * (t / CYCLE)).toInt().coerceIn(0, 100)
        val sag = 0.010f * (s.thr / 100f)                       // 大油门时单体轻微下垂
        val cells = ArrayList<Double>(CELLS_N)
        for (c in 0 until CELLS_N) {
            val skew = when (c) {
                6 -> -0.012f                                    // 故意留一串略低，柱状图才有层次
                13 -> 0.008f
                else -> 0f
            }
            cells.add((4.100f - sag + skew + 0.0006f * ((c % 3) - 1)).toDouble())
        }
        val volt = cells.sum()
        val amp = when {
            s.park -> 0.0
            s.brake -> -9.5                                    // 回充：负电流 → 负功率
            else -> 3.2 + s.thr * 0.215
        }
        val power = volt * amp
        val rpm = (speed / 3.6 / 1.467 * 60.0).toInt()

        // 状态字（位定义与 1.0 一致）：sw1 bit0 EBS / bit1 定速 / bit2 刹车；sw2 bit0-3 档位 / bit6=1 可行驶
        val sw1 = (if (s.ebs) 1 else 0) or
            (if (s.cruise) 1 shl 1 else 0) or
            (if (s.brake) 1 shl 2 else 0)
        val sw2 = (s.gear and 0x0F) or (if (s.park) 0 else 1 shl 6)

        val trip = loops * LOOP_KM + CUM[i] + (s.v0 + speed) / 2f / 3.6f * (t - s.t0) / 1000f

        return Telemetry(
            ctrlName = "演示·非真实",
            ctrlReady = true,
            bmsName = "演示电池",
            bmsReady = true,
            gpsReady = true,
            speedKmh = speed,
            rpm = rpm,
            voltV = volt,
            ampA = amp,
            powerW = power,
            ecuTempC = (38 + (s.thr / 12f)).toInt(),
            motorTempC = (41 + (s.thr / 10f)).toInt(),
            soc = soc,
            cells = cells,
            bmsTemps = listOf(31),
            stateWord1 = sw1,
            stateWord2 = sw2,
            weatherCode = 0,
            weatherTempC = 22,
            thrPct = s.thr,
            vbMood = s.mood,
            hotSec = if (speed >= 70f) 1f else 2f,
            boostActive = s.mood == VbMood.BOOST,
            tripKm = trip,
            speedFromHall = true,
            gpsSpeedKmh = speed,
            energyWhPerKm = 21.8f,
            hallKmhSigned = speed
        )
    }

    /** 设置页显示用：说一下这一轮会演什么（都是真发生在这套数据里的状态） */
    fun describe(): String =
        "一轮 ${CYCLE.toInt()} 秒：驻车 → 起步 → 提速 → 定速巡航（跑马灯）→ 超 60 硬闪 → 急加速（涟漪光圈）" +
            "→ 高速 → 刹车回充（负功率 + 红条）→ 滑停 → 大油门 → 市区巡航；电量 78%→69%，20 串单体随负载轻微下垂。"
}
