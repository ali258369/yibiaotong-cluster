package com.yibiaotong.cluster.ui.theme

/**
 * 主题模式：亮色 / 暗色 / 自动（按昼夜 + 天气自己切）。
 *
 * 主人 2026-12-23 的要求原话：
 *  「日晴日间行车的话自动用偏亮色的，夜间行车自动用偏暗色的」
 * 所以自动模式的判定只有两条，都在这里，**纯函数**（不碰 Compose、不读系统时间），好单测：
 *  1. 现在是不是白天 —— 与天气特效 [dayPhaseOf] 的「白天」同一口径（日出后 50 分 ~ 日落前 50 分）；
 *     没有日出日落数据时退化成本地 06:00~18:30（Open-Meteo 没回来时也一样走这条路，不会永远判成夜）；
 *  2. 天气是不是好天气 —— 晴天/少云/多云/阴（WMO 0~3）算好天气；雾（45/48）、雨（51~67/80~82）、
 *     雪（71~77/85/86）、雷暴（95~99）算差天气，白天也走暗色（雨雪天外面本来就灰，亮屏更晃眼）。
 *     天气码没拿到（null / 负数）时**不硬判成坏天气**，只按昼夜走。
 *
 * 手动选「亮色」/「暗色」就完全不理昼夜与天气，一直用那一套（真机上想固定观感时用）。
 */
object ThemeMode {
    const val AUTO = "auto"
    const val DAY = "day"
    const val NIGHT = "night"

    /** 与 WeatherFx.dayPhaseOf 的清晨/黄昏宽度一致：日出后 50 分才算白天，日落前 50 分算傍晚 */
    private const val EDGE_MS = 50 * 60_000L
    private const val DAY_MS = 24 * 60 * 60_000L

    /** 出厂默认：自动（白天亮色、夜间暗色） */
    val ALL = listOf(AUTO, DAY, NIGHT)

    fun label(mode: String): String = when (mode) {
        DAY -> "亮色"
        NIGHT -> "暗色"
        else -> "自动"
    }

    /** 天气码算不算「日晴」（能见度好的白天） */
    fun isClearWeather(code: Int?): Boolean {
        val c = code ?: return true
        if (c < 0) return true
        return c in 0..3
    }

    /** 此刻是不是白天（太阳当空那一段，不含清晨/黄昏） */
    fun isDaytime(nowMs: Long, sunriseMs: Long, sunsetMs: Long): Boolean {
        val sr: Long
        val ss: Long
        if (sunriseMs > 0L && sunsetMs > sunriseMs + 10 * 60_000L) {
            var s = sunriseMs
            var e = sunsetMs
            val k = Math.floorDiv(nowMs - s, DAY_MS)
            if (k > 0) {
                s += k * DAY_MS
                e += k * DAY_MS
            }
            sr = s
            ss = e
        } else {
            val cal = java.util.Calendar.getInstance()
            cal.timeInMillis = nowMs
            cal.set(java.util.Calendar.HOUR_OF_DAY, 6)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            sr = cal.timeInMillis
            cal.set(java.util.Calendar.HOUR_OF_DAY, 18)
            cal.set(java.util.Calendar.MINUTE, 30)
            ss = cal.timeInMillis
        }
        if (ss - sr <= 2 * EDGE_MS) return nowMs in sr..ss
        return nowMs >= sr + EDGE_MS && nowMs <= ss - EDGE_MS
    }

    /** 该不该用亮色皮：自动模式 = 白天 + 好天气；手动模式直接听用户的 */
    fun wantLight(
        mode: String,
        nowMs: Long,
        sunriseMs: Long,
        sunsetMs: Long,
        weatherCode: Int?
    ): Boolean = when (mode) {
        DAY -> true
        NIGHT -> false
        else -> isDaytime(nowMs, sunriseMs, sunsetMs) && isClearWeather(weatherCode)
    }

    /** 自动模式此刻的判断依据（设置页直接显示这句，不写死结论） */
    fun explain(nowMs: Long, sunriseMs: Long, sunsetMs: Long, weatherCode: Int?): String {
        val day = isDaytime(nowMs, sunriseMs, sunsetMs)
        val clear = isClearWeather(weatherCode)
        val light = day && clear
        return buildString {
            append(if (day) "现在是白天" else "现在是夜间")
            if (day) append(if (clear) " · 天气不是雨雪雾" else " · 雨雪雾天")
            append(" → 用")
            append(if (light) "亮色" else "暗色")
        }
    }
}
