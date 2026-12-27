package com.yibiaotong.cluster.data.weather

/**
 * 天气码订正：用「太阳是不是真的照到地面」把「晴 / 阴」判对。
 *
 * 起因（主人 2026-12-24 真机）：App 显示「阴」，而窗外明明有太阳；手机自带天气显示「晴 12°/23°」。
 * 实测同一条 Open-Meteo 请求，默认模式（best_match → ECMWF/ICON）广州 11:15 给 `weather_code=3`（阴）、`cloud_cover=97%`，
 * 而换成中国气象局的 GRAPES 模式（`models=cma_grapes_global`）给 `weather_code=1`（少云）、`cloud_cover=48%`、
 * `direct_radiation=134.8 W/m²` —— 后者与「看得见太阳」一致。
 *
 * 所以：源还是 Open-Meteo（无 key、免注册），**模式换成 CMA GRAPES**，再用直射辐射兜一道订正：
 *   - 只在 0..3（晴 / 少云 / 多云 / 阴）之间改，雨雪雾雷（≥45）一律不动 —— 降水判断优先；
 *   - 夜里（is_day=0）不改；
 *   - 直射辐射 ≥ 120 W/m²：太阳明摆着照下来了 → 晴(0)；40~120 W/m²：薄云透光 → 少云(1)；更低就保持原码（可能真是阴）。
 * 没有直射辐射时用总辐射 × 0.35 估一个（薄云天里直射/总辐射大致这个比例），仍拿不到就保持原码，不猜。
 */
object WxCode {

    /** 直射辐射门槛（W/m²）：够强 → 晴；能透光 → 少云 */
    const val SUNNY_W = 120.0
    const val PARTLY_W = 40.0

    fun refine(code: Int, isDay: Int?, directW: Double?, shortwaveW: Double?): Int {
        if (code !in 0..3) return code
        if (isDay == 0) return code
        val d = directW ?: shortwaveW?.let { it * 0.35 } ?: return code
        return when {
            d >= SUNNY_W -> 0
            d >= PARTLY_W -> 1
            else -> code
        }
    }
}
