package com.yibiaotong.cluster.data.track

import android.content.Context

import org.json.JSONObject
import java.io.File

/**
 * 轨迹落盘：`filesDir/tracks/<id>/meta.json` + `points.jsonl`。
 *
 * 用应用私有目录（不是外部存储），卸载即清；点文件一行一个 JSON，边记边追加，
 * 就算进程被杀，已经写下去的点也还在。
 */
class TrackStore(private val context: Context) {

    private val root: File get() = File(context.filesDir, "tracks").apply { if (!exists()) mkdirs() }

    /** 秒级时间戳做 id；同一秒里「结束再开始」会撞名，撞了就往后补 -2、-3…，绝不覆盖上一段 */
    fun newId(): String {
        val fmt = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
        val base = fmt.format(java.util.Date())
        if (!File(root, base).exists()) return base
        var n = 2
        while (File(root, "$base-$n").exists()) n++
        return "$base-$n"
    }

    fun dirOf(id: String) = File(root, id).apply { if (!exists()) mkdirs() }

    /** 开始一段：先写一个空 meta，后面的点往里追 */
    fun begin(meta: TrackMeta) {
        writeMeta(meta)
        File(dirOf(meta.id), "points.jsonl").writeText("")
    }

    fun appendPoint(id: String, p: TrackPoint) {
        val f = File(dirOf(id), "points.jsonl")
        f.appendText(pointToJson(p).toString() + "\n")
    }

    fun writeMeta(meta: TrackMeta) {
        File(dirOf(meta.id), "meta.json").writeText(metaToJson(meta).toString())
    }

    fun list(): List<TrackMeta> {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { d ->
            val meta = File(d, "meta.json")
            if (!meta.exists()) null else runCatching { metaToTrack(JSONObject(meta.readText())) }.getOrNull()
        }
            // 0 个定位点的残段（刚开始录就被杀进程 / 刚点开始就点结束）不进历史列表，免得出现「0.00km」的空记录
            .filter { it.points > 0 }
            .sortedByDescending { it.startedAt }
    }

    /**
     * 启动时收口：把上次进程被杀时留下的 open=true 段，用已经落盘的点重算距离/时长/均速/能耗，补成完整记录。
     * 返回补记成功的条数（0 = 没有需要补的）。
     */
    fun repairOpen(): Int {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return 0
        var fixed = 0
        for (d in dirs) {
            val mf = File(d, "meta.json")
            if (!mf.exists()) continue
            val o = runCatching { JSONObject(mf.readText()) }.getOrNull() ?: continue
            if (!o.optBoolean("open", false)) continue
            val id = o.optString("id", d.name)
            val pts = points(id)
            if (pts.isEmpty()) {
                // 一个点都没落下来：这段没有可信数据，直接清掉，不留 0km 空壳
                runCatching { d.deleteRecursively() }
                continue
            }
            var dist = 0.0
            var wh = 0.0
            var energyKnown = false
            var maxS: Float? = null
            var sumS = 0.0
            var nS = 0
            var vMin: Double? = null
            var vMax: Double? = null
            for (i in pts.indices) {
                val p = pts[i]
                if (i > 0) {
                    val q = pts[i - 1]
                    val dm = haversineMeters(q.lat, q.lon, p.lat, p.lon)
                    if (dm < 200.0) dist += dm
                    val dt = ((p.t - q.t) / 1000.0).coerceIn(0.0, 10.0)
                    val bw = p.batteryW
                    if (bw != null && dt > 0.0) {
                        wh += bw * dt / 3600.0
                        energyKnown = true
                    }
                }
                p.speedKmh?.let {
                    maxS = if (maxS == null) it else maxOf(maxS!!, it)
                    if (it >= 3f) { sumS += it; nS++ }
                }
                p.voltV?.let {
                    vMin = if (vMin == null) it else minOf(vMin!!, it)
                    vMax = if (vMax == null) it else maxOf(vMax!!, it)
                }
            }
            // 心跳里已经累计过的距离可能比「按点重算」更大（心跳吃的是每一条定位），取两者较大值
            val distKm = maxOf(dist / 1000.0, o.optDouble("distanceKm", 0.0))
            val meta = TrackMeta(
                id = id,
                mode = runCatching { TrackMode.valueOf(o.optString("mode", "AUTO")) }.getOrDefault(TrackMode.AUTO),
                startedAt = o.optLong("startedAt", pts.first().t),
                endedAt = pts.last().t,
                distanceKm = distKm,
                maxSpeedKmh = maxS,
                avgSpeedKmh = if (nS > 0) (sumS / nS).toFloat() else null,
                energyWh = if (energyKnown) wh else null,
                voltMin = vMin,
                voltMax = vMax,
                points = pts.size,
                whPerKm = if (energyKnown && distKm > 0.05) wh / distKm else null,
                open = false
            )
            writeMeta(meta)
            fixed++
        }
        return fixed
    }

