package com.yibiaotong.cluster.data.track

import kotlin.math.max

/**
 * 轨迹记录器（纯逻辑 + 落盘，不碰 Android UI）。
 *
 * 两种起点：
 *  - **自动**：由连接状态驱动 —— 控制器（霍尔）与 BMS 两条蓝牙链路都连上并稳定 2 秒就开一段，
 *    两条都断开并持续 8 秒才收尾（都在 TelemetryRepository 里判定，这里只提供 startAuto/stop）；
 *    另外保留一条保底：停车（<1.5km/h）持续 90 秒且已走出 100m 也自动收尾，防止忘了关蓝牙让一段无限长。
 *  - **手动**：界面按钮直接开/停。
 *
 * 抗进程被杀：每 5 秒把当前累计写成心跳 meta（open=true）；下次启动 TrackStore.repairOpen() 用它收口。
 *
 * 采样：时间间隔 ≥2s 或位移 ≥5m 才落一个点，避免静止抖动把文件写爆。
 * 累计：距离用球面距离逐段求和；能耗按电池（保护板 V×I，放电正/回充负）逐段积分（Wh）；电压记录 min/max；
 *      平均速度只统计移动样本（≥3km/h）。
 */
class TrackRecorder(private val store: TrackStore) {

    private var id: String? = null
    private var mode: TrackMode = TrackMode.AUTO
    private var startedAt = 0L
    private var lastPoint: TrackPoint? = null
    private var lastSavedAt = 0L
    private var anchor: TrackPoint? = null

    private var distanceM = 0.0
    private var energyWh = 0.0
    private var energyKnown = false
    private var maxSpeed: Float? = null
    private var moveSpeedSum = 0.0
    private var moveSamples = 0
    private var voltMin: Double? = null
    private var voltMax: Double? = null
    private var pointCount = 0
    private var stationarySince = 0L
    private var lastBeatAt = 0L

    /** 自动记录总开关（用户可在设置里关掉） */
    var autoEnabled: Boolean = true

    val isRecording: Boolean get() = id != null

    /** 实时汇总（界面拿去显示"正在记录 · 3.2km"） */
    val liveMeta: TrackMeta?
        get() {
            val cur = id ?: return null
            return TrackMeta(
                id = cur, mode = mode, startedAt = startedAt,
                endedAt = System.currentTimeMillis(), distanceKm = distanceM / 1000.0,
                maxSpeedKmh = maxSpeed, avgSpeedKmh = avgOrNull(),
                energyWh = if (energyKnown) energyWh else null,
                voltMin = voltMin, voltMax = voltMax, points = pointCount
            )
        }

    fun startManual(now: Long = System.currentTimeMillis()) {
        if (id != null) return
        begin(TrackMode.MANUAL, now)
    }

    /** 连接触发开始（霍尔 + BMS 都在线时由 repository 调） */
    fun startAuto(now: Long = System.currentTimeMillis()) {
        if (id != null) return
        begin(TrackMode.AUTO, now)
    }

    /**
     * 心跳：每 5 秒把当前累计写进 meta.json（open=true）。
     * 进程被杀也不会丢里程 —— 下次启动 repairOpen() 就能把这段补成完整记录。
     */
    fun heartbeat(now: Long = System.currentTimeMillis()) {
        val cur = id ?: return
        if (now - lastBeatAt < 5_000L) return
        lastBeatAt = now
        store.writeMeta(
            TrackMeta(
                id = cur, mode = mode, startedAt = startedAt, endedAt = now,
                distanceKm = distanceM / 1000.0, maxSpeedKmh = maxSpeed,
                avgSpeedKmh = avgOrNull(),
                energyWh = if (energyKnown) energyWh else null,
                voltMin = voltMin, voltMax = voltMax, points = pointCount,
                whPerKm = if (energyKnown && distanceM > 50) energyWh / (distanceM / 1000.0) else null,
                open = true
            )
        )
    }

    /**
     * 结束并落盘；返回落盘后的元信息（返回 null = 这段被判成空段，已经丢弃）。
     * 空段判定：走出的距离 < 30 米（连上蓝牙但没动、或全程没定位），不留 0.00km 的空记录。
     */
    fun stop(now: Long = System.currentTimeMillis()): TrackMeta? {
        val cur = id ?: return null
        if (distanceM < 30.0) {
            discard()
            return null
        }
        val meta = TrackMeta(
            id = cur, mode = mode, startedAt = startedAt, endedAt = now,
            distanceKm = distanceM / 1000.0, maxSpeedKmh = maxSpeed,
            avgSpeedKmh = avgOrNull(),
            energyWh = if (energyKnown) energyWh else null,
            voltMin = voltMin, voltMax = voltMax, points = pointCount,
            whPerKm = if (energyKnown && distanceM > 50) energyWh / (distanceM / 1000.0) else null,
            open = false
        )
        store.writeMeta(meta)
        reset()
        return meta
    }

