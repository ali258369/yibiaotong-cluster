package com.yibiaotong.cluster.data.settings

/**
 * 轮毂/轮胎预设，逐套照 1.0 真源《车机仪表-九号版.html》5425~5436 行的 WHEEL_PRESETS：
 *   外径 = 轮圈寸数 × 25.4 + 2 × 胎侧高
 *     - 英制胎 3.00-10：胎宽 3.00 寸、扁平比 100% → 胎侧高 = 3.00 × 25.4
 *     - 公制胎 90/90-12：胎宽 90mm、扁平比 90% → 胎侧高 = 90 × 0.90
 *   周长 = 外径 × π（四舍五入到 mm）
 * 这只是把公开的轮胎规格换算成周长，不是实测值；实测更准就让用户填「自定义周长」。
 */
data class WheelPreset(val id: String, val label: String, val odMm: Double) {
    /** 周长（mm），= round(外径 × π)，与 1.0 的 wheelCircMm() 同一个取整 */
    val circumMm: Int get() = Math.round(odMm * Math.PI).toInt()
}

object Wheels {

    private const val IN = 25.4

    val presets: List<WheelPreset> = listOf(
        WheelPreset("300-10", "10寸 3.00-10", 10 * IN + 2 * 3.00 * IN),
        WheelPreset("9090-10", "10寸 90/90-10", 10 * IN + 2 * 90 * 0.90),
        WheelPreset("350-10", "10寸 3.50-10", 10 * IN + 2 * 3.50 * IN),
        WheelPreset("9090-12", "12寸 90/90-12", 12 * IN + 2 * 90 * 0.90),
        WheelPreset("12070-12", "12寸 120/70-12", 12 * IN + 2 * 120 * 0.70),
        WheelPreset("13060-13", "13寸 130/60-13", 13 * IN + 2 * 130 * 0.60),
        WheelPreset("275-14", "14寸 2.75-14", 14 * IN + 2 * 2.75 * IN)
    )

    /** 周长落在某个预设 ±4mm 内就算命中（1.0 同样容差） */
    fun match(mm: Int): WheelPreset? =
        presets.firstOrNull { Math.abs(it.circumMm - mm) <= 4 }

    /** 霍尔折算：v(km/h) = RPM ÷ 60 × 周长(m) × 3.6（1.0 5421 行同一条式子） */
    fun speedKmh(rpm: Int, circumMm: Int): Double =
        rpm / 60.0 * (circumMm / 1000.0) * 3.6
}
