package com.yibiaotong.cluster.data.track

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 一天里记录到的一次「最大压差」（mV）。
 * 口径对齐小O BMS 1.2.267 的 DeltaHistory（反汇编 `DeltaHistory$Peak`：mv / ts / maxIdx / minIdx / maxV / minV，
 * 存 SharedPreferences「delta_history_v1」、按天保留、KEEP_DAYS 天）：
 * 只记当天出现过的最大压差，同一天后来的帧压差没有更大就不动它。
 */
data class DeltaDay(
    val day: String,   // 本地日期 yyyy-MM-dd
    val mv: Int,       // 当天最大压差 mV
    val ts: Long,      // 出现该峰值的时刻（ms）
    val maxIdx: Int,   // 最高单体序号（1 起，0 = 未知）
    val minIdx: Int,   // 最低单体序号（1 起，0 = 未知）
    val maxMv: Int,    // 最高单体电压 mV（0 = 未知）
    val minMv: Int,    // 最低单体电压 mV（0 = 未知）
    // ---- alpha88 新增：出现这个峰值那一帧的工况快照。全部来自同一时刻的真实读数，拿不到就是 null（不补、不估）----
    val powerW: Double? = null,    // 瞬时功率 W（与仪表同一口径 applyPower：放电为正、回充为负）
    val ampA: Double? = null,      // 电流 A（BMS 上报原值，与仪表「电流」同一口径）
    val voltV: Double? = null,     // 电池总压 V
    val soc: Int? = null,          // SOC %
    val speedKmh: Float? = null,   // 当时车速 km/h（GPS / 霍尔，按仪表当前档位）
    /** 动态压差 = 当时有大功率运行；静态压差 = 当时没有大功率运行；null = 功率未知（判不了） */
    val dynamic: Boolean? = null,
    /** 瞬时功率来源（"BMS" / "CTRL"），与仪表电气卡右上角那个来源标记同义 */
    val powerSrc: String? = null,
    val cellCount: Int? = null,    // 当时参与统计的单体串数
    val tempMaxC: Int? = null,     // 当时电池组最高温度 ℃（BMS 上报的探针里最高的）
    val tempMinC: Int? = null      // 当时电池组最低温度 ℃
)

/**
 * 压差记录落盘：SharedPreferences「delta_history_v1」→ JSON 数组（按 day 倒序存），最多保留 [KEEP_DAYS] 天。
 * 数据只来自 BMS 真实上报的 0x11 帧；没有帧就不写、不补、不估。
 */
class DeltaStore(context: Context) {
    private val sp = context.getSharedPreferences("delta_history_v1", Context.MODE_PRIVATE)

    companion object {
        const val KEEP_DAYS = 60
        /**
         * 动态 / 静态压差的分界（主人口径：有功率运行时 = 动态，没有大功率运行时 = 静态）：
         * **|瞬时功率| ≥ 50 W → 动态压差；< 50 W → 静态压差**。
         * 50 W 沿用本工程既有口径：`energyTick` 里「50 瓦以内的功耗不记录」（待机 / 防盗 / 仪表功耗）。
         * 功率未知 → null（判不了，界面不标）。
         */
        const val DYNAMIC_POWER_MIN_W = 50.0
        fun isDynamic(powerW: Double?): Boolean? =
            powerW?.let { kotlin.math.abs(it) >= DYNAMIC_POWER_MIN_W }

        private val DAY_FMT = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
        fun dayOf(ts: Long): String = DAY_FMT.get()!!.format(Date(ts))
    }

    private fun JSONObject.dblOrNull(k: String): Double? = if (has(k) && !isNull(k)) optDouble(k) else null
    private fun JSONObject.fltOrNull(k: String): Float? = if (has(k) && !isNull(k)) optDouble(k).toFloat() else null
    private fun JSONObject.intOrNull(k: String): Int? = if (has(k) && !isNull(k)) optInt(k) else null
    private fun JSONObject.strOrNull(k: String): String? = if (has(k) && !isNull(k)) optString(k) else null
    private fun JSONObject.boolOrNull(k: String): Boolean? = if (has(k) && !isNull(k)) optBoolean(k) else null

