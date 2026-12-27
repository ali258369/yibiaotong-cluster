package com.yibiaotong.cluster.data.track

/** 轨迹点：一条定位 + 当时的电参（拿不到就是 null，不补 0、不插值） */
data class TrackPoint(
    val t: Long,
    val lat: Double,
    val lon: Double,
    val speedKmh: Float? = null,
    val voltV: Double? = null,
    val ampA: Double? = null,
    val powerW: Double? = null
)

/**
 * 这个点上的**电池净功率**（W，放电为正、回充为负）。
 * 只认保护板（BMS）总压 × 保护板电流：2.0 的 `voltV` / `ampA` 只由 BMS 帧写入，控制器自报值存在 `ctrlVoltV` / `ctrlAmpA`，
 * 所以这里绝不拿控制器电参兜底 —— 读不到就是 null。
 * 符号与仪表 `applyPower` 同口径：`powerW = -(V × I)`（BMS 电流正=充电、负=放电）。
 */
val TrackPoint.batteryW: Double?
    get() {
        val u = voltV ?: return null
        val i = ampA ?: return null
        return -(u * i)
    }

/**
 * 按电池口径累计一段行程的净电耗（Wh）：相邻两点按后一点电池功率 × dt 积分（dt 夹在 0~10s，和里程同一口径）。
 * 全程没有任何一个点同时带保护板电压与电流 → 返回 null（界面显示 `--`，不补 0）。
 */
fun batteryEnergyWh(points: List<TrackPoint>): Double? {
    if (points.size < 2) return null
    var wh = 0.0
    var known = false
    for (i in 1 until points.size) {
        val p = points[i]
        val q = points[i - 1]
        val w = p.batteryW ?: continue
        val dt = ((p.t - q.t) / 1000.0).coerceIn(0.0, 10.0)
        if (dt > 0.0) {
            wh += w * dt / 3600.0
            known = true
        }
    }
    return if (known) wh else null
}

enum class TrackMode { AUTO, MANUAL }

/**
 * 一段行程的汇总。
 *
 * 全部由真实样本累计：距离按相邻两点的球面距离求和，能耗按保护板 V·I 积分（见 [batteryEnergyWh]），
 * 平均速度只统计「移动中」（≥3km/h）的样本，电压记录全程 min/max。
 * 任何一项没有样本就保持 null，界面显示 `--`。
 */
data class TrackMeta(
    val id: String,
    val mode: TrackMode,
    val startedAt: Long,
    val endedAt: Long,
    val distanceKm: Double,
    val maxSpeedKmh: Float?,
    val avgSpeedKmh: Float?,
    val energyWh: Double?,
    val voltMin: Double?,
    val voltMax: Double?,
    val points: Int,
    /** 每公里电耗（Wh/km），里程太短（<0.05km）不给，避免除出天文数字 */
    val whPerKm: Double? = null,
    val secs: Long = ((endedAt - startedAt) / 1000L).coerceAtLeast(0L),
    /**
     * 这一段还没「正式收尾」：边跑边写的心跳快照就是 open=true。
     * 启动时扫描到 open=true 的段，会用已落盘的点补算距离/时长再收口 —— 对应「App 被后台杀掉也能补记」。
     */
    val open: Boolean = false
) {
    val movingAvgLabel: String get() = avgSpeedKmh?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "--"
}

/** 球面距离（米），用于逐点累计里程 */
fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
        Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
        Math.sin(dLon / 2) * Math.sin(dLon / 2)
    return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)))
}