    /**
     * alpha94：按电池口径重算所有已收尾旧记录的电耗（Wh / Wh/km）。
     * 旧版本积分用的是 V×I 原符号（BMS 正=充电），放电时累计成负值；现在统一走 [batteryEnergyWh]。
     * 没有电池读数的段保持原样（null → 界面 `--`），返回被修正的段数。
     */
    fun recomputeEnergy(): Int {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return 0
        var changed = 0
        for (d in dirs) {
            val mf = File(d, "meta.json")
            if (!mf.exists()) continue
            val o = runCatching { JSONObject(mf.readText()) }.getOrNull() ?: continue
            if (o.optBoolean("open", false)) continue
            val meta = runCatching { metaToTrack(o) }.getOrNull() ?: continue
            val pts = points(meta.id)
            if (pts.size < 2) continue
            val wh = batteryEnergyWh(pts) ?: continue
            val wkm = if (meta.distanceKm > 0.05) wh / meta.distanceKm else null
            val same = meta.energyWh != null && kotlin.math.abs(meta.energyWh - wh) < 0.05 &&
                (meta.whPerKm == null && wkm == null || (meta.whPerKm != null && wkm != null && kotlin.math.abs(meta.whPerKm - wkm) < 0.05))
            if (same) continue
            writeMeta(meta.copy(energyWh = wh, whPerKm = wkm))
            changed++
        }
        return changed
    }

    fun points(id: String): List<TrackPoint> {
        val f = File(dirOf(id), "points.jsonl")
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            if (line.isBlank()) null else runCatching { pointFromJson(JSONObject(line)) }.getOrNull()
        }
    }

    fun delete(id: String) {
        File(root, id).deleteRecursively()
    }

    // ---------------- JSON

    private fun pointToJson(p: TrackPoint) = JSONObject().apply {
        put("t", p.t)
        put("lat", p.lat)
        put("lon", p.lon)
        p.speedKmh?.let { put("v", it.toDouble()) }
        p.voltV?.let { put("u", it) }
        p.ampA?.let { put("i", it) }
        p.powerW?.let { put("p", it) }
    }

    private fun pointFromJson(o: JSONObject) = TrackPoint(
        t = o.getLong("t"),
        lat = o.getDouble("lat"),
        lon = o.getDouble("lon"),
        speedKmh = if (o.has("v")) o.getDouble("v").toFloat() else null,
        voltV = if (o.has("u")) o.getDouble("u") else null,
        ampA = if (o.has("i")) o.getDouble("i") else null,
        powerW = if (o.has("p")) o.getDouble("p") else null
    )

    private fun metaToJson(m: TrackMeta) = JSONObject().apply {
        put("id", m.id)
        put("mode", m.mode.name)
        put("startedAt", m.startedAt)
        put("endedAt", m.endedAt)
        put("distanceKm", m.distanceKm)
        m.maxSpeedKmh?.let { put("maxSpeedKmh", it.toDouble()) }
        m.avgSpeedKmh?.let { put("avgSpeedKmh", it.toDouble()) }
        m.energyWh?.let { put("energyWh", it) }
        m.voltMin?.let { put("voltMin", it) }
        m.voltMax?.let { put("voltMax", it) }
        m.whPerKm?.let { put("whPerKm", it) }
        put("points", m.points)
        put("open", m.open)
    }

    private fun metaToTrack(o: JSONObject) = TrackMeta(
        id = o.getString("id"),
        mode = runCatching { TrackMode.valueOf(o.getString("mode")) }.getOrDefault(TrackMode.AUTO),
        startedAt = o.getLong("startedAt"),
        endedAt = o.getLong("endedAt"),
        distanceKm = o.optDouble("distanceKm", 0.0),
        maxSpeedKmh = if (o.has("maxSpeedKmh")) o.getDouble("maxSpeedKmh").toFloat() else null,
        avgSpeedKmh = if (o.has("avgSpeedKmh")) o.getDouble("avgSpeedKmh").toFloat() else null,
        energyWh = if (o.has("energyWh")) o.getDouble("energyWh") else null,
        voltMin = if (o.has("voltMin")) o.getDouble("voltMin") else null,
        voltMax = if (o.has("voltMax")) o.getDouble("voltMax") else null,
        points = o.optInt("points", 0),
        whPerKm = if (o.has("whPerKm")) o.getDouble("whPerKm") else null,
        open = o.optBoolean("open", false)
    )
}