    @Synchronized
    fun list(): List<DeltaDay> {
        val raw = sp.getString("days", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getJSONObject(it) }.map { o ->
                DeltaDay(
                    day = o.optString("day"),
                    mv = o.optInt("mv"),
                    ts = o.optLong("ts"),
                    maxIdx = o.optInt("maxIdx"),
                    minIdx = o.optInt("minIdx"),
                    maxMv = o.optInt("maxMv"),
                    minMv = o.optInt("minMv"),
                    powerW = o.dblOrNull("powerW"),
                    ampA = o.dblOrNull("ampA"),
                    voltV = o.dblOrNull("voltV"),
                    soc = o.intOrNull("soc"),
                    speedKmh = o.fltOrNull("speedKmh"),
                    dynamic = o.boolOrNull("dynamic"),
                    powerSrc = o.strOrNull("powerSrc"),
                    cellCount = o.intOrNull("cellCount"),
                    tempMaxC = o.intOrNull("tempMaxC"),
                    tempMinC = o.intOrNull("tempMinC")
                )
            }.filter { it.day.isNotEmpty() && it.mv > 0 }.sortedByDescending { it.day }
        }.getOrDefault(emptyList())
    }

    /**
     * 喂一帧真实压差。只有「今天还没有记录」或「比今天已记的峰值更大」才落盘并返回 true。
     * @param mv 压差 mV（>=0）
     * @param maxIdx/minIdx 1 起序号，未知传 0
     * @param maxMv/minMv 单体最高/最低 mV，未知传 0
     */
    @Synchronized
    fun record(
        now: Long, mv: Int, maxIdx: Int, minIdx: Int, maxMv: Int, minMv: Int,
        powerW: Double? = null, ampA: Double? = null, voltV: Double? = null,
        soc: Int? = null, speedKmh: Float? = null, powerSrc: String? = null,
        cellCount: Int? = null, tempMaxC: Int? = null, tempMinC: Int? = null
    ): Boolean {
        if (mv < 0) return false
        val day = dayOf(now)
        val cur = list().toMutableList()
        val i = cur.indexOfFirst { it.day == day }
        if (i >= 0 && cur[i].mv >= mv) return false
        val fresh = DeltaDay(
            day, mv, now, maxIdx, minIdx, maxMv, minMv,
            powerW = powerW, ampA = ampA, voltV = voltV, soc = soc, speedKmh = speedKmh,
            dynamic = isDynamic(powerW), powerSrc = powerSrc,
            cellCount = cellCount, tempMaxC = tempMaxC, tempMinC = tempMinC
        )
        if (i >= 0) cur[i] = fresh else cur.add(fresh)
        val out = cur.sortedByDescending { it.day }.take(KEEP_DAYS)
        val arr = JSONArray()
        out.forEach { d ->
            arr.put(JSONObject().apply {
                put("day", d.day); put("mv", d.mv); put("ts", d.ts)
                put("maxIdx", d.maxIdx); put("minIdx", d.minIdx)
                put("maxMv", d.maxMv); put("minMv", d.minMv)
                put("powerW", d.powerW ?: JSONObject.NULL)
                put("ampA", d.ampA ?: JSONObject.NULL)
                put("voltV", d.voltV ?: JSONObject.NULL)
                put("soc", d.soc ?: JSONObject.NULL)
                put("speedKmh", d.speedKmh ?: JSONObject.NULL)
                put("dynamic", d.dynamic ?: JSONObject.NULL)
                put("powerSrc", d.powerSrc ?: JSONObject.NULL)
                put("cellCount", d.cellCount ?: JSONObject.NULL)
                put("tempMaxC", d.tempMaxC ?: JSONObject.NULL)
                put("tempMinC", d.tempMinC ?: JSONObject.NULL)
            })
        }
        sp.edit().putString("days", arr.toString()).apply()
        return true
    }
}