package com.yibiaotong.cluster.data.weather

/**
 * 天气提醒（顶栏「17℃」下面那行小字里跟一句）：
 *   正在下雪/下雨 → 「35分后雨停」；马上要下 → 「50分后下雨」；现在没太阳、快出太阳 → 「25分后出太阳」。
 *
 * 数据只有一条：Open-Meteo 的 `minutely_15`（15 分钟一档，免 key），取未来 2 小时
 * `precipitation`（该 15 分钟的降水量 mm）、`direct_radiation`（直射辐射 W/m²）、`is_day`。
 * 只用这三种真值做判断，**不预测、不外推**：
 *   - 「在下」= 该档降水 ≥ 0.1mm；「有太阳」= is_day=1 且直射 ≥ 120 W/m²（与 [WxCode] 同一个门槛）；
 *   - 2 小时内没有反转（雨一直下 / 一直不下雨也不出太阳）→ 返回 null，界面就不显示这句，绝不编一句「持续晴好」。
 */
object WxHint {

    /** 15 分钟降水量 ≥ 0.1mm 视为在降水（雨/雪/冰雹都算） */
    const val RAIN_MM = 0.1

    /**
     * @param nowMs  现在（本机毫秒）
     * @param times  各档的绝对时间（毫秒，升序）
     * @param precip 各档降水量 mm
     * @param direct 各档直射辐射 W/m²
     * @param isDay  各档 is_day（1 / 0）
     */
    fun of(
        nowMs: Long,
        times: LongArray,
        precip: DoubleArray,
        direct: DoubleArray,
        isDay: IntArray
    ): String? {
        val n = minOf(times.size, precip.size, direct.size, isDay.size)
        if (n < 2) return null
        // 从「现在」这一档开始（定位到第一档 time >= now - 15min，避免刚好跨档时从下一档起算）
        var i0 = 0
        while (i0 < n - 1 && times[i0] + 15 * 60_000L <= nowMs) i0++
        fun mins(t: Long) = (((t - nowMs) / 60_000L).coerceAtLeast(1L)).toInt()
        fun rainAt(i: Int) = precip[i] >= RAIN_MM
        fun sunAt(i: Int) = isDay[i] == 1 && direct[i] >= WxCode.SUNNY_W

        if (rainAt(i0)) {
            for (j in i0 + 1 until n) if (!rainAt(j)) return mins(times[j]).toString() + "分后雨停"
            return "2小时内雨不停"
        }
        var rainStart = -1
        var sunStart = -1
        for (j in i0 until n) {
            if (rainStart < 0 && rainAt(j)) rainStart = j
            if (sunStart < 0 && sunAt(j)) sunStart = j
            if (rainStart >= 0 && sunStart >= 0) break
        }
        val sunnyNow = sunAt(i0)
        return when {
            rainStart >= 0 && (sunStart < 0 || rainStart <= sunStart) -> mins(times[rainStart]).toString() + "分后下雨"
            sunStart >= 0 && !sunnyNow -> mins(times[sunStart]).toString() + "分后出太阳"
            else -> null
        }
    }
}