    /**
     * 每来一条定位就调一次。
     * @return 若这次动作产生了「自动收尾」，返回落盘的元信息，方便上层刷新列表。
     */
    fun onFix(p: TrackPoint): TrackMeta? {
        // 1) 还没开始就直接返回：开段现在只由「霍尔 + BMS 都连上」触发（见 TelemetryRepository.syncTrackSession），
        //    不再用「定位动了一下」来判断，避免车在楼下停着、GPS 漂一点就冒出一段空记录。
        if (id == null) {
            val anchorP = anchor ?: p.also { anchor = it }
            val moved = haversineMeters(anchorP.lat, anchorP.lon, p.lat, p.lon)
            if ((p.speedKmh ?: 0f) < 1.5f && moved < 5) anchor = p
            return null
        }

        // 2) 已在记录：累计 + 采样
        val prev = lastPoint
        if (prev != null) {
            val dm = haversineMeters(prev.lat, prev.lon, p.lat, p.lon)
            if (dm < 200.0) distanceM += dm      // 单跳 >200m 视为定位跳变，不累计
            val dt = ((p.t - prev.t) / 1000.0).coerceIn(0.0, 10.0)
            // 累计电耗只按电池（保护板总压 × 保护板电流，放电为正、回充为负）积分；
            // 旧代码直接写 V×I 没翻符号（BMS 正=充电），放电时记成负值 —— 已修（alpha94）。
            val bw = p.batteryW
            if (bw != null && dt > 0.0) {
                energyWh += bw * dt / 3600.0
                energyKnown = true
            }
        }
        p.speedKmh?.let { s ->
            maxSpeed = max(maxSpeed ?: 0f, s)
            if (s >= 3f) { moveSpeedSum += s; moveSamples++ }
        }
        p.voltV?.let { v ->
            voltMin = if (voltMin == null) v else minOf(voltMin!!, v)
            voltMax = if (voltMax == null) v else maxOf(voltMax!!, v)
        }

        val movedFromLast = prev?.let { haversineMeters(it.lat, it.lon, p.lat, p.lon) } ?: 999.0
        if (p.t - lastSavedAt >= 2000L || movedFromLast >= 5.0) {
            store.appendPoint(id!!, p)
            pointCount++
            lastSavedAt = p.t
            lastPoint = p
        } else if (prev == null) {
            lastPoint = p
        }

        // 3) 自动收尾：停车 90 秒且已走出 100m
        val slow = (p.speedKmh ?: 0f) < 1.5f
        if (slow) {
            if (stationarySince == 0L) stationarySince = p.t
            // 只要这一段是「自动开的」就必须能自动收尾；别再去读 autoEnabled —— 用户半路把开关关掉，
            // 之前会让这段永远停在「正在记录」里收不了尾。
            if (mode == TrackMode.AUTO &&
                p.t - stationarySince >= 90_000L && distanceM >= 100.0
            ) {
                return stop(p.t)
            }
        } else {
            stationarySince = 0L
        }
        return null
    }

    /** 丢掉当前这一段（不保存），文件也删掉 */
    fun discard() {
        val cur = id ?: return
        runCatching { store.delete(cur) }
        reset()
    }

    private fun begin(m: TrackMode, ts: Long) {
        mode = m
        startedAt = ts
        id = store.newId()
        distanceM = 0.0
        energyWh = 0.0
        energyKnown = false
        maxSpeed = null
        moveSpeedSum = 0.0
        moveSamples = 0
        voltMin = null
        voltMax = null
        pointCount = 0
        lastPoint = null
        lastSavedAt = 0L
        stationarySince = 0L
        store.begin(
            TrackMeta(
                id = id!!, mode = m, startedAt = ts, endedAt = ts,
                distanceKm = 0.0, maxSpeedKmh = null, avgSpeedKmh = null,
                energyWh = null, voltMin = null, voltMax = null, points = 0, open = true
            )
        )
    }

    private fun reset() {
        id = null
        lastPoint = null
        lastSavedAt = 0L
        stationarySince = 0L
        lastBeatAt = 0L
        // 锚点必须一起清：留着上一段的起点，下一段刚停下车也会因为「离旧锚点 ≥30m」被误判成在动而自动开录
        anchor = null
    }

    private fun avgOrNull(): Float? = if (moveSamples > 0) (moveSpeedSum / moveSamples).toFloat() else null
}
